package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * Integrator evidence (2026-12-26): du lieu qua
 * ReportDatasetResolver that (catalog tenant-a, gate RBAC EXPORT,
 * masking field sensitive salary) roi export/in PDF/XLSX/DOCX ca
 * hai mode gom Ten hang, parse-back dong/tong. RecordStore la fake
 * ap sort nhu recordstore that; khong co tenant/IdP that tren EC2
 * cho code moi (app 8080 la jar cu) nen lop HTTP/IdP la BLOCKED,
 * ghi ro trong bao cao integrator.
 */
class ReportGroupItemNameRealDataEvidenceTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final ActorContext actor = new ActorContext("tenant-a",
            "user-a", Set.of("accountant"), ActorContext.Source.UI);

    // ---------- fake store/gate (RBAC + masking that o resolver) --

    private static FieldDef catalogField(String name, String type,
            boolean sensitive) {
        return new FieldDef(name, type, FieldKind.SCALAR, false,
                false, true, true, true, null, null, null, null,
                null, null, null, null, Map.of(), null, false,
                sensitive, null, null);
    }

    private static RecordView view(Map<String, Object> data) {
        return new RecordView(UUID.randomUUID(), "tenant-a",
                "sale_line", 1, null, null, "HD-1", null, "APPROVED",
                data, 1, Instant.now(), "user-a", Instant.now(),
                "user-a", null);
    }

    private static Map<String, Object> data(String item, String code,
            String qty, String amount, String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("itemName", item);
        row.put("itemCode", code);
        row.put("qty", new BigDecimal(qty));
        row.put("amount", new BigDecimal(amount));
        row.put("note", note);
        row.put("salary", new BigDecimal("987654321"));
        return row;
    }

    /** Non-contiguous groups; store ap sort cua query nhu DB. */
    private static List<RecordView> views() {
        return new ArrayList<>(List.of(
                view(data("Bút bi Thiên Long", "BB-01", "10",
                        "50000", "hộp 20 cây")),
                view(data("Giấy A4 Double A", "GA4-01", "5",
                        "325000", "=1+1 khong phai cong thuc")),
                view(data("Bút bi Thiên Long", "BB-02", "20",
                        "100000", "đợt 2")),
                view(data("Giấy A4 Double A", "GA4-02", "2",
                        "130000", "giao nhiều dòng")),
                view(data("Bút bi Thiên Long", "BB-03", "30",
                        "150000", "đợt 3"))));
    }

    private RecordStore store() {
        RecordTypeDefinition type = new RecordTypeDefinition(
                "tenant-a", "sale_line", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(catalogField("itemName", "text", false),
                        catalogField("itemCode", "text", false),
                        catalogField("qty", "decimal", false),
                        catalogField("amount", "decimal", false),
                        catalogField("note", "text", false),
                        catalogField("salary", "decimal", true)),
                List.of("access-design"), "DRAFT", "hash", Map.of());
        return (RecordStore) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "definition" -> Optional.of(type);
                    case "query" -> {
                        RecordQuery query = (RecordQuery) args[2];
                        List<RecordView> rows = views();
                        for (int i = query.sort().size() - 1;
                                i >= 0; i--) {
                            var key = query.sort().get(i);
                            Comparator<RecordView> cmp =
                                    Comparator.comparing(v ->
                                            String.valueOf(v.data()
                                                    .get(key.field())));
                            rows.sort(key.ascending() ? cmp
                                    : cmp.reversed());
                        }
                        yield new RecordPage(rows, null, rows.size());
                    }
                    case "toString" -> "fake-sale-line-store";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    private DataAccessGate gate(boolean allowExport) {
        Set<String> uniform = Set.of("itemName", "itemCode", "qty",
                "amount", "note", "salary");
        return (DataAccessGate) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {DataAccessGate.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "authorize" -> {
                        Operation operation = (Operation) args[2];
                        if (!allowExport
                                && operation == Operation.EXPORT) {
                            throw new RecordStoreException(
                                    "DATA_ACCESS_DENIED",
                                    "no EXPORT");
                        }
                        yield new CompiledAccess(true, operation,
                                "TRUE", List.of(), uniform, uniform,
                                Set.of(), Set.of(), Set.of("salary"),
                                List.of(), Set.of(), false,
                                "test", 1);
                    }
                    case "assertFieldQueryable" -> null;
                    case "toString" -> "fake-gate-evidence";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    private ReportDatasetResolver resolver(boolean allowExport) {
        return new ReportDatasetResolver(store(), gate(allowExport));
    }

    // ---------- definition builders ----------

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

    private static Map<String, Object> field(String key,
            String type) {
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

    private static Map<String, Object> tableEl(boolean mergeMode) {
        Map<String, Object> amount = col("amount", "Thành tiền", 36,
                Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")));
        List<Map<String, Object>> columns = new ArrayList<>(List.of(
                col("itemName", "Tên hàng", 52, Map.of()),
                col("itemCode", "Mã hàng", 24, Map.of()),
                col("qty", "Số lượng", 18, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                amount,
                col("salary", "Lương", 24, Map.of("align", "RIGHT",
                        "format", "#,##0")),
                col("note", "Ghi chú dòng", 32, Map.of())));
        if (!mergeMode) {
            columns.removeIf(c -> "itemName".equals(c.get("key")));
            columns.get(0).put("width", mm(76));
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", mergeMode ? 3 : 2, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", mergeMode ? 3 : 2, "align", "RIGHT"));
        table.put("columns", columns);
        Map<String, Object> element = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        element.put("table", table);
        return element;
    }

    private Map<String, Object> definition(String mode) {
        boolean merge = "MERGE_ROWS".equals(mode);
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", merge ? "realdata-gom-ten-hang"
                : "realdata-master-ten-hang");
        def.put("name", def.get("key"));
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12)),
                "watermark", "BẢN GỐC"));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 10000);
        dataset.put("fields", List.of(
                field("itemName", "STRING"),
                field("itemCode", "STRING"),
                field("qty", "NUMBER"),
                field("amount", "MONEY"),
                field("note", "STRING"),
                field("salary", "MONEY")));
        if (!merge) {
            dataset.put("sort", List.of(Map.of("field", "itemName",
                    "direction", "ASC")));
        }
        def.put("dataset", dataset);
        def.put("styles", List.of(Map.of("key", "company",
                "bold", true, "fontSizePt", 14)));
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byItem");
        group.put("field", "itemName");
        group.put("displayMode", mode);
        if (merge) {
            group.put("mergeColumnKeys", List.of("itemName"));
        }
        group.put("pageBreakPolicy", "CONTINUOUS");
        group.put("repeatHeader", true);
        def.put("groups", List.of(group));
        List<Map<String, Object>> bands = new ArrayList<>();
        bands.add(band("title", "TITLE", null, 16, List.of(
                el("company", "TEXT", 0, 0, 186, 8, Map.of(
                        "text", "CÔNG TY TNHH THƯƠNG MẠI TOÀN PHÁT",
                        "styleKey", "company")),
                el("doc", "TEXT", 0, 8, 186, 7, Map.of("text",
                        "BẢNG KÊ HÀNG HOÁ — DỮ LIỆU THẬT QUA RESOLVER")))));
        if (!merge) {
            bands.add(band("gh", "GROUP_HEADER", "byItem", 8,
                    List.of(el("master", "TEXT", 0, 0, 186, 7,
                            Map.of("text",
                                    "Tên hàng: {{itemName}}")))));
        }
        bands.add(band("detail", "DETAIL", null, 6,
                List.of(tableEl(merge))));
        if (!merge) {
            bands.add(band("gf", "GROUP_FOOTER", "byItem", 7,
                    List.of(el("gn", "TEXT", 0, 0, 186, 6, Map.of(
                            "text", "Ghi chú: giao trong giờ "
                                    + "hành chính")))));
        }
        bands.add(band("pf", "PAGE_FOOTER", null, 8, List.of(
                el("pn", "PAGE_NUMBER", 150, 0, 36, 6, Map.of()))));
        def.put("bands", bands);
        assertEquals(List.of(),
                validator.validate(def).stream()
                        .map(e -> e.code()).toList(),
                () -> validator.validate(def).toString());
        return def;
    }

    // ---------- evidence + parse-back helpers ----------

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

    // ---------- tests ----------

    @Test
    void mergeRowsRealDataResolverExportParseBack()
            throws Exception {
        Map<String, Object> def = definition("MERGE_ROWS");
        var resolved = resolver(true).resolve(actor, def, Map.of(),
                Operation.EXPORT, 10_000, false);
        assertEquals(5, resolved.rows().size());
        assertTrue(resolved.maskedFields().contains("salary"),
                resolved.maskedFields().toString());
        // Group-first stable order from resolver.
        assertEquals(List.of("Bút bi Thiên Long",
                        "Bút bi Thiên Long", "Bút bi Thiên Long",
                        "Giấy A4 Double A", "Giấy A4 Double A"),
                resolved.rows().stream()
                        .map(r -> String.valueOf(r.get("itemName")))
                        .toList());
        assertFalse(String.valueOf(resolved.rows())
                .contains("987654321"), "salary masked in rows");

        byte[] pdf = renderer.render(def, resolved.rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        byte[] xlsx = renderer.render(def, resolved.rows(),
                Map.of(), JasperReportRenderer.Format.XLSX);
        byte[] docx = renderer.render(def, resolved.rows(),
                Map.of(), JasperReportRenderer.Format.DOCX);
        evidence("realdata-merge-rows.pdf", pdf);
        evidence("realdata-merge-rows.xlsx", xlsx);
        evidence("realdata-merge-rows.docx", docx);

        String pdfText = pdfText(pdf);
        assertEquals(2, count(pdfText, "Bút bi Thiên Long"),
                pdfText);
        assertEquals(2, count(pdfText, "Giấy A4 Double A"), pdfText);
        assertTrue(pdfText.contains("300.000"), pdfText);
        assertTrue(pdfText.contains("455.000"), pdfText);
        assertTrue(pdfText.contains("755.000"), pdfText);
        assertTrue(pdfText.contains("TỔNG CỘNG"), pdfText);
        assertFalse(pdfText.contains("987.654.321"), pdfText);
        assertFalse(pdfText.contains("987654321"), pdfText);

        Map<String, String> xlsxXml = zipXml(xlsx);
        String shared = xlsxXml.getOrDefault(
                "xl/sharedStrings.xml", "");
        String sheet = xlsxXml.entrySet().stream()
                .filter(e -> e.getKey().startsWith("xl/worksheets/"))
                .map(Map.Entry::getValue).findFirst().orElse("");
        assertEquals(2, count(shared, "Bút bi Thiên Long"), shared);
        assertTrue(sheet.contains("<mergeCell"), sheet);
        assertFalse(sheet.contains("<f>"), sheet);
        assertFalse(shared.contains("987654321"), shared);

        String docxXml = zipXml(docx).getOrDefault(
                "word/document.xml", "");
        assertEquals(2, count(docxXml, "Bút bi Thiên Long"));
        assertTrue(docxXml.contains("vMerge"), "docx vMerge");
        assertTrue(docxXml.contains("755.000")
                || docxXml.contains("755000"), "docx grand total");
        assertFalse(docxXml.contains("987654321"));
    }

    @Test
    void masterDetailRealDataResolverExportParseBack()
            throws Exception {
        Map<String, Object> def = definition("MASTER_DETAIL");
        var resolved = resolver(true).resolve(actor, def, Map.of(),
                Operation.EXPORT, 10_000, false);
        assertEquals(5, resolved.rows().size());
        assertTrue(resolved.maskedFields().contains("salary"));
        assertFalse(String.valueOf(resolved.rows())
                .contains("987654321"));

        byte[] pdf = renderer.render(def, resolved.rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        byte[] xlsx = renderer.render(def, resolved.rows(),
                Map.of(), JasperReportRenderer.Format.XLSX);
        byte[] docx = renderer.render(def, resolved.rows(),
                Map.of(), JasperReportRenderer.Format.DOCX);
        evidence("realdata-master-detail.pdf", pdf);
        evidence("realdata-master-detail.xlsx", xlsx);
        evidence("realdata-master-detail.docx", docx);

        String pdfText = pdfText(pdf);
        assertTrue(pdfText.contains("Tên hàng: Bút bi Thiên Long"),
                pdfText);
        assertTrue(pdfText.contains("Tên hàng: Giấy A4 Double A"),
                pdfText);
        assertTrue(pdfText.contains("300.000"), pdfText);
        assertTrue(pdfText.contains("455.000"), pdfText);
        assertTrue(pdfText.contains("755.000"), pdfText);
        // Cong (table subtotal) before Ghi chu (group footer).
        int cong = pdfText.indexOf("Cộng");
        int ghiChu = pdfText.indexOf("Ghi chú: giao");
        assertTrue(cong >= 0 && ghiChu > cong, pdfText);
        assertFalse(pdfText.contains("987654321"), pdfText);

        Map<String, String> xlsxXml = zipXml(xlsx);
        String shared = xlsxXml.getOrDefault(
                "xl/sharedStrings.xml", "");
        assertTrue(shared.contains("Bút bi Thiên Long"), shared);
        assertFalse(shared.contains("987654321"), shared);

        String docxXml = zipXml(docx).getOrDefault(
                "word/document.xml", "");
        assertTrue(docxXml.contains("Bút bi Thiên Long"));
        assertTrue(docxXml.contains("755.000")
                || docxXml.contains("755000"), "docx grand total");
        assertFalse(docxXml.contains("987654321"));
    }

    @Test
    void exportDeniedByRbacGateRefusesResolve() {
        Map<String, Object> def = definition("MERGE_ROWS");
        var refused = assertThrows(
                ReportDatasetResolver.Refused.class,
                () -> resolver(false).resolve(actor, def, Map.of(),
                        Operation.EXPORT, 10_000, false));
        assertEquals(403, refused.status());
    }
}
