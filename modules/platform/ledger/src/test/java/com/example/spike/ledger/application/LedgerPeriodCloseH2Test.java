package com.example.spike.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.ledger.api.LedgerApi.AccountCmd;
import com.example.spike.ledger.api.LedgerApi.Actor;
import com.example.spike.ledger.api.LedgerApi.BookCmd;
import com.example.spike.ledger.api.LedgerApi.CloseRunCmd;
import com.example.spike.ledger.api.LedgerApi.CloseRunStatus;
import com.example.spike.ledger.api.LedgerApi.ClosingRule;
import com.example.spike.ledger.api.LedgerApi.DimensionCmd;
import com.example.spike.ledger.api.LedgerApi.DimensionValueCmd;
import com.example.spike.ledger.api.LedgerApi.JournalKind;
import com.example.spike.ledger.api.LedgerApi.JournalLineCmd;
import com.example.spike.ledger.api.LedgerApi.JournalView;
import com.example.spike.ledger.api.LedgerApi.PeriodCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodStatus;
import com.example.spike.ledger.api.LedgerApi.PeriodTransitionCmd;
import com.example.spike.ledger.api.LedgerApi.PostJournalCmd;
import com.example.spike.ledger.api.LedgerApi.ReverseJournalCmd;
import com.example.spike.ledger.api.LedgerApi.Side;
import com.example.spike.ledger.api.LedgerApi.TemplatePackApplyCmd;
import com.example.spike.ledger.api.LedgerException;
import com.example.spike.ledger.infrastructure.JdbcLedgerRepository;
import com.example.spike.ledger.infrastructure.LedgerSchemaInitializer;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;

/**
 * Lát dọc đóng kỳ trên H2 thật: cân bằng functional currency,
 * báo cáo dimension khớp tổng, lập lịch đóng kỳ idempotent,
 * khoá kỳ fail-closed, đảo journal kết chuyển sang kỳ mở,
 * gói template TT133/TT99.
 */
class LedgerPeriodCloseH2Test {

    private static final String BOOK = "gl";
    private static final LocalDate DEC = LocalDate.of(2026, 12, 10);

    private LedgerApplicationService service;
    private TransactionTemplate tx;
    private Actor admin;
    private Actor viewer;
    private int auditCount;

    @BeforeEach
    void setUp() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:ledger-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        ds.setUser("sa");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        LedgerSchemaInitializer.createAll(jdbc);
        tx = new TransactionTemplate(
                new DataSourceTransactionManager(ds));
        RbacAccess rbac = new RbacAccess() {
            @Override
            public List<RbacModels.PermissionDef> permissions() {
                return List.of();
            }

            @Override
            public RbacModels.Decision decide(String tenantId, String userId,
                                              Set<String> groups,
                                              String permission,
                                              List<RbacModels.Scope> path) {
                // viewer bị deny tường minh journal:create; còn lại
                // không grant (operator legacy quyết định).
                if ("viewer".equals(userId)
                        && LedgerPermissions.JOURNAL_CREATE
                                .equals(permission)) {
                    return new RbacModels.Decision(false, permission,
                            "deny", "r", permission,
                            RbacModels.EFFECT_DENY, null, 0, List.of());
                }
                return new RbacModels.Decision(false, permission,
                        "no-grant", null, null, null, null, 0, List.of());
            }

            @Override
            public RbacModels.ShadowResult shadowCompare(
                    String tenantId, String userId, Set<String> groups,
                    String permission, List<RbacModels.Scope> path,
                    boolean legacyAllowed) {
                return null;
            }

            @Override
            public void recordDecision(String tenantId, String userId,
                                       String permission,
                                       boolean legacyAllowed,
                                       boolean rbacAllowed, String reason) {
            }
        };
        AuditTrail audit = new AuditTrail() {
            @Override
            public Long record(AuditEvent event) {
                auditCount++;
                return (long) auditCount;
            }

            @Override
            public Long record(String tenant, String category, String action,
                               String actor, String resourceType,
                               String resourceId, String outcome,
                               String detail) {
                auditCount++;
                return (long) auditCount;
            }

            @Override
            public Long recordScoped(ScopedAudit audit) {
                return 1L;
            }

            @Override
            public Long recordScoped(ScopedAuditBuilder builder) {
                return 1L;
            }

            @Override
            public Long recordAgent(String tenantId, String scopeType,
                                    String scopeId, String subScopeId,
                                    String subType, String content,
                                    String creatorId,
                                    Map<String, Object> payload,
                                    String correlationId) {
                return 1L;
            }

            @Override
            public Set<Long> mirroredSourceIds(String tenantId,
                                               String source) {
                return Set.of();
            }
        };
        service = new LedgerApplicationService(
                new JdbcLedgerRepository(jdbc),
                new LedgerAccessGate(rbac), audit);
        admin = new Actor("tenant-a", "alice", Set.of("access-hub"));
        viewer = new Actor("tenant-a", "viewer", Set.of("access-hub"));
    }

    private <T> T inTx(Callable<T> work) {
        return tx.execute(status -> {
            try {
                return work.call();
            } catch (RuntimeException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    private void seedBook() {
        inTx(() -> {
            service.createBook(admin, new BookCmd(BOOK, "Sổ cái", "VND"));
            service.upsertAccount(admin, BOOK,
                    new AccountCmd("cash", "Tiền", Side.DEBIT, true));
            service.upsertAccount(admin, BOOK,
                    new AccountCmd("revenue", "Doanh thu", Side.CREDIT,
                            true));
            service.upsertDimension(admin, BOOK, new DimensionCmd("branch",
                    "Chi nhánh", false, false, true));
            service.upsertDimensionValue(admin, BOOK,
                    new DimensionValueCmd("branch", "hn", "Hà Nội", true));
            service.upsertDimensionValue(admin, BOOK,
                    new DimensionValueCmd("branch", "hcm", "TP.HCM", true));
            service.createPeriod(admin, BOOK, new PeriodCmd("2026-12",
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
            service.createPeriod(admin, BOOK, new PeriodCmd("2027-01",
                    LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31)));
            return null;
        });
    }

    private PostJournalCmd journal(String key, List<JournalLineCmd> lines) {
        return new PostJournalCmd(key, JournalKind.NORMAL, DEC, null,
                "test", key, null, null, lines);
    }

    @Test
    void functionalCurrencyBalanceAndMissingRateRejected() {
        seedBook();
        JournalView posted = inTx(() -> service.postJournal(admin, BOOK,
                journal("fx-1", List.of(
                        new JournalLineCmd("cash", Side.DEBIT,
                                new BigDecimal("100"), "USD",
                                Map.of("branch", "hn"), null,
                                new BigDecimal("25000")),
                        new JournalLineCmd("revenue", Side.CREDIT,
                                new BigDecimal("2500000"), "VND",
                                Map.of("branch", "hn"), null)))));
        assertThat(posted.lines().get(0).functionalAmount())
                .isEqualByComparingTo("2500000");
        var trial = service.trialBalance(admin, BOOK, null, null);
        assertThat(trial.balanced()).isTrue();
        assertThat(trial.functionalCurrency()).isEqualTo("VND");
        assertThat(trial.functionalDebitTotal())
                .isEqualByComparingTo("2500000");
        assertThat(trial.netByCurrency().get("USD"))
                .isEqualByComparingTo("100");
        // Thiếu tỷ giá: chặn, không tự đoán.
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                journal("fx-2", List.of(
                        new JournalLineCmd("cash", Side.DEBIT,
                                new BigDecimal("100"), "USD",
                                Map.of("branch", "hn"), null),
                        new JournalLineCmd("revenue", Side.CREDIT,
                                new BigDecimal("2500000"), "VND",
                                Map.of("branch", "hn"), null))))))
                .hasMessageContaining("tỷ giá");
        // Lệch quy đổi functional: chặn dù số gốc trông cân.
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                journal("fx-3", List.of(
                        new JournalLineCmd("cash", Side.DEBIT,
                                new BigDecimal("100"), "USD",
                                Map.of("branch", "hn"), null,
                                new BigDecimal("24000")),
                        new JournalLineCmd("revenue", Side.CREDIT,
                                new BigDecimal("2500000"), "VND",
                                Map.of("branch", "hn"), null))))))
                .hasMessageContaining("không cân bằng");
        assertThat(service.verifyChain(admin, BOOK).valid()).isTrue();
    }

    @Test
    void dimensionReportReconcilesToTrialBalance() {
        seedBook();
        inTx(() -> service.postJournal(admin, BOOK, journal("d-1", List.of(
                new JournalLineCmd("cash", Side.DEBIT,
                        new BigDecimal("300"), "VND",
                        Map.of("branch", "hn"), null),
                new JournalLineCmd("revenue", Side.CREDIT,
                        new BigDecimal("300"), "VND",
                        Map.of("branch", "hn"), null)))));
        inTx(() -> service.postJournal(admin, BOOK, journal("d-2", List.of(
                new JournalLineCmd("cash", Side.DEBIT,
                        new BigDecimal("200"), "VND",
                        Map.of("branch", "hcm"), null),
                new JournalLineCmd("revenue", Side.CREDIT,
                        new BigDecimal("200"), "VND", Map.of(), null)))));
        var report = service.dimensionReport(admin, BOOK, "branch", null,
                "2026-12");
        assertThat(report.reconciled()).isTrue();
        assertThat(report.totalDebit()).isEqualByComparingTo("500");
        assertThat(report.totalCredit()).isEqualByComparingTo("500");
        assertThat(report.trialDebit()).isEqualByComparingTo("500");
        assertThat(report.rows()).hasSize(3);
        assertThat(report.rows().stream()
                .filter(r -> r.valueKey() == null).findFirst()
                .orElseThrow().creditTotal()).isEqualByComparingTo("200");
        assertThat(report.rows().stream()
                .filter(r -> "hn".equals(r.valueKey())).findFirst()
                .orElseThrow().valueName()).isEqualTo("Hà Nội");
    }

    @Test
    void closeRunScheduleExecuteLockIdempotentAndReversal() {
        var pack = inTx(() -> service.applyTemplatePack(admin, "tt133-tt99",
                new TemplatePackApplyCmd(BOOK, "Sổ kế toán")));
        assertThat(pack.accountsCreated()).isEqualTo(31);
        assertThat(pack.dimensionsCreated()).isEqualTo(4);
        assertThat(pack.closingRules()).hasSize(12);
        inTx(() -> {
            service.upsertDimensionValue(admin, BOOK,
                    new DimensionValueCmd("branch", "hn", "Hà Nội", true));
            service.createPeriod(admin, BOOK, new PeriodCmd("2026-12",
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
            service.createPeriod(admin, BOOK, new PeriodCmd("2027-01",
                    LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31)));
            service.postJournal(admin, BOOK, journal("sale-1", List.of(
                    new JournalLineCmd("131", Side.DEBIT,
                            new BigDecimal("1000000"), "VND",
                            Map.of("branch", "hn"), null),
                    new JournalLineCmd("511", Side.CREDIT,
                            new BigDecimal("1000000"), "VND",
                            Map.of("branch", "hn"), null))));
            service.postJournal(admin, BOOK, journal("exp-1", List.of(
                    new JournalLineCmd("642", Side.DEBIT,
                            new BigDecimal("400000"), "VND",
                            Map.of("branch", "hn"), null),
                    new JournalLineCmd("111", Side.CREDIT,
                            new BigDecimal("400000"), "VND",
                            Map.of("branch", "hn"), null))));
            return null;
        });
        CloseRunCmd cmd = new CloseRunCmd("close-2026-12", "2026-12",
                Instant.parse("2027-01-05T00:00:00Z"), true,
                pack.closingRules());
        var scheduled = inTx(() -> service.scheduleClose(admin, BOOK, cmd));
        assertThat(scheduled.status()).isEqualTo(CloseRunStatus.SCHEDULED);
        // Lập lịch lại cùng khoá + payload: trả run cũ.
        var again = inTx(() -> service.scheduleClose(admin, BOOK, cmd));
        assertThat(again.runKey()).isEqualTo(scheduled.runKey());
        assertThat(service.closeRuns(admin, BOOK)).hasSize(1);
        // Cùng khoá khác payload: xung đột.
        assertThatThrownBy(() -> inTx(() -> service.scheduleClose(admin,
                BOOK, new CloseRunCmd("close-2026-12", "2026-12", null,
                        false, pack.closingRules()))))
                .hasMessageContaining("đã dùng");
        // Chưa tới hạn: execute-due không chạy.
        assertThat(inTx(() -> service.executeDueCloses(admin, BOOK,
                Instant.parse("2027-01-01T00:00:00Z")))).isEmpty();
        var due = inTx(() -> service.executeDueCloses(admin, BOOK,
                Instant.parse("2027-01-06T00:00:00Z")));
        assertThat(due).hasSize(1);
        var completed = due.get(0);
        assertThat(completed.status()).isEqualTo(CloseRunStatus.COMPLETED);
        assertThat(completed.closingJournalId()).isNotNull();
        JournalView closing = service.journal(admin, BOOK,
                completed.closingJournalId());
        assertThat(closing.kind()).isEqualTo(JournalKind.CLOSING);
        assertThat(closing.periodKey()).isEqualTo("2026-12");
        var balances = service.balances(admin, BOOK, null, null, Map.of());
        assertThat(balanceOf(balances, "511")).isEqualByComparingTo("0");
        assertThat(balanceOf(balances, "642")).isEqualByComparingTo("0");
        assertThat(balanceOf(balances, "911")).isEqualByComparingTo("0");
        assertThat(balanceOf(balances, "421"))
                .isEqualByComparingTo("-600000");
        assertThat(service.periods(admin, BOOK).get(0).status())
                .isEqualTo(PeriodStatus.LOCKED);
        // Khoá kỳ fail-closed: ghi vào kỳ đã khoá bị chặn.
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                journal("late-1", List.of(
                        new JournalLineCmd("111", Side.DEBIT,
                                new BigDecimal("1"), "VND",
                                Map.of("branch", "hn"), null),
                        new JournalLineCmd("511", Side.CREDIT,
                                new BigDecimal("1"), "VND",
                                Map.of("branch", "hn"), null))))))
                .hasMessageContaining("LOCKED");
        // Chạy lại: idempotent, không journal trùng.
        int journalCount = service.journals(admin, BOOK, null, null, null,
                null, 50).size();
        var rerun = inTx(() -> service.executeClose(admin, BOOK,
                "close-2026-12"));
        assertThat(rerun.closingJournalId())
                .isEqualTo(completed.closingJournalId());
        assertThat(service.journals(admin, BOOK, null, null, null, null, 50))
                .hasSize(journalCount);
        var report = service.dimensionReport(admin, BOOK, "branch", null,
                "2026-12");
        assertThat(report.reconciled()).isTrue();
        // Đảo journal kết chuyển sang kỳ mở kế tiếp; kỳ cũ vẫn khoá.
        JournalView reversal = inTx(() -> service.reverseJournal(admin,
                BOOK, completed.closingJournalId(),
                new ReverseJournalCmd("close-2026-12-rev",
                        LocalDate.of(2027, 1, 10), null,
                        "kết chuyển nhầm, đảo sang kỳ sau")));
        assertThat(reversal.kind()).isEqualTo(JournalKind.REVERSAL);
        var after = service.balances(admin, BOOK, null, null, Map.of());
        assertThat(balanceOf(after, "421")).isEqualByComparingTo("0");
        assertThat(balanceOf(after, "511"))
                .isEqualByComparingTo("-1000000");
        assertThat(service.periods(admin, BOOK).get(0).status())
                .isEqualTo(PeriodStatus.LOCKED);
        assertThat(service.verifyChain(admin, BOOK).valid()).isTrue();
    }

    private BigDecimal balanceOf(
            List<com.example.spike.ledger.api.LedgerApi.BalanceRow> rows,
            String accountKey) {
        return rows.stream().filter(r -> r.accountKey().equals(accountKey))
                .map(r -> r.functionalBalance())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void closeRunFailClosedFindingsAndRetry() {
        seedBook();
        inTx(() -> service.postJournal(admin, BOOK, journal("f-1", List.of(
                new JournalLineCmd("cash", Side.DEBIT,
                        new BigDecimal("100"), "VND",
                        Map.of("branch", "hn"), null),
                new JournalLineCmd("revenue", Side.CREDIT,
                        new BigDecimal("100"), "VND",
                        Map.of("branch", "hn"), null)))));
        inTx(() -> service.scheduleClose(admin, BOOK, new CloseRunCmd(
                "close-bad", "2026-12", null, true,
                List.of(new ClosingRule("999", "revenue", "branch")))));
        var failed = inTx(() -> service.executeClose(admin, BOOK,
                "close-bad"));
        assertThat(failed.status()).isEqualTo(CloseRunStatus.FAILED);
        assertThat(failed.findings()).anyMatch(f -> f.contains("999"));
        // Fail-closed: kỳ giữ OPEN, không journal kết chuyển.
        assertThat(service.periods(admin, BOOK).get(0).status())
                .isEqualTo(PeriodStatus.OPEN);
        assertThat(service.journals(admin, BOOK, null, null, null, null, 50))
                .hasSize(1);
        // Sửa nguyên nhân rồi chạy lại cùng run: hoàn tất.
        inTx(() -> service.upsertAccount(admin, BOOK,
                new AccountCmd("999", "Tài khoản tạm", Side.DEBIT, true)));
        var retried = inTx(() -> service.executeClose(admin, BOOK,
                "close-bad"));
        assertThat(retried.status()).isEqualTo(CloseRunStatus.COMPLETED);
        assertThat(service.periods(admin, BOOK).get(0).status())
                .isEqualTo(PeriodStatus.LOCKED);
        // Kỳ đã đóng tay: run khác chạy vào phải FAILED, không ghi.
        inTx(() -> service.scheduleClose(admin, BOOK, new CloseRunCmd(
                "close-again", "2026-12", null, false, List.of())));
        var again = inTx(() -> service.executeClose(admin, BOOK,
                "close-again"));
        assertThat(again.status()).isEqualTo(CloseRunStatus.FAILED);
        assertThat(again.findings()).isNotEmpty();
    }

    @Test
    void templatePackApplyIdempotentAndCurrencyConflict() {
        var first = inTx(() -> service.applyTemplatePack(admin, "tt133-tt99",
                new TemplatePackApplyCmd(BOOK, null)));
        assertThat(first.accountsCreated()).isEqualTo(31);
        var second = inTx(() -> service.applyTemplatePack(admin,
                "tt133-tt99", new TemplatePackApplyCmd(BOOK, null)));
        assertThat(second.accountsCreated()).isZero();
        assertThat(second.accountsSkipped()).isEqualTo(31);
        assertThat(second.dimensionsCreated()).isZero();
        assertThat(second.dimensionsSkipped()).isEqualTo(4);
        inTx(() -> service.createBook(admin,
                new BookCmd("usd-book", "Sổ USD", "USD")));
        assertThatThrownBy(() -> inTx(() -> service.applyTemplatePack(admin,
                "tt133-tt99", new TemplatePackApplyCmd("usd-book", null))))
                .isInstanceOf(LedgerException.class)
                .hasMessageContaining("functional currency");
        assertThatThrownBy(() -> inTx(() -> service.applyTemplatePack(admin,
                "khong-co", new TemplatePackApplyCmd(BOOK, null))))
                .hasMessageContaining("Không tìm thấy");
        // Đóng kỳ tay không luật: chỉ chuyển kỳ, không journal.
        inTx(() -> service.createPeriod(admin, BOOK, new PeriodCmd("2026-12",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))));
        inTx(() -> service.transitionPeriod(admin, BOOK, "2026-12",
                new PeriodTransitionCmd(PeriodStatus.CLOSED, null, null)));
        assertThat(service.periods(admin, BOOK).get(0).status())
                .isEqualTo(PeriodStatus.CLOSED);
    }
}
