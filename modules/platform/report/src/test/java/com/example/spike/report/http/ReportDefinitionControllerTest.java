package com.example.spike.report.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.report.application.ReportDefinitionService;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.web.api.HeaderAccessService;

import tools.jackson.databind.ObjectMapper;

/**
 * Draft/published/ACL HTTP wiring over the real service with an
 * in-memory store: server stamps version/status/hash (client
 * spoof ignored), publish freezes, ACL replace is admin-only,
 * mutations audited.
 */
class ReportDefinitionControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FakeStore store = new FakeStore();
    private final List<AuditTrail.AuditEvent> events =
            new ArrayList<>();
    private final AtomicReference<Set<String>> groups =
            new AtomicReference<>(
                    Set.of("access-modeling-write"));

    private ReportDefinitionController controller() {
        var audit = (AuditTrail) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {AuditTrail.class},
                (proxy, method, args) -> {
                    if (args != null && args.length == 1
                            && args[0] instanceof
                                    AuditTrail.AuditEvent event) {
                        events.add(event);
                    }
                    return 1L;
                });
        var access = (HeaderAccessService) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {HeaderAccessService.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("identity")) {
                        return identity();
                    }
                    throw new UnsupportedOperationException(
                            method.getName());
                });
        return new ReportDefinitionController(
                new ReportDefinitionService(store), access, audit);
    }

    private HeaderAccessService.Identity identity() {
        return new HeaderAccessService.Identity() {
            @Override public String userId() { return "user-a"; }
            @Override public String tenantId() { return "tenant-a"; }
            @Override public Set<String> groups() {
                return groups.get();
            }
            @Override public boolean isSystem() { return false; }
            @Override public boolean isUnauthenticated() {
                return false;
            }
            @Override public String effectiveTenant() {
                return "tenant-a";
            }
        };
    }

    private byte[] body(Map<String, Object> payload) {
        return mapper.writeValueAsBytes(payload);
    }

    @Test
    void draftPublishVersionsAndServerStamps() {
        var controller = controller();
        Map<String, Object> definition = invoice();
        definition.put("version", 99);
        definition.put("status", "published");
        definition.put("contentHash", "sha256:spoofed");
        var draft = controller.saveDraft("user-a", "tenant-a", null,
                "invoice", body(Map.of("definition", definition)))
                .getBody();
        assertEquals(1, draft.get("version"));
        assertEquals("draft", draft.get("status"));
        assertTrue(String.valueOf(draft.get("contentHash"))
                .matches("sha256:[0-9a-f]{64}"));
        assertNotEquals("sha256:spoofed", draft.get("contentHash"));

        var published = controller.publish("user-a", "tenant-a",
                null, "invoice").getBody();
        assertEquals(1, published.get("version"));
        assertEquals("published", published.get("status"));

        // Editing after publish opens draft version 2; the
        // published version stays frozen.
        controller.saveDraft("user-a", "tenant-a", null, "invoice",
                body(Map.of("definition", invoice())));
        var versions = controller.versions("user-a", "tenant-a",
                null, "invoice").getBody();
        List<?> listed = (List<?>) versions.get("versions");
        assertEquals(2, listed.size());
        assertEquals(List.of("report.draft.save", "report.publish",
                "report.draft.save"),
                events.stream().map(
                        AuditTrail.AuditEvent::action).toList());
    }

    @Test
    void publishWithoutDraftIs404AndKeyMismatch400() {
        var controller = controller();
        var missing = assertThrows(ResponseStatusException.class,
                () -> controller.publish("user-a", "tenant-a", null,
                        "invoice"));
        assertEquals(404, missing.getStatusCode().value());
        var mismatch = assertThrows(ResponseStatusException.class,
                () -> controller.saveDraft("user-a", "tenant-a",
                        null, "other-key",
                        body(Map.of("definition", invoice()))));
        assertEquals(400, mismatch.getStatusCode().value());
    }

    @Test
    void aclReplaceAdminOnlyAndReadBack() {
        var controller = controller();
        byte[] acl = body(Map.of("entries", List.of(Map.of(
                "subjectType", "group", "subjectId", "ke-toan",
                "action", "export", "effect", "allow"))));
        var denied = assertThrows(ResponseStatusException.class,
                () -> controller.replaceAcl("user-a", "tenant-a",
                        null, "invoice", acl));
        assertEquals(403, denied.getStatusCode().value());

        groups.set(Set.of("admin"));
        var replaced = controller.replaceAcl("user-a", "tenant-a",
                null, "invoice", acl).getBody();
        assertEquals(1,
                ((List<?>) replaced.get("entries")).size());
        var read = controller.acl("user-a", "tenant-a", null,
                "invoice").getBody();
        assertEquals(1, ((List<?>) read.get("entries")).size());
        assertEquals("report.acl.replace",
                events.get(events.size() - 1).action());
    }

    @Test
    void nonDesignerCannotSaveDraft() {
        groups.set(Set.of("access-forms"));
        var controller = controller();
        var denied = assertThrows(ResponseStatusException.class,
                () -> controller.saveDraft("user-a", "tenant-a",
                        null, "invoice",
                        body(Map.of("definition", invoice()))));
        assertEquals(403, denied.getStatusCode().value());
    }

    @Test
    void staleDraftPreconditionIs409NotSilentOverwrite() {
        // L59 seeded regression (Robert 31/12/2026): designer A lưu,
        // designer B lưu chen, A lưu tiếp với hash cũ phải 409 và
        // bản của B còn nguyên; A lưu với hash hiện tại thì qua.
        var controller = controller();
        var first = controller.saveDraft("user-a", "tenant-a", null,
                "invoice", body(Map.of("definition", invoice())))
                .getBody();
        String hashA = String.valueOf(first.get("contentHash"));
        Map<String, Object> other = invoice();
        other.put("name", "Bản của người khác");
        var second = controller.saveDraft("user-b", "tenant-a", null,
                "invoice", body(Map.of("definition", other)))
                .getBody();
        String hashB = String.valueOf(second.get("contentHash"));
        assertNotEquals(hashA, hashB);

        Map<String, Object> stale = invoice();
        stale.put("expectedContentHash", hashA);
        var conflict = assertThrows(ResponseStatusException.class,
                () -> controller.saveDraft("user-a", "tenant-a",
                        null, "invoice",
                        body(Map.of("definition", stale))));
        assertEquals(409, conflict.getStatusCode().value());

        Map<String, Object> fresh = invoice();
        fresh.put("expectedContentHash", hashB);
        var saved = controller.saveDraft("user-a", "tenant-a", null,
                "invoice", body(Map.of("definition", fresh)))
                .getBody();
        assertEquals("draft", saved.get("status"));
    }

    @Test
    void nonStringExpectedHashIs400NotSilentLastWriteWins() {
        // L59 FIX-QA: expectedContentHash as number/object used
        // to fall through to silent LWW (QA probe: 200). It is a
        // malformed precondition: 400, stored draft unchanged.
        var controller = controller();
        var first = controller.saveDraft("user-a", "tenant-a", null,
                "invoice", body(Map.of("definition", invoice())))
                .getBody();
        String hash = String.valueOf(first.get("contentHash"));
        for (Object bad : List.of(12345, Map.of("hash", hash),
                true)) {
            Map<String, Object> attempt = invoice();
            attempt.put("name", "Không được ghi đè");
            attempt.put("expectedContentHash", bad);
            var refused = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.saveDraft("user-b", "tenant-a",
                            null, "invoice",
                            body(Map.of("definition", attempt))));
            assertEquals(400, refused.getStatusCode().value());
        }
        var versions = controller.versions("user-a", "tenant-a",
                null, "invoice").getBody();
        List<?> listed = (List<?>) versions.get("versions");
        assertEquals(hash, String.valueOf(
                ((Map<?, ?>) listed.get(0)).get("contentHash")));
    }

    @Test
    void insertDraftIfAbsentOnlyFirstCreatorWins() {
        // L59 FIX-QA first-save race guard at the store contract:
        // the second creator of the same draft gets false (the
        // service surfaces 409), the first draft stays. The JDBC
        // store enforces the same with INSERT ... ON CONFLICT
        // against uq_report_designer_one_draft, covered on real
        // PostgreSQL by the FIX-QA stack probe.
        FakeStore store = new FakeStore();
        var first = new com.example.spike.report.application
                .ReportPolicyStore.StoredDefinition("tenant-a",
                        "invoice", 1, "draft",
                        Map.of("key", "invoice", "name", "first"),
                        "hash-first");
        var second = new com.example.spike.report.application
                .ReportPolicyStore.StoredDefinition("tenant-a",
                        "invoice", 1, "draft",
                        Map.of("key", "invoice", "name", "second"),
                        "hash-second");
        assertTrue(store.insertDraftIfAbsent(first, "user-a",
                java.time.Instant.now()));
        assertFalse(store.insertDraftIfAbsent(second, "user-b",
                java.time.Instant.now()));
        assertEquals("first", store.findDraft("tenant-a",
                "invoice").orElseThrow().definition().get("name"));
        // Another tenant creating the same key is unaffected.
        var otherTenant = new com.example.spike.report.application
                .ReportPolicyStore.StoredDefinition("tenant-b",
                        "invoice", 1, "draft",
                        Map.of("key", "invoice", "name", "other"),
                        "hash-other");
        assertTrue(store.insertDraftIfAbsent(otherTenant,
                "user-c", java.time.Instant.now()));
    }

    @Test
    void concurrentFirstSaveAbsentHashExactlyOneWins()
            throws Exception {
        // L59 FIX-QA deterministic race: both designers start
        // from "no draft exists" (barrier inside findDraft holds
        // each until both have looked), then both save with no
        // expected hash. Exactly one creates; the other gets
        // the 409 conflict instead of silently overwriting.
        FakeStore backing = new FakeStore();
        java.util.concurrent.CyclicBarrier bothLooked =
                new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.atomic.AtomicInteger lookups =
                new java.util.concurrent.atomic.AtomicInteger();
        var store = new com.example.spike.report.application
                .ReportPolicyStore() {
            @Override public java.util.Optional<StoredDefinition>
                    findDraft(String t, String k) {
                var found = backing.findDraft(t, k);
                if (found.isEmpty()
                        && lookups.incrementAndGet() <= 2) {
                    try {
                        bothLooked.await(10,
                                java.util.concurrent.TimeUnit
                                        .SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
                return found;
            }
            @Override public java.util.Optional<StoredDefinition>
                    findPublished(String t, String k) {
                return backing.findPublished(t, k);
            }
            @Override public List<StoredDefinition> findVersions(
                    String t, String k) {
                return backing.findVersions(t, k);
            }
            @Override public int maxVersion(String t, String k) {
                return backing.maxVersion(t, k);
            }
            @Override public StoredDefinition upsertDraft(
                    StoredDefinition d, String a,
                    java.time.Instant n) {
                return backing.upsertDraft(d, a, n);
            }
            @Override public boolean markPublished(
                    StoredDefinition d, String a,
                    java.time.Instant n) {
                return backing.markPublished(d, a, n);
            }
            @Override public List<com.example.spike.report.domain
                    .ReportAclPolicy.Entry> aclEntries(
                    String t, String k) {
                return backing.aclEntries(t, k);
            }
            @Override public void replaceAcl(String t, String k,
                    List<com.example.spike.report.domain
                            .ReportAclPolicy.Entry> e, String a,
                    java.time.Instant n) {
                backing.replaceAcl(t, k, e, a, n);
            }
        };
        var service = new com.example.spike.report.application
                .ReportDefinitionService(store);
        var outcomes = java.util.Collections.synchronizedList(
                new java.util.ArrayList<String>());
        Runnable save = () -> {
            try {
                service.saveDraft("tenant-a",
                        Thread.currentThread().getName(),
                        Set.of("admin"), invoice());
                outcomes.add("saved");
            } catch (com.example.spike.report.application
                    .ReportDefinitionService.DefinitionRefused e) {
                outcomes.add(e.conflict() ? "conflict"
                        : "refused:" + e.getMessage());
            }
        };
        Thread a = new Thread(save, "writer-a");
        Thread b = new Thread(save, "writer-b");
        a.start(); b.start(); a.join(30000); b.join(30000);
        assertEquals(List.of("conflict", "saved"),
                outcomes.stream().sorted().toList());
    }

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> invoice() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "invoice");
        def.put("name", "Hoá đơn bán hàng");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT", "margins", Map.of(
                        "top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("parameters", List.of());
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sales_invoice_line", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "itemName", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"))));
        def.put("variables", List.of());
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(18), "elements", List.of(
                                Map.of("key", "titleText",
                                        "type", "TEXT", "x", mm(0),
                                        "y", mm(0), "width", mm(186),
                                        "height", mm(8)))),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(8), "elements", List.of(
                                Map.of("key", "lines",
                                        "type", "TABLE", "x", mm(0),
                                        "y", mm(0), "width", mm(186),
                                        "height", mm(8), "table",
                                        Map.of("repeatHeader", true,
                                                "columns", List.of(
                                                        Map.of("key",
                                                                "itemName",
                                                                "label",
                                                                "Tên hàng",
                                                                "width",
                                                                mm(110),
                                                                "expression",
                                                                Map.of("kind",
                                                                        "FIELD",
                                                                        "ref",
                                                                        "itemName")))))))));
        return def;
    }

    /** In-memory store honouring one draft + one published. */
    private static final class FakeStore
            implements ReportPolicyStore {
        private final Map<String, StoredDefinition> byVersion =
                new LinkedHashMap<>();
        private List<ReportAclPolicy.Entry> acl = List.of();

        private static String id(String tenant, String key,
                                 int version) {
            return tenant + "|" + key + "|" + version;
        }

        @Override
        public Optional<StoredDefinition> findDraft(String tenant,
                                                    String key) {
            return byVersion.values().stream()
                    .filter(d -> d.tenantId().equals(tenant)
                            && d.reportKey().equals(key)
                            && "draft".equals(d.status()))
                    .findFirst();
        }

        @Override
        public Optional<StoredDefinition> findPublished(
                String tenant, String key) {
            return byVersion.values().stream()
                    .filter(d -> d.tenantId().equals(tenant)
                            && d.reportKey().equals(key)
                            && "published".equals(d.status()))
                    .findFirst();
        }

        @Override
        public List<StoredDefinition> findVersions(String tenant,
                                                   String key) {
            return byVersion.values().stream()
                    .filter(d -> d.tenantId().equals(tenant)
                            && d.reportKey().equals(key))
                    .toList();
        }

        @Override
        public int maxVersion(String tenant, String key) {
            return findVersions(tenant, key).stream()
                    .mapToInt(StoredDefinition::version).max()
                    .orElse(0);
        }

        @Override
        public StoredDefinition upsertDraft(StoredDefinition draft,
                                            String actor,
                                            Instant now) {
            findDraft(draft.tenantId(), draft.reportKey())
                    .ifPresent(old -> byVersion.remove(id(
                            old.tenantId(), old.reportKey(),
                            old.version())));
            byVersion.put(id(draft.tenantId(), draft.reportKey(),
                    draft.version()), draft);
            return draft;
        }

        @Override
        public boolean markPublished(StoredDefinition published,
                                     String actor, Instant now) {
            var draft = findDraft(published.tenantId(),
                    published.reportKey());
            if (draft.isEmpty()
                    || draft.get().version()
                            != published.version()) {
                return false;
            }
            findPublished(published.tenantId(),
                    published.reportKey()).ifPresent(old ->
                    byVersion.put(id(old.tenantId(),
                            old.reportKey(), old.version()),
                            new StoredDefinition(old.tenantId(),
                                    old.reportKey(), old.version(),
                                    "retired", old.definition(),
                                    old.contentHash())));
            byVersion.put(id(published.tenantId(),
                    published.reportKey(), published.version()),
                    published);
            return true;
        }

        @Override
        public List<ReportAclPolicy.Entry> aclEntries(
                String tenant, String key) {
            return acl;
        }

        @Override
        public void replaceAcl(String tenant, String key,
                               List<ReportAclPolicy.Entry> entries,
                               String actor, Instant now) {
            acl = List.copyOf(entries);
        }
    }
}
