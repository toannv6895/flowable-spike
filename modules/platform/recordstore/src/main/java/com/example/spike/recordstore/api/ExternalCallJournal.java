package com.example.spike.recordstore.api;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Journal gọi ngoài GĐ4 lát D: ý định PREPARED ghi cùng giao
 * dịch nghiệp vụ, gửi sau commit qua CAS một người thắng (F4),
 * kết quả không rõ vào UNKNOWN không retry mù (F5), đối soát
 * đóng hai chiều (F6), thân yêu cầu đóng băng mã hoá (F7),
 * replay trực tiếp cấm (F3), audit mọi chuyển trạng thái.
 * Mọi truy vấn mang tenant; id ngoài tenant = NOT_FOUND thống
 * nhất, không rò tồn tại (F12). Đồng hồ lease/backoff là đồng
 * hồ DB (F17).
 */
public interface ExternalCallJournal {

    /**
     * Ghi ý định. Tham gia giao dịch Spring đang mở của caller
     * (ý định nguyên tử với thay đổi nghiệp vụ — rollback là
     * không journal); không có giao dịch thì tự mở. Trùng
     * (tenant, đích, idempotency key) cùng hash/khoá nghiệp vụ/
     * operation trả journal cũ {@code created=false} (replay
     * prepare an toàn); trùng khoá khác hash là xung đột cấu
     * hình, chặn trước khi gửi.
     */
    PrepareResult prepare(ExternalCallPrepareCommand command);

    record PrepareResult(ExternalCallView view, boolean created) {
    }

    Optional<ExternalCallView> find(String tenantId, UUID journalId);

    /** Như {@link #find} nhưng ném NOT_FOUND thống nhất. */
    ExternalCallView get(String tenantId, UUID journalId);

    List<ExternalCallView> listByStatus(String tenantId,
            Set<ExternalCallStatus> statuses, String destinationKey,
            int limit, int offset);

    long countByStatus(String tenantId,
            Set<ExternalCallStatus> statuses, String destinationKey);

    List<ExternalCallAuditEntry> auditTrail(String tenantId,
            UUID journalId);

    /**
     * Gửi một journal PREPARED đã tới hạn: kiểm hash thân đóng
     * băng, CAS PREPARED→SENT (một người thắng, attempts tăng
     * tại claim) commit trước khi chạm mạng, rồi gọi transport
     * ngoài giao dịch và ghi kết quả bằng CAS theo chủ claim.
     * Thua CAS/chưa tới hạn/không PREPARED = NOT_CLAIMED, không
     * gửi. UNKNOWN không bao giờ được dispatch (không retry mù).
     */
    DispatchResult dispatch(String tenantId, UUID journalId,
                            String workerId);

    enum DispatchResult {
        CONFIRMED, ACCEPTED_PENDING, UNKNOWN, FAILED_FINAL,
        NOT_SENT_RESCHEDULED, NOT_CLAIMED, HASH_MISMATCH_FAILED
    }

    /** Quét PREPARED tới hạn, dispatch từng hàng. Trả số đã claim gửi. */
    int dispatchDue(String workerId, int batch);

    /**
     * SENT quá hạn không kết quả (relay chết giữa gọi) →
     * UNKNOWN theo tuổi, audit từng hàng. Trả số hàng đã chuyển.
     */
    int sweepStaleSent(String workerId, Duration staleAfter,
                       int batch);

    /**
     * Đối soát một UNKNOWN qua tra cứu phía đích. Có bản ghi
     * khớp → RECONCILED; khẳng định chưa nhận → chỉ gửi lại
     * khi đích ép idempotency hoặc đã qua cửa sổ trễ khai báo
     * + tra cứu lại vẫn không có (F6), cùng idempotency key và
     * thân đóng băng; còn lại giữ UNKNOWN + backoff. Đích khai
     * không đối soát được → UNKNOWN_NOT_RECONCILABLE.
     */
    ReconcileResult reconcile(String tenantId, UUID journalId,
                              String actorId);

    enum ReconcileResult {
        RECONCILED_CONFIRMED, RESENT_CONFIRMED, RESENT_ACCEPTED,
        RESENT_UNKNOWN, RESENT_FAILED_FINAL,
        RESENT_NOT_SENT_RESCHEDULED, STILL_UNKNOWN_NOT_FOUND_WAITING,
        STILL_UNKNOWN_LOOKUP_ERROR, STILL_UNKNOWN_HASH_MISMATCH,
        NOT_UNKNOWN, NOT_CLAIMED
    }

    /** Quét UNKNOWN tới hạn đối soát. Trả số hàng đã thử đối soát. */
    int reconcileDue(String workerId, int batch);

    enum ManualResolution {
        MANUAL_CONFIRMED("manual_confirmed"),
        MANUAL_REVERSED("manual_reversed"),
        ABANDONED("abandoned");

        private final String dbValue;

        ManualResolution(String dbValue) {
            this.dbValue = dbValue;
        }

        public String dbValue() {
            return dbValue;
        }
    }

    /**
     * Đóng UNKNOWN bằng quyết định người vận hành, lý do bắt
     * buộc, CAS trạng thái+version: hai người cùng đóng, một
     * thắng, một nhận STATE_CONFLICT (T-JRN-05). Phát sự kiện
     * kết quả qua sink như mọi đường đóng (F16).
     */
    ExternalCallView resolveManually(String tenantId, UUID journalId,
            String actorId, ManualResolution resolution,
            String reason);

    /**
     * Replay trực tiếp bị cấm cho gọi ngoài (F3): journal đã
     * CONFIRMED/SENT/UNKNOWN replay là gửi lại hiệu ứng. Đường
     * duy nhất là dispatch (PREPARED), đối soát/gửi lại có chứng
     * minh chưa nhận, hoặc đóng tay. Luôn ném REPLAY_FORBIDDEN
     * sau khi kiểm tenant/tồn tại (404 trước, F12).
     */
    void replay(String tenantId, UUID journalId, String actorId);

    /**
     * Dọn thân yêu cầu đã hết TTL của journal đã kết thúc.
     * Không bao giờ dọn thân của journal chưa kết thúc (còn cần
     * gửi lại/đối soát). Trả số thân đã dọn.
     */
    int purgeExpiredBodies(int batch);
}
