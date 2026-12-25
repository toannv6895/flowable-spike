package com.example.spike.schedule.application;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.example.spike.schedule.api.ScheduleException;
import com.example.spike.schedule.domain.RecurrenceExpander;
import com.example.spike.schedule.domain.SchedulePolicies;
import com.example.spike.schedule.domain.WorkingCalendar;
import com.example.spike.schedule.infrastructure.JdbcScheduleStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Use-case schedule/calendar: CRUD version hoá, materialize
 * occurrence có giới hạn + idempotent, cancel/reschedule/requeue,
 * audit mọi thay đổi. Tenant luôn là khóa truy vấn (chéo tenant
 * không thấy dòng nào = 404).
 */
@Service
public class ScheduleService {

    static final int MAX_HORIZON_DAYS = 366;
    private static final java.util.regex.Pattern KEY =
            java.util.regex.Pattern.compile("[a-z][a-z0-9-]{0,127}");

    private final JdbcScheduleStore store;
    private final ObjectMapper mapper = new ObjectMapper();

    public ScheduleService(JdbcScheduleStore store) {
        this.store = store;
    }

    // ---------- Calendar ----------

    public List<Map<String, Object>> listCalendars(String tenant) {
        return store.calendars(tenant).stream()
                .map(ScheduleService::calendarView).toList();
    }

    public Map<String, Object> getCalendar(String tenant, String key) {
        return calendarView(store.calendar(tenant, key)
                .orElseThrow(() -> ScheduleException.notFound(
                        "Không tìm thấy lịch giờ làm việc")));
    }

    @Transactional
    public Map<String, Object> saveCalendar(String tenant, String actor,
            Map<String, Object> body, boolean create) {
        String key = requireKey(str(body, "key"));
        WorkingCalendar cal = parseCalendar(key, body);
        var existing = store.calendar(tenant, key);
        if (create && existing.isPresent()) {
            throw ScheduleException.conflict("Lịch đã tồn tại");
        }
        if (!create && existing.isEmpty()) {
            throw ScheduleException.notFound(
                    "Không tìm thấy lịch giờ làm việc");
        }
        int version = existing.map(r -> num(r, "version") + 1).orElse(1);
        if (!create && body.get("version") instanceof Number v
                && v.intValue() != num(existing.get(), "version")) {
            throw ScheduleException.conflict(
                    "Lịch đã bị sửa bởi người khác");
        }
        Instant now = Instant.now();
        if (existing.isEmpty()) {
            store.jdbc().update("""
                    insert into sched_calendar (tenant_id, calendar_key,
                      name, zone_id, weekly_json, holidays_json,
                      exceptions_json, version, updated_at, updated_by)
                    values (?,?,?,?,?,?,?,?,?,?)""",
                    tenant, key, cal.name(), cal.zone().getId(),
                    json(weeklyJson(cal)), json(new ArrayList<>(
                            cal.holidays().stream().map(Object::toString)
                                    .sorted().toList())),
                    json(exceptionsJson(cal)), version,
                    Timestamp.from(now), actor);
        } else {
            store.jdbc().update("""
                    update sched_calendar set name=?, zone_id=?,
                      weekly_json=?, holidays_json=?, exceptions_json=?,
                      version=?, updated_at=?, updated_by=?
                    where tenant_id=? and calendar_key=?""",
                    cal.name(), cal.zone().getId(),
                    json(weeklyJson(cal)), json(new ArrayList<>(
                            cal.holidays().stream().map(Object::toString)
                                    .sorted().toList())),
                    json(exceptionsJson(cal)), version,
                    Timestamp.from(now), actor, tenant, key);
        }
        store.audit(tenant, actor,
                create ? "calendar.create" : "calendar.update",
                "calendar:" + key, "SUCCESS", "v" + version, now);
        return getCalendar(tenant, key);
    }

    @Transactional
    public void deleteCalendar(String tenant, String actor, String key) {
        getCalendar(tenant, key);
        store.jdbc().update(
                "delete from sched_calendar where tenant_id=? and calendar_key=?",
                tenant, key);
        store.audit(tenant, actor, "calendar.delete",
                "calendar:" + key, "SUCCESS", null, Instant.now());
    }

    WorkingCalendar loadCalendar(String tenant, String key) {
        Map<String, Object> row = store.calendar(tenant, key)
                .orElseThrow(() -> ScheduleException.notFound(
                        "Không tìm thấy lịch giờ làm việc"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", row.get("name"));
        body.put("zoneId", row.get("zone_id"));
        body.put("weekly", readJson(str(row, "weekly_json")));
        body.put("holidays", readJson(str(row, "holidays_json")));
        body.put("exceptions", readJson(str(row, "exceptions_json")));
        return parseCalendar(key, body);
    }

    // ---------- Schedule ----------

    public List<Map<String, Object>> listSchedules(String tenant) {
        return store.schedules(tenant).stream()
                .map(ScheduleService::scheduleView).toList();
    }

    public Map<String, Object> getSchedule(String tenant, String key) {
        return scheduleView(requireSchedule(tenant, key));
    }

    Map<String, Object> requireSchedule(String tenant, String key) {
        return store.schedule(tenant, key)
                .orElseThrow(() -> ScheduleException.notFound(
                        "Không tìm thấy lịch trình"));
    }

    @Transactional
    public Map<String, Object> saveSchedule(String tenant, String actor,
            Map<String, Object> body, boolean create) {
        String key = requireKey(str(body, "key"));
        String rrule = str(body, "rrule");
        RecurrenceExpander.validate(rrule);
        LocalDateTime dtstart = parseDateTime(str(body, "dtstartLocal"));
        ZoneId zone = parseZone(str(body, "zoneId"));
        String calendarKey = str(body, "calendarKey");
        if (calendarKey != null && !calendarKey.isBlank()) {
            loadCalendar(tenant, calendarKey);
        } else {
            calendarKey = null;
        }
        String adjust = enumOr(str(body, "adjustPolicy"), "NONE",
                SchedulePolicies.Adjust.class);
        String cutoffPolicy = enumOr(str(body, "cutoffPolicy"), "NONE",
                SchedulePolicies.Cutoff.class);
        String misfire = enumOr(str(body, "misfirePolicy"), "FIRE_ONCE",
                SchedulePolicies.Misfire.class);
        String cutoffTime = str(body, "cutoffTime");
        if (cutoffTime != null && !cutoffTime.isBlank()) {
            try {
                LocalTime.parse(cutoffTime);
            } catch (RuntimeException e) {
                throw ScheduleException.invalid("cutoffTime không hợp lệ");
            }
        } else {
            cutoffTime = null;
        }
        int maxAttempts = clamp(intOr(body, "maxAttempts", 5), 1, 20);
        int horizon = clamp(intOr(body, "horizonDays", 30), 1,
                MAX_HORIZON_DAYS);
        int misfireCap = clamp(intOr(body, "misfireCap", 10), 1, 100);
        String actionKey = str(body, "actionKey");
        if (actionKey == null || actionKey.isBlank()) {
            actionKey = "log";
        }
        Object payload = body.getOrDefault("payload", Map.of());
        var existing = store.schedule(tenant, key);
        if (create && existing.isPresent()) {
            throw ScheduleException.conflict("Lịch trình đã tồn tại");
        }
        if (!create && existing.isEmpty()) {
            throw ScheduleException.notFound("Không tìm thấy lịch trình");
        }
        if (!create && body.get("version") instanceof Number v
                && v.intValue() != num(existing.get(), "version")) {
            throw ScheduleException.conflict(
                    "Lịch trình đã bị sửa bởi người khác");
        }
        int version = existing.map(r -> num(r, "version") + 1).orElse(1);
        String status = existing.map(r -> str(r, "status"))
                .orElse("ACTIVE");
        Instant now = Instant.now();
        Object[] values = {strOr(body, "name", key), status, rrule,
                dtstart.toString(), zone.getId(), calendarKey, adjust,
                cutoffTime, cutoffPolicy, misfire, misfireCap,
                dateOrNull(body, "effectiveFrom"),
                dateOrNull(body, "effectiveTo"), actionKey,
                json(payload), maxAttempts, horizon, version,
                Timestamp.from(now), actor};
        if (existing.isEmpty()) {
            store.jdbc().update("""
                    insert into sched_schedule (name, status, rrule,
                      dtstart_local, zone_id, calendar_key, adjust_policy,
                      cutoff_time, cutoff_policy, misfire_policy,
                      misfire_cap, effective_from, effective_to,
                      action_key, payload_json, max_attempts,
                      horizon_days, version, updated_at, updated_by,
                      tenant_id, schedule_key)
                    values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                    append(values, tenant, key));
        } else {
            store.jdbc().update("""
                    update sched_schedule set name=?, status=?, rrule=?,
                      dtstart_local=?, zone_id=?, calendar_key=?,
                      adjust_policy=?, cutoff_time=?, cutoff_policy=?,
                      misfire_policy=?, misfire_cap=?, effective_from=?,
                      effective_to=?, action_key=?, payload_json=?,
                      max_attempts=?, horizon_days=?, version=?,
                      updated_at=?, updated_by=?
                    where tenant_id=? and schedule_key=?""",
                    append(values, tenant, key));
        }
        store.audit(tenant, actor,
                create ? "schedule.create" : "schedule.update",
                "schedule:" + key, "SUCCESS", "v" + version, now);
        if ("ACTIVE".equals(status)) {
            materialize(tenant, actor, key, now);
        }
        return getSchedule(tenant, key);
    }

    @Transactional
    public Map<String, Object> setStatus(String tenant, String actor,
            String key, String status) {
        requireSchedule(tenant, key);
        Instant now = Instant.now();
        store.jdbc().update("""
                update sched_schedule set status=?, version=version+1,
                  updated_at=?, updated_by=?
                where tenant_id=? and schedule_key=?""",
                status, Timestamp.from(now), actor, tenant, key);
        if ("CANCELLED".equals(status)) {
            store.jdbc().update("""
                    update sched_occurrence set status='CANCELLED',
                      updated_at=?
                    where tenant_id=? and schedule_key=?
                      and status in ('PENDING','RETRY')""",
                    Timestamp.from(now), tenant, key);
        }
        store.audit(tenant, actor, "schedule." + status.toLowerCase(),
                "schedule:" + key, "SUCCESS", null, now);
        if ("ACTIVE".equals(status)) {
            materialize(tenant, actor, key, now);
        }
        return getSchedule(tenant, key);
    }

    @Transactional
    public void deleteSchedule(String tenant, String actor, String key) {
        requireSchedule(tenant, key);
        store.jdbc().update(
                "delete from sched_occurrence where tenant_id=? and schedule_key=?",
                tenant, key);
        store.jdbc().update(
                "delete from sched_schedule where tenant_id=? and schedule_key=?",
                tenant, key);
        store.audit(tenant, actor, "schedule.delete",
                "schedule:" + key, "SUCCESS", null, Instant.now());
    }

    // ---------- Materialize / preview ----------

    /**
     * Sinh occurrence trong horizon từ {@code now} (kèm cửa sổ quá
     * khứ 7 ngày để misfire policy quyết định phần lỡ). Idempotent:
     * chạy lại không tạo trùng.
     */
    @Transactional
    public Map<String, Object> materialize(String tenant, String actor,
            String key, Instant now) {
        Map<String, Object> row = requireSchedule(tenant, key);
        List<ZonedDateTime> planned = plan(tenant, row,
                now.minus(Duration.ofDays(7)),
                now.plus(Duration.ofDays(num(row, "horizon_days"))),
                now);
        int created = 0;
        for (ZonedDateTime occ : planned) {
            String idem = tenant + ":" + key + ":"
                    + occ.toInstant().toString();
            if (store.insertOccurrence(tenant, key, occ.toInstant(),
                    occ.toLocalDateTime().toString(),
                    occ.getZone().getId(), idem, now)) {
                created++;
            }
        }
        store.audit(tenant, actor, "schedule.materialize",
                "schedule:" + key, "SUCCESS",
                "created=" + created + " planned=" + planned.size(), now);
        return Map.of("scheduleKey", key, "planned", planned.size(),
                "created", created);
    }

    /** Xem trước occurrence không ghi DB (bind element/form). */
    public List<Map<String, Object>> preview(String tenant,
            Map<String, Object> body) {
        String rrule = str(body, "rrule");
        RecurrenceExpander.validate(rrule);
        LocalDateTime dtstart = parseDateTime(str(body, "dtstartLocal"));
        ZoneId zone = parseZone(str(body, "zoneId"));
        int count = clamp(intOr(body, "count", 10), 1, 100);
        Instant now = Instant.now();
        WorkingCalendar cal = null;
        String calendarKey = str(body, "calendarKey");
        if (calendarKey != null && !calendarKey.isBlank()) {
            cal = loadCalendar(tenant, calendarKey);
        }
        var adjust = SchedulePolicies.Adjust.valueOf(enumOr(
                str(body, "adjustPolicy"), cal == null ? "NONE"
                        : "NEXT_WORKING",
                SchedulePolicies.Adjust.class));
        List<ZonedDateTime> raw = RecurrenceExpander.expand(rrule,
                dtstart, zone, now.minus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(MAX_HORIZON_DAYS)));
        List<Map<String, Object>> out = new ArrayList<>();
        for (ZonedDateTime occ : raw) {
            if (occ.toInstant().isBefore(now)) {
                continue;
            }
            var adjusted = SchedulePolicies.adjust(occ, cal, adjust,
                    null, SchedulePolicies.Cutoff.NONE);
            if (adjusted.isEmpty()) {
                continue;
            }
            out.add(occurrencePreview(adjusted.get()));
            if (out.size() >= count) {
                break;
            }
        }
        return out;
    }

    private List<ZonedDateTime> plan(String tenant,
            Map<String, Object> row, Instant from, Instant to,
            Instant now) {
        ZoneId zone = ZoneId.of(str(row, "zone_id"));
        List<ZonedDateTime> raw = RecurrenceExpander.expand(
                str(row, "rrule"),
                LocalDateTime.parse(str(row, "dtstart_local")), zone,
                from, to);
        LocalDate effFrom = dateVal(row, "effective_from");
        LocalDate effTo = dateVal(row, "effective_to");
        raw = raw.stream().filter(o -> (effFrom == null
                        || !o.toLocalDate().isBefore(effFrom))
                && (effTo == null || !o.toLocalDate().isAfter(effTo)))
                .toList();
        raw = SchedulePolicies.applyMisfire(raw, now,
                Duration.ofMinutes(5),
                SchedulePolicies.Misfire.valueOf(
                        str(row, "misfire_policy")),
                num(row, "misfire_cap"));
        WorkingCalendar cal = str(row, "calendar_key") == null ? null
                : loadCalendar(tenant, str(row, "calendar_key"));
        LocalTime cutoff = str(row, "cutoff_time") == null ? null
                : LocalTime.parse(str(row, "cutoff_time"));
        List<ZonedDateTime> out = new ArrayList<>();
        for (ZonedDateTime occ : raw) {
            SchedulePolicies.adjust(occ, cal,
                    SchedulePolicies.Adjust.valueOf(
                            str(row, "adjust_policy")),
                    cutoff,
                    SchedulePolicies.Cutoff.valueOf(
                            str(row, "cutoff_policy")))
                    .ifPresent(out::add);
        }
        return out.stream().distinct().sorted()
                .limit(RecurrenceExpander.MAX_OCCURRENCES).toList();
    }

    // ---------- Occurrence ops ----------

    public List<Map<String, Object>> occurrences(String tenant,
            String key) {
        requireSchedule(tenant, key);
        return store.occurrences(tenant, key, 200).stream()
                .map(ScheduleService::occurrenceView).toList();
    }

    public List<Map<String, Object>> deadLetters(String tenant) {
        return store.deadLetters(tenant, 200).stream()
                .map(ScheduleService::occurrenceView).toList();
    }

    @Transactional
    public Map<String, Object> cancelOccurrence(String tenant,
            String actor, long id) {
        Map<String, Object> occ = requireOccurrence(tenant, id);
        int updated = store.jdbc().update("""
                update sched_occurrence set status='CANCELLED',
                  updated_at=?
                where tenant_id=? and id=?
                  and status in ('PENDING','RETRY','DEAD')""",
                Timestamp.from(Instant.now()), tenant, id);
        if (updated == 0) {
            throw ScheduleException.conflict(
                    "Occurrence không còn huỷ được");
        }
        store.audit(tenant, actor, "occurrence.cancel",
                "occurrence:" + id, "SUCCESS",
                str(occ, "schedule_key"), Instant.now());
        return occurrenceView(requireOccurrence(tenant, id));
    }

    @Transactional
    public Map<String, Object> rescheduleOccurrence(String tenant,
            String actor, long id, Map<String, Object> body) {
        Map<String, Object> occ = requireOccurrence(tenant, id);
        Instant when;
        try {
            when = Instant.parse(str(body, "scheduledFor"));
        } catch (RuntimeException e) {
            throw ScheduleException.invalid(
                    "scheduledFor phải là ISO-8601 UTC");
        }
        String zoneId = str(occ, "zone_id");
        String localWall = ZonedDateTime.ofInstant(when,
                ZoneId.of(zoneId)).toLocalDateTime().toString();
        int updated = store.jdbc().update("""
                update sched_occurrence set scheduled_for=?,
                  next_attempt_at=?, local_wall=?, status='PENDING',
                  attempts=0, last_error=null, updated_at=?
                where tenant_id=? and id=?
                  and status in ('PENDING','RETRY','DEAD','CANCELLED')""",
                Timestamp.from(when), Timestamp.from(when), localWall,
                Timestamp.from(Instant.now()), tenant, id);
        if (updated == 0) {
            throw ScheduleException.conflict(
                    "Occurrence không dời lịch được");
        }
        store.audit(tenant, actor, "occurrence.reschedule",
                "occurrence:" + id, "SUCCESS", when.toString(),
                Instant.now());
        return occurrenceView(requireOccurrence(tenant, id));
    }

    /** Requeue DLQ: DEAD -> PENDING, attempts về 0. */
    @Transactional
    public Map<String, Object> requeueOccurrence(String tenant,
            String actor, long id) {
        requireOccurrence(tenant, id);
        Instant now = Instant.now();
        int updated = store.jdbc().update("""
                update sched_occurrence set status='PENDING', attempts=0,
                  next_attempt_at=?, last_error=null, updated_at=?
                where tenant_id=? and id=? and status='DEAD'""",
                Timestamp.from(now), Timestamp.from(now), tenant, id);
        if (updated == 0) {
            throw ScheduleException.conflict(
                    "Chỉ occurrence DEAD mới requeue được");
        }
        store.audit(tenant, actor, "occurrence.requeue",
                "occurrence:" + id, "SUCCESS", null, now);
        return occurrenceView(requireOccurrence(tenant, id));
    }

    private Map<String, Object> requireOccurrence(String tenant,
            long id) {
        return store.occurrence(tenant, id)
                .orElseThrow(() -> ScheduleException.notFound(
                        "Không tìm thấy occurrence"));
    }

    public List<Map<String, Object>> auditTrail(String tenant) {
        return store.auditTrail(tenant, 200).stream().map(r -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", r.get("id"));
            v.put("actor", r.get("actor"));
            v.put("action", r.get("action"));
            v.put("resource", r.get("resource"));
            v.put("outcome", r.get("outcome"));
            v.put("detail", r.get("detail"));
            v.put("createdAt", instantStr(r.get("created_at")));
            return v;
        }).toList();
    }

    public void auditDeny(String tenant, String actor, String permission) {
        try {
            store.audit(tenant, actor, "access.deny", permission,
                    "DENIED", null, Instant.now());
        } catch (RuntimeException ignored) {
            // Audit deny không được che lỗi 403 gốc.
        }
    }

    // ---------- Parse / view helpers ----------

    private WorkingCalendar parseCalendar(String key,
            Map<String, Object> body) {
        ZoneId zone = parseZone(str(body, "zoneId"));
        Map<java.time.DayOfWeek, List<WorkingCalendar.Window>> weekly =
                new LinkedHashMap<>();
        Object weeklyRaw = body.get("weekly");
        if (weeklyRaw instanceof Map<?, ?> map) {
            map.forEach((day, windows) -> weekly.put(
                    parseDay(String.valueOf(day)),
                    parseWindows(windows)));
        }
        Set<LocalDate> holidays = new TreeSet<>();
        if (body.get("holidays") instanceof List<?> list) {
            list.forEach(h -> holidays.add(parseDate(String.valueOf(h))));
        }
        Map<LocalDate, List<WorkingCalendar.Window>> exceptions =
                new LinkedHashMap<>();
        if (body.get("exceptions") instanceof Map<?, ?> map) {
            map.forEach((date, windows) -> exceptions.put(
                    parseDate(String.valueOf(date)),
                    parseWindows(windows)));
        }
        return new WorkingCalendar(key, strOr(body, "name", key), zone,
                weekly, holidays, exceptions);
    }

    private static java.time.DayOfWeek parseDay(String day) {
        try {
            return java.time.DayOfWeek.valueOf(day.trim().toUpperCase());
        } catch (RuntimeException e) {
            throw ScheduleException.invalid("Thứ không hợp lệ: " + day);
        }
    }

    private static List<WorkingCalendar.Window> parseWindows(
            Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<WorkingCalendar.Window> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof List<?> pair && pair.size() == 2) {
                try {
                    out.add(new WorkingCalendar.Window(
                            LocalTime.parse(String.valueOf(pair.get(0))),
                            LocalTime.parse(String.valueOf(pair.get(1)))));
                } catch (RuntimeException e) {
                    throw ScheduleException.invalid(
                            "Cửa sổ giờ làm việc không hợp lệ");
                }
            } else {
                throw ScheduleException.invalid(
                        "Cửa sổ giờ làm việc phải là [start,end]");
            }
        }
        return out;
    }

    private Map<String, Object> weeklyJson(WorkingCalendar cal) {
        Map<String, Object> out = new LinkedHashMap<>();
        cal.weekly().forEach((day, windows) -> out.put(day.name(),
                windows.stream().map(w -> List.of(
                        w.start().toString(), w.end().toString()))
                        .toList()));
        return out;
    }

    private Map<String, Object> exceptionsJson(WorkingCalendar cal) {
        Map<String, Object> out = new LinkedHashMap<>();
        cal.exceptions().forEach((date, windows) -> out.put(
                date.toString(), windows.stream().map(w -> List.of(
                        w.start().toString(), w.end().toString()))
                        .toList()));
        return out;
    }

    private static Map<String, Object> calendarView(
            Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("key", r.get("calendar_key"));
        v.put("name", r.get("name"));
        v.put("zoneId", r.get("zone_id"));
        v.put("weekly", readJsonStatic(str(r, "weekly_json")));
        v.put("holidays", readJsonStatic(str(r, "holidays_json")));
        v.put("exceptions", readJsonStatic(str(r, "exceptions_json")));
        v.put("version", r.get("version"));
        v.put("updatedAt", instantStr(r.get("updated_at")));
        v.put("updatedBy", r.get("updated_by"));
        return v;
    }

    private static Map<String, Object> scheduleView(
            Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("key", r.get("schedule_key"));
        v.put("name", r.get("name"));
        v.put("status", r.get("status"));
        v.put("rrule", r.get("rrule"));
        v.put("dtstartLocal", r.get("dtstart_local"));
        v.put("zoneId", r.get("zone_id"));
        v.put("calendarKey", r.get("calendar_key"));
        v.put("adjustPolicy", r.get("adjust_policy"));
        v.put("cutoffTime", r.get("cutoff_time"));
        v.put("cutoffPolicy", r.get("cutoff_policy"));
        v.put("misfirePolicy", r.get("misfire_policy"));
        v.put("misfireCap", r.get("misfire_cap"));
        v.put("effectiveFrom", r.get("effective_from"));
        v.put("effectiveTo", r.get("effective_to"));
        v.put("actionKey", r.get("action_key"));
        v.put("payload", readJsonStatic(str(r, "payload_json")));
        v.put("maxAttempts", r.get("max_attempts"));
        v.put("horizonDays", r.get("horizon_days"));
        v.put("version", r.get("version"));
        v.put("updatedAt", instantStr(r.get("updated_at")));
        v.put("updatedBy", r.get("updated_by"));
        return v;
    }

    private static Map<String, Object> occurrenceView(
            Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", r.get("id"));
        v.put("scheduleKey", r.get("schedule_key"));
        v.put("scheduledFor", instantStr(r.get("scheduled_for")));
        v.put("localWall", r.get("local_wall"));
        v.put("zoneId", r.get("zone_id"));
        v.put("status", r.get("status"));
        v.put("idempotencyKey", r.get("idempotency_key"));
        v.put("attempts", r.get("attempts"));
        v.put("nextAttemptAt", instantStr(r.get("next_attempt_at")));
        v.put("lastError", r.get("last_error"));
        return v;
    }

    private static Map<String, Object> occurrencePreview(
            ZonedDateTime occ) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("scheduledFor", occ.toInstant().toString());
        v.put("localWall", occ.toLocalDateTime().toString());
        v.put("zoneId", occ.getZone().getId());
        v.put("offset", occ.getOffset().toString());
        return v;
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (RuntimeException e) {
            throw ScheduleException.invalid("JSON không hợp lệ");
        }
    }

    private Object readJson(String text) {
        return readJsonStatic(text);
    }

    private static Object readJsonStatic(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return new ObjectMapper().readValue(text, Object.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String requireKey(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw ScheduleException.invalid(
                    "key phải là chữ thường, số, gạch ngang");
        }
        return key;
    }

    private static ZoneId parseZone(String zone) {
        try {
            return ZoneId.of(zone == null || zone.isBlank()
                    ? "Asia/Ho_Chi_Minh" : zone.trim());
        } catch (RuntimeException e) {
            throw ScheduleException.invalid("zoneId không hợp lệ");
        }
    }

    private static LocalDateTime parseDateTime(String text) {
        try {
            return LocalDateTime.parse(text);
        } catch (RuntimeException e) {
            throw ScheduleException.invalid(
                    "dtstartLocal phải là ISO local date-time");
        }
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text.trim());
        } catch (RuntimeException e) {
            throw ScheduleException.invalid("Ngày không hợp lệ: " + text);
        }
    }

    private static String dateOrNull(Map<String, Object> body,
            String field) {
        String v = str(body, field);
        if (v == null || v.isBlank()) {
            return null;
        }
        return parseDate(v).toString();
    }

    private static LocalDate dateVal(Map<String, Object> row,
            String field) {
        String v = str(row, field);
        return v == null ? null : LocalDate.parse(v);
    }

    private static <E extends Enum<E>> String enumOr(String value,
            String fallback, Class<E> type) {
        String v = value == null || value.isBlank() ? fallback
                : value.trim().toUpperCase();
        try {
            return Enum.valueOf(type, v).name();
        } catch (RuntimeException e) {
            throw ScheduleException.invalid(
                    "Giá trị không hợp lệ: " + value);
        }
    }

    private static int intOr(Map<String, Object> body, String field,
            int fallback) {
        return body.get(field) instanceof Number n ? n.intValue()
                : fallback;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static Object[] append(Object[] values, Object... tail) {
        Object[] out = java.util.Arrays.copyOf(values,
                values.length + tail.length);
        System.arraycopy(tail, 0, out, values.length, tail.length);
        return out;
    }

    static String str(Map<String, Object> map, String field) {
        Object v = map.get(field);
        return v == null ? null : String.valueOf(v);
    }

    private static String strOr(Map<String, Object> map, String field,
            String fallback) {
        String v = str(map, field);
        return v == null || v.isBlank() ? fallback : v;
    }

    static int num(Map<String, Object> map, String field) {
        return map.get(field) instanceof Number n ? n.intValue() : 0;
    }

    static String instantStr(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toInstant().toString();
        }
        return value == null ? null : String.valueOf(value);
    }
}
