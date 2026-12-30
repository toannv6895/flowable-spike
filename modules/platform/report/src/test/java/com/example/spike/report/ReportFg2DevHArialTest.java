package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Font;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.ReportTenantFontRegistry;
import com.example.spike.report.domain.ReportFonts;

/**
 * devH Arial (2026-12-30): catalogue shows Arial, definition
 * keeps the name, lowering renders the bundled Arimo metric
 * equivalent (OFL 1.1, Vietnamese subset). Proprietary Arial
 * is never bundled; a tenant-uploaded licensed Arial
 * overrides Arimo at prepare time.
 */
class ReportFg2DevHArialTest {

    private static final String VIETNAMESE =
            "ăâđêôơưĂÂĐÊÔƠƯáàảãạấầẩẫậắằẳẵặéèẻẽẹếềểễệ"
            + "íìỉĩịóòỏõọốồổỗộớờởỡợúùủũụứừửữựýỳỷỹỵ"
            + "ÁÀẢÃẠẤẦẨẪẬẮẰẲẴẶÉÈẺẼẸẾỀỂỄỆÍÌỈĨỊÓÒỎÕỌ"
            + "ỐỒỔỖỘỚỜỞỠỢÚÙỦŨỤỨỪỬỮỰÝỲỶỸỴđĐ₫";

    @Test
    void arialAuthorableLowersToArimoSetExportsAsArial() {
        assertTrue(ReportFonts.isRegistered("Arial"));
        assertTrue(ReportFonts.isAllowedAuthored("Arial"));
        assertEquals("Report Arial", ReportFonts.resolve("Arial"));
        assertEquals("Arial", ReportFonts.exportFamily("Arial"),
                "XLSX/DOCX/HTML keep the Arial name for viewers"
                        + " with a licensed Arial");
        assertEquals(-1, ReportFonts.firstUncoveredCodePoint(
                VIETNAMESE));
    }

    @Test
    void bundledArimoCoversVietnameseAllStyles() throws Exception {
        for (String file : List.of("Arimo-Regular.ttf",
                "Arimo-Bold.ttf", "Arimo-Italic.ttf",
                "Arimo-BoldItalic.ttf")) {
            try (InputStream in = getClass().getClassLoader()
                    .getResourceAsStream("fonts/report/" + file)) {
                assertNotNull(in, file + " bundled");
                Font font = Font.createFont(Font.TRUETYPE_FONT, in);
                assertEquals("Arimo", font.getFamily(),
                        file + " is Arimo, not proprietary Arial");
                for (int i = 0; i < VIETNAMESE.length();) {
                    int cp = VIETNAMESE.codePointAt(i);
                    i += Character.charCount(cp);
                    assertTrue(font.canDisplay(cp),
                            file + " missing U+"
                                    + Integer.toHexString(cp));
                }
            }
        }
        String xml = resourceText("fonts/report/report-fonts.xml");
        assertTrue(xml.contains("<fontFamily name=\"Arimo\">"));
        assertTrue(xml.contains(
                "<fontSet name=\"Report Arial\">"));
        assertTrue(xml.contains("Arimo-BoldItalic.ttf"));
        String ofl = resourceText("fonts/report/OFL-Arimo.txt");
        assertTrue(ofl.contains("SIL Open Font License"),
                "Arimo licence bundled (OFL 1.1)");
        assertTrue(ofl.contains("Arimo Project Authors"));
    }

    @Test
    void tenantUploadedArialOverridesArimo() throws Exception {
        byte[] bytes;
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream(
                        "fonts/report/Arimo-Regular.ttf")) {
            assertNotNull(in);
            bytes = in.readAllBytes();
        }
        String sha = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                        .digest(bytes));
        var uploaded = new ReportTenantFontRegistry.TenantFont(
                "arial-licensed", 2, "tenant-a", "Arial", "TTF",
                bytes, sha, 3010, "tester");
        var store = new ReportTenantFontRegistry.Store() {
            @Override
            public List<ReportTenantFontRegistry.TenantFont>
                    listMeta() {
                return List.of(uploaded);
            }

            @Override
            public Optional<ReportTenantFontRegistry.TenantFont>
                    find(String key, int version, String scope) {
                return Optional.of(uploaded);
            }

            @Override
            public void insert(
                    ReportTenantFontRegistry.TenantFont font,
                    java.time.Instant now) {
            }
        };
        var registry = new ReportTenantFontRegistry(store);
        Map<String, Object> definition = Map.of(
                "defaultFontFamily", "Arial",
                "styles", List.of(Map.of(
                        "key", "s1", "fontFamily", "Arial")));
        var prepared = registry.prepare(definition, "tenant-a");
        Object rewritten =
                prepared.definition().get("defaultFontFamily");
        assertTrue(rewritten instanceof String name
                && name.startsWith("TenantFont-")
                && name.endsWith("-arial-licensed-v2"),
                "uploaded Arial rewrites authored Arial to the"
                        + " tenant-internal family, got "
                        + rewritten);
        assertEquals(1, prepared.fontFamilies().size());
        // Another tenant without the upload keeps plain Arial
        // (lowers to bundled Arimo, no leak).
        var other = registry.prepare(definition, "tenant-b");
        assertEquals("Arial",
                other.definition().get("defaultFontFamily"));
        assertTrue(other.fontFamilies().isEmpty());
    }

    private String resourceText(String name) throws Exception {
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream(name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }
}
