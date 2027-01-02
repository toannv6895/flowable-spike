package com.example.spike.eventregistry.relay;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL protocol for {@code event_delivery} (design 02 section 3, QA
 * F1/F2/F12/F17). Every timestamp comparison and assignment uses the
 * database clock ({@code now()}), never the app clock, so lease and
 * backoff semantics are identical across relay instances (F17).
 * Every state transition is conditional on the previous status and,
 * for claimed rows, on {@code claimed_by}: a relay that lost its
 * lease can never overwrite the new owner's result.
 */
@Repository
public class EventDeliveryRepository {

    /** Ops view of one delivery row. */
    public record DeliveryRow(UUID id, UUID eventId, String tenantId,
                              String consumerKey, String consumerKind,
                              String status, int attempts,
                              String lastError) {
    }

    /** Outcome of one reclaim sweep. */
    public record ReclaimResult(int requeued, int crashLooped) {
    }

    private final JdbcTemplate jdbc;

    public EventDeliveryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Reclaim SENDING rows whose lease expired (owner crashed or hung).
     * Attempts were already burned at claim time (F2), so a delivery
     * that crash-loops reaches maxAttempts here and lands in FAILED
     * with a crashLoop marker instead of looping forever.
     */
    public ReclaimResult reclaimExpiredLeases(int maxAttempts) {
        int crashLooped = jdbc.update("""
                update event_delivery
                   set status = 'FAILED', claimed_by = null,
                       lease_until = null, last_error = ?,
                       updated_at = now()
                 where status = 'SENDING' and lease_until < now()
                   and attempts >= ?
                """, RelayConstants.CRASH_LOOP_ERROR, maxAttempts);
        int requeued = jdbc.update("""
                update event_delivery
                   set status = 'PENDING', claimed_by = null,
                       lease_until = null, next_attempt_at = now(),
                       updated_at = now()
                 where status = 'SENDING' and lease_until < now()
                """);
        return new ReclaimResult(requeued, crashLooped);
    }

    /**
     * Claim up to {@code batchSize} due deliveries for this instance.
     * One statement, {@code FOR UPDATE SKIP LOCKED}: concurrent relays
     * never claim the same row and never block each other.
     *
     * <p>Per-aggregate ordering (E4 + QA F1): a delivery with an
     * ordering_key is claimable only when no older delivery for the
     * same (tenant, consumer, ordering_key) is PENDING, SENDING
     * <em>or FAILED</em>. A poison event therefore stops its own
     * record's queue until ops replay it successfully or skip it with
     * a reason — it never silently lets n+1 overtake n. Other records
     * and other consumers keep flowing. Blocked rows are excluded in
     * SQL, so a batch full of blocked rows cannot spin the relay.
     *
     * <p>Attempts increment here, at claim (F2), not when the handler
     * reports back: a handler that kills the JVM has still consumed
     * an attempt.
     */
    public List<DeliveryContext> claimBatch(String instanceId, int batchSize,
                                            int leaseSeconds) {
        return jdbc.query("""
                with due as (
                    select c.id
                      from event_delivery c
                     where c.status = 'PENDING'
                       and c.next_attempt_at <= now()
                       and not exists (
                               select 1 from event_relay_pause pz
                                where pz.tenant_id = c.tenant_id
                                  and pz.paused)
                       and (c.ordering_key is null or not exists (
                               select 1 from event_delivery p
                                where p.tenant_id = c.tenant_id
                                  and p.consumer_key = c.consumer_key
                                  and p.ordering_key = c.ordering_key
                                  and p.status in
                                      ('PENDING','SENDING','FAILED')
                                  and (p.created_at, p.id)
                                      < (c.created_at, c.id)))
                     order by c.created_at, c.id
                     limit ?
                       for update skip locked
                ), claimed as (
                    update event_delivery d
                       set status = 'SENDING',
                           attempts = d.attempts + 1,
                           lease_until = now()
                               + (? * interval '1 second'),
                           claimed_by = ?,
                           updated_at = now()
                      from due
                     where d.id = due.id
                    returning d.id, d.event_id, d.tenant_id,
                              d.consumer_key, d.consumer_kind, d.attempts,
                              d.created_at
                )
                select c.id as delivery_id, c.attempts, c.tenant_id,
                       c.consumer_key, c.consumer_kind,
                       o.id as event_id, o.event_type, o.schema_version,
                       o.aggregate_type_key, o.aggregate_id,
                       o.aggregate_version, o.execution_id, o.causation_id,
                       o.correlation_id, o.depth, o.actor_id,
                       o.actor_source, o.payload::text as payload_json,
                       o.payload_hash, o.occurred_at
                  from claimed c
                  join event_outbox o on o.id = c.event_id
                 order by c.created_at, c.id
                """, (rs, row) -> new DeliveryContext(
                        rs.getObject("delivery_id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getString("tenant_id"),
                        rs.getString("consumer_key"),
                        rs.getString("consumer_kind"),
                        rs.getString("event_type"),
                        rs.getInt("schema_version"),
                        rs.getString("aggregate_type_key"),
                        rs.getObject("aggregate_id", UUID.class),
                        (Long) rs.getObject("aggregate_version"),
                        rs.getObject("execution_id", UUID.class),
                        rs.getObject("causation_id", UUID.class),
                        rs.getObject("correlation_id", UUID.class),
                        rs.getInt("depth"),
                        rs.getString("actor_id"),
                        rs.getString("actor_source"),
                        rs.getString("payload_json"),
                        rs.getString("payload_hash"),
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getInt("attempts")),
                batchSize, leaseSeconds, instanceId);
    }

    /** Mark SENT; false when the lease was lost to another relay. */
    public boolean markSent(UUID deliveryId, String instanceId) {
        return jdbc.update("""
                update event_delivery
                   set status = 'SENT', sent_at = now(),
                       claimed_by = null, lease_until = null,
                       last_error = null, updated_at = now()
                 where id = ? and status = 'SENDING' and claimed_by = ?
                """, deliveryId, instanceId) == 1;
    }

    /**
     * Reschedule after a transient failure, or land in FAILED when
     * attempts are exhausted. False when the lease was lost.
     */
    public boolean reschedule(UUID deliveryId, String instanceId,
                              boolean exhausted, long backoffSeconds,
                              String error) {
        return jdbc.update("""
                update event_delivery
                   set status = ?, claimed_by = null, lease_until = null,
                       next_attempt_at = now()
                           + (? * interval '1 second'),
                       last_error = ?, updated_at = now()
                 where id = ? and status = 'SENDING' and claimed_by = ?
                """, exhausted ? RelayConstants.FAILED
                        : RelayConstants.PENDING,
                backoffSeconds, truncate(error), deliveryId,
                instanceId) == 1;
    }

    /** Permanent failure straight to DLQ. False when lease was lost. */
    public boolean markFailed(UUID deliveryId, String instanceId,
                              String error) {
        return jdbc.update("""
                update event_delivery
                   set status = 'FAILED', claimed_by = null,
                       lease_until = null, last_error = ?,
                       updated_at = now()
                 where id = ? and status = 'SENDING' and claimed_by = ?
                """, truncate(error), deliveryId, instanceId) == 1;
    }

    /** Tenant-scoped lookup; cross-tenant ids look absent (E6/F12). */
    public Optional<DeliveryRow> findDelivery(String tenantId,
                                              UUID deliveryId) {
        List<DeliveryRow> rows = jdbc.query("""
                select id, event_id, tenant_id, consumer_key,
                       consumer_kind, status, attempts, last_error
                  from event_delivery
                 where tenant_id = ? and id = ?
                """, (rs, row) -> new DeliveryRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getString("tenant_id"),
                        rs.getString("consumer_key"),
                        rs.getString("consumer_kind"),
                        rs.getString("status"),
                        rs.getInt("attempts"),
                        rs.getString("last_error")),
                tenantId, deliveryId);
        return rows.stream().findFirst();
    }

    /**
     * Ops replay: FAILED/SENT back to PENDING with attempts reset.
     * event_id and payload never change (E2). Tenant-scoped.
     */
    public boolean replay(String tenantId, UUID deliveryId) {
        return jdbc.update("""
                update event_delivery
                   set status = 'PENDING', attempts = 0,
                       next_attempt_at = now(), claimed_by = null,
                       lease_until = null, sent_at = null,
                       updated_at = now()
                 where tenant_id = ? and id = ?
                   and status in ('FAILED','SENT')
                """, tenantId, deliveryId) == 1;
    }

    /**
     * Ops skip of a poison delivery: the only way besides a
     * successful replay to unblock its record's queue (F1). The
     * reason is kept on the row; caller audits who/why.
     */
    public boolean skip(String tenantId, UUID deliveryId, String reason) {
        return jdbc.update("""
                update event_delivery
                   set status = 'SKIPPED', claimed_by = null,
                       lease_until = null, last_error = ?,
                       updated_at = now()
                 where tenant_id = ? and id = ?
                   and status in ('PENDING','FAILED')
                """, truncate("skipped: " + reason), tenantId,
                deliveryId) == 1;
    }

    /** Tenant-scoped delivery list for the ops DLQ view (Q5). */
    public List<DeliveryRow> listByStatus(String tenantId,
                                          String status, int limit) {
        int bounded = Math.max(1, Math.min(limit, 500));
        return jdbc.query("""
                select id, event_id, tenant_id, consumer_key,
                       consumer_kind, status, attempts, last_error
                  from event_delivery
                 where tenant_id = ? and status = ?
                 order by created_at desc, id desc
                 limit ?
                """, (rs, row) -> new DeliveryRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getString("tenant_id"),
                        rs.getString("consumer_key"),
                        rs.getString("consumer_kind"),
                        rs.getString("status"),
                        rs.getInt("attempts"),
                        rs.getString("last_error")),
                tenantId, status, bounded);
    }

    /** Delivery counts by status, for ops metrics. */
    public Map<String, Long> countByStatus() {
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        jdbc.query("select status, count(*) as n from event_delivery"
                + " group by status", rs -> {
                    counts.put(rs.getString("status"), rs.getLong("n"));
                });
        return counts;
    }

    /** Age in seconds of the oldest PENDING delivery, or -1 if none. */
    public long oldestPendingAgeSeconds() {
        Long age = jdbc.queryForObject("""
                select coalesce(
                    extract(epoch from now() - min(created_at))::bigint,
                    -1)
                  from event_delivery where status = 'PENDING'
                """, Long.class);
        return age == null ? -1 : age;
    }

    /** Pause/resume one tenant (Q5, V94 table). */
    public void setPaused(String tenantId, boolean paused,
                          String actorId, String reason) {
        jdbc.update("""
                insert into event_relay_pause
                    (tenant_id, paused, updated_by, reason, updated_at)
                values (?, ?, ?, ?, now())
                on conflict (tenant_id) do update
                    set paused = excluded.paused,
                        updated_by = excluded.updated_by,
                        reason = excluded.reason,
                        updated_at = now()
                """, tenantId, paused, actorId, truncate(reason));
    }

    public boolean isPaused(String tenantId) {
        Boolean paused = jdbc.queryForObject("""
                select coalesce(
                    (select paused from event_relay_pause
                      where tenant_id = ?), false)
                """, Boolean.class, tenantId);
        return Boolean.TRUE.equals(paused);
    }

    public long pausedTenantCount() {
        Long n = jdbc.queryForObject(
                "select count(*) from event_relay_pause where paused",
                Long.class);
        return n == null ? 0 : n;
    }

    /** Tenant-scoped counts for ops status (Q5). */
    public Map<String, Long> countByStatus(String tenantId) {
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        jdbc.query("select status, count(*) as n from event_delivery"
                + " where tenant_id = ? group by status",
                rs -> {
                    counts.put(rs.getString("status"), rs.getLong("n"));
                }, tenantId);
        return counts;
    }

    public long oldestPendingAgeSeconds(String tenantId) {
        Long age = jdbc.queryForObject("""
                select coalesce(
                    extract(epoch from now() - min(created_at))::bigint,
                    -1)
                  from event_delivery
                 where status = 'PENDING' and tenant_id = ?
                """, Long.class, tenantId);
        return age == null ? -1 : age;
    }

    static String truncate(String message) {
        if (message == null || message.isBlank()) {
            return "unknown error";
        }
        return message.length() <= RelayConstants.MAX_ERROR_LENGTH
                ? message
                : message.substring(0, RelayConstants.MAX_ERROR_LENGTH);
    }
}
