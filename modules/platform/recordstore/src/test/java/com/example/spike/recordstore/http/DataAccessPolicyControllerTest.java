package com.example.spike.recordstore.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.Gd5GateFixtures;
import tools.jackson.databind.ObjectMapper;

/**
 * Bề mặt quản trị chính sách GĐ5: chỉ admin tenant, validate
 * hình dạng grant với lỗi sanitized, vòng đời draft → publish
 * → retire, mô phỏng actor mẫu qua cổng.
 */
class DataAccessPolicyControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FakeStore store = new FakeStore();

    private DataAccessPolicyController controller(DataAccessGate gate) {
        RecordTypeDefinition definition = new RecordTypeDefinition(
                "tenant-a", "asset", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(), List.of("staff"), "active", null, Map.of());
        RecordStore recordStore = (RecordStore) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("definition")) {
                        return "asset".equals(args[1])
                                ? Optional.of(definition)
                                : Optional.empty();
                    }
                    throw new UnsupportedOperationException(
                            method.getName());
                });
        return new DataAccessPolicyController(provider(store),
                provider(gate), recordStore,
                new ActorFactory(new CurrentUserContext()));
    }

    private static <T> ObjectProvider<T> provider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public Iterator<T> iterator() {
                return value == null ? List.<T>of().iterator()
                        : List.of(value).iterator();
            }
        };
    }

    private String grantsJson() {
        return """
                [{"subject":{"kind":"group","key":"sales"},
                  "typeKey":"asset",
                  "operations":["read","search","export"],
                  "rowPredicate":"$record.ownerId == $subject.userId",
                  "fields":{"default":"read",
                            "overrides":{"cost":"hidden"}},
                  "actions":["approveAsset"]}]""";
    }

    @Test
    void nonAdminForbiddenEverywhere() {
        var controller = controller(null);
        assertThatThrownBy(() -> controller.list("u1", "tenant-a",
                "sales")).isInstanceOf(RecordHttpException.class)
                .extracting(e -> ((RecordHttpException) e).status())
                .isEqualTo(403);
        assertThatThrownBy(() -> controller.saveDraft("u1", "tenant-a",
                "sales", "p1", null))
                .isInstanceOf(RecordHttpException.class);
        assertThatThrownBy(() -> controller.simulate("u1", "tenant-a",
                "sales", null)).isInstanceOf(RecordHttpException.class);
    }

    @Test
    void draftPublishRetireLifecycle() throws Exception {
        var controller = controller(null);
        var draft = controller.saveDraft("admin-1", "tenant-a",
                "admin", "record-data", new DataAccessPolicyController
                        .DraftRequest(mapper.readTree(grantsJson())));
        assertThat(draft.get("status")).isEqualTo("draft");
        assertThat(draft.get("version")).isEqualTo(1);
        assertThat(draft.get("grantCount")).isEqualTo(1);

        var published = controller.publish("admin-1", "tenant-a",
                "admin", "record-data");
        assertThat(published.get("status")).isEqualTo("published");
        assertThat((String) published.get("contentHash"))
                .startsWith("sha256:");

        // Draft mới là version kế tiếp, publish thay bản cũ.
        var draft2 = controller.saveDraft("admin-1", "tenant-a",
                "admin", "record-data", new DataAccessPolicyController
                        .DraftRequest(mapper.readTree("[]")));
        assertThat(draft2.get("version")).isEqualTo(2);
        controller.publish("admin-1", "tenant-a", "admin", "record-data");
        assertThat(controller.list("admin-1", "tenant-a", "admin")
                .stream().map(m -> m.get("status")).toList())
                .isEqualTo(List.of("published", "retired"));

        var retired = controller.retire("admin-1", "tenant-a", "admin",
                "record-data");
        assertThat(retired.get("status")).isEqualTo("retired");
        // Tenant khác không thấy chính sách (404 thống nhất).
        assertThatThrownBy(() -> controller.get("admin-2", "tenant-b",
                "admin", "record-data", null))
                .isInstanceOf(RecordHttpException.class)
                .extracting(e -> ((RecordHttpException) e).status())
                .isEqualTo(404);
    }

    @Test
    void publishNonDefaultPolicyKeyBlockedClearly()
            throws Exception {
        // Bẫy cấu hình CRM: policyKey tự đặt publish từng thành
        // công nhưng cổng không enforce, dữ liệu vẫn lộ.
        var controller = controller(null);
        var draft = controller.saveDraft("admin-1", "tenant-a",
                "admin", "crm-branch",
                new DataAccessPolicyController.DraftRequest(
                        mapper.readTree(grantsJson())));
        assertThat(draft.get("enforced")).isEqualTo(false);
        assertThat((String) draft.get("warning"))
                .contains("record-data");
        assertThatThrownBy(() -> controller.publish("admin-1",
                "tenant-a", "admin", "crm-branch"))
                .isInstanceOf(RecordHttpException.class)
                .extracting(e -> ((RecordHttpException) e).status())
                .isEqualTo(400);
        assertThatThrownBy(() -> controller.publish("admin-1",
                "tenant-a", "admin", "crm-branch"))
                .hasMessageContaining("không được áp vào dữ liệu")
                .hasMessageContaining("record-data");
        assertThat(controller.list("admin-1", "tenant-a", "admin")
                .stream().map(m -> m.get("status")).toList())
                .as("không có bản published không-enforce")
                .isEqualTo(List.of("draft"));
    }

    @Test
    void grantValidationSanitized() throws Exception {
        var controller = controller(null);
        String bad = """
                [{"subject":{"kind":"group","key":"sales"},
                  "typeKey":"asset","operations":["read","fly"]}]""";
        assertThatThrownBy(() -> controller.saveDraft("admin-1",
                "tenant-a", "admin", "p1",
                new DataAccessPolicyController.DraftRequest(
                        mapper.readTree(bad))))
                .isInstanceOf(RecordHttpException.class)
                .hasMessageContaining("grants[0].operations")
                .hasMessageNotContaining("fly");
        assertThatThrownBy(() -> controller.saveDraft("admin-1",
                "tenant-a", "admin", "../evil",
                new DataAccessPolicyController.DraftRequest(
                        mapper.readTree("[]"))))
                .isInstanceOf(RecordHttpException.class);
    }

    @Test
    void simulateShowsGrantsAndFields() {
        DataAccessGate gate = new DataAccessGate() {
            @Override
            public CompiledAccess authorize(ActorContext actor,
                    RecordTypeDefinition definition,
                    Operation operation) {
                if (!actor.groups().contains("sales")) {
                    throw new RecordStoreException(
                            "RECORD_FORBIDDEN", "denied");
                }
                return Gd5GateFixtures.access(false,
                        Set.of("name", "ownerId"), Set.of("cost"),
                        List.of(Gd5GateFixtures.grant(
                                List.of("approveAsset"))));
            }

            @Override
            public boolean rowMatches(ActorContext actor,
                    com.example.spike.recordstore.api.DataGrant grant,
                    Map<String, Object> row) {
                return true;
            }

            @Override
            public Set<String> readableFieldsForRow(ActorContext actor,
                    CompiledAccess access, Map<String, Object> row) {
                return Set.of("name", "ownerId");
            }

            @Override
            public void assertFieldQueryable(CompiledAccess access,
                                             String field) {
                if (access.hiddenFields().contains(field)) {
                    throw new RecordStoreException(
                            "RECORD_QUERY_FIELD_NOT_ALLOWED", field);
                }
            }
        };
        var controller = controller(gate);
        Map<String, Object> allowed = controller.simulate("admin-1",
                "tenant-a", "admin",
                new DataAccessPolicyController.SimulateRequest(
                        "staff-1", List.of("sales"), "asset", "search"));
        assertThat(allowed.get("allowed")).isEqualTo(true);
        assertThat(allowed.get("readableFields"))
                .isEqualTo(List.of("name", "ownerId"));
        assertThat(allowed.get("hiddenFields"))
                .isEqualTo(List.of("cost"));
        assertThat((List<?>) allowed.get("grants")).hasSize(1);

        Map<String, Object> denied = controller.simulate("admin-1",
                "tenant-a", "admin",
                new DataAccessPolicyController.SimulateRequest(
                        "staff-2", List.of("other"), "asset", null));
        assertThat(denied.get("allowed")).isEqualTo(false);
        assertThat(denied.get("grants")).isEqualTo(List.of());
    }

    /** Store bộ nhớ đúng ngữ nghĩa vòng đời để test controller. */
    private static final class FakeStore
            implements DataAccessPolicyStore {
        private final Map<String, List<PolicyVersion>> byKey =
                new LinkedHashMap<>();

        private String key(String tenant, String policy) {
            return tenant + ":" + policy;
        }

        @Override
        public List<PolicyVersion> list(String tenantId) {
            List<PolicyVersion> out = new ArrayList<>();
            byKey.forEach((k, versions) -> {
                if (k.startsWith(tenantId + ":")) {
                    versions.stream()
                            .sorted((a, b) -> b.version()
                                    - a.version())
                            .forEach(out::add);
                }
            });
            return out;
        }

        @Override
        public Optional<PolicyVersion> find(String tenantId,
                String policyKey, int version) {
            return byKey.getOrDefault(key(tenantId, policyKey),
                    List.of()).stream()
                    .filter(v -> v.version() == version).findFirst();
        }

        @Override
        public Optional<PolicyVersion> findDraft(String tenantId,
                String policyKey) {
            return byStatus(tenantId, policyKey, "draft");
        }

        @Override
        public Optional<PolicyVersion> findPublished(String tenantId,
                String policyKey) {
            return byStatus(tenantId, policyKey, "published");
        }

        private Optional<PolicyVersion> byStatus(String tenantId,
                String policyKey, String status) {
            return byKey.getOrDefault(key(tenantId, policyKey),
                    List.of()).stream()
                    .filter(v -> v.status().equals(status)).findFirst();
        }

        @Override
        public PolicyVersion upsertDraft(String tenantId,
                String policyKey, String grantsJson, String actorId) {
            List<PolicyVersion> versions = byKey.computeIfAbsent(
                    key(tenantId, policyKey), k -> new ArrayList<>());
            Optional<PolicyVersion> draft = findDraft(tenantId,
                    policyKey);
            int version = draft.map(PolicyVersion::version)
                    .orElseGet(() -> versions.stream()
                            .mapToInt(PolicyVersion::version).max()
                            .orElse(0) + 1);
            versions.removeIf(v -> v.status().equals("draft"));
            PolicyVersion saved = new PolicyVersion(policyKey, version,
                    "draft", grantsJson, null, actorId, Instant.now());
            versions.add(saved);
            return saved;
        }

        @Override
        public Optional<PolicyVersion> publish(String tenantId,
                String policyKey, String contentHash, String actorId) {
            List<PolicyVersion> versions = byKey.getOrDefault(
                    key(tenantId, policyKey), List.of());
            Optional<PolicyVersion> draft = findDraft(tenantId,
                    policyKey);
            if (draft.isEmpty()) {
                return Optional.empty();
            }
            List<PolicyVersion> next = new ArrayList<>();
            for (PolicyVersion v : versions) {
                if (v.status().equals("published")) {
                    next.add(withStatus(v, "retired", v.contentHash()));
                } else if (v.status().equals("draft")) {
                    next.add(withStatus(v, "published", contentHash));
                } else {
                    next.add(v);
                }
            }
            byKey.put(key(tenantId, policyKey), next);
            return findPublished(tenantId, policyKey);
        }

        @Override
        public boolean retire(String tenantId, String policyKey,
                String actorId) {
            List<PolicyVersion> versions = byKey.getOrDefault(
                    key(tenantId, policyKey), List.of());
            boolean found = versions.stream()
                    .anyMatch(v -> v.status().equals("published"));
            if (found) {
                byKey.put(key(tenantId, policyKey), versions.stream()
                        .map(v -> v.status().equals("published")
                                ? withStatus(v, "retired",
                                        v.contentHash())
                                : v)
                        .toList());
            }
            return found;
        }

        private PolicyVersion withStatus(PolicyVersion v, String status,
                String hash) {
            return new PolicyVersion(v.policyKey(), v.version(), status,
                    v.grantsJson(), hash, v.updatedBy(),
                    Instant.now());
        }
    }
}
