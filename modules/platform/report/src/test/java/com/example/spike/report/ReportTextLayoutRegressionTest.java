package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression bố cục chữ dữ liệu lớn (QA visual 2026-12-25):
 * 1) PAGE_HEADER + header bảng lặp không chồng nhau; nhãn cột dài trong
 *    cột hẹp không bị cắt còn mảnh dòng đầu.
 * 2) TEXT tĩnh dài trong hộp thấp không mất đuôi.
 * 3) SUMMARY + chân bảng (footerExpression) không chồng nhau.
 * 4) Số âm rất lớn trong cột hẹp không wrap giữa số/mất đuôi khi in:
 *    field có format co font vừa cột (một dòng).
 */
class ReportTextLayoutRegressionTest {

    private final JasperReportRenderer renderer = new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> textEl(String k, String text,
                                              double x, double w,
                                              double h) {
        return Map.of("key", k, "type", "TEXT", "text", text,
                "x", mm(x), "y", mm(0), "width", mm(w), "height", mm(h));
    }

    private static Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "layout-regression");
        def.put("name", "Kiểm tra bố cục chữ");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "layout_rows",
                "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "rowId", "label", "rowId",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "amount",
                                "type", "MONEY"))));
        def.put("variables", List.of(Map.of(
                "key", "grandTotal", "calculation", "SUM",
                "resetScope", "REPORT", "evaluationTime", "REPORT",
                "expression", Map.of("kind", "FIELD", "ref", "amount"))));
        Map<String, Object> amountCol = new LinkedHashMap<>();
        amountCol.put("key", "amount");
        amountCol.put("label",
                "Thành tiền sau thuế giá trị gia tăng (VNĐ) TAILHDR");
        amountCol.put("width", mm(22));
        amountCol.put("align", "RIGHT");
        amountCol.put("format", "#,##0");
        amountCol.put("expression",
                Map.of("kind", "FIELD", "ref", "amount"));
        amountCol.put("footerExpression",
                Map.of("kind", "VARIABLE", "ref", "grandTotal"));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "lines");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        // Overlap/clip geometry oracle is flatten lowering;
        // absent defaults to the native component now.
        table.put("table", Map.of("engine", "FLATTEN",
                "repeatHeader", true, "columns", List.of(
                Map.of("key", "rowId",
                        "label", "Mã dòng định danh duy nhất TAILHDR",
                        "width", mm(164),
                        "expression",
                        Map.of("kind", "FIELD", "ref", "rowId")),
                amountCol)));
        Map<String, Object> summaryTotal = new LinkedHashMap<>();
        summaryTotal.put("key", "st");
        summaryTotal.put("type", "FIELD");
        summaryTotal.put("x", mm(138));
        summaryTotal.put("y", mm(0));
        summaryTotal.put("width", mm(48));
        summaryTotal.put("height", mm(6));
        summaryTotal.put("format", "#,##0");
        summaryTotal.put("expression",
                Map.of("kind", "VARIABLE", "ref", "grandTotal"));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(16),
                        "elements", List.of(textEl("t",
                                "TIÊU ĐỀ TĨNH RẤT DÀI TRONG HỘP HẸP THẤP "
                                        + "— kiểm tra cắt chữ tĩnh "
                                        + "TAILSTATIC",
                                0, 60, 6))),
                Map.of("key", "ph", "type", "PAGE_HEADER", "height", mm(7),
                        "elements", List.of(textEl("ph1",
                                "Đầu trang đối soát chi tiết",
                                0, 186, 6))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(table)),
                Map.of("key", "summary", "type", "SUMMARY", "height", mm(8),
                        "elements", List.of(
                                textEl("sl", "TỔNG CỘNG", 0, 138, 6),
                                summaryTotal)),
                Map.of("key", "pf", "type", "PAGE_FOOTER", "height", mm(8),
                        "elements", List.of(Map.of("key", "pn",
                                "type", "PAGE_NUMBER", "x", mm(150),
                                "y", mm(0), "width", mm(36),
                                "height", mm(6))))));
        return def;
    }

    /** Native table cells live inside JRPrintFrame: recurse
     *  so content assertions see them under the absent=NATIVE
     *  default as well as flatten. Frame-child coordinates
     *  stay frame-relative; geometry oracles stamp FLATTEN
     *  or accumulate offsets instead. */
    private static void collectTexts(
            List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text);
            } else if (element instanceof JRPrintFrame frame) {
                collectTexts(frame.getElements(), out);
            }
        }
    }

    private static List<JRPrintText> texts(JasperPrint print) {
        List<JRPrintText> out = new ArrayList<>();
        print.getPages().forEach(
                page -> collectTexts(page.getElements(), out));
        return out;
    }

    @Test
    void headerStaticAndSummaryDoNotOverlapOrClip() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 80; i++) {
            rows.add(Map.of("rowId", String.format("R%05d", i),
                    "amount", new BigDecimal("-123456789012345")));
        }
        JasperPrint print = renderer.fill(definition(), rows, Map.of());
        List<JRPrintText> all = texts(print);
        List<String> full = all.stream()
                .map(t -> t.getFullText() == null ? "" : t.getFullText())
                .toList();

        assertTrue(full.stream().anyMatch(
                t -> t.contains("TAILSTATIC")), "đuôi TEXT tĩnh còn");
        assertEquals(2L * print.getPages().size(),
                full.stream().filter(t -> t.contains("TAILHDR")).count(),
                "nhãn cột đầy đủ lặp mọi trang");
        assertTrue(full.contains("Đầu trang đối soát chi tiết"));

        // Không cặp text nào chồng nhau đáng kể trên cùng trang.
        for (var page : print.getPages()) {
            List<JRPrintText> pageTexts = page.getElements().stream()
                    .filter(JRPrintText.class::isInstance)
                    .map(JRPrintText.class::cast).toList();
            for (int a = 0; a < pageTexts.size(); a++) {
                for (int b = a + 1; b < pageTexts.size(); b++) {
                    var u = pageTexts.get(a);
                    var v = pageTexts.get(b);
                    int ix = Math.min(u.getX() + u.getWidth(),
                            v.getX() + v.getWidth())
                            - Math.max(u.getX(), v.getX());
                    int iy = Math.min(u.getY() + u.getHeight(),
                            v.getY() + v.getHeight())
                            - Math.max(u.getY(), v.getY());
                    assertTrue(ix <= 3 || iy <= 3,
                            "overlap: [" + u.getFullText() + "] vs ["
                                    + v.getFullText() + "]");
                }
            }
        }

        // Số âm rất lớn: một dòng, cột tiền mở rộng theo nội dung
        // (reclaim từ cột text, 2026-12-26) nên giữ nguyên cỡ
        // chữ detail, không co nhỏ, không mất đuôi.
        List<JRPrintText> amounts = all.stream()
                .filter(t -> "-123.456.789.012.345".equals(t.getFullText()))
                .toList();
        assertEquals(80, amounts.size());
        for (JRPrintText amount : amounts) {
            assertTrue(amount.getHeight() <= 18,
                    "số lớn một dòng, height=" + amount.getHeight());
            assertTrue(amount.getFontSize() >= 8.5f,
                    "font tiền không co nhỏ hơn detail, size="
                            + amount.getFontSize());
        }
    }
}
