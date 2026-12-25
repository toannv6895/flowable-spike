package com.example.spike.allocation.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.allocation.api.AllocationApi.AmountCommand;
import com.example.spike.allocation.api.AllocationApi.CreateMatchDocument;
import com.example.spike.allocation.api.AllocationApi.CreateMatchLink;
import com.example.spike.allocation.api.AllocationApi.CreatePool;
import com.example.spike.allocation.api.AllocationApi.EventView;
import com.example.spike.allocation.api.AllocationApi.MatchDocumentView;
import com.example.spike.allocation.api.AllocationApi.MatchGroupView;
import com.example.spike.allocation.api.AllocationApi.MatchLinkView;
import com.example.spike.allocation.api.AllocationApi.MatchStatus;
import com.example.spike.allocation.api.AllocationApi.PoolView;
import com.example.spike.allocation.api.AllocationApi.ReservationStatus;
import com.example.spike.allocation.api.AllocationApi.ReservationView;
import com.example.spike.allocation.api.AllocationApi.ReserveCommand;
import com.example.spike.allocation.api.AllocationApi.SweepResult;
import com.example.spike.allocation.api.AllocationException;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;

/**
 * Engine allocation JDBC (ADR-0013). Cơ học adopt: khoá hàng
 * {@code FOR UPDATE} theo thứ tự chuẩn hoá (pool trước reservation,
 * chứng từ theo docKey) rồi đọc lại dưới khoá — hai yêu cầu đua
 * nhau không cùng thấy một sức chứa trống. Bất biến
 * held+consumed ≤ capacity còn được CHECK ở DB làm lưới cuối.
 */
@Service
class JdbcAllocationService
        implements com.example.spike.allocation.api.AllocationService {

    private static final Pattern KEY =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final JdbcTemplate jdbc;
    private final AllocationAccess access;
    private final ObjectProvider<AuditTrail> audit;

    JdbcAllocationService(JdbcTemplate jdbc, AllocationAccess access,
                          ObjectProvider<AuditTrail> audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
    }

    // ---------- Pool ----------

    @Override
    @Transactional
    public PoolView createPool(ActorContext actor, CreatePool command) {
        access.require(actor, AllocationPermissions.POOL_UPDATE);
        String poolKey = requireKey(command.poolKey(), "poolKey");
        requireNonNegative(command.capacity(), "capacity");
        Instant now = Instant.now();
        try {
            jdbc.update("insert into allocation_pool (tenant_id, pool_key,"
                    + " label, unit, capacity, held, consumed,"
                    + " allow_partial, waitlist_enabled, status, version,"
                    + " created_by, created_at, updated_at)"
                    + " values (?,?,?,?,?,0,0,?,?,'ACTIVE',1,?,?,?)",
                    actor.tenantId(), poolKey, command.label(),
                    command.unit(), command.capacity(),
                    command.allowPartial(), command.waitlistEnabled(),
                    actor.userId(), Timestamp.from(now),
                    Timestamp.from(now));
        } catch (DuplicateKeyException e) {
            throw AllocationException.conflict("Pool đã tồn tại: " + poolKey);
        }
        event(actor, "pool", poolKey, "POOL_CREATED", command.capacity(),
                null, poolKey, null);
        audit(actor, "pool.create", "allocation_pool", poolKey);
        return poolRow(actor.tenantId(), poolKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PoolView> pools(ActorContext actor) {
        access.require(actor, AllocationPermissions.POOL_VIEW);
        return jdbc.query("select * from allocation_pool"
                + " where tenant_id=? order by pool_key",
                POOL_MAPPER, actor.tenantId());
    }

    @Override
    @Transactional(readOnly = true)
    public PoolView pool(ActorContext actor, String poolKey) {
        access.require(actor, AllocationPermissions.POOL_VIEW);
        return poolRow(actor.tenantId(), requireKey(poolKey, "poolKey"));
    }

    @Override
    @Transactional
    public PoolView setCapacity(ActorContext actor, String poolKey,
                                BigDecimal capacity,
                                Long expectedVersion) {
        access.require(actor, AllocationPermissions.POOL_UPDATE);
        requireKey(poolKey, "poolKey");
        requireNonNegative(capacity, "capacity");
        PoolView pool = lockPool(actor.tenantId(), poolKey);
        if (expectedVersion != null
                && expectedVersion != pool.version()) {
            throw AllocationException.conflict(
                    "Pool đã thay đổi, tải lại trước khi sửa sức chứa");
        }
        BigDecimal committed = pool.held().add(pool.consumed());
        if (capacity.compareTo(committed) < 0) {
            throw AllocationException.insufficient(
                    "Sức chứa mới nhỏ hơn phần đã giữ/đã dùng");
        }
        jdbc.update("update allocation_pool set capacity=?,"
                + " version=version+1, updated_at=?"
                + " where tenant_id=? and pool_key=?",
                capacity, Timestamp.from(Instant.now()),
                actor.tenantId(), poolKey);
        event(actor, "pool", poolKey, "POOL_CAPACITY", capacity,
                pool.capacity().toPlainString(), poolKey, null);
        promote(actor, poolKey);
        audit(actor, "pool.capacity", "allocation_pool", poolKey);
        return poolRow(actor.tenantId(), poolKey);
    }

    // ---------- Reservation ----------

    @Override
    @Transactional
    public ReservationView reserve(ActorContext actor,
                                   ReserveCommand command,
                                   String idempotencyKey) {
        access.require(actor, AllocationPermissions.RESERVATION_CREATE);
        String poolKey = requireKey(command.poolKey(), "poolKey");
        requirePositive(command.amount(), "amount");
        PoolView pool = lockPool(actor.tenantId(), poolKey);
        String hash = hash("reserve", poolKey, command.demandTypeKey(),
                str(command.demandRecordId()), command.demandRef(),
                command.amount().toPlainString(),
                str(command.priority()), str(command.expiresAt()));
        UUID replay = replay(actor, "reserve", idempotencyKey, hash);
        if (replay != null) {
            return reservationRow(actor, replay);
        }
        // Hold hết hạn nhường chỗ và waitlist cũ thăng trước yêu cầu
        // mới: priority đã xếp hàng không bị nhảy cóc.
        expireDue(actor, poolKey);
        promote(actor, poolKey);
        pool = poolRow(actor.tenantId(), poolKey);
        BigDecimal available = pool.available();
        BigDecimal grant = available.min(command.amount());
        if (grant.compareTo(command.amount()) < 0
                && !pool.allowPartial()) {
            grant = ZERO;
        }
        if (grant.signum() == 0 && !pool.waitlistEnabled()) {
            throw AllocationException.insufficient(
                    "Pool không còn sức chứa khả dụng");
        }
        UUID id = UUID.randomUUID();
        ReservationStatus status = grant.signum() == 0
                ? ReservationStatus.WAITLISTED
                : grant.compareTo(command.amount()) == 0
                        ? ReservationStatus.HELD
                        : ReservationStatus.PARTIAL;
        Instant now = Instant.now();
        jdbc.update("insert into allocation_reservation (id, tenant_id,"
                + " pool_key, demand_type_key, demand_record_id,"
                + " demand_ref, requested, held, consumed, released,"
                + " status, priority, expires_at, owner_id, owner_group,"
                + " version, created_at, updated_at)"
                + " values (?,?,?,?,?,?,?,?,0,0,?,?,?,?,?,1,?,?)",
                id.toString(), actor.tenantId(), poolKey,
                command.demandTypeKey(), str(command.demandRecordId()),
                command.demandRef(), command.amount(), grant,
                status.name(),
                command.priority() == null ? 0 : command.priority(),
                command.expiresAt() == null ? null
                        : Timestamp.from(command.expiresAt()),
                actor.userId(), command.ownerGroup(),
                Timestamp.from(now), Timestamp.from(now));
        if (grant.signum() > 0) {
            jdbc.update("update allocation_pool set held=held+?,"
                    + " version=version+1, updated_at=?"
                    + " where tenant_id=? and pool_key=?",
                    grant, Timestamp.from(now), actor.tenantId(), poolKey);
        }
        event(actor, "reservation", id.toString(),
                "RESERVE_" + status.name(), grant,
                command.demandRef(), poolKey, null);
        remember(actor, "reserve", idempotencyKey, hash, id.toString());
        audit(actor, "reservation.create", "allocation_reservation",
                id.toString());
        return reservationRow(actor, id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReservationView> reservations(ActorContext actor,
                                              String poolKey,
                                              String status, int limit) {
        access.require(actor, AllocationPermissions.RESERVATION_VIEW);
        StringBuilder sql = new StringBuilder(
                "select * from allocation_reservation where tenant_id=?");
        List<Object> args = new ArrayList<>(List.of(actor.tenantId()));
        if (poolKey != null && !poolKey.isBlank()) {
            sql.append(" and pool_key=?");
            args.add(poolKey);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" and status=?");
            args.add(status);
        }
        sql.append(" order by priority desc, created_at asc limit ?");
        args.add(clampLimit(limit));
        return jdbc.query(sql.toString(),
                (rs, n) -> reservationView(actor, rs), args.toArray());
    }

    @Override
    @Transactional(readOnly = true)
    public ReservationView reservation(ActorContext actor, UUID id) {
        access.require(actor, AllocationPermissions.RESERVATION_VIEW);
        return reservationRow(actor, id);
    }

    @Override
    @Transactional
    public ReservationView consume(ActorContext actor, UUID id,
                                   AmountCommand command,
                                   String idempotencyKey) {
        return moveHeld(actor, id, command, idempotencyKey, true);
    }

    @Override
    @Transactional
    public ReservationView release(ActorContext actor, UUID id,
                                   AmountCommand command,
                                   String idempotencyKey) {
        return moveHeld(actor, id, command, idempotencyKey, false);
    }

    private ReservationView moveHeld(ActorContext actor, UUID id,
                                     AmountCommand command,
                                     String idempotencyKey,
                                     boolean consume) {
        access.require(actor, AllocationPermissions.RESERVATION_UPDATE);
        String operation = consume ? "consume" : "release";
        // Khoá pool trước reservation theo thứ tự chuẩn hoá: cần
        // poolKey nên đọc không khoá trước, rồi khoá lại và đọc lại.
        ReservationView probe = reservationRow(actor, id);
        lockPool(actor.tenantId(), probe.poolKey());
        ReservationView current = lockReservation(actor, id);
        String hash = hash(operation, id.toString(),
                command.amount() == null ? "all"
                        : command.amount().toPlainString(),
                command.reason());
        if (replay(actor, operation, idempotencyKey, hash) != null) {
            return current;
        }
        expireDue(actor, probe.poolKey());
        current = reservationRow(actor, id);
        if (current.held().signum() == 0) {
            throw AllocationException.conflict(
                    "Giữ chỗ không còn phần đang giữ: " + current.status());
        }
        BigDecimal amount = command.amount() == null ? current.held()
                : command.amount();
        requirePositive(amount, "amount");
        if (amount.compareTo(current.held()) > 0) {
            throw AllocationException.insufficient(
                    "Số lượng vượt phần đang giữ");
        }
        BigDecimal held = current.held().subtract(amount);
        BigDecimal consumed = current.consumed()
                .add(consume ? amount : ZERO);
        BigDecimal released = current.released()
                .add(consume ? ZERO : amount);
        ReservationStatus status = statusAfter(held, consumed, released,
                current.requested());
        Instant now = Instant.now();
        jdbc.update("update allocation_reservation set held=?,"
                + " consumed=?, released=?, status=?,"
                + " version=version+1, updated_at=?"
                + " where tenant_id=? and id=?",
                held, consumed, released, status.name(),
                Timestamp.from(now), actor.tenantId(), id.toString());
        jdbc.update("update allocation_pool set held=held-?,"
                + " consumed=consumed+?, version=version+1, updated_at=?"
                + " where tenant_id=? and pool_key=?",
                amount, consume ? amount : ZERO, Timestamp.from(now),
                actor.tenantId(), probe.poolKey());
        event(actor, "reservation", id.toString(),
                consume ? "CONSUME" : "RELEASE", amount,
                probe.poolKey(), current.demandRef(), command.reason());
        remember(actor, operation, idempotencyKey, hash, id.toString());
        if (!consume) {
            promote(actor, probe.poolKey());
        }
        audit(actor, "reservation." + operation,
                "allocation_reservation", id.toString());
        return reservationRow(actor, id);
    }

    @Override
    @Transactional
    public SweepResult expireSweep(ActorContext actor) {
        access.require(actor, AllocationPermissions.RESERVATION_UPDATE);
        List<String> poolKeys = jdbc.queryForList(
                "select pool_key from allocation_pool where tenant_id=?"
                        + " order by pool_key",
                String.class, actor.tenantId());
        int expired = 0;
        int promoted = 0;
        for (String poolKey : poolKeys) {
            lockPool(actor.tenantId(), poolKey);
            expired += expireDue(actor, poolKey);
            promoted += promote(actor, poolKey);
        }
        audit(actor, "reservation.expire-sweep", "allocation_pool", "*");
        return new SweepResult(expired, promoted);
    }

    /** Hết hạn hold quá hạn của một pool (pool đã khoá). */
    private int expireDue(ActorContext actor, String poolKey) {
        Instant now = Instant.now();
        List<Map<String, Object>> due = jdbc.queryForList(
                "select id, held from allocation_reservation"
                        + " where tenant_id=? and pool_key=?"
                        + " and status in ('HELD','PARTIAL')"
                        + " and expires_at is not null and expires_at<=?"
                        + " order by id for update",
                actor.tenantId(), poolKey, Timestamp.from(now));
        BigDecimal freed = ZERO;
        for (Map<String, Object> row : due) {
            BigDecimal held = (BigDecimal) row.get("held");
            freed = freed.add(held);
            jdbc.update("update allocation_reservation"
                    + " set released=released+held, held=0,"
                    + " status='EXPIRED', version=version+1, updated_at=?"
                    + " where tenant_id=? and id=?",
                    Timestamp.from(now), actor.tenantId(),
                    row.get("id"));
            event(actor, "reservation", String.valueOf(row.get("id")),
                    "EXPIRE", held, poolKey, null, null);
        }
        if (freed.signum() > 0) {
            jdbc.update("update allocation_pool set held=held-?,"
                    + " version=version+1, updated_at=?"
                    + " where tenant_id=? and pool_key=?",
                    freed, Timestamp.from(now), actor.tenantId(), poolKey);
        }
        return due.size();
    }

    /**
     * Thăng waitlist theo priority giảm dần, đến trước trước (pool đã
     * khoá). Đầu hàng không vừa và pool không partial thì dừng —
     * priority nghiêm ngặt, không nhảy cóc (own-decision ADR-0013).
     */
    private int promote(ActorContext actor, String poolKey) {
        int promoted = 0;
        while (true) {
            PoolView pool = poolRow(actor.tenantId(), poolKey);
            if (pool.available().signum() <= 0) {
                return promoted;
            }
            List<Map<String, Object>> head = jdbc.queryForList(
                    "select id, requested from allocation_reservation"
                            + " where tenant_id=? and pool_key=?"
                            + " and status='WAITLISTED'"
                            + " order by priority desc, created_at asc,"
                            + " id asc limit 1 for update",
                    actor.tenantId(), poolKey);
            if (head.isEmpty()) {
                return promoted;
            }
            BigDecimal requested = (BigDecimal) head.get(0).get("requested");
            BigDecimal grant = pool.available().min(requested);
            if (grant.compareTo(requested) < 0 && !pool.allowPartial()) {
                return promoted;
            }
            String id = String.valueOf(head.get(0).get("id"));
            ReservationStatus status =
                    grant.compareTo(requested) == 0
                            ? ReservationStatus.HELD
                            : ReservationStatus.PARTIAL;
            Instant now = Instant.now();
            jdbc.update("update allocation_reservation set held=?,"
                    + " status=?, version=version+1, updated_at=?"
                    + " where tenant_id=? and id=?",
                    grant, status.name(), Timestamp.from(now),
                    actor.tenantId(), id);
            jdbc.update("update allocation_pool set held=held+?,"
                    + " version=version+1, updated_at=?"
                    + " where tenant_id=? and pool_key=?",
                    grant, Timestamp.from(now), actor.tenantId(), poolKey);
            event(actor, "reservation", id, "PROMOTE_" + status.name(),
                    grant, poolKey, null, null);
            promoted++;
        }
    }

    private static ReservationStatus statusAfter(BigDecimal held,
                                                 BigDecimal consumed,
                                                 BigDecimal released,
                                                 BigDecimal requested) {
        if (held.signum() == 0) {
            return released.signum() > 0
                    ? ReservationStatus.RELEASED
                    : ReservationStatus.CONSUMED;
        }
        return held.compareTo(requested) == 0
                ? ReservationStatus.HELD : ReservationStatus.PARTIAL;
    }

    // ---------- Matching ----------

    @Override
    @Transactional
    public MatchDocumentView createMatchDocument(
            ActorContext actor, CreateMatchDocument command) {
        access.require(actor, AllocationPermissions.MATCHING_CREATE);
        String docKey = requireKey(command.docKey(), "docKey");
        requireKey(command.side(), "side");
        if (command.groupKey() != null) {
            requireKey(command.groupKey(), "groupKey");
        }
        requirePositive(command.total(), "total");
        Instant now = Instant.now();
        try {
            jdbc.update("insert into allocation_match_document"
                    + " (tenant_id, doc_key, type_key, record_id, ref,"
                    + " side, group_key, total, matched, owner_id,"
                    + " owner_group, version, created_at, updated_at)"
                    + " values (?,?,?,?,?,?,?,?,0,?,?,1,?,?)",
                    actor.tenantId(), docKey, command.typeKey(),
                    str(command.recordId()), command.ref(),
                    command.side(), command.groupKey(), command.total(),
                    actor.userId(), command.ownerGroup(),
                    Timestamp.from(now), Timestamp.from(now));
        } catch (DuplicateKeyException e) {
            throw AllocationException.conflict(
                    "Chứng từ cấn trừ đã tồn tại: " + docKey);
        }
        event(actor, "match_document", docKey, "MATCH_DOC_CREATED",
                command.total(), command.ref(), command.groupKey(), null);
        audit(actor, "matching.document.create",
                "allocation_match_document", docKey);
        return matchDocumentRow(actor, docKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MatchDocumentView> matchDocuments(ActorContext actor,
                                                  String groupKey,
                                                  int limit) {
        access.require(actor, AllocationPermissions.MATCHING_VIEW);
        String sql = "select * from allocation_match_document"
                + " where tenant_id=?"
                + (groupKey == null || groupKey.isBlank()
                        ? "" : " and group_key=?")
                + " order by doc_key limit ?";
        Object[] args = groupKey == null || groupKey.isBlank()
                ? new Object[] {actor.tenantId(), clampLimit(limit)}
                : new Object[] {actor.tenantId(), groupKey,
                        clampLimit(limit)};
        return jdbc.query(sql, (rs, n) -> matchDocumentView(actor, rs),
                args);
    }

    @Override
    @Transactional
    public MatchLinkView createMatchLink(ActorContext actor,
                                         CreateMatchLink command,
                                         String idempotencyKey) {
        access.require(actor, AllocationPermissions.MATCHING_CREATE);
        String left = requireKey(command.leftDocKey(), "leftDocKey");
        String right = requireKey(command.rightDocKey(), "rightDocKey");
        if (left.equals(right)) {
            throw AllocationException.invalid(
                    "Không cấn trừ chứng từ với chính nó");
        }
        requirePositive(command.amount(), "amount");
        // Khoá hai chứng từ theo thứ tự docKey chuẩn hoá chống đua
        // và deadlock khi hai cặp ngược chiều nhau.
        String first = left.compareTo(right) < 0 ? left : right;
        String second = first.equals(left) ? right : left;
        MatchDocumentView firstDoc = lockMatchDocument(actor, first);
        MatchDocumentView secondDoc = lockMatchDocument(actor, second);
        MatchDocumentView leftDoc = first.equals(left)
                ? firstDoc : secondDoc;
        MatchDocumentView rightDoc = first.equals(left)
                ? secondDoc : firstDoc;
        String hash = hash("match-link", left, right,
                command.amount().toPlainString(), command.groupKey());
        UUID replay = replay(actor, "match-link", idempotencyKey, hash);
        if (replay != null) {
            return matchLinkRow(actor, replay);
        }
        String groupKey = resolveGroup(command.groupKey(), leftDoc,
                rightDoc);
        BigDecimal max = leftDoc.remaining().min(rightDoc.remaining());
        if (command.amount().compareTo(max) > 0) {
            throw AllocationException.insufficient(
                    "Số cấn trừ vượt phần còn lại của một phía");
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("insert into allocation_match_link (id, tenant_id,"
                + " group_key, left_doc_key, right_doc_key, amount,"
                + " status, created_by, created_at)"
                + " values (?,?,?,?,?,?,'ACTIVE',?,?)",
                id.toString(), actor.tenantId(), groupKey, left, right,
                command.amount(), actor.userId(), Timestamp.from(now));
        for (String docKey : List.of(left, right)) {
            jdbc.update("update allocation_match_document"
                    + " set matched=matched+?, version=version+1,"
                    + " updated_at=? where tenant_id=? and doc_key=?",
                    command.amount(), Timestamp.from(now),
                    actor.tenantId(), docKey);
        }
        event(actor, "match_link", id.toString(), "MATCH",
                command.amount(), left, right, null);
        remember(actor, "match-link", idempotencyKey, hash, id.toString());
        audit(actor, "matching.link.create", "allocation_match_link",
                id.toString());
        return matchLinkRow(actor, id);
    }

    @Override
    @Transactional
    public MatchLinkView reverseMatchLink(ActorContext actor, UUID id,
                                          String reason,
                                          String idempotencyKey) {
        access.require(actor, AllocationPermissions.MATCHING_UPDATE);
        MatchLinkView probe = matchLinkRow(actor, id);
        String first = probe.leftDocKey().compareTo(probe.rightDocKey()) < 0
                ? probe.leftDocKey() : probe.rightDocKey();
        String second = first.equals(probe.leftDocKey())
                ? probe.rightDocKey() : probe.leftDocKey();
        lockMatchDocument(actor, first);
        lockMatchDocument(actor, second);
        MatchLinkView current = lockMatchLink(actor, id);
        String hash = hash("match-reverse", id.toString(), reason);
        if (replay(actor, "match-reverse", idempotencyKey, hash) != null
                || "REVERSED".equals(current.status())) {
            return current;
        }
        Instant now = Instant.now();
        jdbc.update("update allocation_match_link set status='REVERSED',"
                + " reason=?, reversed_at=?, reversed_by=?"
                + " where tenant_id=? and id=?",
                reason, Timestamp.from(now), actor.userId(),
                actor.tenantId(), id.toString());
        for (String docKey : List.of(current.leftDocKey(),
                current.rightDocKey())) {
            jdbc.update("update allocation_match_document"
                    + " set matched=matched-?, version=version+1,"
                    + " updated_at=? where tenant_id=? and doc_key=?",
                    current.amount(), Timestamp.from(now),
                    actor.tenantId(), docKey);
        }
        event(actor, "match_link", id.toString(), "MATCH_REVERSE",
                current.amount(), current.leftDocKey(),
                current.rightDocKey(), reason);
        remember(actor, "match-reverse", idempotencyKey, hash,
                id.toString());
        audit(actor, "matching.link.reverse", "allocation_match_link",
                id.toString());
        return matchLinkRow(actor, id);
    }

    @Override
    @Transactional(readOnly = true)
    public MatchGroupView matchGroup(ActorContext actor, String groupKey,
                                     BigDecimal tolerance) {
        access.require(actor, AllocationPermissions.MATCHING_VIEW);
        requireKey(groupKey, "groupKey");
        BigDecimal tol = tolerance == null ? ZERO : tolerance;
        requireNonNegative(tol, "tolerance");
        List<MatchDocumentView> docs = matchDocuments(actor, groupKey, 500);
        List<MatchLinkView> links = jdbc.query(
                "select * from allocation_match_link where tenant_id=?"
                        + " and group_key=? order by created_at, id",
                (rs, n) -> matchLinkView(rs), actor.tenantId(), groupKey);
        Map<String, BigDecimal> sideTotals = new LinkedHashMap<>();
        boolean allMatched = !docs.isEmpty();
        boolean anyMatched = false;
        for (MatchDocumentView doc : docs) {
            sideTotals.merge(doc.side(), doc.total(), BigDecimal::add);
            allMatched &= doc.remaining().signum() == 0;
            anyMatched |= doc.matched().signum() > 0;
        }
        BigDecimal variance = ZERO;
        if (!sideTotals.isEmpty()) {
            BigDecimal max = sideTotals.values().stream()
                    .max(BigDecimal::compareTo).orElse(ZERO);
            BigDecimal min = sideTotals.values().stream()
                    .min(BigDecimal::compareTo).orElse(ZERO);
            variance = max.subtract(min);
        }
        MatchStatus status;
        if (docs.isEmpty()) {
            status = MatchStatus.OPEN;
        } else if (variance.compareTo(tol) > 0 && sideTotals.size() > 1) {
            status = MatchStatus.VARIANCE;
        } else if (allMatched) {
            status = MatchStatus.MATCHED;
        } else if (anyMatched) {
            status = MatchStatus.PARTIAL;
        } else {
            status = MatchStatus.OPEN;
        }
        return new MatchGroupView(groupKey, docs, links, sideTotals,
                variance, status);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventView> events(ActorContext actor, String entityId,
                                  int limit) {
        access.require(actor, AllocationPermissions.RESERVATION_VIEW);
        String sql = "select * from allocation_event where tenant_id=?"
                + (entityId == null || entityId.isBlank()
                        ? "" : " and entity_id=?")
                + " order by seq desc limit ?";
        Object[] args = entityId == null || entityId.isBlank()
                ? new Object[] {actor.tenantId(), clampLimit(limit)}
                : new Object[] {actor.tenantId(), entityId,
                        clampLimit(limit)};
        return jdbc.query(sql, (rs, n) -> new EventView(
                rs.getLong("seq"), rs.getString("entity_kind"),
                rs.getString("entity_id"), rs.getString("action"),
                rs.getBigDecimal("amount"), rs.getString("from_ref"),
                rs.getString("to_ref"), rs.getString("actor_id"),
                rs.getString("reason"),
                rs.getTimestamp("created_at").toInstant()), args);
    }

    // ---------- helpers ----------

    private static String resolveGroup(String requested,
                                       MatchDocumentView left,
                                       MatchDocumentView right) {
        String group = requested;
        for (MatchDocumentView doc : List.of(left, right)) {
            if (doc.groupKey() != null) {
                if (group != null && !group.equals(doc.groupKey())) {
                    throw AllocationException.invalid(
                            "Chứng từ thuộc nhóm cấn trừ khác");
                }
                group = doc.groupKey();
            }
        }
        if (group != null) {
            requireKey(group, "groupKey");
        }
        return group;
    }

    private PoolView lockPool(String tenant, String poolKey) {
        List<PoolView> rows = jdbc.query(
                "select * from allocation_pool where tenant_id=?"
                        + " and pool_key=? for update",
                POOL_MAPPER, tenant, poolKey);
        if (rows.isEmpty()) {
            throw AllocationException.notFound("pool " + poolKey);
        }
        return rows.get(0);
    }

    private PoolView poolRow(String tenant, String poolKey) {
        List<PoolView> rows = jdbc.query(
                "select * from allocation_pool where tenant_id=?"
                        + " and pool_key=?",
                POOL_MAPPER, tenant, poolKey);
        if (rows.isEmpty()) {
            throw AllocationException.notFound("pool " + poolKey);
        }
        return rows.get(0);
    }

    private ReservationView lockReservation(ActorContext actor, UUID id) {
        List<ReservationView> rows = jdbc.query(
                "select * from allocation_reservation where tenant_id=?"
                        + " and id=? for update",
                (rs, n) -> reservationView(actor, rs),
                actor.tenantId(), id.toString());
        if (rows.isEmpty()) {
            throw AllocationException.notFound("giữ chỗ " + id);
        }
        return rows.get(0);
    }

    private ReservationView reservationRow(ActorContext actor, UUID id) {
        List<ReservationView> rows = jdbc.query(
                "select * from allocation_reservation where tenant_id=?"
                        + " and id=?",
                (rs, n) -> reservationView(actor, rs),
                actor.tenantId(), id.toString());
        if (rows.isEmpty()) {
            throw AllocationException.notFound("giữ chỗ " + id);
        }
        return rows.get(0);
    }

    private MatchDocumentView lockMatchDocument(ActorContext actor,
                                                String docKey) {
        List<MatchDocumentView> rows = jdbc.query(
                "select * from allocation_match_document"
                        + " where tenant_id=? and doc_key=? for update",
                (rs, n) -> matchDocumentView(actor, rs),
                actor.tenantId(), docKey);
        if (rows.isEmpty()) {
            throw AllocationException.notFound(
                    "chứng từ cấn trừ " + docKey);
        }
        return rows.get(0);
    }

    private MatchDocumentView matchDocumentRow(ActorContext actor,
                                               String docKey) {
        List<MatchDocumentView> rows = jdbc.query(
                "select * from allocation_match_document"
                        + " where tenant_id=? and doc_key=?",
                (rs, n) -> matchDocumentView(actor, rs),
                actor.tenantId(), docKey);
        if (rows.isEmpty()) {
            throw AllocationException.notFound(
                    "chứng từ cấn trừ " + docKey);
        }
        return rows.get(0);
    }

    private MatchLinkView lockMatchLink(ActorContext actor, UUID id) {
        List<MatchLinkView> rows = jdbc.query(
                "select * from allocation_match_link where tenant_id=?"
                        + " and id=? for update",
                (rs, n) -> matchLinkView(rs), actor.tenantId(),
                id.toString());
        if (rows.isEmpty()) {
            throw AllocationException.notFound("liên kết cấn trừ " + id);
        }
        return rows.get(0);
    }

    private MatchLinkView matchLinkRow(ActorContext actor, UUID id) {
        List<MatchLinkView> rows = jdbc.query(
                "select * from allocation_match_link where tenant_id=?"
                        + " and id=?",
                (rs, n) -> matchLinkView(rs), actor.tenantId(),
                id.toString());
        if (rows.isEmpty()) {
            throw AllocationException.notFound("liên kết cấn trừ " + id);
        }
        return rows.get(0);
    }

    private ReservationView reservationView(ActorContext actor,
                                            java.sql.ResultSet rs)
            throws java.sql.SQLException {
        String ownerId = rs.getString("owner_id");
        String ownerGroup = rs.getString("owner_group");
        boolean masked = !access.canSeeRef(actor, ownerId, ownerGroup);
        String recordId = rs.getString("demand_record_id");
        Timestamp expires = rs.getTimestamp("expires_at");
        return new ReservationView(
                UUID.fromString(rs.getString("id")),
                rs.getString("pool_key"),
                masked ? null : rs.getString("demand_type_key"),
                masked || recordId == null ? null
                        : UUID.fromString(recordId),
                masked ? null : rs.getString("demand_ref"),
                rs.getBigDecimal("requested"), rs.getBigDecimal("held"),
                rs.getBigDecimal("consumed"), rs.getBigDecimal("released"),
                ReservationStatus.valueOf(rs.getString("status")),
                rs.getInt("priority"),
                expires == null ? null : expires.toInstant(),
                masked ? null : ownerId, ownerGroup, masked,
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private MatchDocumentView matchDocumentView(ActorContext actor,
                                                java.sql.ResultSet rs)
            throws java.sql.SQLException {
        String ownerId = rs.getString("owner_id");
        String ownerGroup = rs.getString("owner_group");
        boolean masked = !access.canSeeRef(actor, ownerId, ownerGroup);
        BigDecimal total = rs.getBigDecimal("total");
        BigDecimal matched = rs.getBigDecimal("matched");
        BigDecimal remaining = total.subtract(matched);
        MatchStatus status = remaining.signum() == 0
                ? MatchStatus.MATCHED
                : matched.signum() > 0 ? MatchStatus.PARTIAL
                        : MatchStatus.OPEN;
        String recordId = rs.getString("record_id");
        return new MatchDocumentView(rs.getString("doc_key"),
                masked ? null : rs.getString("type_key"),
                masked || recordId == null ? null
                        : UUID.fromString(recordId),
                masked ? null : rs.getString("ref"),
                rs.getString("side"), rs.getString("group_key"),
                total, matched, remaining, status,
                masked ? null : ownerId, ownerGroup, masked,
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static MatchLinkView matchLinkView(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        Timestamp reversed = rs.getTimestamp("reversed_at");
        return new MatchLinkView(UUID.fromString(rs.getString("id")),
                rs.getString("group_key"), rs.getString("left_doc_key"),
                rs.getString("right_doc_key"), rs.getBigDecimal("amount"),
                rs.getString("status"), rs.getString("reason"),
                rs.getString("created_by"),
                rs.getTimestamp("created_at").toInstant(),
                reversed == null ? null : reversed.toInstant());
    }

    private static final RowMapper<PoolView> POOL_MAPPER = (rs, n) -> {
        BigDecimal capacity = rs.getBigDecimal("capacity");
        BigDecimal held = rs.getBigDecimal("held");
        BigDecimal consumed = rs.getBigDecimal("consumed");
        return new PoolView(rs.getString("pool_key"),
                rs.getString("label"), rs.getString("unit"), capacity,
                held, consumed, capacity.subtract(held).subtract(consumed),
                rs.getBoolean("allow_partial"),
                rs.getBoolean("waitlist_enabled"), rs.getString("status"),
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    };

    private void event(ActorContext actor, String kind, String entityId,
                       String action, BigDecimal amount, String fromRef,
                       String toRef, String reason) {
        jdbc.update("insert into allocation_event (tenant_id, entity_kind,"
                + " entity_id, action, amount, from_ref, to_ref, actor_id,"
                + " reason, created_at) values (?,?,?,?,?,?,?,?,?,?)",
                actor.tenantId(), kind, entityId, action, amount, fromRef,
                toRef, actor.userId(), reason,
                Timestamp.from(Instant.now()));
    }

    private void audit(ActorContext actor, String action,
                       String resourceType, String resourceId) {
        AuditTrail trail = audit == null ? null : audit.getIfAvailable();
        if (trail == null) {
            return;
        }
        try {
            trail.record(AuditTrail.AuditEvent.user(actor.tenantId(),
                    "allocation", action, actor.userId(), resourceType,
                    resourceId, "success", null)
                    .withContext(AuditTrail.Context.of("allocation",
                            "allocation")));
        } catch (RuntimeException e) {
            // Audit không phá hành động nghiệp vụ (hợp đồng AuditTrail).
        }
    }

    private UUID replay(ActorContext actor, String operation,
                        String idempotencyKey, String hash) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select request_hash, result_id"
                        + " from allocation_idempotency"
                        + " where tenant_id=? and operation=?"
                        + " and idem_key=?",
                actor.tenantId(), operation, idempotencyKey);
        if (rows.isEmpty()) {
            return null;
        }
        if (!hash.equals(rows.get(0).get("request_hash"))) {
            throw new AllocationException(
                    AllocationException.IDEMPOTENCY_CONFLICT, 409,
                    "Idempotency-Key đã dùng cho yêu cầu khác");
        }
        return UUID.fromString(String.valueOf(rows.get(0).get("result_id")));
    }

    private void remember(ActorContext actor, String operation,
                          String idempotencyKey, String hash,
                          String resultId) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return;
        }
        jdbc.update("insert into allocation_idempotency (tenant_id,"
                + " operation, idem_key, request_hash, result_id,"
                + " created_at) values (?,?,?,?,?,?)",
                actor.tenantId(), operation, idempotencyKey, hash, resultId,
                Timestamp.from(Instant.now()));
    }

    private static String hash(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                digest.update((part == null ? "" : part)
                        .getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int clampLimit(int limit) {
        return limit <= 0 ? 100 : Math.min(limit, 500);
    }

    private static String requireKey(String value, String field) {
        if (value == null || !KEY.matcher(value).matches()) {
            throw AllocationException.invalid(
                    field + " không hợp lệ");
        }
        return value;
    }

    private static void requirePositive(BigDecimal value, String field) {
        if (value == null || value.signum() <= 0) {
            throw AllocationException.invalid(field + " phải lớn hơn 0");
        }
    }

    private static void requireNonNegative(BigDecimal value,
                                           String field) {
        if (value == null || value.signum() < 0) {
            throw AllocationException.invalid(
                    field + " không được âm");
        }
    }
}
