package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportFonts;

/**
 * S16 font registry contract (2026-12-28). Glyph audit behind
 * it (fontTools cmap over 57 Vietnamese codepoints): DejaVu
 * Sans/Serif 57/57, DejaVu Sans Mono 35/57 (ấầẩẫắẳẵẻếềểễỉỏ
 * ốồổỗởủửỷ missing), Noto Emoji 0/57. The two incomplete
 * families must lower to fallback font sets, never bare, and
 * the XLSX/DOCX export family must match the exportFonts
 * declared in report-fonts.xml.
 */
class ReportFontsS16Test {

    @Test
    void registryIsTheNineAuthoredFamilies() {
        assertEquals(List.of(
                "Report Sans", "Arial", "DejaVu Sans", "DejaVu Serif",
                "DejaVu Sans Condensed", "DejaVu Serif Condensed",
                "DejaVu Sans Mono", "Noto Emoji",
                "Noto Sans CJK SC"),
                ReportFonts.FAMILIES);
        // devH 2026-12-30: Arial is authorable; it lowers to
        // the bundled Arimo metric equivalent, never bundled
        // proprietary Arial itself.
        assertTrue(ReportFonts.isRegistered("Arial"));
        assertFalse(ReportFonts.isRegistered("Report Mono"),
                "set name is a lowering name, not authorable");
        assertFalse(ReportFonts.isRegistered(null));
    }

    @Test
    void incompleteVietnameseFamiliesLowerToFallbackSets() {
        assertEquals("Report Mono",
                ReportFonts.resolve("DejaVu Sans Mono"));
        assertEquals("Report Sans",
                ReportFonts.resolve("Noto Emoji"));
        assertEquals("Report Arial", ReportFonts.resolve(
                "Arial", "DejaVu Sans Mono"),
                "first registered candidate wins, then lowers");
        // Round 3 Must 2: bare families lost cross-script glyphs
        // silently (case-16), so all lower to fallback sets now.
        assertEquals("Report Sans", ReportFonts.resolve("Report Sans"));
        assertEquals("Report Sans", ReportFonts.resolve("DejaVu Sans"));
        assertEquals("Report Serif", ReportFonts.resolve("DejaVu Serif"));
        assertEquals("Report Sans Condensed",
                ReportFonts.resolve("DejaVu Sans Condensed"));
        assertEquals("Report Serif Condensed",
                ReportFonts.resolve("DejaVu Serif Condensed"));
        assertEquals("Report Arial", ReportFonts.resolve("Arial"));
        assertEquals("Report Sans", ReportFonts.resolve((String) null));
    }

    @Test
    void exportFamilyMatchesDeclaredExportFonts() {
        assertEquals("DejaVu Sans",
                ReportFonts.exportFamily("Report Sans"));
        assertEquals("DejaVu Sans",
                ReportFonts.exportFamily("Noto Emoji"));
        assertEquals("DejaVu Sans Mono",
                ReportFonts.exportFamily("DejaVu Sans Mono"));
        assertEquals("DejaVu Serif",
                ReportFonts.exportFamily("DejaVu Serif"));
    }

    @Test
    void fontSetsAndLicenseAreBundled() throws Exception {
        String xml = resourceText("fonts/report/report-fonts.xml");
        assertTrue(xml.contains("<fontSet name=\"Report Sans\">"));
        assertTrue(xml.contains("<fontSet name=\"Report Mono\">"));
        assertTrue(xml.contains(
                "<family familyName=\"DejaVu Sans Mono\"/>"));
        assertTrue(xml.contains(
                "<family familyName=\"DejaVu Sans\"/>"),
                "Mono set carries the Vietnamese fallback");
        assertTrue(xml.contains("<pdfEmbedded>true</pdfEmbedded>"),
                "Noto Emoji embeds in PDF");
        String ofl = resourceText("fonts/report/OFL-NotoEmoji.txt");
        assertTrue(ofl.contains("SIL Open Font License"),
                "Noto Emoji license bundled (OFL 1.1)");
        assertNotNull(getClass().getClassLoader()
                .getResource("fonts/report/NotoEmoji.ttf"));
    }

    private String resourceText(String path) throws Exception {
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream(path)) {
            assertNotNull(in, path);
            return new String(in.readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }
}
