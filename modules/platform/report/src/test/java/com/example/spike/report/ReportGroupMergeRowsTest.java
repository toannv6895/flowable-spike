package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportGroupMerge;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Group display modes gom theo Ten hang (2026-12-26): MERGE_ROWS
 * one merged cell per group + MASTER_DETAIL master block, same
 * ugly rows exported PDF/XLSX/DOCX and parsed back.
 */
class ReportGroupMergeRowsTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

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

    /** Mode 1 fixture: merge Ten hang, subtotal + grand total. */
    private static Map<String, Object> mergeDef() {
        Map<String, Object> def = baseDef("gom-ten-hang");
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byItem");
        group.put("field", "itemName");
        group.put("displayMode", "MERGE_ROWS");
        group.put("mergeColumnKeys", List.of("itemName"));
        group.put("pageBreakPolicy", "CONTINUOUS");
        def.put("groups", List.of(group));
        def.put("bands", List.of(
                titleBand(),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl(true))),
                band("pf", "PAGE_FOOTER", null, 8, List.of(
                        el("pn", "PAGE_NUMBER", 150, 0, 36, 6,
                                Map.of())))));
        return def;
    }

    /** Mode 2 fixture: master Ten hang + detail + Cong/Ghi chu. */
    private static Map<String, Object> masterDef(
            boolean tableSubtotal) {
        Map<String, Object> def = baseDef("master-ten-hang");
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byItem");
        group.put("field", "itemName");
        group.put("displayMode", "MASTER_DETAIL");
        group.put("pageBreakPolicy", "CONTINUOUS");
        group.put("repeatHeader", true);
        def.put("groups", List.of(group));
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("sort", List.of(Map.of("field", "itemName",
                "direction", "ASC")));
        def.put("dataset", dataset);
        def.put("variables", List.of(
                Map.of("key", "groupAmount", "calculation", "SUM",
                        "resetScope", "GROUP", "resetGroup", "byItem",
                        "evaluationTime", "GROUP",
                        "expression", fld("amount")),
                Map.of("key", "grand", "calculation", "SUM",
                        "resetScope", "REPORT",
                        "evaluationTime", "REPORT",
                        "expression", fld("amount"))));
        Map<String, Object> table = tableEl(tableSubtotal);
        // Master block carries Ten hang; detail columns drop it.
        @SuppressWarnings("unchecked")
        Map<String, Object> spec = new LinkedHashMap<>(
                (Map<String, Object>) table.get("table"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns = new ArrayList<>(
                (List<Map<String, Object>>) spec.get("columns"));
        columns.removeIf(c -> "itemName".equals(c.get("key")));
        columns.get(0).put("width", mm(85));
        spec.put("columns", columns);
        spec.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
        if (tableSubtotal) {
            spec.put("groupFooterLabel", Map.of("text", "Cộng",
                    "colSpan", 2, "align", "RIGHT"));
        }
        table.put("table", spec);
        List<Map<String, Object>> footer = new ArrayList<>();
        if (!tableSubtotal) {
            footer.add(el("gl", "TEXT", 0, 0, 101, 6,
                    Map.of("text", "Cộng {{itemName}}")));
            footer.add(el("ga", "FIELD", 101, 0, 40, 6, Map.of(
                    "expression", Map.of("kind", "VARIABLE",
                            "ref", "groupAmount"),
                    "format", "#,##0", "align", "RIGHT")));
        }
        footer.add(el("gn", "TEXT", 0, tableSubtotal ? 0 : 7, 186, 6,
                Map.of("text", "Ghi chú: giao trong giờ hành chính")));
        def.put("bands", List.of(
                titleBand(),
                band("gh", "GROUP_HEADER", "byItem", 8, List.of(
                        el("master", "TEXT", 0, 0, 186, 7, Map.of(
                                "text", "Tên hàng: {{itemName}}")))),
                band("detail", "DETAIL", null, 6, List.of(table)),
                band("gf", "GROUP_FOOTER", "byItem",
                        tableSubtotal ? 7 : 14, footer),
                band("pf", "PAGE_FOOTER", null, 8, List.of(
                        el("pn", "PAGE_NUMBER", 150, 0, 36, 6,
                                Map.of())))));
        return def;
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
                        "bottom", mm(12), "left", mm(12)),
                "watermark", "BẢN GỐC"));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                field("itemName", "STRING"),
                field("itemCode", "STRING"),
                field("qty", "NUMBER"),
                field("amount", "MONEY"),
                field("note", "STRING"),
                Map.of("key", "secret", "label", "secret",
                        "type", "STRING", "sensitive", true)));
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

    private static Map<String, Object> tableEl(boolean groupFooter) {
        Map<String, Object> amount = col("amount", "Thành tiền", 40,
                Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount")));
        if (groupFooter) {
            amount.put("groupFooterExpression", sum("amount"));
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 3, "align", "RIGHT"));
        table.put("columns", List.of(
                col("itemName", "Tên hàng", 60, Map.of()),
                col("itemCode", "Mã hàng", 25, Map.of()),
                col("qty", "Số lượng", 20, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                amount,
                col("note", "Ghi chú dòng", 41, Map.of())));
        Map<String, Object> element = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        element.put("table", table);
        return element;
    }

    private static Map<String, Object> row(String item, String code,
            String qty, String amount, String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("itemName", item);
        row.put("itemCode", code);
        row.put("qty", qty == null ? null : new BigDecimal(qty));
        row.put("amount",
                amount == null ? null : new BigDecimal(amount));
        row.put("note", note);
        row.put("secret", "khong-duoc-in");
        return row;
    }

    /** Non-contiguous, null, long Unicode, huge money, injection. */
    private static List<Map<String, Object>> uglyRows() {
        return List.of(
                row("Bút bi Thiên Long", "BB-01", "10", "50000",
                        "hộp 20 cây"),
                row("Giấy A4 Double A", "GA4-01", "5", "325000",
                        "=1+1 khong phai cong thuc"),
                row("Bút bi Thiên Long", "BB-02", "20", "100000",
                        null),
                row(null, "XX-01", "1", "7000", "thiếu tên hàng"),
                row("Giấy A4 Double A", "GA4-02", "2", "130000",
                        "giao\nnhiều dòng"),
                row("Bút bi Thiên Long", "BB-03", "30", "150000",
                        "đợt 3"),
                row("Máy in nhãn siêu dài không ngắt được "
                        + "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
                        + " — kiểm tra wrap ô gộp nhiều dòng",
                        "MI-01", "1", "987653333345679",
                        "tiền cực lớn"),
                row(null, "XX-02", "2", "14000", null));
    }

    // ---------- parse-back helpers ----------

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
        for (var page : print.getPages()) {
            collectTexts(page.getElements(), out);
        }
        return out;
    }

    /** Text with its absolute Y: page offset plus every frame
     *  offset, since native cell children report frame-relative
     *  coordinates (all zero) and raw Y cannot order them. */
    private record PlacedText(JRPrintText text, int y) {
    }

    private static List<PlacedText> placedTexts(
            JasperPrint print) {
        List<PlacedText> out = new ArrayList<>();
        int pageY = 0;
        for (var page : print.getPages()) {
            collectPlaced(page.getElements(), pageY, out);
            pageY += print.getPageHeight();
        }
        return out;
    }

    private static void collectPlaced(
            List<JRPrintElement> elements, int offsetY,
            List<PlacedText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(new PlacedText(text,
                        offsetY + text.getY()));
            } else if (element instanceof JRPrintFrame frame) {
                collectPlaced(frame.getElements(),
                        offsetY + frame.getY(), out);
            }
        }
    }

    private static List<JRPrintText> anchors(JasperPrint print) {
        return texts(print).stream()
                .filter(t -> t.getKey() != null
                        && t.getKey().startsWith("merge:"))
                .toList();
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

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(e -> e.code()).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> groupOf(
            Map<String, Object> def) {
        return (Map<String, Object>) ((List<?>) def.get("groups"))
                .get(0);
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

    // ---------- validator ----------

    @Test
    void validatorFailClosedDisplayModeAndMergeColumns() {
        assertEquals(List.of(), codes(mergeDef()),
                () -> validator.validate(mergeDef()).toString());
        assertEquals(List.of(), codes(masterDef(false)));
        assertEquals(List.of(), codes(masterDef(true)));

        Map<String, Object> badMode = mergeDef();
        groupOf(badMode).put("displayMode", "MERGE");
        assertTrue(codes(badMode)
                .contains("REPORT_GROUP_DISPLAY_MODE"));

        Map<String, Object> missingColumn = mergeDef();
        groupOf(missingColumn).put("mergeColumnKeys",
                List.of("khongCo"));
        assertTrue(codes(missingColumn)
                .contains("REPORT_GROUP_MERGE_COLUMN"));

        Map<String, Object> wrongField = mergeDef();
        groupOf(wrongField).put("mergeColumnKeys",
                List.of("itemCode"));
        assertTrue(codes(wrongField)
                .contains("REPORT_GROUP_MERGE_COLUMN"),
                "merge column must bind the group field");

        Map<String, Object> sensitive = mergeDef();
        groupOf(sensitive).put("field", "secret");
        groupOf(sensitive).put("mergeColumnKeys", List.of("secret"));
        assertTrue(codes(sensitive)
                .contains("REPORT_GROUP_MERGE_COLUMN"));

        Map<String, Object> masterKeys = masterDef(false);
        groupOf(masterKeys).put("mergeColumnKeys",
                List.of("itemCode"));
        assertTrue(codes(masterKeys)
                .contains("REPORT_GROUP_MERGE_COLUMN"));

        Map<String, Object> emptyKeys = mergeDef();
        groupOf(emptyKeys).put("mergeColumnKeys", List.of());
        assertTrue(codes(emptyKeys)
                .contains("REPORT_GROUP_MERGE_COLUMN"));

        Map<String, Object> dupKeys = mergeDef();
        groupOf(dupKeys).put("mergeColumnKeys",
                List.of("itemName", "itemName"));
        assertTrue(codes(dupKeys)
                .contains("REPORT_GROUP_MERGE_COLUMN"));

        // Default merge column: absent list binds group field column.
        Map<String, Object> defaulted = mergeDef();
        groupOf(defaulted).remove("mergeColumnKeys");
        assertEquals(List.of(), codes(defaulted));
        assertEquals(List.of("itemName"),
                ReportGroupMerge.mergeColumnKeys(defaulted,
                        groupOf(defaulted)));

        // GROUP_HEADER band on a merge group is a design error.
        Map<String, Object> headerBand = mergeDef();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) headerBand.get("bands"));
        bands.add(1, band("gh", "GROUP_HEADER", "byItem", 8,
                List.of(el("m", "TEXT", 0, 0, 100, 6,
                        Map.of("text", "master")))));
        headerBand.put("bands", bands);
        assertTrue(codes(headerBand)
                .contains("REPORT_GROUP_DISPLAY_MODE"));
    }

    @Test
    void contractExampleValidatesAndRenders() throws Exception {
        Path dir = Path.of("").toAbsolutePath();
        Path example = null;
        for (int i = 0; i < 6 && dir != null; i++) {
            Path candidate = dir.resolve("contracts/report/examples"
                    + "/group-itemname-merge-rows.report.json");
            if (Files.exists(candidate)) {
                example = candidate;
                break;
            }
            dir = dir.getParent();
        }
        org.junit.jupiter.api.Assertions.assertNotNull(example);
        @SuppressWarnings("unchecked")
        Map<String, Object> def = new tools.jackson.databind
                .ObjectMapper().readValue(Files.readString(example),
                        Map.class);
        assertEquals(List.of(), codes(def),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows = List.of(
                Map.of("itemName", "Bút bi", "itemCode", "BB-01",
                        "quantity", new BigDecimal(10),
                        "unitPrice", new BigDecimal(5000),
                        "amount", new BigDecimal(50000)),
                Map.of("itemName", "Bút bi", "itemCode", "BB-02",
                        "quantity", new BigDecimal(20),
                        "unitPrice", new BigDecimal(5000),
                        "amount", new BigDecimal(100000)));
        String text = pdfText(renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF));
        assertEquals(1, count(text, "Bút bi"), text);
        assertTrue(text.contains("150.000"), text);
    }

    @Test
    void oneGroupSubtotalDoesNotDuplicateGrandTotal()
            throws Exception {
        List<Map<String, Object>> rows = List.of(
                Map.of("itemName", "Bút bi", "itemCode", "BB-01",
                        "quantity", new BigDecimal(10),
                        "unitPrice", new BigDecimal(5000),
                        "amount", new BigDecimal(50000)),
                Map.of("itemName", "Bút bi", "itemCode", "BB-02",
                        "quantity", new BigDecimal(20),
                        "unitPrice", new BigDecimal(5000),
                        "amount", new BigDecimal(100000)));
        for (JasperReportRenderer.Format format : List.of(
                JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.XLSX,
                JasperReportRenderer.Format.DOCX)) {
            byte[] bytes = renderer.render(mergeDef(), rows,
                    Map.of(), format);
            String text = format == JasperReportRenderer.Format.PDF
                    ? pdfText(bytes)
                    : String.join(" ", zipXml(bytes).values());
            assertTrue(text.contains("150.000")
                    || text.contains("150000"), format + " total");
            assertFalse(text.contains("Cộng Bút bi"),
                    format + " one-group subtotal duplicates grand");
        }
    }

    @Test
    void stableGroupFirstSortCoalescesNonContiguous() {
        List<Map<String, Object>> sorted = ReportGroupMerge
                .sortedRows(mergeDef(), uglyRows());
        assertEquals(
                List.of("XX-01", "XX-02", "BB-01", "BB-02", "BB-03",
                        "GA4-01", "GA4-02", "MI-01"),
                sorted.stream().map(r -> r.get("itemCode")).toList(),
                "null group first, then Ten hang, stable inside");
        // Master-detail groups sort group-first too (C2 round2:
        // Pageless DB collation vs preview/PDF vi-VN alignment).
        assertEquals(sorted, ReportGroupMerge.sortedRows(
                masterDef(false), uglyRows()));
    }

    // ---------- mode 1 render + parse-back ----------

    @Test
    void mergeRowsPrintAnchorsSubtotalsAndTotals() throws Exception {
        JasperPrint print = renderer.fill(mergeDef(), uglyRows(),
                Map.of());
        List<JRPrintText> anchors = anchors(print);
        // S7: null rows merge into one placeholder anchor:
        // placeholder + But bi + Giay A4 + May in.
        assertEquals(4, anchors.size(),
                () -> anchors.stream()
                        .map(JRPrintText::getFullText).toList()
                        .toString());
        assertEquals(1, anchors.stream().filter(t -> t.getFullText()
                .contains("Bút bi Thiên Long")).count());
        JRPrintText butBi = anchors.stream().filter(t -> t
                .getFullText().contains("Bút bi")).findFirst()
                .orElseThrow();
        // Rowspan: anchor taller than one detail row (3 rows).
        int detailHeight = texts(print).stream()
                .filter(t -> "detail:itemCode".equals(t.getKey()))
                .mapToInt(JRPrintText::getHeight).min().orElse(0);
        assertTrue(butBi.getHeight() >= detailHeight * 3 - 2,
                "anchor height " + butBi.getHeight()
                        + " vs detail " + detailHeight);
        String all = texts(print).stream()
                .map(JRPrintText::getFullText)
                .reduce("", (a, b) -> a + "\n" + b);
        // Subtotals: null 21.000, But 300.000, Giay 455.000,
        // May in huge, grand = sum.
        assertTrue(all.contains("21.000"), all);
        assertTrue(all.contains("300.000"), all);
        assertTrue(all.contains("455.000"), all);
        assertTrue(all.contains("987.653.333.345.679"), all);
        assertTrue(all.contains("987.653.334.121.679"), all);
        assertTrue(all.contains("CÔNG TY TNHH"), all);
        assertTrue(all.contains("Tên hàng"), "column header");
        assertTrue(all.contains("(Không có giá trị)"),
                "null merge group prints an explicit placeholder");
        assertTrue(all.contains("Cộng Bút bi Thiên Long"),
                "generic subtotal label carries its group scope");
        // Header row invariant: every leaf header cell shares one
        // top, height and bottom even when "Số lượng" wraps, and
        // the first detail row starts exactly at that bottom.
        List<JRPrintText> headers = texts(print).stream()
                .filter(t -> t.getKey() != null
                        && t.getKey().startsWith("thead:"))
                .toList();
        assertTrue(headers.size() >= 5, headers.toString());
        int headerY = headers.get(0).getY();
        int headerHeight = headers.get(0).getHeight();
        for (JRPrintText header : headers) {
            assertEquals(headerY, header.getY(),
                    header.getKey() + " header top");
            assertEquals(headerHeight, header.getHeight(),
                    header.getKey() + " header height");
        }
        int firstDetailY = texts(print).stream()
                .filter(t -> t.getKey() != null
                        && (t.getKey().startsWith("detail:")
                                || t.getKey().startsWith("merge:")))
                .mapToInt(JRPrintText::getY).min().orElse(-1);
        assertEquals(headerY + headerHeight, firstDetailY,
                "detail starts at the shared header bottom");
        assertFalse(all.contains("khong-duoc-in"),
                "sensitive field never prints");
    }

    @Test
    void mergeRowsPdfXlsxDocxParseBackSameFixture()
            throws Exception {
        Map<String, Object> def = mergeDef();
        List<Map<String, Object>> rows = uglyRows();
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        byte[] xlsx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX);
        byte[] docx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.DOCX);
        evidence("merge-rows.pdf", pdf);
        evidence("merge-rows.xlsx", xlsx);
        evidence("merge-rows.docx", docx);

        String pdfText = pdfText(pdf);
        // Merge cell once + scoped subtotal label once.
        assertEquals(2, count(pdfText, "Bút bi Thiên Long"),
                pdfText);
        assertEquals(2, count(pdfText, "Giấy A4 Double A"), pdfText);
        assertTrue(pdfText.contains("(Không có giá trị)"), pdfText);
        assertTrue(pdfText.contains("300.000"), pdfText);
        assertTrue(pdfText.contains("TỔNG CỘNG"), pdfText);
        assertTrue(pdfText.contains("Số lượng"),
                "header must not clip to its first word: " + pdfText);
        assertFalse(pdfText.contains("khong-duoc-in"));

        Map<String, String> xlsxXml = zipXml(xlsx);
        String shared = xlsxXml.getOrDefault(
                "xl/sharedStrings.xml", "");
        String sheet = xlsxXml.entrySet().stream()
                .filter(e -> e.getKey().startsWith("xl/worksheets/"))
                .map(Map.Entry::getValue).findFirst().orElse("");
        assertEquals(2, count(shared, "Bút bi Thiên Long"), shared);
        assertEquals(2, count(shared, "Giấy A4 Double A"), shared);
        // True vertical merged cells for multi-row groups.
        Matcher merges = Pattern.compile(
                "<mergeCell ref=\"([A-Z]+)(\\d+):([A-Z]+)(\\d+)\"/>")
                .matcher(sheet);
        int verticalMerges = 0;
        int maxSpan = 0;
        while (merges.find()) {
            // Vertical merge = row span > 1; the merged column
            // may span several grid columns (B9:C11).
            int span = Integer.parseInt(merges.group(4))
                    - Integer.parseInt(merges.group(2)) + 1;
            if (span > 1) {
                verticalMerges++;
                maxSpan = Math.max(maxSpan, span);
            }
        }
        assertTrue(verticalMerges >= 2,
                "xlsx vertical merges: " + sheet);
        assertTrue(maxSpan >= 3, "But bi span 3 rows: " + sheet);
        // Formula injection neutralised, huge money numeric.
        assertFalse(sheet.contains("<f>"),
                "no live Excel formula: " + sheet);
        assertTrue(shared.contains("1+1 khong phai cong thuc"),
                shared);
        // Huge money stays a numeric XLSX cell (Excel double
        // serialisation may use E notation for 15 digits).
        Matcher numbers = Pattern.compile("<v>([0-9.E+-]+)</v>")
                .matcher(sheet);
        boolean hugeNumeric = false;
        while (numbers.find()) {
            try {
                if (new BigDecimal(numbers.group(1)).compareTo(
                        new BigDecimal("987653333345679")) == 0) {
                    hugeNumeric = true;
                }
            } catch (NumberFormatException ignored) {
                // shared-string indexes are not numbers here
            }
        }
        assertTrue(hugeNumeric, sheet);

        String docxXml = zipXml(docx).getOrDefault(
                "word/document.xml", "");
        assertEquals(2, count(docxXml, "Bút bi Thiên Long"));
        assertTrue(docxXml.contains("vMerge"),
                "docx vertical merge");
        assertTrue(count(docxXml, "vMerge") >= 4, docxXml.length()
                + "");
        assertTrue(docxXml.contains("300.000")
                || docxXml.contains("300000"), "docx subtotal");
    }

    @Test
    void mergeGroupCrossingPageRepeatsHeaderAndContinuation()
            throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 70; i++) {
            rows.add(row("Hàng qua trang", "QT-" + i, "1", "1000",
                    "dòng " + i));
        }
        rows.add(row("Hàng cuối", "CUOI-1", "1", "5000", null));
        JasperPrint print = renderer.fill(mergeDef(), rows,
                Map.of());
        assertTrue(print.getPages().size() >= 2,
                "pages=" + print.getPages().size());
        for (var page : print.getPages()) {
            List<JRPrintText> pageTexts = new ArrayList<>();
            collectTexts(page.getElements(), pageTexts);
            assertTrue(pageTexts.stream()
                    .map(JRPrintText::getFullText)
                    .anyMatch(t -> t.contains("Tên hàng")),
                    "column header repeats every page");
        }
        List<JRPrintText> anchors = anchors(print);
        assertTrue(anchors.stream().anyMatch(t -> t.getFullText()
                .equals("Hàng qua trang (tiếp)")),
                () -> {
                    StringBuilder dump = new StringBuilder();
                    for (int i = 0; i < print.getPages().size(); i++) {
                        dump.append("page ").append(i).append(": ");
                        for (JRPrintElement e : print.getPages()
                                .get(i).getElements()) {
                            if (e.getKey() != null) {
                                dump.append(e.getKey()).append("@")
                                        .append(e.getY()).append("+")
                                        .append(e.getHeight())
                                        .append(" ");
                            }
                        }
                        dump.append("\n");
                    }
                    return dump.toString();
                });
        JRPrintText continuation = anchors.stream()
                .filter(t -> t.getFullText().endsWith("(tiếp)"))
                .findFirst().orElseThrow();
        int footerTop = texts(print).stream()
                .filter(t -> t.getKey() != null
                        && t.getKey().startsWith("gsubtotal:"))
                .mapToInt(JRPrintText::getY).max().orElse(0);
        assertTrue(continuation.getY()
                        + continuation.getHeight() <= footerTop + 1,
                "continuation cell must not run past the footer: "
                        + continuation.getY() + "+"
                        + continuation.getHeight()
                        + " vs footer " + footerTop);
        String all = texts(print).stream()
                .map(JRPrintText::getFullText)
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(all.contains("70.000"), "subtotal qua trang");
        assertTrue(all.contains("75.000"), "grand total");
        // Same fixture in all formats parses back.
        byte[] continuationPdf = renderer.render(mergeDef(), rows,
                Map.of(), JasperReportRenderer.Format.PDF);
        evidence("merge-rows-continuation.pdf", continuationPdf);
        evidence("merge-rows-continuation.xlsx",
                renderer.render(mergeDef(), rows, Map.of(),
                        JasperReportRenderer.Format.XLSX));
        evidence("merge-rows-continuation.docx",
                renderer.render(mergeDef(), rows, Map.of(),
                        JasperReportRenderer.Format.DOCX));
        String pdfText = pdfText(continuationPdf);
        assertTrue(pdfText.contains("(tiếp)"), pdfText);
        String sheet = zipXml(renderer.render(mergeDef(), rows,
                Map.of(), JasperReportRenderer.Format.XLSX))
                .entrySet().stream()
                .filter(e -> e.getKey()
                        .startsWith("xl/worksheets/"))
                .map(Map.Entry::getValue).findFirst().orElse("");
        assertTrue(Pattern.compile(
                "<mergeCell ref=\"[A-Z]+\\d+:[A-Z]+\\d+\"/>")
                .matcher(sheet).find(), sheet);
        String docxXml = zipXml(renderer.render(mergeDef(), rows,
                Map.of(), JasperReportRenderer.Format.DOCX))
                .getOrDefault("word/document.xml", "");
        assertTrue(docxXml.contains("(tiếp)"), "docx continuation");
        assertTrue(docxXml.contains("vMerge"));
    }

    @Test
    void maskedMergeFieldRefusesRender() {
        var refused = assertThrows(
                JasperReportRenderer.InvalidDefinition.class,
                () -> renderer.render(mergeDef(), uglyRows(),
                        Map.of(), JasperReportRenderer.Format.PDF,
                        false, Set.of("itemName")));
        assertTrue(refused.getMessage()
                .contains("REPORT_MASKED_AGGREGATE"),
                refused.getMessage());
    }

    // ---------- mode 2 ----------

    @Test
    void masterDetailCongBeforeGhiChuAllFormats()
            throws Exception {
        for (boolean tableSubtotal : List.of(false, true)) {
            Map<String, Object> def = masterDef(tableSubtotal);
            JasperPrint print = renderer.fill(def, uglyRows(),
                    Map.of());
            // Every Cong row sits above its Ghi chu row.
            // Absolute Y: native frame children are
            // frame-relative, raw Y orders nothing there.
            List<PlacedText> placed = placedTexts(print);
            List<JRPrintText> all = texts(print);
            for (PlacedText note : placed) {
                if (!note.text().getFullText()
                        .startsWith("Ghi chú:")) {
                    continue;
                }
                boolean congAbove = placed.stream().anyMatch(t -> t
                        .text().getFullText().startsWith("Cộng")
                        && t.y() < note.y());
                assertTrue(congAbove,
                        "Cong truoc Ghi chu, tableSubtotal="
                                + tableSubtotal);
            }
            String joined = all.stream()
                    .map(JRPrintText::getFullText)
                    .reduce("", (a, b) -> a + "\n" + b);
            assertTrue(joined.contains("Tên hàng: Bút bi"), joined);
        assertTrue(joined.contains(
                "Tên hàng: (Không có giá trị)"), joined);
            assertTrue(joined.contains("300.000"), joined);
            byte[] masterPdf = renderer.render(def, uglyRows(),
                    Map.of(), JasperReportRenderer.Format.PDF);
            evidence("master-detail-"
                    + (tableSubtotal ? "table-subtotal" : "authored")
                    + ".pdf", masterPdf);
            evidence("master-detail-"
                    + (tableSubtotal ? "table-subtotal" : "authored")
                    + ".xlsx", renderer.render(def, uglyRows(),
                            Map.of(),
                            JasperReportRenderer.Format.XLSX));
            evidence("master-detail-"
                    + (tableSubtotal ? "table-subtotal" : "authored")
                    + ".docx", renderer.render(def, uglyRows(),
                            Map.of(),
                            JasperReportRenderer.Format.DOCX));
            String pdfText = pdfText(masterPdf);
            assertTrue(pdfText.indexOf("Cộng") >= 0
                    && pdfText.indexOf("Cộng")
                            < pdfText.indexOf("Ghi chú:"), pdfText);
            String shared = zipXml(renderer.render(def, uglyRows(),
                    Map.of(), JasperReportRenderer.Format.XLSX))
                    .getOrDefault("xl/sharedStrings.xml", "");
            assertTrue(shared.contains("Bút bi"), shared);
            assertTrue(shared.contains("Ghi chú:"), shared);
            String docxXml = zipXml(renderer.render(def,
                    uglyRows(), Map.of(),
                    JasperReportRenderer.Format.DOCX))
                    .getOrDefault("word/document.xml", "");
            assertTrue(docxXml.indexOf("Cộng") >= 0
                    && docxXml.indexOf("Cộng")
                            < docxXml.indexOf("Ghi chú:"),
                    "docx Cong truoc Ghi chu");
        }
    }

    // ---------- pageless contract ----------

    @Test
    void pagelessMergeContractSortAnnotationMetadata() {
        List<RecordView> views = new ArrayList<>();
        String[][] data = {{"Khách B", "2000"}, {"Khách A", "1000"},
                {"Khách B", "3000"}, {"Khách A", "4000"}};
        for (int i = 0; i < data.length; i++) {
            views.add(new RecordView(UUID.randomUUID(), "tenant-a",
                    "invoice", 1, null, null, "HD-" + i, null,
                    "APPROVED",
                    Map.of("customer", data[i][0], "amount",
                            data[i][1], "salary", "777",
                            "note", "n" + i),
                    1, Instant.now(), "user-a", Instant.now(),
                    "user-a", null));
        }
        List<RecordQuery> captured = new ArrayList<>();
        RecordStore store = (RecordStore) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "definition" -> Optional.of(
                            new RecordTypeDefinition("tenant-a",
                                    "invoice", 1,
                                    RecordTypeDefinition
                                            .DefinitionStatus
                                            .PUBLISHED,
                                    null,
                                    List.of(
                                            new FieldDef("customer",
                                                    "text",
                                                    FieldKind.SCALAR,
                                                    false, false, true,
                                                    true, true, null,
                                                    null, null, null,
                                                    null, null, null,
                                                    null, Map.of(),
                                                    null, false, false,
                                                    null, null),
                                            new FieldDef("amount",
                                                    "decimal",
                                                    FieldKind.SCALAR,
                                                    false, false, true,
                                                    false, true, null,
                                                    null, null, null,
                                                    null, null, null,
                                                    null, Map.of(),
                                                    null, false, false,
                                                    null, null),
                                            ReportTestSupport.field(
                                                    "salary", "decimal",
                                                    true),
                                            ReportTestSupport.field(
                                                    "note", "text",
                                                    false)),
                                    List.of("access-design"),
                                    "DRAFT", "hash", Map.of()));
                    case "query" -> {
                        captured.add((RecordQuery) args[2]);
                        yield new RecordPage(views, "off:4", 8);
                    }
                    case "toString" -> "fake-merge-store";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
        ReportDatasetResolver resolver = new ReportDatasetResolver(
                store, ReportTestSupport.gate(
                        Set.of("customer", "amount", "note"),
                        Set.of(), new AtomicReference<>()));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "pageless-gom");
        def.put("name", "pageless-gom");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10000,
                "fields", List.of(
                        field("customer", "STRING"),
                        field("amount", "MONEY"))));
        def.put("groups", List.of(Map.of("key", "byCustomer",
                "field", "customer", "displayMode", "MERGE_ROWS",
                "mergeColumnKeys", List.of("customer"))));
        Map<String, Object> table = el("lines", "TABLE", 0, 0, 186,
                6, Map.of());
        table.put("table", Map.of("columns", List.of(
                col("customer", "Khách hàng", 100, Map.of()),
                col("amount", "Số tiền", 86, Map.of(
                        "align", "RIGHT", "format", "#,##0"))),
                "repeatHeader", true));
        def.put("bands", List.of(band("detail", "DETAIL", null, 6,
                List.of(table))));
        assertEquals(List.of(), codes(def),
                () -> validator.validate(def).toString());
        ActorContext actor = new ActorContext("tenant-a", "user-a",
                Set.of("accountant"), ActorContext.Source.UI);
        var page = resolver.resolvePage(actor, def, Map.of(),
                List.of(), new ReportDatasetResolver.PageRequest(
                        null, 4, null, List.of(), "amount", "DESC",
                        false));
        // Query sort leads with the group field, runtime secondary.
        assertEquals("customer",
                captured.get(0).sort().get(0).field());
        assertEquals("amount", captured.get(0).sort().get(1).field());
        assertEquals(List.of("Khách A", "Khách A", "Khách B",
                "Khách B"),
                page.rows().stream().map(r -> r.get("customer"))
                        .toList());
        @SuppressWarnings("unchecked")
        Map<String, Object> firstMerge = (Map<String, Object>)
                page.rows().get(0).get("__merge");
        @SuppressWarnings("unchecked")
        Map<String, Object> span = (Map<String, Object>)
                firstMerge.get("customer");
        assertEquals(true, span.get("first"));
        assertEquals(2, span.get("rowSpan"));
        @SuppressWarnings("unchecked")
        Map<String, Object> lastSpan = (Map<String, Object>)
                ((Map<String, Object>) page.rows().get(3)
                        .get("__merge")).get("customer");
        assertEquals(true, lastSpan.get("openEnded"),
                "span touching page end with more pages");
        assertEquals("MERGE_ROWS",
                page.mergeGroups().get(0).get("displayMode"));
        assertEquals(List.of("customer"),
                page.mergeGroups().get(0).get("mergeColumnKeys"));
        assertEquals(Operation.EXPORT, Operation.EXPORT);
    }
}
