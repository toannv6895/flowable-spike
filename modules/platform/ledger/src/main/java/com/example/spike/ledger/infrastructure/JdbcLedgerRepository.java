package com.example.spike.ledger.infrastructure;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.example.spike.ledger.api.LedgerApi.AccountView;
import com.example.spike.ledger.api.LedgerApi.BalanceRow;
import com.example.spike.ledger.api.LedgerApi.CloseRunStatus;
import com.example.spike.ledger.api.LedgerApi.CloseRunView;
import com.example.spike.ledger.api.LedgerApi.ClosingRule;
import com.example.spike.ledger.api.LedgerApi.DimensionReportRow;
import com.example.spike.ledger.api.LedgerApi.BookView;
import com.example.spike.ledger.api.LedgerApi.DimensionValueView;
import com.example.spike.ledger.api.LedgerApi.DimensionView;
import com.example.spike.ledger.api.LedgerApi.JournalKind;
import com.example.spike.ledger.api.LedgerApi.JournalLineView;
import com.example.spike.ledger.api.LedgerApi.JournalView;
import com.example.spike.ledger.api.LedgerApi.PeriodEventView;
import com.example.spike.ledger.api.LedgerApi.PeriodStatus;
import com.example.spike.ledger.api.LedgerApi.PeriodView;
import com.example.spike.ledger.api.LedgerApi.Side;
import com.example.spike.ledger.api.LedgerApi.TemplateLineCmd;
import com.example.spike.ledger.api.LedgerApi.TemplateView;

/**
 * Persistence JDBC thuần của ledger. Số dư luôn suy từ
 * {@code ledger_journal_line}; không bảng số dư sửa được. Khoá
 * hàng sách ({@code select ... for update}) tuần tự hoá ghi
 * journal/kỳ trong một sách, giữ seq gapless + hash chain.
 */
@Repository
public class JdbcLedgerRepository {

    private final JdbcTemplate jdbc;

    public JdbcLedgerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // --- sách ---

    public void insertBook(String tenant, String bookKey, String name,
                           String functionalCurrency, String actor,
                           Instant now) {
        jdbc.update("insert into ledger_book (tenant_id, book_key, name,"
                + " functional_currency, last_seq, last_hash, created_by,"
                + " created_at) values (?,?,?,?,0,null,?,?)",
                tenant, bookKey, name, functionalCurrency, actor,
                Timestamp.from(now));
    }

    private String bookSelect() {
        return "select book_key, name, functional_currency, last_seq,"
                + " last_hash, created_at from ledger_book";
    }

    private BookView bookRow(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        return new BookView(rs.getString(1), rs.getString(2),
                rs.getString(3), rs.getLong(4), rs.getString(5),
                rs.getTimestamp(6).toInstant());
    }

    public BookView book(String tenant, String bookKey) {
        List<BookView> rows = jdbc.query(bookSelect()
                        + " where tenant_id=? and book_key=?",
                (rs, i) -> bookRow(rs), tenant, bookKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<BookView> books(String tenant) {
        return jdbc.query(bookSelect()
                        + " where tenant_id=? order by book_key",
                (rs, i) -> bookRow(rs), tenant);
    }

    /** Khoá hàng sách trong transaction hiện tại; null nếu không có sách. */
    public BookView lockBook(String tenant, String bookKey) {
        List<BookView> rows = jdbc.query(bookSelect()
                        + " where tenant_id=? and book_key=? for update",
                (rs, i) -> bookRow(rs), tenant, bookKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void advanceHead(String tenant, String bookKey, long seq,
                            String hash) {
        jdbc.update("update ledger_book set last_seq=?, last_hash=?"
                + " where tenant_id=? and book_key=?",
                seq, hash, tenant, bookKey);
    }

    // --- định nghĩa ---

    public void upsertAccount(String tenant, String bookKey,
                              String accountKey, String name, Side side,
                              boolean active) {
        int updated = jdbc.update("update ledger_account set name=?,"
                + " normal_side=?, active=? where tenant_id=? and book_key=?"
                + " and account_key=?",
                name, side.name(), active, tenant, bookKey, accountKey);
        if (updated == 0) {
            jdbc.update("insert into ledger_account (tenant_id, book_key,"
                    + " account_key, name, normal_side, active)"
                    + " values (?,?,?,?,?,?)",
                    tenant, bookKey, accountKey, name, side.name(), active);
        }
    }

    public List<AccountView> accounts(String tenant, String bookKey) {
        return jdbc.query("select account_key, name, normal_side, active"
                + " from ledger_account where tenant_id=? and book_key=?"
                + " order by account_key",
                (rs, i) -> new AccountView(bookKey, rs.getString(1),
                        rs.getString(2), Side.valueOf(rs.getString(3)),
                        rs.getBoolean(4)),
                tenant, bookKey);
    }

    public AccountView account(String tenant, String bookKey,
                               String accountKey) {
        List<AccountView> rows = jdbc.query(
                "select account_key, name, normal_side, active"
                        + " from ledger_account where tenant_id=?"
                        + " and book_key=? and account_key=?",
                (rs, i) -> new AccountView(bookKey, rs.getString(1),
                        rs.getString(2), Side.valueOf(rs.getString(3)),
                        rs.getBoolean(4)),
                tenant, bookKey, accountKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void upsertDimension(String tenant, String bookKey, String key,
                                String name, boolean required,
                                boolean sensitive, boolean active) {
        int updated = jdbc.update("update ledger_dimension set name=?,"
                + " required_on_post=?, sensitive=?, active=?"
                + " where tenant_id=? and book_key=? and dimension_key=?",
                name, required, sensitive, active, tenant, bookKey, key);
        if (updated == 0) {
            jdbc.update("insert into ledger_dimension (tenant_id, book_key,"
                    + " dimension_key, name, required_on_post, sensitive,"
                    + " active) values (?,?,?,?,?,?,?)",
                    tenant, bookKey, key, name, required, sensitive, active);
        }
    }

    public List<DimensionView> dimensions(String tenant, String bookKey) {
        return jdbc.query("select dimension_key, name, required_on_post,"
                + " sensitive, active from ledger_dimension"
                + " where tenant_id=? and book_key=? order by dimension_key",
                (rs, i) -> new DimensionView(bookKey, rs.getString(1),
                        rs.getString(2), rs.getBoolean(3), rs.getBoolean(4),
                        rs.getBoolean(5)),
                tenant, bookKey);
    }

    public void upsertDimensionValue(String tenant, String bookKey,
                                     String dimensionKey, String valueKey,
                                     String name, boolean active) {
        int updated = jdbc.update("update ledger_dimension_value set name=?,"
                + " active=? where tenant_id=? and book_key=?"
                + " and dimension_key=? and value_key=?",
                name, active, tenant, bookKey, dimensionKey, valueKey);
        if (updated == 0) {
            jdbc.update("insert into ledger_dimension_value (tenant_id,"
                    + " book_key, dimension_key, value_key, name, active)"
                    + " values (?,?,?,?,?,?)",
                    tenant, bookKey, dimensionKey, valueKey, name, active);
        }
    }

    public List<DimensionValueView> dimensionValues(String tenant,
                                                    String bookKey,
                                                    String dimensionKey) {
        return jdbc.query("select dimension_key, value_key, name, active"
                + " from ledger_dimension_value where tenant_id=?"
                + " and book_key=? and dimension_key=? order by value_key",
                (rs, i) -> new DimensionValueView(bookKey, rs.getString(1),
                        rs.getString(2), rs.getString(3), rs.getBoolean(4)),
                tenant, bookKey, dimensionKey);
    }

    public boolean dimensionValueActive(String tenant, String bookKey,
                                        String dimensionKey,
                                        String valueKey) {
        Integer count = jdbc.queryForObject(
                "select count(*) from ledger_dimension_value"
                        + " where tenant_id=? and book_key=?"
                        + " and dimension_key=? and value_key=?"
                        + " and active=true",
                Integer.class, tenant, bookKey, dimensionKey, valueKey);
        return count != null && count > 0;
    }

    // --- kỳ ---

    public void insertPeriod(String tenant, String bookKey, String periodKey,
                             LocalDate startsOn, LocalDate endsOn) {
        jdbc.update("insert into ledger_period (tenant_id, book_key,"
                + " period_key, starts_on, ends_on, status, version,"
                + " reopen_count) values (?,?,?,?,?,'OPEN',0,0)",
                tenant, bookKey, periodKey, Date.valueOf(startsOn),
                Date.valueOf(endsOn));
    }

    public List<PeriodView> periods(String tenant, String bookKey) {
        return jdbc.query(periodSelect() + " where tenant_id=? and book_key=?"
                + " order by starts_on, period_key",
                (rs, i) -> periodRow(bookKey, rs), tenant, bookKey);
    }

    public PeriodView period(String tenant, String bookKey,
                             String periodKey) {
        List<PeriodView> rows = jdbc.query(periodSelect()
                + " where tenant_id=? and book_key=? and period_key=?",
                (rs, i) -> periodRow(bookKey, rs), tenant, bookKey,
                periodKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public PeriodView periodForDate(String tenant, String bookKey,
                                    LocalDate date) {
        List<PeriodView> rows = jdbc.query(periodSelect()
                + " where tenant_id=? and book_key=? and starts_on<=?"
                + " and ends_on>=? order by starts_on",
                (rs, i) -> periodRow(bookKey, rs), tenant, bookKey,
                Date.valueOf(date), Date.valueOf(date));
        return rows.isEmpty() ? null : rows.get(0);
    }

    public boolean periodOverlaps(String tenant, String bookKey,
                                  LocalDate startsOn, LocalDate endsOn) {
        Integer count = jdbc.queryForObject(
                "select count(*) from ledger_period where tenant_id=?"
                        + " and book_key=? and starts_on<=? and ends_on>=?",
                Integer.class, tenant, bookKey, Date.valueOf(endsOn),
                Date.valueOf(startsOn));
        return count != null && count > 0;
    }

    public int updatePeriodStatus(String tenant, String bookKey,
                                  String periodKey, PeriodStatus target,
                                  long expectedVersion, String actor,
                                  Instant now, boolean reopen) {
        String stamp = switch (target) {
            case CLOSED -> ", closed_by=?, closed_at=?";
            case LOCKED -> ", locked_by=?, locked_at=?";
            case OPEN -> "";
        };
        List<Object> args = new ArrayList<>(List.of(target.name(),
                reopen ? 1 : 0));
        if (!stamp.isEmpty()) {
            args.add(actor);
            args.add(Timestamp.from(now));
        }
        args.add(tenant);
        args.add(bookKey);
        args.add(periodKey);
        args.add(expectedVersion);
        return jdbc.update("update ledger_period set status=?,"
                + " version=version+1, reopen_count=reopen_count+?" + stamp
                + " where tenant_id=? and book_key=? and period_key=?"
                + " and version=?", args.toArray());
    }

    public void insertPeriodEvent(String tenant, String bookKey,
                                  String periodKey, PeriodStatus from,
                                  PeriodStatus target, String actor,
                                  String reason, Instant now) {
        jdbc.update("insert into ledger_period_event (id, tenant_id,"
                + " book_key, period_key, from_status, to_status, actor_id,"
                + " reason, created_at) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), tenant, bookKey, periodKey,
                from.name(), target.name(), actor, reason,
                Timestamp.from(now));
    }

    public List<PeriodEventView> periodEvents(String tenant, String bookKey,
                                              String periodKey) {
        return jdbc.query("select period_key, from_status, to_status,"
                + " actor_id, reason, created_at from ledger_period_event"
                + " where tenant_id=? and book_key=? and period_key=?"
                + " order by created_at, id",
                (rs, i) -> new PeriodEventView(rs.getString(1),
                        PeriodStatus.valueOf(rs.getString(2)),
                        PeriodStatus.valueOf(rs.getString(3)),
                        rs.getString(4), rs.getString(5),
                        rs.getTimestamp(6).toInstant()),
                tenant, bookKey, periodKey);
    }

    private String periodSelect() {
        return "select period_key, starts_on, ends_on, status, version,"
                + " reopen_count, closed_by, closed_at, locked_by, locked_at"
                + " from ledger_period";
    }

    private PeriodView periodRow(String bookKey, java.sql.ResultSet rs)
            throws java.sql.SQLException {
        Timestamp closedAt = rs.getTimestamp(8);
        Timestamp lockedAt = rs.getTimestamp(10);
        return new PeriodView(bookKey, rs.getString(1),
                rs.getDate(2).toLocalDate(), rs.getDate(3).toLocalDate(),
                PeriodStatus.valueOf(rs.getString(4)), rs.getLong(5),
                rs.getInt(6), rs.getString(7),
                closedAt == null ? null : closedAt.toInstant(),
                rs.getString(9),
                lockedAt == null ? null : lockedAt.toInstant());
    }

    // --- mẫu ---

    public void upsertTemplate(String tenant, String bookKey,
                               TemplateView view) {
        String lines = encodeTemplateLines(view.lines());
        String required = String.join(",", view.requiredDimensionKeys());
        int updated = jdbc.update("update ledger_template set name=?,"
                + " active=?, lines_text=?, required_dimensions=?"
                + " where tenant_id=? and book_key=? and template_key=?",
                view.name(), view.active(), lines, required, tenant, bookKey,
                view.templateKey());
        if (updated == 0) {
            jdbc.update("insert into ledger_template (tenant_id, book_key,"
                    + " template_key, name, active, lines_text,"
                    + " required_dimensions) values (?,?,?,?,?,?,?)",
                    tenant, bookKey, view.templateKey(), view.name(),
                    view.active(), lines, required);
        }
    }

    public List<TemplateView> templates(String tenant, String bookKey) {
        return jdbc.query("select template_key, name, active, lines_text,"
                + " required_dimensions from ledger_template"
                + " where tenant_id=? and book_key=? order by template_key",
                (rs, i) -> templateRow(bookKey, rs), tenant, bookKey);
    }

    public TemplateView template(String tenant, String bookKey,
                                 String templateKey) {
        List<TemplateView> rows = jdbc.query(
                "select template_key, name, active, lines_text,"
                        + " required_dimensions from ledger_template"
                        + " where tenant_id=? and book_key=?"
                        + " and template_key=?",
                (rs, i) -> templateRow(bookKey, rs), tenant, bookKey,
                templateKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private TemplateView templateRow(String bookKey, java.sql.ResultSet rs)
            throws java.sql.SQLException {
        String required = rs.getString(5);
        return new TemplateView(bookKey, rs.getString(1), rs.getString(2),
                rs.getBoolean(3), decodeTemplateLines(rs.getString(4)),
                required == null || required.isBlank() ? List.of()
                        : List.of(required.split(",")));
    }

    static String encodeTemplateLines(List<TemplateLineCmd> lines) {
        List<String> parts = new ArrayList<>();
        for (TemplateLineCmd line : lines) {
            parts.add(line.accountKey() + "|" + line.side().name() + "|"
                    + line.currency() + "|"
                    + (line.fixedAmount() == null ? ""
                            : line.fixedAmount().toPlainString())
                    + "|" + line.amountFromInput() + "|"
                    + (line.exchangeRate() == null ? ""
                            : line.exchangeRate().toPlainString()));
        }
        return String.join(";", parts);
    }

    static List<TemplateLineCmd> decodeTemplateLines(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<TemplateLineCmd> lines = new ArrayList<>();
        for (String part : text.split(";")) {
            String[] f = part.split("\\|", -1);
            lines.add(new TemplateLineCmd(f[0], Side.valueOf(f[1]), f[2],
                    f[3].isBlank() ? null : new BigDecimal(f[3]),
                    Boolean.parseBoolean(f[4]),
                    f.length > 5 && !f[5].isBlank() ? new BigDecimal(f[5])
                            : null));
        }
        return lines;
    }

    // --- journal ---

    public record JournalRow(UUID id, long seq, JournalKind kind,
                             UUID reversalOf, String periodKey,
                             LocalDate effectiveDate, LocalDate postingDate,
                             String sourceType, String sourceId, String memo,
                             String reason, String templateKey,
                             String actorId, String idempotencyKey,
                             String payloadHash, String entryHash,
                             String prevHash, Instant createdAt) {
    }

    public JournalRow journalByIdempotency(String tenant, String bookKey,
                                           String idempotencyKey) {
        List<JournalRow> rows = jdbc.query(journalSelect()
                + " where tenant_id=? and book_key=? and idempotency_key=?",
                (rs, i) -> journalRow(rs), tenant, bookKey, idempotencyKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public JournalRow journalById(String tenant, String bookKey, UUID id) {
        List<JournalRow> rows = jdbc.query(journalSelect()
                + " where tenant_id=? and book_key=? and id=?",
                (rs, i) -> journalRow(rs), tenant, bookKey, id.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    public UUID reversedBy(String tenant, String bookKey, UUID journalId) {
        List<String> rows = jdbc.query(
                "select id from ledger_journal where tenant_id=?"
                        + " and book_key=? and reversal_of=?",
                (rs, i) -> rs.getString(1), tenant, bookKey,
                journalId.toString());
        return rows.isEmpty() ? null : UUID.fromString(rows.get(0));
    }

    public void insertJournal(String tenant, String bookKey, JournalRow row,
                              List<JournalLineView> lines) {
        jdbc.update("insert into ledger_journal (id, seq, tenant_id,"
                + " book_key, kind, period_key, effective_date, posting_date,"
                + " source_type, source_id, memo, reason, template_key,"
                + " reversal_of, idempotency_key, payload_hash, prev_hash,"
                + " entry_hash, actor_id, created_at)"
                + " values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                row.id().toString(), row.seq(), tenant, bookKey,
                row.kind().name(), row.periodKey(),
                Date.valueOf(row.effectiveDate()),
                Date.valueOf(row.postingDate()), row.sourceType(),
                row.sourceId(), row.memo(), row.reason(), row.templateKey(),
                row.reversalOf() == null ? null : row.reversalOf().toString(),
                row.idempotencyKey(), row.payloadHash(), row.prevHash(),
                row.entryHash(), row.actorId(),
                Timestamp.from(row.createdAt()));
        for (JournalLineView line : lines) {
            jdbc.update("insert into ledger_journal_line (journal_id,"
                    + " line_no, tenant_id, book_key, account_key, side,"
                    + " amount, currency, exchange_rate, functional_amount,"
                    + " dimensions_text, memo)"
                    + " values (?,?,?,?,?,?,?,?,?,?,?,?)",
                    row.id().toString(), line.lineNo(), tenant, bookKey,
                    line.accountKey(), line.side().name(), line.amount(),
                    line.currency(), line.exchangeRate(),
                    line.functionalAmount(),
                    encodeDimensions(line.dimensions()), line.memo());
            for (Map.Entry<String, String> dim
                    : line.dimensions().entrySet()) {
                jdbc.update("insert into ledger_journal_line_dimension"
                        + " (tenant_id, book_key, journal_id, line_no,"
                        + " dimension_key, value_key) values (?,?,?,?,?,?)",
                        tenant, bookKey, row.id().toString(), line.lineNo(),
                        dim.getKey(), dim.getValue());
            }
        }
    }

    public List<JournalLineView> lines(UUID journalId) {
        return jdbc.query("select line_no, account_key, side, amount,"
                + " currency, dimensions_text, memo, exchange_rate,"
                + " coalesce(functional_amount, amount)"
                + " from ledger_journal_line where journal_id=?"
                + " order by line_no",
                (rs, i) -> new JournalLineView(rs.getInt(1), rs.getString(2),
                        Side.valueOf(rs.getString(3)), rs.getBigDecimal(4),
                        rs.getString(5), decodeDimensions(rs.getString(6)),
                        rs.getString(7), rs.getBigDecimal(8),
                        rs.getBigDecimal(9)),
                journalId.toString());
    }

    public List<JournalRow> journals(String tenant, String bookKey,
                                     String accountKey, String sourceType,
                                     String sourceId, Long beforeSeq,
                                     int limit) {
        StringBuilder sql = new StringBuilder(journalSelect())
                .append(" where tenant_id=? and book_key=?");
        List<Object> args = new ArrayList<>(List.of(tenant, bookKey));
        if (accountKey != null) {
            sql.append(" and id in (select journal_id"
                    + " from ledger_journal_line where tenant_id=?"
                    + " and book_key=? and account_key=?)");
            args.add(tenant);
            args.add(bookKey);
            args.add(accountKey);
        }
        if (sourceType != null) {
            sql.append(" and source_type=?");
            args.add(sourceType);
        }
        if (sourceId != null) {
            sql.append(" and source_id=?");
            args.add(sourceId);
        }
        if (beforeSeq != null) {
            sql.append(" and seq<?");
            args.add(beforeSeq);
        }
        sql.append(" order by seq desc limit ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, i) -> journalRow(rs),
                args.toArray());
    }

    public List<JournalRow> journalsBySeq(String tenant, String bookKey) {
        return jdbc.query(journalSelect()
                + " where tenant_id=? and book_key=? order by seq",
                (rs, i) -> journalRow(rs), tenant, bookKey);
    }

    private String journalSelect() {
        return "select id, seq, kind, reversal_of, period_key,"
                + " effective_date, posting_date, source_type, source_id,"
                + " memo, reason, template_key, actor_id, idempotency_key,"
                + " payload_hash, entry_hash, prev_hash, created_at"
                + " from ledger_journal";
    }

    private JournalRow journalRow(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        String reversalOf = rs.getString(4);
        return new JournalRow(UUID.fromString(rs.getString(1)),
                rs.getLong(2), JournalKind.valueOf(rs.getString(3)),
                reversalOf == null ? null : UUID.fromString(reversalOf),
                rs.getString(5), rs.getDate(6).toLocalDate(),
                rs.getDate(7).toLocalDate(), rs.getString(8),
                rs.getString(9), rs.getString(10), rs.getString(11),
                rs.getString(12), rs.getString(13), rs.getString(14),
                rs.getString(15), rs.getString(16), rs.getString(17),
                rs.getTimestamp(18).toInstant());
    }

    static String encodeDimensions(Map<String, String> dimensions) {
        Map<String, String> sorted = new TreeMap<>(dimensions);
        List<String> parts = new ArrayList<>();
        sorted.forEach((k, v) -> parts.add(k + "=" + v));
        return String.join(";", parts);
    }

    static Map<String, String> decodeDimensions(String text) {
        if (text == null || text.isBlank()) {
            return Map.of();
        }
        Map<String, String> map = new LinkedHashMap<>();
        for (String part : text.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                map.put(part.substring(0, eq), part.substring(eq + 1));
            }
        }
        return Map.copyOf(map);
    }

    // --- số dư / đối soát ---

    public List<BalanceRow> balances(String tenant, String bookKey,
                                     LocalDate asOfDate, Long asOfSeq,
                                     Map<String, String> dimensionFilter) {
        StringBuilder sql = new StringBuilder(
                "select l.account_key, l.currency,"
                        + " sum(case when l.side='DEBIT' then l.amount"
                        + " else 0 end),"
                        + " sum(case when l.side='CREDIT' then l.amount"
                        + " else 0 end),"
                        + " coalesce(a.normal_side,'DEBIT'),"
                        + " sum(case when l.side='DEBIT'"
                        + " then coalesce(l.functional_amount, l.amount)"
                        + " else 0 end),"
                        + " sum(case when l.side='CREDIT'"
                        + " then coalesce(l.functional_amount, l.amount)"
                        + " else 0 end)"
                        + " from ledger_journal_line l"
                        + " join ledger_journal j on j.id=l.journal_id"
                        + " left join ledger_account a"
                        + " on a.tenant_id=l.tenant_id"
                        + " and a.book_key=l.book_key"
                        + " and a.account_key=l.account_key"
                        + " where l.tenant_id=? and l.book_key=?");
        List<Object> args = new ArrayList<>(List.of(tenant, bookKey));
        if (asOfDate != null) {
            sql.append(" and j.effective_date<=?");
            args.add(Date.valueOf(asOfDate));
        }
        if (asOfSeq != null) {
            sql.append(" and j.seq<=?");
            args.add(asOfSeq);
        }
        if (dimensionFilter != null) {
            for (Map.Entry<String, String> filter
                    : dimensionFilter.entrySet()) {
                sql.append(" and exists (select 1"
                        + " from ledger_journal_line_dimension d"
                        + " where d.journal_id=l.journal_id"
                        + " and d.line_no=l.line_no"
                        + " and d.dimension_key=? and d.value_key=?)");
                args.add(filter.getKey());
                args.add(filter.getValue());
            }
        }
        sql.append(" group by l.account_key, l.currency, a.normal_side"
                + " order by l.account_key, l.currency");
        return jdbc.query(sql.toString(), (rs, i) -> {
            BigDecimal debit = rs.getBigDecimal(3);
            BigDecimal credit = rs.getBigDecimal(4);
            BigDecimal functionalDebit = rs.getBigDecimal(6);
            BigDecimal functionalCredit = rs.getBigDecimal(7);
            return new BalanceRow(rs.getString(1), rs.getString(2), debit,
                    credit, debit.subtract(credit),
                    Side.valueOf(rs.getString(5)), functionalDebit,
                    functionalCredit,
                    functionalDebit.subtract(functionalCredit));
        }, args.toArray());
    }

    public void insertReconciliation(String tenant, String bookKey, UUID runId,
                                     LocalDate asOfDate, String status,
                                     int checked, String actor, Instant now,
                                     List<Object[]> findings) {
        jdbc.update("insert into ledger_reconciliation_run (id, tenant_id,"
                + " book_key, as_of_date, status, accounts_checked, actor_id,"
                + " created_at) values (?,?,?,?,?,?,?,?)",
                runId.toString(), tenant, bookKey,
                asOfDate == null ? null : Date.valueOf(asOfDate), status,
                checked, actor, Timestamp.from(now));
        for (Object[] finding : findings) {
            jdbc.update("insert into ledger_reconciliation_finding (run_id,"
                    + " account_key, currency, expected, actual, diff)"
                    + " values (?,?,?,?,?,?)",
                    runId.toString(), finding[0], finding[1], finding[2],
                    finding[3], finding[4]);
        }
    }

    public JournalView toView(String tenant, String bookKey, JournalRow row,
                              List<JournalLineView> lines) {
        return new JournalView(row.id(), row.seq(), bookKey, row.kind(),
                row.reversalOf(), reversedBy(tenant, bookKey, row.id()),
                row.periodKey(), row.effectiveDate(), row.postingDate(),
                row.sourceType(), row.sourceId(), row.memo(), row.reason(),
                row.templateKey(), row.actorId(), row.idempotencyKey(),
                row.entryHash(), row.prevHash(), row.createdAt(), lines);
    }

    // --- đóng kỳ / báo cáo dimension ---

    public record CloseRunRow(String runKey, String periodKey,
                              Instant scheduledFor, boolean lockAfterClose,
                              List<ClosingRule> rules, String payloadHash,
                              CloseRunStatus status, List<String> findings,
                              UUID closingJournalId, String createdBy,
                              Instant createdAt, String executedBy,
                              Instant executedAt) {
        public CloseRunView toView(String bookKey) {
            return new CloseRunView(bookKey, runKey, periodKey,
                    scheduledFor, lockAfterClose, rules, status, findings,
                    closingJournalId, createdBy, createdAt, executedBy,
                    executedAt);
        }
    }

    static String encodeRules(List<ClosingRule> rules) {
        List<String> parts = new ArrayList<>();
        for (ClosingRule rule : rules) {
            parts.add(rule.sourceAccountKey() + ">"
                    + rule.clearingAccountKey() + ">"
                    + (rule.dimensionKey() == null ? ""
                            : rule.dimensionKey()));
        }
        return String.join(";", parts);
    }

    static List<ClosingRule> decodeRules(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<ClosingRule> rules = new ArrayList<>();
        for (String part : text.split(";")) {
            String[] f = part.split(">", -1);
            rules.add(new ClosingRule(f[0], f[1],
                    f.length > 2 && !f[2].isBlank() ? f[2] : null));
        }
        return rules;
    }

    public void insertCloseRun(String tenant, String bookKey,
                               CloseRunRow row) {
        jdbc.update("insert into ledger_close_run (tenant_id, book_key,"
                + " run_key, period_key, scheduled_for, lock_after_close,"
                + " rules_text, payload_hash, status, findings_text,"
                + " closing_journal_id, created_by, created_at,"
                + " executed_by, executed_at)"
                + " values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                tenant, bookKey, row.runKey(), row.periodKey(),
                row.scheduledFor() == null ? null
                        : Timestamp.from(row.scheduledFor()),
                row.lockAfterClose(), encodeRules(row.rules()),
                row.payloadHash(), row.status().name(),
                String.join("\n", row.findings()),
                row.closingJournalId() == null ? null
                        : row.closingJournalId().toString(),
                row.createdBy(), Timestamp.from(row.createdAt()),
                row.executedBy(),
                row.executedAt() == null ? null
                        : Timestamp.from(row.executedAt()));
    }

    public CloseRunRow closeRun(String tenant, String bookKey,
                                String runKey) {
        List<CloseRunRow> rows = jdbc.query(closeRunSelect()
                + " where tenant_id=? and book_key=? and run_key=?",
                (rs, i) -> closeRunRow(rs), tenant, bookKey, runKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<CloseRunRow> closeRuns(String tenant, String bookKey) {
        return jdbc.query(closeRunSelect()
                + " where tenant_id=? and book_key=? order by created_at,"
                + " run_key",
                (rs, i) -> closeRunRow(rs), tenant, bookKey);
    }

    /** Run SCHEDULED tới hạn (scheduled_for <= now), cũ nhất trước. */
    public List<CloseRunRow> dueCloseRuns(String tenant, String bookKey,
                                          Instant now) {
        return jdbc.query(closeRunSelect()
                + " where tenant_id=? and book_key=? and status='SCHEDULED'"
                + " and scheduled_for is not null and scheduled_for<=?"
                + " order by scheduled_for, run_key",
                (rs, i) -> closeRunRow(rs), tenant, bookKey,
                Timestamp.from(now));
    }

    public boolean hasCompletedCloseRun(String tenant, String bookKey,
                                        String periodKey) {
        Integer count = jdbc.queryForObject(
                "select count(*) from ledger_close_run where tenant_id=?"
                        + " and book_key=? and period_key=?"
                        + " and status='COMPLETED'",
                Integer.class, tenant, bookKey, periodKey);
        return count != null && count > 0;
    }

    public void updateCloseRun(String tenant, String bookKey, String runKey,
                               CloseRunStatus status, List<String> findings,
                               UUID closingJournalId, String executedBy,
                               Instant executedAt) {
        jdbc.update("update ledger_close_run set status=?, findings_text=?,"
                + " closing_journal_id=?, executed_by=?, executed_at=?"
                + " where tenant_id=? and book_key=? and run_key=?",
                status.name(), String.join("\n", findings),
                closingJournalId == null ? null
                        : closingJournalId.toString(),
                executedBy,
                executedAt == null ? null : Timestamp.from(executedAt),
                tenant, bookKey, runKey);
    }

    private String closeRunSelect() {
        return "select run_key, period_key, scheduled_for,"
                + " lock_after_close, rules_text, payload_hash, status,"
                + " findings_text, closing_journal_id, created_by,"
                + " created_at, executed_by, executed_at"
                + " from ledger_close_run";
    }

    private CloseRunRow closeRunRow(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        Timestamp scheduled = rs.getTimestamp(3);
        String journalId = rs.getString(9);
        Timestamp executed = rs.getTimestamp(13);
        String findings = rs.getString(8);
        return new CloseRunRow(rs.getString(1), rs.getString(2),
                scheduled == null ? null : scheduled.toInstant(),
                rs.getBoolean(4), decodeRules(rs.getString(5)),
                rs.getString(6), CloseRunStatus.valueOf(rs.getString(7)),
                findings == null || findings.isBlank() ? List.of()
                        : List.of(findings.split("\n")),
                journalId == null ? null : UUID.fromString(journalId),
                rs.getString(10), rs.getTimestamp(11).toInstant(),
                rs.getString(12),
                executed == null ? null : executed.toInstant());
    }

    /**
     * Số dư functional (debit - credit) của một tài khoản trong
     * một kỳ, tách theo giá trị dimension khi dimensionKey khác
     * null (valueKey null = chân chưa gắn). Chỉ journal hiệu lực
     * trong kỳ, gồm cả journal kết chuyển trước đó nếu có.
     */
    public List<Object[]> accountPeriodNet(String tenant, String bookKey,
                                           String accountKey,
                                           String periodKey,
                                           String dimensionKey) {
        String valueExpr = dimensionKey == null ? "null" : "d.value_key";
        String join = dimensionKey == null ? ""
                : " left join ledger_journal_line_dimension d"
                        + " on d.journal_id=l.journal_id"
                        + " and d.line_no=l.line_no"
                        + " and d.dimension_key=?";
        List<Object> args = new ArrayList<>();
        if (dimensionKey != null) {
            args.add(dimensionKey);
        }
        args.add(tenant);
        args.add(bookKey);
        args.add(accountKey);
        args.add(periodKey);
        return jdbc.query("select " + valueExpr + ","
                + " sum(case when l.side='DEBIT'"
                + " then coalesce(l.functional_amount, l.amount)"
                + " else -coalesce(l.functional_amount, l.amount) end)"
                + " from ledger_journal_line l"
                + " join ledger_journal j on j.id=l.journal_id" + join
                + " where l.tenant_id=? and l.book_key=?"
                + " and l.account_key=? and j.period_key=?"
                + " group by " + valueExpr + " order by 1",
                (rs, i) -> new Object[] {rs.getString(1),
                        rs.getBigDecimal(2)},
                args.toArray());
    }

    /**
     * Báo cáo dimension functional: mọi chân trong phạm vi đều
     * thuộc đúng một dòng (giá trị dimension hoặc chưa gắn), nên
     * tổng dòng khớp tổng cân đối phát sinh cùng phạm vi.
     */
    public List<DimensionReportRow> dimensionReport(String tenant,
                                                    String bookKey,
                                                    String dimensionKey,
                                                    LocalDate asOfDate,
                                                    String periodKey) {
        StringBuilder sql = new StringBuilder(
                "select d.value_key, v.name,"
                        + " sum(case when l.side='DEBIT'"
                        + " then coalesce(l.functional_amount, l.amount)"
                        + " else 0 end),"
                        + " sum(case when l.side='CREDIT'"
                        + " then coalesce(l.functional_amount, l.amount)"
                        + " else 0 end), count(*)"
                        + " from ledger_journal_line l"
                        + " join ledger_journal j on j.id=l.journal_id"
                        + " left join ledger_journal_line_dimension d"
                        + " on d.journal_id=l.journal_id"
                        + " and d.line_no=l.line_no"
                        + " and d.dimension_key=?"
                        + " left join ledger_dimension_value v"
                        + " on v.tenant_id=l.tenant_id"
                        + " and v.book_key=l.book_key"
                        + " and v.dimension_key=? and v.value_key=d.value_key"
                        + " where l.tenant_id=? and l.book_key=?");
        List<Object> args = new ArrayList<>(
                List.of(dimensionKey, dimensionKey, tenant, bookKey));
        if (asOfDate != null) {
            sql.append(" and j.effective_date<=?");
            args.add(Date.valueOf(asOfDate));
        }
        if (periodKey != null) {
            sql.append(" and j.period_key=?");
            args.add(periodKey);
        }
        sql.append(" group by d.value_key, v.name order by d.value_key");
        return jdbc.query(sql.toString(), (rs, i) -> {
            BigDecimal debit = rs.getBigDecimal(3);
            BigDecimal credit = rs.getBigDecimal(4);
            return new DimensionReportRow(rs.getString(1), rs.getString(2),
                    debit, credit, debit.subtract(credit), rs.getLong(5));
        }, args.toArray());
    }

    /** Tổng debit/credit functional cùng phạm vi báo cáo. */
    public BigDecimal[] functionalTotals(String tenant, String bookKey,
                                         LocalDate asOfDate,
                                         String periodKey) {
        StringBuilder sql = new StringBuilder(
                "select coalesce(sum(case when l.side='DEBIT'"
                        + " then coalesce(l.functional_amount, l.amount)"
                        + " else 0 end),0),"
                        + " coalesce(sum(case when l.side='CREDIT'"
                        + " then coalesce(l.functional_amount, l.amount)"
                        + " else 0 end),0)"
                        + " from ledger_journal_line l"
                        + " join ledger_journal j on j.id=l.journal_id"
                        + " where l.tenant_id=? and l.book_key=?");
        List<Object> args = new ArrayList<>(List.of(tenant, bookKey));
        if (asOfDate != null) {
            sql.append(" and j.effective_date<=?");
            args.add(Date.valueOf(asOfDate));
        }
        if (periodKey != null) {
            sql.append(" and j.period_key=?");
            args.add(periodKey);
        }
        List<BigDecimal[]> rows = jdbc.query(sql.toString(),
                (rs, i) -> new BigDecimal[] {rs.getBigDecimal(1),
                        rs.getBigDecimal(2)},
                args.toArray());
        return rows.isEmpty()
                ? new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO}
                : rows.get(0);
    }
}
