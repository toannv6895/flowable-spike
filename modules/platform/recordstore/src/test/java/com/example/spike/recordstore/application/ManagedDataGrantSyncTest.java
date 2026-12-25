package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DataAccessTestFixtures;
import org.junit.jupiter.api.Test;

/**
 * Đồng bộ grant managed rowAccess vào policy published: thay grant
 * cùng nguồn, giữ grant admin, idempotent không tạo version thừa,
 * draft xung đột / chưa published / thiếu quyền admin đều lỗi rõ.
 */
class ManagedDataGrantSyncTest {

    private final ActorContext admin = new ActorContext("tenant-a",
            "root", Set.of("admin"), ActorContext.Source.UI);
    private final ActorContext sales = new ActorContext("tenant-a",
            "u1", Set.of("sales"), ActorContext.Source.UI);
    private final List<AuditTrail.AuditEvent> audits = new ArrayList<>();

    private static final class FakeRepository
            implements DataAccessPolicyRepository {
        private DataAccessPolicy draft;
        private DataAccessPolicy published;
        private final List<DataAccessPolicy> versions = new ArrayList<>();

        public Optional<DataAccessPolicy> findDraft(String t, String k) {
            return Optional.ofNullable(draft);
        }

        public Optional<DataAccessPolicy> findPublished(String t,
                                                        String k) {
            return Optional.ofNullable(published);
        }

        public List<DataAccessPolicy> findVersions(String t, String k) {
            return List.copyOf(versions);
        }

        public int maxVersion(String t, String k) {
            return versions.stream().mapToInt(DataAccessPolicy::version)
                    .max().orElse(draft == null ? 0 : draft.version());
        }

        public DataAccessPolicy upsertDraft(DataAccessPolicy d,
                                            String a, Instant n) {
            draft = d;
            return d;
        }

        public boolean markPublished(DataAccessPolicy p, String a,
                                     Instant n) {
            if (draft == null || draft.version() != p.version()) {
                return false;
            }
            draft = null;
            published = p;
            versions.add(p);
            return true;
        }

        public boolean markRetired(String t, String k, String a,
                                   Instant n) {
            boolean had = published != null;
            published = null;
            return had;
        }
    }

    private DataAccessPolicyService service(FakeRepository repository) {
        DataAccessPolicyService service = new DataAccessPolicyService(
                repository, (tenant, typeKey) ->
                        "salesOrder".equals(typeKey)
                                ? DataAccessTestFixtures.definition()
                                : null);
        service.setAuditTrail(new AuditTrail() {
            public Long record(AuditEvent event) {
                audits.add(event);
                return 1L;
            }

            public Long record(String tenant, String category,
                               String action, String actor,
                               String resourceType, String resourceId,
                               String outcome, String detail) {
                return 1L;
            }

            public Long recordScoped(ScopedAudit audit) {
                return 1L;
            }

            public Long recordScoped(ScopedAuditBuilder builder) {
                return 1L;
            }

            public Long recordAgent(String tenantId, String scopeType,
                                    String scopeId, String subScopeId,
                                    String subType,
                                    String content, String creatorId,
                                    Map<String, Object> payload,
                                    String correlationId) {
                return 1L;
            }

            public Set<Long> mirroredSourceIds(String tenantId,
                                               String source) {
                return Set.of();
            }
        });
        return service;
    }

    private static DataGrant adminGrant() {
        return new DataGrant(DataGrant.SubjectKind.GROUP, "ops",
                "salesOrder", Set.of(Operation.READ), null,
                FieldAccess.READ, Map.of(), Set.of());
    }

    private static DataGrant managedGrant(String source, String region) {
        return new DataGrant(DataGrant.SubjectKind.GROUP, "sales",
                "salesOrder", Set.of(Operation.READ, Operation.EXPORT),
                "{\"op\":\"cmp\",\"field\":\"region\",\"cmp\":\"eq\","
                        + "\"value\":\"" + region + "\"}",
                FieldAccess.READ, Map.of(), Set.of(), source);
    }

    private FakeRepository publishedWithAdminGrant(
            DataAccessPolicyService[] holder) {
        FakeRepository repository = new FakeRepository();
        DataAccessPolicyService service = service(repository);
        holder[0] = service;
        service.saveDraft(admin, new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 0,
                DataAccessPolicy.Status.DRAFT, List.of(adminGrant()),
                null));
        service.publish(admin, DataAccessPolicy.DEFAULT_POLICY_KEY);
        return repository;
    }

    @Test
    void syncReplacesManagedKeepsAdminAndIsIdempotent() {
        DataAccessPolicyService[] holder = new DataAccessPolicyService[1];
        FakeRepository repository = publishedWithAdminGrant(holder);
        DataAccessPolicyService service = holder[0];
        String source = "workspace-app:salesApp:ordersPage";

        var first = service.syncManagedGrants(admin,
                Map.of(source, List.of(managedGrant(source, "A1"))));
        assertThat(first.changed()).isTrue();
        assertThat(first.publishedVersion()).isEqualTo(2);
        assertThat(first.contentHash()).hasSize(64);
        assertThat(repository.published.safeGrants()).hasSize(2)
                .anyMatch(g -> g.source() == null)
                .anyMatch(g -> source.equals(g.source()));
        assertThat(audits).extracting(AuditTrail.AuditEvent::action)
                .contains("data-policy.managed-sync");

        var again = service.syncManagedGrants(admin,
                Map.of(source, List.of(managedGrant(source, "A1"))));
        assertThat(again.changed()).isFalse();
        assertThat(again.publishedVersion()).isEqualTo(2);
        assertThat(repository.versions).hasSize(2);

        // Đổi predicate: version mới, grant admin giữ nguyên.
        var changed = service.syncManagedGrants(admin,
                Map.of(source, List.of(managedGrant(source, "HN"))));
        assertThat(changed.changed()).isTrue();
        assertThat(changed.publishedVersion()).isEqualTo(3);
        assertThat(repository.published.safeGrants())
                .filteredOn(g -> g.source() == null).hasSize(1);

        // Gỡ nguồn: chỉ còn grant admin.
        var removed = service.syncManagedGrants(admin,
                Map.of(source, List.of()));
        assertThat(removed.changed()).isTrue();
        assertThat(repository.published.safeGrants())
                .containsExactly(adminGrant());
    }

    @Test
    void syncFailsClearlyWithoutAdminPublishedOrCleanDraft() {
        DataAccessPolicyService[] holder = new DataAccessPolicyService[1];
        FakeRepository repository = publishedWithAdminGrant(holder);
        DataAccessPolicyService service = holder[0];
        String source = "workspace-app:salesApp";
        assertThatThrownBy(() -> service.syncManagedGrants(sales,
                Map.of(source, List.of(managedGrant(source, "A1")))))
                .isInstanceOf(RecordStoreException.class)
                .extracting(e -> ((RecordStoreException) e).errorCode())
                .isEqualTo("DATA_ACCESS_DENIED");
        // Grant mang sai nguồn bị từ chối.
        assertThatThrownBy(() -> service.syncManagedGrants(admin,
                Map.of(source, List.of(managedGrant("other", "A1")))))
                .isInstanceOf(RecordStoreException.class);
        // Draft soạn dở khác nội dung: không đè.
        service.saveDraft(admin, new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 0,
                DataAccessPolicy.Status.DRAFT, List.of(adminGrant()),
                null));
        assertThatThrownBy(() -> service.syncManagedGrants(admin,
                Map.of(source, List.of(managedGrant(source, "A1")))))
                .isInstanceOf(RecordStoreException.class)
                .hasMessageContaining("draft");

        // Chưa có published: không tự publish bản đầu chỉ managed.
        FakeRepository empty = new FakeRepository();
        DataAccessPolicyService emptyService = service(empty);
        assertThatThrownBy(() -> emptyService.syncManagedGrants(admin,
                Map.of(source, List.of(managedGrant(source, "A1")))))
                .isInstanceOf(RecordStoreException.class)
                .hasMessageContaining("published");
        // Gỡ managed khi chưa published là no-op.
        assertThat(emptyService.syncManagedGrants(admin,
                Map.of(source, List.of())).changed()).isFalse();
    }

    @Test
    void grantSourceRoundTripsStoredJson() {
        String source = "workspace-app:salesApp:ordersPage";
        List<DataGrant> grants = List.of(managedGrant(source, "A1"),
                adminGrant());
        tools.jackson.databind.ObjectMapper mapper =
                new tools.jackson.databind.ObjectMapper();
        String stored = DataGrantJson.toStoredJson(grants, mapper);
        assertThat(DataGrantJson.parseStored(stored, mapper))
                .containsExactlyElementsOf(grants);
        assertThat(DataGrantJson.toHttp(grants, mapper).toString())
                .contains(source);
        // Hàng cũ không source đọc thành null.
        assertThat(DataGrantJson.parseStored(
                "[{\"subjectKind\":\"GROUP\",\"subjectKey\":\"ops\","
                        + "\"typeKey\":\"salesOrder\",\"operations\":"
                        + "[\"READ\"],\"rowPredicate\":null,"
                        + "\"fieldDefault\":\"READ\",\"fieldOverrides\":{},"
                        + "\"actions\":[]}]", mapper).get(0).source())
                .isNull();
    }
}
