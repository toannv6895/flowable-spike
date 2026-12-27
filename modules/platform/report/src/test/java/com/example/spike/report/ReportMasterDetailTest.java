package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Master-detail ban/mua hang: dau chung tu ({{customerName}} /
 * {{supplierName}} qua REFERENCE partner) + dong con nested
 * (lines) phang hoa thanh mot tap dong cho PDF/XLSX/DOCX/
 * Pageless; group subtotal + grand total, detail rong/1/nhieu,
 * multiline, null/thieu/type lan, masking/EXPORT dong con,
 * formula injection.
 */
class ReportMasterDetailTest {

    private final ActorContext actor = new ActorContext(
            "tenant-a", "user-a", Set.of("accountant"),
            ActorContext.Source.UI);

    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID SUPPLIER_ID = UUID.randomUUID();
    private static final UUID ITEM1 = UUID.randomUUID();
    private static final UUID ITEM2 = UUID.randomUUID();

    // ---------- type catalogs ----------

    private static FieldDef scalar(String name, String type) {
        // code indexed/searchable/unique nhu template ERP that.
        boolean code = "code".equals(name);
        return new FieldDef(name, type, FieldKind.SCALAR, false,
                code, code, code, false, null, null, null, null,
                null, null, null, null, Map.of(), null, false,
                false, null, null);
    }

    private static FieldDef ref(String name, String target) {
        return new FieldDef(name, null, FieldKind.REFERENCE, false,
                false, false, false, false, null, null, null, null,
                null, null,
                new FieldDef.ReferenceDef(target,
                        FieldDef.OnDeleteBehavior.BLOCK),
                null, Map.of(), null, false, false, null, null);
    }

    private static FieldDef child(String name, String childType) {
        return new FieldDef(name, null,
                FieldKind.CHILD_COLLECTION, false, false, false,
                false, false, null, null, null, null, null, null,
                null, new FieldDef.ChildDef(childType, "lineNo"),
                Map.of(), null, false, false, null, null);
    }

    private static RecordTypeDefinition type(String key,
                                             List<FieldDef> fields) {
        return new RecordTypeDefinition("tenant-a", key, 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                null, fields, List.of("accountant"), "DRAFT",
                "hash", Map.of());
    }

    private static Map<String, RecordTypeDefinition> catalogs() {
        Map<String, RecordTypeDefinition> out =
                new LinkedHashMap<>();
        out.put("erp_partner", type("erp_partner", List.of(
                scalar("code", "string"), scalar("name", "string"),
                ReportTestSupport.field("taxCode", "string", true))));
        out.put("erp_item", type("erp_item", List.of(
                scalar("code", "string"), scalar("name", "string"))));
        List<FieldDef> lineFields = List.of(
                ref("item", "erp_item"), scalar("itemCode", "string"),
                scalar("qty", "decimal"),
                scalar("unitPrice", "decimal"),
                scalar("discountRate", "decimal"),
                scalar("vatRate", "decimal"),
                scalar("amount", "decimal"),
                scalar("vatAmount", "decimal"),
                scalar("totalWithVat", "decimal"),
                scalar("note", "string"));
        out.put("erp_sales_invoice_line",
                type("erp_sales_invoice_line", lineFields));
        out.put("erp_purchase_invoice_line",
                type("erp_purchase_invoice_line", lineFields));
        List<FieldDef> headerFields = List.of(
                scalar("code", "string"), ref("partner", "erp_partner"),
                scalar("issueDate", "date"),
                scalar("subtotal", "decimal"),
                scalar("vatTotal", "decimal"),
                scalar("totalAmount", "decimal"),
                scalar("note", "string"),
                child("lines", "erp_sales_invoice_line"));
        out.put("erp_sales_invoice",
                type("erp_sales_invoice", headerFields));
        List<FieldDef> purchaseHeader = new ArrayList<>(headerFields);
        purchaseHeader.set(purchaseHeader.size() - 1,
                child("lines", "erp_purchase_invoice_line"));
        out.put("erp_purchase_invoice",
                type("erp_purchase_invoice", purchaseHeader));
        return out;
    }

    private static RecordView view(String typeKey, UUID id,
                                   Map<String, Object> data) {
        return new RecordView(id, "tenant-a", typeKey, 1, null, null,
                null, null, "ISSUED", data, 1, Instant.now(),
                "user-a", Instant.now(), "user-a", null);
    }

    private static Map<String, Object> line(UUID item, String code,
            Object qty, String price, String amount, String vat,
            String total, String note) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("item", item.toString());
        data.put("itemCode", code);
        data.put("qty", qty);
        data.put("unitPrice", price);
        data.put("discountRate", "0");
        data.put("vatRate", "10");
        data.put("amount", amount);
        data.put("vatAmount", vat);
        data.put("totalWithVat", total);
        if (note != null) {
            data.put("note", note);
        }
        return data;
    }

    /** Du lieu: HD-001 2 dong, HD-002 rong, HD-003 1 dong. */
    private static final class FakeData {
        final Map<String, RecordTypeDefinition> catalogs =
                catalogs();
        final Map<UUID, RecordView> masters = new LinkedHashMap<>();
        final Map<UUID, List<RecordView>> children =
                new LinkedHashMap<>();
        final Map<String, RecordView> targets =
                new LinkedHashMap<>();
        boolean partnerReadable = true;

        FakeData() {
            UUID hd1 = UUID.randomUUID();
            UUID hd2 = UUID.randomUUID();
            UUID hd3 = UUID.randomUUID();
            masters.put(hd1, view("erp_sales_invoice", hd1, Map.of(
                    "code", "HD-001", "partner",
                    PARTNER_ID.toString(), "issueDate", "2026-12-25",
                    "subtotal", "3000000", "vatTotal", "300000",
                    "totalAmount", "3300000",
                    "note", "Giao hàng\ntrong giờ hành chính")));
            children.put(hd1, List.of(
                    view("erp_sales_invoice_line", UUID.randomUUID(),
                            line(ITEM1, "HH-01", "2.5", "400000",
                                    "1000000", "100000", "1100000",
                                    "Đóng gói\ncẩn thận")),
                    view("erp_sales_invoice_line", UUID.randomUUID(),
                            line(ITEM2, "HH-02", 4, "500000",
                                    "2000000", "200000", "2200000",
                                    null))));
            masters.put(hd2, view("erp_sales_invoice", hd2, Map.of(
                    "code", "HD-002", "partner",
                    PARTNER_ID.toString(), "issueDate", "2026-12-25",
                    "subtotal", "0", "vatTotal", "0",
                    "totalAmount", "0")));
            children.put(hd2, List.of());
            masters.put(hd3, view("erp_sales_invoice", hd3, Map.of(
                    "code", "HD-003", "partner",
                    PARTNER_ID.toString(), "issueDate", "2026-12-25",
                    "subtotal", "500000", "vatTotal", "50000",
                    "totalAmount", "550000")));
            children.put(hd3, List.of(view(
                    "erp_sales_invoice_line", UUID.randomUUID(),
                    line(ITEM1, "HH-01", "1", "500000", "500000",
                            "50000", "550000", "=1+1 khong phai cong thuc"))));
            targets.put("erp_partner:" + PARTNER_ID,
                    view("erp_partner", PARTNER_ID, Map.of(
                            "code", "KH-01",
                            "name", "Công ty TNHH Minh Anh",
                            "taxCode", "0101234567")));
            targets.put("erp_partner:" + SUPPLIER_ID,
                    view("erp_partner", SUPPLIER_ID, Map.of(
                            "code", "NCC-01",
                            "name", "Nhà cung cấp Sông Hồng")));
            targets.put("erp_item:" + ITEM1, view("erp_item", ITEM1,
                    Map.of("code", "HH-01",
                            "name", "Gạch ốp lát 60x60\nmen bóng")));
            targets.put("erp_item:" + ITEM2, view("erp_item", ITEM2,
                    Map.of("code", "HH-02",
                            "name", "=SUM(A1:A9) Sơn nước")));
        }

        RecordStore store() {
            return (RecordStore) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[] {RecordStore.class},
                    (proxy, method, args) -> switch (
                            method.getName()) {
                        case "definition" -> Optional.ofNullable(
                                catalogs.get((String) args[1]));
                        case "query" -> new RecordPage(
                                new ArrayList<>(masters.values()),
                                null, masters.size());
                        case "children" -> {
                            List<RecordView> rows = children
                                    .getOrDefault((UUID) args[1],
                                            List.of());
                            yield new RecordPage(rows, null,
                                    rows.size());
                        }
                        case "get" -> {
                            if (!partnerReadable
                                    && "erp_partner".equals(args[1])) {
                                yield Optional.empty();
                            }
                            yield Optional.ofNullable(targets.get(
                                    args[1] + ":" + args[2]));
                        }
                        case "myOperations" -> List.of("READ",
                                "EXPORT");
                        case "toString" -> "fake-master-detail";
                        default -> throw new UnsupportedOperationException(
                                method.getName());
                    });
        }
    }

    /** Gate: EXPORT bi chan tren cac loai trong deniedExport. */
    private static DataAccessGate gate(Set<String> deniedExport) {
        return (DataAccessGate) Proxy.newProxyInstance(
                ReportMasterDetailTest.class.getClassLoader(),
                new Class<?>[] {DataAccessGate.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "authorize" -> {
                        RecordTypeDefinition def =
                                (RecordTypeDefinition) args[1];
                        Operation operation = (Operation) args[2];
                        if (operation == Operation.EXPORT
                                && deniedExport.contains(
                                        def.typeKey())) {
                            throw new RecordStoreException(
                                    "DATA_ACCESS_DENIED", "denied");
                        }
                        Set<String> uniform = new java.util.LinkedHashSet<>();
                        def.safeFields().forEach(
                                f -> uniform.add(f.name()));
                        yield new CompiledAccess(true, operation,
                                "TRUE", List.of(), uniform, uniform,
                                Set.of(), Set.of(), Set.of(),
                                List.of(), Set.of(), false, "test", 1);
                    }
                    case "assertFieldQueryable" -> null;
                    case "toString" -> "fake-gate-md";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    private static Map<String, Object> fixture(String name)
            throws Exception {
        Path path = Path.of("..", "..", "..", "contracts",
                "report", "examples", name);
        if (!Files.exists(path)) {
            path = Path.of("contracts", "report", "examples", name);
        }
        return new ObjectMapper().readValue(
                Files.readString(path),
                new TypeReference<Map<String, Object>>() {
                });
    }

    private ReportDatasetResolver resolver(FakeData data,
                                           Set<String> denied) {
        return new ReportDatasetResolver(data.store(), gate(denied));
    }

    // ---------- resolver ----------

    @Test
    void flattenSalesManyEmptyOneWithReferenceNames()
            throws Exception {
        FakeData data = new FakeData();
        var resolved = resolver(data, Set.of()).resolve(actor,
                fixture("sales-invoice-master-detail.report.json"),
                Map.of(), Operation.EXPORT, 10_000, false);
        assertEquals(4, resolved.rows().size(),
                "2 dong + 1 dong rong + 1 dong");
        assertEquals(4, resolved.totalCount());
        assertFalse(resolved.truncated());
        Map<String, Object> first = resolved.rows().get(0);
        assertEquals("Công ty TNHH Minh Anh",
                first.get("customerName"));
        assertEquals("Gạch ốp lát 60x60\nmen bóng",
                first.get("itemName"));
        assertEquals(new BigDecimal("2.5"), first.get("qty"),
                "qty chuoi ep kieu");
        assertEquals("Đóng gói\ncẩn thận", first.get("lineNote"));
        assertEquals(Boolean.FALSE, first.get("__detailEmpty"));
        Map<String, Object> empty = resolved.rows().get(2);
        assertEquals("HD-002", empty.get("code"));
        assertEquals(Boolean.TRUE, empty.get("__detailEmpty"));
        assertNull(empty.get("amount"));
        assertNull(empty.get("itemName"));
        // Tong dong phang doi chieu tong dau chung tu.
        BigDecimal amount = resolved.rows().stream()
                .map(r -> (BigDecimal) r.get("amount"))
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal vat = resolved.rows().stream()
                .map(r -> (BigDecimal) r.get("vatAmount"))
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = resolved.rows().stream()
                .map(r -> (BigDecimal) r.get("totalWithVat"))
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("3500000"), amount);
        assertEquals(new BigDecimal("350000"), vat);
        assertEquals(new BigDecimal("3850000"), total);
        assertFalse(resolved.rows().toString()
                .contains(PARTNER_ID.toString()), "khong UUID tho");
        assertFalse(resolved.rows().toString()
                .contains("0101234567"), "khong lo ma so thue");
    }

    @Test
    void purchaseSupplierPlaceholderData() throws Exception {
        FakeData data = new FakeData();
        UUID hd = UUID.randomUUID();
        data.masters.clear();
        data.children.clear();
        data.masters.put(hd, view("erp_purchase_invoice", hd,
                Map.of("code", "MH-001", "partner",
                        SUPPLIER_ID.toString(),
                        "issueDate", "2026-12-25",
                        "subtotal", "1000000", "vatTotal", "100000",
                        "totalAmount", "1100000")));
        data.children.put(hd, List.of(view(
                "erp_purchase_invoice_line", UUID.randomUUID(),
                line(ITEM1, "HH-01", "2", "500000", "1000000",
                        "100000", "1100000", null))));
        var resolved = resolver(data, Set.of()).resolve(actor,
                fixture("purchase-invoice-master-detail.report.json"),
                Map.of(), Operation.EXPORT, 10_000, false);
        assertEquals(1, resolved.rows().size());
        assertEquals("Nhà cung cấp Sông Hồng",
                resolved.rows().get(0).get("supplierName"));
    }

    @Test
    void referenceUnreadableMasksNameNoUuid() throws Exception {
        FakeData data = new FakeData();
        data.partnerReadable = false;
        var resolved = resolver(data, Set.of()).resolve(actor,
                fixture("sales-invoice-master-detail.report.json"),
                Map.of(), Operation.EXPORT, 10_000, false);
        assertNull(resolved.rows().get(0).get("customerName"));
        assertFalse(resolved.rows().toString()
                .contains(PARTNER_ID.toString()));
    }

    @Test
    void childExportDeniedFailsClosedPreviewSamples()
            throws Exception {
        FakeData data = new FakeData();
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        var refused = assertThrows(
                ReportDatasetResolver.Refused.class,
                () -> resolver(data,
                        Set.of("erp_sales_invoice_line"))
                        .resolve(actor, def, Map.of(),
                                Operation.EXPORT, 10_000, false));
        assertEquals(403, refused.status());
        // Preview khong EXPORT dong con: mau tong hop co truong con.
        var preview = resolver(data,
                Set.of("erp_sales_invoice_line"))
                .resolvePreview(actor, def, Map.of(), 500, List.of());
        assertEquals("sample", preview.mode());
        assertTrue(preview.fieldKeys().contains("itemName"));
        assertTrue(preview.rows().get(0).containsKey("amount"));
    }

    @Test
    void catalogExposesReferenceAndDetailFields() {
        FakeData data = new FakeData();
        var catalog = resolver(data, Set.of()).catalog(actor,
                "RECORD_TYPE", "erp_sales_invoice");
        assertTrue(catalog.fields().stream().anyMatch(f ->
                f.key().equals("partner")
                        && f.type().equals("STRING")));
        assertEquals(1, catalog.details().size());
        assertEquals("lines", catalog.details().get(0).childField());
        assertTrue(catalog.details().get(0).fields().stream()
                .anyMatch(f -> f.key().equals("item")));
        assertTrue(catalog.details().get(0).fields().stream()
                .anyMatch(f -> f.key().equals("amount")));
    }

    @Test
    void sampleRowsKeepDetailFields() throws Exception {
        FakeData data = new FakeData();
        var sample = resolver(data, Set.of()).sample(
                fixture("sales-invoice-master-detail.report.json"),
                List.of(Map.of("code", "HD-M",
                        "customerName", "Khách mẫu",
                        "itemName", "Hàng mẫu", "qty", "3",
                        "amount", "900000")),
                500);
        assertEquals("Hàng mẫu",
                sample.rows().get(0).get("itemName"));
        assertEquals(new BigDecimal("900000"),
                sample.rows().get(0).get("amount"));
    }

    @Test
    void pagelessPageFlattenAndTotals() throws Exception {
        FakeData data = new FakeData();
        var page = resolver(data, Set.of()).resolvePage(actor,
                fixture("sales-invoice-master-detail.report.json"),
                Map.of(), List.of(),
                new ReportDatasetResolver.PageRequest(null, 100,
                        null, List.of(), null, null, true));
        assertEquals(4, page.rows().size());
        assertEquals(3, page.totalCount(), "tong master");
        assertEquals(new BigDecimal("3500000"),
                page.totals().get("amount"));
        assertEquals(new BigDecimal("3850000"),
                page.totals().get("totalWithVat"));
        assertFalse(page.totalsTruncated());
    }

    // ---------- validator / placeholder ----------

    @Test
    void fixturesValidateClean() throws Exception {
        var validator = new ReportDefinitionValidator();
        assertEquals(List.of(), validator.validate(fixture(
                "sales-invoice-master-detail.report.json")));
        assertEquals(List.of(), validator.validate(fixture(
                "purchase-invoice-master-detail.report.json")));
    }

    @SuppressWarnings("unchecked")
    @Test
    void placeholderAndDetailValidation() throws Exception {
        var validator = new ReportDefinitionValidator();
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        // Placeholder khoa la.
        Map<String, Object> bad = new ObjectMapper().readValue(
                new ObjectMapper().writeValueAsString(def),
                new TypeReference<Map<String, Object>>() {
                });
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) bad.get("bands");
        List<Map<String, Object>> gh = (List<Map<String, Object>>)
                bands.get(2).get("elements");
        gh.get(0).put("text", "Khách: {{customer.name}}");
        assertTrue(validator.validate(bad).stream().anyMatch(e ->
                e.code().equals("REPORT_PLACEHOLDER")));
        gh.get(0).put("text", "Khách: {{unknownField}}");
        assertTrue(validator.validate(bad).stream().anyMatch(e ->
                e.code().equals("REPORT_PLACEHOLDER_FIELD")));
        // Sort theo truong dong con bi chan.
        Map<String, Object> dataset =
                (Map<String, Object>) bad.get("dataset");
        gh.get(0).put("text", "Khách: {{customerName}}");
        dataset.put("sort", List.of(Map.of("field", "amount",
                "direction", "ASC")));
        assertTrue(validator.validate(bad).stream().anyMatch(e ->
                e.code().equals("REPORT_SORT_FIELD")));
    }

    // ---------- render ----------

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

    private static String unzipText(byte[] zip, String suffix)
            throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                byte[] bytes = in.readAllBytes();
                if (entry.getName().endsWith(suffix)) {
                    out.append(new String(bytes,
                            StandardCharsets.UTF_8));
                }
            }
        }
        return out.toString();
    }

    @Test
    void renderFormatsSameRowsAndTotals() throws Exception {
        FakeData data = new FakeData();
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        var resolved = resolver(data, Set.of()).resolve(actor, def,
                Map.of(), Operation.EXPORT, 10_000, false);
        JasperReportRenderer renderer = new JasperReportRenderer();
        String text = allText(renderer.fill(def, resolved.rows(),
                Map.of()));
        assertTrue(text.contains("Công ty TNHH Minh Anh"), text);
        assertTrue(text.contains("Khách hàng:"), text);
        assertTrue(text.contains("HD-001") && text.contains("HD-002")
                && text.contains("HD-003"), text);
        assertTrue(text.contains("3.000.000"),
                "subtotal HD-001: " + text);
        assertTrue(text.contains("3.850.000"),
                "grand total: " + text);
        assertTrue(text.contains("Gạch ốp lát"), text);
        assertFalse(text.contains("{{"), "placeholder da thay");

        byte[] pdf = renderer.render(def, resolved.rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        PdfReader reader = new PdfReader(pdf);
        StringBuilder pdfText = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            pdfText.append(new PdfTextExtractor(reader)
                    .getTextFromPage(i));
        }
        assertTrue(pdfText.toString().contains("Minh Anh"));
        assertTrue(pdfText.toString().contains("3.850.000"));

        byte[] xlsx = renderer.render(def, resolved.rows(), Map.of(),
                JasperReportRenderer.Format.XLSX);
        String xlsxXml = unzipText(xlsx, ".xml");
        assertTrue(xlsxXml.contains("Minh Anh"), "xlsx khach hang");
        assertFalse(xlsxXml.contains("<f>"),
                "khong cong thuc Excel song");
        assertTrue(xlsxXml.contains("'=SUM(A1:A9)")
                        || xlsxXml.contains("&apos;=SUM(A1:A9)"),
                "ten hang formula bi vo hieu: " + xlsxXml);
        assertTrue(xlsxXml.contains("3850000"),
                "xlsx grand total numeric");

        byte[] docx = renderer.render(def, resolved.rows(), Map.of(),
                JasperReportRenderer.Format.DOCX);
        String docxXml = unzipText(docx, ".xml");
        assertTrue(docxXml.contains("Minh Anh"), "docx khach hang");
        assertTrue(docxXml.contains("3.850.000"),
                "docx grand total");
    }

    @Test
    void paginationRepeatsHeaderFooterAndGroup() throws Exception {
        FakeData data = new FakeData();
        UUID hd = UUID.randomUUID();
        data.masters.clear();
        data.children.clear();
        data.masters.put(hd, view("erp_sales_invoice", hd, Map.of(
                "code", "HD-LONG", "partner", PARTNER_ID.toString(),
                "issueDate", "2026-12-25", "subtotal", "12000000",
                "vatTotal", "1200000", "totalAmount", "13200000")));
        List<RecordView> lines = new ArrayList<>();
        for (int i = 1; i <= 120; i++) {
            lines.add(view("erp_sales_invoice_line",
                    UUID.randomUUID(),
                    line(ITEM1, "HH-01", "1", "100000", "100000",
                            "10000", "110000", null)));
        }
        data.children.put(hd, lines);
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        var resolved = resolver(data, Set.of()).resolve(actor, def,
                Map.of(), Operation.EXPORT, 10_000, false);
        assertEquals(120, resolved.rows().size());
        JasperPrint print = new JasperReportRenderer().fill(def,
                resolved.rows(), Map.of());
        assertTrue(print.getPages().size() >= 3,
                "120 dong phai tach trang: "
                        + print.getPages().size());
        for (int i = 0; i < print.getPages().size(); i++) {
            StringBuilder pageText = new StringBuilder();
            collectText(print.getPages().get(i).getElements(),
                    pageText);
            assertTrue(pageText.toString().contains("Trang "
                    + (i + 1)), "footer trang " + (i + 1));
            assertTrue(pageText.toString().contains("HD-LONG"),
                    "header lap trang " + (i + 1) + ": "
                            + pageText);
        }
        String text = allText(print);
        assertTrue(text.contains("13.200.000"), "grand 120 dong");
    }
}
