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
import java.time.LocalDate;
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

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.domain.ReportAclPolicy;

/**
 * MISSING-A export formats (2026-12-29): RTF/TEXT/ODT/PPTX via the
 * already-adopted JasperReports core exporters. Parse-back proves
 * real files carry the same title/rows/total as PDF; the service
 * tests prove every new format needs the explicit dataset EXPORT
 * grant plus the per-report ACL export allow (admin alone never
 * grants export, revoking the allow blocks the next request),
 * exactly like PDF. Paginated formats keep the page/output caps
 * (Report Gate geometry), they are not data exports.
 */
class ReportMissingExportFormatsTest {

    private static final List<JasperReportRenderer.Format> NEW =
            List.of(JasperReportRenderer.Format.RTF,
                    JasperReportRenderer.Format.TEXT,
                    JasperReportRenderer.Format.ODT,
                    JasperReportRenderer.Format.PPTX);

    static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    static Map<String, Object> definition() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        table.put("table", Map.of("columns", List.of(
                Map.of("key", "customer", "label", "Khách hàng",
                        "width", mm(70),
                        "expression", fld("customer")),
                Map.of("key", "amount", "label", "Số tiền",
                        "width", mm(50), "align", "RIGHT",
                        "format", "#,##0",
                        "expression", fld("amount"),
                        "footerExpression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(fld("amount")))),
                Map.of("key", "day", "label", "Ngày",
                        "width", mm(36), "format", "dd/MM/yyyy",
                        "expression", fld("day")),
                Map.of("key", "note", "label", "Ghi chú",
                        "width", mm(30),
                        "expression", fld("note")))));
        Map<String, Object> title = new LinkedHashMap<>();
        title.put("key", "t");
        title.put("type", "TEXT");
        title.put("text", "BÁO CÁO HOÁ ĐƠN");
        title.put("x", mm(0));
        title.put("y", mm(0));
        title.put("width", mm(120));
        title.put("height", mm(6));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "hoa-don");
        def.put("name", "Hoá đơn kiểm tra");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10_000,
                "fields", List.of(
                        Map.of("key", "customer",
                                "label", "Khách hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"),
                        Map.of("key", "day", "label", "Ngày",
                                "type", "DATE"),
                        Map.of("key", "note", "label", "Ghi chú",
                                "type", "STRING"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(14), "elements", List.of(title)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6),
                        "elements", List.of(table))));
        return def;
    }

    static List<Map<String, Object>> rows(int count) {
        List<Map<String, Object>> rows = new ArrayList<>();
        String[] names = {"Khách A", "Khách B", "Đối tác C",
                "Khách D", "Khách E", "Khách F", "Khách G"};
        for (int i = 0; i < count; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("customer", names[i % names.length]);
            row.put("amount", new BigDecimal((i % 7 + 1) * 1000));
            row.put("day", LocalDate.of(2026, 12, 20 + i % 7));
            row.put("note", "ghi " + i);
            rows.add(row);
        }
        return rows; // 7 rows: sum amount = 28000 -> 28.000 vi-VN
    }

    static Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                parts.put(entry.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    static String zipText(Map<String, byte[]> parts, String prefix) {
        StringBuilder out = new StringBuilder();
        parts.forEach((name, content) -> {
            if (name.startsWith(prefix)) {
                out.append(new String(content,
                        StandardCharsets.UTF_8));
            }
        });
        return out.toString();
    }

    /** RTF unicode escapes (backslash-u form) decoded. */
    static String decodeRtf(String rtf) {
        StringBuilder out = new StringBuilder();
        Matcher unicode = Pattern.compile("\\\\u(-?\\d+)\\??")
                .matcher(rtf);
        int last = 0;
        while (unicode.find()) {
            out.append(rtf, last, unicode.start());
            int code = Integer.parseInt(unicode.group(1));
            out.append((char) (code < 0 ? code + 65536 : code));
            last = unicode.end();
        }
        out.append(rtf.substring(last));
        return out.toString();
    }

    @Test
    void parseBackEveryNewFormatCarriesTitleRowsAndTotal()
            throws Exception {
        JasperReportRenderer renderer = new JasperReportRenderer();
        for (JasperReportRenderer.Format format : NEW) {
            byte[] bytes = renderer.render(definition(), rows(7),
                    Map.of(), format);
            assertTrue(bytes.length > 200,
                    format + " suspiciously small: " + bytes.length);
            String text = switch (format) {
                case RTF -> {
                    String raw = new String(bytes,
                            StandardCharsets.UTF_8);
                    assertTrue(raw.startsWith("{\\rtf"),
                            raw.substring(0,
                                    Math.min(80, raw.length())));
                    yield decodeRtf(raw);
                }
                case TEXT -> {
                    assertEquals((byte) 0xEF, bytes[0]);
                    assertEquals((byte) 0xBB, bytes[1]);
                    assertEquals((byte) 0xBF, bytes[2]);
                    yield new String(bytes, StandardCharsets.UTF_8);
                }
                case ODT -> {
                    Map<String, byte[]> parts = unzip(bytes);
                    assertEquals(
                            "application/vnd.oasis.opendocument.text",
                            new String(parts.get("mimetype"),
                                    StandardCharsets.UTF_8).trim());
                    assertTrue(parts.containsKey("content.xml"),
                            parts.keySet().toString());
                    yield zipText(parts, "content.xml");
                }
                case PPTX -> {
                    Map<String, byte[]> parts = unzip(bytes);
                    assertTrue(parts.containsKey(
                            "[Content_Types].xml"),
                            parts.keySet().toString());
                    assertTrue(parts.containsKey(
                            "ppt/slides/slide1.xml"),
                            parts.keySet().toString());
                    yield zipText(parts, "ppt/slides/");
                }
                default -> throw new IllegalStateException(
                        format.name());
            };
            assertTrue(text.contains("BÁO CÁO HOÁ ĐƠN"),
                    format + " missing title");
            assertTrue(text.contains("Khách A"),
                    format + " missing first row");
            assertTrue(text.contains("Đối tác C"),
                    format + " missing Vietnamese row");
            assertTrue(text.contains("28.000"),
                    format + " missing footer total 28.000");
            System.out.println("MISSING-A " + format + " bytes="
                    + bytes.length);
        }
        assertEquals("txt",
                JasperReportRenderer.Format.TEXT.extension());
        assertEquals("rtf",
                JasperReportRenderer.Format.RTF.extension());
        assertEquals("odt",
                JasperReportRenderer.Format.ODT.extension());
        assertEquals("pptx",
                JasperReportRenderer.Format.PPTX.extension());
    }

    @Test
    void newFormatsKeepPageCapLikePdfNotDataExport() {
        JasperReportRenderer capped = new JasperReportRenderer(
                new JasperReportRenderer.Limits(1, 30_000L,
                        20 * 1024 * 1024, 1_000));
        for (JasperReportRenderer.Format format : NEW) {
            JasperReportRenderer.PageLimitExceeded refused =
                    assertThrows(
                            JasperReportRenderer
                                    .PageLimitExceeded.class,
                            () -> capped.render(definition(),
                                    rows(700), Map.of(), format),
                            format.name());
            assertEquals(format, refused.format());
            assertEquals(1, refused.maxPages());
            assertFalse(refused.getMessage().contains("PDF"),
                    refused.getMessage());
        }
    }

    @Test
    void rtfOutputCapRefusesExplicitlyAndTextZeroRowsKeepsHeader()
            throws Exception {
        // RTF shape-per-element bloat (~9KB/row): the output cap
        // refuses with the friendly message instead of writing a
        // truncated file. Measured limitation, see LICENSE-AUDIT.
        JasperReportRenderer capped = new JasperReportRenderer(
                new JasperReportRenderer.Limits(500, 30_000L,
                        1024 * 1024, 1_000));
        assertThrows(JasperReportRenderer.OutputTooLarge.class,
                () -> capped.render(definition(), rows(1_000),
                        Map.of(),
                        JasperReportRenderer.Format.RTF));
        byte[] text = new JasperReportRenderer().render(
                definition(), List.of(), Map.of(),
                JasperReportRenderer.Format.TEXT);
        assertTrue(new String(text, StandardCharsets.UTF_8)
                .contains("Khách hàng"));
    }

    // ---- service grant harness (proxies, no DB) ----

    private static FieldDef field(String name, String type) {
        return new FieldDef(name, type, FieldKind.SCALAR,
                false, false, false, false, false, null, null,
                null, null, null, null, null, null, Map.of(),
                null, false, false, null, null);
    }

    private static RecordStore store(
            AtomicReference<List<String>> operations) {
        RecordTypeDefinition catalog = new RecordTypeDefinition(
                "tenant-a", "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                null,
                List.of(field("customer", "text"),
                        field("amount", "decimal"),
                        field("day", "date"),
                        field("note", "text")),
                List.of(), null, null, Map.of());
        RecordPage page = new RecordPage(List.of(new RecordView(
                UUID.randomUUID(), "tenant-a", "invoice", 1,
                null, null, "HD-1", null, "APPROVED",
                Map.of("customer", "Khách A", "amount", "1000",
                        "day", "2026-12-20", "note", "ghi 0"),
                1, Instant.now(), "user-a", Instant.now(),
                "user-a", null)), null, 1);
        return (RecordStore) Proxy.newProxyInstance(
                ReportMissingExportFormatsTest.class.getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "myOperations" -> operations.get();
                    case "definition" -> Optional.of(catalog);
                    case "query" -> page;
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    private static AuditTrail audit() {
        return (AuditTrail) Proxy.newProxyInstance(
                ReportMissingExportFormatsTest.class
                        .getClassLoader(),
                new Class<?>[] {AuditTrail.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "record", "recordNow", "recordScoped",
                            "recordAgent" -> 1L;
                    case "mirroredSourceIds" -> Set.of();
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    private static ReportPolicyStore policyStore(
            AtomicReference<List<ReportAclPolicy.Entry>> acl) {
        return (ReportPolicyStore) Proxy.newProxyInstance(
                ReportMissingExportFormatsTest.class
                        .getClassLoader(),
                new Class<?>[] {ReportPolicyStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "aclEntries" -> acl.get();
                    case "findDraft", "findPublished" ->
                            Optional.empty();
                    case "findVersions" -> List.of();
                    case "maxVersion" -> 0;
                    case "replaceAcl" -> {
                        @SuppressWarnings("unchecked")
                        List<ReportAclPolicy.Entry> entries =
                                (List<ReportAclPolicy.Entry>) args[2];
                        acl.set(entries);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    @Test
    void everyNewFormatNeedsExplicitExportGrantAdminNotExempt() {
        AtomicReference<List<String>> operations =
                new AtomicReference<>(List.of("READ"));
        AtomicReference<List<ReportAclPolicy.Entry>> acl =
                new AtomicReference<>(List.of());
        ReportRenderService service = new ReportRenderService(
                store(operations), audit(), policyStore(acl));
        for (JasperReportRenderer.Format format : NEW) {
            // READ only, even as tenant admin: refused.
            ReportRenderService.RenderRefused refused =
                    assertThrows(
                            ReportRenderService.RenderRefused.class,
                            () -> service.render("tenant-a",
                                    "admin-1", Set.of("admin"),
                                    definition(), Map.of(), format,
                                    "export"),
                            format.name());
            assertEquals(ReportRenderService.Kind.DENIED,
                    refused.kind(), format.name());
        }
        // Explicit EXPORT grant: every format exports real rows.
        operations.set(List.of("READ", "EXPORT"));
        for (JasperReportRenderer.Format format : NEW) {
            var result = service.render("tenant-a", "user-a",
                    Set.of("ke-toan"), definition(), Map.of(),
                    format, "export");
            assertEquals("real", result.mode(), format.name());
            assertEquals(1, result.rowCount(), format.name());
            assertTrue(result.bytes().length > 200,
                    format.name());
        }
    }

    @Test
    void aclExportAllowRequiredAndRevokeBlocksNextRequest() {
        AtomicReference<List<String>> operations =
                new AtomicReference<>(List.of("READ", "EXPORT"));
        AtomicReference<List<ReportAclPolicy.Entry>> acl =
                new AtomicReference<>(List.of(
                        new ReportAclPolicy.Entry("group", "ke-toan",
                                "export", "allow")));
        ReportRenderService service = new ReportRenderService(
                store(operations), audit(), policyStore(acl));
        for (JasperReportRenderer.Format format : NEW) {
            // Admin group alone never grants export once an ACL
            // exists, in any format.
            assertThrows(ReportRenderService.RenderRefused.class,
                    () -> service.render("tenant-a", "admin-1",
                            Set.of("admin"), definition(), Map.of(),
                            format, "export"),
                    format.name());
            var ok = service.render("tenant-a", "user-a",
                    Set.of("ke-toan"), definition(), Map.of(),
                    format, "export");
            assertEquals(1, ok.rowCount(), format.name());
        }
        // Revoke the allow: the very next request is blocked in
        // every new format (no cached grant).
        acl.set(List.of(new ReportAclPolicy.Entry("group",
                "phong-ban-khac", "export", "allow")));
        for (JasperReportRenderer.Format format : NEW) {
            ReportRenderService.RenderRefused refused =
                    assertThrows(
                            ReportRenderService.RenderRefused.class,
                            () -> service.render("tenant-a",
                                    "user-a", Set.of("ke-toan"),
                                    definition(), Map.of(), format,
                                    "export"),
                            format.name());
            assertEquals(ReportRenderService.Kind.DENIED,
                    refused.kind(), format.name());
        }
        // Dataset EXPORT revoke likewise blocks immediately.
        acl.set(List.of(new ReportAclPolicy.Entry("group",
                "ke-toan", "export", "allow")));
        operations.set(List.of("READ"));
        for (JasperReportRenderer.Format format : NEW) {
            assertThrows(ReportRenderService.RenderRefused.class,
                    () -> service.render("tenant-a", "user-a",
                            Set.of("ke-toan"), definition(),
                            Map.of(), format, "export"),
                    format.name());
        }
    }
}
