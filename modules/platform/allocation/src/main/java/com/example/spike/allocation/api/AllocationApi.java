package com.example.spike.allocation.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hợp đồng Allocation/Reservation/Matching generic (ADR-0014,
 * lát dọc 1 giữ/xuất/đối chiếu 2026-12-25).
 * Business-blind: pool/demand/chứng từ chỉ là khoá + tham chiếu do
 * người thiết kế khai; không khái niệm miền nghiệp vụ nào ở đây.
 * Thứ tự chọn pool (FIFO/FEFO ở template) là {@code sortAt} generic
 * do người thiết kế gán cho pool — core chỉ sắp tăng dần.
 * Mọi số lượng là {@link BigDecimal}, không float ở bất kỳ tầng nào.
 */
public final class AllocationApi {

    private AllocationApi() {
    }

    public enum ReservationStatus {
        WAITLISTED, HELD, PARTIAL, CONSUMED, RELEASED, EXPIRED
    }

    public enum MatchStatus { OPEN, PARTIAL, MATCHED, VARIANCE }

    /**
     * Pool sức chứa generic. available = capacity - held - consumed.
     * {@code sortAt} là mốc sắp xếp chọn nguồn (template gán ngày
     * nhập cho FIFO, ngày hết hạn cho FEFO); null = xếp cuối.
     */
    public record PoolView(String poolKey, String label, String unit,
                           BigDecimal capacity, BigDecimal held,
                           BigDecimal consumed, BigDecimal available,
                           boolean allowPartial, boolean waitlistEnabled,
                           String status, long version,
                           Instant createdAt, Instant updatedAt,
                           Instant sortAt) {
    }

    public record CreatePool(String poolKey, String label, String unit,
                             BigDecimal capacity, boolean allowPartial,
                             boolean waitlistEnabled, Instant sortAt) {

        public CreatePool(String poolKey, String label, String unit,
                          BigDecimal capacity, boolean allowPartial,
                          boolean waitlistEnabled) {
            this(poolKey, label, unit, capacity, allowPartial,
                    waitlistEnabled, null);
        }
    }

    public record ReservationView(UUID id, String poolKey,
                                  String demandTypeKey,
                                  UUID demandRecordId, String demandRef,
                                  BigDecimal requested, BigDecimal held,
                                  BigDecimal consumed,
                                  BigDecimal released,
                                  ReservationStatus status, int priority,
                                  Instant expiresAt, String ownerId,
                                  String ownerGroup, boolean masked,
                                  Instant createdAt, Instant updatedAt) {
    }

    public record ReserveCommand(String poolKey, String demandTypeKey,
                                 UUID demandRecordId, String demandRef,
                                 BigDecimal amount, Integer priority,
                                 Instant expiresAt, String ownerGroup) {
    }

    /** Một pool ứng viên khi giữ xuyên pool; sortAt null = lấy của pool. */
    public record PoolCandidate(String poolKey, Instant sortAt) {
    }

    /**
     * Giữ xuyên nhiều pool theo thứ tự sortAt tăng dần (tie poolKey):
     * khoá mọi pool theo thứ tự poolKey chuẩn hoá chống deadlock,
     * cấp phát theo thứ tự chiến lược. {@code allowPartial} false =
     * đủ toàn bộ mới giữ, thiếu là lỗi và không giữ gì.
     */
    public record ReserveAcrossCommand(List<PoolCandidate> pools,
                                       String demandTypeKey,
                                       UUID demandRecordId,
                                       String demandRef,
                                       BigDecimal amount,
                                       Integer priority,
                                       Instant expiresAt,
                                       String ownerGroup,
                                       boolean allowPartial) {
    }

    /** Kết quả giữ xuyên pool: từng dòng giữ + phần thiếu tường minh. */
    public record ReserveAcrossResult(UUID batchId,
                                      List<ReservationView> reservations,
                                      BigDecimal requested,
                                      BigDecimal granted,
                                      BigDecimal shortfall) {
    }

    /** amount null = toàn bộ phần đang giữ. */
    public record AmountCommand(BigDecimal amount, String reason) {
    }

    /**
     * Gắn biến động khi tiêu thụ giữ chỗ: delta phải có trị tuyệt đối
     * bằng lượng tiêu thụ (xuất = delta âm, nhập = delta dương do
     * template quyết). Biến động ghi cùng giao dịch với consume —
     * guard biến động hỏng thì giữ chỗ không đổi.
     */
    public record MovementBinding(String targetTypeKey, UUID targetId,
                                  String fieldKey, BigDecimal delta,
                                  UUID sourceRecordId,
                                  String sourceTypeKey) {
    }

    public record ConsumeWithMovementCommand(BigDecimal amount,
                                             String reason,
                                             MovementBinding movement) {
    }

    public record MatchDocumentView(String docKey, String typeKey,
                                    UUID recordId, String ref,
                                    String side, String groupKey,
                                    BigDecimal total, BigDecimal matched,
                                    BigDecimal remaining,
                                    MatchStatus status, String ownerId,
                                    String ownerGroup, boolean masked,
                                    Instant createdAt, Instant updatedAt,
                                    BigDecimal quantity,
                                    BigDecimal unitPrice) {
    }

    /**
     * Chứng từ cấn trừ: {@code total} là tổng tiền/lượng cấn trừ,
     * {@code quantity}/{@code unitPrice} tuỳ chọn để tách lệch lượng
     * khỏi lệch giá (đối chiếu 3 chiều ở template khai cả hai).
     */
    public record CreateMatchDocument(String docKey, String typeKey,
                                      UUID recordId, String ref,
                                      String side, String groupKey,
                                      BigDecimal total,
                                      String ownerGroup,
                                      BigDecimal quantity,
                                      BigDecimal unitPrice) {

        public CreateMatchDocument(String docKey, String typeKey,
                                   UUID recordId, String ref,
                                   String side, String groupKey,
                                   BigDecimal total, String ownerGroup) {
            this(docKey, typeKey, recordId, ref, side, groupKey, total,
                    ownerGroup, null, null);
        }
    }

    public record MatchLinkView(UUID id, String groupKey,
                                String leftDocKey, String rightDocKey,
                                BigDecimal amount, String status,
                                String reason, String createdBy,
                                Instant createdAt, Instant reversedAt) {
    }

    public record CreateMatchLink(String groupKey, String leftDocKey,
                                  String rightDocKey, BigDecimal amount) {
    }

    /**
     * Nhóm cấn trừ nhiều chiều (vd 3-way): tổng theo từng side,
     * variance = max-min tổng side (tiền), quantityVariance tương tự
     * theo lượng, priceSpread = chênh đơn giá lớn nhất trong nhóm.
     * Trạng thái suy từ remaining + variance so với tolerance.
     */
    public record MatchGroupView(String groupKey,
                                 List<MatchDocumentView> documents,
                                 List<MatchLinkView> links,
                                 Map<String, BigDecimal> sideTotals,
                                 BigDecimal variance,
                                 MatchStatus status,
                                 Map<String, BigDecimal> sideQuantities,
                                 BigDecimal quantityVariance,
                                 BigDecimal priceSpread) {
    }

    /** Một dòng ledger append-only truy vết nguồn-đích. */
    public record EventView(long seq, String entityKind, String entityId,
                            String action, BigDecimal amount,
                            String fromRef, String toRef, String actorId,
                            String reason, Instant createdAt) {
    }

    public record SweepResult(int expired, int promoted) {
    }
}
