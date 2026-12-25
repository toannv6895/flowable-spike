package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordApprovalPolicy;
import com.example.spike.recordstore.api.RecordApprovals;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.domain.ApprovalSnapshotHasher;

/**
 * QA đối kháng lõi duyệt: snapshot tamper, SoD, quorum, uỷ quyền,
 * hết hạn/escalation, idempotency, tenant fail-closed.
 */
class RecordApprovalServiceTest {

    private static final String TENANT = "tenant-a";
    private static final Instant NOW =
            Instant.parse("2026-12-25T10:00:00Z");
    private final UUID recordId = UUID.randomUUID();
    private final AtomicReference<RecordView> record =
            new AtomicReference<>();
    private final List<String> transitions = new ArrayList<>();
    private RecordApprovalService service;
    private RecordApprovalBinding binding;

    private ActorContext actor(String user, String... groups) {
        return new ActorContext(TENANT, user, Set.of(groups),
                ActorContext.Source.UI);
    }

    private RecordView view(String status, Map<String, Object> data,
                            String createdBy, String updatedBy) {
        return new RecordView(recordId, TENANT, "doc", 1, null, null,
                "DOC-1", null, status, data, 3, NOW, createdBy, NOW,
                updatedBy, null);
    }

    private RecordApprovalBinding binding(RecordApprovalPolicy policy) {
        return new RecordApprovalBinding("doc_approval",
                Map.of("vi", "Duyệt chứng từ"), "doc",
                List.of("PENDING"), List.of("manager"), null, null,
                null, "approve", "reject", "cancel",
                List.of("APPROVED"), List.of("REJECTED"),
                List.of("CANCELLED"), 48, 4, "code",
                List.of("code", "amount", "beneficiary"), true, policy);
    }

    private RecordApprovalPolicy policy(String quorum, Integer count) {
        return new RecordApprovalPolicy(quorum, count, null,
                List.of("beneficiary"), "request_changes",
                List.of("CHANGES_REQUESTED"), null, null, null,
                List.of("director"), true, true, false);
    }

    @BeforeEach
    void setUp() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:approval" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        binding = binding(policy("ANY", null));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", "DOC-1");
        data.put("amount", "1500000");
        data.put("beneficiary", "payee-1");
        record.set(view("PENDING", data, "maker", "maker"));
        RecordStore store = new FakeStore();
        RecordApprovalBindings bindings =
                new RecordApprovalBindings() {
                    public List<RecordApprovalBinding> list(String t) {
                        return TENANT.equals(t) ? List.of(binding)
                                : List.of();
                    }

                    public Optional<RecordApprovalBinding> find(
                            String t, String key) {
                        return TENANT.equals(t)
                                && binding.bindingKey().equals(key)
                                ? Optional.of(binding)
                                : Optional.empty();
                    }

                    public RecordApprovalBinding upsert(
                            ActorContext a, RecordApprovalBinding b) {
                        binding = b;
                        return b;
                    }
                };
        service = new RecordApprovalService(jdbc, provider(store),
                provider(null), bindings);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        service.afterPropertiesSet();
    }

    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            public T getObject(Object... args) {
                return bean;
            }

            public T getIfAvailable() {
                return bean;
            }

            public T getIfUnique() {
                return bean;
            }

            public T getObject() {
                return bean;
            }
        };
    }

    private RecordApprovals.View open(List<String> approvers) {
        return service.open(actor("sync", "admin"), binding,
                record.get(), approvers, NOW.plusSeconds(48 * 3600));
    }

    @Test
    void snapshotHashStableAndTamperBlocked() {
        RecordApprovals.View view = open(List.of("boss"));
        assertThat(view.snapshotHash()).hasSize(64);
        assertThat(view.snapshotVersion()).isEqualTo(1);
        assertThat(view.snapshotFields()).containsEntry("amount",
                "1500000");
        // Sửa nội dung sau gửi: duyệt bản khác bị chặn.
        Map<String, Object> tampered = new LinkedHashMap<>(
                record.get().data());
        tampered.put("amount", "99000000");
        record.set(view("PENDING", tampered, "maker", "maker"));
        assertThat(service.view(actor("boss", "manager"),
                "doc_approval", recordId).orElseThrow()
                .snapshotStale()).isTrue();
        assertThatThrownBy(() -> service.decide(
                actor("boss", "manager"), "doc_approval", recordId,
                "approve", null, "k1"))
                .isInstanceOf(RecordStoreException.class)
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_SNAPSHOT_STALE);
        assertThat(transitions).isEmpty();
    }

    @Test
    void makerSubmitterAndBeneficiaryCannotApprove() {
        open(List.of("maker", "boss", "payee-1"));
        for (String user : List.of("maker", "payee-1")) {
            assertThatThrownBy(() -> service.decide(
                    actor(user, "manager"), "doc_approval", recordId,
                    "approve", null, "k-" + user))
                    .extracting(e -> ((RecordStoreException) e)
                            .errorCode())
                    .isEqualTo(ErrorCodes.APPROVAL_SOD_VIOLATION);
        }
        // Người ngoài danh sách duyệt: fail-closed.
        assertThatThrownBy(() -> service.decide(
                actor("stranger", "manager"), "doc_approval",
                recordId, "approve", null, "k-x"))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_FORBIDDEN);
        RecordApprovals.DecideResult result = service.decide(
                actor("boss", "manager"), "doc_approval", recordId,
                "approve", null, "k-boss");
        assertThat(result.finalOutcome()).isEqualTo("APPROVED");
        assertThat(transitions).containsExactly("approve");
        // Replay cùng khoá: không chạy hiệu ứng lần hai.
        RecordApprovals.DecideResult replay = service.decide(
                actor("boss", "manager"), "doc_approval", recordId,
                "approve", null, "k-boss");
        assertThat(replay.replayed()).isTrue();
        assertThat(transitions).containsExactly("approve");
    }

    @Test
    void quorumNofMAndAlreadyVoted() {
        binding = binding(policy("N_OF_M", 2));
        open(List.of("a1", "a2", "a3"));
        RecordApprovals.DecideResult first = service.decide(
                actor("a1", "manager"), "doc_approval", recordId,
                "approve", null, "q1");
        assertThat(first.finalOutcome()).isNull();
        assertThat(first.approvals()).isEqualTo(1);
        assertThat(transitions).isEmpty();
        assertThatThrownBy(() -> service.decide(
                actor("a1", "manager"), "doc_approval", recordId,
                "reject", "đổi ý", "q1b"))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_ALREADY_VOTED);
        RecordApprovals.DecideResult second = service.decide(
                actor("a2", "manager"), "doc_approval", recordId,
                "approve", null, "q2");
        assertThat(second.finalOutcome()).isEqualTo("APPROVED");
        assertThat(transitions).containsExactly("approve");
    }

    @Test
    void delegationWindowScopeAndNoTransitive() {
        open(List.of("boss"));
        // Uỷ quyền hết hạn / sai phạm vi không có hiệu lực.
        service.createDelegation(actor("boss", "manager"), "boss",
                "deputy", "other_binding", NOW.minusSeconds(3600),
                NOW.plusSeconds(3600), null);
        assertThatThrownBy(() -> service.decide(
                actor("deputy", "manager"), "doc_approval", recordId,
                "approve", null, "d1"))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_FORBIDDEN);
        RecordApprovals.Delegation delegation =
                service.createDelegation(actor("boss", "manager"),
                        "boss", "deputy", "doc_approval",
                        NOW.minusSeconds(3600),
                        NOW.plusSeconds(86400), "nghỉ phép");
        // Delegate uỷ quyền tiếp: không chuyển tiếp.
        service.createDelegation(actor("deputy", "manager"), "deputy",
                "third", "doc_approval", NOW.minusSeconds(60),
                NOW.plusSeconds(3600), null);
        assertThatThrownBy(() -> service.decide(
                actor("third", "manager"), "doc_approval", recordId,
                "approve", null, "d2"))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_FORBIDDEN);
        RecordApprovals.DecideResult result = service.decide(
                actor("deputy", "manager"), "doc_approval", recordId,
                "approve", null, "d3");
        assertThat(result.finalOutcome()).isEqualTo("APPROVED");
        RecordApprovals.View view = service.view(
                actor("boss", "manager"), "doc_approval", recordId)
                .orElseThrow();
        assertThat(view.votes()).singleElement().satisfies(vote -> {
            assertThat(vote.seatUser()).isEqualTo("boss");
            assertThat(vote.voterUser()).isEqualTo("deputy");
            assertThat(vote.onBehalfOf()).isEqualTo("boss");
        });
        assertThat(delegation.revokedAt()).isNull();
    }

    @Test
    void delegationValidationAndRevoke() {
        assertThatThrownBy(() -> service.createDelegation(
                actor("boss", "manager"), "boss", "boss", null, NOW,
                NOW.plusSeconds(3600), null))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_DELEGATION_INVALID);
        assertThatThrownBy(() -> service.createDelegation(
                actor("boss", "manager"), "boss", "deputy", null, NOW,
                NOW.plusSeconds(91L * 86400), null))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_DELEGATION_INVALID);
        RecordApprovals.Delegation d = service.createDelegation(
                actor("boss", "manager"), "boss", "deputy", null,
                NOW.minusSeconds(60), NOW.plusSeconds(3600), null);
        assertThat(service.revokeDelegation(
                actor("boss", "manager"), d.id()).revokedAt())
                .isNotNull();
        open(List.of("boss"));
        assertThatThrownBy(() -> service.decide(
                actor("deputy", "manager"), "doc_approval", recordId,
                "approve", null, "d-revoked"))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_FORBIDDEN);
    }

    @Test
    void requestChangesThenResubmitNewSnapshotVersion() {
        open(List.of("boss"));
        RecordApprovals.DecideResult result = service.decide(
                actor("boss", "manager"), "doc_approval", recordId,
                "request-changes", "thiếu chứng từ", "rc1");
        assertThat(result.finalOutcome())
                .isEqualTo("CHANGES_REQUESTED");
        assertThat(transitions).containsExactly("request_changes");
        // Gửi lại bản đã sửa: snapshot version 2, hash mới.
        Map<String, Object> data = new LinkedHashMap<>(
                record.get().data());
        data.put("amount", "1400000");
        record.set(view("PENDING", data, "maker", "maker"));
        RecordApprovals.View reopened = open(List.of("boss"));
        assertThat(reopened.snapshotVersion()).isEqualTo(2);
        assertThat(reopened.snapshotFields()).containsEntry("amount",
                "1400000");
    }

    @Test
    void expiryAndEscalationSweep() {
        binding = binding(new RecordApprovalPolicy("ANY", null, null,
                List.of(), "request_changes", null, 1, "EXPIRE",
                "expire", List.of("director"), true, true, false));
        service.open(actor("sync", "admin"), binding, record.get(),
                List.of("boss"), NOW.minusSeconds(3600));
        // Quá dueAt nhưng chưa quá expiresAt (mở lúc NOW, hết hạn +1h):
        // sweep tại NOW escalate một lần.
        List<RecordApprovals.SweepEvent> events = service.sweep(TENANT);
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.kind()).isEqualTo("ESCALATED");
            assertThat(event.notifyGroups()).contains("director");
        });
        assertThat(service.sweep(TENANT)).isEmpty();
        service.setClock(Clock.fixed(NOW.plusSeconds(2 * 3600),
                ZoneOffset.UTC));
        assertThatThrownBy(() -> service.decide(
                actor("boss", "manager"), "doc_approval", recordId,
                "approve", null, "exp1"))
                .extracting(e -> ((RecordStoreException) e)
                        .errorCode())
                .isEqualTo(ErrorCodes.APPROVAL_EXPIRED);
    }

    @Test
    void tenantIsolationFailClosed() {
        open(List.of("boss"));
        ActorContext otherTenant = new ActorContext("tenant-b",
                "boss", Set.of("manager"), ActorContext.Source.UI);
        assertThat(service.view(otherTenant, "doc_approval",
                recordId)).isEmpty();
        assertThatThrownBy(() -> service.decide(otherTenant,
                "doc_approval", recordId, "approve", null, "t1"))
                .isInstanceOf(RecordStoreException.class);
        assertThat(transitions).isEmpty();
    }

    @Test
    void snapshotMaskingEligibleApproverSeesDeclaredFields() {
        open(List.of("boss"));
        // Approver đủ điều kiện thấy trường snapshot đã khai dù
        // quyền đọc bản ghi bị masking — không duyệt mù.
        RecordApprovals.View approver = service.view(
                actor("boss", "manager", "masked"), "doc_approval",
                recordId).orElseThrow();
        assertThat(approver.snapshotFields())
                .containsEntry("amount", "1500000");
        // Người không phải approver: trường ẩn vắng mặt.
        RecordApprovals.View maker = service.view(
                actor("maker", "masked"), "doc_approval", recordId)
                .orElseThrow();
        assertThat(maker.snapshotFields())
                .containsOnlyKeys("code");
    }

    @Test
    void canonicalHashVectors() {
        assertThat(ApprovalSnapshotHasher.canonicalJson(
                Map.of("b", 1, "a", List.of("x", true))))
                .isEqualTo("{\"a\":[\"x\",true],\"b\":1}");
        assertThat(ApprovalSnapshotHasher.hash(Map.of("a", 1)))
                .isEqualTo(ApprovalSnapshotHasher.hash(
                        Map.of("a", 1.0)));
        assertThat(ApprovalSnapshotHasher.hash(Map.of("a", "1")))
                .isNotEqualTo(ApprovalSnapshotHasher.hash(
                        Map.of("a", 1)));
    }

    private final class FakeStore implements RecordStore {
        public Optional<com.example.spike.recordmodel.api
                .RecordTypeDefinition> definition(ActorContext a,
                                                  String typeKey) {
            return Optional.empty();
        }

        public RecordView create(ActorContext a,
                RecordCommands.CreateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        public RecordView update(ActorContext a,
                RecordCommands.UpdateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        public RecordView delete(ActorContext a,
                RecordCommands.DeleteRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        public RecordView restore(ActorContext a,
                RecordCommands.RestoreRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        public RecordView transition(ActorContext a,
                RecordCommands.TransitionRecordCommand c) {
            transitions.add(c.transitionName());
            String status = switch (c.transitionName()) {
                case "approve" -> "APPROVED";
                case "reject" -> "REJECTED";
                case "cancel" -> "CANCELLED";
                case "request_changes" -> "CHANGES_REQUESTED";
                case "expire" -> "EXPIRED";
                default -> record.get().status();
            };
            RecordView current = record.get();
            RecordView next = new RecordView(current.id(),
                    current.tenantId(), current.typeKey(),
                    current.typeVersion(), null, null,
                    current.businessKey(), null, status,
                    current.data(), current.rowVersion() + 1,
                    current.createdAt(), current.createdBy(), NOW,
                    a.userId(), null);
            record.set(next);
            return next;
        }

        public Optional<RecordView> get(ActorContext a, String typeKey,
                                        UUID id) {
            if (!TENANT.equals(a.tenantId())
                    || record.get() == null) {
                return Optional.empty();
            }
            if (a.groups().contains("masked")) {
                RecordView current = record.get();
                return Optional.of(new RecordView(current.id(),
                        current.tenantId(), current.typeKey(),
                        current.typeVersion(), null, null,
                        current.businessKey(), null, current.status(),
                        Map.of("code", "DOC-1"),
                        current.rowVersion(), current.createdAt(),
                        current.createdBy(), current.updatedAt(),
                        current.updatedBy(), null));
            }
            return Optional.of(record.get());
        }

        public Optional<RecordView> getForUpdate(ActorContext a,
                                                 String typeKey,
                                                 UUID id) {
            return get(a, typeKey, id);
        }

        public RecordPage query(ActorContext a, String typeKey,
                                RecordQuery q) {
            throw new UnsupportedOperationException();
        }

        public AggregateQuery.AggregateResult aggregate(
                ActorContext a, String typeKey, AggregateQuery q) {
            throw new UnsupportedOperationException();
        }

        public RecordPage children(ActorContext a, UUID parentId,
                                   String childField, RecordQuery q) {
            throw new UnsupportedOperationException();
        }

        public List<UUID> relations(ActorContext a, UUID fromId,
                                    String relationKey) {
            return List.of();
        }

        public void replaceRelations(ActorContext a, UUID fromId,
                                     String relationKey,
                                     List<UUID> toIds) {
        }

        public List<ChangeLogEntry> history(ActorContext a,
                                            UUID id, int limit) {
            return List.of();
        }
    }
}
