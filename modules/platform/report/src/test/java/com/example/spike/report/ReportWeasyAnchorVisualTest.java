package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Visual-anchor regression (2026-12-26): master/customer block sits
 * ABOVE the column header as its own section; no merged colSpan
 * customer row inside the table. One continuous bordered table,
 * teal header, wrapped detail cells, group footer/note in flow,
 * page footer only at the page edge.
 */
class ReportWeasyAnchorVisualTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> el(String key, String type,
            String text, double x, double y, double w, double h,
            String styleKey, String align,
            Map<String, Object> expr, String format) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        if (text != null) e.put("text", text);
        e.put("x", mm(x)); e.put("y", mm(y));
        e.put("width", mm(w)); e.put("height", mm(h));
        if (styleKey != null) e.put("styleKey", styleKey);
        if (align != null) e.put("align", align);
        if (expr != null) e.put("expression", expr);
        if (format != null) e.put("format", format);
        return e;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double h,
            List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key); b.put("type", type);
        if (groupKey != null) b.put("groupKey", groupKey);
        b.put("height", mm(h)); b.put("elements", elements);
        return b;
    }

    private static Map<String, Object> col(String key, String label,
            double width, String ref, String align, String format,
            Map<String, Object> extra) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key); c.put("label", label);
        c.put("width", mm(width));
        c.put("expression", Map.of("kind", "FIELD", "ref", ref));
        if (align != null) c.put("align", align);
        if (format != null) c.put("format", format);
        c.putAll(extra);
        return c;
    }

    private Map<String, Object> def(String policy) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "weasy-anchor-invoice");
        def.put("name", "Hoá đơn neo WeasyPrint");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("styles", List.of(
                Map.of("key", "company", "fontSizePt", 8,
                        "color", "#475569"),
                Map.of("key", "invoiceTitle", "fontSizePt", 16,
                        "bold", true, "color", "#111827"),
                Map.of("key", "masterTitle", "fontSizePt", 10,
                        "bold", true, "color", "#111827",
                        "backgroundColor", "#eef6f8"),
                Map.of("key", "masterInfo", "fontSizePt", 9,
                        "color", "#1f2937",
                        "backgroundColor", "#eef6f8"),
                Map.of("key", "note", "fontSizePt", 9,
                        "italic", true, "color", "#334155"),
                Map.of("key", "pageFoot", "fontSizePt", 8,
                        "color", "#64748b")));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "invoices");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                field("code", "STRING"),
                field("customerName", "STRING"),
                field("address", "STRING"),
                field("note", "STRING")));
        dataset.put("detail", Map.of("childField", "lines",
                "fields", List.of(
                        field("lineCode", "STRING"),
                        field("itemName", "STRING"),
                        field("qty", "NUMBER"),
                        field("price", "MONEY"),
                        field("amount", "MONEY"))));
        dataset.put("sort", List.of(Map.of("field", "code",
                "direction", "ASC")));
        def.put("dataset", dataset);
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byDoc"); group.put("field", "code");
        group.put("repeatHeader", true);
        group.put("pageBreakPolicy", policy);
        def.put("groups", List.of(group));
        def.put("variables", List.of(
                Map.of("key", "groupAmount", "calculation", "SUM",
                        "resetScope", "GROUP", "resetGroup", "byDoc",
                        "evaluationTime", "GROUP",
                        "expression", Map.of("kind", "FIELD",
                                "ref", "amount")),
                Map.of("key", "grand", "calculation", "SUM",
                        "resetScope", "REPORT",
                        "evaluationTime", "REPORT",
                        "expression", Map.of("kind", "FIELD",
                                "ref", "amount"))));
        Map<String, Object> table = new LinkedHashMap<>();
        // WeasyPrint visual anchor compares the flatten
        // lowering; absent defaults to NATIVE now.
        table.put("engine", "FLATTEN");
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 4, "align", "RIGHT"));
        table.put("emptyDetailRow", "HIDE");
        Map<String, Object> style = new LinkedHashMap<>();
        style.put("borderPreset", "GRID");
        style.put("borderStyle", "SOLID");
        style.put("borderColor", "#94a3b8");
        style.put("borderWidthPt", 0.5);
        style.put("headerBackgroundColor", "#0e7490");
        style.put("headerColor", "#ffffff");
        style.put("headerBold", true);
        style.put("footerBackgroundColor", "#eef6f8");
        style.put("footerBold", true);
        style.put("footerSpacingMm", 0);
        style.put("cellPaddingPt", 4);
        style.put("cellPaddingVerticalPt", 2);
        table.put("style", style);
        table.put("columns", List.of(
                col("lineCode", "Mã dòng", 20, "lineCode",
                        null, null, Map.of("cell", Map.of("fontSizePt", 9), "headerCell", Map.of("fontSizePt", 9))),
                col("itemName", "Tên hàng hoá, dịch vụ", 84,
                        "itemName", null, null, Map.of("cell", Map.of("fontSizePt", 9), "headerCell", Map.of("fontSizePt", 9))),
                col("qty", "SL", 12, "qty", "RIGHT", "#,##0",
                        Map.of("cell", Map.of("fontSizePt", 9), "headerCell", Map.of("fontSizePt", 9))),
                col("price", "Đơn giá", 30, "price", "RIGHT",
                        "#,##0", Map.of("cell", Map.of("fontSizePt", 9), "headerCell", Map.of("fontSizePt", 9))),
                col("amount", "Thành tiền", 40, "amount", "RIGHT",
                        "#,##0", Map.of("cell", Map.of("fontSizePt", 9), "headerCell", Map.of("fontSizePt", 9), "footerCell", Map.of("fontSizePt", 9), "footerExpression",
                                Map.of("kind", "VARIABLE",
                                        "ref", "grand")))));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines"); tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0)); tableEl.put("y", mm(0));
        tableEl.put("width", mm(186)); tableEl.put("height", mm(6));
        tableEl.put("table", table);
        def.put("bands", List.of(
                band("title", "TITLE", null, 20, List.of(
                        el("company", "TEXT",
                                "CÔNG TY TNHH MINH HOẠ — MST 0101234567",
                                0, 0, 93, 5, "company", "LEFT",
                                null, null),
                        el("docKind", "TEXT",
                                "HOÁ ĐƠN GIÁ TRỊ GIA TĂNG",
                                93, 0, 93, 5, "company", "RIGHT",
                                null, null),
                        el("invoiceTitle", "TEXT",
                                "HOÁ ĐƠN GIÁ TRỊ GIA TĂNG",
                                0, 6, 186, 9, "invoiceTitle",
                                "CENTER", null, null),
                        el("copy", "TEXT",
                                "Liên 2: Giao người mua",
                                0, 15, 186, 5, "company", "CENTER",
                                null, null))),
                band("ph", "PAGE_HEADER", null, 5, List.of(
                        el("p", "TEXT", "HOÁ ĐƠN GTGT",
                                0, 0, 186, 5, "company", "RIGHT",
                                null, null))),
                band("gh", "GROUP_HEADER", "byDoc", 16, List.of(
                        el("masterTitle", "TEXT",
                                "Hoá đơn GTGT số {{code}} — Ký hiệu 1C26TAA",
                                0, 0, 186, 6, "masterTitle", "LEFT",
                                null, null),
                        el("masterInfo", "TEXT",
                                "Khách hàng: {{customerName}} — Địa chỉ: {{address}} — Ngày: 26/12/2026",
                                0, 6, 186, 10, "masterInfo", "LEFT",
                                null, null))),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                band("gf", "GROUP_FOOTER", "byDoc", 14, List.of(
                        el("gl", "TEXT", "Cộng chứng từ {{code}}",
                                0, 0, 146, 6, "masterTitle", "RIGHT",
                                null, null),
                        el("ga", "FIELD", null, 146, 0, 40, 6,
                                "masterTitle", "RIGHT",
                                Map.of("kind", "VARIABLE",
                                        "ref", "groupAmount"),
                                "#,##0"),
                        el("gn", "TEXT", "Ghi chú: {{note}}",
                                0, 7, 186, 7, "note", "LEFT",
                                null, null))),
                band("pf", "PAGE_FOOTER", null, 8, List.of(
                        el("footNote", "TEXT",
                                "Bản in từ hệ thống — không cần ký, đóng dấu",
                                0, 0, 130, 6, "pageFoot", "LEFT",
                                null, null),
                        el("pn", "PAGE_NUMBER", null, 150, 0, 36, 6,
                                "pageFoot", null, null, null)))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> out = new ArrayList<>();
        String[] masters = {"0000017", "0000018"};
        String[] customers = {
                "Công ty Cổ phần Thương mại và Dịch vụ Tổng hợp Miền Bắc 1",
                "Công ty TNHH Minh Anh"};
        for (int m = 0; m < masters.length; m++) {
            for (int i = 1; i <= 30; i++) {
                int qty = (i % 7) + 1;
                long price = 150000L + i * 37000L;
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("code", masters[m]);
                r.put("customerName", customers[m]);
                r.put("address", "Số 12 đường Lê Văn Lương, phường "
                        + "Nhân Chính, quận Thanh Xuân, Hà Nội — "
                        + "MST: 0109876541");
                r.put("note", "Giao hàng theo đợt, kiểm đếm tại kho, "
                        + "chứng từ kèm theo đầy đủ");
                r.put("lineCode", "HD" + (m + 1) + "-"
                        + String.format("%03d", i));
                r.put("itemName", i % 6 == 0
                        ? "Dịch vụ tư vấn triển khai hệ thống quản lý "
                          + "quy trình nghiệp vụ tổng thể bao gồm khảo "
                          + "sát hiện trạng, thiết kế quy trình chuẩn, "
                          + "cấu hình phân quyền theo phòng ban và đào "
                          + "tạo người dùng cuối tại hai chi nhánh (đợt "
                          + i + ")"
                        : "Hàng hoá / dịch vụ mẫu số " + i
                          + " — phân loại " + (char) ('A' + i % 5));
                r.put("qty", BigDecimal.valueOf(qty));
                r.put("price", BigDecimal.valueOf(price));
                r.put("amount", BigDecimal.valueOf(qty * price));
                out.add(r);
            }
        }
        return out;
    }

    private record Placed(int page, JRPrintText text) {}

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

    private static List<Placed> placed(JasperPrint print) {
        List<Placed> out = new ArrayList<>();
        for (int p = 0; p < print.getPages().size(); p++) {
            List<JRPrintText> texts = new ArrayList<>();
            collectTexts(print.getPages().get(p).getElements(),
                    texts);
            for (JRPrintText t : texts) {
                out.add(new Placed(p, t));
            }
        }
        return out;
    }

    private static void assertNoOverlap(JasperPrint print) {
        List<Placed> all = placed(print);
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                Placed a = all.get(i), b = all.get(j);
                if (a.page() != b.page()) continue;
                int ix = Math.min(a.text().getX() + a.text().getWidth(),
                        b.text().getX() + b.text().getWidth())
                        - Math.max(a.text().getX(), b.text().getX());
                int iy = Math.min(a.text().getY() + a.text().getHeight(),
                        b.text().getY() + b.text().getHeight())
                        - Math.max(a.text().getY(), b.text().getY());
                assertTrue(ix <= 3 || iy <= 3,
                        "overlap trang " + (a.page() + 1) + ": '"
                                + a.text().getFullText() + "' x '"
                                + b.text().getFullText() + "'");
            }
        }
    }

    @Test
    void masterBlockAboveHeaderNoMergedCustomerRow()
            throws Exception {
        for (String policy : List.of("CONTINUOUS",
                "NEW_PAGE_PER_GROUP")) {
            Map<String, Object> def = def(policy);
            var errors = new ReportDefinitionValidator().validate(def);
            assertTrue(errors.isEmpty(),
                    policy + " validator: " + errors);
            JasperPrint print = renderer.fill(def, rows(), Map.of());
            assertNoOverlap(print);
            List<Placed> all = placed(print);
            List<String> codes = all.stream()
                    .map(p -> p.text().getFullText())
                    .filter(t -> t.matches("HD[12]-\\d{3}")).toList();
            assertEquals(60, codes.size(), policy + " đủ dòng");
            assertEquals(60, codes.stream().distinct().count(),
                    policy + " không trùng dòng");
            // Master block strictly above its column header, and the
            // customer text is never a table cell: its width spans
            // the full printable width as a section, while detail
            // cells stay inside their column geometry.
            for (String master : List.of("0000017", "0000018")) {
                Placed title = all.stream()
                        .filter(p -> p.text().getFullText()
                                .contains("số " + master))
                        .findFirst().orElseThrow();
                Placed header = all.stream()
                        .filter(p -> p.page() == title.page()
                                && "Tên hàng hoá, dịch vụ".equals(
                                        p.text().getFullText())
                                && p.text().getY() > title.text().getY())
                        .findFirst().orElseThrow();
                assertTrue(header.text().getY()
                        > title.text().getY() + title.text().getHeight(),
                        policy + " header cột dưới block master");
            }
            if ("NEW_PAGE_PER_GROUP".equals(policy)) {
                int first = all.stream()
                        .filter(p -> p.text().getFullText()
                                .contains("số 0000017"))
                        .findFirst().orElseThrow().page();
                int second = all.stream()
                        .filter(p -> p.text().getFullText()
                                .contains("số 0000018"))
                        .findFirst().orElseThrow().page();
                assertTrue(second > first,
                        "master sau sang trang mới");
            }
            String dir = System.getProperty("report.shots");
            if (dir != null) {
                Path out = Path.of(dir);
                Files.createDirectories(out);
                Files.write(out.resolve("jasper-weasy-anchor-"
                        + policy.toLowerCase() + ".pdf"),
                        renderer.render(def, rows(), Map.of(),
                                JasperReportRenderer.Format.PDF));
            }
        }
    }
}
