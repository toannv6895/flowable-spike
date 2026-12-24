package com.example.spike.recordstore.application;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.recordstore.api.ExternalCallAuditEntry;
import com.example.spike.recordstore.api.ExternalCallEventSink;
import com.example.spike.recordstore.api.ExternalCallException;
import com.example.spike.recordstore.api.ExternalCallJournal;
import com.example.spike.recordstore.api.ExternalCallKeys;
import com.example.spike.recordstore.api.ExternalCallPrepareCommand;
import com.example.spike.recordstore.api.ExternalCallStatus;
import com.example.spike.recordstore.api.ExternalCallTransport;
import com.example.spike.recordstore.api.ExternalCallView;
import com.example.spike.recordstore.domain.RecordIds;

/**
 * Journal gọi ngoài trên PostgreSQL (GĐ4 lát D). Giao thức:
 * prepare tham gia giao dịch nghiệp vụ (ý định nguyên tử);
 * claim CAS PREPARED→SENT commit trước khi chạm mạng nên giết
 * tiến trình giữa gọi để lại SENT→sweeper→UNKNOWN, không bao
 * giờ PREPARED gửi lại mù (F4); kết quả ghi bằng CAS theo chủ
 * claim, kết quả xác nhận đến muộn sau UNKNOWN đóng RECONCILED;
 * UNKNOWN chỉ ra bằng đối soát/gửi lại có chứng minh chưa nhận
 * (F6) hoặc quyết định tay có lý do. Mọi mốc lease/backoff
 * dùng đồng hồ DB (F17), mọi chuyển trạng thái audit cùng giao
 * dịch, đóng journal phát sự kiện qua sink cùng giao dịch (F16).
 */
@Service
@Profile("postgres")
public class JdbcExternalCallJournal implements ExternalCallJournal {

    private static final Logger LOG = LoggerFactory.getLogger(
            JdbcExternalCallJournal.class);
    private static final String COLS = "id, tenant_id, delivery_id,"
            + " destination_key, operation_key, business_key,"
            + " idempotency_key, request_hash, status, attempts,"
            + " reconcile_attempts, reconcilable,"
            + " idempotency_enforced,"
            + " reconcile_late_window_seconds, first_not_found_at,"
            + " provider_ref, resolution, resolved_by,"
            + " resolution_reason, last_error, execution_id,"
            + " correlation_id, version, prepared_at, sent_at,"
            + " unknown_since, next_attempt_at, next_reconcile_at,"
            + " resolved_at";
    private static final int MAX_KEY_LENGTH = 200;
    private static final int MAX_BUSINESS_KEY_LENGTH = 500;

    private final DataSource dataSource;
    private final ObjectProvider<ExternalCallTransport> transport;
    private final ObjectProvider<ExternalCallEventSink> sink;
    private final ExternalCallJournalProperties properties;
    private final ExternalCallBodyCipher cipher;
    private final TransactionTemplate tx;

    public JdbcExternalCallJournal(DataSource dataSource,
            ObjectProvider<ExternalCallTransport> transport,
            ObjectProvider<ExternalCallEventSink> sink,
            ExternalCallJournalProperties properties) {
        this.dataSource = dataSource;
        this.transport = transport;
        this.sink = sink;
        this.properties = properties;
        this.cipher = new ExternalCallBodyCipher(
                properties.getBodyKeyBase64());
        this.tx = new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
    }

    // ---------- prepare ----------

    @Override
    public PrepareResult prepare(ExternalCallPrepareCommand cmd) {
        validate(cmd);
        byte[] body = cmd.body();
        String hash = ExternalCallKeys.sha256Hex(body);
        UUID id = RecordIds.newUuidV7();
        UUID deliveryId = cmd.deliveryId() == null
                ? RecordIds.newUuidV7() : cmd.deliveryId();
        UUID correlationId = cmd.correlationId() == null
                ? RecordIds.newUuidV7() : cmd.correlationId();
        byte[] sealed = cipher.encrypt(body, id.toString());
        String contentType = cmd.contentType() == null
                || cmd.contentType().isBlank()
                ? "application/json" : cmd.contentType().trim();
        return inJoinOrOwnTx(conn -> {
            Savepoint savepoint = conn.setSavepoint();
            try {
                Row row = insertJournal(conn, id, deliveryId,
                        correlationId, contentType, hash, cmd);
                insertBody(conn, row, sealed, hash);
                audit(conn, row, null, "PREPARED", cmd.actorId(),
                        null, null);
                conn.releaseSavepoint(savepoint);
                return new PrepareResult(row.view(), true);
            } catch (SQLException e) {
                if (!isUniqueViolation(e)) {
                    throw e;
                }
                conn.rollback(savepoint);
                conn.releaseSavepoint(savepoint);
                Row existing = findByIdempotency(conn, cmd)
                        .or(() -> findByDelivery(conn, deliveryId))
                        .orElseThrow(() -> new ExternalCallException(
                                ExternalCallException.STORE_ERROR,
                                "Trùng khoá journal nhưng không đọc"
                                        + " được hàng đã có", e));
                if (existing.view().tenantId().equals(cmd.tenantId())
                        && existing.view().destinationKey()
                                .equals(cmd.destinationKey())
                        && existing.view().operationKey()
                                .equals(cmd.operationKey())
                        && existing.view().businessKey()
                                .equals(cmd.businessKey())
                        && existing.view().idempotencyKey()
                                .equals(cmd.idempotencyKey())
                        && existing.view().requestHash().equals(hash)) {
                    return new PrepareResult(existing.view(), false);
                }
                throw new ExternalCallException(
                        ExternalCallException.IDEMPOTENCY_CONFLICT,
                        "Khoá idempotency đã dùng cho ý định khác"
                                + " (khác hash/khoá nghiệp vụ); payload"
                                + " đổi phải là ý định mới, khoá mới");
            }
        });
    }

    private Row insertJournal(Connection conn, UUID id,
            UUID deliveryId, UUID correlationId, String contentType,
            String hash, ExternalCallPrepareCommand cmd)
            throws SQLException {
        String sql = "insert into external_call_journal (id,"
                + " tenant_id, delivery_id, destination_key,"
                + " operation_key, business_key, idempotency_key,"
                + " request_hash, content_type, status, reconcilable,"
                + " idempotency_enforced,"
                + " reconcile_late_window_seconds, next_attempt_at,"
                + " execution_id, correlation_id, prepared_at,"
                + " created_at, updated_at) values (?,?,?,?,?,?,?,?,?,"
                + " 'PREPARED',?,?,?,now(),?,?,now(),now(),now()) returning "
                + COLS + ", content_type";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, id);
            ps.setString(2, cmd.tenantId());
            ps.setObject(3, deliveryId);
            ps.setString(4, cmd.destinationKey());
            ps.setString(5, cmd.operationKey());
            ps.setString(6, cmd.businessKey());
            ps.setString(7, cmd.idempotencyKey());
            ps.setString(8, hash);
            ps.setString(9, contentType);
            ps.setBoolean(10, cmd.reconcilable());
            ps.setBoolean(11, cmd.idempotencyEnforced());
            ps.setLong(12, cmd.reconcileLateWindowSeconds());
            ps.setObject(13, cmd.executionId());
            ps.setObject(14, correlationId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return mapRow(rs);
            }
        }
    }

    private void insertBody(Connection conn, Row row, byte[] sealed,
            String hash) throws SQLException {
        String sql = "insert into external_call_request_body"
                + " (journal_id, tenant_id, ciphertext, encryption,"
                + " body_hash, expires_at, created_at) values"
                + " (?,?,?,'AES-256-GCM',?,"
                + " now() + make_interval(days => ?), now())";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, row.view().id());
            ps.setString(2, row.view().tenantId());
            ps.setBytes(3, sealed);
            ps.setString(4, hash);
            ps.setInt(5, Math.max(1,
                    properties.getBodyRetentionDays()));
            ps.executeUpdate();
        }
    }

    // ---------- read ----------

    @Override
    public Optional<ExternalCallView> find(String tenantId,
                                           UUID journalId) {
        requireText(tenantId, "tenantId");
        return inOwnTx(conn -> selectRow(conn, tenantId, journalId)
                .map(Row::view));
    }

    @Override
    public ExternalCallView get(String tenantId, UUID journalId) {
        return find(tenantId, journalId).orElseThrow(() -> notFound());
    }

    @Override
    public List<ExternalCallView> listByStatus(String tenantId,
            Set<ExternalCallStatus> statuses, String destinationKey,
            int limit, int offset) {
        requireText(tenantId, "tenantId");
        return inOwnTx(conn -> {
            StringBuilder sql = new StringBuilder("select " + COLS
                    + " from external_call_journal where tenant_id = ?");
            List<Object> params = new ArrayList<>();
            params.add(tenantId);
            appendStatusFilter(sql, params, statuses);
            if (destinationKey != null && !destinationKey.isBlank()) {
                sql.append(" and destination_key = ?");
                params.add(destinationKey);
            }
            sql.append(" order by prepared_at desc, id desc"
                    + " limit ? offset ?");
            params.add(clampLimit(limit));
            params.add(Math.max(0, offset));
            return queryRows(conn, sql.toString(), params).stream()
                    .map(Row::view).toList();
        });
    }

    @Override
    public long countByStatus(String tenantId,
            Set<ExternalCallStatus> statuses, String destinationKey) {
        requireText(tenantId, "tenantId");
        return inOwnTx(conn -> {
            StringBuilder sql = new StringBuilder(
                    "select count(*) from external_call_journal"
                            + " where tenant_id = ?");
            List<Object> params = new ArrayList<>();
            params.add(tenantId);
            appendStatusFilter(sql, params, statuses);
            if (destinationKey != null && !destinationKey.isBlank()) {
                sql.append(" and destination_key = ?");
                params.add(destinationKey);
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    sql.toString())) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    @Override
    public List<ExternalCallAuditEntry> auditTrail(String tenantId,
                                                   UUID journalId) {
        get(tenantId, journalId);
        return inOwnTx(conn -> {
            String sql = "select id, journal_id, from_status,"
                    + " to_status, actor_id, reason, detail_code,"
                    + " created_at from external_call_journal_audit"
                    + " where tenant_id = ? and journal_id = ?"
                    + " order by created_at, id";
            List<ExternalCallAuditEntry> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, tenantId);
                ps.setObject(2, journalId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new ExternalCallAuditEntry(
                                rs.getObject(1, UUID.class),
                                rs.getObject(2, UUID.class),
                                rs.getString(3), rs.getString(4),
                                rs.getString(5), rs.getString(6),
                                rs.getString(7),
                                instant(rs, 8)));
                    }
                }
            }
            return out;
        });
    }

    // ---------- dispatch ----------

    @Override
    public DispatchResult dispatch(String tenantId, UUID journalId,
                                   String workerId) {
        requireText(workerId, "workerId");
        ExternalCallTransport port = requireTransport();
        Row row = inOwnTx(conn -> selectRow(conn, tenantId, journalId)
                .orElseThrow(() -> notFound()));
        if (row.view().status() != ExternalCallStatus.PREPARED) {
            return DispatchResult.NOT_CLAIMED;
        }
        byte[] body = loadVerifiedBody(row);
        if (body == null) {
            return failHashMismatch(row, workerId,
                    ExternalCallStatus.PREPARED)
                    ? DispatchResult.HASH_MISMATCH_FAILED
                    : DispatchResult.NOT_CLAIMED;
        }
        Optional<Row> claimed = inOwnTx(conn -> {
            String sql = "update external_call_journal set"
                    + " status = 'SENT', attempts = attempts + 1,"
                    + " send_claimed_by = ?, sent_at = now(),"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'PREPARED'"
                    + " and next_attempt_at <= now() returning " + COLS + ", content_type";
            Optional<Row> updated = updateReturning(conn, sql,
                    workerId, tenantId, journalId);
            if (updated.isPresent()) {
                audit(conn, updated.get(), "PREPARED", "SENT",
                        workerId, null, "claim");
            }
            return updated;
        });
        if (claimed.isEmpty()) {
            return DispatchResult.NOT_CLAIMED;
        }
        ExternalCallTransport.SendOutcome outcome =
                sendSafely(port, claimed.get(), body);
        return recordSendOutcome(claimed.get(), workerId, outcome);
    }

    @Override
    public int dispatchDue(String workerId, int batch) {
        requireTransport();
        List<String[]> due = inOwnTx(conn -> selectDue(conn,
                "select tenant_id, id from external_call_journal"
                        + " where status = 'PREPARED'"
                        + " and next_attempt_at <= now()"
                        + " order by prepared_at, id limit ?",
                clampLimit(batch)));
        int claimed = 0;
        for (String[] item : due) {
            try {
                if (dispatch(item[0], UUID.fromString(item[1]),
                        workerId) != DispatchResult.NOT_CLAIMED) {
                    claimed++;
                }
            } catch (RuntimeException e) {
                LOG.warn("External call dispatch failed for {}: {}",
                        item[1], e.getMessage());
            }
        }
        return claimed;
    }

    @Override
    public int sweepStaleSent(String workerId, Duration staleAfter,
                              int batch) {
        requireText(workerId, "workerId");
        long staleSeconds = Math.max(1, staleAfter.toSeconds());
        return inOwnTx(conn -> {
            String sql = "with stale as (select id from"
                    + " external_call_journal where status = 'SENT'"
                    + " and sent_at <= now()"
                    + " - make_interval(secs => ?)"
                    + " order by sent_at limit ?"
                    + " for update skip locked)"
                    + " update external_call_journal j set"
                    + " status = 'UNKNOWN',"
                    + " unknown_since = coalesce(j.unknown_since,"
                    + " now()),"
                    + " next_reconcile_at = case when j.reconcilable"
                    + " then now() + make_interval(secs => ?)"
                    + " else null end,"
                    + " last_error = 'sent_stale_no_outcome',"
                    + " version = j.version + 1, updated_at = now()"
                    + " where j.id in (select id from stale)"
                    + " returning " + prefixedCols("j");
            List<Row> swept = queryRows(conn, sql,
                    List.of(staleSeconds, clampLimit(batch),
                            properties
                                    .getReconcileInitialDelaySeconds()));
            for (Row row : swept) {
                audit(conn, row, "SENT", "UNKNOWN", workerId, null,
                        "sent_stale_no_outcome");
                LOG.warn("External call {} SENT stale -> UNKNOWN",
                        row.view().id());
            }
            return swept.size();
        });
    }

    // ---------- reconcile ----------

    @Override
    public ReconcileResult reconcile(String tenantId, UUID journalId,
                                     String actorId) {
        requireText(actorId, "actorId");
        ExternalCallTransport port = requireTransport();
        Row row = inOwnTx(conn -> selectRow(conn, tenantId, journalId)
                .orElseThrow(() -> notFound()));
        if (row.view().status() != ExternalCallStatus.UNKNOWN) {
            return ReconcileResult.NOT_UNKNOWN;
        }
        if (!row.view().reconcilable()) {
            throw new ExternalCallException(
                    ExternalCallException.UNKNOWN_NOT_RECONCILABLE,
                    "Đích khai không đối soát tự động được; UNKNOWN"
                            + " chỉ đóng tay có lý do");
        }
        Optional<Row> claimed = inOwnTx(conn -> {
            String sql = "update external_call_journal set"
                    + " reconcile_claimed_by = ?,"
                    + " reconcile_claim_expires_at = now()"
                    + " + make_interval(secs => ?),"
                    + " reconcile_attempts = reconcile_attempts + 1,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'UNKNOWN' and reconcilable"
                    + " and (reconcile_claimed_by is null"
                    + " or reconcile_claim_expires_at <= now()"
                    + " or reconcile_claimed_by = ?)"
                    + " returning " + COLS + ", content_type";
            return updateReturning(conn, sql, actorId,
                    properties.getReconcileClaimLeaseSeconds(),
                    tenantId, journalId, actorId);
        });
        if (claimed.isEmpty()) {
            return ReconcileResult.NOT_CLAIMED;
        }
        Row current = claimed.get();
        ExternalCallTransport.LookupOutcome lookup;
        try {
            lookup = port.lookup(
                    new ExternalCallTransport.LookupRequest(
                            journalId, tenantId,
                            current.view().destinationKey(),
                            current.view().operationKey(),
                            current.view().businessKey(),
                            current.view().idempotencyKey(),
                            current.view().requestHash()));
            if (lookup == null || lookup.kind() == null) {
                lookup = ExternalCallTransport.LookupOutcome
                        .inconclusive("lookup_null_outcome");
            }
        } catch (RuntimeException e) {
            LOG.warn("External call lookup failed for {}: {}",
                    journalId, e.getMessage());
            lookup = ExternalCallTransport.LookupOutcome
                    .inconclusive("lookup_exception");
        }
        return switch (lookup.kind()) {
            case FOUND -> reconcileFound(current, actorId, lookup);
            case NOT_FOUND -> reconcileNotFound(current, actorId,
                    port);
            case INCONCLUSIVE -> reconcileInconclusive(current,
                    actorId, lookup);
        };
    }

    private ReconcileResult reconcileFound(Row row, String actorId,
            ExternalCallTransport.LookupOutcome lookup) {
        if (Boolean.FALSE.equals(lookup.hashMatches())) {
            stayUnknown(row, actorId, "reconcile_hash_mismatch");
            return ReconcileResult.STILL_UNKNOWN_HASH_MISMATCH;
        }
        Optional<Row> closed = inOwnTx(conn -> {
            String sql = "update external_call_journal set"
                    + " status = 'RECONCILED',"
                    + " resolution = 'confirmed_by_provider',"
                    + " provider_ref = coalesce(?, provider_ref),"
                    + " resolved_by = 'reconciler',"
                    + " resolved_at = now(), last_error = null,"
                    + " next_reconcile_at = null,"
                    + " reconcile_claimed_by = null,"
                    + " reconcile_claim_expires_at = null,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'UNKNOWN'"
                    + " and reconcile_claimed_by = ? returning "
                    + COLS + ", content_type";
            Optional<Row> updated = updateReturning(conn, sql,
                    truncate(lookup.providerRef(), 500),
                    row.view().tenantId(), row.view().id(), actorId);
            if (updated.isPresent()) {
                audit(conn, updated.get(), "UNKNOWN", "RECONCILED",
                        actorId, null, "confirmed_by_provider");
                emit(conn, updated.get(),
                        ExternalCallEventSink.Outcome.CONFIRMED);
            }
            return updated;
        });
        return closed.isPresent()
                ? ReconcileResult.RECONCILED_CONFIRMED
                : ReconcileResult.NOT_CLAIMED;
    }

    private ReconcileResult reconcileNotFound(Row row, String actorId,
            ExternalCallTransport port) {
        Instant dbNow = inOwnTx(this::dbNow);
        Instant unknownSince = row.view().unknownSince();
        long window = row.lateWindowSeconds();
        boolean windowElapsed = window > 0 && unknownSince != null
                && !dbNow.isBefore(unknownSince.plusSeconds(window));
        boolean resendAllowed = row.view().idempotencyEnforced()
                || (windowElapsed && row.firstNotFoundAt() != null);
        if (!resendAllowed) {
            stayUnknownNotFound(row, actorId, dbNow);
            return ReconcileResult.STILL_UNKNOWN_NOT_FOUND_WAITING;
        }
        byte[] body = loadVerifiedBody(row);
        if (body == null) {
            return failHashMismatch(row, actorId,
                    ExternalCallStatus.UNKNOWN)
                    ? ReconcileResult.RESENT_FAILED_FINAL
                    : ReconcileResult.NOT_CLAIMED;
        }
        Optional<Row> resent = inOwnTx(conn -> {
            String sql = "update external_call_journal set"
                    + " status = 'SENT', attempts = attempts + 1,"
                    + " send_claimed_by = ?, sent_at = now(),"
                    + " resolution = 'not_received_resent',"
                    + " first_not_found_at = null,"
                    + " next_reconcile_at = null,"
                    + " reconcile_claimed_by = null,"
                    + " reconcile_claim_expires_at = null,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'UNKNOWN'"
                    + " and reconcile_claimed_by = ? returning "
                    + COLS + ", content_type";
            Optional<Row> updated = updateReturning(conn, sql,
                    actorId, row.view().tenantId(), row.view().id(),
                    actorId);
            if (updated.isPresent()) {
                audit(conn, updated.get(), "UNKNOWN", "SENT",
                        actorId, null, "not_received_resent");
            }
            return updated;
        });
        if (resent.isEmpty()) {
            return ReconcileResult.NOT_CLAIMED;
        }
        ExternalCallTransport.SendOutcome outcome =
                sendSafely(port, resent.get(), body);
        DispatchResult result = recordSendOutcome(resent.get(),
                actorId, outcome);
        return switch (result) {
            case CONFIRMED -> ReconcileResult.RESENT_CONFIRMED;
            case ACCEPTED_PENDING -> ReconcileResult.RESENT_ACCEPTED;
            case FAILED_FINAL, HASH_MISMATCH_FAILED ->
                    ReconcileResult.RESENT_FAILED_FINAL;
            case NOT_SENT_RESCHEDULED ->
                    ReconcileResult.RESENT_NOT_SENT_RESCHEDULED;
            default -> ReconcileResult.RESENT_UNKNOWN;
        };
    }

    private ReconcileResult reconcileInconclusive(Row row,
            String actorId,
            ExternalCallTransport.LookupOutcome lookup) {
        stayUnknown(row, actorId,
                sanitizeDetail(lookup.detailCode(),
                        "lookup_inconclusive"));
        return ReconcileResult.STILL_UNKNOWN_LOOKUP_ERROR;
    }

    /** Giữ UNKNOWN + backoff đối soát; hết cửa sổ tự động thì dừng quét. */
    private void stayUnknown(Row row, String actorId,
                             String detailCode) {
        inOwnTx(conn -> {
            Instant now = dbNow(conn);
            boolean autoExhausted = row.view().unknownSince() != null
                    && now.isAfter(row.view().unknownSince()
                            .plus(Duration.ofHours(properties
                                    .getReconcileAutoWindowHours())));
            String sql = "update external_call_journal set"
                    + " last_error = ?,"
                    + " next_reconcile_at = case when ?"
                    + " then null else now()"
                    + " + make_interval(secs => ?) end,"
                    + " reconcile_claimed_by = null,"
                    + " reconcile_claim_expires_at = null,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'UNKNOWN'"
                    + " and reconcile_claimed_by = ? returning "
                    + COLS + ", content_type";
            Optional<Row> updated = updateReturning(conn, sql,
                    detailCode, autoExhausted,
                    reconcileBackoffSeconds(
                            row.view().reconcileAttempts()),
                    row.view().tenantId(), row.view().id(), actorId);
            if (updated.isPresent()) {
                audit(conn, updated.get(), "UNKNOWN", "UNKNOWN",
                        actorId, null, autoExhausted
                                ? "reconcile_auto_window_exhausted"
                                : detailCode);
            }
            return null;
        });
    }

    private void stayUnknownNotFound(Row row, String actorId,
                                     Instant dbNow) {
        inOwnTx(conn -> {
            long backoff = reconcileBackoffSeconds(
                    row.view().reconcileAttempts());
            long waitSeconds = backoff;
            if (row.lateWindowSeconds() > 0
                    && row.view().unknownSince() != null) {
                long untilWindow = Duration.between(dbNow,
                        row.view().unknownSince().plusSeconds(
                                row.lateWindowSeconds()))
                        .toSeconds();
                waitSeconds = Math.max(backoff, untilWindow);
            }
            String sql = "update external_call_journal set"
                    + " first_not_found_at = coalesce("
                    + "first_not_found_at, now()),"
                    + " last_error = 'reconcile_not_found_waiting',"
                    + " next_reconcile_at = now()"
                    + " + make_interval(secs => ?),"
                    + " reconcile_claimed_by = null,"
                    + " reconcile_claim_expires_at = null,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'UNKNOWN'"
                    + " and reconcile_claimed_by = ? returning "
                    + COLS + ", content_type";
            Optional<Row> updated = updateReturning(conn, sql,
                    Math.max(1, waitSeconds), row.view().tenantId(),
                    row.view().id(), actorId);
            if (updated.isPresent()) {
                audit(conn, updated.get(), "UNKNOWN", "UNKNOWN",
                        actorId, null,
                        "reconcile_not_found_waiting");
            }
            return null;
        });
    }

    @Override
    public int reconcileDue(String workerId, int batch) {
        requireTransport();
        List<String[]> due = inOwnTx(conn -> selectDue(conn,
                "select tenant_id, id from external_call_journal"
                        + " where status = 'UNKNOWN' and reconcilable"
                        + " and next_reconcile_at is not null"
                        + " and next_reconcile_at <= now()"
                        + " order by next_reconcile_at, prepared_at"
                        + " limit ?",
                clampLimit(batch)));
        int attempted = 0;
        for (String[] item : due) {
            try {
                ReconcileResult result = reconcile(item[0],
                        UUID.fromString(item[1]), workerId);
                if (result != ReconcileResult.NOT_CLAIMED
                        && result != ReconcileResult.NOT_UNKNOWN) {
                    attempted++;
                }
            } catch (RuntimeException e) {
                LOG.warn("External call reconcile failed for {}: {}",
                        item[1], e.getMessage());
            }
        }
        return attempted;
    }

    // ---------- manual / replay / purge ----------

    @Override
    public ExternalCallView resolveManually(String tenantId,
            UUID journalId, String actorId,
            ManualResolution resolution, String reason) {
        requireText(actorId, "actorId");
        if (resolution == null) {
            throw validation("resolution bắt buộc");
        }
        if (reason == null || reason.isBlank()) {
            throw validation("Đóng UNKNOWN tay bắt buộc lý do");
        }
        String trimmedReason = truncate(reason.trim(), 2_000);
        return inOwnTx(conn -> {
            Row row = selectRow(conn, tenantId, journalId)
                    .orElseThrow(() -> notFound());
            if (row.view().status() != ExternalCallStatus.UNKNOWN) {
                throw new ExternalCallException(
                        ExternalCallException.STATE_CONFLICT,
                        "Journal đang ở trạng thái "
                                + row.view().status()
                                + ", chỉ đóng tay được từ UNKNOWN");
            }
            String sql = "update external_call_journal set"
                    + " status = 'RECONCILED', resolution = ?,"
                    + " resolved_by = ?, resolution_reason = ?,"
                    + " resolved_at = now(), last_error = null,"
                    + " next_reconcile_at = null,"
                    + " reconcile_claimed_by = null,"
                    + " reconcile_claim_expires_at = null,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'UNKNOWN' and version = ?"
                    + " returning " + COLS + ", content_type";
            Row closed = updateReturning(conn, sql,
                    resolution.dbValue(), actorId, trimmedReason,
                    tenantId, journalId, row.view().version())
                    .orElseThrow(() -> new ExternalCallException(
                            ExternalCallException.STATE_CONFLICT,
                            "UNKNOWN đã được người khác đóng trước;"
                                    + " tải lại trạng thái hiện tại"));
            audit(conn, closed, "UNKNOWN", "RECONCILED", actorId,
                    trimmedReason, resolution.dbValue());
            emit(conn, closed, resolution
                    == ManualResolution.MANUAL_CONFIRMED
                    ? ExternalCallEventSink.Outcome.CONFIRMED
                    : ExternalCallEventSink.Outcome.FAILED);
            return closed.view();
        });
    }

    @Override
    public void replay(String tenantId, UUID journalId,
                       String actorId) {
        ExternalCallView view = get(tenantId, journalId);
        throw new ExternalCallException(
                ExternalCallException.REPLAY_FORBIDDEN,
                "Replay trực tiếp bị cấm cho gọi ngoài (journal đang "
                        + view.status() + "); đi đường dispatch"
                        + " PREPARED, đối soát/gửi lại có chứng minh"
                        + " chưa nhận, hoặc đóng tay có lý do");
    }

    @Override
    public int purgeExpiredBodies(int batch) {
        return inOwnTx(conn -> {
            String sql = "delete from external_call_request_body"
                    + " where journal_id in (select b.journal_id"
                    + " from external_call_request_body b"
                    + " join external_call_journal j"
                    + " on j.id = b.journal_id"
                    + " where b.expires_at <= now()"
                    + " and j.status in ('CONFIRMED',"
                    + " 'FAILED_FINAL', 'RECONCILED') limit ?)";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, clampLimit(batch));
                return ps.executeUpdate();
            }
        });
    }

    // ---------- send outcome ----------

    private ExternalCallTransport.SendOutcome sendSafely(
            ExternalCallTransport port, Row row, byte[] body) {
        try {
            ExternalCallTransport.SendOutcome outcome = port.send(
                    new ExternalCallTransport.SendRequest(
                            row.view().id(), row.view().tenantId(),
                            row.view().destinationKey(),
                            row.view().operationKey(),
                            row.view().businessKey(),
                            row.view().idempotencyKey(), body,
                            row.contentType(),
                            row.view().correlationId()));
            if (outcome == null || outcome.kind() == null) {
                return ExternalCallTransport.SendOutcome
                        .unknown("transport_null_outcome");
            }
            return outcome;
        } catch (RuntimeException e) {
            // Adapter ném lỗi = không chứng minh được chưa gửi:
            // bảo thủ vào UNKNOWN, không retry mù (F5).
            LOG.warn("External call send threw for {}: {}",
                    row.view().id(), e.getMessage());
            return ExternalCallTransport.SendOutcome
                    .unknown("transport_exception");
        }
    }

    private DispatchResult recordSendOutcome(Row claimed,
            String workerId,
            ExternalCallTransport.SendOutcome outcome) {
        return inOwnTx(conn -> {
            Optional<Row> updated = switch (outcome.kind()) {
                case CONFIRMED -> updateReturning(conn,
                        "update external_call_journal set"
                        + " status = 'CONFIRMED',"
                        + " resolution = case when resolution"
                        + " = 'not_received_resent' then resolution"
                        + " else 'confirmed_by_provider' end,"
                        + " provider_ref = coalesce(?, provider_ref),"
                        + " resolved_by = ?, resolved_at = now(),"
                        + " last_error = null,"
                        + " next_reconcile_at = null,"
                        + " version = version + 1, updated_at = now()"
                        + " where tenant_id = ? and id = ?"
                        + " and status = 'SENT'"
                        + " and send_claimed_by = ? returning "
                        + COLS + ", content_type",
                        truncate(outcome.providerRef(), 500),
                        workerId, claimed.view().tenantId(),
                        claimed.view().id(), workerId);
                case ACCEPTED -> updateReturning(conn,
                        "update external_call_journal set"
                        + " provider_ref = coalesce(?, provider_ref),"
                        + " last_error = 'http_202_accepted',"
                        + " version = version + 1, updated_at = now()"
                        + " where tenant_id = ? and id = ?"
                        + " and status = 'SENT'"
                        + " and send_claimed_by = ? returning "
                        + COLS + ", content_type",
                        truncate(outcome.providerRef(), 500),
                        claimed.view().tenantId(),
                        claimed.view().id(), workerId);
                case REJECTED_FINAL -> updateReturning(conn,
                        "update external_call_journal set"
                        + " status = 'FAILED_FINAL',"
                        + " resolution = 'rejected_final',"
                        + " resolved_by = ?, resolved_at = now(),"
                        + " last_error = ?,"
                        + " next_reconcile_at = null,"
                        + " version = version + 1, updated_at = now()"
                        + " where tenant_id = ? and id = ?"
                        + " and status = 'SENT'"
                        + " and send_claimed_by = ? returning "
                        + COLS + ", content_type",
                        workerId,
                        sanitizeDetail(outcome.detailCode(),
                                "rejected_final"),
                        claimed.view().tenantId(),
                        claimed.view().id(), workerId);
                case NOT_SENT -> claimed.view().attempts()
                        >= Math.max(1,
                                properties.getMaxSendAttempts())
                        ? updateReturning(conn,
                        "update external_call_journal set"
                        + " status = 'FAILED_FINAL',"
                        + " resolution = 'not_sent_exhausted',"
                        + " resolved_by = ?, resolved_at = now(),"
                        + " last_error = ?,"
                        + " version = version + 1, updated_at = now()"
                        + " where tenant_id = ? and id = ?"
                        + " and status = 'SENT'"
                        + " and send_claimed_by = ? returning "
                        + COLS + ", content_type",
                        workerId,
                        sanitizeDetail(outcome.detailCode(),
                                "not_sent"),
                        claimed.view().tenantId(),
                        claimed.view().id(), workerId)
                        : updateReturning(conn,
                        "update external_call_journal set"
                        + " status = 'PREPARED',"
                        + " send_claimed_by = null, sent_at = null,"
                        + " next_attempt_at = now()"
                        + " + make_interval(secs => ?),"
                        + " last_error = ?,"
                        + " version = version + 1, updated_at = now()"
                        + " where tenant_id = ? and id = ?"
                        + " and status = 'SENT'"
                        + " and send_claimed_by = ? returning "
                        + COLS + ", content_type",
                        sendBackoffSeconds(
                                claimed.view().attempts()),
                        sanitizeDetail(outcome.detailCode(),
                                "not_sent"),
                        claimed.view().tenantId(),
                        claimed.view().id(), workerId);
                case DUPLICATE_RECEIVED, UNKNOWN -> updateReturning(
                        conn,
                        "update external_call_journal set"
                        + " status = 'UNKNOWN',"
                        + " unknown_since = coalesce(unknown_since,"
                        + " now()),"
                        + " provider_ref = coalesce(?, provider_ref),"
                        + " last_error = ?,"
                        + " next_reconcile_at = case when reconcilable"
                        + " then now() + make_interval(secs => ?)"
                        + " else null end,"
                        + " version = version + 1, updated_at = now()"
                        + " where tenant_id = ? and id = ?"
                        + " and status = 'SENT'"
                        + " and send_claimed_by = ? returning "
                        + COLS + ", content_type",
                        truncate(outcome.providerRef(), 500),
                        sanitizeDetail(outcome.detailCode(),
                                outcome.kind().name().toLowerCase()),
                        properties
                                .getReconcileInitialDelaySeconds(),
                        claimed.view().tenantId(),
                        claimed.view().id(), workerId);
            };
            if (updated.isPresent()) {
                Row row = updated.get();
                audit(conn, row, "SENT", row.view().status().name(),
                        workerId, null,
                        sanitizeDetail(outcome.detailCode(),
                                outcome.kind().name().toLowerCase()));
                if (row.view().status()
                        == ExternalCallStatus.CONFIRMED) {
                    emit(conn, row,
                            ExternalCallEventSink.Outcome.CONFIRMED);
                } else if (row.view().status()
                        == ExternalCallStatus.FAILED_FINAL) {
                    emit(conn, row,
                            ExternalCallEventSink.Outcome.FAILED);
                }
                return switch (row.view().status()) {
                    case CONFIRMED -> DispatchResult.CONFIRMED;
                    case SENT -> DispatchResult.ACCEPTED_PENDING;
                    case FAILED_FINAL -> DispatchResult.FAILED_FINAL;
                    case PREPARED ->
                            DispatchResult.NOT_SENT_RESCHEDULED;
                    default -> DispatchResult.UNKNOWN;
                };
            }
            return lateOutcome(conn, claimed, workerId, outcome);
        });
    }

    /**
     * Kết quả về sau khi sweeper đã đưa SENT→UNKNOWN (gọi dài
     * hơn ngưỡng stale): xác nhận của đích vẫn đóng được
     * RECONCILED; kết quả khác giữ UNKNOWN cho đối soát/tay,
     * audit ghi rõ kết quả muộn bị bỏ qua.
     */
    private DispatchResult lateOutcome(Connection conn, Row claimed,
            String workerId,
            ExternalCallTransport.SendOutcome outcome)
            throws SQLException {
        Row current = selectRow(conn, claimed.view().tenantId(),
                claimed.view().id()).orElseThrow(() -> notFound());
        if (current.view().status() == ExternalCallStatus.UNKNOWN
                && outcome.kind() == ExternalCallTransport
                        .SendOutcomeKind.CONFIRMED) {
            Optional<Row> closed = updateReturning(conn,
                    "update external_call_journal set"
                    + " status = 'RECONCILED',"
                    + " resolution = 'confirmed_by_provider',"
                    + " provider_ref = coalesce(?, provider_ref),"
                    + " resolved_by = ?, resolved_at = now(),"
                    + " last_error = null, next_reconcile_at = null,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = 'UNKNOWN' returning " + COLS + ", content_type",
                    truncate(outcome.providerRef(), 500), workerId,
                    claimed.view().tenantId(), claimed.view().id());
            if (closed.isPresent()) {
                audit(conn, closed.get(), "UNKNOWN", "RECONCILED",
                        workerId, null, "late_confirmed_outcome");
                emit(conn, closed.get(),
                        ExternalCallEventSink.Outcome.CONFIRMED);
                return DispatchResult.CONFIRMED;
            }
        }
        audit(conn, current, current.view().status().name(),
                current.view().status().name(), workerId, null,
                "late_outcome_ignored_"
                        + outcome.kind().name().toLowerCase());
        return switch (current.view().status()) {
            case CONFIRMED, RECONCILED -> DispatchResult.CONFIRMED;
            case FAILED_FINAL -> DispatchResult.FAILED_FINAL;
            case PREPARED -> DispatchResult.NOT_SENT_RESCHEDULED;
            case SENT -> DispatchResult.ACCEPTED_PENDING;
            case UNKNOWN -> DispatchResult.UNKNOWN;
        };
    }

    /** Thân đóng băng lệch hash/thiếu: hỏng vận hành, không gửi (F7). */
    private boolean failHashMismatch(Row row, String actorId,
            ExternalCallStatus fromStatus) {
        return inOwnTx(conn -> {
            Optional<Row> updated = updateReturning(conn,
                    "update external_call_journal set"
                    + " status = 'FAILED_FINAL',"
                    + " resolution = 'hash_mismatch',"
                    + " resolved_by = ?, resolved_at = now(),"
                    + " last_error = 'request_body_hash_mismatch',"
                    + " next_reconcile_at = null,"
                    + " reconcile_claimed_by = null,"
                    + " reconcile_claim_expires_at = null,"
                    + " version = version + 1, updated_at = now()"
                    + " where tenant_id = ? and id = ?"
                    + " and status = ? returning " + COLS + ", content_type",
                    actorId, row.view().tenantId(), row.view().id(),
                    fromStatus.name());
            if (updated.isPresent()) {
                audit(conn, updated.get(), fromStatus.name(),
                        "FAILED_FINAL", actorId, null,
                        "request_body_hash_mismatch");
                emit(conn, updated.get(),
                        ExternalCallEventSink.Outcome.FAILED);
                LOG.warn("External call {} body hash mismatch,"
                        + " not sent", row.view().id());
                return true;
            }
            return false;
        });
    }

    /**
     * Giải mã + kiểm hash thân đóng băng; null = lệch hash hoặc
     * thân thiếu (caller chuyển FAILED_FINAL, không gửi).
     */
    private byte[] loadVerifiedBody(Row row) {
        byte[] sealed = inOwnTx(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "select ciphertext from"
                            + " external_call_request_body"
                            + " where journal_id = ? and tenant_id = ?")) {
                ps.setObject(1, row.view().id());
                ps.setString(2, row.view().tenantId());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getBytes(1) : null;
                }
            }
        });
        if (sealed == null) {
            return null;
        }
        byte[] body = cipher.decrypt(sealed,
                row.view().id().toString());
        return ExternalCallKeys.sha256Hex(body)
                .equals(row.view().requestHash()) ? body : null;
    }

    // ---------- helpers ----------

    private record Row(ExternalCallView view, String contentType,
                       long lateWindowSeconds,
                       Instant firstNotFoundAt) {
    }

    private interface SqlWork<T> {
        T run(Connection conn) throws SQLException;
    }

    private <T> T inOwnTx(SqlWork<T> work) {
        return tx.execute(status -> {
            Connection conn = DataSourceUtils.getConnection(dataSource);
            try {
                return work.run(conn);
            } catch (SQLException e) {
                throw storeError(e);
            } finally {
                DataSourceUtils.releaseConnection(conn, dataSource);
            }
        });
    }

    private <T> T inJoinOrOwnTx(SqlWork<T> work) {
        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {
            Connection conn = DataSourceUtils.getConnection(dataSource);
            try {
                return work.run(conn);
            } catch (SQLException e) {
                throw storeError(e);
            } finally {
                DataSourceUtils.releaseConnection(conn, dataSource);
            }
        }
        return inOwnTx(work);
    }

    private ExternalCallTransport requireTransport() {
        ExternalCallTransport port = transport.getIfAvailable();
        if (port == null) {
            throw new ExternalCallException(
                    ExternalCallException.TRANSPORT_MISSING,
                    "Chưa nối adapter transport gọi ngoài; journal"
                            + " giữ nguyên trạng thái, không gửi");
        }
        return port;
    }

    private void emit(Connection conn, Row row,
            ExternalCallEventSink.Outcome outcome) {
        ExternalCallEventSink eventSink = sink.getIfAvailable();
        if (eventSink == null) {
            return;
        }
        eventSink.onResolved(new ExternalCallEventSink
                .ResolutionEvent(row.view().id(),
                        row.view().tenantId(),
                        row.view().destinationKey(),
                        row.view().operationKey(),
                        row.view().businessKey(),
                        row.view().idempotencyKey(), outcome,
                        row.view().resolution(),
                        row.view().providerRef(),
                        row.view().executionId(),
                        row.view().correlationId()));
    }

    private void audit(Connection conn, Row row, String fromStatus,
            String toStatus, String actorId, String reason,
            String detailCode) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into external_call_journal_audit (id,"
                        + " journal_id, tenant_id, from_status,"
                        + " to_status, actor_id, reason, detail_code)"
                        + " values (?,?,?,?,?,?,?,?)")) {
            ps.setObject(1, RecordIds.newUuidV7());
            ps.setObject(2, row.view().id());
            ps.setString(3, row.view().tenantId());
            ps.setString(4, fromStatus);
            ps.setString(5, toStatus);
            ps.setString(6, actorId);
            ps.setString(7, reason);
            ps.setString(8, detailCode == null ? null
                    : sanitizeDetail(detailCode, detailCode));
            ps.executeUpdate();
        }
    }

    private Optional<Row> selectRow(Connection conn, String tenantId,
            UUID journalId) throws SQLException {
        List<Row> rows = queryRows(conn, "select " + COLS
                + ", content_type from external_call_journal"
                + " where tenant_id = ? and id = ?",
                List.of(tenantId, journalId));
        return rows.stream().findFirst();
    }

    private Optional<Row> findByIdempotency(Connection conn,
            ExternalCallPrepareCommand cmd) {
        try {
            List<Row> rows = queryRows(conn, "select " + COLS
                    + ", content_type from external_call_journal"
                    + " where tenant_id = ? and destination_key = ?"
                    + " and idempotency_key = ?",
                    List.of(cmd.tenantId(), cmd.destinationKey(),
                            cmd.idempotencyKey()));
            return rows.stream().findFirst();
        } catch (SQLException e) {
            throw storeError(e);
        }
    }

    private Optional<Row> findByDelivery(Connection conn,
                                         UUID deliveryId) {
        try {
            List<Row> rows = queryRows(conn, "select " + COLS
                    + ", content_type from external_call_journal"
                    + " where delivery_id = ?",
                    List.of(deliveryId));
            return rows.stream().findFirst();
        } catch (SQLException e) {
            throw storeError(e);
        }
    }

    private List<String[]> selectDue(Connection conn, String sql,
            int batch) throws SQLException {
        List<String[]> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, batch);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new String[] { rs.getString(1),
                            rs.getObject(2, UUID.class).toString() });
                }
            }
        }
        return out;
    }

    private Optional<Row> updateReturning(Connection conn, String sql,
            Object... params) throws SQLException {
        List<Row> rows = queryRows(conn, sql,
                java.util.Arrays.asList(params));
        return rows.stream().findFirst();
    }

    private List<Row> queryRows(Connection conn, String sql,
            List<Object> params) throws SQLException {
        List<Row> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapRow(rs));
                }
            }
        }
        return out;
    }

    private static void bind(PreparedStatement ps,
            List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            ps.setObject(i + 1, params.get(i));
        }
    }

    private Row mapRow(ResultSet rs) throws SQLException {
        ExternalCallView view = new ExternalCallView(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("delivery_id", UUID.class),
                rs.getString("destination_key"),
                rs.getString("operation_key"),
                rs.getString("business_key"),
                rs.getString("idempotency_key"),
                rs.getString("request_hash"),
                ExternalCallStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                rs.getInt("reconcile_attempts"),
                rs.getBoolean("reconcilable"),
                rs.getBoolean("idempotency_enforced"),
                rs.getString("provider_ref"),
                rs.getString("resolution"),
                rs.getString("resolved_by"),
                rs.getString("resolution_reason"),
                rs.getString("last_error"),
                rs.getObject("execution_id", UUID.class),
                rs.getObject("correlation_id", UUID.class),
                rs.getLong("version"),
                instant(rs, "prepared_at"),
                instant(rs, "sent_at"),
                instant(rs, "unknown_since"),
                instant(rs, "next_attempt_at"),
                instant(rs, "next_reconcile_at"),
                instant(rs, "resolved_at"));
        String contentType = "application/json";
        try {
            String value = rs.getString("content_type");
            if (value != null) {
                contentType = value;
            }
        } catch (SQLException ignored) {
            // RETURNING không kèm content_type ở vài đường cập nhật;
            // thân gửi dùng mặc định, hash vẫn kiểm trên byte thật.
        }
        return new Row(view, contentType,
                rs.getLong("reconcile_late_window_seconds"),
                instant(rs, "first_not_found_at"));
    }

    private static Instant instant(ResultSet rs, String column)
            throws SQLException {
        OffsetDateTime value = rs.getObject(column,
                OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static Instant instant(ResultSet rs, int index)
            throws SQLException {
        OffsetDateTime value = rs.getObject(index,
                OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private Instant dbNow(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "select now()");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getObject(1, OffsetDateTime.class).toInstant();
        }
    }

    private static String prefixedCols(String alias) {
        return java.util.Arrays.stream(COLS.split(", "))
                .map(c -> alias + "." + c.trim())
                .collect(Collectors.joining(", "))
                + ", " + alias + ".content_type";
    }

    private void appendStatusFilter(StringBuilder sql,
            List<Object> params, Set<ExternalCallStatus> statuses) {
        if (statuses == null || statuses.isEmpty()) {
            return;
        }
        sql.append(" and status in (");
        sql.append(statuses.stream().map(s -> "?")
                .collect(Collectors.joining(", ")));
        sql.append(")");
        statuses.forEach(s -> params.add(s.name()));
    }

    private long sendBackoffSeconds(int attempts) {
        long base = Math.min(300L,
                5L << Math.min(6, Math.max(0, attempts - 1)));
        return base + ThreadLocalRandom.current()
                .nextLong(Math.max(1, base / 5));
    }

    private long reconcileBackoffSeconds(int reconcileAttempts) {
        long initial = Math.max(1,
                properties.getReconcileInitialDelaySeconds());
        long delay = initial << Math.min(10,
                Math.max(0, reconcileAttempts - 1));
        return Math.min(properties.getReconcileMaxDelaySeconds(),
                delay);
    }

    private void validate(ExternalCallPrepareCommand cmd) {
        if (cmd == null) {
            throw validation("Lệnh prepare bắt buộc");
        }
        requireText(cmd.tenantId(), "tenantId");
        requireText(cmd.destinationKey(), "destinationKey");
        requireText(cmd.operationKey(), "operationKey");
        requireText(cmd.businessKey(), "businessKey");
        requireText(cmd.idempotencyKey(), "idempotencyKey");
        requireText(cmd.actorId(), "actorId");
        checkLength(cmd.destinationKey(), MAX_KEY_LENGTH,
                "destinationKey");
        checkLength(cmd.operationKey(), MAX_KEY_LENGTH,
                "operationKey");
        checkLength(cmd.idempotencyKey(), MAX_KEY_LENGTH,
                "idempotencyKey");
        checkLength(cmd.businessKey(), MAX_BUSINESS_KEY_LENGTH,
                "businessKey");
        if (cmd.body() == null) {
            throw validation("Thân yêu cầu đóng băng bắt buộc"
                    + " (mảng rỗng nếu đích không nhận thân)");
        }
        if (cmd.body().length > Math.max(1,
                properties.getMaxBodyBytes())) {
            throw validation("Thân yêu cầu " + cmd.body().length
                    + " byte vượt trần " + properties.getMaxBodyBytes()
                    + " byte");
        }
        if (cmd.reconcileLateWindowSeconds() < 0) {
            throw validation(
                    "reconcileLateWindowSeconds không được âm");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw validation(field + " bắt buộc, không rỗng");
        }
    }

    private static void checkLength(String value, int max,
                                    String field) {
        if (value.length() > max) {
            throw validation(field + " dài " + value.length()
                    + " ký tự, trần " + max);
        }
    }

    private static ExternalCallException validation(String message) {
        return new ExternalCallException(
                ExternalCallException.VALIDATION, message);
    }

    private static ExternalCallException notFound() {
        return new ExternalCallException(
                ExternalCallException.NOT_FOUND,
                "Không tìm thấy journal gọi ngoài");
    }

    private static ExternalCallException storeError(
            SQLException e) {
        return new ExternalCallException(
                ExternalCallException.STORE_ERROR,
                "Lỗi lưu trữ journal gọi ngoài: " + e.getMessage(),
                e);
    }

    private static boolean isUniqueViolation(SQLException e) {
        return "23505".equals(e.getSQLState());
    }

    private static int clampLimit(int limit) {
        return Math.min(500, Math.max(1, limit));
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value
                : value.substring(0, max);
    }

    /** Mã lỗi vận hành: chỉ ký tự an toàn, không thân đáp ứng/secret. */
    private static String sanitizeDetail(String value,
                                         String fallback) {
        String source = value == null || value.isBlank()
                ? fallback : value;
        String cleaned = source.replaceAll("[^A-Za-z0-9_.-]", "_");
        return truncate(cleaned, 120);
    }
}
