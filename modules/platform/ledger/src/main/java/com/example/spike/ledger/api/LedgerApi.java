package com.example.spike.ledger.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Hợp đồng sổ cái generic (P0 ledger, 2026-12-25): journal nhiều
 * chân cân bằng debit = credit theo từng currency, kỳ
 * open/closed/locked, dimension generic do người thiết kế khai,
 * append-only (sửa sai bằng reversal), idempotency theo khoá +
 * payload hash, số dư as-of suy từ dòng journal (không lưu số dư
 * sửa được), đối soát với số kỳ vọng từ hệ ngoài.
 *
 * <p>Business-blind: không tài khoản/thuế/chứng từ/chế độ kế toán
 * nào trong core; account/dimension/template là định nghĩa của
 * tenant. Tiền là {@link BigDecimal} ở Java, chuỗi ở JSON phía
 * client; không float ở bất kỳ tầng nào.
 */
public final class LedgerApi {

    private LedgerApi() {
    }

    /** Chủ thể tường minh; principal rỗng bị từ chối, không thành hệ thống. */
    public record Actor(String tenantId, String userId, Set<String> groups) {
        public Actor {
            if (tenantId == null || tenantId.isBlank()
                    || userId == null || userId.isBlank()) {
                throw new LedgerException(LedgerException.FORBIDDEN, 403,
                        "Thiếu danh tính người dùng hoặc tenant");
            }
            groups = groups == null ? Set.of() : Set.copyOf(groups);
        }
    }

    public enum Side { DEBIT, CREDIT }

    public enum PeriodStatus { OPEN, CLOSED, LOCKED }

    public enum JournalKind { NORMAL, REVERSAL, OPENING, ADJUSTMENT }

    public record BookCmd(String bookKey, String name) {
    }

    public record BookView(String bookKey, String name, long lastSeq,
                           String lastHash, Instant createdAt) {
    }

    public record AccountCmd(String accountKey, String name,
                             Side normalSide, boolean active) {
    }

    public record AccountView(String bookKey, String accountKey,
                              String name, Side normalSide,
                              boolean active) {
    }

    public record DimensionCmd(String dimensionKey, String name,
                               boolean requiredOnPost, boolean sensitive,
                               boolean active) {
    }

    public record DimensionView(String bookKey, String dimensionKey,
                                String name, boolean requiredOnPost,
                                boolean sensitive, boolean active) {
    }

    public record DimensionValueCmd(String dimensionKey, String valueKey,
                                    String name, boolean active) {
    }

    public record DimensionValueView(String bookKey, String dimensionKey,
                                     String valueKey, String name,
                                     boolean active) {
    }

    public record PeriodCmd(String periodKey, LocalDate startsOn,
                            LocalDate endsOn) {
    }

    public record PeriodView(String bookKey, String periodKey,
                             LocalDate startsOn, LocalDate endsOn,
                             PeriodStatus status, long version,
                             int reopenCount, String closedBy,
                             Instant closedAt, String lockedBy,
                             Instant lockedAt) {
    }

    /** Chuyển trạng thái kỳ; reopen/lock bắt buộc lý do. */
    public record PeriodTransitionCmd(PeriodStatus target, String reason,
                                      Long expectedVersion) {
    }

    public record PeriodEventView(String periodKey,
                                  PeriodStatus fromStatus,
                                  PeriodStatus toStatus, String actorId,
                                  String reason, Instant createdAt) {
    }

    public record JournalLineCmd(String accountKey, Side side,
                                 BigDecimal amount, String currency,
                                 Map<String, String> dimensions,
                                 String memo) {
        public JournalLineCmd {
            dimensions = dimensions == null ? Map.of()
                    : Map.copyOf(dimensions);
        }
    }

    /**
     * Ghi một journal. {@code effectiveDate} quyết định kỳ;
     * {@code postingDate} null = ngày ghi thực tế phía server.
     * Cùng idempotencyKey + cùng payload trả journal cũ; cùng khoá
     * khác payload là xung đột 409, không ghi trùng.
     */
    public record PostJournalCmd(String idempotencyKey,
                                 JournalKind kind,
                                 LocalDate effectiveDate,
                                 LocalDate postingDate,
                                 String sourceType, String sourceId,
                                 String memo, String reason,
                                 List<JournalLineCmd> lines) {
        public PostJournalCmd {
            kind = kind == null ? JournalKind.NORMAL : kind;
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    public record ReverseJournalCmd(String idempotencyKey,
                                    LocalDate effectiveDate,
                                    LocalDate postingDate,
                                    String reason) {
    }

    public record JournalLineView(int lineNo, String accountKey, Side side,
                                  BigDecimal amount, String currency,
                                  Map<String, String> dimensions,
                                  String memo) {
    }

    public record JournalView(UUID journalId, long seq, String bookKey,
                              JournalKind kind, UUID reversalOf,
                              UUID reversedBy, String periodKey,
                              LocalDate effectiveDate,
                              LocalDate postingDate, String sourceType,
                              String sourceId, String memo, String reason,
                              String templateKey, String actorId,
                              String idempotencyKey, String entryHash,
                              String prevHash, Instant createdAt,
                              List<JournalLineView> lines) {
    }

    /** Mẫu journal: chân cố định, số tiền cố định hoặc nhập khi ghi. */
    public record TemplateLineCmd(String accountKey, Side side,
                                  String currency, BigDecimal fixedAmount,
                                  boolean amountFromInput) {
    }

    public record TemplateCmd(String templateKey, String name,
                              boolean active,
                              List<TemplateLineCmd> lines,
                              List<String> requiredDimensionKeys) {
        public TemplateCmd {
            lines = lines == null ? List.of() : List.copyOf(lines);
            requiredDimensionKeys = requiredDimensionKeys == null
                    ? List.of() : List.copyOf(requiredDimensionKeys);
        }
    }

    public record TemplateView(String bookKey, String templateKey,
                               String name, boolean active,
                               List<TemplateLineCmd> lines,
                               List<String> requiredDimensionKeys) {
    }

    /** Ghi từ mẫu: element/action chỉ truyền số + dimension, không ghi số dư. */
    public record PostFromTemplateCmd(String idempotencyKey,
                                      BigDecimal amount,
                                      Map<String, String> dimensions,
                                      LocalDate effectiveDate,
                                      LocalDate postingDate,
                                      String sourceType, String sourceId,
                                      String memo) {
        public PostFromTemplateCmd {
            dimensions = dimensions == null ? Map.of()
                    : Map.copyOf(dimensions);
        }
    }

    public record BalanceRow(String accountKey, String currency,
                             BigDecimal debitTotal, BigDecimal creditTotal,
                             BigDecimal balance, Side normalSide) {
    }

    public record TrialBalanceView(String bookKey, LocalDate asOfDate,
                                   Long asOfSeq, List<BalanceRow> rows,
                                   Map<String, BigDecimal> netByCurrency,
                                   boolean balanced) {
    }

    public record ExpectedBalance(String accountKey, String currency,
                                  BigDecimal balance) {
    }

    public record ReconcileCmd(LocalDate asOfDate,
                               List<ExpectedBalance> expected) {
        public ReconcileCmd {
            expected = expected == null ? List.of()
                    : List.copyOf(expected);
        }
    }

    public record ReconciliationFinding(String accountKey, String currency,
                                        BigDecimal expected,
                                        BigDecimal actual, BigDecimal diff) {
    }

    public record ReconciliationRunView(UUID runId, String bookKey,
                                        LocalDate asOfDate, String status,
                                        int accountsChecked,
                                        List<ReconciliationFinding> findings,
                                        String actorId, Instant createdAt) {
    }

    public record ChainVerifyView(String bookKey, long journalsChecked,
                                  boolean valid, Long firstBrokenSeq) {
    }
}
