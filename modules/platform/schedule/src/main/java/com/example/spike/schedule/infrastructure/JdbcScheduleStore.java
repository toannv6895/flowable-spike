package com.example.spike.schedule.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Persistence schedule bằng JDBC (mẫu JdbcRbacStore): mọi truy vấn
 * khóa theo tenant; claim là CAS update theo status+lease nên nhiều
 * instance không claim trùng một occurrence trên cả H2 lẫn PG.
 */
@Component
public class JdbcScheduleStore {

    private final JdbcTemplate jdbc;

    public JdbcScheduleStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    public Optional<Map<String, Object>> calendar(String tenant,
            String key) {
        return jdbc.queryForList(
                "select * from sched_calendar where tenant_id=? and calendar_key=?",
                tenant, key).stream().findFirst();
    }

    public List<Map<String, Object>> calendars(String tenant) {
        return jdbc.queryForList(
                "select * from sched_calendar where tenant_id=? order by calendar_key",
                tenant);
    }

    public Optional<Map<String, Object>> schedule(String tenant,
            String key) {
        return jdbc.queryForList(
                "select * from sched_schedule where tenant_id=? and schedule_key=?",
                tenant, key).stream().findFirst();
    }

    public List<Map<String, Object>> schedules(String tenant) {
        return jdbc.queryForList(
                "select * from sched_schedule where tenant_id=? order by schedule_key",
                tenant);
    }

    public List<Map<String, Object>> occurrences(String tenant,
            String scheduleKey, int limit) {
        return jdbc.queryForList(
                "select * from sched_occurrence where tenant_id=? and schedule_key=? "
                        + "order by scheduled_for desc limit ?",
                tenant, scheduleKey, limit);
    }

    public List<Map<String, Object>> deadLetters(String tenant,
            int limit) {
        return jdbc.queryForList(
                "select * from sched_occurrence where tenant_id=? and status='DEAD' "
                        + "order by updated_at desc limit ?",
                tenant, limit);
    }

    public Optional<Map<String, Object>> occurrence(String tenant,
            long id) {
        return jdbc.queryForList(
                "select * from sched_occurrence where tenant_id=? and id=?",
                tenant, id).stream().findFirst();
    }

    /** Chèn occurrence idempotent; true nếu là dòng mới. */
    public boolean insertOccurrence(String tenant, String scheduleKey,
            Instant scheduledFor, String localWall, String zoneId,
            String idempotencyKey, Instant now) {
        try {
            jdbc.update("""
                    insert into sched_occurrence (tenant_id, schedule_key,
                      scheduled_for, local_wall, zone_id, status,
                      idempotency_key, attempts, next_attempt_at,
                      created_at, updated_at)
                    values (?,?,?,?,?,'PENDING',?,0,?,?,?)""",
                    tenant, scheduleKey, Timestamp.from(scheduledFor),
                    localWall, zoneId, idempotencyKey,
                    Timestamp.from(scheduledFor), Timestamp.from(now),
                    Timestamp.from(now));
            return true;
        } catch (org.springframework.dao.DuplicateKeyException e) {
            return false;
        }
    }

    /** Ứng viên dispatch: tới hạn, chưa claim hoặc lease đã hết. */
    public List<Map<String, Object>> dueCandidates(Instant now,
            int limit) {
        return jdbc.queryForList("""
                select o.*, s.action_key, s.payload_json, s.max_attempts,
                       s.status as schedule_status
                from sched_occurrence o
                join sched_schedule s
                  on s.tenant_id=o.tenant_id
                 and s.schedule_key=o.schedule_key
                where s.status='ACTIVE'
                  and o.next_attempt_at<=?
                  and (o.status in ('PENDING','RETRY')
                       or (o.status='CLAIMED' and o.lease_until<?))
                order by o.next_attempt_at
                limit ?""",
                Timestamp.from(now), Timestamp.from(now), limit);
    }

    /** CAS claim: chỉ một instance thắng. */
    public boolean claim(long id, String worker, Instant now,
            Instant leaseUntil) {
        return jdbc.update("""
                update sched_occurrence
                set status='CLAIMED', lease_owner=?, lease_until=?,
                    updated_at=?
                where id=? and next_attempt_at<=?
                  and (status in ('PENDING','RETRY')
                       or (status='CLAIMED' and lease_until<?))""",
                worker, Timestamp.from(leaseUntil), Timestamp.from(now),
                id, Timestamp.from(now), Timestamp.from(now)) == 1;
    }

    public boolean heartbeat(long id, String worker,
            Instant leaseUntil) {
        return jdbc.update(
                "update sched_occurrence set lease_until=? where id=? "
                        + "and status='CLAIMED' and lease_owner=?",
                Timestamp.from(leaseUntil), id, worker) == 1;
    }

    public void markDone(long id, String worker, Instant now) {
        jdbc.update("""
                update sched_occurrence set status='DONE',
                  lease_owner=null, lease_until=null, last_error=null,
                  updated_at=?
                where id=? and status='CLAIMED' and lease_owner=?""",
                Timestamp.from(now), id, worker);
    }

    public void markRetry(long id, String worker, int attempts,
            Instant nextAttempt, String error, Instant now) {
        jdbc.update("""
                update sched_occurrence set status='RETRY', attempts=?,
                  next_attempt_at=?, lease_owner=null, lease_until=null,
                  last_error=?, updated_at=?
                where id=? and status='CLAIMED' and lease_owner=?""",
                attempts, Timestamp.from(nextAttempt), error,
                Timestamp.from(now), id, worker);
    }

    public void markDead(long id, String worker, int attempts,
            String error, Instant now) {
        jdbc.update("""
                update sched_occurrence set status='DEAD', attempts=?,
                  lease_owner=null, lease_until=null, last_error=?,
                  updated_at=?
                where id=? and status='CLAIMED' and lease_owner=?""",
                attempts, error, Timestamp.from(now), id, worker);
    }

    /** Ghi hiệu ứng đúng một lần theo idempotency key. */
    public boolean recordEffectOnce(String tenant, String key,
            String type, String detail, Instant now) {
        try {
            jdbc.update("""
                    insert into sched_effect (tenant_id, idempotency_key,
                      effect_type, detail, created_at)
                    values (?,?,?,?,?)""",
                    tenant, key, type, detail, Timestamp.from(now));
            return true;
        } catch (org.springframework.dao.DuplicateKeyException e) {
            return false;
        }
    }

    public void audit(String tenant, String actor, String action,
            String resource, String outcome, String detail,
            Instant now) {
        jdbc.update("""
                insert into sched_audit (tenant_id, actor, action,
                  resource, outcome, detail, created_at)
                values (?,?,?,?,?,?,?)""",
                tenant, actor, action, resource, outcome, detail,
                Timestamp.from(now));
    }

    public List<Map<String, Object>> auditTrail(String tenant,
            int limit) {
        return jdbc.queryForList(
                "select * from sched_audit where tenant_id=? "
                        + "order by id desc limit ?",
                tenant, limit);
    }
}
