package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Lõi duyệt generic: snapshot nội dung bất biến + hash, quorum,
 * SoD maker-checker/conflict, uỷ quyền có thời hạn/phạm vi,
 * hết hạn/escalation, approve/reject/request-changes/cancel,
 * idempotency + khoá hàng chống race, audit mọi quyết định.
 *
 * <p>Bề mặt Work là adapter (việc Flowable + thông báo); lõi này
 * không biết Work. Hiệu ứng cuối chạy qua {@link RecordStore} /
 * {@link RecordApprovalActions} bằng danh tính người quyết định
 * cuối, cùng transaction với vote cuối khi caller có transaction.
 */
public interface RecordApprovals {

    /** Một phiếu đã ghi trên snapshot hiện tại. */
    record Vote(String seatUser, String voterUser, String onBehalfOf,
                String decision, String note, Instant votedAt) {
    }

    /**
     * Góc nhìn yêu cầu duyệt cho một actor: nội dung snapshot đã lọc
     * theo quyền đọc trường của actor (trường ẩn vắng mặt), tiến độ
     * quorum, phiếu đã ghi, và quyền quyết định của chính actor.
     */
    record View(String requestId, String bindingKey, String typeKey,
                String recordId, String state, String outcome,
                int snapshotVersion, String snapshotHash,
                boolean snapshotStale, Map<String, Object> snapshotFields,
                String makerId, String submitterId,
                List<String> approvers, String quorumMode,
                int quorumRequired, int approvals, List<Vote> votes,
                Instant dueAt, Instant expiresAt, Instant escalatedAt,
                Instant openedAt, boolean canDecide, String decideBlocker,
                boolean canCancel) {
    }

    /** Kết quả một quyết định; {@code finalOutcome} null khi còn chờ quorum. */
    record DecideResult(String requestId, String decision,
                        String state, String finalOutcome,
                        int approvals, int quorumRequired,
                        boolean replayed, String recordStatus) {
    }

    /** Uỷ quyền duyệt có thời hạn, phạm vi tuỳ chọn theo binding. */
    record Delegation(String id, String delegator, String delegate,
                      String bindingKey, Instant validFrom,
                      Instant validTo, String reason,
                      Instant revokedAt, Instant createdAt) {
    }

    /** Sự kiện vòng quét hết hạn/escalation cho adapter thông báo. */
    record SweepEvent(String kind, String bindingKey, String recordId,
                      String requestId, List<String> notifyUsers,
                      List<String> notifyGroups) {
    }

    /**
     * Mở (hoặc trả lại) yêu cầu duyệt cho bản ghi đang chờ: đóng băng
     * snapshot + danh sách người duyệt. Idempotent theo yêu cầu đang
     * mở của (binding, record); bản ghi gửi lại sau request-changes/
     * hết hạn mở snapshot version mới.
     */
    View open(ActorContext systemActor, RecordApprovalBinding binding,
              RecordView record, List<String> approvers, Instant dueAt);

    /** Yêu cầu mới nhất của (binding, record) theo góc nhìn actor. */
    Optional<View> view(ActorContext actor, String bindingKey,
                        UUID recordId);

    /**
     * Ghi một quyết định: {@code approve|reject|request-changes|cancel}.
     * Kiểm snapshot còn khớp bản ghi, SoD, eligibility (seat/uỷ quyền/
     * nhóm), quorum, hết hạn, idempotency — fail-closed kèm audit deny.
     */
    DecideResult decide(ActorContext actor, String bindingKey,
                        UUID recordId, String decision, String note,
                        String idempotencyKey);

    /** Đóng yêu cầu đang mở khi bản ghi rời trạng thái chờ ngoài lõi. */
    void closeExternal(String tenantId, String bindingKey,
                       UUID recordId, String outcome, String actorId);

    /** Quét escalation/hết hạn của tenant; adapter gửi thông báo. */
    List<SweepEvent> sweep(String tenantId);

    List<Delegation> delegations(ActorContext actor);

    Delegation createDelegation(ActorContext actor, String delegator,
                                String delegate, String bindingKey,
                                Instant validFrom, Instant validTo,
                                String reason);

    Delegation revokeDelegation(ActorContext actor, String delegationId);
}
