package com.example.spike.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import com.example.spike.ledger.api.LedgerApi.DimensionCmd;
import com.example.spike.ledger.api.LedgerApi.DimensionValueCmd;
import com.example.spike.ledger.api.LedgerApi.ExpectedBalance;
import com.example.spike.ledger.api.LedgerApi.JournalKind;
import com.example.spike.ledger.api.LedgerApi.JournalLineCmd;
import com.example.spike.ledger.api.LedgerApi.JournalView;
import com.example.spike.ledger.api.LedgerApi.PeriodCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodStatus;
import com.example.spike.ledger.api.LedgerApi.PeriodTransitionCmd;
import com.example.spike.ledger.api.LedgerApi.PostFromTemplateCmd;
import com.example.spike.ledger.api.LedgerApi.PostJournalCmd;
import com.example.spike.ledger.api.LedgerApi.ReconcileCmd;
import com.example.spike.ledger.api.LedgerApi.ReverseJournalCmd;
import com.example.spike.ledger.api.LedgerApi.Side;
import com.example.spike.ledger.api.LedgerApi.TemplateCmd;
import com.example.spike.ledger.api.LedgerApi.TemplateLineCmd;
import com.example.spike.ledger.api.LedgerException;
import com.example.spike.ledger.infrastructure.JdbcLedgerRepository;
import com.example.spike.ledger.infrastructure.LedgerSchemaInitializer;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;

/**
 * Ledger trên H2 thật (schema initializer): cân bằng, kỳ, reversal,
 * idempotency, tenant, masking, đối soát, hash chain và race ghi
 * trùng/đóng kỳ. PostgreSQL trigger append-only ở Flyway V68.
 */
class LedgerServiceH2Test {

    private static final String BOOK = "main";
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
        inTx(() -> {
            service.createBook(admin, new BookCmd(BOOK, "Sổ chính"));
            service.upsertAccount(admin, BOOK,
                    new AccountCmd("cash", "Tiền", Side.DEBIT, true));
            service.upsertAccount(admin, BOOK,
                    new AccountCmd("revenue", "Doanh thu", Side.CREDIT,
                            true));
            service.upsertDimension(admin, BOOK, new DimensionCmd("branch",
                    "Chi nhánh", true, false, true));
            service.upsertDimensionValue(admin, BOOK,
                    new DimensionValueCmd("branch", "hn", "Hà Nội", true));
            service.upsertDimension(admin, BOOK, new DimensionCmd("customer",
                    "Khách", false, true, true));
            service.upsertDimensionValue(admin, BOOK,
                    new DimensionValueCmd("customer", "c1", "Khách 1",
                            true));
            service.createPeriod(admin, BOOK, new PeriodCmd("2026-12",
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
            service.createPeriod(admin, BOOK, new PeriodCmd("2027-01",
                    LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31)));
            return null;
        });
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

    private PostJournalCmd sale(String key, String amount) {
        return new PostJournalCmd(key, JournalKind.NORMAL, DEC, null,
                "invoice", "inv-1", "bán hàng", null, List.of(
                        new JournalLineCmd("cash", Side.DEBIT,
                                new BigDecimal(amount), "VND",
                                Map.of("branch", "hn", "customer", "c1"),
                                null),
                        new JournalLineCmd("revenue", Side.CREDIT,
                                new BigDecimal(amount), "VND",
                                Map.of("branch", "hn"), null)));
    }

    @Test
    void postBalanceAsOfAndChainVerify() {
        JournalView posted = inTx(() -> service.postJournal(admin, BOOK,
                sale("k1", "1000")));
        assertThat(posted.seq()).isEqualTo(1);
        assertThat(posted.entryHash()).hasSize(64);
        // Masking: admin operator không có quyền dimension nhạy cảm
        // tường minh vẫn qua legacy; viewer cũng operator -> cùng.
        // Kiểm masking bằng actor không operator bị chặn hẳn ở dưới.
        var balances = service.balances(admin, BOOK, DEC, null, Map.of());
        assertThat(balances).hasSize(2);
        assertThat(balances.stream()
                .filter(b -> b.accountKey().equals("cash")).findFirst()
                .orElseThrow().balance())
                .isEqualByComparingTo("1000");
        var asOfBefore = service.balances(admin, BOOK,
                LocalDate.of(2026, 11, 30), null, Map.of());
        assertThat(asOfBefore).isEmpty();
        var trial = service.trialBalance(admin, BOOK, null, null);
        assertThat(trial.balanced()).isTrue();
        assertThat(service.verifyChain(admin, BOOK).valid()).isTrue();
        assertThat(auditCount).isPositive();
    }

    @Test
    void unbalancedMissingDimensionAndUnknownAccountRejected() {
        PostJournalCmd unbalanced = new PostJournalCmd("k-bad",
                JournalKind.NORMAL, DEC, null, null, null, null, null,
                List.of(new JournalLineCmd("cash", Side.DEBIT,
                                new BigDecimal("10"), "VND",
                                Map.of("branch", "hn"), null),
                        new JournalLineCmd("revenue", Side.CREDIT,
                                new BigDecimal("9"), "VND",
                                Map.of("branch", "hn"), null)));
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                unbalanced))).isInstanceOf(LedgerException.class);
        PostJournalCmd noDim = new PostJournalCmd("k-nodim",
                JournalKind.NORMAL, DEC, null, null, null, null, null,
                List.of(new JournalLineCmd("cash", Side.DEBIT,
                                new BigDecimal("10"), "VND", Map.of(), null),
                        new JournalLineCmd("revenue", Side.CREDIT,
                                new BigDecimal("10"), "VND", Map.of(),
                                null)));
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                noDim))).hasMessageContaining("dimension bắt buộc");
        PostJournalCmd unknown = new PostJournalCmd("k-unknown",
                JournalKind.NORMAL, DEC, null, null, null, null, null,
                List.of(new JournalLineCmd("ghost", Side.DEBIT,
                                new BigDecimal("10"), "VND",
                                Map.of("branch", "hn"), null),
                        new JournalLineCmd("revenue", Side.CREDIT,
                                new BigDecimal("10"), "VND",
                                Map.of("branch", "hn"), null)));
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                unknown))).hasMessageContaining("chưa khai");
        assertThat(service.journals(admin, BOOK, null, null, null, null, 10))
                .isEmpty();
    }

    @Test
    void idempotencySamePayloadReturnsSameDifferentConflicts() {
        JournalView first = inTx(() -> service.postJournal(admin, BOOK,
                sale("dup", "500")));
        JournalView again = inTx(() -> service.postJournal(admin, BOOK,
                sale("dup", "500")));
        assertThat(again.journalId()).isEqualTo(first.journalId());
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                sale("dup", "501"))))
                .hasMessageContaining("idempotency");
        assertThat(service.journals(admin, BOOK, null, null, null, null, 10))
                .hasSize(1);
    }

    @Test
    void periodCloseLockReopenControlsPosting() {
        inTx(() -> service.postJournal(admin, BOOK, sale("p1", "100")));
        inTx(() -> service.transitionPeriod(admin, BOOK, "2026-12",
                new PeriodTransitionCmd(PeriodStatus.CLOSED, null, null)));
        assertThatThrownBy(() -> inTx(() -> service.postJournal(admin, BOOK,
                sale("p2", "100")))).hasMessageContaining("CLOSED");
        // Reopen có kiểm soát: lý do + version.
        var reopened = inTx(() -> service.transitionPeriod(admin, BOOK,
                "2026-12", new PeriodTransitionCmd(PeriodStatus.OPEN,
                        "ghi bổ sung", 1L)));
        assertThat(reopened.reopenCount()).isEqualTo(1);
        inTx(() -> service.postJournal(admin, BOOK, sale("p2", "100")));
        inTx(() -> service.transitionPeriod(admin, BOOK, "2026-12",
                new PeriodTransitionCmd(PeriodStatus.CLOSED, null, null)));
        inTx(() -> service.transitionPeriod(admin, BOOK, "2026-12",
                new PeriodTransitionCmd(PeriodStatus.LOCKED, "khoá năm",
                        null)));
        assertThatThrownBy(() -> inTx(() -> service.transitionPeriod(admin,
                BOOK, "2026-12", new PeriodTransitionCmd(PeriodStatus.OPEN,
                        "mở lại", null))))
                .isInstanceOf(LedgerException.class);
        assertThat(service.periodEvents(admin, BOOK, "2026-12")).hasSize(4);
        // Kỳ chồng lấn bị chặn.
        assertThatThrownBy(() -> inTx(() -> service.createPeriod(admin, BOOK,
                new PeriodCmd("overlap", LocalDate.of(2026, 12, 15),
                        LocalDate.of(2027, 1, 15)))))
                .hasMessageContaining("chồng lấn");
    }

    @Test
    void reversalNetsToZeroAndCannotReverseTwice() {
        JournalView original = inTx(() -> service.postJournal(admin, BOOK,
                sale("r1", "700")));
        JournalView reversal = inTx(() -> service.reverseJournal(admin, BOOK,
                original.journalId(), new ReverseJournalCmd("r1-rev",
                        LocalDate.of(2026, 12, 11), null, "ghi nhầm")));
        assertThat(reversal.kind()).isEqualTo(JournalKind.REVERSAL);
        assertThat(reversal.reversalOf()).isEqualTo(original.journalId());
        assertThat(service.journal(admin, BOOK, original.journalId())
                .reversedBy()).isEqualTo(reversal.journalId());
        var balances = service.balances(admin, BOOK, null, null, Map.of());
        assertThat(balances).allSatisfy(b -> assertThat(b.balance())
                .isEqualByComparingTo("0"));
        assertThatThrownBy(() -> inTx(() -> service.reverseJournal(admin,
                BOOK, original.journalId(), new ReverseJournalCmd("r1-rev2",
                        DEC, null, "đảo nữa"))))
                .hasMessageContaining("đã được đảo");
        // Idempotent reversal cùng khoá trả journal đảo cũ.
        JournalView again = inTx(() -> service.reverseJournal(admin, BOOK,
                original.journalId(), new ReverseJournalCmd("r1-rev",
                        LocalDate.of(2026, 12, 11), null, "ghi nhầm")));
        assertThat(again.journalId()).isEqualTo(reversal.journalId());
        assertThat(service.verifyChain(admin, BOOK).valid()).isTrue();
    }

    @Test
    void tenantIsolationAndExplicitDenyWins() {
        inTx(() -> service.postJournal(admin, BOOK, sale("t1", "100")));
        Actor otherTenant = new Actor("tenant-b", "bob",
                Set.of("access-hub"));
        assertThatThrownBy(() -> service.journals(otherTenant, BOOK, null,
                null, null, null, 10)).hasMessageContaining("Không tìm thấy");
        Actor noGroup = new Actor("tenant-a", "mallory", Set.of());
        assertThatThrownBy(() -> service.balances(noGroup, BOOK, null, null,
                Map.of())).isInstanceOf(LedgerException.class);
        // Deny tường minh thắng operator legacy.
        assertThatThrownBy(() -> inTx(() -> service.postJournal(viewer, BOOK,
                sale("t2", "100")))).isInstanceOf(LedgerException.class);
    }

    @Test
    void templatePostAndReconciliationBothDirections() {
        inTx(() -> {
            service.upsertTemplate(admin, BOOK, new TemplateCmd("sale",
                    "Bán hàng", true, List.of(
                            new TemplateLineCmd("cash", Side.DEBIT, "VND",
                                    null, true),
                            new TemplateLineCmd("revenue", Side.CREDIT,
                                    "VND", null, true)),
                    List.of("branch")));
            return null;
        });
        JournalView posted = inTx(() -> service.postFromTemplate(admin, BOOK,
                "sale", new PostFromTemplateCmd("tpl-1",
                        new BigDecimal("250"), Map.of("branch", "hn"), DEC,
                        null, "invoice", "inv-9", null)));
        assertThat(posted.templateKey()).isEqualTo("sale");
        var matched = inTx(() -> service.reconcile(admin, BOOK,
                new ReconcileCmd(null, List.of(
                        new ExpectedBalance("cash", "VND",
                                new BigDecimal("250")),
                        new ExpectedBalance("revenue", "VND",
                                new BigDecimal("-250"))))));
        assertThat(matched.status()).isEqualTo("MATCHED");
        var diff = inTx(() -> service.reconcile(admin, BOOK,
                new ReconcileCmd(null, List.of(
                        new ExpectedBalance("cash", "VND",
                                new BigDecimal("200"))))));
        assertThat(diff.status()).isEqualTo("DIFFERENCES");
        // cash lệch 50 + revenue thiếu kỳ vọng cũng là finding.
        assertThat(diff.findings()).hasSize(2);
    }

    @Test
    void dimensionFilterBalance() {
        inTx(() -> service.postJournal(admin, BOOK, sale("d1", "300")));
        var filtered = service.balances(admin, BOOK, null, null,
                Map.of("branch", "hn"));
        assertThat(filtered).hasSize(2);
        var none = service.balances(admin, BOOK, null, null,
                Map.of("branch", "hn", "customer", "c1"));
        // Chỉ chân cash mang customer -> một dòng.
        assertThat(none).hasSize(1);
        assertThat(none.get(0).accountKey()).isEqualTo("cash");
    }

    @Test
    void concurrentSameIdempotencyPostsOnce() throws Exception {
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<UUID>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> inTx(
                        () -> service.postJournal(admin, BOOK,
                                sale("race", "100")).journalId())));
            }
            Set<UUID> ids = new java.util.HashSet<>();
            for (Future<UUID> future : futures) {
                ids.add(future.get());
            }
            assertThat(ids).hasSize(1);
            assertThat(service.journals(admin, BOOK, null, null, null, null,
                    10)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
