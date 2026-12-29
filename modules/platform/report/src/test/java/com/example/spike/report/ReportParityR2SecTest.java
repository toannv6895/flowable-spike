package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.application.ReportSourceService;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportHyperlinkPolicy;

/**
 * Ralph round 2 DEV-SEC seeded regressions:
 * QASEC-01 JRXML export EXPORT/ACL/tenant matrix,
 * QASEC-02 hyperlink validator=renderer contract,
 * QASEC-03/QAD-D2 raw-leak sanitization.
 */
class ReportParityR2SecTest {

    private static final String TYPE_KEY =
            "parity28r2sec_secret_type";
    private static final Pattern RAW_LEAK = Pattern.compile(
            "(?i)Jackson|StreamReadFeature|REDACTED|byte offset"
                    + "|#UNKNOWN|Unexpected character|JsonParse"
                    + "|tools\\.jackson|INCLUDE_SOURCE_IN_LOCATION");

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double y, double w, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(0));
        e.put("y", mm(y));
        e.put("width", mm(w));
        e.put("height", mm(h));
        return e;
    }

    /** Definition with bookmark target + one hyperlink element. */
    private static Map<String, Object> def(
            Map<String, Object> hyperlink) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "parity28r2sec");
        def.put("name", "PARITY28-R2SEC");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", TYPE_KEY, "maxRows", 100,
                "fields", List.of(Map.of("key", "amount",
                        "label", "Doanh thu", "type", "MONEY"))));
        Map<String, Object> title = el("t", "TEXT", 0, 120, 10);
        title.put("text", "Chương một");
        title.put("bookmark", Map.of("anchor", "chuong1",
                "label", "Chương một", "level", 1));
        Map<String, Object> link = el("lnk", "HYPERLINK", 12, 80, 8);
        link.put("text", "Liên kết");
        link.put("hyperlink", hyperlink);
        Map<String, Object> amount = el("amt", "FIELD", 0, 80, 8);
        amount.put("expression",
                Map.of("kind", "FIELD", "ref", "amount"));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(24),
                        "elements", List.of(title, link)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(8),
                        "elements", List.of(amount))));
        return def;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(ReportValidationError::code).toList();
    }

    // ---- QASEC-02 hyperlink x format contract ----

    @Test
    void hyperlinkAcceptedTargetsRenderHtmlAndPdf() throws Exception {
        Map<String, Map<String, Object>> ok = Map.of(
                "https://example.com/bao-cao",
                Map.of("url", "https://example.com/bao-cao"),
                "http://example.com/bao-cao",
                Map.of("url", "http://example.com/bao-cao"),
                "mailto:ke-toan@example.com",
                Map.of("url", "mailto:ke-toan@example.com"),
                "#chuong1", Map.of("anchor", "chuong1"));
        List<Map<String, Object>> rows = List.of(
                Map.of("amount", new BigDecimal(1000)));
        for (var entry : ok.entrySet()) {
            Map<String, Object> def = def(entry.getValue());
            assertEquals(List.of(), validator.validate(def),
                    entry.getKey());
            String html = new String(renderer.render(def, rows,
                    Map.of(), JasperReportRenderer.Format.HTML),
                    StandardCharsets.UTF_8);
            assertTrue(html.contains("href=\"" + entry.getKey()),
                    entry.getKey() + " href missing in HTML");
            byte[] pdf = renderer.render(def, rows, Map.of(),
                    JasperReportRenderer.Format.PDF);
            assertEquals("%PDF", new String(pdf, 0, 4,
                    StandardCharsets.US_ASCII), entry.getKey());
        }
    }

    @Test
    void hyperlinkSchemaPatternMatchesSharedPolicy()
            throws Exception {
        // Gardener: the JSON-schema mirror of the hyperlink URL
        // pattern must not drift from the shared policy.
        String schema;
        try (var in = getClass().getResourceAsStream(
                "/report/report-definition.schema.json")) {
            schema = new String(in.readAllBytes(),
                    StandardCharsets.UTF_8);
        }
        String line = schema.lines()
                .filter(l -> l.contains("mailto:"))
                .findFirst().orElseThrow();
        String pattern = line.substring(line.indexOf("\"pattern\""));
        pattern = pattern.substring(pattern.indexOf(':') + 1)
                .trim().replaceAll(",$", "");
        String unescaped = new tools.jackson.databind.ObjectMapper()
                .readValue(pattern, String.class);
        assertEquals(ReportHyperlinkPolicy.URL.pattern(),
                unescaped);
    }

    @Test
    void hyperlinkUnknownAnchorAndDangerousUrlsFailClosed() {
        assertTrue(codes(def(Map.of("anchor", "khongTonTai123")))
                .contains("REPORT_HYPERLINK_ANCHOR_TARGET"));
        for (String url : List.of("javascript:alert(1)",
                "data:text/html,x", "file:///etc/passwd",
                "//evil.example.com/x",
                "https://user:pass@example.com/",
                "mailto:ke-toan@example.com?subject=x%0d%0aBcc:e")) {
            assertTrue(codes(def(Map.of("url", url)))
                    .contains("REPORT_HYPERLINK_URL"), url);
        }
        assertTrue(codes(def(Map.of("anchor", "../etc/passwd")))
                .contains("REPORT_HYPERLINK_ANCHOR"));
    }

    // ---- QASEC-03 / QAD-D2 raw leak ----

    @Test
    void sourceParseErrorIsSanitizedVnWithLineColumn() {
        ReportSourceService source = new ReportSourceService();
        var result = source.validateDefinitionSource(
                "{\"key\": \"x\", broken");
        assertFalse(result.valid());
        String message = result.errors().get(0).message();
        assertFalse(RAW_LEAK.matcher(message).find(), message);
        assertTrue(message.contains("dòng"), message);
        assertTrue(message.contains("cột"), message);
        var thrown = assertThrows(IllegalArgumentException.class,
                () -> source.applyDefinitionSource(
                        "{\"key\": \"x\", broken", null, true));
        assertFalse(RAW_LEAK.matcher(thrown.getMessage()).find(),
                thrown.getMessage());
    }

    // ---- QASEC-01 JRXML export gate matrix ----

    private static FieldDef field(String name) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR,
                false, false, false, false, false, null, null,
                null, null, null, null, null, null, Map.of(),
                null, false, false, null, null);
    }

    /** Tenant-scoped catalog + per-user dataset operations. */
    private static final class StubRecordStore implements
            com.example.spike.recordstore.api.RecordStore {
        final Map<String, List<String>> opsByUser =
                new LinkedHashMap<>();

        @Override public List<String> myOperations(
                ActorContext a, String typeKey) {
            return opsByUser.getOrDefault(a.userId(), List.of());
        }

        @Override public Optional<RecordTypeDefinition> definition(
                ActorContext a, String typeKey) {
            if (!"tenant-a".equals(a.tenantId())
                    || !TYPE_KEY.equals(typeKey)) {
                return Optional.empty();
            }
            return Optional.of(new RecordTypeDefinition("tenant-a",
                    TYPE_KEY, 1,
                    RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                    null, List.of(field("amount")), List.of(), null,
                    null, Map.of()));
        }

        @Override public RecordPage query(ActorContext a,
                String typeKey, RecordQuery q) {
            return new RecordPage(List.of(new RecordView(
                    UUID.randomUUID(), "tenant-a", TYPE_KEY, 1,
                    null, null, "R-1", null, "APPROVED",
                    Map.of("amount", 1000), 1, Instant.now(),
                    "user-a", Instant.now(), "user-a", null)),
                    null, 1);
        }

        @Override public RecordView create(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .CreateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView update(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .UpdateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView delete(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .DeleteRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView restore(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .RestoreRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView transition(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .TransitionRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public Optional<RecordView> get(ActorContext a,
                String typeKey, UUID id) {
            return Optional.empty();
        }

        @Override public Optional<RecordView> getForUpdate(
                ActorContext a, String typeKey, UUID id) {
            return Optional.empty();
        }

        @Override public com.example.spike.recordstore.api
                .AggregateQuery.AggregateResult aggregate(
                ActorContext a, String typeKey,
                com.example.spike.recordstore.api.AggregateQuery q) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordPage children(ActorContext a,
                UUID parentId, String childField,
                RecordQuery q) {
            throw new UnsupportedOperationException();
        }

        @Override public List<UUID> relations(ActorContext a,
                UUID parentId, String relationKey) {
            throw new UnsupportedOperationException();
        }

        @Override public void replaceRelations(ActorContext a,
                UUID parentId, String relationKey,
                List<UUID> toIds) {
            throw new UnsupportedOperationException();
        }

        @Override public List<com.example.spike.recordstore.api
                .ChangeLogEntry> history(ActorContext a,
                UUID recordId, int limit) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class StubPolicyStore
            implements ReportPolicyStore {
        List<ReportAclPolicy.Entry> acl = List.of();
        Map<String, Object> published;

        @Override public Optional<StoredDefinition> findDraft(
                String tenantId, String reportKey) {
            return Optional.empty();
        }

        @Override public Optional<StoredDefinition> findPublished(
                String tenantId, String reportKey) {
            if (published == null || !"tenant-a".equals(tenantId)) {
                return Optional.empty();
            }
            return Optional.of(new StoredDefinition(tenantId,
                    reportKey, 1, "published", published,
                    ReportContentHash.of(published)));
        }

        @Override public List<StoredDefinition> findVersions(
                String tenantId, String reportKey) {
            return List.of();
        }

        @Override public int maxVersion(String tenantId,
                                        String reportKey) {
            return 1;
        }

        @Override public StoredDefinition upsertDraft(
                StoredDefinition draft, String actorId,
                Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override public boolean markPublished(
                StoredDefinition published, String actorId,
                Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override public List<ReportAclPolicy.Entry> aclEntries(
                String tenantId, String reportKey) {
            return "tenant-a".equals(tenantId) ? acl : List.of();
        }

        @Override public void replaceAcl(String tenantId,
                String reportKey,
                List<ReportAclPolicy.Entry> entries,
                String actorId, Instant now) {
            acl = entries;
        }
    }

    private static AuditTrail auditTrail() {
        return new AuditTrail() {
            @Override public Long record(AuditEvent event) {
                return 1L;
            }

            @Override public Long record(String tenant,
                    String category, String action, String actor,
                    String resourceType, String resourceId,
                    String outcome, String detail) {
                return 1L;
            }

            @Override public Long recordScoped(ScopedAudit audit) {
                return 1L;
            }

            @Override public Long recordScoped(
                    ScopedAuditBuilder builder) {
                return 1L;
            }

            @Override public Long recordAgent(String tenantId,
                    String scopeType, String scopeId,
                    String subScopeId, String subType,
                    String content, String creatorId,
                    Map<String, Object> payload,
                    String correlationId) {
                return 1L;
            }

            @Override public Set<Long> mirroredSourceIds(
                    String tenantId, String source) {
                return Set.of();
            }
        };
    }

    @Test
    void jrxmlExportNeedsExplicitExportAclAndTenant() {
        StubRecordStore store = new StubRecordStore();
        store.opsByUser.put("u-none", List.of());
        store.opsByUser.put("u-read", List.of("READ"));
        store.opsByUser.put("u-rev", List.of("READ"));
        store.opsByUser.put("u-exp", List.of("READ", "EXPORT"));
        StubPolicyStore policy = new StubPolicyStore();
        Map<String, Object> def = def(
                Map.of("url", "https://example.com/bao-cao"));
        policy.published = def;
        ReportRenderService service = new ReportRenderService(
                store, auditTrail(), null, policy);
        Set<String> modeling = Set.of("access-modeling-write");
        Set<String> admin = Set.of("admin");

        // EXP + same tenant + no ACL: allowed, designer or admin.
        assertTrue(service.exportJrxml("tenant-a", "u-exp",
                modeling, def, "parity28r2sec").jrxml()
                .contains("jasperReport"));
        // NONE/READ/REV: 403 even for modeling-write and admin
        // (no exemption, ADM x NONE stays denied at dataset gate).
        for (String user : List.of("u-none", "u-read", "u-rev")) {
            for (Set<String> groups : List.of(modeling, admin,
                    Set.<String>of())) {
                var refused = assertThrows(
                        ReportRenderService.RenderRefused.class,
                        () -> service.exportJrxml("tenant-a", user,
                                groups, def, "parity28r2sec"),
                        user + groups);
                assertEquals(403, refused.status(),
                        user + groups);
                assertFalse(refused.getMessage().contains(TYPE_KEY),
                        refused.getMessage());
            }
        }
        // Other tenant: unified 404, no typeKey leak (QASEC-03).
        var other = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.exportJrxml("tenant-b", "u-exp",
                        modeling, def, "parity28r2sec"));
        assertEquals(404, other.status());
        assertFalse(other.getMessage().contains(TYPE_KEY),
                other.getMessage());
        // ACL deny wins over dataset EXPORT; ACL allow for
        // someone else is not an allow for u-exp.
        policy.acl = List.of(new ReportAclPolicy.Entry("user",
                "u-exp", "export", "deny"));
        assertEquals(403, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.exportJrxml("tenant-a", "u-exp",
                        modeling, def, "parity28r2sec")).status());
        policy.acl = List.of(new ReportAclPolicy.Entry("user",
                "someone-else", "export", "allow"));
        assertEquals(403, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.exportJrxml("tenant-a", "u-exp",
                        admin, def, "parity28r2sec")).status());
        policy.acl = List.of(new ReportAclPolicy.Entry("user",
                "u-exp", "export", "allow"));
        assertTrue(service.exportJrxml("tenant-a", "u-exp",
                modeling, def, "parity28r2sec").jrxml()
                .contains("jasperReport"));
        policy.acl = List.of();

        // Stored path: same gate, other tenant denied.
        assertTrue(service.exportJrxmlStored("tenant-a", "u-exp",
                modeling, "parity28r2sec").jrxml()
                .contains("jasperReport"));
        assertEquals(403, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.exportJrxmlStored("tenant-a", "u-read",
                        modeling, "parity28r2sec")).status());
        // F-H1-01: cross-tenant stored key is the unified 404
        // (indistinguishable from missing), not 403.
        assertEquals(404, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.exportJrxmlStored("tenant-b", "u-exp",
                        modeling, "parity28r2sec")).status());

        // Decision 20:05 matrix actor x grant x format incl.
        // JRXML: READ (revoked/none covered above for JRXML) is
        // denied every export format; explicit EXPORT allows.
        for (JasperReportRenderer.Format format : List.of(
                JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.HTML,
                JasperReportRenderer.Format.XLSX,
                JasperReportRenderer.Format.CSV,
                JasperReportRenderer.Format.DOCX,
                JasperReportRenderer.Format.PNG)) {
            for (Set<String> groups : List.of(modeling, admin)) {
                assertEquals(403, assertThrows(
                        ReportRenderService.RenderRefused.class,
                        () -> service.render("tenant-a", "u-read",
                                groups, def, Map.of(), format,
                                "export")).status(),
                        format + " " + groups);
            }
            assertTrue(service.render("tenant-a", "u-exp",
                    modeling, def, Map.of(), format, "export")
                    .bytes().length > 0, format.name());
        }
        // Revoke takes effect immediately: dropping EXPORT from
        // the grant denies the next JRXML export request.
        store.opsByUser.put("u-exp", List.of("READ"));
        assertEquals(403, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.exportJrxml("tenant-a", "u-exp",
                        modeling, def, "parity28r2sec")).status());
        store.opsByUser.put("u-exp", List.of("READ", "EXPORT"));
    }
}
