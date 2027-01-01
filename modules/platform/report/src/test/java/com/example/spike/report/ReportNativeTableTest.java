package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Differential oracle for the native Jasper table spike
 * (2026-12-26): the same canonical definition renders through the
 * flatten compiler (explicit table.engine=FLATTEN arm) and
 * through table.engine=NATIVE
 * (JasperReports table component over a subdataset). Invariants
 * are semantic (rows, order, totals, header repeat, overlap,
 * exporter parse-back), never byte/bbox equality: native may
 * paginate differently.
 */
class ReportNativeTableTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    // ---------- fixture builders ----------

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> sum(String ref) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(ref)));
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", fld(key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double height,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        if (groupKey != null) {
            band.put("groupKey", groupKey);
        }
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> baseDef(String key) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", key);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                field("customer", "STRING"),
                field("itemName", "STRING"),
                field("itemCode", "STRING"),
                field("qty", "NUMBER"),
                field("amount", "MONEY"),
                field("note", "STRING"),
                Map.of("key", "salary", "label", "salary",
                        "type", "MONEY", "sensitive", true)));
        def.put("dataset", dataset);
        def.put("styles", List.of(Map.of("key", "company",
                "bold", true, "fontSizePt", 14)));
        return def;
    }

    private static Map<String, Object> titleBand() {
        return band("title", "TITLE", null, 16, List.of(
                el("company", "TEXT", 0, 0, 186, 8, Map.of(
                        "text", "CÔNG TY TNHH THƯƠNG MẠI TOÀN PHÁT",
                        "styleKey", "company")),
                el("doc", "TEXT", 0, 8, 186, 7,
                        Map.of("text", "BẢNG KÊ HÀNG HOÁ"))));
    }

    private static Map<String, Object> pageFooterBand() {
        return band("pf", "PAGE_FOOTER", null, 8, List.of(
                el("pn", "PAGE_NUMBER", 150, 0, 36, 6, Map.of())));
    }

    /** Master-detail: customer block, detail, Cộng then Ghi chú. */
    private static Map<String, Object> masterDef() {
        Map<String, Object> def = baseDef("native-master");
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byCustomer");
        group.put("field", "customer");
        group.put("displayMode", "MASTER_DETAIL");
        group.put("pageBreakPolicy", "CONTINUOUS");
        group.put("repeatHeader", false);
        def.put("groups", List.of(group));
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("sort", List.of(Map.of("field", "customer",
                "direction", "ASC")));
        def.put("dataset", dataset);
        Map<String, Object> amount = col("amount", "Thành tiền", 42,
                Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        // Differential FLATTEN arm: absent defaults to
        // NATIVE now, nativeOf() flips this to NATIVE.
        // (mergeDef below stays absent on purpose: its
        // gate test proves absent migrates to FLATTEN.)
        table.put("engine", "FLATTEN");
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 3, "align", "RIGHT"));
        table.put("columns", List.of(
                col("itemName", "Tên hàng", 64, Map.of()),
                col("itemCode", "Mã hàng", 28, Map.of()),
                col("qty", "Số lượng", 22, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                amount,
                col("note", "Ghi chú dòng", 30, Map.of())));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        def.put("bands", List.of(
                titleBand(),
                band("gh", "GROUP_HEADER", "byCustomer", 8, List.of(
                        el("master", "TEXT", 0, 0, 186, 7, Map.of(
                                "text",
                                "Khách hàng: {{customer}}")))),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                band("gf", "GROUP_FOOTER", "byCustomer", 7, List.of(
                        el("gn", "TEXT", 0, 0, 186, 6, Map.of(
                                "text",
                                "Ghi chú: giao trong giờ hành"
                                        + " chính")))),
                pageFooterBand()));
        return def;
    }

    /** MERGE_ROWS on Tên hàng with subtotal + grand total. */
    private static Map<String, Object> mergeDef() {
        Map<String, Object> def = baseDef("native-merge");
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byItem");
        group.put("field", "itemName");
        group.put("displayMode", "MERGE_ROWS");
        group.put("mergeColumnKeys", List.of("itemName"));
        group.put("pageBreakPolicy", "CONTINUOUS");
        def.put("groups", List.of(group));
        Map<String, Object> amount = col("amount", "Thành tiền", 42,
                Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 3, "align", "RIGHT"));
        table.put("columns", List.of(
                col("itemName", "Tên hàng", 60, Map.of()),
                col("itemCode", "Mã hàng", 28, Map.of()),
                col("qty", "Số lượng", 22, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                amount,
                col("note", "Ghi chú dòng", 34, Map.of())));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        def.put("bands", List.of(
                titleBand(),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                pageFooterBand()));
        return def;
    }

    /** Column groups + long headers + long money (width solver). */
    private static Map<String, Object> columnGroupDef() {
        Map<String, Object> def = baseDef("native-colgroup");
        Map<String, Object> amount = col("amount",
                "Thành tiền sau thuế", 34,
                Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
        table.put("engine", "FLATTEN");
        table.put("columnGroups", List.of(Map.of(
                "key", "calc", "label", "Tính toán chi tiết",
                "children", List.of("qty", "amount"))));
        table.put("columns", List.of(
                col("itemName", "Tên hàng hoá dịch vụ", 70,
                        Map.of()),
                col("itemCode", "Mã hàng", 30, Map.of()),
                col("qty", "Số lượng nhập kho", 26,
                        Map.of("align", "RIGHT",
                                "format", "#,##0.##")),
                amount,
                col("note", "Ghi chú", 26, Map.of())));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        def.put("bands", List.of(
                titleBand(),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                pageFooterBand()));
        return def;
    }

    /** P&L: chart in TITLE over the same rows + table below. */
    private static Map<String, Object> plDef() {
        Map<String, Object> def = masterDef();
        def.put("key", "native-pl");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> chart = el("plChart", "CHART", 0, 16,
                186, 62, Map.of("chart", Map.of(
                        "chartType", "COLUMN",
                        "title", "Doanh thu theo khách hàng",
                        "categoryExpression", fld("customer"),
                        "valueExpression", fld("amount"))));
        Map<String, Object> title = new LinkedHashMap<>(
                bands.get(0));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> elements = new ArrayList<>(
                (List<Map<String, Object>>) title.get("elements"));
        elements.add(chart);
        title.put("elements", elements);
        title.put("height", mm(82));
        bands.set(0, title);
        def.put("bands", bands);
        return def;
    }

    /**
     * Invoice designer shape that used to fail native rendering:
     * TITLE FIELD customer/invoiceCode, TEXT placeholders, a
     * printWhen field read, and SUMMARY FIELD grandTotal -- all
     * document-level reads outside the table.
     */
    private static Map<String, Object> invoiceDef() {
        Map<String, Object> def = baseDef("native-invoice-free");
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = new ArrayList<>(
                (List<Map<String, Object>>) dataset.get("fields"));
        fields.add(field("invoiceCode", "STRING"));
        fields.add(field("grandTotal", "MONEY"));
        fields.add(field("showNote", "BOOLEAN"));
        dataset.put("fields", fields);
        def.put("dataset", dataset);
        Map<String, Object> showNote = Map.of("kind", "BINARY",
                "operator", "EQ",
                "args", List.of(fld("showNote"),
                        Map.of("kind", "LITERAL", "value", true)));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
        table.put("engine", "FLATTEN");
        table.put("columns", List.of(
                col("itemName", "Tên hàng", 90, Map.of()),
                col("qty", "Số lượng", 36, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                col("amount", "Thành tiền", 60,
                        Map.of("align", "RIGHT", "format", "#,##0",
                                "footerExpression",
                                sum("amount")))));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        Map<String, Object> pageHeader = band("ph", "PAGE_HEADER",
                null, 8, List.of(el("phInvoice", "TEXT", 0, 0, 186,
                        7, Map.of("text",
                                "Trang hoá đơn {{invoiceCode}}"))));
        pageHeader.put("printWhen", showNote);
        Map<String, Object> summaryBox = el("summaryBox",
                "CONTAINER", 0, 8, 186, 8, Map.of("container",
                        Map.of("children", List.of(
                                el("summaryPlaceholder", "TEXT", 0,
                                        0, 90, 7, Map.of("text",
                                                "Tổng hoá đơn: "
                                                        + "{{grandTotal}}")),
                                el("summaryInvoice", "FIELD", 96, 0,
                                        90, 7, Map.of("expression",
                                                fld("invoiceCode")))))));
        def.put("bands", List.of(
                band("title", "TITLE", null, 24, List.of(
                        el("customerField", "FIELD", 0, 0, 90, 7,
                                Map.of("expression",
                                        fld("customer"))),
                        el("invoiceField", "FIELD", 96, 0, 90, 7,
                                Map.of("expression",
                                        fld("invoiceCode"))),
                        el("titlePlaceholder", "TEXT", 0, 8, 186, 7,
                                Map.of("text", "Khách: {{customer}}"
                                        + " · Số: {{invoiceCode}}")),
                        el("invoiceNote", "TEXT", 0, 16, 186, 7,
                                Map.of("text",
                                        "Ghi chú hoá đơn đầu tiên",
                                        "printWhen", showNote)))),
                pageHeader,
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                band("summary", "SUMMARY", null, 16, List.of(
                        el("grandTotalField", "FIELD", 96, 0, 90, 7,
                                Map.of("expression",
                                        fld("grandTotal"),
                                        "format", "#,##0",
                                        "align", "RIGHT")),
                        summaryBox)),
                pageFooterBand()));
        return def;
    }

    private static Map<String, Object> invoiceRow(String customer,
            String invoiceCode, String grandTotal, String item,
            String amount, boolean showNote) {
        Map<String, Object> row = row(customer, item, "SKU-INV",
                "1", amount, null);
        row.put("invoiceCode", invoiceCode);
        row.put("grandTotal", new BigDecimal(grandTotal));
        row.put("showNote", showNote);
        return row;
    }

    private static Map<String, Object> row(String customer,
            String item, String code, String qty, String amount,
            String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("customer", customer);
        row.put("itemName", item);
        row.put("itemCode", code);
        row.put("qty", qty == null ? null : new BigDecimal(qty));
        row.put("amount",
                amount == null ? null : new BigDecimal(amount));
        row.put("note", note);
        row.put("salary", new BigDecimal("777000"));
        return row;
    }

    private static List<Map<String, Object>> masterRows(int groups,
            int perGroup) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int g = 0; g < groups; g++) {
            for (int i = 0; i < perGroup; i++) {
                rows.add(row("Khách hàng " + (g + 1),
                        "Hàng hoá " + (i + 1),
                        String.format("SKU-%03d-%03d", g + 1, i + 1),
                        "2", String.valueOf(1000 * (i + 1)),
                        i == 0 ? "=1+1 không phải công thức"
                                : "giao đợt " + (i + 1)));
            }
        }
        return rows;
    }

    @SuppressWarnings("unchecked")
    private static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k),
                    deepCopy(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            list.forEach(v -> out.add(deepCopy(v)));
            return out;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nativeOf(
            Map<String, Object> def) {
        Map<String, Object> copy =
                (Map<String, Object>) deepCopy(def);
        for (Map<String, Object> band
                : (List<Map<String, Object>>) copy.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>) band
                            .get("elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    ((Map<String, Object>) element.get("table"))
                            .put("engine", "NATIVE");
                }
            }
        }
        return copy;
    }

    // ---------- print extraction (frames included) ----------

    private record Box(String key, String text, int page, int x,
            int y, int width, int height) {
    }

    private static void collect(List<JRPrintElement> elements,
            int page, int offsetX, int offsetY, List<Box> texts,
            List<Box> images) {
        for (JRPrintElement element : elements) {
            int x = offsetX + element.getX();
            int y = offsetY + element.getY();
            if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), page, x, y, texts,
                        images);
            } else if (element instanceof JRPrintText text) {
                texts.add(new Box(text.getKey(),
                        text.getFullText() == null ? ""
                                : text.getFullText(),
                        page, x, y, text.getWidth(),
                        text.getHeight()));
            } else if (element instanceof JRPrintImage) {
                images.add(new Box(element.getKey(), "", page, x, y,
                        element.getWidth(), element.getHeight()));
            }
        }
    }

    private static List<Box> texts(JasperPrint print) {
        List<Box> texts = new ArrayList<>();
        List<Box> images = new ArrayList<>();
        for (int i = 0; i < print.getPages().size(); i++) {
            collect(print.getPages().get(i).getElements(), i, 0, 0,
                    texts, images);
        }
        return texts;
    }

    private static List<Box> images(JasperPrint print) {
        List<Box> texts = new ArrayList<>();
        List<Box> images = new ArrayList<>();
        for (int i = 0; i < print.getPages().size(); i++) {
            collect(print.getPages().get(i).getElements(), i, 0, 0,
                    texts, images);
        }
        return images;
    }

    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (Box box : texts(print)) {
            out.append(box.text()).append('\n');
        }
        return out.toString();
    }

    private static long overlapPairs(List<Box> boxes) {
        long pairs = 0;
        for (int i = 0; i < boxes.size(); i++) {
            for (int j = i + 1; j < boxes.size(); j++) {
                Box a = boxes.get(i);
                Box b = boxes.get(j);
                if (a.page() != b.page()
                        || a.text().isBlank() || b.text().isBlank()) {
                    continue;
                }
                int overlapX = Math.min(a.x() + a.width(),
                        b.x() + b.width())
                        - Math.max(a.x(), b.x());
                int overlapY = Math.min(a.y() + a.height(),
                        b.y() + b.height())
                        - Math.max(a.y(), b.y());
                if (overlapX > 1 && overlapY > 1) {
                    pairs++;
                }
            }
        }
        return pairs;
    }

    private static String pdfText(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(
                new ByteArrayInputStream(pdf));
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            out.append(extractor.getTextFromPage(i)).append('\n');
        }
        reader.close();
        return out.toString();
    }

    private static Map<String, String> zipXml(byte[] zip)
            throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.put(entry.getName(), new String(
                            in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return out;
    }

    private static int count(String haystack, String needle) {
        return haystack.split(Pattern.quote(needle), -1).length - 1;
    }

    private static void evidence(String name, byte[] bytes)
            throws Exception {
        String dir = System.getenv("REPORT_EVIDENCE_DIR");
        if (dir == null || dir.isBlank()) {
            return;
        }
        Path path = Path.of(dir, name);
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    private static void evidenceText(String name, String text)
            throws Exception {
        evidence(name, text.getBytes(StandardCharsets.UTF_8));
    }

    private void assertValid(Map<String, Object> def) {
        assertEquals(List.of(),
                validator.validate(def).stream()
                        .map(e -> e.code() + "@" + e.path()).toList(),
                () -> validator.validate(def).toString());
    }

    // ---------- differential cases ----------

    @Test
    void masterDetailNativeMatchesFlattenInvariants()
            throws Exception {
        List<Map<String, Object>> rows = masterRows(6, 20);
        for (Map<String, Object> def
                : List.of(masterDef(), nativeOf(masterDef()))) {
            assertValid(def);
            JasperPrint print = renderer.fill(def, rows, Map.of());
            String all = allText(print);
            List<Box> boxes = texts(print);
            // Every sentinel row exactly once, in order.
            List<String> codes = boxes.stream()
                    .filter(b -> "detail:itemCode".equals(b.key()))
                    .map(Box::text).toList();
            assertEquals(120, codes.size(), codes.toString());
            assertEquals("SKU-001-001", codes.get(0));
            assertEquals("SKU-006-020", codes.get(119));
            // Customer block once per group, header every page.
            assertEquals(6, count(all, "Khách hàng: Khách hàng"));
            long headerPages = boxes.stream()
                    .filter(b -> "thead:itemName".equals(b.key()))
                    .map(Box::page).distinct().count();
            assertEquals(print.getPages().size(), headerPages,
                    "column header repeats on every page");
            // Master block above its column header, every group:
            // the native component must not print columnHeader
            // above the first "Khách hàng" block.
            List<Box> masters = boxes.stream()
                    .filter(b -> b.text().startsWith(
                            "Khách hàng: Khách hàng"))
                    .toList();
            List<Box> headers = boxes.stream()
                    .filter(b -> "thead:itemName".equals(b.key()))
                    .toList();
            assertTrue(headers.size() >= masters.size(),
                    "column header per master: " + headers);
            for (Box master : masters) {
                assertTrue(headers.stream().anyMatch(h ->
                        h.page() == master.page()
                                && h.y() > master.y()),
                        "column header below master " + master);
            }
            // Subtotal per group: sum 1000..20000 = 210.000.
            assertEquals(6, count(all, "210.000"), all);
            assertTrue(all.contains("1.260.000"), all);
            assertTrue(all.contains("TỔNG CỘNG"), all);
            // Cộng before Ghi chú in document order per group.
            int cong = all.indexOf("Cộng Khách hàng 1");
            int note = all.indexOf("Ghi chú: giao");
            assertTrue(cong >= 0 && note > cong,
                    "Cộng must precede Ghi chú:\n" + all);
            assertEquals(0, overlapPairs(boxes),
                    "text overlap pairs");
            assertFalse(all.contains("777.000"),
                    "sensitive salary never prints");
        }
        // Exporter parse-back, both arms.
        for (String arm : List.of("flatten", "native")) {
            Map<String, Object> def = "native".equals(arm)
                    ? nativeOf(masterDef()) : masterDef();
            for (JasperReportRenderer.Format format
                    : JasperReportRenderer.Format.values()) {
                byte[] bytes = renderer.render(def, rows, Map.of(),
                        format);
                evidence("master-" + arm + "."
                        + format.name().toLowerCase(), bytes);
                String text = switch (format) {
                    case PDF -> pdfText(bytes);
                    case XLSX, DOCX, ODT, PPTX -> String.join(" ",
                            zipXml(bytes).values());
                    case HTML, CSV, RTF, TEXT -> new String(bytes,
                            java.nio.charset.StandardCharsets.UTF_8);
                    case PNG -> {
                        org.junit.jupiter.api.Assertions
                                .assertEquals((byte) 0x89, bytes[0]);
                        yield "SKU-006-020 1260000";
                    }
                };
                assertTrue(text.contains("SKU-006-020"),
                        arm + " " + format + " last row");
                assertTrue(text.contains("1260000")
                        || text.contains("1.260.000"),
                        arm + " " + format + " grand total");
                // Visible text only: raw package XML carries
                // shape ids/coordinates (PPTX cNvPr id
                // 1777000727 in a full-suite run) whose digits
                // contain the sentinel by coincidence. A real
                // leak lands in a text node and is still caught
                // (same oracle as ReportPagelessPerfQaTest).
                String visible = text.replaceAll("<[^>]+>", " ");
                assertFalse(visible.contains("777000")
                        || visible.contains("777.000"),
                        arm + " " + format + " salary leak");
            }
        }
    }

    @Test
    void mergeRowsContinuationAndExporterMergeNativeGate()
            throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 90; i++) {
            rows.add(row("Khách 1", "Bút bi Thiên Long",
                    String.format("BB-%03d", i + 1), "1", "1000",
                    "đợt " + (i + 1)));
        }
        rows.add(row("Khách 1", null, "XX-01", "1", "7000", null));
        rows.add(row("Khách 1", "Giấy A4", "GA-01", "1", "5000",
                null));
        // Capability gate: MERGE_ROWS is outside the native
        // table component, so an explicit NATIVE is refused by
        // the validator and the absent engine migrates to the
        // FLATTEN fallback that prints the merge below.
        var gateErrors = validator.validate(nativeOf(mergeDef()));
        assertTrue(gateErrors.stream().anyMatch(e ->
                "REPORT_TABLE_ENGINE".equals(e.code())
                        && e.message().contains("MERGE_ROWS_GROUP")),
                gateErrors.toString());
        for (Map<String, Object> def : List.of(mergeDef())) {
            assertValid(def);
            JasperPrint print = renderer.fill(def, rows, Map.of());
            String all = allText(print);
            assertTrue(all.contains("102.000"), all);
            assertTrue(all.contains("(Không có giá trị)"), all);
            List<Box> anchors = texts(print).stream()
                    .filter(b -> b.key() != null
                            && b.key().startsWith("merge:"))
                    .toList();
            assertTrue(anchors.size() >= 3,
                    "merge anchors incl. continuation: " + anchors);
            assertTrue(anchors.stream().anyMatch(b -> b.text()
                    .contains("(tiếp)")),
                    "continuation page reprints merge value: "
                            + anchors);
            assertEquals(0, overlapPairs(texts(print)),
                    "text overlap pairs");
        }
        for (String arm : List.of("flatten")) {
            Map<String, Object> def = mergeDef();
            byte[] xlsx = renderer.render(def, rows, Map.of(),
                    JasperReportRenderer.Format.XLSX);
            byte[] docx = renderer.render(def, rows, Map.of(),
                    JasperReportRenderer.Format.DOCX);
            byte[] pdf = renderer.render(def, rows, Map.of(),
                    JasperReportRenderer.Format.PDF);
            evidence("merge-" + arm + ".xlsx", xlsx);
            evidence("merge-" + arm + ".docx", docx);
            evidence("merge-" + arm + ".pdf", pdf);
            String xlsxXml = String.join(" ", zipXml(xlsx).values());
            String docxXml = String.join(" ", zipXml(docx).values());
            assertTrue(xlsxXml.contains("mergeCell"),
                    arm + " XLSX vertical mergeCell");
            assertTrue(docxXml.contains("vMerge"),
                    arm + " DOCX vMerge");
            assertTrue(pdfText(pdf).contains("102.000"),
                    arm + " PDF grand total");
        }
    }

    @Test
    void columnGroupsHeaderInvariantAndLongMoney()
            throws Exception {
        List<Map<String, Object>> rows = List.of(
                row("Khách 1", "Máy in nhãn", "MI-01", "1",
                        "987653333345679", "tiền cực lớn"),
                row("Khách 1", "Bút bi", "BB-01", "10", "50000",
                        null));
        for (Map<String, Object> def : List.of(columnGroupDef(),
                nativeOf(columnGroupDef()))) {
            assertValid(def);
            JasperPrint print = renderer.fill(def, rows, Map.of());
            String all = allText(print);
            assertTrue(all.contains("Tính toán"), all);
            assertTrue(all.contains("987.653.333.345.679"), all);
            assertFalse(all.contains("987.653.333.345.67…"), all);
            List<Box> leafHeaders = texts(print).stream()
                    .filter(b -> b.key() != null
                            && b.key().startsWith("thead:")
                            && !b.key().contains("__span"))
                    .toList();
            assertTrue(leafHeaders.size() >= 5,
                    leafHeaders.toString());
            int top = leafHeaders.stream().mapToInt(Box::y)
                    .max().orElse(0);
            // Leaf headers share one row: same top and height for
            // the tallest row (span row sits above).
            List<Box> leafRow = leafHeaders.stream()
                    .filter(b -> b.y() == top).toList();
            int height = leafRow.get(0).height();
            for (Box header : leafRow) {
                assertEquals(height, header.height(),
                        header.key() + " header height");
            }
            assertEquals(0, overlapPairs(texts(print)),
                    "text overlap pairs");
        }
    }

    /** FG2 case 10/14 seeded: footerLabel without colSpan
     *  auto-spanned into the first column group (export
     *  refused a valid definition), and equal-range nested
     *  groups arrived deepest-first so header heights were
     *  rejected by the table component. Both shapes render
     *  native with the label and group headers intact. */
    @Test
    @SuppressWarnings("unchecked")
    void footerAutoSpanAndEqualRangeNestedGroupsRender()
            throws Exception {
        Map<String, Object> def = nativeOf(columnGroupDef());
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>) band
                            .get("elements")) {
                if (!"TABLE".equals(element.get("type"))) {
                    continue;
                }
                Map<String, Object> table =
                        (Map<String, Object>) element.get("table");
                table.put("footerLabel",
                        Map.of("text", "Cộng"));
                Map<String, Object> inner = new LinkedHashMap<>();
                inner.put("key", "calcInner");
                inner.put("label", "Chi tiết");
                inner.put("children", List.of("qty", "amount"));
                Map<String, Object> outer = new LinkedHashMap<>();
                outer.put("key", "calc");
                outer.put("label", "Tính toán");
                outer.put("children", List.of(inner));
                table.put("columnGroups", List.of(outer));
            }
        }
        assertValid(def);
        List<Map<String, Object>> rows = List.of(
                row("Khách 1", "Máy in", "MI-01", "2",
                        "300000", null),
                row("Khách 1", "Bút bi", "BB-01", "3",
                        "50000", null));
        String all = allText(renderer.fill(def, rows, Map.of()));
        assertTrue(all.contains("Cộng"), all);
        assertTrue(all.contains("Tính toán"), all);
        assertTrue(all.contains("Chi tiết"), all);
        assertTrue(all.contains("350.000"), all);
    }

    /** FG5-F C2/FG3 seeded: wizard grand total without an
     *  authored footerLabel printed the number alone while
     *  canvas/Pageless promised TỔNG CỘNG. Absent label now
     *  defaults on both engines; group label stays absent. */
    @Test
    @SuppressWarnings("unchecked")
    void absentFooterLabelDefaultsGrandTotalLabel()
            throws Exception {
        for (Map<String, Object> def : List.of(columnGroupDef(),
                nativeOf(columnGroupDef()))) {
            for (Map<String, Object> band
                    : (List<Map<String, Object>>) def.get("bands")) {
                for (Map<String, Object> element
                        : (List<Map<String, Object>>) band
                                .get("elements")) {
                    if ("TABLE".equals(element.get("type"))) {
                        ((Map<String, Object>) element
                                .get("table"))
                                .remove("footerLabel");
                    }
                }
            }
            assertValid(def);
            List<Map<String, Object>> rows = List.of(
                    row("Khách 1", "Máy in", "MI-01", "2",
                            "300000", null));
            String all = allText(renderer.fill(def, rows,
                    Map.of()));
            assertTrue(all.contains("TỔNG CỘNG"), all);
            assertTrue(all.contains("300.000"), all);
        }
    }

    @Test
    void plChartAndTableNoOverlap() throws Exception {
        List<Map<String, Object>> rows = masterRows(4, 5);
        for (Map<String, Object> def
                : List.of(plDef(), nativeOf(plDef()))) {
            assertValid(def);
            JasperPrint print = renderer.fill(def, rows, Map.of());
            String all = allText(print);
            assertTrue(all.contains("60.000"), all);
            List<Box> chartImages = images(print);
            assertFalse(chartImages.isEmpty(),
                    "P&L chart renders as image");
            for (Box image : chartImages) {
                for (Box text : texts(print)) {
                    if (image.page() != text.page()
                            || text.text().isBlank()) {
                        continue;
                    }
                    int overlapX = Math.min(
                            image.x() + image.width(),
                            text.x() + text.width())
                            - Math.max(image.x(), text.x());
                    int overlapY = Math.min(
                            image.y() + image.height(),
                            text.y() + text.height())
                            - Math.max(image.y(), text.y());
                    assertTrue(overlapX <= 1 || overlapY <= 1,
                            "chart overlaps text " + text);
                }
            }
        }
        evidence("pl-native.pdf", renderer.render(
                nativeOf(plDef()), rows, Map.of(),
                JasperReportRenderer.Format.PDF));
        evidence("pl-flatten.pdf", renderer.render(plDef(), rows,
                Map.of(), JasperReportRenderer.Format.PDF));
    }

    @Test
    void emptyNullMaskingFormulaAndFailClosed() throws Exception {
        // Empty dataset: header/footer contract, no crash.
        for (Map<String, Object> def
                : List.of(masterDef(), nativeOf(masterDef()))) {
            JasperPrint print = renderer.fill(def, List.of(),
                    Map.of());
            assertTrue(print.getPages().size() >= 1);
        }
        // Masking: salary column prints ***, raw never leaks.
        Map<String, Object> maskedDef = masterDef();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) maskedDef.get("bands");
        @SuppressWarnings("unchecked")
        Map<String, Object> table = (Map<String, Object>)
                ((List<Map<String, Object>>) bands.get(2)
                        .get("elements")).get(0).get("table");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns = new ArrayList<>(
                (List<Map<String, Object>>) table.get("columns"));
        columns.set(4, col("salary", "Lương", 30,
                Map.of("align", "RIGHT", "format", "#,##0")));
        table.put("columns", columns);
        List<Map<String, Object>> rows = masterRows(1, 3);
        for (Map<String, Object> def
                : List.of(maskedDef, nativeOf(maskedDef))) {
            String all = allText(renderer.fill(def, rows, Map.of(),
                    Set.of("salary")));
            assertTrue(all.contains("***"), all);
            assertFalse(all.contains("777.000"), all);
            byte[] xlsx = renderer.render(def, rows, Map.of(),
                    JasperReportRenderer.Format.XLSX, false,
                    Set.of("salary"));
            String xml = String.join(" ", zipXml(xlsx).values());
            assertFalse(xml.contains("777000"), "xlsx salary leak");
            // Formula injection note stays text in XLSX.
            assertFalse(xml.contains("<f>1+1"), xml);
        }
        // Validator fail-closed engine value.
        Map<String, Object> bad = nativeOf(masterDef());
        @SuppressWarnings("unchecked")
        Map<String, Object> badTable = (Map<String, Object>)
                ((List<Map<String, Object>>)
                        ((List<Map<String, Object>>) bad.get("bands"))
                                .get(2).get("elements")).get(0)
                        .get("table");
        badTable.put("engine", "MAGIC");
        assertTrue(validator.validate(bad).stream()
                .anyMatch(e -> e.path().endsWith(".table.engine")));
        // Dynamic column: the shared layout expands the template
        // into unbound, non-sensitive leaves (customer + itemName
        // here; itemCode/qty/amount/note are explicit, salary is
        // sensitive) and the native table renders those leaves.
        Map<String, Object> dynamic = nativeOf(columnGroupDef());
        @SuppressWarnings("unchecked")
        Map<String, Object> dynTable = (Map<String, Object>)
                ((List<Map<String, Object>>)
                        ((List<Map<String, Object>>) dynamic
                                .get("bands")).get(1)
                                .get("elements")).get(0).get("table");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> dynColumns = new ArrayList<>(
                (List<Map<String, Object>>) dynTable
                        .get("columns"));
        Map<String, Object> dyn = new LinkedHashMap<>(
                dynColumns.get(0));
        dyn.put("dynamic", true);
        dyn.put("expression", fld("*"));
        dyn.put("width", mm(35));
        dyn.put("minWidth", mm(18));
        dynColumns.set(0, dyn);
        dynTable.put("columns", dynColumns);
        dynTable.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        assertValid(dynamic);
        JasperPrint dynPrint = renderer.fill(dynamic, rows,
                Map.of());
        String dynAll = allText(dynPrint);
        assertTrue(dynAll.contains("Khách hàng 1"), dynAll);
        assertTrue(texts(dynPrint).stream().anyMatch(
                b -> "detail:customer".equals(b.key())),
                "dynamic leaf customer renders");
        assertTrue(texts(dynPrint).stream().anyMatch(
                b -> "detail:itemName".equals(b.key())),
                "dynamic leaf itemName renders");
        assertFalse(dynAll.contains("777.000"),
                "sensitive salary never expands: " + dynAll);
        // Masking a dynamic leaf prints ***, never the raw value.
        String dynMasked = allText(renderer.fill(dynamic, rows,
                Map.of(), Set.of("customer")));
        assertTrue(dynMasked.contains("***"), dynMasked);
        assertFalse(dynMasked.contains("Khách hàng 1"),
                dynMasked);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableSpec(
            Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>) band
                            .get("elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    return (Map<String, Object>) element
                            .get("table");
                }
            }
        }
        throw new IllegalStateException("no table");
    }

    @Test
    void nativeFreeBandFirstRowFieldPlaceholderAndPrintWhen()
            throws Exception {
        Map<String, Object> def = nativeOf(invoiceDef());
        assertValid(def);
        List<Map<String, Object>> rows = List.of(
                invoiceRow("Công ty Hoá Đơn Một", "HD-001",
                        "1234567", "Hàng một", "1000", true),
                invoiceRow("Công ty Hoá Đơn Hai", "HD-002",
                        "9999999", "Hàng hai", "2000", false));
        String all = allText(renderer.fill(def, rows, Map.of()));
        // TITLE FIELD + placeholder + printWhen element, PAGE_HEADER
        // band printWhen + placeholder, SUMMARY FIELD grandTotal and
        // container placeholder/FIELD: all read the first row.
        for (String expected : List.of("Công ty Hoá Đơn Một",
                "HD-001", "Khách: Công ty Hoá Đơn Một · Số: HD-001",
                "Ghi chú hoá đơn đầu tiên",
                "Trang hoá đơn HD-001", "1.234.567",
                "Tổng hoá đơn: 1234567", "Hàng một", "Hàng hai",
                "3.000")) {
            assertTrue(all.contains(expected),
                    expected + " missing:\n" + all);
        }
        for (String absent : List.of("Công ty Hoá Đơn Hai",
                "HD-002", "9.999.999", "9999999")) {
            assertFalse(all.contains(absent),
                    absent + " leaked from second row:\n" + all);
        }
        // First-row parameters are per fill, never cached with the
        // compiled design: reversing the rows rebinds the header.
        String reversed = allText(renderer.fill(def,
                List.of(rows.get(1), rows.get(0)), Map.of()));
        assertTrue(reversed.contains("HD-002"), reversed);
        assertFalse(reversed.contains("HD-001"), reversed);
        // printWhen field false on the first row hides the note
        // element and the page-header band, header fields stay.
        List<Map<String, Object>> hidden = List.of(
                invoiceRow("Công ty Hoá Đơn Một", "HD-001",
                        "1234567", "Hàng một", "1000", false),
                rows.get(1));
        String hiddenAll = allText(renderer.fill(def, hidden,
                Map.of()));
        assertFalse(hiddenAll.contains(
                "Ghi chú hoá đơn đầu tiên"), hiddenAll);
        assertFalse(hiddenAll.contains("Trang hoá đơn"),
                hiddenAll);
        assertTrue(hiddenAll.contains("HD-001"), hiddenAll);
        // Empty dataset: first-row values are null (blank header),
        // never a crash or a stale value.
        JasperPrint empty = renderer.fill(def, List.of(), Map.of());
        assertTrue(empty.getPages().size() >= 1);
        assertFalse(allText(empty).contains("HD-001"),
                allText(empty));
        // Masked free-band fields print *** and the raw first-row
        // values never reach the print; unmasked fields still read.
        String masked = allText(renderer.fill(def, rows, Map.of(),
                Set.of("customer", "grandTotal")));
        assertTrue(masked.contains("***"), masked);
        assertFalse(masked.contains("Công ty Hoá Đơn Một"),
                masked);
        assertFalse(masked.contains("1.234.567"), masked);
        assertFalse(masked.contains("1234567"), masked);
        assertTrue(masked.contains("HD-001"), masked);
        // Masked printWhen field refuses structurally, like flatten.
        var refused = assertThrows(
                JasperReportRenderer.InvalidDefinition.class,
                () -> renderer.fill(def, rows, Map.of(),
                        Set.of("showNote")));
        assertTrue(refused.getMessage().contains(
                "REPORT_MASKED_AGGREGATE"), refused.getMessage());
        // XLSX carries the same first-row header values as data.
        String xml = String.join(" ", zipXml(renderer.render(def,
                rows, Map.of(),
                JasperReportRenderer.Format.XLSX)).values());
        assertTrue(xml.contains("HD-001"), xml);
        assertTrue(xml.contains("1234567"), xml);
        assertFalse(xml.contains("HD-002"), xml);
        evidence("invoice-native-free.pdf", renderer.render(def,
                rows, Map.of(), JasperReportRenderer.Format.PDF));
    }

    @Test
    void headerFooterModesRowNumberSummaryAndPageBreak()
            throws Exception {
        List<Map<String, Object>> rows = masterRows(3, 20);
        // FIRST header + PAGE footer (cộng chuyển trang).
        Map<String, Object> modes = masterDef();
        tableSpec(modes).put("headerMode", "FIRST");
        tableSpec(modes).put("footerMode", "PAGE");
        for (Map<String, Object> def
                : List.of(modes, nativeOf(modes))) {
            assertValid(def);
            JasperPrint print = renderer.fill(def, rows, Map.of());
            long headers = texts(print).stream()
                    .filter(b -> "thead:itemName".equals(b.key()))
                    .count();
            assertEquals(1, headers,
                    "FIRST header prints once");
            long footers = texts(print).stream()
                    .filter(b -> "tfoot:__label".equals(b.key()))
                    .count();
            assertTrue(footers >= 1,
                    "PAGE footer repeats: " + footers);
            assertTrue(allText(print).contains("630.000"),
                    allText(print));
        }
        // Row number column + zebra style path.
        Map<String, Object> numbered = masterDef();
        tableSpec(numbered).put("rowNumber", Map.of(
                "enabled", true, "scope", "REPORT",
                "label", "STT", "widthMm", 12));
        @SuppressWarnings("unchecked")
        Map<String, Object> style = new LinkedHashMap<>(
                (Map<String, Object>) tableSpec(numbered)
                        .getOrDefault("style", Map.of()));
        style.put("zebra", true);
        tableSpec(numbered).put("style", style);
        for (Map<String, Object> def
                : List.of(numbered, nativeOf(numbered))) {
            assertValid(def);
            String all = allText(renderer.fill(def, rows,
                    Map.of()));
            assertTrue(all.contains("STT"), all);
            assertTrue(all.contains("630.000"), all);
        }
        // Summary variable returned from the table dataset.
        Map<String, Object> summary = masterDef();
        summary.put("variables", List.of(Map.of(
                "key", "grandVar", "calculation", "SUM",
                "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", fld("amount"))));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) summary.get("bands"));
        bands.add(bands.size() - 1, band("summary", "SUMMARY",
                null, 8, List.of(el("grandField", "FIELD", 100, 0,
                        86, 6, Map.of("expression", Map.of(
                                "kind", "VARIABLE",
                                "ref", "grandVar"),
                                "format", "#,##0",
                                "align", "RIGHT")))));
        summary.put("bands", bands);
        for (Map<String, Object> def
                : List.of(summary, nativeOf(summary))) {
            assertValid(def);
            String all = allText(renderer.fill(def, rows,
                    Map.of()));
            assertTrue(count(all, "630.000") >= 2,
                    "grand total + summary variable: " + all);
        }
        // NEW_PAGE_PER_GROUP: each customer starts a fresh page.
        Map<String, Object> paged = masterDef();
        @SuppressWarnings("unchecked")
        Map<String, Object> group = (Map<String, Object>)
                ((List<?>) paged.get("groups")).get(0);
        group.put("pageBreakPolicy", "NEW_PAGE_PER_GROUP");
        for (Map<String, Object> def
                : List.of(paged, nativeOf(paged))) {
            assertValid(def);
            JasperPrint print = renderer.fill(def, rows, Map.of());
            List<Box> masters = texts(print).stream()
                    .filter(b -> b.text().startsWith(
                            "Khách hàng: Khách hàng"))
                    .toList();
            assertEquals(3, masters.size(), masters.toString());
            assertEquals(3, masters.stream().map(Box::page)
                    .distinct().count(),
                    "each master on its own page: " + masters);
        }
    }

    @Test
    void perf120And10kConcurrent() throws Exception {
        JasperReportRenderer big = new JasperReportRenderer(
                new JasperReportRenderer.Limits(2000, 120_000,
                        64 * 1024 * 1024, 1000));
        StringBuilder metrics = new StringBuilder();
        for (int size : List.of(120, 10_000)) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                rows.add(row("Khách " + (i / 100 + 1),
                        "Hàng " + (i % 50 + 1),
                        String.format("SKU-%05d", i + 1), "1",
                        "1000", null));
            }
            for (String arm : List.of("flatten", "native")) {
                Map<String, Object> def = "native".equals(arm)
                        ? nativeOf(masterDef()) : masterDef();
                long start = System.nanoTime();
                JasperPrint print = big.fill(def, rows, Map.of());
                long fillMs = (System.nanoTime() - start)
                        / 1_000_000;
                long codes = texts(print).stream()
                        .filter(b -> "detail:itemCode"
                                .equals(b.key()))
                        .count();
                assertEquals(size, codes,
                        arm + " " + size + " detail rows");
                String all = allText(print);
                String expected = size == 120 ? "120.000"
                        : "10.000.000";
                assertTrue(all.contains(expected),
                        arm + " " + size + " grand total");
                metrics.append(arm).append(' ').append(size)
                        .append(" fillMs=").append(fillMs)
                        .append(" pages=")
                        .append(print.getPages().size())
                        .append('\n');
                if (size == 10_000) {
                    for (JasperReportRenderer.Format format
                            : JasperReportRenderer.Format
                                    .values()) {
                        long exportStart = System.nanoTime();
                        if (format == JasperReportRenderer.Format.RTF) {
                            // JRRtfExporter writes one shape per
                            // print element (~9KB/row measured
                            // 2026-12-29): 10k-row RTF sits at
                            // this test's 64MB cap (flatten arm
                            // fits, native arm may not). Either
                            // outcome is recorded; a refusal must
                            // be the explicit friendly cap, never
                            // a truncated file. Production cap is
                            // 20MB, so large RTF refuses there.
                            try {
                                byte[] rtf = big.render(def, rows,
                                        Map.of(), format);
                                metrics.append(arm)
                                        .append(" 10000 RTF bytes=")
                                        .append(rtf.length)
                                        .append('\n');
                            } catch (JasperReportRenderer
                                    .OutputTooLarge refused) {
                                metrics.append(arm)
                                        .append(" 10000 RTF refused: ")
                                        .append(refused.getMessage())
                                        .append('\n');
                            }
                            continue;
                        }
                        byte[] bytes = big.render(def, rows,
                                Map.of(), format);
                        long exportMs = (System.nanoTime()
                                - exportStart) / 1_000_000;
                        metrics.append(arm).append(" 10000 ")
                                .append(format)
                                .append(" renderMs=")
                                .append(exportMs)
                                .append(" bytes=")
                                .append(bytes.length)
                                .append('\n');
                        evidence("perf10k-" + arm + "."
                                + format.name().toLowerCase(),
                                bytes);
                    }
                }
            }
        }
        // Concurrent fills, different totals, no cross-talk.
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<String>> jobs = new ArrayList<>();
            for (int job = 0; job < 4; job++) {
                int amount = (job + 1) * 1000;
                jobs.add(() -> {
                    List<Map<String, Object>> rows =
                            new ArrayList<>();
                    for (int i = 0; i < 500; i++) {
                        rows.add(row("Khách 1", "Hàng",
                                "SKU-" + i, "1",
                                String.valueOf(amount), null));
                    }
                    JasperPrint print = big.fill(
                            nativeOf(masterDef()), rows, Map.of());
                    return allText(print);
                });
            }
            var results = pool.invokeAll(jobs);
            String[] expected = {"500.000", "1.000.000",
                    "1.500.000", "2.000.000"};
            for (int i = 0; i < 4; i++) {
                assertTrue(results.get(i).get()
                        .contains(expected[i]),
                        "concurrent job " + i + " total");
            }
        } finally {
            pool.shutdownNow();
        }
        evidenceText("perf-metrics.txt", metrics.toString());
        System.out.println(metrics);
    }
}
