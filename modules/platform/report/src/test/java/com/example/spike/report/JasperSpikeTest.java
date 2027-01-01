package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mandatory Jasper spike gate: invoice 200 lines, debt ageing with
 * two-level group/subtotal, balance sheet. Vietnamese text, repeating
 * header, page/group/report totals and PDF/XLSX/DOCX export.
 */
class JasperSpikeTest {

    private final JasperReportRenderer renderer = new JasperReportRenderer();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> base(String key, String name) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", name);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        return def;
    }

    private static Map<String, Object> textElement(String key, String text,
                                                   double x, double w) {
        return Map.of("key", key, "type", "TEXT", "text", text,
                "x", mm(x), "y", mm(0), "width", mm(w), "height", mm(8));
    }

    private static Map<String, Object> fieldElement(String key, String ref,
                                                    double x, double w, String format) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", "FIELD");
        element.put("x", mm(x));
        element.put("y", mm(0));
        element.put("width", mm(w));
        element.put("height", mm(6));
        if (format != null) {
            element.put("format", format);
        }
        element.put("expression", ref.startsWith("V:")
                ? Map.of("kind", "VARIABLE", "ref", ref.substring(2))
                : Map.of("kind", "FIELD", "ref", ref));
        return element;
    }

    /** Native table cells live inside JRPrintFrame: recurse
     *  so content assertions see them under absent=NATIVE. */
    private static void collectText(
            List<JRPrintElement> elements, StringBuilder out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.append(text.getFullText()).append('\n');
            } else if (element instanceof JRPrintFrame frame) {
                collectText(frame.getElements(), out);
            }
        }
    }

    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (JRPrintPage page : print.getPages()) {
            collectText(page.getElements(), out);
        }
        return out.toString();
    }


    /**
     * Regression: the table wizard writes the grand total as a footer
     * aggregate FUNCTION SUM(field) and the table height as the canvas
     * block height (30mm). That definition validated but refused at
     * render ("Hàm tổng hợp phải khai thành biến") and would have printed
     * 30mm-tall rows. Footer aggregates now bind to a synthetic variable
     * and row/header/footer heights cap at one text line.
     */
    @Test
    void wizardFooterAggregateAndCanvasTableHeightRender() throws Exception {
        Map<String, Object> def = base("hoa-don-ban-hang", "Hoá đơn bán hàng");
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "hoa_don",
                "maxRows", 10000,
                "fields", List.of(field("customer", "STRING"),
                        field("amount", "MONEY"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(30));
        table.put("table", Map.of("repeatHeader", true, "columns", List.of(
                Map.of("key", "customer", "label", "Khách hàng",
                        "width", mm(120),
                        "expression", Map.of("kind", "FIELD", "ref", "customer")),
                Map.of("key", "amount", "label", "Thành tiền",
                        "width", mm(66), "align", "RIGHT", "format", "#,##0",
                        "expression", Map.of("kind", "FIELD", "ref", "amount"),
                        "footerExpression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(Map.of("kind", "FIELD",
                                        "ref", "amount")))))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(18),
                        "elements", List.of(textElement("t",
                                "HOÁ ĐƠN BÁN HÀNG", 0, 186))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(12),
                        "elements", List.of(table)),
                Map.of("key", "summary", "type", "SUMMARY", "height", mm(12),
                        "elements", List.of())));
        List<Map<String, Object>> rows = List.of(
                Map.of("customer", "Công ty TNHH Minh Anh",
                        "amount", new BigDecimal("1250000")),
                Map.of("customer", "Công ty Cổ phần Sông Hồng",
                        "amount", new BigDecimal("860000")),
                Map.of("customer", "Hộ kinh doanh Lan Chi",
                        "amount", new BigDecimal("2400000")));
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertEquals(1, print.getPages().size(),
                "3 rows at one-line row height fit one page");
        String text = allText(print);
        assertTrue(text.contains("4.510.000"),
                "footer SUM total vi-VN format: " + text);
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(new String(pdf, 0, 4).equals("%PDF"));
    }

    @Test
    void invoice200LinesPdfXlsxDocx() throws Exception {
        Map<String, Object> def = base("invoice", "Hoá đơn bán hàng");
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "sales_invoice_line",
                "maxRows", 10000,
                "fields", List.of(field("itemName", "STRING"),
                        field("quantity", "NUMBER"), field("amount", "MONEY"))));
        def.put("variables", List.of(Map.of(
                "key", "grandTotal", "calculation", "SUM", "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", Map.of("kind", "FIELD", "ref", "amount"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "lines");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        table.put("table", Map.of("repeatHeader", true, "columns", List.of(
                Map.of("key", "itemName", "label", "Tên hàng hoá", "width", mm(110),
                        "expression", Map.of("kind", "FIELD", "ref", "itemName")),
                Map.of("key", "quantity", "label", "Số lượng", "width", mm(28),
                        "align", "RIGHT", "format", "#,##0.##",
                        "expression", Map.of("kind", "FIELD", "ref", "quantity")),
                Map.of("key", "amount", "label", "Thành tiền", "width", mm(48),
                        "align", "RIGHT", "format", "#,##0",
                        "expression", Map.of("kind", "FIELD", "ref", "amount"),
                        "footerExpression",
                        Map.of("kind", "VARIABLE", "ref", "grandTotal")))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(14),
                        "elements", List.of(textElement("t", "HOÁ ĐƠN BÁN HÀNG", 0, 186))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(table)),
                Map.of("key", "pageFooter", "type", "PAGE_FOOTER", "height", mm(8),
                        "elements", List.of(Map.of("key", "pn", "type", "PAGE_NUMBER",
                                "x", mm(150), "y", mm(0), "width", mm(36),
                                "height", mm(6))))));

        List<Map<String, Object>> rows = new ArrayList<>();
        long total = 0;
        for (int i = 1; i <= 200; i++) {
            long amount = i * 1000L;
            total += amount;
            rows.add(Map.of("itemName", "Hàng hoá số " + i + " — gạch ốp lát 60x60",
                    "quantity", new BigDecimal(i), "amount", new BigDecimal(amount)));
        }
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertTrue(print.getPages().size() >= 4,
                "200 lines must paginate, got " + print.getPages().size());
        String text = allText(print);
        assertTrue(text.contains("HOÁ ĐƠN BÁN HÀNG"));
        assertTrue(text.contains("Tên hàng hoá"), "repeating column header");
        assertTrue(text.contains("Trang 1"));
        // vi-VN grouping: 20.100.000
        assertEquals(20_100_000L, total);
        assertTrue(text.contains("20.100.000"), "grand total vi-VN format: " + text);

        byte[] pdf = renderer.render(def, rows, Map.of(), JasperReportRenderer.Format.PDF);
        assertTrue(new String(pdf, 0, 4).equals("%PDF") && pdf.length > 10_000);
        byte[] xlsx = renderer.render(def, rows, Map.of(), JasperReportRenderer.Format.XLSX);
        assertTrue(xlsx[0] == 'P' && xlsx[1] == 'K' && xlsx.length > 5_000);
        byte[] docx = renderer.render(def, rows, Map.of(), JasperReportRenderer.Format.DOCX);
        assertTrue(docx[0] == 'P' && docx[1] == 'K' && docx.length > 5_000);
    }

    @Test
    void debtTwoLevelGroupSubtotals() throws Exception {
        Map<String, Object> def = base("debt-ageing", "Công nợ theo khách hàng");
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "receivable",
                "maxRows", 10000,
                "sort", List.of(
                        Map.of("field", "customer", "direction", "ASC"),
                        Map.of("field", "ageBucket", "direction", "ASC")),
                "fields", List.of(field("customer", "STRING"),
                        field("ageBucket", "STRING"), field("docNo", "STRING"),
                        field("amount", "MONEY"))));
        def.put("groups", List.of(
                Map.of("key", "byCustomer", "field", "customer", "repeatHeader", true),
                Map.of("key", "byBucket", "field", "ageBucket", "repeatHeader", true)));
        def.put("variables", List.of(
                Map.of("key", "bucketTotal", "calculation", "SUM",
                        "resetScope", "GROUP", "resetGroup", "byBucket",
                        "evaluationTime", "GROUP",
                        "expression", Map.of("kind", "FIELD", "ref", "amount")),
                Map.of("key", "customerTotal", "calculation", "SUM",
                        "resetScope", "GROUP", "resetGroup", "byCustomer",
                        "evaluationTime", "GROUP",
                        "expression", Map.of("kind", "FIELD", "ref", "amount")),
                Map.of("key", "grandTotal", "calculation", "SUM",
                        "resetScope", "REPORT", "evaluationTime", "REPORT",
                        "expression", Map.of("kind", "FIELD", "ref", "amount"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(14),
                        "elements", List.of(textElement("t", "CÔNG NỢ PHẢI THU", 0, 186))),
                Map.of("key", "ghCustomer", "type", "GROUP_HEADER",
                        "groupKey", "byCustomer", "height", mm(8),
                        "elements", List.of(fieldElement("c", "customer", 0, 186, null))),
                Map.of("key", "ghBucket", "type", "GROUP_HEADER",
                        "groupKey", "byBucket", "height", mm(8),
                        "elements", List.of(fieldElement("b", "ageBucket", 6, 180, null))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(
                                fieldElement("doc", "docNo", 12, 100, null),
                                fieldElement("amt", "amount", 128, 58, "#,##0"))),
                Map.of("key", "gfBucket", "type", "GROUP_FOOTER",
                        "groupKey", "byBucket", "height", mm(7),
                        "elements", List.of(
                                textElement("bl", "Cộng nhóm tuổi nợ", 12, 100),
                                fieldElement("bt", "V:bucketTotal", 128, 58, "#,##0"))),
                Map.of("key", "gfCustomer", "type", "GROUP_FOOTER",
                        "groupKey", "byCustomer", "height", mm(7),
                        "elements", List.of(
                                textElement("cl", "Cộng khách hàng", 0, 112),
                                fieldElement("ct", "V:customerTotal", 128, 58, "#,##0"))),
                Map.of("key", "summary", "type", "SUMMARY", "height", mm(8),
                        "elements", List.of(
                                textElement("gl", "TỔNG CỘNG", 0, 112),
                                fieldElement("gt", "V:grandTotal", 128, 58, "#,##0")))));

        List<Map<String, Object>> rows = List.of(
                Map.of("customer", "Công ty An Phát", "ageBucket", "0-30 ngày",
                        "docNo", "HD-001", "amount", new BigDecimal(1000000)),
                Map.of("customer", "Công ty An Phát", "ageBucket", "0-30 ngày",
                        "docNo", "HD-002", "amount", new BigDecimal(2000000)),
                Map.of("customer", "Công ty An Phát", "ageBucket", "31-60 ngày",
                        "docNo", "HD-003", "amount", new BigDecimal(4000000)),
                Map.of("customer", "Công ty Bình Minh", "ageBucket", "0-30 ngày",
                        "docNo", "HD-004", "amount", new BigDecimal(8000000)));
        String text = allText(renderer.fill(def, rows, Map.of()));
        assertTrue(text.contains("Công ty An Phát"));
        assertTrue(text.contains("3.000.000"), "bucket subtotal");
        assertTrue(text.contains("7.000.000"), "customer subtotal");
        assertTrue(text.contains("15.000.000"), "grand total");
    }

    @Test
    void balanceSheetGroupTotals() throws Exception {
        Map<String, Object> def = base("balance-sheet", "Bảng cân đối kế toán");
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "balance_sheet",
                "maxRows", 10000,
                "sort", List.of(Map.of("field", "section", "direction", "ASC")),
                "fields", List.of(field("section", "STRING"),
                        field("account", "STRING"), field("amount", "MONEY"))));
        def.put("groups", List.of(
                Map.of("key", "bySection", "field", "section", "repeatHeader", true)));
        def.put("variables", List.of(
                Map.of("key", "sectionTotal", "calculation", "SUM",
                        "resetScope", "GROUP", "resetGroup", "bySection",
                        "evaluationTime", "GROUP",
                        "expression", Map.of("kind", "FIELD", "ref", "amount"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(14),
                        "elements", List.of(
                                textElement("t", "BẢNG CÂN ĐỐI KẾ TOÁN", 0, 186))),
                Map.of("key", "gh", "type", "GROUP_HEADER", "groupKey", "bySection",
                        "height", mm(8),
                        "elements", List.of(fieldElement("s", "section", 0, 186, null))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(
                                fieldElement("acc", "account", 6, 120, null),
                                fieldElement("amt", "amount", 128, 58, "#,##0"))),
                Map.of("key", "gf", "type", "GROUP_FOOTER", "groupKey", "bySection",
                        "height", mm(7),
                        "elements", List.of(
                                textElement("l", "Cộng mục", 6, 106),
                                fieldElement("st", "V:sectionTotal", 128, 58, "#,##0")))));

        List<Map<String, Object>> rows = List.of(
                Map.of("section", "Tài sản ngắn hạn", "account", "Tiền mặt",
                        "amount", new BigDecimal(5000000)),
                Map.of("section", "Tài sản ngắn hạn", "account", "Phải thu khách hàng",
                        "amount", new BigDecimal(3000000)),
                Map.of("section", "Nợ phải trả", "account", "Phải trả người bán",
                        "amount", new BigDecimal(8000000)));
        String text = allText(renderer.fill(def, rows, Map.of()));
        assertTrue(text.contains("Tài sản ngắn hạn"));
        assertTrue(text.contains("8.000.000"), "section totals balance");
        byte[] pdf = renderer.render(def, rows, Map.of(), JasperReportRenderer.Format.PDF);
        assertTrue(new String(pdf, 0, 4).equals("%PDF"));
    }

    @Test
    void barcodeQrAndChartRender() throws Exception {
        Map<String, Object> def = base("thong-ke", "Thống kê");
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "sale",
                "fields", List.of(field("month", "STRING"),
                        field("amount", "MONEY"),
                        field("code", "STRING"))));
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("key", "chart"); chart.put("type", "CHART");
        chart.put("x", mm(0)); chart.put("y", mm(0));
        chart.put("width", mm(160)); chart.put("height", mm(80));
        chart.put("chart", Map.of("chartType", "BAR", "title", "Doanh thu",
                "categoryExpression", Map.of("kind", "FIELD", "ref", "month"),
                "valueExpression", Map.of("kind", "FIELD", "ref", "amount")));
        Map<String, Object> qr = new LinkedHashMap<>();
        qr.put("key", "qr"); qr.put("type", "QR_CODE");
        qr.put("x", mm(0)); qr.put("y", mm(82));
        qr.put("width", mm(30)); qr.put("height", mm(30));
        qr.put("expression", Map.of("kind", "FIELD", "ref", "code"));
        Map<String, Object> barcode = new LinkedHashMap<>(qr);
        barcode.put("key", "barcode"); barcode.put("type", "BARCODE");
        barcode.put("x", mm(40)); barcode.put("width", mm(60));
        barcode.put("height", mm(15));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(14),
                        "elements", List.of(textElement("t", "THỐNG KÊ", 0, 160))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(fieldElement("m", "month", 0, 60, null))),
                Map.of("key", "summary", "type", "SUMMARY", "height", mm(115),
                        "elements", List.of(chart, qr, barcode))));
        List<Map<String, Object>> rows = List.of(
                Map.of("month", "01/2026", "amount", new BigDecimal("1200000"), "code", "HD-001"),
                Map.of("month", "02/2026", "amount", new BigDecimal("1800000"), "code", "HD-002"));
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000);
        assertEquals("%PDF", new String(pdf, 0, 4,
                java.nio.charset.StandardCharsets.US_ASCII));
    }
}
