package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DataAccessTestFixtures;

/** Vòng đời chính sách: admin-only, validate, publish đóng băng hash. */
class DataAccessPolicyServiceTest {

    private final ActorContext admin = new ActorContext("tenant-a",
            "root", Set.of("admin"), ActorContext.Source.UI);
    private final ActorContext sales = new ActorContext("tenant-a", "u1",
            Set.of("sales"), ActorContext.Source.UI);

    private static final class FakeRepository
            implements DataAccessPolicyRepository {
        private DataAccessPolicy draft;
        private DataAccessPolicy published;
        private final List<DataAccessPolicy> versions = new ArrayList<>();

        public Optional<DataAccessPolicy> findDraft(String t, String k) {
            return Optional.ofNullable(draft);
        }

        public Optional<DataAccessPolicy> findPublished(String t, String k) {
            return Optional.ofNullable(published);
        }

        public List<DataAccessPolicy> findVersions(String t, String k) {
            return List.copyOf(versions);
        }

        public int maxVersion(String t, String k) {
            return versions.stream().mapToInt(DataAccessPolicy::version)
                    .max().orElse(draft == null ? 0 : draft.version());
        }

        public DataAccessPolicy upsertDraft(DataAccessPolicy d, String a,
                                            Instant n) {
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
        return new DataAccessPolicyService(repository,
                (tenant, typeKey) -> "salesOrder".equals(typeKey)
                        ? DataAccessTestFixtures.definition() : null);
    }

    private DataAccessPolicy draftWith(DataGrant grant) {
        return new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 0,
                DataAccessPolicy.Status.DRAFT, List.of(grant), null);
    }

    @Test
    void publishFreezesHashAndOnlyAdminManages() {
        FakeRepository repository = new FakeRepository();
        DataAccessPolicyService service = service(repository);
        DataGrant grant = new DataGrant(DataGrant.SubjectKind.GROUP,
                "sales", "salesOrder", Set.of(Operation.READ),
                "{\"op\":\"cmp\",\"field\":\"region\",\"cmp\":\"eq\","
                        + "\"subjectAttr\":\"region\"}",
                FieldAccess.READ, Map.of(), Set.of());
        assertThatThrownBy(() -> service.saveDraft(sales,
                draftWith(grant)))
                .isInstanceOf(RecordStoreException.class);
        DataAccessPolicy draft = service.saveDraft(admin,
                draftWith(grant));
        assertThat(draft.version()).isEqualTo(1);
        assertThat(service.validate(admin,
                DataAccessPolicy.DEFAULT_POLICY_KEY).publishable())
                .isTrue();
        DataAccessPolicy published = service.publish(admin,
                DataAccessPolicy.DEFAULT_POLICY_KEY);
        assertThat(published.status())
                .isEqualTo(DataAccessPolicy.Status.PUBLISHED);
        assertThat(published.contentHash()).hasSize(64);
        service.retire(admin, DataAccessPolicy.DEFAULT_POLICY_KEY);
        assertThat(repository.findPublished("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY)).isEmpty();
    }

    @Test
    void publishNonDefaultPolicyKeyBlocked() {
        FakeRepository repository = new FakeRepository();
        DataAccessPolicyService service = service(repository);
        service.saveDraft(admin, new DataAccessPolicy("tenant-a",
                "crm-branch", 0, DataAccessPolicy.Status.DRAFT,
                List.of(), null));
        var report = service.validate(admin, "crm-branch");
        assertThat(report.publishable()).isFalse();
        assertThat(report.issues().get(0))
                .contains("không được áp vào dữ liệu")
                .contains(DataAccessPolicy.DEFAULT_POLICY_KEY);
        assertThatThrownBy(() -> service.publish(admin,
                "crm-branch"))
                .isInstanceOf(RecordStoreException.class)
                .hasMessageContaining("record-data");
        assertThat(repository.findPublished("tenant-a",
                "crm-branch")).isEmpty();
    }

    @Test
    void publishBlockedBySensitivePredicateOnSearch() {
        FakeRepository repository = new FakeRepository();
        DataAccessPolicyService service = service(repository);
        DataGrant grant = new DataGrant(DataGrant.SubjectKind.GROUP,
                "sales", "salesOrder", Set.of(Operation.SEARCH),
                "{\"op\":\"cmp\",\"field\":\"salary\",\"cmp\":\"gt\","
                        + "\"value\":\"1\"}",
                FieldAccess.READ, Map.of(), Set.of());
        service.saveDraft(admin, draftWith(grant));
        var report = service.validate(admin,
                DataAccessPolicy.DEFAULT_POLICY_KEY);
        assertThat(report.publishable()).isFalse();
        assertThat(report.issues())
                .anyMatch(issue -> issue.contains("nhạy cảm"));
        assertThatThrownBy(() -> service.publish(admin,
                DataAccessPolicy.DEFAULT_POLICY_KEY))
                .isInstanceOf(RecordStoreException.class);
    }
}
