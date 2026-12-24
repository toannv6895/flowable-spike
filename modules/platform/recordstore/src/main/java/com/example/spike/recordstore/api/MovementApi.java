package com.example.spike.recordstore.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hợp đồng GĐ3: biến động chỉ-ghi-thêm, đảo ngược, đối soát số dư
 * với tổng delta, giải thích rollup. Mọi decimal là
 * {@link BigDecimal} ở tầng Java và chuỗi ở JSON; không float ở
 * bất kỳ tầng nào. Cơ chế generic: không khái niệm miền nghiệp vụ
 * nào trong core — loại/trường do người thiết kế khai.
 */
public final class MovementApi {

    private MovementApi() {
    }

    public enum Kind { NORMAL, REVERSAL, OPENING, ADJUSTMENT }

    /**
     * Một biến động trên một trường của một đích. Đa đích/đa trường
     * nguyên tử = nhiều lệnh trong một lần
     * {@link RecordStore#appendMovements}: tiền-khoá mọi đích theo
     * thứ tự chuẩn hoá, guard chạy tuần tự theo thứ tự lệnh, một
     * lệnh hỏng rollback toàn bộ.
     */
    public record AppendCommand(String targetTypeKey, UUID targetId,
                                String fieldKey, BigDecimal delta,
                                Kind kind, UUID sourceRecordId,
                                String sourceTypeKey, String actionKey,
                                Integer actionVersion, Integer stepIndex,
                                Integer stepOrdinal, String reason,
                                boolean guardOverride,
                                Instant effectiveAt) {

        public static AppendCommand normal(String targetTypeKey,
                                           UUID targetId, String fieldKey,
                                           BigDecimal delta,
                                           UUID sourceRecordId,
                                           String sourceTypeKey) {
            return new AppendCommand(targetTypeKey, targetId, fieldKey,
                    delta, Kind.NORMAL, sourceRecordId, sourceTypeKey,
                    null, null, null, null, null, false, null);
        }

        public AppendCommand withStep(String action, Integer version,
                                      int step, int ordinal,
                                      String reasonText,
                                      boolean override) {
            return new AppendCommand(targetTypeKey, targetId, fieldKey,
                    delta, kind, sourceRecordId, sourceTypeKey, action,
                    version, step, ordinal, reasonText, override,
                    effectiveAt);
        }
    }

    /** Kết quả một biến động đã ghi (before/after dưới khoá). */
    public record MovementResult(UUID movementId, long seq,
                                 String targetTypeKey, UUID targetId,
                                 String fieldKey, BigDecimal delta,
                                 BigDecimal balanceBefore,
                                 BigDecimal balanceAfter, Kind kind,
                                 UUID reversalOf) {
    }

    /** Một dòng lịch sử biến động của một đích/trường. */
    public record MovementEntry(UUID movementId, long seq, String fieldKey,
                                BigDecimal delta, BigDecimal balanceBefore,
                                BigDecimal balanceAfter, Kind kind,
                                UUID sourceRecordId, String sourceTypeKey,
                                String actionKey, String actorId,
                                String reason, boolean guardOverride,
                                UUID reversalOf, UUID reversedBy,
                                Instant effectiveAt, Instant createdAt) {
    }

    /** Đảo mọi biến động NORMAL chưa đảo của một chứng từ nguồn. */
    public record ReverseCommand(UUID sourceRecordId, boolean allowEmpty,
                                 String reason, boolean guardOverride,
                                 String actionKey, Integer actionVersion,
                                 Integer stepIndex) {
    }

    public enum ScopeKind { MOVEMENT, ROLLUP }

    /**
     * Một lệch đối soát. {@code expected} là giá trị từ nguồn sự
     * thật (tổng delta / tính lại từ nguồn), {@code actual} là vật
     * chất hoá đang lưu; ngưỡng lệch biến động = 0 (decimal chính
     * xác, lệch bất kỳ là sự cố, không tự sửa im lặng).
     */
    public record Finding(UUID findingId, UUID runId, String checkKind,
                          UUID targetRecordId, String fieldKey,
                          BigDecimal expected, BigDecimal actual,
                          BigDecimal diff, String detail,
                          String resolution, String resolvedBy,
                          Instant resolvedAt, Instant createdAt) {
    }

    /** Kết quả một lần đối soát một (loại, trường). */
    public record ReconciliationRun(UUID runId, ScopeKind scopeKind,
                                    String typeKey, String fieldKey,
                                    String status, Long watermarkSeq,
                                    long targetsChecked,
                                    List<Finding> findings,
                                    Instant startedAt, Instant finishedAt) {
        public List<Finding> safeFindings() {
            return findings == null ? List.of() : findings;
        }
    }

    /** Cách sửa lệch biến động do người vận hành chọn, có audit. */
    public enum RepairResolution {
        /** Tin biến động: đặt lại state/gương = tổng delta. */
        TRUST_MOVEMENTS,
        /** Tin số dư: ghi ADJUSTMENT để tổng khớp số dư. */
        TRUST_BALANCE
    }

    /** Một bản ghi nguồn đang đóng góp vào rollup ("số này từ đâu"). */
    public record RollupSource(UUID sourceRecordId, String sourceTypeKey,
                               BigDecimal contribution, boolean included) {
    }

    /** Giải thích rollup: giá trị hiện tại + nguồn đóng góp. */
    public record RollupExplanation(String fieldKey, BigDecimal value,
                                    BigDecimal auxSum, long auxCount,
                                    List<RollupSource> sources,
                                    long sourcesHidden) {
    }

    /** Số dư vật chất hoá + tổng delta để đối chiếu nhanh. */
    public record BalanceView(String fieldKey, BigDecimal balance,
                              BigDecimal movementSum, BigDecimal mirror,
                              Long lastMovementSeq) {
    }

    /** Tạo-hoặc-lấy đích theo business_key (đích biến động theo khoá). */
    public record CreateOrGetCommand(String typeKey, String businessKey,
                                     Map<String, Object> createFields) {
    }
}
