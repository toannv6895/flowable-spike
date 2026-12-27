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
import com.example.spike.report.domain.DynamicJasperReportCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Differential oracle for table.engine=DYNAMICJASPER (2026-12-27):
 * the same canonical definition renders through FLATTEN (incumbent),
 * NATIVE (JasperReports table component) and DYNAMICJASPER
 * (DynamicJasper 7.0.0 on JasperReports 7.1.1). Invariants are
 * semantic — rows, order, totals, header repeat, overlap, exporter
 * parse-back, masking and literal-injection fencing — never byte
 * equality: the three lowerings may paginate differently.
 */
class ReportDynamicJasperEngineTest {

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
                field("region", "STRING"),
                field("month", "STRING"),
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
        Map<String, Object> def = baseDef("dj-master");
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

    private static Map<String, Object> mergeDef() {
        Map<String, Object> def = masterDef();
        def.put("key", "dj-merge");
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byItem");
        group.put("field", "itemName");
        group.put("displayMode", "MERGE_ROWS");
        group.put("mergeColumnKeys", List.of("itemName"));
        group.put("pageBreakPolicy", "CONTINUOUS");
        def.put("groups", List.of(group));
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("sort", List.of(Map.of("field", "itemName",
                "direction", "ASC")));
        def.put("dataset", dataset);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        def.put("bands", List.of(bands.get(0), bands.get(2),
                bands.get(4)));
        return def;
    }

    private static Map<String, Object> columnGroupDef() {
        Map<String, Object> def = baseDef("dj-colgroup");
        Map<String, Object> amount = col("amount",
                "Thành tiền sau thuế", 34,
                Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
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
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(tableEl)),
                pageFooterBand()));
        return def;
    }

    private static Map<String, Object> plDef() {
        Map<String, Object> def = masterDef();
        def.put("key", "dj-pl");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> chart = el("plChart", "CHART", 0, 16,
                186, 62, Map.of("chart", Map.of(
                        "chartType", "COLUMN",
                        "title", "Doanh thu theo khách hàng",
                        "categoryExpression", fld("customer"),
                        "valueExpression", fld("amount"))));
        Map<String, Object> title = new LinkedHashMap<>(bands.get(0));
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

    private static Map<String, Object> crosstabDef() {
        Map<String, Object> def = columnGroupDef();
        def.put("key", "dj-crosstab");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> crosstab = el("matrix", "CROSSTAB",
                0, 0, 186, 60, Map.of("crosstab", Map.of(
                        "rowField", "region",
                        "columnField", "month",
                        "measureField", "amount",
                        "aggregation", "SUM",
                        "rowLabel", "Khu vực",
                        "format", "#,##0",
                        "showTotals", true)));
        bands.add(1, band("summary", "SUMMARY", null, 62,
                List.of(crosstab)));
        def.put("bands", bands);
        return def;
    }

    private static Map<String, Object> dynamicDef() {
        Map<String, Object> def = baseDef("dj-dynamic");
        Map<String, Object> dynamic = col("dyn", "Động", 18,
                Map.of("dynamic", true, "expression", fld("*")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "NONE");
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columns", List.of(
                col("itemCode", "Mã hàng", 40, Map.of()), dynamic));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(tableEl)),
                pageFooterBand()));
        return def;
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
        row.put("region", "Miền Bắc");
        row.put("month", "2026-01");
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
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k),
                    deepCopy(v)));
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            list.forEach(v -> copy.add(deepCopy(v)));
            return copy;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> bandsOf(
            Map<String, Object> def) {
        return (List<Map<String, Object>>) def.get("bands");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> elementsOf(
            Map<String, Object> band) {
        return (List<Map<String, Object>>) band.get("elements");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Object value) {
        return (List<Map<String, Object>>) value;
    }

    private static Map<String, Object> withEngine(
            Map<String, Object> def, String engine) {
        Map<String, Object> copy =
                (Map<String, Object>) deepCopy(def);
        for (Map<String, Object> band
                : (List<Map<String, Object>>) copy.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>) band.get("elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    ((Map<String, Object>) element.get("table"))
                            .put("engine", engine);
                }
            }
        }
        return copy;
    }

    // ---------- print inspection helpers ----------

    private record PlacedText(String text, int x, int y, int width,
                              int height) {
    }

    private static void collectText(List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text);
            } else if (element instanceof JRPrintFrame frame) {
                collectText(frame.getElements(), out);
            }
        }
    }

    private static void collectPlaced(List<JRPrintElement> elements,
            int offsetX, int offsetY, List<PlacedText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(new PlacedText(text.getFullText(),
                        offsetX + text.getX(), offsetY + text.getY(),
                        text.getWidth(), text.getHeight()));
            } else if (element instanceof JRPrintFrame frame) {
                collectPlaced(frame.getElements(),
                        offsetX + frame.getX(),
                        offsetY + frame.getY(), out);
            }
        }
    }

    private static List<String> pageTexts(JasperPrint print) {
        List<String> pages = new ArrayList<>();
        print.getPages().forEach(page -> {
            List<JRPrintText> texts = new ArrayList<>();
            collectText(page.getElements(), texts);
            StringBuilder sb = new StringBuilder();
            texts.forEach(t -> sb.append(t.getFullText())
                    .append('\n'));
            pages.add(sb.toString());
        });
        return pages;
    }

    private static String allText(JasperPrint print) {
        return String.join("\n", pageTexts(print));
    }

    private record PageText(int page, PlacedText placed) {
    }

    private static List<PageText> placedByPage(JasperPrint print) {
        List<PageText> out = new ArrayList<>();
        for (int page = 0; page < print.getPages().size(); page++) {
            List<PlacedText> texts = new ArrayList<>();
            collectPlaced(print.getPages().get(page).getElements(),
                    0, 0, texts);
            for (PlacedText text : texts) {
                if (text.text() != null && !text.text().isBlank()) {
                    out.add(new PageText(page, text));
                }
            }
        }
        out.sort(java.util.Comparator
                .comparingInt(PageText::page)
                .thenComparingInt(p -> p.placed().y())
                .thenComparingInt(p -> p.placed().x()));
        return out;
    }

    private static PageText findPlaced(List<PageText> texts,
                                       String needle) {
        return texts.stream()
                .filter(p -> p.placed().text().contains(needle))
                .findFirst().orElseThrow(() -> new AssertionError(
                        "missing placed text: " + needle + " in "
                                + texts));
    }

    private static void assertSameFooterRow(String engine,
                                            PageText label,
                                            PageText value) {
        assertEquals(label.page(), value.page(),
                engine + " footer label/value page");
        assertTrue(Math.abs(label.placed().y()
                        - value.placed().y()) <= 1,
                engine + " footer y label=" + label + " value="
                        + value);
        assertTrue(Math.abs(label.placed().height()
                        - value.placed().height()) <= 1,
                engine + " footer height label=" + label
                        + " value=" + value);
        assertTrue(Math.abs(label.placed().y()
                        + label.placed().height()
                        - value.placed().y()
                        - value.placed().height()) <= 1,
                engine + " footer bottom label=" + label
                        + " value=" + value);
    }

    private static long countOccurrences(String text, String needle) {
        return Pattern.compile(Pattern.quote(needle))
                .matcher(text).results().count();
    }

    private static int overlapPairs(JasperPrint print) {
        int pairs = 0;
        for (var page : print.getPages()) {
            List<PlacedText> texts = new ArrayList<>();
            collectPlaced(page.getElements(), 0, 0, texts);
            for (int i = 0; i < texts.size(); i++) {
                for (int j = i + 1; j < texts.size(); j++) {
                    PlacedText a = texts.get(i);
                    PlacedText b = texts.get(j);
                    if (a.text() == null || a.text().isBlank()
                            || b.text() == null
                            || b.text().isBlank()) {
                        continue;
                    }
                    int overlapX = Math.min(a.x() + a.width(),
                            b.x() + b.width())
                            - Math.max(a.x(), b.x());
                    int overlapY = Math.min(a.y() + a.height(),
                            b.y() + b.height())
                            - Math.max(a.y(), b.y());
                    if (overlapX > 2 && overlapY > 2) {
                        pairs++;
                    }
                }
            }
        }
        return pairs;
    }

    private static String pdfText(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(
                new ByteArrayInputStream(pdf));
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            sb.append(extractor.getTextFromPage(i)).append('\n');
        }
        reader.close();
        return sb.toString();
    }

    private static String zipText(byte[] zip) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.getName().endsWith(".xml")
                        || entry.getName().endsWith(".rels")) {
                    sb.append(new String(in.readAllBytes(),
                            StandardCharsets.UTF_8)).append('\n');
                }
            }
        }
        return sb.toString();
    }

    // ---------- oracle ----------

    @Test
    void validatorAcceptsDynamicJasperAndRejectsUnknown()
            throws Exception {
        assertTrue(validator.validate(
                withEngine(masterDef(), "DYNAMICJASPER")).isEmpty(),
                () -> String.valueOf(validator.validate(
                        withEngine(masterDef(), "DYNAMICJASPER"))));
        assertFalse(validator.validate(
                withEngine(masterDef(), "BOGUS")).isEmpty());
    }

    @Test
    void masterDetail120Differential() throws Exception {
        List<Map<String, Object>> rows = masterRows(6, 20);
        for (String engine : List.of("FLATTEN", "NATIVE",
                "DYNAMICJASPER")) {
            JasperPrint print = renderer.fill(
                    withEngine(masterDef(), engine), rows, Map.of());
            String text = allText(print);
            for (int g = 1; g <= 6; g++) {
                for (int i = 1; i <= 20; i++) {
                    assertTrue(text.contains(String.format(
                            "SKU-%03d-%03d", g, i)),
                            engine + " missing SKU " + g + "/" + i);
                }
                assertTrue(text.contains("Khách hàng " + g),
                        engine + " missing master " + g);
            }
            // vi-VN grouping is a dot on every engine; a comma
            // means the pattern fell back to the JVM locale.
            assertTrue(text.contains("210.000"),
                    engine + " group subtotal: " + text);
            assertTrue(text.contains("1.260.000"),
                    engine + " grand total");
            assertTrue(text.contains("TỔNG CỘNG"), engine);
            assertEquals(0, overlapPairs(print),
                    engine + " overlap");
            // Column header repeats on every page.
            for (String page : pageTexts(print)) {
                assertTrue(page.contains("Tên hàng"),
                        engine + " header repeat: " + page);
            }
            System.out.println("[dj-oracle] " + engine + " pages="
                    + print.getPages().size());
        }
    }

    @Test
    void dynamicJasperExportsParseBack() throws Exception {
        List<Map<String, Object>> rows = masterRows(6, 20);
        Map<String, Object> def =
                withEngine(masterDef(), "DYNAMICJASPER");
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        String pdfText = pdfText(pdf);
        assertTrue(pdfText.contains("SKU-006-020"), pdfText);
        assertTrue(pdfText.contains("1.260.000")
                || pdfText.contains("1,260,000"), pdfText);
        byte[] xlsx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX);
        String xlsxText = zipText(xlsx);
        assertTrue(xlsxText.contains("SKU-001-001"), "xlsx rows");
        assertFalse(xlsxText.contains("<f>1+1"),
                "formula injection must stay text");
        byte[] docx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.DOCX);
        String docxText = zipText(docx);
        assertTrue(docxText.contains("SKU-006-020"), "docx rows");
        assertTrue(docxText.contains("TỔNG CỘNG"), "docx total");
        Path evidence = Path.of("target", "dynamicjasper-evidence");
        Files.createDirectories(evidence);
        Files.write(evidence.resolve("master-dynamicjasper.pdf"), pdf);
        Files.write(evidence.resolve("master-dynamicjasper.xlsx"),
                xlsx);
        Files.write(evidence.resolve("master-dynamicjasper.docx"),
                docx);
        for (String engine : List.of("FLATTEN", "NATIVE")) {
            Files.write(evidence.resolve(
                    "master-" + engine.toLowerCase() + ".pdf"),
                    renderer.render(withEngine(masterDef(), engine),
                            rows, Map.of(),
                            JasperReportRenderer.Format.PDF));
        }
    }

    @Test
    void columnGroupsAndLongMoney() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("Khách A", "Hàng dài", "SKU-1", "3",
                "987653333345679", "ghi chú"));
        rows.add(row("Khách A", "Hàng 2", "SKU-2", "1", "1000", ""));
        JasperPrint print = renderer.fill(
                withEngine(columnGroupDef(), "DYNAMICJASPER"),
                rows, Map.of());
        String text = allText(print);
        assertTrue(text.contains("Tính toán chi tiết"), text);
        assertTrue(text.contains("Số lượng nhập kho"), text);
        assertTrue(text.contains("987.653.333.345.679")
                || text.contains("987,653,333,345,679"), text);
        assertEquals(0, overlapPairs(print));
    }

    @Test
    void dynamicColumnsExcludeSensitive() throws Exception {
        List<Map<String, Object>> rows = masterRows(1, 3);
        JasperPrint print = renderer.fill(
                withEngine(dynamicDef(), "DYNAMICJASPER"),
                rows, Map.of());
        String text = allText(print);
        assertTrue(text.contains("customer")
                || text.contains("Khách hàng 1"), text);
        assertFalse(text.contains("777000")
                || text.contains("777.000"), "salary leaked: " + text);
    }

    @Test
    void plChartAndTable() throws Exception {
        List<Map<String, Object>> rows = masterRows(3, 4);
        JasperPrint print = renderer.fill(
                withEngine(plDef(), "DYNAMICJASPER"), rows, Map.of());
        String text = allText(print);
        assertTrue(text.contains("SKU-003-004"), text);
        boolean hasImage = print.getPages().stream()
                .flatMap(p -> p.getElements().stream())
                .anyMatch(e -> e instanceof JRPrintImage);
        assertTrue(hasImage, "chart image missing");
        assertEquals(0, overlapPairs(print));
        Path evidence = Path.of("target", "dynamicjasper-evidence");
        Files.createDirectories(evidence);
        Files.write(evidence.resolve("pl-dynamicjasper.pdf"),
                renderer.render(withEngine(plDef(), "DYNAMICJASPER"),
                        rows, Map.of(),
                        JasperReportRenderer.Format.PDF));
    }

    @Test
    void footerRowGeometryAndClosingOrderDifferential()
            throws Exception {
        List<Map<String, Object>> rows = masterRows(3, 4);
        // Long final customer forces the Cộng label to wrap; every
        // footer cell must still share one row height/geometry.
        for (Map<String, Object> row : rows) {
            if ("Khách hàng 3".equals(row.get("customer"))) {
                row.put("customer",
                        "Khách hàng 3 với tên rất dài để nhãn Cộng"
                                + " phải xuống dòng trong ô chân bảng");
            }
        }
        for (String engine : List.of("FLATTEN", "NATIVE",
                "DYNAMICJASPER")) {
            Map<String, Object> def = withEngine(plDef(), engine);
            JasperPrint print = renderer.fill(def, rows, Map.of());
            List<PageText> placed = placedByPage(print);
            PageText lastDetail = findPlaced(placed, "SKU-003-004");
            PageText subtotalLabel = findPlaced(placed,
                    "Cộng Khách hàng 3");
            PageText grandLabel = findPlaced(placed, "TỔNG CỘNG");
            List<PageText> notes = placed.stream()
                    .filter(p -> p.placed().text().contains(
                            "Ghi chú: giao trong giờ hành chính"))
                    .toList();
            assertEquals(3, notes.size(), engine + " notes " + notes);
            PageText finalNote = notes.get(notes.size() - 1);
            int detailAt = placed.indexOf(lastDetail);
            int subtotalAt = placed.indexOf(subtotalLabel);
            int grandAt = placed.indexOf(grandLabel);
            int noteAt = placed.indexOf(finalNote);
            assertTrue(detailAt < subtotalAt
                            && subtotalAt < grandAt
                            && grandAt < noteAt,
                    engine + " closing order detail=" + detailAt
                            + " subtotal=" + subtotalAt
                            + " grand=" + grandAt + " note=" + noteAt
                            + " placed=" + placed);
            // Intermediate group notes stay with their own group.
            PageText firstSubtotal = findPlaced(placed,
                    "Cộng Khách hàng 1");
            PageText secondMaster = placed.stream()
                    .filter(p -> p.placed().text().contains(
                            "Khách hàng 2")
                            && !p.placed().text().contains("Cộng"))
                    .findFirst().orElseThrow();
            assertTrue(placed.indexOf(firstSubtotal)
                            < placed.indexOf(notes.get(0))
                            && placed.indexOf(notes.get(0))
                            < placed.indexOf(secondMaster),
                    engine + " intermediate note order " + placed);
            PageText subtotalValue = placed.stream()
                    .filter(p -> p.page() == subtotalLabel.page()
                            && Math.abs(p.placed().y()
                                    - subtotalLabel.placed().y())
                                    <= 2
                            && p.placed().x()
                                    > subtotalLabel.placed().x()
                            && p.placed().text().contains("10.000"))
                    .findFirst().orElseThrow(() -> new AssertionError(
                            engine + " subtotal value beside label: "
                                    + placed));
            PageText grandValue = placed.stream()
                    .filter(p -> p.page() == grandLabel.page()
                            && Math.abs(p.placed().y()
                                    - grandLabel.placed().y()) <= 2
                            && p.placed().x()
                                    > grandLabel.placed().x()
                            && p.placed().text().contains("30.000"))
                    .findFirst().orElseThrow(() -> new AssertionError(
                            engine + " grand value beside label: "
                                    + placed));
            assertSameFooterRow(engine, subtotalLabel, subtotalValue);
            assertSameFooterRow(engine, grandLabel, grandValue);
            assertEquals(0, overlapPairs(print),
                    engine + " overlap");

            String pdf = pdfText(renderer.render(def, rows, Map.of(),
                    JasperReportRenderer.Format.PDF));
            assertTrue(pdf.lastIndexOf("Cộng Khách hàng 3")
                            < pdf.indexOf("TỔNG CỘNG")
                            && pdf.indexOf("TỔNG CỘNG")
                            < pdf.lastIndexOf(
                                    "Ghi chú: giao trong giờ"),
                    engine + " PDF closing order: " + pdf);
            String docx = zipText(renderer.render(def, rows,
                    Map.of(), JasperReportRenderer.Format.DOCX));
            assertTrue(docx.lastIndexOf("Cộng Khách hàng 3")
                            < docx.indexOf("TỔNG CỘNG")
                            && docx.indexOf("TỔNG CỘNG")
                            < docx.lastIndexOf(
                                    "Ghi chú: giao trong giờ"),
                    engine + " DOCX closing order");
        }
    }

    @Test
    void crosstabSupplement() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Map<String, Object> r = row("Khách A", "Hàng " + i,
                    "SKU-" + i, "1", "10000", "");
            r.put("region", i % 2 == 0 ? "Miền Bắc" : "Miền Nam");
            r.put("month", "2026-0" + (1 + i % 2));
            rows.add(r);
        }
        JasperPrint print = renderer.fill(
                withEngine(crosstabDef(), "DYNAMICJASPER"),
                rows, Map.of());
        String text = allText(print);
        assertTrue(text.contains("Miền Bắc"), text);
        assertTrue(text.contains("Miền Nam"), text);
        assertTrue(text.contains("40.000") || text.contains("40,000"),
                text);
    }

    @Test
    void footerAggregateMismatchFailsClosed() {
        Map<String, Object> def = withEngine(masterDef(),
                "DYNAMICJASPER");
        // SUM(qty) declared on the amount column: DynamicJasper
        // would silently total amount; the adapter must refuse.
        for (Map<String, Object> band : bandsOf(def)) {
            for (Map<String, Object> element
                    : elementsOf(band)) {
                if (!"TABLE".equals(element.get("type"))) {
                    continue;
                }
                Map<String, Object> table = mapOf(
                        element.get("table"));
                for (Map<String, Object> column
                        : listOf(table.get("columns"))) {
                    if ("amount".equals(column.get("key"))) {
                        column.put("footerExpression", Map.of(
                                "kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(Map.of(
                                        "kind", "FIELD",
                                        "ref", "qty"))));
                    }
                }
            }
        }
        assertThrows(Exception.class, () -> renderer.fill(def,
                masterRows(2, 3), Map.of()));
    }

    @Test
    void crosstabBucketOverflowFailsClosed() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Map<String, Object> r = row("Khách A", "Hàng " + i,
                    "SKU-" + i, "1", "10000", "");
            r.put("region", "Miền Bắc");
            r.put("month", "M" + i);
            rows.add(r);
        }
        assertThrows(Exception.class, () -> renderer.fill(
                withEngine(crosstabDef(), "DYNAMICJASPER"),
                rows, Map.of()));
    }

    @Test
    void mergeRowsFailsClosed() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> renderer.fill(
                        withEngine(mergeDef(), "DYNAMICJASPER"),
                        masterRows(2, 3), Map.of()));
        assertTrue(error.getMessage().contains(
                "REPORT_DYNAMICJASPER_UNSUPPORTED"),
                error.getMessage());
    }

    @Test
    void literalInjectionIsFenced() throws Exception {
        Map<String, Object> def = withEngine(masterDef(),
                "DYNAMICJASPER");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        @SuppressWarnings("unchecked")
        Map<String, Object> title = bands.get(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> elements =
                (List<Map<String, Object>>) title.get("elements");
        Map<String, Object> company = new LinkedHashMap<>(
                elements.get(0));
        company.put("text", "Công ty \"A\" \\ $P{evil} $F{amount} "
                + "$R{evil} $X{evil}\n" + "dòng hai");
        elements.set(0, company);
        JasperPrint print = renderer.fill(def, masterRows(1, 2),
                Map.of());
        String text = allText(print);
        assertTrue(text.contains("Công ty"), text);
        assertFalse(text.contains("777"), text);
    }

    @Test
    void maskedColumnPrintsStarsAndAggregateRefuses()
            throws Exception {
        Map<String, Object> def = withEngine(columnGroupDef(),
                "DYNAMICJASPER");
        JasperPrint print = renderer.fill(def, masterRows(1, 3),
                Map.of(), Set.of("note"));
        assertTrue(allText(print).contains("***"),
                allText(print));
        assertThrows(RuntimeException.class,
                () -> renderer.fill(def, masterRows(1, 3),
                        Map.of(), Set.of("amount")));
    }

    @Test
    void oneGroupSuppressesDuplicateSubtotal() throws Exception {
        JasperPrint print = renderer.fill(
                withEngine(masterDef(), "DYNAMICJASPER"),
                masterRows(1, 5), Map.of());
        String text = allText(print);
        assertTrue(text.contains("TỔNG CỘNG"), text);
        assertEquals(0, countOccurrences(text, "Cộng Khách"),
                text);
    }

    @Test
    void emptyRowsAndConcurrent() throws Exception {
        JasperPrint empty = renderer.fill(
                withEngine(masterDef(), "DYNAMICJASPER"),
                List.of(), Map.of());
        assertTrue(allText(empty).contains("BẢNG KÊ"), allText(empty));
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<String>> jobs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                int groups = i + 1;
                jobs.add(() -> allText(renderer.fill(
                        withEngine(masterDef(), "DYNAMICJASPER"),
                        masterRows(groups, 10), Map.of())));
            }
            var results = pool.invokeAll(jobs);
            for (int i = 0; i < 4; i++) {
                assertTrue(results.get(i).get().contains(
                        "Khách hàng " + (i + 1)));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void tenThousandRows() throws Exception {
        List<Map<String, Object>> rows = masterRows(100, 100);
        for (String engine : List.of("FLATTEN", "NATIVE",
                "DYNAMICJASPER")) {
            long engineStart = System.nanoTime();
            byte[] enginePdf = renderer.render(
                    withEngine(masterDef(), engine), rows,
                    Map.of(), JasperReportRenderer.Format.PDF);
            System.out.println("[dj-perf] 10k " + engine + " pdfMs="
                    + (System.nanoTime() - engineStart) / 1_000_000
                    + " pdfBytes=" + enginePdf.length);
            assertTrue(pdfText(enginePdf).contains("SKU-100-100"),
                    engine);
        }
        long start = System.nanoTime();
        byte[] xlsx = renderer.render(
                withEngine(masterDef(), "DYNAMICJASPER"), rows,
                Map.of(), JasperReportRenderer.Format.XLSX);
        long xlsxMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(zipText(xlsx).contains("SKU-100-100"));
        System.out.println("[dj-perf] 10k DYNAMICJASPER xlsxMs="
                + xlsxMs + " xlsxBytes=" + xlsx.length);
    }

    @Test
    void literalEscapingUnit() {
        assertEquals("a\\\"b\\\\c\\nd",
                DynamicJasperReportCompiler.literal("a\"b\\c\nd"));
        assertTrue(DynamicJasperReportCompiler
                .literal("$P{evil}").contains("\u200b"));
    }
}
