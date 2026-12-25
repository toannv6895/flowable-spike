package com.example.spike.allocation.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hợp đồng Allocation/Reservation/Matching generic (ADR-0014).
 * Business-blind: pool/demand/chứng từ chỉ là khoá + tham chiếu do
 * người thiết kế khai; không khái niệm miền nghiệp vụ nào ở đây.
 * Mọi số lượng là {@link BigDecimal}, không float ở bất kỳ tầng nào.
 */
public final class AllocationApi {

    private AllocationApi() {
    }

    public enum ReservationStatus {
        WAITLISTED, HELD, PARTIAL, CONSUMED, RELEASED, EXPIRED
    }

    public enum MatchStatus { OPEN, PARTIAL, MATCHED, VARIANCE }

    /** Pool sức chứa generic. available = capacity - held - consumed. */
    public record PoolView(String poolKey, String label, String unit,
                           BigDecimal capacity, BigDecimal held,
                           BigDecimal consumed, BigDecimal available,
                           boolean allowPartial, boolean waitlistEnabled,
                           String status, long version,
                           Instant createdAt, Instant updatedAt) {
    }

    public record CreatePool(String poolKey, String label, String unit,
                             BigDecimal capacity, boolean allowPartial,
                             boolean waitlistEnabled) {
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

    /** amount null = toàn bộ phần đang giữ. */
    public record AmountCommand(BigDecimal amount, String reason) {
    }

    public record MatchDocumentView(String docKey, String typeKey,
                                    UUID recordId, String ref,
                                    String side, String groupKey,
                                    BigDecimal total, BigDecimal matched,
                                    BigDecimal remaining,
                                    MatchStatus status, String ownerId,
                                    String ownerGroup, boolean masked,
                                    Instant createdAt, Instant updatedAt) {
    }

    public record CreateMatchDocument(String docKey, String typeKey,
                                      UUID recordId, String ref,
                                      String side, String groupKey,
                                      BigDecimal total,
                                      String ownerGroup) {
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
     * variance = max-min tổng side, trạng thái suy từ remaining +
     * variance so với tolerance.
     */
    public record MatchGroupView(String groupKey,
                                 List<MatchDocumentView> documents,
                                 List<MatchLinkView> links,
                                 Map<String, BigDecimal> sideTotals,
                                 BigDecimal variance,
                                 MatchStatus status) {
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
