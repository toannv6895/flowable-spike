package com.example.spike.audit.application;

import com.example.spike.audit.api.AuditDefaults;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import tools.jackson.databind.ObjectMapper;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.audit.api.AuditMirror;
import com.example.spike.audit.api.AuditRequestContext;
import com.example.spike.audit.domain.AuditChainHash;
import com.example.spike.audit.infrastructure.AuditChainProperties;
import jakarta.persistence.EntityManager;
import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;

/**
 * Unified audit writer + tenant-scoped query. Failure/denied writes
 * run immediately in their own REQUIRES_NEW transaction so a denied
 * action that rolls back still leaves a row. Success-path writes
 * inside a caller transaction join that transaction instead: a
 * second transaction held a second pool connection while the caller
 * (engine + SLA transaction during process start) held the first,
 * which self-deadlocked the pool once concurrency reached the pool
 * size (prod-blocker 2026-12-23, thread dump: every request waiting
 * in Hikari getConnection under SlaAuditWriter.mirror; deferring to
 * afterCommit did not help either, because the committed caller
 * connection is only returned to the pool after the afterCommit
 * synchronizations run). Joining is also atomic: no phantom success
 * row when the caller rolls back, and the row is visible as soon as
 * the caller commits.
 *
 * <p>Fail-open (L44, FIX-QA 2027-01-01): an audit write failure
 * never breaks the business action, on either path. The joined
 * write inserts via JDBC on the caller's connection inside a
 * savepoint, bypassing the Hibernate session entirely (no flush of
 * pending business state, no session poisoning, no Spring
 * rollback-only marking from a repository proxy); on failure it
 * rolls back to the savepoint, counts the failure in
 * {@link AuditFailureMonitor} (metric + ERROR log + alert) and
 * returns null, so the caller transaction commits normally. The
 * REQUIRES_NEW write lets the failure propagate out of its own
 * transaction to a wrapper that counts it and returns null --
 * catching it inside the transaction (the old code) left the
 * transaction rollback-only and surfaced as
 * UnexpectedRollbackException / HTTP 500 on the business action
 * even though the business work had committed. Detail text is
 * redacted for credential-looking assignments.
 *
 * <p>Two streams share the table (and the Quickwit outbox):
 * system audit via {@link #record(AuditEvent)} and scoped business
 * audit (Enterprise audit-instance semantics: scopeType/scopeId/
 * subScopeId/scopeDefinitionId, free-form type/subType, content,
 * creationType system|user, creatorId, structured payload) via
 * {@link #recordScoped(ScopedAudit)} / {@link #scopedBuilder()}.
 * Entries are immutable: there is no update/delete path.
 *
 * <p>Hash chain (V56, đợt audit thống nhất 2026-12-24): every row
 * written while {@code spike.audit.chain.enabled} carries a
 * per-tenant gapless {@code seq} plus {@code prev_hash}/
 * {@code entry_hash} (sha256-v1 over the canonical row content).
 * Seq allocation locks the tenant's {@code audit_chain_head} row
 * inside the same transaction/connection as the insert — joined
 * success writes therefore serialise per tenant for the caller
 * transaction's duration (the price of a gapless chain without a
 * second connection; failure writes lock only briefly in their
 * own transaction). Module/screen/session/IP/correlation fall
 * back to {@link AuditRequestContext}; session and IP are stored
 * only as truncated hash/prefix. PostgreSQL enforces append-only
 * with a trigger (update always denied, delete only inside the
 * retention-purge setting); H2 dev has no trigger, like the
 * V38/V39/V42 append-only tables.
 */
@Service
public class UnifiedAuditService
        implements AuditTrail, AuditTrailReader {

    private static final Logger LOG =
            LoggerFactory.getLogger(UnifiedAuditService.class);
    private static final String SECRET_NAMES =
            "password|passwd|pwd|secret|token|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key|authorization"
                    + "|auth[-_]?header|credential|session[-_]?id"
                    + "|cookie|bearer|jwt";
    // JSON form: "password": "value with spaces" / 'token': 'v'
    private static final Pattern SECRET_JSON = Pattern.compile(
            "(?i)([\"\']?[A-Za-z0-9_-]*(?:" + SECRET_NAMES
                    + ")[A-Za-z0-9_-]*[\"\']?\\s*:\\s*)"
                    + "(\"(?:\\\\.|[^\"\\\\])*\""
                    + "|'(?:\\\\.|[^'\\\\])*'|\\S+)");
    // Assignment form, incl. compound names (apiToken=...,
    // clientSecret=...): secret word may sit inside an identifier
    // (wave1b inspect adversarial-1).
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)([A-Za-z0-9_-]*(?:" + SECRET_NAMES + ")[A-Za-z0-9_-]*)"
                    + "(\\s*[:=]\\s*)"
                    + "(?!secret://)"
                    + "(\"(?:\\\\.|[^\"\\\\])*\""
                    + "|'(?:\\\\.|[^'\\\\])*'|\\S+)");
    private static final Pattern BEARER = Pattern.compile(
            "(?i)\\b(Bearer)\\s+\\S+");
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|passwd|pwd|secret|token|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key|authorization"
                    + "|auth[-_]?header|credential|session|cookie"
                    + "|bearer|jwt).*");
    /** Cap for the stored payload JSON; larger payloads are marked. */
    static final int MAX_PAYLOAD_JSON = 32768;
    static final int MAX_CONTENT = 2000;
    private static final int HEAD_INSERT_ATTEMPTS = 5;
    private static final String SQL_STATE_UNIQUE_VIOLATION =
            "23505";
    private static final String INSERT_HEAD_IF_ABSENT =
            "insert into audit_chain_head"
                    + " (tenant_id, last_seq, last_hash,"
                    + " updated_at)"
                    + " select ?, 0, null, ?"
                    + " where not exists (select 1 from"
                    + " audit_chain_head where tenant_id = ?)";

    private final UnifiedAuditRepository repository;
    private final AuditOutboxRepository outboxRepository;
    private final QuickwitProperties quickwitProperties;
    private final AuditEventDocument auditEventDocument;
    private final ObjectProvider<UnifiedAuditService> self;
    private final EntityManager entityManager;
    private final AuditChainProperties chainProperties;
    private final AuditMasking masking;
    private AuditFailureMonitor failureMonitor =
            new AuditFailureMonitor();

    /** L44: shared failure counter (metric + alert), never silent. */
    @Autowired(required = false)
    public void setFailureMonitor(AuditFailureMonitor monitor) {
        if (monitor != null) {
            this.failureMonitor = monitor;
        }
    }

    public AuditFailureMonitor failureMonitor() {
        return failureMonitor;
    }
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public UnifiedAuditService(UnifiedAuditRepository repository,
                               AuditOutboxRepository outboxRepository,
                               QuickwitProperties quickwitProperties,
                               AuditEventDocument auditEventDocument,
                               ObjectProvider<UnifiedAuditService> self,
                               EntityManager entityManager,
                               AuditChainProperties chainProperties) {
        this.repository = repository;
        this.outboxRepository = outboxRepository;
        this.quickwitProperties = quickwitProperties;
        this.auditEventDocument = auditEventDocument;
        this.self = self;
        this.entityManager = entityManager;
        this.chainProperties = chainProperties == null
                ? new AuditChainProperties() : chainProperties;
        this.masking = new AuditMasking(
                this.chainProperties.getChain().getDiffHmacKey());
    }

    /** Pre-chain constructor: no EntityManager, rows unchained. */
    public UnifiedAuditService(UnifiedAuditRepository repository,
                               AuditOutboxRepository outboxRepository,
                               QuickwitProperties quickwitProperties,
                               AuditEventDocument auditEventDocument,
                               ObjectProvider<UnifiedAuditService> self) {
        this(repository, outboxRepository, quickwitProperties,
                auditEventDocument, self, null, null);
    }

    /** Unit-test constructor: no proxy, writes run inline. */
    public UnifiedAuditService(UnifiedAuditRepository repository,
                               AuditOutboxRepository outboxRepository,
                               QuickwitProperties quickwitProperties,
                               AuditEventDocument auditEventDocument) {
        this(repository, outboxRepository, quickwitProperties,
                auditEventDocument, null);
    }

    /**
     * Records one audit event. Success/allow outcomes join the
     * caller transaction when one is active (see class doc);
     * failure/denied outcomes write immediately in their own
     * transaction so they survive the caller's rollback. Returns the
     * row id, or null when the write failed (logged).
     */
    public Long record(AuditEvent event) {
        if (event == null) {
            return null;
        }
        if (joinable(event.outcome()) && callerTransactionWritable()) {
            return self().recordJoined(event);
        }
        return self().recordNow(event);
    }

    @Override
    public Long recordInCallerTransaction(AuditEvent event) {
        if (event == null) {
            return null;
        }
        return callerTransactionWritable()
                ? self().recordJoined(event)
                : self().recordNow(event);
    }

    /**
     * Write joining the caller transaction (REQUIRED). Failures
     * are contained inside the transaction by the savepoint guard
     * in {@link #writeJoined}: nothing escapes, so the caller
     * transaction is never marked rollback-only by an audit
     * failure (L44).
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Long recordJoined(AuditEvent event) {
        if (event == null) {
            return null;
        }
        return writeJoined(() -> rowFrom(event), "record",
                "category=" + event.category()
                        + " action=" + event.action());
    }

    /**
     * Immediate write in its own transaction; see {@link #record}.
     * The failure is caught here, outside that transaction, so a
     * broken audit store returns null instead of surfacing as
     * UnexpectedRollbackException on the business action (L44).
     */
    @Override
    public Long recordNow(AuditEvent event) {
        if (event == null) {
            return null;
        }
        try {
            return self().recordNowTx(event);
        } catch (RuntimeException e) {
            failureMonitor.recordFailure("record",
                    "category=" + event.category()
                            + " action=" + event.action(), e);
            return null;
        }
    }

    /** Transactional half of {@link #recordNow}; failures throw. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordNowTx(AuditEvent event) {
        return write(event);
    }

    /** Throwing write for the REQUIRES_NEW path; see recordNow. */
    private Long write(AuditEvent event) {
        if (event == null) {
            return null;
        }
        return persist(rowFrom(event));
    }

    private UnifiedAuditEntity rowFrom(AuditEvent event) {
            UnifiedAuditEntity row = new UnifiedAuditEntity();
            row.setTenantId(AuditDefaults.normalizeTenant(event.tenantId()));
            row.setCategory(normalizeCategory(event.category()));
            row.setAction(truncate(blank(event.action(), "event"), 255));
            row.setActorType(normalizeActorType(event.actorType(),
                    event.actor()));
            row.setActor(truncate(event.actor(), 255));
            row.setResourceType(truncate(event.resourceType(), 255));
            row.setResourceId(truncate(event.resourceId(), 255));
            row.setOutcome(normalizeOutcome(event.outcome()));
            row.setDetail(truncate(redact(event.detail()), MAX_CONTENT));
            row.setCorrelationId(truncate(blankToNull(
                    event.correlationId() != null
                            ? event.correlationId()
                            : requestCorrelation()), 255));
            applyContext(row, event.context());
            if (event.scope() != null) {
                row.setScopeType(truncate(
                        lower(event.scope().scopeType()), 255));
                row.setScopeId(truncate(event.scope().scopeId(), 255));
                row.setSubScopeId(truncate(
                        blankToNull(event.scope().subScopeId()), 255));
                row.setAuditType(truncate(
                        blankToNull(event.scope().auditType()), 255));
                row.setSubType(truncate(
                        blankToNull(event.scope().subType()), 255));
            }
            return row;
    }

    /** Convenience: user/system event in one call. */
    public Long record(String tenant, String category, String action,
                       String actor, String resourceType, String resourceId,
                       String outcome, String detail) {
        return record(AuditEvent.user(tenant, category, action, actor,
                resourceType, resourceId, outcome, detail));
    }

    /**
     * Write one scoped business audit entry with the same contract
     * as {@link #record}: scoped entries are success-path, so inside
     * a caller transaction the write joins it; otherwise it writes
     * in its own transaction + outbox. Returns the row id (null when
     * the write failed, logged). Missing scopeType/scopeId/type is a
     * caller bug and throws IllegalArgumentException before any
     * write.
     */
    public Long recordScoped(ScopedAudit audit) {
        validateScoped(audit);
        return callerTransactionWritable()
                ? self().recordScopedJoined(audit)
                : self().recordScopedNow(audit);
    }

    /** Scoped write joining the caller transaction (REQUIRED). */
    @Transactional(propagation = Propagation.REQUIRED)
    public Long recordScopedJoined(ScopedAudit audit) {
        return writeJoined(() -> scopedRow(audit), "recordScoped",
                "scope=" + audit.scopeType() + "/"
                        + audit.scopeId() + " type=" + audit.type());
    }

    /**
     * Immediate scoped write in its own transaction; failures are
     * caught outside it, like {@link #recordNow} (L44). A
     * validation error is a caller bug and still throws.
     */
    public Long recordScopedNow(ScopedAudit audit) {
        validateScoped(audit);
        try {
            return self().recordScopedNowTx(audit);
        } catch (RuntimeException e) {
            failureMonitor.recordFailure("recordScoped",
                    "scope=" + audit.scopeType() + "/"
                            + audit.scopeId() + " type="
                            + audit.type(), e);
            return null;
        }
    }

    /** Transactional half of {@link #recordScopedNow}. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordScopedNowTx(ScopedAudit audit) {
        return persist(scopedRow(audit));
    }

    /**
     * Joined write with fail-open containment (L44): JDBC insert
     * on the caller's connection inside a savepoint. Bypassing
     * the Hibernate session means pending business state is not
     * flushed early, a failed insert cannot poison the session,
     * and no repository proxy marks the caller transaction
     * rollback-only. On failure: rollback to the savepoint,
     * count + ERROR-log via the failure monitor, return null;
     * the business transaction commits as if the audit write had
     * never been attempted. The explicit column list below must
     * stay in step with UnifiedAuditEntity (seeded PostgreSQL
     * regression covers it).
     */
    private Long writeJoined(
            java.util.function.Supplier<UnifiedAuditEntity> rows,
            String stream, String failDetail) {
        try {
            UnifiedAuditEntity row = rows.get();
            if (entityManager == null) {
                // Unit-test construction: no caller connection.
                return persist(row);
            }
            return entityManager
                    .unwrap(org.hibernate.Session.class)
                    .doReturningWork(connection ->
                            insertJoined(connection, row));
        } catch (RuntimeException e) {
            failureMonitor.recordFailure(stream, failDetail, e);
            return null;
        }
    }

    private Long insertJoined(Connection connection,
                              UnifiedAuditEntity row)
            throws SQLException {
        Savepoint savepoint = connection.setSavepoint();
        try {
            chainJdbc(connection, row);
            long id = insertAuditRow(connection, row);
            row.setId(id);
            advanceHeadJdbc(connection, row);
            if (quickwitProperties.isCaptureEnabled()) {
                insertOutboxRow(connection,
                        auditEventDocument.newOutboxRow(row));
            }
            connection.releaseSavepoint(savepoint);
            return id;
        } catch (SQLException | RuntimeException e) {
            connection.rollback(savepoint);
            throw e;
        }
    }

    /** JDBC twin of {@link #chain} for the joined write. */
    private void chainJdbc(Connection connection,
                           UnifiedAuditEntity row)
            throws SQLException {
        if (!chainProperties.getChain().isEnabled()) {
            return;
        }
        String tenant = row.getTenantId();
        Instant now = Instant.now();
        boolean postgres = connection.getMetaData()
                .getDatabaseProductName()
                .toLowerCase(java.util.Locale.ROOT)
                .contains("postgres");
        if (postgres) {
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            "insert into audit_chain_head"
                                    + " (tenant_id, last_seq,"
                                    + " last_hash, updated_at)"
                                    + " values (?, 0, null, ?)"
                                    + " on conflict (tenant_id)"
                                    + " do nothing")) {
                statement.setString(1, tenant);
                statement.setTimestamp(2, Timestamp.from(now));
                statement.executeUpdate();
            }
        } else {
            insertHeadIfAbsentJdbc(connection, tenant, now);
        }
        long lastSeq;
        String lastHash;
        try (PreparedStatement statement =
                connection.prepareStatement(
                        "select last_seq, last_hash from"
                                + " audit_chain_head"
                                + " where tenant_id = ? for update")) {
            statement.setString(1, tenant);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException(
                            "audit chain head missing for tenant");
                }
                lastSeq = rs.getLong(1);
                lastHash = rs.getString(2);
            }
        }
        row.setSeq(lastSeq + 1);
        row.setPrevHash(lastHash == null
                ? AuditChainHash.genesis(tenant) : lastHash);
        row.setHashAlg(AuditDefaults.HASH_ALG);
        row.setCreatedAt(now.truncatedTo(
                java.time.temporal.ChronoUnit.MICROS));
        row.setEntryHash(AuditChainHash.entryHash(chainRow(row)));
    }

    /** H2 head insert-if-absent, savepoint-guarded (see chain). */
    private void insertHeadIfAbsentJdbc(Connection connection,
                                        String tenant, Instant now)
            throws SQLException {
        for (int attempt = 1; ; attempt++) {
            Savepoint savepoint = connection.setSavepoint();
            try (PreparedStatement statement =
                    connection.prepareStatement(
                            INSERT_HEAD_IF_ABSENT)) {
                statement.setString(1, tenant);
                statement.setTimestamp(2, Timestamp.from(now));
                statement.setString(3, tenant);
                statement.executeUpdate();
                connection.releaseSavepoint(savepoint);
                return;
            } catch (SQLException e) {
                connection.rollback(savepoint);
                if (SQL_STATE_UNIQUE_VIOLATION
                        .equals(e.getSQLState())) {
                    return;
                }
                if (isLockRace(e) && attempt < HEAD_INSERT_ATTEMPTS) {
                    backoff(attempt);
                    continue;
                }
                throw e;
            }
        }
    }

    /** JDBC twin of {@link #advanceHead} for the joined write. */
    private void advanceHeadJdbc(Connection connection,
                                 UnifiedAuditEntity row)
            throws SQLException {
        if (row.getSeq() == null) {
            return;
        }
        try (PreparedStatement statement =
                connection.prepareStatement(
                        "update audit_chain_head set last_seq = ?,"
                                + " last_hash = ?, updated_at = ?"
                                + " where tenant_id = ?")) {
            statement.setLong(1, row.getSeq());
            statement.setString(2, row.getEntryHash());
            statement.setTimestamp(3,
                    Timestamp.from(row.getCreatedAt()));
            statement.setString(4, row.getTenantId());
            statement.executeUpdate();
        }
    }

    private long insertAuditRow(Connection connection,
                                UnifiedAuditEntity row)
            throws SQLException {
        String sql = "insert into unified_audit (tenant_id,"
                + " category, action, actor_type, actor,"
                + " resource_type, resource_id, outcome, detail,"
                + " scope_type, scope_id, sub_scope_id,"
                + " scope_definition_id, audit_type, sub_type,"
                + " payload_json, correlation_id, seq, prev_hash,"
                + " entry_hash, hash_alg, source_module, screen,"
                + " session_ref, ip_prefix, diff_json, diff_hash,"
                + " sensitive, created_at) values (?"
                + ", ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?"
                + ", ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        // Key by column name: pgjdbc RETURN_GENERATED_KEYS
            // returns the whole inserted row, so getLong(1) read
            // a timestamp column and every joined write failed
            // (caught by the FIX-QA PostgreSQL probe).
        try (PreparedStatement statement =
                connection.prepareStatement(sql,
                        new String[] {"id"})) {
            int i = 1;
            i = bind(statement, i, row.getTenantId());
            i = bind(statement, i, row.getCategory());
            i = bind(statement, i, row.getAction());
            i = bind(statement, i, row.getActorType());
            i = bind(statement, i, row.getActor());
            i = bind(statement, i, row.getResourceType());
            i = bind(statement, i, row.getResourceId());
            i = bind(statement, i, row.getOutcome());
            i = bind(statement, i, row.getDetail());
            i = bind(statement, i, row.getScopeType());
            i = bind(statement, i, row.getScopeId());
            i = bind(statement, i, row.getSubScopeId());
            i = bind(statement, i, row.getScopeDefinitionId());
            i = bind(statement, i, row.getAuditType());
            i = bind(statement, i, row.getSubType());
            i = bind(statement, i, row.getPayloadJson());
            i = bind(statement, i, row.getCorrelationId());
            i = bindLong(statement, i, row.getSeq());
            i = bind(statement, i, row.getPrevHash());
            i = bind(statement, i, row.getEntryHash());
            i = bind(statement, i, row.getHashAlg());
            i = bind(statement, i, row.getSourceModule());
            i = bind(statement, i, row.getScreen());
            i = bind(statement, i, row.getSessionRef());
            i = bind(statement, i, row.getIpPrefix());
            i = bind(statement, i, row.getDiffJson());
            i = bind(statement, i, row.getDiffHash());
            statement.setBoolean(i++, row.isSensitive());
            statement.setTimestamp(i,
                    Timestamp.from(row.getCreatedAt()));
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new IllegalStateException(
                            "audit insert returned no id");
                }
                return keys.getLong(1);
            }
        }
    }

    private void insertOutboxRow(Connection connection,
            com.example.spike.audit.infrastructure
                    .AuditOutboxEntity outbox)
            throws SQLException {
        String sql = "insert into audit_outbox (audit_id,"
                + " event_id, tenant_id, payload_json, status,"
                + " attempts, next_attempt_at, locked_at, sent_at,"
                + " last_error, created_at, updated_at)"
                + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement statement =
                connection.prepareStatement(sql)) {
            int i = 1;
            statement.setLong(i++, outbox.getAuditId());
            i = bind(statement, i, outbox.getEventId());
            i = bind(statement, i, outbox.getTenantId());
            i = bind(statement, i, outbox.getPayloadJson());
            i = bind(statement, i, outbox.getStatus());
            statement.setInt(i++, outbox.getAttempts());
            i = bindTime(statement, i, outbox.getNextAttemptAt());
            i = bindTime(statement, i, outbox.getLockedAt());
            i = bindTime(statement, i, outbox.getSentAt());
            i = bind(statement, i, outbox.getLastError());
            i = bindTime(statement, i, outbox.getCreatedAt());
            bindTime(statement, i, outbox.getUpdatedAt());
            statement.executeUpdate();
        }
    }

    private static int bind(PreparedStatement statement, int index,
                            String value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.VARCHAR);
        } else {
            statement.setString(index, value);
        }
        return index + 1;
    }

    private static int bindLong(PreparedStatement statement,
                                int index, Long value)
            throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.BIGINT);
        } else {
            statement.setLong(index, value);
        }
        return index + 1;
    }

    private static int bindTime(PreparedStatement statement,
                                int index, Instant value)
            throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.TIMESTAMP);
        } else {
            statement.setTimestamp(index, Timestamp.from(value));
        }
        return index + 1;
    }

    /** Proxied self for REQUIRES_NEW writes; this when unproxied. */
    private UnifiedAuditService self() {
        return self == null ? this : self.getObject();
    }

    /**
     * Success/allow outcomes may join the caller transaction: they
     * describe work it is committing. Failure/denied outcomes must
     * not: they are exactly the rows that have to survive a rollback.
     */
    static boolean joinable(String outcome) {
        String value = upper(outcome);
        return AuditDefaults.SUCCESS.equals(value)
                || AuditDefaults.ALLOW.equals(value)
                || "OK".equals(value) || "ALLOWED".equals(value);
    }

    /**
     * True when a writable caller transaction is active to join. A
     * read-only caller transaction cannot take the insert (flush
     * mode is manual), so those writes keep the old REQUIRES_NEW
     * path; audit writes inside read-only transactions are rare and
     * not on the process-start hot path.
     */
    static boolean callerTransactionWritable() {
        return TransactionSynchronizationManager
                .isActualTransactionActive()
                && !TransactionSynchronizationManager
                        .isCurrentTransactionReadOnly();
    }

    /**
     * Agent audit entry (invocation/exchange/knowledge) through the
     * scoped trail: type is fixed to {@code agent}, subType must be
     * one of {@link AuditDefaults#AGENT_SUB_TYPES}. Scope is the
     * case/process/task the agent ran in (or a custom agent scope);
     * creatorId is the invoking user when known. There is no agent
     * runtime locally yet — this is the write core it will call, so
     * agent audit is readable via audit-trail/type-info and the
     * central search from day one.
     */
    public Long recordAgent(String tenantId, String scopeType,
                            String scopeId, String subScopeId,
                            String subType, String content,
                            String creatorId,
                            Map<String, Object> payload,
                            String correlationId) {
        String sub = lower(subType);
        if (sub == null
                || !AuditDefaults.AGENT_SUB_TYPES.contains(sub)) {
            throw new IllegalArgumentException(
                    "agent subType must be invocation, exchange"
                            + " or knowledge");
        }
        return recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenantId).scopeType(scopeType).scopeId(scopeId)
                .subScopeId(subScopeId)
                .type(AuditDefaults.TYPE_AGENT).subType(sub)
                .content(content).creatorId(creatorId)
                .payload(payload).correlationId(correlationId));
    }

    /** Builder convenience: {@code recordScoped(AuditTrail.scopedBuilder()…)}. */
    public Long recordScoped(ScopedAuditBuilder builder) {
        return recordScoped(builder == null ? null : builder.build());
    }

    static void validateScoped(ScopedAudit audit) {
        if (audit == null) {
            throw new IllegalArgumentException("scoped audit is required");
        }
        require(audit.scopeType(), "scopeType");
        require(audit.scopeId(), "scopeId");
        require(audit.type(), "type");
        String creation = lower(audit.creationType());
        if (creation != null
                && !AuditDefaults.CREATION_SYSTEM.equals(creation)
                && !AuditDefaults.CREATION_USER.equals(creation)) {
            throw new IllegalArgumentException(
                    "creationType must be system or user");
        }
        if (audit.content() != null
                && audit.content().length() > MAX_CONTENT) {
            throw new IllegalArgumentException(
                    "content exceeds " + MAX_CONTENT + " characters");
        }
    }

    private UnifiedAuditEntity scopedRow(ScopedAudit audit) {
        String scopeType = lower(audit.scopeType());
        String scopeId = audit.scopeId().trim();
        String type = audit.type().trim();
        boolean user = AuditDefaults.CREATION_USER.equals(
                lower(audit.creationType()))
                || (audit.creationType() == null
                        && audit.creatorId() != null
                        && !audit.creatorId().isBlank());
        // A user entry without a creator cannot be attributed; it
        // degrades to system instead of inventing a creator.
        if (user && (audit.creatorId() == null
                || audit.creatorId().isBlank())) {
            user = false;
        }
        UnifiedAuditEntity row = new UnifiedAuditEntity();
        row.setTenantId(AuditDefaults.normalizeTenant(audit.tenantId()));
        row.setCategory(AuditDefaults.BUSINESS);
        // action/resource mirror type/scope so the central audit
        // search finds scoped entries without scope filters too.
        row.setAction(truncate(type, 255));
        row.setActorType(user ? AuditDefaults.ACTOR_USER
                : AuditDefaults.ACTOR_SYSTEM);
        row.setActor(user ? truncate(audit.creatorId().trim(), 255) : null);
        row.setResourceType(truncate(scopeType, 255));
        row.setResourceId(truncate(scopeId, 255));
        row.setOutcome(AuditDefaults.SUCCESS);
        row.setDetail(truncate(redact(audit.content()), MAX_CONTENT));
        row.setScopeType(truncate(scopeType, 255));
        row.setScopeId(truncate(scopeId, 255));
        row.setSubScopeId(truncate(blankToNull(audit.subScopeId()), 255));
        row.setScopeDefinitionId(truncate(
                blankToNull(audit.scopeDefinitionId()), 255));
        row.setAuditType(truncate(type, 255));
        row.setSubType(truncate(blankToNull(audit.subType()), 255));
        row.setPayloadJson(payloadJson(audit.payload()));
        row.setCorrelationId(truncate(blankToNull(
                audit.correlationId() != null ? audit.correlationId()
                        : requestCorrelation()), 255));
        applyContext(row, audit.context());
        return row;
    }

    private static String requestCorrelation() {
        AuditRequestContext.Current current =
                AuditRequestContext.current();
        return current == null ? null : current.correlationId();
    }

    /**
     * Merge event context over the per-request context. Raw
     * session/IP never reach the row: session becomes a truncated
     * hash, IP a truncated prefix. Diff values are masked+hashed
     * by {@link AuditMasking}. Sensitive defaults on for
     * view/export/secret/role/policy categories.
     */
    private void applyContext(UnifiedAuditEntity row,
                              AuditTrail.Context context) {
        AuditRequestContext.Current request =
                AuditRequestContext.current();
        String module = context != null && context.module() != null
                ? context.module()
                : request == null ? null : request.module();
        String screen = context != null && context.screen() != null
                ? context.screen()
                : request == null ? null : request.screen();
        String sessionId = context != null
                && context.sessionId() != null ? context.sessionId()
                : request == null ? null : request.sessionId();
        String ip = context != null && context.ip() != null
                ? context.ip() : request == null ? null : request.ip();
        row.setSourceModule(truncate(blankToNull(module), 64));
        row.setScreen(truncate(blankToNull(screen), 255));
        row.setSessionRef(AuditChainHash.sessionRef(sessionId));
        row.setIpPrefix(AuditChainHash.ipPrefix(ip));
        if (context != null && context.diff() != null) {
            AuditMasking.MaskedDiff masked =
                    masking.mask(context.diff());
            if (masked != null) {
                row.setDiffJson(masked.json());
                row.setDiffHash(masked.hash());
            }
        }
        boolean sensitive = context != null
                && context.sensitive() != null ? context.sensitive()
                : AuditDefaults.VIEW.equals(row.getCategory())
                        || AuditDefaults.EXPORT.equals(row.getCategory())
                        || AuditDefaults.SECRET.equals(row.getCategory())
                        || AuditDefaults.AUTHORITY
                                .equals(row.getCategory())
                        || AuditDefaults.ABAC.equals(row.getCategory());
        row.setSensitive(sensitive);
    }

    /**
     * Allocate seq + hashes under the tenant chain-head row lock,
     * in the caller's transaction/connection. Native SQL because
     * the lock must cover head-read + row-insert + head-update as
     * one unit; the upsert spelling differs PostgreSQL vs H2.
     */
    private void chain(UnifiedAuditEntity row) {
        if (entityManager == null
                || !chainProperties.getChain().isEnabled()) {
            return;
        }
        String tenant = row.getTenantId();
        Instant now = Instant.now();
        if (isPostgres()) {
            entityManager.createNativeQuery(
                    "insert into audit_chain_head"
                            + " (tenant_id, last_seq, last_hash,"
                            + " updated_at) values (?1, 0, null, ?2)"
                            + " on conflict (tenant_id) do nothing")
                    .setParameter(1, tenant)
                    .setParameter(2, java.sql.Timestamp.from(now))
                    .executeUpdate();
        } else {
            insertHeadIfAbsent(tenant, now);
        }
        Object[] head = (Object[]) entityManager.createNativeQuery(
                "select last_seq, last_hash from audit_chain_head"
                        + " where tenant_id = ?1 for update")
                .setParameter(1, tenant).getSingleResult();
        long seq = ((Number) head[0]).longValue() + 1;
        String prevHash = head[1] == null
                ? AuditChainHash.genesis(tenant) : (String) head[1];
        row.setSeq(seq);
        row.setPrevHash(prevHash);
        row.setHashAlg(AuditDefaults.HASH_ALG);
        row.setCreatedAt(now.truncatedTo(
                java.time.temporal.ChronoUnit.MICROS));
        row.setEntryHash(AuditChainHash.entryHash(chainRow(row)));
    }

    /**
     * H2 spelling of insert-if-absent (no ON CONFLICT), guarded by
     * a savepoint: on H2 the NOT EXISTS guard does not see a head
     * row inserted earlier in the same transaction, and a
     * concurrent first write for the same tenant races the same
     * way, so the second insert hits the primary key. Without the
     * savepoint that exception marks the caller transaction
     * rollback-only even though it is caught and logged, silently
     * rolling back the business action the audit row describes
     * (process/case start of a new tenant, 2026-12-25). Rolling
     * back to the savepoint keeps the caller transaction usable;
     * the head row is then read under lock below. Lock-timeout /
     * deadlock outcomes retry a bounded number of times, mirroring
     * AtomicSeedInserter in the content module.
     */
    private void insertHeadIfAbsent(String tenant, Instant now) {
        for (int attempt = 1; ; attempt++) {
            try {
                insertHeadOnce(tenant, now);
                return;
            } catch (HeadInsertRace race) {
                if (attempt >= HEAD_INSERT_ATTEMPTS) {
                    throw new IllegalStateException(
                            "Audit chain head insert kept losing"
                                    + " lock races", race);
                }
                backoff(attempt);
            }
        }
    }

    private void insertHeadOnce(String tenant, Instant now) {
        entityManager.unwrap(org.hibernate.Session.class)
                .doWork(connection -> {
                    Savepoint savepoint =
                            connection.setSavepoint();
                    try (PreparedStatement statement = connection
                            .prepareStatement(
                                    INSERT_HEAD_IF_ABSENT)) {
                        statement.setString(1, tenant);
                        statement.setTimestamp(2,
                                Timestamp.from(now));
                        statement.setString(3, tenant);
                        statement.executeUpdate();
                        connection.releaseSavepoint(savepoint);
                    } catch (SQLException e) {
                        connection.rollback(savepoint);
                        if (SQL_STATE_UNIQUE_VIOLATION
                                .equals(e.getSQLState())) {
                            // Head already exists (earlier write
                            // in this transaction or a concurrent
                            // first write); read it under lock.
                            return;
                        }
                        if (isLockRace(e)) {
                            throw new HeadInsertRace(e);
                        }
                        throw e;
                    }
                });
    }

    private static boolean isLockRace(SQLException e) {
        String state = e.getSQLState();
        // H2 lock timeout 50200 / deadlock 40001; PostgreSQL
        // deadlock 40P01 / lock-not-available 55P03.
        return "50200".equals(state) || "40001".equals(state)
                || "40P01".equals(state) || "55P03".equals(state);
    }

    private static void backoff(int attempt) {
        try {
            Thread.sleep(50L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Audit chain head insert interrupted", e);
        }
    }

    private static final class HeadInsertRace
            extends RuntimeException {
        HeadInsertRace(SQLException cause) {
            super(cause);
        }
    }

    /** Advance the head after the row insert, same transaction. */
    private void advanceHead(UnifiedAuditEntity row) {
        if (row.getSeq() == null || entityManager == null) {
            return;
        }
        entityManager.createNativeQuery(
                "update audit_chain_head set last_seq = ?2,"
                        + " last_hash = ?3, updated_at = ?4"
                        + " where tenant_id = ?1")
                .setParameter(1, row.getTenantId())
                .setParameter(2, row.getSeq())
                .setParameter(3, row.getEntryHash())
                .setParameter(4, java.sql.Timestamp.from(
                        row.getCreatedAt()))
                .executeUpdate();
    }

    static AuditChainHash.Row chainRow(UnifiedAuditEntity row) {
        return new AuditChainHash.Row(row.getTenantId(), row.getSeq(),
                row.getPrevHash(), row.getCreatedAt(), row.getCategory(),
                row.getAction(), row.getActorType(), row.getActor(),
                row.getResourceType(), row.getResourceId(),
                row.getOutcome(), row.getDetail(), row.getScopeType(),
                row.getScopeId(), row.getSubScopeId(),
                row.getScopeDefinitionId(), row.getAuditType(),
                row.getSubType(), row.getPayloadJson(),
                row.getCorrelationId(), row.getSourceModule(),
                row.getScreen(), row.getSessionRef(), row.getIpPrefix(),
                row.getDiffHash(), row.isSensitive());
    }

    private boolean isPostgres() {
        return entityManager.unwrap(org.hibernate.Session.class)
                .doReturningWork(connection -> connection.getMetaData()
                        .getDatabaseProductName()
                        .toLowerCase(java.util.Locale.ROOT)
                        .contains("postgres"));
    }

    /** Save + transactional outbox row (Quickwit projection). */
    private Long persist(UnifiedAuditEntity row) {
        chain(row);
        UnifiedAuditEntity saved = repository.save(row);
        advanceHead(saved);
        // Transactional outbox for the Quickwit projection: same
        // REQUIRES_NEW transaction, payload built from the saved
        // (already redacted) row. Capture is independent of
        // Quickwit being enabled, so enabling it later loses
        // nothing. A capture failure fails the audit write and is
        // logged by the caller like any other audit failure.
        if (quickwitProperties.isCaptureEnabled()) {
            outboxRepository.save(auditEventDocument.newOutboxRow(saved));
        }
        return saved.getId();
    }

    // ---- Scoped audit-trail reads (tenant always bound) ----

    @Transactional(readOnly = true)
    public ScopedTrailPage scopedTrail(String tenantId, String scopeType,
                                       String scopeId, String type,
                                       String subType,
                                       boolean includePayload,
                                       int page, int size,
                                       boolean ascending) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        int cappedSize = size <= 0 ? 50
                : Math.min(size, AuditDefaults.MAX_LIMIT);
        int cappedPage = Math.max(0, page);
        Specification<UnifiedAuditEntity> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenant));
            if (AuditDefaults.SCOPE_TASK.equals(lower(scopeType))) {
                // Task events live on the parent case/process trail
                // with the task as sub-scope (created/claim/comment/
                // document/variable); a task trail must find them
                // there as well as rows scoped to the task itself
                // (wave1b adversarial-1).
                String taskId = scopeId == null ? null : scopeId.trim();
                predicates.add(cb.or(
                        cb.and(cb.equal(root.get("scopeType"),
                                        AuditDefaults.SCOPE_TASK),
                                cb.equal(root.get("scopeId"), taskId)),
                        cb.equal(root.get("subScopeId"), taskId)));
            } else {
                predicates.add(cb.equal(root.get("scopeType"),
                        lower(scopeType)));
                predicates.add(cb.equal(root.get("scopeId"),
                        scopeId == null ? null : scopeId.trim()));
            }
            eq(cb, predicates, root.get("auditType"), type);
            eq(cb, predicates, root.get("subType"), subType);
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Sort sort = Sort.by(ascending ? Sort.Direction.ASC
                : Sort.Direction.DESC, "createdAt", "id");
        Page<UnifiedAuditEntity> result = repository.findAll(spec,
                PageRequest.of(cappedPage, cappedSize, sort));
        return new ScopedTrailPage(
                result.getContent().stream()
                        .map(row -> scopedView(row, includePayload))
                        .toList(),
                result.getTotalElements(), cappedPage, cappedSize);
    }

    @Transactional(readOnly = true)
    public List<TypeInfo> scopedTypeInfo(String tenantId, String scopeType,
                                         String scopeId) {
        Map<String, List<String>> subTypes = new LinkedHashMap<>();
        Map<String, Long> counts = new LinkedHashMap<>();
        List<Object[]> rows = AuditDefaults.SCOPE_TASK.equals(
                lower(scopeType))
                ? repository.taskScopedTypeCounts(
                        AuditDefaults.normalizeTenant(tenantId),
                        scopeId == null ? null : scopeId.trim())
                : repository.scopedTypeCounts(
                        AuditDefaults.normalizeTenant(tenantId),
                        lower(scopeType),
                        scopeId == null ? null : scopeId.trim());
        for (Object[] row : rows) {
            String type = (String) row[0];
            String subType = (String) row[1];
            long count = ((Number) row[2]).longValue();
            counts.merge(type, count, Long::sum);
            List<String> subs = subTypes.computeIfAbsent(type,
                    k -> new ArrayList<>());
            if (subType != null && !subs.contains(subType)) {
                subs.add(subType);
            }
        }
        return counts.keySet().stream()
                .map(type -> new TypeInfo(type,
                        List.copyOf(subTypes.get(type)), counts.get(type)))
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean scopedExistsInTenant(String tenantId, String scopeType,
                                        String scopeId) {
        String id = scopeId == null ? null : scopeId.trim();
        return repository.existsByTenantIdAndScopeTypeAndScopeId(
                AuditDefaults.normalizeTenant(tenantId), lower(scopeType),
                id)
                || (AuditDefaults.SCOPE_TASK.equals(lower(scopeType))
                        && repository.existsByTenantIdAndSubScopeId(
                                AuditDefaults.normalizeTenant(tenantId),
                                id));
    }

    @Transactional(readOnly = true)
    public boolean scopedExistsAnyTenant(String scopeType, String scopeId) {
        String id = scopeId == null ? null : scopeId.trim();
        return repository.existsByScopeTypeAndScopeId(lower(scopeType), id)
                || (AuditDefaults.SCOPE_TASK.equals(lower(scopeType))
                        && repository.existsBySubScopeId(id));
    }

    /** Read one scoped entry back (POST response / tests). */
    @Transactional(readOnly = true)
    public ScopedAuditView scopedById(String tenantId, Long id,
                                      boolean includePayload) {
        return repository.findById(id)
                .filter(row -> AuditDefaults.normalizeTenant(tenantId)
                        .equals(row.getTenantId()))
                .map(row -> scopedView(row, includePayload))
                .orElse(null);
    }

    public ScopedAuditView scopedView(UnifiedAuditEntity row,
                                      boolean includePayload) {
        boolean user = AuditDefaults.ACTOR_USER.equals(row.getActorType());
        return new ScopedAuditView(
                AuditDefaults.AUDIT_ID_PREFIX + row.getId(), row.getId(),
                row.getScopeId(), row.getScopeType(), row.getSubScopeId(),
                row.getScopeDefinitionId(), row.getAuditType(),
                row.getSubType(), row.getDetail(),
                row.getCreatedAt() == null ? null
                        : row.getCreatedAt().toString(),
                user ? AuditDefaults.CREATION_USER
                        : AuditDefaults.CREATION_SYSTEM,
                user ? row.getActor() : null, row.getOutcome(),
                row.getCorrelationId(),
                includePayload ? parsePayload(row.getPayloadJson()) : null);
    }

    @Transactional(readOnly = true)
    public List<AuditView> query(String tenantId, Query query) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        int limit = query == null || query.limit() <= 0 ? 100
                : Math.min(query.limit(), AuditDefaults.MAX_EXPORT);
        int offset = query == null ? 0 : Math.max(0, query.offset());
        Specification<UnifiedAuditEntity> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenant));
            if (query != null) {
                eq(cb, predicates, root.get("category"),
                        upper(query.category()));
                eq(cb, predicates, root.get("actor"), query.actor());
                eq(cb, predicates, root.get("action"), query.action());
                eq(cb, predicates, root.get("resourceType"),
                        query.resourceType());
                eq(cb, predicates, root.get("resourceId"),
                        query.resourceId());
                eq(cb, predicates, root.get("outcome"),
                        upper(query.outcome()));
                eq(cb, predicates, root.get("sourceModule"),
                        lower(query.module()));
                eq(cb, predicates, root.get("screen"),
                        query.screen());
                eq(cb, predicates, root.get("sessionRef"),
                        query.sessionRef());
                eq(cb, predicates, root.get("correlationId"),
                        query.correlationId());
                if (query.sensitive() != null) {
                    predicates.add(cb.equal(root.get("sensitive"),
                            query.sensitive()));
                }
                if (query.seqFrom() != null) {
                    predicates.add(cb.greaterThanOrEqualTo(
                            root.get("seq"), query.seqFrom()));
                }
                if (query.seqTo() != null) {
                    predicates.add(cb.lessThanOrEqualTo(
                            root.get("seq"), query.seqTo()));
                }
                if (query.from() != null) {
                    predicates.add(cb.greaterThanOrEqualTo(
                            root.get("createdAt"), query.from()));
                }
                if (query.to() != null) {
                    predicates.add(cb.lessThanOrEqualTo(
                            root.get("createdAt"), query.to()));
                }
                if (query.q() != null && !query.q().isBlank()) {
                    String like = "%" + query.q().trim().toLowerCase()
                            .replace("%", "\\%").replace("_", "\\_")
                            + "%";
                    predicates.add(cb.or(
                            cb.like(cb.lower(root.get("detail")), like),
                            cb.like(cb.lower(root.get("action")), like),
                            cb.like(cb.lower(root.get("actor")), like),
                            cb.like(cb.lower(root.get("resourceId")),
                                    like)));
                }
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        // Offset paging without a count query: page size = limit,
        // page index derived only when offset aligns; otherwise fetch
        // offset+limit and slice (bounded by MAX_EXPORT+offset cap).
        int fetch = Math.min(offset + limit, AuditDefaults.MAX_EXPORT);
        List<UnifiedAuditEntity> rows = repository.findAll(spec,
                PageRequest.of(0, Math.max(1, fetch),
                        Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .getContent();
        return rows.stream().skip(Math.min(offset, rows.size()))
                .limit(limit).map(UnifiedAuditService::view).toList();
    }

    public static AuditView view(UnifiedAuditEntity row) {
        return new AuditView(row.getId(), row.getTenantId(),
                row.getCategory(), row.getAction(), row.getActorType(),
                row.getActor(), row.getResourceType(), row.getResourceId(),
                row.getOutcome(), row.getDetail(), row.getScopeType(),
                row.getScopeId(), row.getSubScopeId(),
                row.getScopeDefinitionId(), row.getAuditType(),
                row.getSubType(), row.getCorrelationId(),
                row.getCreatedAt() == null ? null
                        : row.getCreatedAt().toString(),
                row.getSeq(), row.getPrevHash(), row.getEntryHash(),
                row.getSourceModule(), row.getScreen(),
                row.getSessionRef(), row.getIpPrefix(),
                row.getDiffJson(), row.getDiffHash(),
                row.isSensitive());
    }

    public static String redact(String detail) {
        if (detail == null) {
            return null;
        }
        // Bearer first: otherwise authorization: Bearer <token>
        // would redact only the word Bearer and leak the token.
        String out = BEARER.matcher(detail)
                .replaceAll("$1 [redacted]");
        out = SECRET_JSON.matcher(out)
                .replaceAll("$1\"[redacted]\"");
        return SECRET_ASSIGNMENT.matcher(out)
                .replaceAll("$1$2[redacted]");
    }

    /** Redacted payload JSON, or null when no payload was given. */
    String payloadJson(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        String json = mapper.writeValueAsString(redactPayload(payload));
        if (json.length() > MAX_PAYLOAD_JSON) {
            return "{\"truncated\":true,\"originalLength\":"
                    + json.length() + "}";
        }
        return json;
    }

    /**
     * Deep-redact a payload: credential-looking keys lose their value
     * (secret:// references stay, they are pointers not secrets) and
     * string values go through the assignment redactor.
     */
    static Object redactPayload(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object v = entry.getValue();
                if (SECRET_KEY.matcher(key).matches()
                        && !(v instanceof String s
                                && s.startsWith("secret://"))) {
                    out.put(key, "[redacted]");
                } else {
                    out.put(key, redactPayload(v));
                }
            }
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(UnifiedAuditService::redactPayload)
                    .toList();
        }
        if (value instanceof String s) {
            return redact(s);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parsePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(payloadJson, Map.class);
        } catch (RuntimeException e) {
            return Map.of("unparsed", payloadJson);
        }
    }

    private static void require(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }

    private static void eq(jakarta.persistence.criteria.CriteriaBuilder cb,
                           List<Predicate> predicates,
                           jakarta.persistence.criteria.Path<String> path,
                           String value) {
        if (value != null && !value.isBlank()) {
            predicates.add(cb.equal(path, value.trim()));
        }
    }

    private static String normalizeCategory(String category) {
        String value = upper(category);
        return value != null && AuditDefaults.CATEGORIES.contains(value)
                ? value : AuditDefaults.CONFIG;
    }

    private static String normalizeActorType(String actorType, String actor) {
        String value = upper(actorType);
        if (AuditDefaults.ACTOR_ASYNC.equals(value)
                || AuditDefaults.ACTOR_SYSTEM.equals(value)
                || AuditDefaults.ACTOR_USER.equals(value)) {
            return value;
        }
        return actor == null || actor.isBlank() ? AuditDefaults.ACTOR_SYSTEM
                : AuditDefaults.ACTOR_USER;
    }

    private static String normalizeOutcome(String outcome) {
        String value = upper(outcome);
        return switch (value == null ? "" : value) {
            case AuditDefaults.ALLOW, AuditDefaults.SUCCESS,
                    AuditDefaults.FAILURE, AuditDefaults.DENIED,
                    AuditDefaults.INVALID, AuditDefaults.ERROR ->
                    value;
            case "OK", "ALLOWED" -> AuditDefaults.SUCCESS;
            // One stored deny outcome: DENIED. Legacy DENY and
            // REJECTED writers normalise to it, never the reverse.
            case AuditDefaults.DENY, "REJECTED" ->
                    AuditDefaults.DENIED;
            default -> AuditDefaults.SUCCESS;
        };
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toUpperCase();
    }

    private static String lower(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toLowerCase();
    }

    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value
                : value.substring(0, max);
    }

    /**
     * Marker scan for backfill idempotency: same LIKE shape the hub
     * backfill used per row ({@code %source=<silo>#<id>;%}), batched
     * into one read of the tenant's marked details.
     */
    @Override
    @Transactional(readOnly = true)
    public java.util.Set<Long> mirroredSourceIds(String tenantId,
                                                 String source) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        String prefix = "source=" + source + "#";
        Specification<UnifiedAuditEntity> spec = (root, cq, cb) -> cb.and(
                cb.equal(root.get("tenantId"), tenant),
                cb.like(root.get("detail"), "%" + prefix + "%"));
        java.util.Set<Long> ids = new java.util.HashSet<>();
        java.util.regex.Pattern marker = java.util.regex.Pattern.compile(
                java.util.regex.Pattern.quote(prefix) + "(\\d+);");
        for (UnifiedAuditEntity row : repository.findAll(spec)) {
            if (row.getDetail() == null) {
                continue;
            }
            java.util.regex.Matcher m = marker.matcher(row.getDetail());
            while (m.find()) {
                ids.add(Long.parseLong(m.group(1)));
            }
        }
        return ids;
    }
}
