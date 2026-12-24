package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.SubjectAttributes;
import com.example.spike.recordstore.domain.DataAccessTestFixtures;

/** Cổng GĐ5: legacy, union grant, mặt nạ theo hàng, sensitive. */
class DefaultDataAccessGateTest {

    private final RecordTypeDefinition definition =
            DataAccessTestFixtures.definition();
    private final ActorContext sales = new ActorContext("tenant-a", "u1",
            Set.of("sales"), ActorContext.Source.UI);
    private final ActorContext outsider = new ActorContext("tenant-a",
            "u2", Set.of("other"), ActorContext.Source.UI);
    private final ActorContext admin = new ActorContext("tenant-a",
            "root", Set.of("admin"), ActorContext.Source.UI);

    private DataAccessPolicyRepository policies(DataAccessPolicy policy) {
        return new DataAccessPolicyRepository() {
            public Optional<DataAccessPolicy> findDraft(String t, String k) {
                return Optional.empty();
            }

            public Optional<DataAccessPolicy> findPublished(String t,
                                                            String k) {
                return Optional.ofNullable(policy);
            }

            public List<DataAccessPolicy> findVersions(String t, String k) {
                return List.of();
            }

            public int maxVersion(String t, String k) {
                return 0;
            }

            public DataAccessPolicy upsertDraft(DataAccessPolicy d,
                                                String a, Instant n) {
                return d;
            }

            public boolean markPublished(DataAccessPolicy p, String a,
                                         Instant n) {
                return true;
            }

            public boolean markRetired(String t, String k, String a,
                                       Instant n) {
                return true;
            }
        };
    }

    @Test
    void legacyFallbackFromAllowedGroups() {
        DefaultDataAccessGate gate = new DefaultDataAccessGate(
                policies(null), SubjectAttributes.empty());
        CompiledAccess read = gate.authorize(sales, definition,
                Operation.READ);
        assertThat(read.allowed()).isTrue();
        assertThat(read.sqlPredicate()).isEqualTo("TRUE");
        assertThat(read.policyVersion()).isZero();
        assertThat(read.readableFieldsUniform())
                .contains("region", "salary");
        // Bề mặt mới không có trong legacy: thấy loại, thiếu thao tác.
        assertThatThrownBy(() -> gate.authorize(sales, definition,
                Operation.EXPORT))
                .isInstanceOf(RecordStoreException.class)
                .extracting(e -> ((RecordStoreException) e).errorCode())
                .isEqualTo("ACCESS_FORBIDDEN");
        // Ngoài loại: NOT_FOUND thống nhất.
        assertThatThrownBy(() -> gate.authorize(outsider, definition,
                Operation.READ))
                .isInstanceOf(RecordStoreException.class)
                .extracting(e -> ((RecordStoreException) e).errorCode())
                .isEqualTo("RECORD_NOT_FOUND");
    }

    @Test
    void unionGrantsMaskPerRowAndBlockPartialQuery() {
        DataGrant ownRegion = new DataGrant(DataGrant.SubjectKind.GROUP,
                "sales", "salesOrder", Set.of(Operation.READ),
                "{\"op\":\"cmp\",\"field\":\"region\",\"cmp\":\"eq\","
                        + "\"subjectAttr\":\"region\"}",
                FieldAccess.READ,
                Map.of("salary", FieldAccess.HIDDEN), Set.of());
        DataGrant ownRows = new DataGrant(DataGrant.SubjectKind.USER,
                "u1", "salesOrder", Set.of(Operation.READ),
                "{\"op\":\"cmp\",\"field\":\"ownerId\",\"cmp\":\"eq\","
                        + "\"subjectAttr\":\"userId\"}",
                FieldAccess.READ, Map.of(), Set.of("approveOrder"));
        DataAccessPolicy policy = new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 3,
                DataAccessPolicy.Status.PUBLISHED,
                List.of(ownRegion, ownRows), "hash");
        DefaultDataAccessGate gate = new DefaultDataAccessGate(
                policies(policy),
                actor -> Map.of("region", "HN", "userId", "spoofed"));
        CompiledAccess compiled = gate.authorize(sales, definition,
                Operation.READ);
        assertThat(compiled.allowed()).isTrue();
        assertThat(compiled.sqlPredicate()).contains(" OR ");
        assertThat(compiled.params()).containsExactly("HN", "u1");
        assertThat(compiled.policyVersion()).isEqualTo(3);
        assertThat(compiled.partialFields()).containsExactly("salary");
        assertThat(compiled.allowedActions())
                .containsExactly("approveOrder");
        // salary không đồng nhất: cấm truy vấn (oracle).
        assertThatThrownBy(() -> gate.assertFieldQueryable(compiled,
                "salary")).isInstanceOf(RecordStoreException.class);
        assertThatCode(() -> gate.assertFieldQueryable(compiled, "region"))
                .doesNotThrowAnyException();
        // Mặt nạ theo hàng: hàng của mình thấy salary, hàng vùng thì không.
        assertThat(gate.readableFieldsForRow(sales, definition, compiled,
                Map.of("region", "HN", "ownerId", "someone")))
                .doesNotContain("salary");
        assertThat(gate.readableFieldsForRow(sales, definition, compiled,
                Map.of("region", "SG", "ownerId", "u1")))
                .contains("salary");
        assertThat(gate.readableFieldsForRow(sales, definition, compiled,
                Map.of("region", "SG", "ownerId", "someone"))).isEmpty();
    }

    @Test
    void adminSensitiveQueryableExceptExportMasked() {
        // CRM lát B: sensitive theo quyền, không cấm cứng. Admin
        // đọc đồng nhất mọi trường nên SEARCH/AGGREGATE/READ lọc
        // được; EXPORT vẫn che kể cả admin.
        DefaultDataAccessGate gate = new DefaultDataAccessGate(
                policies(null), SubjectAttributes.empty());
        for (Operation op : List.of(Operation.READ, Operation.SEARCH,
                Operation.AGGREGATE)) {
            CompiledAccess compiled = gate.authorize(admin, definition,
                    op);
            assertThat(compiled.readableFieldsUniform())
                    .contains("salary");
            assertThatCode(() -> gate.assertFieldQueryable(compiled,
                    "salary")).doesNotThrowAnyException();
        }
        CompiledAccess export = gate.authorize(admin, definition,
                Operation.EXPORT);
        assertThat(export.readableFieldsUniform())
                .doesNotContain("salary");
        assertThat(export.hiddenFields()).contains("salary");
        assertThatThrownBy(() -> gate.assertFieldQueryable(export,
                "salary")).isInstanceOf(RecordStoreException.class);
        // Legacy allowedGroups: trường mặc định WRITE đồng nhất,
        // giá trị đã đọc được trên hàng nên lọc không lộ thêm.
        CompiledAccess salesRead = gate.authorize(sales, definition,
                Operation.READ);
        assertThatCode(() -> gate.assertFieldQueryable(salesRead,
                "salary")).doesNotThrowAnyException();
    }

    @Test
    void sensitiveSearchAggregateFollowGrantFieldAccess() {
        // Đối kháng CRM: sales bị ẩn salary, manager được đọc.
        // Cùng grant thao tác READ/SEARCH/AGGREGATE/EXPORT, chỉ
        // khác quyền trường — kết quả phải khác đúng theo quyền.
        java.util.Set<Operation> ops = java.util.Set.of(
                Operation.READ, Operation.SEARCH, Operation.AGGREGATE,
                Operation.EXPORT);
        DataGrant salesGrant = new DataGrant(
                DataGrant.SubjectKind.GROUP, "sales", "salesOrder",
                ops, null, FieldAccess.READ,
                Map.of("salary", FieldAccess.HIDDEN), Set.of());
        DataGrant managerGrant = new DataGrant(
                DataGrant.SubjectKind.GROUP, "managers", "salesOrder",
                ops, null, FieldAccess.READ,
                Map.of("salary", FieldAccess.READ), Set.of());
        DataAccessPolicy policy = new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 4,
                DataAccessPolicy.Status.PUBLISHED,
                List.of(salesGrant, managerGrant), "hash");
        DefaultDataAccessGate gate = new DefaultDataAccessGate(
                policies(policy), SubjectAttributes.empty());
        ActorContext manager = new ActorContext("tenant-a", "m1",
                Set.of("managers"), ActorContext.Source.UI);
        for (Operation op : ops) {
            CompiledAccess denied = gate.authorize(sales, definition,
                    op);
            assertThat(denied.readableFieldsUniform())
                    .doesNotContain("salary");
            assertThatThrownBy(() -> gate.assertFieldQueryable(denied,
                    "salary")).isInstanceOf(RecordStoreException.class);
            CompiledAccess allowed = gate.authorize(manager,
                    definition, op);
            if (op == Operation.EXPORT) {
                // Xuất hàng loạt che sensitive kể cả có quyền đọc.
                assertThat(allowed.readableFieldsUniform())
                        .doesNotContain("salary");
                assertThatThrownBy(() -> gate.assertFieldQueryable(
                        allowed, "salary"))
                        .isInstanceOf(RecordStoreException.class);
            } else {
                assertThat(allowed.readableFieldsUniform())
                        .contains("salary");
                assertThatCode(() -> gate.assertFieldQueryable(allowed,
                        "salary")).doesNotThrowAnyException();
            }
        }
        // Đọc được một phần hàng (partial) vẫn cấm truy vấn: hai
        // grant cùng actor, một ẩn salary một cho đọc.
        DataGrant ownRows = new DataGrant(DataGrant.SubjectKind.USER,
                "u1", "salesOrder", ops,
                "{\"op\":\"cmp\",\"field\":\"ownerId\",\"cmp\":\"eq\","
                        + "\"subjectAttr\":\"userId\"}",
                FieldAccess.READ, Map.of(), Set.of());
        DataAccessPolicy partialPolicy = new DataAccessPolicy(
                "tenant-a", DataAccessPolicy.DEFAULT_POLICY_KEY, 5,
                DataAccessPolicy.Status.PUBLISHED,
                List.of(salesGrant, ownRows), "hash");
        DefaultDataAccessGate partialGate = new DefaultDataAccessGate(
                policies(partialPolicy), SubjectAttributes.empty());
        CompiledAccess partial = partialGate.authorize(sales,
                definition, Operation.SEARCH);
        assertThat(partial.partialFields()).contains("salary");
        assertThatThrownBy(() -> partialGate.assertFieldQueryable(
                partial, "salary"))
                .isInstanceOf(RecordStoreException.class);
    }

    @Test
    void automationAndAgentSubjectsNeedMatchingSource() {
        DataGrant automation = new DataGrant(
                DataGrant.SubjectKind.AUTOMATION, "nightly-sync",
                "salesOrder", Set.of(Operation.READ), null,
                FieldAccess.READ, Map.of(), Set.of());
        DataAccessPolicy policy = new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 1,
                DataAccessPolicy.Status.PUBLISHED,
                List.of(automation), "hash");
        DefaultDataAccessGate gate = new DefaultDataAccessGate(
                policies(policy), SubjectAttributes.empty());
        ActorContext job = new ActorContext("tenant-a", "nightly-sync",
                Set.of(), ActorContext.Source.PROCESS);
        ActorContext impostor = new ActorContext("tenant-a",
                "nightly-sync", Set.of(), ActorContext.Source.UI);
        assertThat(gate.authorize(job, definition, Operation.READ)
                .allowed()).isTrue();
        assertThatThrownBy(() -> gate.authorize(impostor, definition,
                Operation.READ))
                .isInstanceOf(RecordStoreException.class);
    }
}
