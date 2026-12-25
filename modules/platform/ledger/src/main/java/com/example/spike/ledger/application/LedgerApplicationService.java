package com.example.spike.ledger.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.ledger.api.LedgerApi.AccountCmd;
import com.example.spike.ledger.api.LedgerApi.AccountView;
import com.example.spike.ledger.api.LedgerApi.Actor;
import com.example.spike.ledger.api.LedgerApi.BalanceRow;
import com.example.spike.ledger.api.LedgerApi.BookCmd;
import com.example.spike.ledger.api.LedgerApi.BookView;
import com.example.spike.ledger.api.LedgerApi.ChainVerifyView;
import com.example.spike.ledger.api.LedgerApi.CloseRunCmd;
import com.example.spike.ledger.api.LedgerApi.CloseRunStatus;
import com.example.spike.ledger.api.LedgerApi.CloseRunView;
import com.example.spike.ledger.api.LedgerApi.ClosingRule;
import com.example.spike.ledger.api.LedgerApi.DimensionReportRow;
import com.example.spike.ledger.api.LedgerApi.DimensionReportView;
import com.example.spike.ledger.api.LedgerApi.DimensionCmd;
import com.example.spike.ledger.api.LedgerApi.DimensionValueCmd;
import com.example.spike.ledger.api.LedgerApi.DimensionValueView;
import com.example.spike.ledger.api.LedgerApi.DimensionView;
import com.example.spike.ledger.api.LedgerApi.ExpectedBalance;
import com.example.spike.ledger.api.LedgerApi.JournalKind;
import com.example.spike.ledger.api.LedgerApi.JournalLineCmd;
import com.example.spike.ledger.api.LedgerApi.JournalLineView;
import com.example.spike.ledger.api.LedgerApi.JournalView;
import com.example.spike.ledger.api.LedgerApi.PeriodCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodEventView;
import com.example.spike.ledger.api.LedgerApi.PeriodStatus;
import com.example.spike.ledger.api.LedgerApi.PeriodTransitionCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodView;
import com.example.spike.ledger.api.LedgerApi.PostFromTemplateCmd;
import com.example.spike.ledger.api.LedgerApi.PostJournalCmd;
import com.example.spike.ledger.api.LedgerApi.ReconcileCmd;
import com.example.spike.ledger.api.LedgerApi.ReconciliationFinding;
import com.example.spike.ledger.api.LedgerApi.ReconciliationRunView;
import com.example.spike.ledger.api.LedgerApi.ReverseJournalCmd;
import com.example.spike.ledger.api.LedgerApi.Side;
import com.example.spike.ledger.api.LedgerApi.TemplateCmd;
import com.example.spike.ledger.api.LedgerApi.TemplateLineCmd;
import com.example.spike.ledger.api.LedgerApi.TemplatePackApplyCmd;
import com.example.spike.ledger.api.LedgerApi.TemplatePackView;
import com.example.spike.ledger.api.LedgerApi.TemplateView;
import com.example.spike.ledger.api.LedgerApi.TrialBalanceView;
import com.example.spike.ledger.api.LedgerException;
import com.example.spike.ledger.api.LedgerService;
import com.example.spike.ledger.domain.JournalValidator;
import com.example.spike.ledger.infrastructure.JdbcLedgerRepository;
import com.example.spike.ledger.infrastructure.JdbcLedgerRepository.CloseRunRow;
import com.example.spike.ledger.infrastructure.JdbcLedgerRepository.JournalRow;

/**
 * Use-case sổ cái: mọi ghi trong một transaction, khoá hàng sách
 * trước khi kiểm kỳ/idempotency/seq/hash để race đóng kỳ hay ghi
 * trùng không lọt. Audit ghi cùng transaction qua
 * {@link AuditTrail#recordInCallerTransaction} (hash-chain hợp
 * nhất); journal tự mang hash chain riêng theo sách.
 */
@Service
public class LedgerApplicationService implements LedgerService {

    private static final String MASK = "***";

    static final String DEFAULT_FUNCTIONAL_CURRENCY = "VND";

    private final JdbcLedgerRepository repo;
    private final LedgerAccessGate gate;
    private final AuditTrail audit;
    private final Clock clock;
    private final LedgerTemplatePackLoader packs;

    @Autowired
    public LedgerApplicationService(JdbcLedgerRepository repo,
                                    LedgerAccessGate gate,
                                    AuditTrail audit,
                                    LedgerTemplatePackLoader packs) {
        this(repo, gate, audit, Clock.systemUTC(), packs);
    }

    LedgerApplicationService(JdbcLedgerRepository repo,
                             LedgerAccessGate gate, AuditTrail audit) {
        this(repo, gate, audit, Clock.systemUTC(),
                new LedgerTemplatePackLoader());
    }

    LedgerApplicationService(JdbcLedgerRepository repo,
                             LedgerAccessGate gate, AuditTrail audit,
                             Clock clock, LedgerTemplatePackLoader packs) {
        this.repo = repo;
        this.gate = gate;
        this.audit = audit;
        this.clock = clock;
        this.packs = packs;
    }

    // --- sách / định nghĩa ---

    @Override
    @Transactional
    public BookView createBook(Actor actor, BookCmd cmd) {
        gate.require(actor, cmd == null ? null : cmd.bookKey(),
                LedgerPermissions.BOOK_UPDATE);
        JournalValidator.requireKey(cmd.bookKey(), "Sổ");
        JournalValidator.requireText(cmd.name(), "Tên sổ", 512);
        String functional = cmd.functionalCurrency() == null
                ? DEFAULT_FUNCTIONAL_CURRENCY : cmd.functionalCurrency();
        if (!JournalValidator.CURRENCY.matcher(functional).matches()) {
            throw LedgerException.validation(
                    "Functional currency phải là mã 3 chữ hoa");
        }
        if (repo.book(actor.tenantId(), cmd.bookKey()) != null) {
            throw new LedgerException(LedgerException.VERSION_CONFLICT,
                    409, "Sổ đã tồn tại");
        }
        repo.insertBook(actor.tenantId(), cmd.bookKey(), cmd.name(),
                functional, actor.userId(), Instant.now(clock));
        audit(actor, "ledger.book.create", cmd.bookKey(), cmd.name());
        return repo.book(actor.tenantId(), cmd.bookKey());
    }

    @Override
    public List<BookView> books(Actor actor) {
        gate.require(actor, null, LedgerPermissions.BOOK_VIEW);
        return repo.books(actor.tenantId());
    }

    @Override
    @Transactional
    public AccountView upsertAccount(Actor actor, String bookKey,
                                     AccountCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.ACCOUNT_UPDATE);
        requireBook(actor, bookKey);
        JournalValidator.requireKey(cmd.accountKey(), "Tài khoản");
        JournalValidator.requireText(cmd.name(), "Tên tài khoản", 512);
        if (cmd.normalSide() == null) {
            throw LedgerException.validation("Thiếu phía số dư chuẩn");
        }
        repo.upsertAccount(actor.tenantId(), bookKey, cmd.accountKey(),
                cmd.name(), cmd.normalSide(), cmd.active());
        audit(actor, "ledger.account.upsert",
                bookKey + "/" + cmd.accountKey(), cmd.name());
        return repo.account(actor.tenantId(), bookKey, cmd.accountKey());
    }

    @Override
    public List<AccountView> accounts(Actor actor, String bookKey) {
        gate.require(actor, bookKey, LedgerPermissions.ACCOUNT_VIEW);
        requireBook(actor, bookKey);
        return repo.accounts(actor.tenantId(), bookKey);
    }

    @Override
    @Transactional
    public DimensionView upsertDimension(Actor actor, String bookKey,
                                         DimensionCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.DIMENSION_UPDATE);
        requireBook(actor, bookKey);
        JournalValidator.requireKey(cmd.dimensionKey(), "Dimension");
        JournalValidator.requireText(cmd.name(), "Tên dimension", 512);
        repo.upsertDimension(actor.tenantId(), bookKey, cmd.dimensionKey(),
                cmd.name(), cmd.requiredOnPost(), cmd.sensitive(),
                cmd.active());
        audit(actor, "ledger.dimension.upsert",
                bookKey + "/" + cmd.dimensionKey(), cmd.name());
        return repo.dimensions(actor.tenantId(), bookKey).stream()
                .filter(d -> d.dimensionKey().equals(cmd.dimensionKey()))
                .findFirst().orElseThrow();
    }

    @Override
    public List<DimensionView> dimensions(Actor actor, String bookKey) {
        gate.require(actor, bookKey, LedgerPermissions.DIMENSION_VIEW);
        requireBook(actor, bookKey);
        return repo.dimensions(actor.tenantId(), bookKey);
    }

    @Override
    @Transactional
    public DimensionValueView upsertDimensionValue(Actor actor,
                                                   String bookKey,
                                                   DimensionValueCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.DIMENSION_UPDATE);
        requireBook(actor, bookKey);
        JournalValidator.requireKey(cmd.dimensionKey(), "Dimension");
        JournalValidator.requireKey(cmd.valueKey(), "Giá trị dimension");
        JournalValidator.requireText(cmd.name(), "Tên giá trị", 512);
        boolean known = repo.dimensions(actor.tenantId(), bookKey).stream()
                .anyMatch(d -> d.dimensionKey().equals(cmd.dimensionKey()));
        if (!known) {
            throw new LedgerException(LedgerException.DIMENSION_UNKNOWN,
                    422, "Dimension chưa khai: " + cmd.dimensionKey());
        }
        repo.upsertDimensionValue(actor.tenantId(), bookKey,
                cmd.dimensionKey(), cmd.valueKey(), cmd.name(), cmd.active());
        audit(actor, "ledger.dimension-value.upsert",
                bookKey + "/" + cmd.dimensionKey() + "/" + cmd.valueKey(),
                cmd.name());
        return repo.dimensionValues(actor.tenantId(), bookKey,
                cmd.dimensionKey()).stream()
                .filter(v -> v.valueKey().equals(cmd.valueKey()))
                .findFirst().orElseThrow();
    }

    @Override
    public List<DimensionValueView> dimensionValues(Actor actor,
                                                    String bookKey,
                                                    String dimensionKey) {
        gate.require(actor, bookKey, LedgerPermissions.DIMENSION_VIEW);
        requireBook(actor, bookKey);
        return repo.dimensionValues(actor.tenantId(), bookKey, dimensionKey);
    }

    // --- kỳ ---

    @Override
    @Transactional
    public PeriodView createPeriod(Actor actor, String bookKey,
                                   PeriodCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.PERIOD_UPDATE);
        lockBook(actor, bookKey);
        JournalValidator.requireKey(cmd.periodKey(), "Kỳ");
        if (cmd.startsOn() == null || cmd.endsOn() == null
                || cmd.startsOn().isAfter(cmd.endsOn())) {
            throw LedgerException.validation("Khoảng kỳ không hợp lệ");
        }
        if (repo.period(actor.tenantId(), bookKey, cmd.periodKey())
                != null) {
            throw new LedgerException(LedgerException.VERSION_CONFLICT,
                    409, "Kỳ đã tồn tại");
        }
        if (repo.periodOverlaps(actor.tenantId(), bookKey, cmd.startsOn(),
                cmd.endsOn())) {
            throw new LedgerException(LedgerException.PERIOD_OVERLAP, 409,
                    "Kỳ chồng lấn kỳ đã có");
        }
        repo.insertPeriod(actor.tenantId(), bookKey, cmd.periodKey(),
                cmd.startsOn(), cmd.endsOn());
        audit(actor, "ledger.period.create",
                bookKey + "/" + cmd.periodKey(),
                cmd.startsOn() + ".." + cmd.endsOn());
        return repo.period(actor.tenantId(), bookKey, cmd.periodKey());
    }

    @Override
    public List<PeriodView> periods(Actor actor, String bookKey) {
        gate.require(actor, bookKey, LedgerPermissions.PERIOD_VIEW);
        requireBook(actor, bookKey);
        return repo.periods(actor.tenantId(), bookKey);
    }

    @Override
    @Transactional
    public PeriodView transitionPeriod(Actor actor, String bookKey,
                                       String periodKey,
                                       PeriodTransitionCmd cmd) {
        String permission = cmd != null
                && cmd.target() == PeriodStatus.CLOSED
                ? LedgerPermissions.PERIOD_UPDATE
                : LedgerPermissions.PERIOD_ADMIN;
        gate.require(actor, bookKey, permission);
        lockBook(actor, bookKey);
        PeriodView period = repo.period(actor.tenantId(), bookKey, periodKey);
        if (period == null) {
            throw LedgerException.notFound("kỳ");
        }
        JournalValidator.validateTransition(period.status(), cmd.target(),
                cmd.reason());
        long expected = cmd.expectedVersion() == null ? period.version()
                : cmd.expectedVersion();
        boolean reopen = period.status() == PeriodStatus.CLOSED
                && cmd.target() == PeriodStatus.OPEN;
        int updated = repo.updatePeriodStatus(actor.tenantId(), bookKey,
                periodKey, cmd.target(), expected, actor.userId(),
                Instant.now(clock), reopen);
        if (updated == 0) {
            throw new LedgerException(LedgerException.VERSION_CONFLICT,
                    409, "Kỳ đã thay đổi, tải lại trước khi thao tác");
        }
        repo.insertPeriodEvent(actor.tenantId(), bookKey, periodKey,
                period.status(), cmd.target(), actor.userId(), cmd.reason(),
                Instant.now(clock));
        audit(actor, "ledger.period." + cmd.target().name().toLowerCase(),
                bookKey + "/" + periodKey,
                period.status() + "->" + cmd.target());
        return repo.period(actor.tenantId(), bookKey, periodKey);
    }

    @Override
    public List<PeriodEventView> periodEvents(Actor actor, String bookKey,
                                              String periodKey) {
        gate.require(actor, bookKey, LedgerPermissions.PERIOD_VIEW);
        requireBook(actor, bookKey);
        return repo.periodEvents(actor.tenantId(), bookKey, periodKey);
    }

    // --- mẫu ---

    @Override
    @Transactional
    public TemplateView upsertTemplate(Actor actor, String bookKey,
                                       TemplateCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.TEMPLATE_UPDATE);
        requireBook(actor, bookKey);
        JournalValidator.requireKey(cmd.templateKey(), "Mẫu journal");
        JournalValidator.requireText(cmd.name(), "Tên mẫu", 512);
        if (cmd.lines().size() < 2) {
            throw LedgerException.validation("Mẫu cần ít nhất hai chân");
        }
        // Cân bằng mẫu kiểm bằng số đại diện: chân nhập dùng 1,
        // chân cố định dùng số cố định; mẫu lệch bị chặn ngay khi khai
        // nếu mọi chân cùng một chế độ số.
        boolean allInput = cmd.lines().stream()
                .allMatch(TemplateLineCmd::amountFromInput);
        boolean allFixed = cmd.lines().stream()
                .noneMatch(TemplateLineCmd::amountFromInput);
        List<JournalLineCmd> probe = new ArrayList<>();
        for (TemplateLineCmd line : cmd.lines()) {
            JournalValidator.requireKey(line.accountKey(), "Tài khoản");
            if (line.side() == null) {
                throw LedgerException.validation("Thiếu phía debit/credit");
            }
            BigDecimal amount = line.amountFromInput() ? BigDecimal.ONE
                    : line.fixedAmount();
            if (amount == null || amount.signum() <= 0) {
                throw LedgerException.validation(
                        "Chân cố định của mẫu cần số tiền dương");
            }
            probe.add(new JournalLineCmd(line.accountKey(), line.side(),
                    amount, line.currency(), Map.of(), null,
                    line.exchangeRate()));
        }
        if (allInput || allFixed) {
            JournalValidator.validateLines(probe);
        }
        for (String dim : cmd.requiredDimensionKeys()) {
            JournalValidator.requireKey(dim, "Dimension");
        }
        TemplateView view = new TemplateView(bookKey, cmd.templateKey(),
                cmd.name(), cmd.active(), cmd.lines(),
                cmd.requiredDimensionKeys());
        repo.upsertTemplate(actor.tenantId(), bookKey, view);
        audit(actor, "ledger.template.upsert",
                bookKey + "/" + cmd.templateKey(), cmd.name());
        return repo.template(actor.tenantId(), bookKey, cmd.templateKey());
    }

    @Override
    public List<TemplateView> templates(Actor actor, String bookKey) {
        gate.require(actor, bookKey, LedgerPermissions.TEMPLATE_VIEW);
        requireBook(actor, bookKey);
        return repo.templates(actor.tenantId(), bookKey);
    }

    // --- journal ---

    @Override
    @Transactional
    public JournalView postJournal(Actor actor, String bookKey,
                                   PostJournalCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.JOURNAL_CREATE);
        return post(actor, bookKey, cmd, null, null);
    }

    @Override
    @Transactional
    public JournalView postFromTemplate(Actor actor, String bookKey,
                                        String templateKey,
                                        PostFromTemplateCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.JOURNAL_CREATE);
        requireBook(actor, bookKey);
        TemplateView template = repo.template(actor.tenantId(), bookKey,
                templateKey);
        if (template == null || !template.active()) {
            throw LedgerException.notFound("mẫu journal đang hoạt động");
        }
        for (String dim : template.requiredDimensionKeys()) {
            if (!cmd.dimensions().containsKey(dim)) {
                throw new LedgerException(
                        LedgerException.DIMENSION_REQUIRED, 422,
                        "Thiếu dimension bắt buộc của mẫu: " + dim);
            }
        }
        List<JournalLineCmd> lines = new ArrayList<>();
        for (TemplateLineCmd line : template.lines()) {
            BigDecimal amount = line.amountFromInput() ? cmd.amount()
                    : line.fixedAmount();
            lines.add(new JournalLineCmd(line.accountKey(), line.side(),
                    amount, line.currency(), cmd.dimensions(), null,
                    line.exchangeRate()));
        }
        PostJournalCmd post = new PostJournalCmd(cmd.idempotencyKey(),
                JournalKind.NORMAL, cmd.effectiveDate(), cmd.postingDate(),
                cmd.sourceType(), cmd.sourceId(), cmd.memo(), null, lines);
        return post(actor, bookKey, post, templateKey, null);
    }

    @Override
    @Transactional
    public JournalView reverseJournal(Actor actor, String bookKey,
                                      UUID journalId,
                                      ReverseJournalCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.JOURNAL_REVERSE);
        if (cmd == null || cmd.reason() == null
                || cmd.reason().isBlank()) {
            throw LedgerException.validation("Đảo journal bắt buộc lý do");
        }
        JournalValidator.requireKey(cmd.idempotencyKey(),
                "Khoá idempotency");
        BookView book = lockBook(actor, bookKey);
        JournalRow existing = repo.journalByIdempotency(actor.tenantId(),
                bookKey, cmd.idempotencyKey());
        if (existing != null) {
            if (existing.kind() == JournalKind.REVERSAL
                    && journalId.equals(existing.reversalOf())) {
                return view(actor, bookKey, existing);
            }
            throw idempotencyConflict();
        }
        JournalRow original = repo.journalById(actor.tenantId(), bookKey,
                journalId);
        if (original == null) {
            throw LedgerException.notFound("journal");
        }
        if (original.kind() == JournalKind.REVERSAL) {
            throw LedgerException.validation(
                    "Không đảo một journal đảo; ghi journal mới nếu cần");
        }
        if (repo.reversedBy(actor.tenantId(), bookKey, journalId) != null) {
            throw new LedgerException(LedgerException.ALREADY_REVERSED,
                    409, "Journal đã được đảo");
        }
        LocalDate effective = cmd.effectiveDate() == null
                ? LocalDate.now(clock) : cmd.effectiveDate();
        List<JournalLineCmd> lines = repo.lines(journalId).stream()
                .map(l -> new JournalLineCmd(l.accountKey(),
                        l.side() == Side.DEBIT ? Side.CREDIT : Side.DEBIT,
                        l.amount(), l.currency(), l.dimensions(),
                        l.memo(), l.exchangeRate()))
                .toList();
        PostJournalCmd post = new PostJournalCmd(cmd.idempotencyKey(),
                JournalKind.REVERSAL, effective, cmd.postingDate(),
                original.sourceType(), original.sourceId(),
                original.memo(), cmd.reason(), lines);
        return postLocked(actor, book, post, original.templateKey(),
                journalId);
    }

    @Override
    public JournalView journal(Actor actor, String bookKey, UUID journalId) {
        gate.require(actor, bookKey, LedgerPermissions.JOURNAL_VIEW);
        requireBook(actor, bookKey);
        JournalRow row = repo.journalById(actor.tenantId(), bookKey,
                journalId);
        if (row == null) {
            throw LedgerException.notFound("journal");
        }
        return view(actor, bookKey, row);
    }

    @Override
    public List<JournalView> journals(Actor actor, String bookKey,
                                      String accountKey, String sourceType,
                                      String sourceId, Long beforeSeq,
                                      int limit) {
        gate.require(actor, bookKey, LedgerPermissions.JOURNAL_VIEW);
        requireBook(actor, bookKey);
        int bounded = Math.max(1, Math.min(limit, 200));
        return repo.journals(actor.tenantId(), bookKey, accountKey,
                sourceType, sourceId, beforeSeq, bounded).stream()
                .map(row -> view(actor, bookKey, row)).toList();
    }

    // --- số dư / đối soát / chuỗi ---

    @Override
    public List<BalanceRow> balances(Actor actor, String bookKey,
                                     LocalDate asOfDate, Long asOfSeq,
                                     Map<String, String> dimensionFilter) {
        gate.require(actor, bookKey, LedgerPermissions.BALANCE_VIEW);
        requireBook(actor, bookKey);
        Map<String, String> filter = dimensionFilter == null ? Map.of()
                : dimensionFilter;
        if (!filter.isEmpty()) {
            Map<String, DimensionView> dims = dimensionMap(actor, bookKey);
            for (String key : filter.keySet()) {
                DimensionView dim = dims.get(key);
                if (dim == null) {
                    throw new LedgerException(
                            LedgerException.DIMENSION_UNKNOWN, 422,
                            "Dimension chưa khai: " + key);
                }
                if (dim.sensitive()) {
                    gate.require(actor, bookKey,
                            LedgerPermissions.DIMENSION_SENSITIVE);
                }
            }
        }
        return repo.balances(actor.tenantId(), bookKey, asOfDate, asOfSeq,
                filter);
    }

    @Override
    public TrialBalanceView trialBalance(Actor actor, String bookKey,
                                         LocalDate asOfDate, Long asOfSeq) {
        List<BalanceRow> rows = balances(actor, bookKey, asOfDate, asOfSeq,
                Map.of());
        Map<String, BigDecimal> net = new TreeMap<>();
        BigDecimal functionalDebit = BigDecimal.ZERO;
        BigDecimal functionalCredit = BigDecimal.ZERO;
        for (BalanceRow row : rows) {
            net.merge(row.currency(), row.balance(), BigDecimal::add);
            functionalDebit = functionalDebit.add(row.functionalDebitTotal());
            functionalCredit = functionalCredit
                    .add(row.functionalCreditTotal());
        }
        BookView book = requireBook(actor, bookKey);
        boolean balanced = functionalDebit.compareTo(functionalCredit) == 0;
        return new TrialBalanceView(bookKey, asOfDate, asOfSeq, rows, net,
                balanced, book.functionalCurrency(), functionalDebit,
                functionalCredit);
    }

    @Override
    @Transactional
    public ReconciliationRunView reconcile(Actor actor, String bookKey,
                                           ReconcileCmd cmd) {
        gate.require(actor, bookKey,
                LedgerPermissions.RECONCILIATION_CREATE);
        requireBook(actor, bookKey);
        List<BalanceRow> actual = repo.balances(actor.tenantId(), bookKey,
                cmd.asOfDate(), null, Map.of());
        Map<String, BigDecimal> actualByKey = new LinkedHashMap<>();
        for (BalanceRow row : actual) {
            actualByKey.put(row.accountKey() + "|" + row.currency(),
                    row.balance());
        }
        List<ReconciliationFinding> findings = new ArrayList<>();
        List<Object[]> findingRows = new ArrayList<>();
        Map<String, BigDecimal> expectedByKey = new LinkedHashMap<>();
        for (ExpectedBalance expected : cmd.expected()) {
            JournalValidator.requireKey(expected.accountKey(), "Tài khoản");
            if (expected.balance() == null) {
                throw LedgerException.validation(
                        "Số dư kỳ vọng không được trống");
            }
            expectedByKey.put(expected.accountKey() + "|"
                    + expected.currency(), expected.balance());
        }
        // Đối soát hai chiều: kỳ vọng thiếu tài khoản có số dư thật
        // cũng là lệch, không chỉ chiều kỳ vọng -> thực tế.
        Map<String, BigDecimal> union = new TreeMap<>(actualByKey);
        union.putAll(expectedByKey);
        for (String key : union.keySet()) {
            BigDecimal expected = expectedByKey.getOrDefault(key,
                    BigDecimal.ZERO);
            BigDecimal actualValue = actualByKey.getOrDefault(key,
                    BigDecimal.ZERO);
            BigDecimal diff = actualValue.subtract(expected);
            if (diff.compareTo(BigDecimal.ZERO) != 0) {
                String[] parts = key.split("\\|", -1);
                findings.add(new ReconciliationFinding(parts[0], parts[1],
                        expected, actualValue, diff));
                findingRows.add(new Object[] {parts[0], parts[1], expected,
                        actualValue, diff});
            }
        }
        UUID runId = UUID.randomUUID();
        String status = findings.isEmpty() ? "MATCHED" : "DIFFERENCES";
        Instant now = Instant.now(clock);
        repo.insertReconciliation(actor.tenantId(), bookKey, runId,
                cmd.asOfDate(), status, union.size(), actor.userId(), now,
                findingRows);
        audit(actor, "ledger.reconciliation.run", bookKey + "/" + runId,
                status + " findings=" + findings.size());
        return new ReconciliationRunView(runId, bookKey, cmd.asOfDate(),
                status, union.size(), findings, actor.userId(), now);
    }

    @Override
    public ChainVerifyView verifyChain(Actor actor, String bookKey) {
        gate.require(actor, bookKey, LedgerPermissions.JOURNAL_VIEW);
        requireBook(actor, bookKey);
        String prev = null;
        long checked = 0;
        for (JournalRow row : repo.journalsBySeq(actor.tenantId(), bookKey)) {
            checked++;
            List<JournalLineView> lines = repo.lines(row.id());
            String recomputed = entryHash(prev, canonical(row, lines));
            if (row.seq() != checked
                    || !java.util.Objects.equals(prev, row.prevHash())
                    || !recomputed.equals(row.entryHash())) {
                return new ChainVerifyView(bookKey, checked, false,
                        row.seq());
            }
            prev = row.entryHash();
        }
        return new ChainVerifyView(bookKey, checked, true, null);
    }

    // --- đóng kỳ / báo cáo dimension / gói template ---

    @Override
    @Transactional
    public CloseRunView scheduleClose(Actor actor, String bookKey,
                                      CloseRunCmd cmd) {
        gate.require(actor, bookKey, LedgerPermissions.CLOSE_CREATE);
        if (cmd == null) {
            throw LedgerException.validation("Thiếu lần đóng kỳ");
        }
        JournalValidator.requireKey(cmd.runKey(), "Khoá lần đóng kỳ");
        JournalValidator.requireKey(cmd.periodKey(), "Kỳ");
        validateClosingRules(cmd.rules());
        lockBook(actor, bookKey);
        String payloadHash = sha256(closeRunPayload(cmd));
        CloseRunRow existing = repo.closeRun(actor.tenantId(), bookKey,
                cmd.runKey());
        if (existing != null) {
            if (payloadHash.equals(existing.payloadHash())) {
                return existing.toView(bookKey);
            }
            throw new LedgerException(
                    LedgerException.IDEMPOTENCY_CONFLICT, 409,
                    "Khoá lần đóng kỳ đã dùng cho lịch đóng khác");
        }
        if (repo.period(actor.tenantId(), bookKey, cmd.periodKey())
                == null) {
            throw LedgerException.notFound("kỳ");
        }
        CloseRunRow row = new CloseRunRow(cmd.runKey(), cmd.periodKey(),
                cmd.scheduledFor(), cmd.lockAfterClose(), cmd.rules(),
                payloadHash, CloseRunStatus.SCHEDULED, List.of(), null,
                actor.userId(), Instant.now(clock), null, null);
        repo.insertCloseRun(actor.tenantId(), bookKey, row);
        audit(actor, "ledger.close.schedule",
                bookKey + "/" + cmd.runKey(),
                "period=" + cmd.periodKey() + " scheduledFor="
                        + cmd.scheduledFor());
        return row.toView(bookKey);
    }

    @Override
    public List<CloseRunView> closeRuns(Actor actor, String bookKey) {
        gate.require(actor, bookKey, LedgerPermissions.CLOSE_VIEW);
        requireBook(actor, bookKey);
        return repo.closeRuns(actor.tenantId(), bookKey).stream()
                .map(row -> row.toView(bookKey)).toList();
    }

    @Override
    @Transactional
    public CloseRunView executeClose(Actor actor, String bookKey,
                                     String runKey) {
        gate.require(actor, bookKey, LedgerPermissions.CLOSE_EXECUTE);
        JournalValidator.requireKey(runKey, "Khoá lần đóng kỳ");
        BookView book = lockBook(actor, bookKey);
        CloseRunRow run = repo.closeRun(actor.tenantId(), bookKey, runKey);
        if (run == null) {
            throw LedgerException.notFound("lần đóng kỳ");
        }
        return executeCloseLocked(actor, book, run);
    }

    @Override
    @Transactional
    public List<CloseRunView> executeDueCloses(Actor actor, String bookKey,
                                               Instant now) {
        gate.require(actor, bookKey, LedgerPermissions.CLOSE_EXECUTE);
        BookView book = lockBook(actor, bookKey);
        Instant effectiveNow = now == null ? Instant.now(clock) : now;
        List<CloseRunView> results = new ArrayList<>();
        for (CloseRunRow run : repo.dueCloseRuns(actor.tenantId(), bookKey,
                effectiveNow)) {
            // Mỗi run idempotent riêng: run lỗi kiểm tra thành FAILED
            // kèm findings, không chặn run tới hạn khác.
            results.add(executeCloseLocked(actor, book, run));
            book = repo.book(actor.tenantId(), bookKey);
        }
        return results;
    }

    /**
     * Chạy đóng kỳ khi đã khoá hàng sách. Mọi kiểm tra fail-closed
     * chạy trước khi ghi bất cứ thứ gì: findings khác rỗng thì run
     * FAILED, kỳ giữ OPEN, không journal kết chuyển. Đạt kiểm tra
     * thì journal kết chuyển + chuyển kỳ + cập nhật run cùng một
     * transaction với audit.
     */
    private CloseRunView executeCloseLocked(Actor actor, BookView book,
                                            CloseRunRow run) {
        String bookKey = book.bookKey();
        if (run.status() == CloseRunStatus.COMPLETED) {
            return run.toView(bookKey);
        }
        if (run.status() == CloseRunStatus.CANCELLED) {
            throw LedgerException.validation(
                    "Lần đóng kỳ đã bị huỷ, lập lịch khoá mới");
        }
        List<String> findings = new ArrayList<>();
        PeriodView period = repo.period(actor.tenantId(), bookKey,
                run.periodKey());
        if (period == null) {
            findings.add("Kỳ không tồn tại: " + run.periodKey());
        } else if (period.status() != PeriodStatus.OPEN) {
            findings.add("Kỳ " + run.periodKey() + " đang "
                    + period.status() + ", không đóng lại được");
        }
        if (repo.hasCompletedCloseRun(actor.tenantId(), bookKey,
                run.periodKey())) {
            findings.add("Kỳ " + run.periodKey()
                    + " đã có lần đóng kỳ hoàn tất");
        }
        if (period != null) {
            BigDecimal[] totals = repo.functionalTotals(actor.tenantId(),
                    bookKey, period.endsOn(), null);
            if (totals[0].compareTo(totals[1]) != 0) {
                findings.add("Cân đối phát sinh lệch theo "
                        + book.functionalCurrency() + ": debit "
                        + totals[0].toPlainString() + ", credit "
                        + totals[1].toPlainString());
            }
        }
        Map<String, DimensionView> dims = dimensionMap(actor, bookKey);
        for (ClosingRule rule : run.rules()) {
            for (String accountKey : List.of(rule.sourceAccountKey(),
                    rule.clearingAccountKey())) {
                AccountView account = repo.account(actor.tenantId(),
                        bookKey, accountKey);
                if (account == null || !account.active()) {
                    findings.add("Tài khoản chưa khai hoặc đã ngưng: "
                            + accountKey);
                }
            }
            if (rule.dimensionKey() != null) {
                DimensionView dim = dims.get(rule.dimensionKey());
                if (dim == null || !dim.active()) {
                    findings.add("Dimension chưa khai hoặc đã ngưng: "
                            + rule.dimensionKey());
                }
            }
        }
        // Chuỗi kết chuyển (911 -> 421) chỉ mô phỏng đúng khi mọi
        // luật nuôi tài khoản trung gian dùng cùng dimension.
        Map<String, String> fedByDimension = new HashMap<>();
        for (ClosingRule rule : run.rules()) {
            String dim = rule.dimensionKey() == null ? ""
                    : rule.dimensionKey();
            String previous = fedByDimension.putIfAbsent(
                    rule.clearingAccountKey(), dim);
            if (previous != null && !previous.equals(dim)) {
                findings.add("Tài khoản kết chuyển "
                        + rule.clearingAccountKey()
                        + " nhận từ nhiều dimension khác nhau");
            }
            String fed = fedByDimension.get(rule.sourceAccountKey());
            if (fed != null && !fed.equals(dim)) {
                findings.add("Luật kết chuyển " + rule.sourceAccountKey()
                        + " khác dimension với luật nuôi nó");
            }
        }
        List<JournalLineCmd> closingLines = List.of();
        if (findings.isEmpty()) {
            closingLines = closingLines(actor, book, run, findings);
        }
        if (findings.isEmpty() && !closingLines.isEmpty()) {
            if (closingLines.size() > JournalValidator.MAX_LINES) {
                findings.add("Journal kết chuyển vượt quá "
                        + JournalValidator.MAX_LINES + " chân");
            }
            for (DimensionView dim : dims.values()) {
                if (dim.active() && dim.requiredOnPost()
                        && closingLines.stream().anyMatch(line -> !line
                                .dimensions()
                                .containsKey(dim.dimensionKey()))) {
                    findings.add("Dimension bắt buộc " + dim.dimensionKey()
                            + " không có trên mọi chân kết chuyển");
                }
            }
            for (JournalLineCmd line : closingLines) {
                line.dimensions().forEach((key, value) -> {
                    if (!repo.dimensionValueActive(actor.tenantId(),
                            bookKey, key, value)) {
                        findings.add("Giá trị dimension đã ngưng: " + key
                                + "=" + value);
                    }
                });
            }
        }
        Instant now = Instant.now(clock);
        if (!findings.isEmpty()) {
            repo.updateCloseRun(actor.tenantId(), bookKey, run.runKey(),
                    CloseRunStatus.FAILED, findings, null, actor.userId(),
                    now);
            audit(actor, "ledger.close.failed", bookKey + "/" + run.runKey(),
                    String.join("; ", findings));
            return repo.closeRun(actor.tenantId(), bookKey, run.runKey())
                    .toView(bookKey);
        }
        UUID closingJournalId = null;
        if (!closingLines.isEmpty()) {
            PostJournalCmd closing = new PostJournalCmd(
                    "close:" + run.runKey(), JournalKind.CLOSING,
                    period.endsOn(), null, "period-close", run.runKey(),
                    "Kết chuyển đóng kỳ " + run.periodKey(),
                    "Đóng kỳ " + run.periodKey(), closingLines);
            JournalView posted = postLocked(actor, book, closing, null,
                    null);
            closingJournalId = posted.journalId();
        }
        transitionLocked(actor, bookKey, period, PeriodStatus.CLOSED,
                "Đóng kỳ " + run.runKey());
        if (run.lockAfterClose()) {
            PeriodView closed = repo.period(actor.tenantId(), bookKey,
                    run.periodKey());
            transitionLocked(actor, bookKey, closed, PeriodStatus.LOCKED,
                    "Khoá kỳ sau đóng " + run.runKey());
        }
        repo.updateCloseRun(actor.tenantId(), bookKey, run.runKey(),
                CloseRunStatus.COMPLETED, List.of(), closingJournalId,
                actor.userId(), now);
        audit(actor, "ledger.close.execute", bookKey + "/" + run.runKey(),
                "period=" + run.periodKey() + " journal="
                        + closingJournalId + " locked="
                        + run.lockAfterClose());
        return repo.closeRun(actor.tenantId(), bookKey, run.runKey())
                .toView(bookKey);
    }

    /**
     * Chân kết chuyển theo mô phỏng số dư: luật chạy theo thứ tự,
     * số dư tài khoản nguồn lấy từ DB cộng dồn các luật trước
     * (nên 511/632... -> 911 rồi 911 -> 421 đúng trong một journal).
     * Số dư debit dương: credit nguồn, debit trung gian; ngược lại
     * debit nguồn, credit trung gian. Số 0 bỏ qua.
     */
    private List<JournalLineCmd> closingLines(Actor actor, BookView book,
                                              CloseRunRow run,
                                              List<String> findings) {
        String bookKey = book.bookKey();
        Map<String, BigDecimal> simulated = new HashMap<>();
        Set<String> loaded = new HashSet<>();
        List<JournalLineCmd> lines = new ArrayList<>();
        for (ClosingRule rule : run.rules()) {
            loadSimulated(actor, bookKey, run.periodKey(),
                    rule.sourceAccountKey(), rule.dimensionKey(),
                    simulated, loaded);
            loadSimulated(actor, bookKey, run.periodKey(),
                    rule.clearingAccountKey(), rule.dimensionKey(),
                    simulated, loaded);
            List<String> valueKeys = simulated.keySet().stream()
                    .filter(key -> key.startsWith(rule.sourceAccountKey()
                            + "|" + nullSafe(rule.dimensionKey()) + "|"))
                    .map(key -> key.substring(key.lastIndexOf('|') + 1))
                    .sorted().toList();
            for (String valueKey : valueKeys) {
                String sourceKey = simKey(rule.sourceAccountKey(),
                        rule.dimensionKey(), valueKey);
                BigDecimal net = simulated.getOrDefault(sourceKey,
                        BigDecimal.ZERO);
                if (net.compareTo(BigDecimal.ZERO) == 0) {
                    continue;
                }
                Map<String, String> dimensions = rule.dimensionKey() == null
                        || valueKey.isEmpty() ? Map.of()
                                : Map.of(rule.dimensionKey(), valueKey);
                BigDecimal amount = net.abs();
                Side sourceSide = net.signum() > 0 ? Side.CREDIT
                        : Side.DEBIT;
                Side clearingSide = net.signum() > 0 ? Side.DEBIT
                        : Side.CREDIT;
                lines.add(new JournalLineCmd(rule.sourceAccountKey(),
                        sourceSide, amount, book.functionalCurrency(),
                        dimensions, "Kết chuyển " + run.periodKey()));
                lines.add(new JournalLineCmd(rule.clearingAccountKey(),
                        clearingSide, amount, book.functionalCurrency(),
                        dimensions, "Kết chuyển " + run.periodKey()));
                simulated.put(sourceKey, BigDecimal.ZERO);
                String clearingKey = simKey(rule.clearingAccountKey(),
                        rule.dimensionKey(), valueKey);
                simulated.merge(clearingKey, net, BigDecimal::add);
            }
        }
        return lines;
    }

    private void loadSimulated(Actor actor, String bookKey, String periodKey,
                               String accountKey, String dimensionKey,
                               Map<String, BigDecimal> simulated,
                               Set<String> loaded) {
        String loadKey = accountKey + "|" + nullSafe(dimensionKey);
        if (!loaded.add(loadKey)) {
            return;
        }
        for (Object[] row : repo.accountPeriodNet(actor.tenantId(), bookKey,
                accountKey, periodKey, dimensionKey)) {
            String valueKey = row[0] == null ? "" : (String) row[0];
            simulated.put(simKey(accountKey, dimensionKey, valueKey),
                    (BigDecimal) row[1]);
        }
    }

    private static String simKey(String accountKey, String dimensionKey,
                                 String valueKey) {
        return accountKey + "|" + nullSafe(dimensionKey) + "|" + valueKey;
    }

    private void transitionLocked(Actor actor, String bookKey,
                                  PeriodView period, PeriodStatus target,
                                  String reason) {
        JournalValidator.validateTransition(period.status(), target, reason);
        int updated = repo.updatePeriodStatus(actor.tenantId(), bookKey,
                period.periodKey(), target, period.version(),
                actor.userId(), Instant.now(clock), false);
        if (updated == 0) {
            throw new LedgerException(LedgerException.VERSION_CONFLICT,
                    409, "Kỳ đã thay đổi, tải lại trước khi thao tác");
        }
        repo.insertPeriodEvent(actor.tenantId(), bookKey, period.periodKey(),
                period.status(), target, actor.userId(), reason,
                Instant.now(clock));
        audit(actor, "ledger.period." + target.name().toLowerCase(),
                bookKey + "/" + period.periodKey(),
                period.status() + "->" + target);
    }

    private void validateClosingRules(List<ClosingRule> rules) {
        Set<String> seen = new HashSet<>();
        for (ClosingRule rule : rules) {
            if (rule == null) {
                throw LedgerException.validation("Luật kết chuyển trống");
            }
            JournalValidator.requireKey(rule.sourceAccountKey(),
                    "Tài khoản nguồn");
            JournalValidator.requireKey(rule.clearingAccountKey(),
                    "Tài khoản kết chuyển");
            if (rule.sourceAccountKey().equals(rule.clearingAccountKey())) {
                throw LedgerException.validation(
                        "Tài khoản nguồn trùng tài khoản kết chuyển: "
                                + rule.sourceAccountKey());
            }
            if (rule.dimensionKey() != null) {
                JournalValidator.requireKey(rule.dimensionKey(),
                        "Dimension");
            }
            if (!seen.add(rule.sourceAccountKey() + "|"
                    + nullSafe(rule.dimensionKey()))) {
                throw LedgerException.validation(
                        "Luật kết chuyển trùng tài khoản nguồn: "
                                + rule.sourceAccountKey());
            }
        }
    }

    private static String closeRunPayload(CloseRunCmd cmd) {
        StringBuilder sb = new StringBuilder();
        sb.append(cmd.periodKey()).append('|').append(cmd.scheduledFor())
                .append('|').append(cmd.lockAfterClose());
        for (ClosingRule rule : cmd.rules()) {
            sb.append('\n').append(rule.sourceAccountKey()).append('>')
                    .append(rule.clearingAccountKey()).append('>')
                    .append(nullSafe(rule.dimensionKey()));
        }
        return sb.toString();
    }

    @Override
    public DimensionReportView dimensionReport(Actor actor, String bookKey,
                                               String dimensionKey,
                                               LocalDate asOfDate,
                                               String periodKey) {
        gate.require(actor, bookKey, LedgerPermissions.BALANCE_VIEW);
        BookView book = requireBook(actor, bookKey);
        JournalValidator.requireKey(dimensionKey, "Dimension");
        DimensionView dim = dimensionMap(actor, bookKey).get(dimensionKey);
        if (dim == null) {
            throw new LedgerException(LedgerException.DIMENSION_UNKNOWN,
                    422, "Dimension chưa khai: " + dimensionKey);
        }
        if (dim.sensitive()) {
            gate.require(actor, bookKey,
                    LedgerPermissions.DIMENSION_SENSITIVE);
        }
        if (periodKey != null && repo.period(actor.tenantId(), bookKey,
                periodKey) == null) {
            throw LedgerException.notFound("kỳ");
        }
        List<DimensionReportRow> rows = repo.dimensionReport(
                actor.tenantId(), bookKey, dimensionKey, asOfDate, periodKey);
        BigDecimal totalDebit = BigDecimal.ZERO;
        BigDecimal totalCredit = BigDecimal.ZERO;
        for (DimensionReportRow row : rows) {
            totalDebit = totalDebit.add(row.debitTotal());
            totalCredit = totalCredit.add(row.creditTotal());
        }
        BigDecimal[] trial = repo.functionalTotals(actor.tenantId(), bookKey,
                asOfDate, periodKey);
        boolean reconciled = totalDebit.compareTo(trial[0]) == 0
                && totalCredit.compareTo(trial[1]) == 0;
        return new DimensionReportView(bookKey, dimensionKey,
                book.functionalCurrency(), asOfDate, periodKey, rows,
                totalDebit, totalCredit, trial[0], trial[1], reconciled);
    }

    @Override
    @Transactional
    public TemplatePackView applyTemplatePack(Actor actor, String packKey,
                                              TemplatePackApplyCmd cmd) {
        if (cmd == null) {
            throw LedgerException.validation("Thiếu sách đích");
        }
        gate.require(actor, cmd.bookKey(), LedgerPermissions.BOOK_UPDATE);
        gate.require(actor, cmd.bookKey(),
                LedgerPermissions.ACCOUNT_UPDATE);
        gate.require(actor, cmd.bookKey(),
                LedgerPermissions.DIMENSION_UPDATE);
        JournalValidator.requireKey(cmd.bookKey(), "Sổ");
        LedgerTemplatePackLoader.Pack pack = packs.load(packKey);
        BookView book = repo.book(actor.tenantId(), cmd.bookKey());
        if (book == null) {
            String name = cmd.bookName() == null || cmd.bookName().isBlank()
                    ? pack.name() : cmd.bookName();
            JournalValidator.requireText(name, "Tên sổ", 512);
            repo.insertBook(actor.tenantId(), cmd.bookKey(), name,
                    pack.functionalCurrency(), actor.userId(),
                    Instant.now(clock));
            book = repo.book(actor.tenantId(), cmd.bookKey());
        } else if (!pack.functionalCurrency()
                .equals(book.functionalCurrency())) {
            throw new LedgerException(LedgerException.VERSION_CONFLICT, 409,
                    "Sổ dùng functional currency " + book.functionalCurrency()
                            + ", gói dùng " + pack.functionalCurrency());
        }
        int accountsCreated = 0;
        int accountsSkipped = 0;
        for (LedgerTemplatePackLoader.PackAccount account : pack
                .accounts()) {
            if (repo.account(actor.tenantId(), cmd.bookKey(),
                    account.accountKey()) != null) {
                accountsSkipped++;
                continue;
            }
            repo.upsertAccount(actor.tenantId(), cmd.bookKey(),
                    account.accountKey(), account.name(),
                    account.normalSide(), true);
            accountsCreated++;
        }
        Map<String, DimensionView> existingDims = dimensionMap(actor,
                cmd.bookKey());
        int dimensionsCreated = 0;
        int dimensionsSkipped = 0;
        for (LedgerTemplatePackLoader.PackDimension dimension : pack
                .dimensions()) {
            if (existingDims.containsKey(dimension.dimensionKey())) {
                dimensionsSkipped++;
                continue;
            }
            repo.upsertDimension(actor.tenantId(), cmd.bookKey(),
                    dimension.dimensionKey(), dimension.name(),
                    dimension.requiredOnPost(), dimension.sensitive(), true);
            dimensionsCreated++;
        }
        audit(actor, "ledger.template-pack.apply",
                cmd.bookKey() + "/" + packKey,
                "accounts=" + accountsCreated + "/" + accountsSkipped
                        + " dimensions=" + dimensionsCreated + "/"
                        + dimensionsSkipped);
        return new TemplatePackView(packKey, cmd.bookKey(),
                book.functionalCurrency(), accountsCreated, accountsSkipped,
                dimensionsCreated, dimensionsSkipped, pack.closingRules());
    }

    // --- lõi ghi ---

    private JournalView post(Actor actor, String bookKey, PostJournalCmd cmd,
                             String templateKey, UUID reversalOf) {
        JournalValidator.validatePost(cmd);
        BookView book = lockBook(actor, bookKey);
        return postLocked(actor, book, cmd, templateKey, reversalOf);
    }

    private JournalView postLocked(Actor actor, BookView book,
                                   PostJournalCmd cmd, String templateKey,
                                   UUID reversalOf) {
        String bookKey = book.bookKey();
        String payloadHash = sha256(canonicalPayload(cmd, templateKey,
                reversalOf));
        JournalRow existing = repo.journalByIdempotency(actor.tenantId(),
                bookKey, cmd.idempotencyKey());
        if (existing != null) {
            if (payloadHash.equals(existing.payloadHash())) {
                return view(actor, bookKey, existing);
            }
            throw idempotencyConflict();
        }
        // Cân bằng theo functional currency của sách, fail-closed:
        // chân ngoại tệ thiếu tỷ giá hoặc lệch quy đổi đều chặn.
        JournalValidator.validateLines(cmd.lines(),
                book.functionalCurrency());
        PeriodView period = repo.periodForDate(actor.tenantId(), bookKey,
                cmd.effectiveDate());
        if (period == null) {
            throw new LedgerException(LedgerException.PERIOD_NOT_OPEN, 422,
                    "Ngày hiệu lực không thuộc kỳ nào của sổ");
        }
        if (period.status() != PeriodStatus.OPEN) {
            throw new LedgerException(LedgerException.PERIOD_NOT_OPEN, 422,
                    "Kỳ " + period.periodKey() + " đang "
                            + period.status() + ", không ghi được");
        }
        validateAccountsAndDimensions(actor, bookKey, cmd.lines());
        LocalDate posting = cmd.postingDate() == null
                ? LocalDate.now(clock) : cmd.postingDate();
        long seq = book.lastSeq() + 1;
        UUID id = UUID.randomUUID();
        Instant now = Instant.now(clock);
        List<JournalLineView> lines = new ArrayList<>();
        for (int i = 0; i < cmd.lines().size(); i++) {
            JournalLineCmd line = cmd.lines().get(i);
            lines.add(new JournalLineView(i + 1, line.accountKey(),
                    line.side(), line.amount(), line.currency(),
                    line.dimensions(), line.memo(), line.exchangeRate(),
                    JournalValidator.functionalAmount(line,
                            book.functionalCurrency())));
        }
        JournalRow row = new JournalRow(id, seq, cmd.kind(), reversalOf,
                period.periodKey(), cmd.effectiveDate(), posting,
                cmd.sourceType(), cmd.sourceId(), cmd.memo(), cmd.reason(),
                templateKey, actor.userId(), cmd.idempotencyKey(),
                payloadHash, null, book.lastHash(), now);
        String hash = entryHash(book.lastHash(), canonical(row, lines));
        row = new JournalRow(id, seq, cmd.kind(), reversalOf,
                period.periodKey(), cmd.effectiveDate(), posting,
                cmd.sourceType(), cmd.sourceId(), cmd.memo(), cmd.reason(),
                templateKey, actor.userId(), cmd.idempotencyKey(),
                payloadHash, hash, book.lastHash(), now);
        repo.insertJournal(actor.tenantId(), bookKey, row, lines);
        repo.advanceHead(actor.tenantId(), bookKey, seq, hash);
        audit(actor, "ledger.journal.post", bookKey + "/" + id,
                "seq=" + seq + " kind=" + cmd.kind());
        return view(actor, bookKey, row);
    }

    private void validateAccountsAndDimensions(Actor actor, String bookKey,
                                               List<JournalLineCmd> lines) {
        Map<String, DimensionView> dims = dimensionMap(actor, bookKey);
        for (JournalLineCmd line : lines) {
            AccountView account = repo.account(actor.tenantId(), bookKey,
                    line.accountKey());
            if (account == null || !account.active()) {
                throw LedgerException.validation(
                        "Tài khoản chưa khai hoặc đã ngưng: "
                                + line.accountKey());
            }
            for (DimensionView dim : dims.values()) {
                if (dim.active() && dim.requiredOnPost()
                        && !line.dimensions()
                                .containsKey(dim.dimensionKey())) {
                    throw new LedgerException(
                            LedgerException.DIMENSION_REQUIRED, 422,
                            "Thiếu dimension bắt buộc: "
                                    + dim.dimensionKey());
                }
            }
            for (Map.Entry<String, String> entry
                    : line.dimensions().entrySet()) {
                DimensionView dim = dims.get(entry.getKey());
                if (dim == null || !dim.active()) {
                    throw new LedgerException(
                            LedgerException.DIMENSION_UNKNOWN, 422,
                            "Dimension chưa khai hoặc đã ngưng: "
                                    + entry.getKey());
                }
                if (!repo.dimensionValueActive(actor.tenantId(), bookKey,
                        entry.getKey(), entry.getValue())) {
                    throw new LedgerException(
                            LedgerException.DIMENSION_UNKNOWN, 422,
                            "Giá trị dimension chưa khai hoặc đã ngưng: "
                                    + entry.getKey() + "=" + entry.getValue());
                }
            }
        }
    }

    private Map<String, DimensionView> dimensionMap(Actor actor,
                                                    String bookKey) {
        Map<String, DimensionView> map = new LinkedHashMap<>();
        for (DimensionView dim : repo.dimensions(actor.tenantId(), bookKey)) {
            map.put(dim.dimensionKey(), dim);
        }
        return map;
    }

    private JournalView view(Actor actor, String bookKey, JournalRow row) {
        List<JournalLineView> lines = repo.lines(row.id());
        Map<String, DimensionView> dims = dimensionMap(actor, bookKey);
        boolean sensitiveAllowed = gate.allowed(actor, bookKey,
                LedgerPermissions.DIMENSION_SENSITIVE);
        if (!sensitiveAllowed) {
            lines = lines.stream().map(line -> {
                Map<String, String> masked = new LinkedHashMap<>();
                line.dimensions().forEach((key, value) -> {
                    DimensionView dim = dims.get(key);
                    masked.put(key, dim != null && dim.sensitive()
                            ? MASK : value);
                });
                return new JournalLineView(line.lineNo(), line.accountKey(),
                        line.side(), line.amount(), line.currency(), masked,
                        line.memo(), line.exchangeRate(),
                        line.functionalAmount());
            }).toList();
        }
        return repo.toView(actor.tenantId(), bookKey, row, lines);
    }

    private BookView requireBook(Actor actor, String bookKey) {
        JournalValidator.requireKey(bookKey, "Sổ");
        BookView book = repo.book(actor.tenantId(), bookKey);
        if (book == null) {
            throw LedgerException.notFound("sổ");
        }
        return book;
    }

    private BookView lockBook(Actor actor, String bookKey) {
        JournalValidator.requireKey(bookKey, "Sổ");
        BookView book = repo.lockBook(actor.tenantId(), bookKey);
        if (book == null) {
            throw LedgerException.notFound("sổ");
        }
        return book;
    }

    private LedgerException idempotencyConflict() {
        return new LedgerException(LedgerException.IDEMPOTENCY_CONFLICT,
                409, "Khoá idempotency đã dùng cho journal khác");
    }

    private void audit(Actor actor, String action, String resourceId,
                       String detail) {
        if (audit == null) {
            return;
        }
        audit.recordInCallerTransaction(AuditTrail.AuditEvent.user(
                actor.tenantId(), "ledger", action, actor.userId(),
                "ledger", resourceId, "SUCCESS", detail)
                .withContext(AuditTrail.Context.of("ledger", "ledger")));
    }

    // --- canonical / hash ---

    static String canonicalPayload(PostJournalCmd cmd, String templateKey,
                                   UUID reversalOf) {
        StringBuilder sb = new StringBuilder();
        sb.append(cmd.kind()).append('|').append(cmd.effectiveDate())
                .append('|').append(cmd.postingDate()).append('|')
                .append(nullSafe(cmd.sourceType())).append('|')
                .append(nullSafe(cmd.sourceId())).append('|')
                .append(nullSafe(cmd.memo())).append('|')
                .append(nullSafe(cmd.reason())).append('|')
                .append(nullSafe(templateKey)).append('|')
                .append(reversalOf == null ? "" : reversalOf);
        for (JournalLineCmd line : cmd.lines()) {
            sb.append('\n').append(line.accountKey()).append('|')
                    .append(line.side()).append('|')
                    .append(line.amount() == null ? ""
                            : line.amount().stripTrailingZeros()
                                    .toPlainString())
                    .append('|').append(line.currency()).append('|')
                    .append(new TreeMap<>(line.dimensions())).append('|')
                    .append(nullSafe(line.memo()));
            if (line.exchangeRate() != null) {
                sb.append('|').append(line.exchangeRate()
                        .stripTrailingZeros().toPlainString());
            }
        }
        return sb.toString();
    }

    static String canonical(JournalRow row, List<JournalLineView> lines) {
        StringBuilder sb = new StringBuilder();
        sb.append(row.seq()).append('|').append(row.kind()).append('|')
                .append(row.periodKey()).append('|')
                .append(row.effectiveDate()).append('|')
                .append(row.postingDate()).append('|')
                .append(nullSafe(row.sourceType())).append('|')
                .append(nullSafe(row.sourceId())).append('|')
                .append(nullSafe(row.memo())).append('|')
                .append(nullSafe(row.reason())).append('|')
                .append(nullSafe(row.templateKey())).append('|')
                .append(row.reversalOf() == null ? "" : row.reversalOf())
                .append('|').append(row.actorId()).append('|')
                .append(row.idempotencyKey());
        for (JournalLineView line : lines) {
            sb.append('\n').append(line.lineNo()).append('|')
                    .append(line.accountKey()).append('|').append(line.side())
                    .append('|')
                    .append(line.amount().stripTrailingZeros()
                            .toPlainString())
                    .append('|').append(line.currency()).append('|')
                    .append(new TreeMap<>(line.dimensions())).append('|')
                    .append(nullSafe(line.memo()));
            if (line.exchangeRate() != null) {
                sb.append('|').append(line.exchangeRate()
                        .stripTrailingZeros().toPlainString()).append('|')
                        .append(line.functionalAmount()
                                .stripTrailingZeros().toPlainString());
            }
        }
        return sb.toString();
    }

    static String entryHash(String prevHash, String canonical) {
        return sha256((prevHash == null ? "" : prevHash) + "\n" + canonical);
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
