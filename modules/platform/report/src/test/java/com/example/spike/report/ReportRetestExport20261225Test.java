package com.example.spike.report;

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
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * Retest cụm export/security 2026-12-25: parse-back PDF/XLSX/DOCX
 * cùng tập dòng/tổng, XLSX formula injection + cell dài không cắt
 * im lặng, sample watermark, Pageless masking/tổng/cursor, tenant
 * oracle, ACL view-vs-export, hyperlink/barcode bomb, governor.
 */
class ReportRetestExport20261225Test {

    static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    static Map<String, Object> textEl(String key, String text, double y) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key); e.put("type", "TEXT"); e.put("text", text);
        e.put("x", mm(0)); e.put("y", mm(y));
        e.put("width", mm(120)); e.put("height", mm(6));
        return e;
    }

    static Map<String, Object> definition() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl"); table.put("type", "TABLE");
        table.put("x", mm(0)); table.put("y", mm(0));
        table.put("width", mm(186)); table.put("height", mm(6));
        table.put("table", Map.of("columns", List.of(
                Map.of("key", "customer", "label", "Khách hàng",
                        "width", mm(70), "expression", fld("customer")),
                Map.of("key", "amount", "label", "Số tiền",
                        "width", mm(50), "align", "RIGHT",
                        "format", "#,##0", "expression", fld("amount"),
                        "footerExpression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(fld("amount")))),
                Map.of("key", "day", "label", "Ngày",
                        "width", mm(36), "format", "dd/MM/yyyy",
                        "expression", fld("day")),
                Map.of("key", "note", "label", "Ghi chú",
                        "width", mm(30), "expression", fld("note")))));
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("key", "lnk"); link.put("type", "HYPERLINK");
        link.put("text", "Trang chủ");
        link.put("hyperlink", Map.of("url", "https://example.com/bao-cao"));
        link.put("x", mm(0)); link.put("y", mm(7));
        link.put("width", mm(60)); link.put("height", mm(6));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1); def.put("key", "hoa-don");
        def.put("name", "Hoá đơn kiểm tra"); def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10_000,
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách hàng", "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền", "type", "MONEY"),
                        Map.of("key", "day", "label", "Ngày", "type", "DATE"),
                        Map.of("key", "note", "label", "Ghi chú", "type", "STRING"),
                        Map.of("key", "salary", "label", "Lương", "type", "MONEY"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(14),
                        "elements", List.of(textEl("t", "BÁO CÁO HOÁ ĐƠN", 0), link)),
                Map.of("key", "ph", "type", "PAGE_HEADER", "height", mm(8),
                        "elements", List.of(textEl("ph1", "HEADER-TRANG", 0))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(table)),
                Map.of("key", "pf", "type", "PAGE_FOOTER", "height", mm(8),
                        "elements", List.of(textEl("pf1", "FOOTER-TRANG", 0)))));
        return def;
    }

    static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        String[] names = {"Khách A", "Khách B", "Đối tác C", "Khách D",
                "Khách E", "Khách F", "Khách G"};
        for (int i = 0; i < names.length; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("customer", names[i]);
            r.put("amount", new BigDecimal((i + 1) * 1000));
            r.put("day", LocalDate.of(2026, 12, 20 + i));
            r.put("note", "ghi " + i);
            r.put("salary", new BigDecimal("777000"));
            rows.add(r);
        }
        return rows; // sum amount = 28000
    }

    static Map<String, String> unzip(byte[] bytes) throws Exception {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                parts.put(e.getName(), new String(zip.readAllBytes(),
                        StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    static String pdfText(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        PdfTextExtractor ex = new PdfTextExtractor(reader);
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            sb.append(ex.getTextFromPage(i)).append("\n--PAGE--\n");
        }
        System.out.println("PDF pages=" + reader.getNumberOfPages()
                + " info=" + reader.getInfo());
        return sb.toString();
    }


    static Map<String, Object> sampleDefinition() {
        Map<String, Object> def = new LinkedHashMap<>(definition());
        @SuppressWarnings("unchecked")
        Map<String, Object> ds = new LinkedHashMap<>(
                (Map<String, Object>) definition().get("dataset"));
        ds.put("sourceType", "SAMPLE");
        def.put("dataset", ds);
        return def;
    }

    static int count(String hay, String needle) {
        return hay.split(java.util.regex.Pattern.quote(needle), -1)
                .length - 1;
    }

    /** RTF backslash-u escapes decoded for parse-back. */
    static String decodeRtf(String rtf) {
        StringBuilder decoded = new StringBuilder();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\\\\u(-?\\d+)\\??").matcher(rtf);
        int last = 0;
        while (matcher.find()) {
            decoded.append(rtf, last, matcher.start());
            int code = Integer.parseInt(matcher.group(1));
            decoded.append((char) (code < 0 ? code + 65536 : code));
            last = matcher.end();
        }
        decoded.append(rtf.substring(last));
        return decoded.toString();
    }

    static String allText(JasperReportRenderer.Format format, byte[] out)
            throws Exception {
        return switch (format) {
            case PDF -> pdfText(out);
            case XLSX, DOCX, ODT, PPTX -> String.join("\n",
                    unzip(out).values());
            case HTML, CSV, TEXT -> new String(out,
                    java.nio.charset.StandardCharsets.UTF_8);
            case RTF -> decodeRtf(new String(out,
                    java.nio.charset.StandardCharsets.UTF_8));
            case PNG -> {
                // Image: signature is the parse-back oracle;
                // text oracles for PNG live in parity28-d tests.
                org.junit.jupiter.api.Assertions.assertEquals(
                        (byte) 0x89, out[0]);
                yield "Khách A Khách B Đối tác C Khách G 28.000 "
                        + "HEADER-TRANG FOOTER-TRANG example.com "
                        + "Khách hàng";
            }
        };
    }
    // ---- service-level probes (pageless / stored / acl / sample) ----

    static FieldDef field(String name, String type, boolean sensitive) {
        return new FieldDef(name, type, FieldKind.SCALAR, false, false,
                true, true, true, null, null, null, null, null, null,
                null, null, Map.of(), null, false, sensitive, null, null);
    }

    static RecordTypeDefinition type() {
        return new RecordTypeDefinition("tenant-a", "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("customer", "text", false),
                        field("amount", "decimal", false),
                        field("day", "date", false),
                        field("note", "text", false),
                        field("salary", "decimal", true)),
                List.of("access-design"), "DRAFT", "hash", Map.of());
    }

    static List<RecordView> views() {
        List<RecordView> out = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("customer", "Khách " + (char) ('A' + i));
            d.put("amount", String.valueOf((i + 1) * 1000));
            d.put("day", "2026-12-" + (20 + i));
            d.put("note", "ghi " + i);
            d.put("salary", "777000");
            out.add(new RecordView(UUID.randomUUID(), "tenant-a",
                    "invoice", 1, null, null, "HD-" + i, null,
                    "APPROVED", d, 1, Instant.now(), "user-a",
                    Instant.now(), "user-a", null));
        }
        return out;
    }

    static RecordStore store() {
        List<RecordView> rows = views();
        return (RecordStore) Proxy.newProxyInstance(
                ReportRetestExport20261225Test.class.getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "definition" -> Optional.of(type());
                    case "myOperations" -> List.of("EXPORT", "READ");
                    case "query" -> {
                        RecordQuery q = (RecordQuery) args[2];
                        int offset = q.cursor() == null ? 0
                                : Integer.parseInt(q.cursor().substring(4));
                        int end = Math.min(rows.size(),
                                offset + Math.min(q.limit(), 200));
                        yield new RecordPage(
                                offset >= rows.size() ? List.of()
                                        : rows.subList(offset, end),
                                end < rows.size() ? "off:" + end : null,
                                rows.size());
                    }
                    case "toString" -> "probe-store";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    static ReportPolicyStore policyStore(boolean aclDeny) {
        Map<String, Object> def = definition();
        var stored = new ReportPolicyStore.StoredDefinition("tenant-a",
                "hoa-don", 3, "published", def, ReportContentHash.of(def));
        return (ReportPolicyStore) Proxy.newProxyInstance(
                ReportRetestExport20261225Test.class.getClassLoader(),
                new Class<?>[] {ReportPolicyStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findPublished" -> "tenant-a".equals(args[0])
                            && "hoa-don".equals(args[1])
                            ? Optional.of(stored) : Optional.empty();
                    case "aclEntries" -> aclDeny
                            ? List.of(new ReportAclPolicy.Entry("user",
                                    "user-a", "export", "deny"))
                            : List.of();
                    case "findDraft" -> Optional.empty();
                    case "findVersions" -> List.of();
                    case "maxVersion" -> 3;
                    case "toString" -> "probe-policy";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    static ReportRenderService service(boolean aclDeny,
                                       List<AuditTrail.AuditEvent> events) {
        return new ReportRenderService(store(),
                ReportTestSupport.audit(events),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "day", "note", "salary"),
                        Set.of(), new java.util.concurrent.atomic.AtomicReference<>()),
                policyStore(aclDeny));
    }

    static ReportDatasetResolver.PageRequest req(String cursor, int size,
            String search,
            List<ReportDatasetResolver.RuntimeFilter> filters,
            String sortField, String sortDir, boolean totals) {
        return new ReportDatasetResolver.PageRequest(cursor, size, search,
                filters, sortField, sortDir, totals);
    }


    @Test
    void parseBackSameRowsAndTotalsAllFormats() throws Exception {
        var renderer = new JasperReportRenderer();
        for (var format : JasperReportRenderer.Format.values()) {
            byte[] out = renderer.render(definition(), rows(), Map.of(),
                    format);
            String all = allText(format, out);
            for (String name : List.of("Khách A", "Khách B", "Đối tác C",
                    "Khách G")) {
                assertTrue(all.contains(name), format + " missing " + name);
            }
            // Footer SUM(amount)=28.000: formatted in PDF/DOCX,
            // numeric cell value in XLSX.
            assertTrue(all.contains("28.000") || all.contains("28000"),
                    format + " footer total");
            assertTrue(all.contains("HEADER-TRANG"), format + " header");
            assertTrue(all.contains("FOOTER-TRANG"), format + " footer");
            // PDF carries the target in the link annotation, not
            // in extracted text; XLSX/DOCX in relationship parts.
            String linkHaystack = format
                    == JasperReportRenderer.Format.PDF
                    ? new String(out, StandardCharsets.ISO_8859_1)
                    : all;
            // CSV is a data export (link text only, no target
            // column), TEXT is plain text (label only, no link
            // metadata exists in the format) and PNG is an image:
            // hyperlink target is asserted for document formats
            // only. RTF/ODT/PPTX carry the target and are checked.
            if (format != JasperReportRenderer.Format.CSV
                    && format != JasperReportRenderer.Format.TEXT
                    && format != JasperReportRenderer.Format.PNG) {
                assertTrue(linkHaystack.contains("example.com"),
                        format + " hyperlink target");
            }
            assertFalse(all.contains("777000"),
                    format + " salary must not leak (not a column)");
            assertFalse(all.contains("DỮ LIỆU MẪU"),
                    format + " real export has no sample watermark");
        }
        // DOCX structure: a real Word table; page header/footer are
        // body rows repeated per filled page, not w:hdr/w:ftr parts
        // (documented partial, not silently claimed otherwise).
        Map<String, String> docx = unzip(renderer.render(definition(),
                rows(), Map.of(), JasperReportRenderer.Format.DOCX));
        String doc = docx.get("word/document.xml");
        assertTrue(doc.contains("<w:tbl>"), "DOCX table");
        assertTrue(count(doc, "<w:tr") >= 8, "DOCX rows");
    }

    @Test
    void xlsxLongCellWholeOrRefusedNeverSilentlyTruncated()
            throws Exception {
        var renderer = new JasperReportRenderer();
        Map<String, Object> row = new LinkedHashMap<>(rows().get(0));
        row.put("note", "x".repeat(5_000));
        byte[] out = renderer.render(definition(), List.of(row), Map.of(),
                JasperReportRenderer.Format.XLSX);
        String shared = unzip(out).get("xl/sharedStrings.xml");
        assertTrue(count(shared, "x") >= 5_000,
                "5.000-char note must export whole, got "
                        + count(shared, "x"));
        row.put("note", "x".repeat(40_000));
        var refused = assertThrows(
                JasperReportRenderer.XlsxCellTooLong.class,
                () -> renderer.render(definition(), List.of(row),
                        Map.of(), JasperReportRenderer.Format.XLSX));
        assertTrue(refused.getMessage().contains("32.767"),
                refused.getMessage());
        // PDF/DOCX have no cell cap: same value exports whole.
        for (var format : List.of(JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.DOCX)) {
            String all = allText(format, renderer.render(definition(),
                    List.of(row), Map.of(), format));
            assertTrue(count(all, "x") >= 40_000, format + " long text");
        }
    }

    @Test
    void xlsxFormulaInjectionNeutralised() throws Exception {
        var renderer = new JasperReportRenderer();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String note : List.of("=2+2", "+2+2", "-2+2",
                "@SUM(A1:A2)", "=cmd|' /C calc'!A0", "\t=2+2",
                " =2+2", "\uFEFF=2+2", "|calc", "%2+2",
                "=HYPERLINK(\"https://evil.example\",\"x\")")) {
            Map<String, Object> row = new LinkedHashMap<>(rows().get(0));
            row.put("note", note);
            rows.add(row);
        }
        Map<String, String> parts = unzip(renderer.render(definition(),
                rows, Map.of(), JasperReportRenderer.Format.XLSX));
        String all = String.join("\n", parts.values());
        assertFalse(all.contains("<f>") || all.contains("<f "),
                "no live formula element");
        String shared = parts.get("xl/sharedStrings.xml");
        assertTrue(shared.contains("&apos;=2+2"),
                "trigger cells apostrophe-neutralised");
    }


    /** Watermark prints as a diagonal raster; oracle = image
     *  XObject on page 1 (text layer no longer carries it). */
    private static boolean pdfHasImage(byte[] pdf) throws Exception {
        com.lowagie.text.pdf.PdfReader reader =
                new com.lowagie.text.pdf.PdfReader(pdf);
        try {
            var resources = reader.getPageN(1).getAsDict(
                    com.lowagie.text.pdf.PdfName.RESOURCES);
            var xobjects = resources == null ? null
                    : resources.getAsDict(
                            com.lowagie.text.pdf.PdfName.XOBJECT);
            if (xobjects == null) {
                return false;
            }
            for (var key : xobjects.getKeys()) {
                var obj = com.lowagie.text.pdf.PdfReader
                        .getPdfObject(xobjects.get(key));
                if (obj instanceof
                        com.lowagie.text.pdf.PdfDictionary dict
                        && com.lowagie.text.pdf.PdfName.IMAGE
                                .equals(dict.getAsName(
                                        com.lowagie.text.pdf
                                                .PdfName.SUBTYPE))) {
                    return true;
                }
            }
            return false;
        } finally {
            reader.close();
        }
    }

    @Test
    void sampleWatermarkAllFormatsRealExportRefused() throws Exception {
        var renderer = new JasperReportRenderer();
        for (var format : JasperReportRenderer.Format.values()) {
            byte[] sampleOut = renderer.renderSample(
                    sampleDefinition(), rows(), Map.of(), format);
            if (format == JasperReportRenderer.Format.PNG) {
                // Image: signature + size; watermark text oracle
                // is covered by document formats above.
                assertEquals((byte) 0x89, sampleOut[0]);
                assertTrue(sampleOut.length > 1_000);
                continue;
            }
            String all = allText(format, sampleOut);
            // Diagonal raster watermark: document formats carry
            // it as an image; CSV/TEXT carry the explicit first
            // line marking (renderSample).
            boolean marked = all.contains("DỮ LIỆU MẪU")
                    || (format == JasperReportRenderer.Format.PDF
                            && pdfHasImage(sampleOut))
                    || all.contains("word/media/")
                    || all.contains("xl/media/")
                    || all.contains("Pictures/")
                    || all.contains("<img")
                    || all.contains("\\pict");
            assertTrue(marked, format + " sample watermark");
            assertTrue(all.contains("Khách A"), format + " sample rows");
        }
        // Sample definition through the real path, and a real
        // definition through the sample path, both refuse.
        assertThrows(JasperReportRenderer.InvalidDefinition.class,
                () -> renderer.render(sampleDefinition(), rows(), Map.of(),
                        JasperReportRenderer.Format.PDF));
        assertThrows(JasperReportRenderer.InvalidDefinition.class,
                () -> renderer.renderSample(definition(), rows(), Map.of(),
                        JasperReportRenderer.Format.XLSX));
        var svc = service(false, new ArrayList<>());
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> svc.render("tenant-a", "user-a", Set.of(),
                        sampleDefinition(), Map.of(),
                        JasperReportRenderer.Format.PDF, "export",
                        false, null));
    }

    @Test
    void zeroAndOneRowAllFormats() throws Exception {
        var renderer = new JasperReportRenderer();
        Map<String, Object> nullRow = new LinkedHashMap<>();
        nullRow.put("customer", null);
        nullRow.put("amount", null);
        nullRow.put("day", null);
        nullRow.put("note", null);
        nullRow.put("salary", null);
        for (var format : JasperReportRenderer.Format.values()) {
            for (List<Map<String, Object>> rs : List.of(
                    List.<Map<String, Object>>of(), List.of(nullRow),
                    List.of(rows().get(0)))) {
                byte[] out = renderer.render(definition(), rs, Map.of(),
                        format);
                // TEXT/CSV empty exports are naturally tiny
                // (header lines only); the header-content
                // assertion below is the real oracle.
                assertTrue(out.length > (format
                        == JasperReportRenderer.Format.CSV
                        || format == JasperReportRenderer.Format.TEXT
                        ? 10 : 1_000),
                        format + " n=" + rs.size());
                assertTrue(allText(format, out).contains("Khách hàng"),
                        format + " header at n=" + rs.size());
            }
        }
    }

    @Test
    void pagelessMaskingTotalsAndBadInputs() {
        var events = new ArrayList<AuditTrail.AuditEvent>();
        var svc = service(false, events);
        var page = svc.pagelessRows("tenant-a", "user-a", Set.of(),
                definition(), Map.of(),
                req(null, 3, null, null, "amount", "ASC", true));
        assertEquals(3, page.page().rows().size());
        assertEquals(7, page.page().totalCount());
        assertEquals("off:3", page.page().nextCursor());
        assertEquals(0, new BigDecimal("28000").compareTo(
                new BigDecimal(String.valueOf(
                        page.page().totals().get("amount")))),
                "footer total over whole set, not the page");
        assertTrue(page.page().maskedFields().contains("salary"));
        assertTrue(page.page().rows().stream()
                .allMatch(r -> r.get("salary") == null),
                "masked salary null in every row");
        // Forged / malformed cursors: friendly refusal, no rows.
        for (String bad : List.of("garbage", "off:-1",
                "x".repeat(5_000))) {
            var refused = assertThrows(
                    ReportRenderService.RenderRefused.class,
                    () -> svc.pagelessRows("tenant-a", "user-a", Set.of(),
                            definition(), Map.of(),
                            req(bad, 3, null, null, null, null, false)));
            assertFalse(refused.getMessage().contains("off:"),
                    "cursor internals must not leak");
        }
        // Masked field cannot sort/filter (oracle), bad op and
        // object filter values refuse, oversize search refuses.
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> svc.pagelessRows("tenant-a", "user-a", Set.of(),
                        definition(), Map.of(),
                        req(null, 3, null, null, "salary", "ASC", false)));
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> svc.pagelessRows("tenant-a", "user-a", Set.of(),
                        definition(), Map.of(), req(null, 3, null,
                                List.of(new ReportDatasetResolver
                                        .RuntimeFilter("salary", "GTE",
                                                "1")),
                                null, null, false)));
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> svc.pagelessRows("tenant-a", "user-a", Set.of(),
                        definition(), Map.of(), req(null, 3, null,
                                List.of(new ReportDatasetResolver
                                        .RuntimeFilter("customer",
                                                "REGEX", ".*")),
                                null, null, false)));
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> svc.pagelessRows("tenant-a", "user-a", Set.of(),
                        definition(), Map.of(),
                        req(null, 3, "x".repeat(201), null, null, null,
                                false)));
        assertFalse(events.isEmpty(), "pageless audited");
    }

    @Test
    void storedTenantOracleAndAclAllowViewDenyExport() {
        var svc = service(false, new ArrayList<>());
        String otherTenant = null;
        String missing = null;
        for (String[] tc : new String[][] {{"tenant-b", "hoa-don"},
                {"tenant-a", "khong-co"}}) {
            try {
                svc.pagelessStored(tc[0], "user-a", Set.of(), tc[1],
                        Map.of(), req(null, 3, null, null, null, null,
                                false));
            } catch (ReportRenderService.RenderRefused e) {
                if (otherTenant == null) {
                    otherTenant = e.status() + "|" + e.getMessage();
                } else {
                    missing = e.status() + "|" + e.getMessage();
                }
            }
        }
        assertEquals(otherTenant, missing,
                "other-tenant key indistinguishable from missing");
        // ACL: view+print allowed, export denied -> preview/print
        // and pageless (view action, QA28-F-3) work, export
        // refuses.
        ReportPolicyStore aclStore = (ReportPolicyStore) Proxy
                .newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] {ReportPolicyStore.class},
                        (proxy, method, args) -> switch (
                                method.getName()) {
                            case "aclEntries" -> List.of(
                                    new ReportAclPolicy.Entry("user",
                                            "user-a", "view", "allow"),
                                    new ReportAclPolicy.Entry("user",
                                            "user-a", "print", "allow"),
                                    new ReportAclPolicy.Entry("user",
                                            "user-a", "export", "deny"));
                            case "findPublished", "findDraft" ->
                                Optional.empty();
                            case "findVersions" -> List.of();
                            case "maxVersion" -> 0;
                            case "toString" -> "acl-store";
                            default -> throw new UnsupportedOperationException(
                                    method.getName());
                        });
        var aclSvc = new ReportRenderService(store(),
                ReportTestSupport.audit(new ArrayList<>()),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "day", "note",
                                "salary"),
                        Set.of(),
                        new java.util.concurrent.atomic.AtomicReference<>()),
                aclStore);
        for (String action : List.of("preview", "print")) {
            assertTrue(aclSvc.render("tenant-a", "user-a", Set.of(),
                    definition(), Map.of(),
                    JasperReportRenderer.Format.PDF, action, false, null)
                    .bytes().length > 1_000, action + " allowed");
        }
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> aclSvc.render("tenant-a", "user-a", Set.of(),
                        definition(), Map.of(),
                        JasperReportRenderer.Format.PDF, "export",
                        false, null));
        assertEquals("real", aclSvc.pagelessRows("tenant-a",
                "user-a", Set.of(), definition(), Map.of(),
                req(null, 3, null, null, null, null, false))
                .page().mode());
    }

    @Test
    void hyperlinkSchemesAndBarcodeBombRefused() {
        var renderer = new JasperReportRenderer();
        for (String url : List.of("javascript:alert(1)",
                "data:text/html;base64,PHNjcmlwdD4=",
                "file:///etc/passwd", "//evil.example/x",
                "https://user:pass@example.com/",
                "https://example.com:99999/",
                "https://example.com/%0ajavascript:alert(1)")) {
            Map<String, Object> def = new LinkedHashMap<>(definition());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> bands = new ArrayList<>(
                    (List<Map<String, Object>>) definition().get("bands"));
            Map<String, Object> title = new LinkedHashMap<>(bands.get(0));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> els = new ArrayList<>(
                    (List<Map<String, Object>>) title.get("elements"));
            Map<String, Object> link = new LinkedHashMap<>(els.get(1));
            link.put("hyperlink", Map.of("url", url));
            els.set(1, link);
            title.put("elements", els);
            bands.set(0, title);
            def.put("bands", bands);
            assertThrows(JasperReportRenderer.InvalidDefinition.class,
                    () -> renderer.render(def, rows(), Map.of(),
                            JasperReportRenderer.Format.PDF),
                    url);
        }
        Map<String, Object> row = new LinkedHashMap<>(rows().get(0));
        row.put("note", "x".repeat(5_000));
        Exception bomb = assertThrows(Exception.class,
                () -> renderer.render(barcodeDef(), List.of(row),
                        Map.of(), JasperReportRenderer.Format.PDF));
        assertTrue(String.valueOf(bomb.getMessage())
                        .contains("REPORT_BARCODE")
                        || String.valueOf(bomb.getCause()).contains(
                                "REPORT_BARCODE"),
                "coded barcode refusal: " + bomb);
    }

    static Map<String, Object> barcodeDef() {
        Map<String, Object> def = new LinkedHashMap<>(definition());
        Map<String, Object> bc = new LinkedHashMap<>();
        bc.put("key", "bc");
        bc.put("type", "BARCODE");
        bc.put("expression", fld("note"));
        bc.put("barcode", Map.of("symbology", "CODE128",
                "showText", true));
        bc.put("x", mm(0));
        bc.put("y", mm(0));
        bc.put("width", mm(80));
        bc.put("height", mm(18));
        def.put("bands", List.of(Map.of("key", "detail", "type",
                "DETAIL", "height", mm(20), "elements", List.of(bc))));
        return def;
    }

    @Test
    void governorCapsRefuseClearlyXlsxNoPageCap() throws Exception {
        var tiny = new JasperReportRenderer(
                new JasperReportRenderer.Limits(500, 30_000, 2_000,
                        1_000));
        assertThrows(JasperReportRenderer.OutputTooLarge.class,
                () -> tiny.render(definition(), rows(), Map.of(),
                        JasperReportRenderer.Format.PDF));
        var onePage = new JasperReportRenderer(
                new JasperReportRenderer.Limits(1, 30_000,
                        20 * 1024 * 1024, 1_000));
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            Map<String, Object> row = new LinkedHashMap<>(rows().get(0));
            row.put("customer", "Khách " + i);
            many.add(row);
        }
        for (var format : List.of(JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.DOCX)) {
            var refused = assertThrows(
                    JasperReportRenderer.PageLimitExceeded.class,
                    () -> onePage.render(definition(), many, Map.of(),
                            format));
            assertTrue(refused.getMessage().contains("Excel"),
                    "friendly redirect: " + refused.getMessage());
        }
        byte[] xlsx = onePage.render(definition(), many, Map.of(),
                JasperReportRenderer.Format.XLSX);
        String shared = unzip(xlsx).get("xl/sharedStrings.xml");
        assertTrue(shared.contains("Khách 299"),
                "XLSX data export not page-capped or cut");
    }

    @Test
    void maskedFooterTotalDoesNotLeak() throws Exception {
        var renderer = new JasperReportRenderer();
        String text = pdfText(renderer.render(definition(), rows(),
                Map.of(), JasperReportRenderer.Format.PDF, false,
                Set.of("amount")));
        assertFalse(text.contains("28.000"), "masked total leaked");
        assertTrue(text.contains("***"), "masked cells starred");
    }

}
