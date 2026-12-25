package com.example.spike.ledger.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Hợp đồng sổ cái generic (P0 ledger, 2026-12-25; lát dọc đóng
 * kỳ cùng ngày): journal nhiều chân cân bằng debit = credit theo
 * functional currency của sách (chân ngoại tệ mang tỷ giá, số quy
 * đổi là căn cứ cân bằng), kỳ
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

    public enum JournalKind { NORMAL, REVERSAL, OPENING, ADJUSTMENT, CLOSING }

    /**
     * Tạo sách; {@code functionalCurrency} null = VND (mặc định của
     * template Việt Nam, sách khai tường minh thì dùng mã đó).
     * Functional currency cố định từ lúc tạo sách, không đổi sau
     * khi đã có journal.
     */
    public record BookCmd(String bookKey, String name,
                          String functionalCurrency) {
        public BookCmd(String bookKey, String name) {
            this(bookKey, name, null);
        }
    }

    public record BookView(String bookKey, String name,
                           String functionalCurrency, long lastSeq,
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

    /**
     * Một chân journal. {@code exchangeRate} bắt buộc khi
     * {@code currency} khác functional currency của sách (số
     * functional = amount × rate, làm tròn HALF_UP 2 thập phân);
     * chân functional currency rate phải null hoặc 1.
     */
    public record JournalLineCmd(String accountKey, Side side,
                                 BigDecimal amount, String currency,
                                 Map<String, String> dimensions,
                                 String memo, BigDecimal exchangeRate) {
        public JournalLineCmd {
            dimensions = dimensions == null ? Map.of()
                    : Map.copyOf(dimensions);
        }

        public JournalLineCmd(String accountKey, Side side,
                              BigDecimal amount, String currency,
                              Map<String, String> dimensions, String memo) {
            this(accountKey, side, amount, currency, dimensions, memo,
                    null);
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
                                  String memo, BigDecimal exchangeRate,
                                  BigDecimal functionalAmount) {
        public JournalLineView(int lineNo, String accountKey, Side side,
                               BigDecimal amount, String currency,
                               Map<String, String> dimensions, String memo) {
            this(lineNo, accountKey, side, amount, currency, dimensions,
                    memo, null, amount);
        }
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
                                  boolean amountFromInput,
                                  BigDecimal exchangeRate) {
        public TemplateLineCmd(String accountKey, Side side, String currency,
                               BigDecimal fixedAmount,
                               boolean amountFromInput) {
            this(accountKey, side, currency, fixedAmount, amountFromInput,
                    null);
        }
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
                             BigDecimal balance, Side normalSide,
                             BigDecimal functionalDebitTotal,
                             BigDecimal functionalCreditTotal,
                             BigDecimal functionalBalance) {
    }

    /**
     * Cân đối phát sinh: {@code balanced} theo functional currency
     * (tổng debit functional = tổng credit functional);
     * {@code netByCurrency} giữ số gốc từng currency để đối soát.
     */
    public record TrialBalanceView(String bookKey, LocalDate asOfDate,
                                   Long asOfSeq, List<BalanceRow> rows,
                                   Map<String, BigDecimal> netByCurrency,
                                   boolean balanced,
                                   String functionalCurrency,
                                   BigDecimal functionalDebitTotal,
                                   BigDecimal functionalCreditTotal) {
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

    // --- đóng kỳ (lát dọc 3) ---

    /**
     * Luật kết chuyển generic do template khai: số dư functional
     * của {@code sourceAccountKey} trong kỳ được kết chuyển sang
     * {@code clearingAccountKey}; {@code dimensionKey} khác null
     * thì kết chuyển riêng theo từng giá trị dimension (chân kết
     * chuyển mang dimension đó), null thì theo tổng tài khoản.
     */
    public record ClosingRule(String sourceAccountKey,
                              String clearingAccountKey,
                              String dimensionKey) {
    }

    /**
     * Lập lịch một lần đóng kỳ. {@code runKey} là khoá idempotency:
     * lập lịch lại cùng khoá + cùng payload trả run cũ, khác payload
     * là xung đột 409. {@code scheduledFor} null = chạy tay khi gọi
     * execute; có giá trị thì execute-due chạy khi tới hạn.
     */
    public record CloseRunCmd(String runKey, String periodKey,
                              Instant scheduledFor, boolean lockAfterClose,
                              List<ClosingRule> rules) {
        public CloseRunCmd {
            rules = rules == null ? List.of() : List.copyOf(rules);
        }
    }

    public enum CloseRunStatus { SCHEDULED, COMPLETED, FAILED, CANCELLED }

    /**
     * Một lần đóng kỳ: SCHEDULED → COMPLETED (kèm journal kết
     * chuyển nếu có số dư) hoặc FAILED kèm findings, kỳ giữ nguyên
     * OPEN và không journal nào được ghi (fail-closed).
     */
    public record CloseRunView(String bookKey, String runKey,
                               String periodKey, Instant scheduledFor,
                               boolean lockAfterClose,
                               List<ClosingRule> rules,
                               CloseRunStatus status,
                               List<String> findings,
                               UUID closingJournalId, String createdBy,
                               Instant createdAt, String executedBy,
                               Instant executedAt) {
        public CloseRunView {
            rules = rules == null ? List.of() : List.copyOf(rules);
            findings = findings == null ? List.of()
                    : List.copyOf(findings);
        }
    }

    /** Một dòng báo cáo dimension; valueKey null = chân chưa gắn. */
    public record DimensionReportRow(String valueKey, String valueName,
                                     BigDecimal debitTotal,
                                     BigDecimal creditTotal,
                                     BigDecimal balance, long lineCount) {
    }

    /**
     * Báo cáo theo dimension (functional currency): tổng các dòng
     * phải khớp tổng cân đối phát sinh cùng phạm vi;
     * {@code reconciled} false là lỗi dữ liệu, không giấu.
     */
    public record DimensionReportView(String bookKey, String dimensionKey,
                                      String functionalCurrency,
                                      LocalDate asOfDate, String periodKey,
                                      List<DimensionReportRow> rows,
                                      BigDecimal totalDebit,
                                      BigDecimal totalCredit,
                                      BigDecimal trialDebit,
                                      BigDecimal trialCredit,
                                      boolean reconciled) {
    }

    /** Chạy các lần đóng kỳ tới hạn; now null = giờ server. */
    public record ExecuteDueCmd(Instant now) {
    }

    /** Áp gói template vào sách (tạo sách nếu chưa có). */
    public record TemplatePackApplyCmd(String bookKey, String bookName) {
    }

    /**
     * Kết quả áp gói: định nghĩa đã có bị bỏ qua (không ghi đè),
     * áp lại cùng gói là idempotent.
     */
    public record TemplatePackView(String packKey, String bookKey,
                                   String functionalCurrency,
                                   int accountsCreated, int accountsSkipped,
                                   int dimensionsCreated,
                                   int dimensionsSkipped,
                                   List<ClosingRule> closingRules) {
    }
}
