package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.type.HyperlinkTypeEnum;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PARITY28-E gap slices: bookmark + internal anchor hyperlink,
 * style underline/strikethrough/lineSpacing, A3/LEGAL page sizes. */
class ReportParity28EGapTest {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double y, double w, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(0));
        e.put("y", mm(y));
        e.put("width", mm(w));
        e.put("height", mm(h));
        return e;
    }

    private static Map<String, Object> def() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "parity28e");
        def.put("name", "PARITY28-E");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A3", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale", "maxRows", 100,
                "fields", List.of(Map.of("key", "amount",
                        "label", "Doanh thu", "type", "MONEY"))));
        def.put("styles", List.of(Map.of(
                "key", "heading", "bold", true, "underline", true,
                "strikethrough", false, "lineSpacing", 1.5,
                "fontSizePt", 16)));
        Map<String, Object> title = el("t", "TEXT", 0, 180, 10);
        title.put("text", "Chương một");
        title.put("styleKey", "heading");
        title.put("bookmark", Map.of("anchor", "chuong1",
                "label", "Chương một", "level", 1));
        Map<String, Object> link = el("lnk", "HYPERLINK", 12, 80, 8);
        link.put("text", "Tới chương một");
        link.put("hyperlink", Map.of("anchor", "chuong1"));
        Map<String, Object> amount = el("amt", "FIELD", 0, 80, 8);
        amount.put("expression", Map.of("kind", "FIELD", "ref", "amount"));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(24),
                        "elements", List.of(title, link)),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(8),
                        "elements", List.of(amount))));
        return def;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(ReportValidationError::code).toList();
    }

    private static List<JRPrintText> texts(JasperPrint print) {
        List<JRPrintText> out = new ArrayList<>();
        for (JRPrintPage page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out;
    }

    private static void collect(List<? extends JRPrintElement> elements,
                                List<JRPrintText> out) {
        for (JRPrintElement e : elements) {
            if (e instanceof JRPrintText text) out.add(text);
            else if (e instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    @Test
    void bookmarkAnchorStyleAndA3Render() throws Exception {
        Map<String, Object> def = def();
        assertEquals(List.of(), validator.validate(def));
        List<Map<String, Object>> rows = List.of(
                Map.of("amount", new BigDecimal(3000000)));
        JasperPrint print = renderer.fill(def, rows, Map.of());
        // A3 portrait width 297mm = 842pt.
        assertEquals(842, print.getPageWidth());
        List<JRPrintText> texts = texts(print);
        JRPrintText title = texts.stream()
                .filter(t -> t.getFullText().contains("Chương một")
                        && !t.getFullText().contains("Tới"))
                .findFirst().orElseThrow();
        assertEquals(1, title.getBookmarkLevel());
        assertEquals("chuong1", title.getAnchorName());
        assertTrue(title.isUnderline(), "style underline must print");
        JRPrintText link = texts.stream()
                .filter(t -> t.getFullText().contains("Tới chương"))
                .findFirst().orElseThrow();
        assertEquals(HyperlinkTypeEnum.LOCAL_ANCHOR,
                link.getHyperlinkType());
        assertEquals("chuong1", link.getHyperlinkAnchor());
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000);
        assertEquals("%PDF", new String(pdf, 0, 4,
                java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    void legalPageValidatesAndUnknownSizeFails() {
        Map<String, Object> def = def();
        @SuppressWarnings("unchecked")
        Map<String, Object> page = new LinkedHashMap<>(
                (Map<String, Object>) def.get("page"));
        page.put("size", "LEGAL");
        def.put("page", page);
        assertEquals(List.of(), validator.validate(def));
        page.put("size", "TABLOID_X");
        assertTrue(codes(def).contains("REPORT_PAGE_SIZE"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void failClosedBookmarkAnchorAndStyle() {
        Map<String, Object> both = def();
        Map<String, Object> link = (Map<String, Object>) ((List<?>)
                ((Map<String, Object>) ((List<?>) both.get("bands"))
                        .get(0)).get("elements")).get(1);
        link.put("hyperlink", Map.of("anchor", "chuong1",
                "url", "https://example.com"));
        assertTrue(codes(both).contains("REPORT_HYPERLINK_PROPS"));

        Map<String, Object> badAnchor = def();
        Map<String, Object> title = (Map<String, Object>) ((List<?>)
                ((Map<String, Object>) ((List<?>) badAnchor.get("bands"))
                        .get(0)).get("elements")).get(0);
        title.put("bookmark", Map.of("anchor", "../etc/passwd",
                "label", "X", "level", 1));
        assertTrue(codes(badAnchor).contains("REPORT_BOOKMARK_ANCHOR"));

        Map<String, Object> badLevel = def();
        Map<String, Object> title2 = (Map<String, Object>) ((List<?>)
                ((Map<String, Object>) ((List<?>) badLevel.get("bands"))
                        .get(0)).get("elements")).get(0);
        title2.put("bookmark", Map.of("anchor", "a1",
                "label", "X", "level", 4));
        assertTrue(codes(badLevel).contains("REPORT_BOOKMARK_LEVEL"));

        Map<String, Object> badSpacing = def();
        badSpacing.put("styles", List.of(Map.of("key", "heading",
                "lineSpacing", 9)));
        assertTrue(codes(badSpacing)
                .contains("REPORT_STYLE_LINE_SPACING"));
    }
}
