package com.example.spike.schedule.http;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.schedule.api.ScheduleException;
import com.example.spike.schedule.api.SchedulePermissions;
import com.example.spike.schedule.application.ScheduleAccess;
import com.example.spike.schedule.application.ScheduleDispatcher;
import com.example.spike.schedule.application.ScheduleService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API schedule/calendar. Identity qua header như các bề mặt hiện hữu
 * (session/Bearer ghi đè phía server); không user = 401, không
 * permission RBAC = 403 + audit deny, chéo tenant = 404.
 */
@RestController
@RequestMapping("/api/schedules")
public class ScheduleController {

    private final ScheduleService service;
    private final ScheduleAccess access;
    private final ScheduleDispatcher dispatcher;

    public ScheduleController(ScheduleService service,
            ScheduleAccess access, ScheduleDispatcher dispatcher) {
        this.service = service;
        this.access = access;
        this.dispatcher = dispatcher;
    }

    private record Caller(String tenant, String user,
            Set<String> groups) {
    }

    private Caller caller(String user, String tenant, String groups,
            String permission) {
        if (user == null || user.isBlank()
                || "anonymous".equals(user)) {
            throw new ScheduleException("SCHEDULE_UNAUTHENTICATED",
                    401, "Chưa đăng nhập");
        }
        String effectiveTenant = tenant == null || tenant.isBlank()
                ? "default" : tenant.trim();
        Set<String> groupSet = groups == null ? Set.of()
                : Arrays.stream(groups.split(",")).map(String::trim)
                        .filter(g -> !g.isEmpty())
                        .collect(Collectors.toSet());
        try {
            access.require(effectiveTenant, user, groupSet, permission);
        } catch (ScheduleException e) {
            service.auditDeny(effectiveTenant, user, permission);
            throw e;
        }
        return new Caller(effectiveTenant, user, groupSet);
    }

    // Calendars
    @GetMapping("/calendars")
    public List<Map<String, Object>> calendars(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.CALENDAR_VIEW);
        return service.listCalendars(c.tenant());
    }

    @PostMapping("/calendars")
    public ResponseEntity<Map<String, Object>> createCalendar(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody Map<String, Object> body) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.CALENDAR_UPDATE);
        return ResponseEntity.status(HttpStatus.CREATED).body(
                service.saveCalendar(c.tenant(), c.user(), body, true));
    }

    @GetMapping("/calendars/{key}")
    public Map<String, Object> calendar(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.CALENDAR_VIEW);
        return service.getCalendar(c.tenant(), key);
    }

    @PutMapping("/calendars/{key}")
    public Map<String, Object> updateCalendar(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key,
            @RequestBody Map<String, Object> body) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.CALENDAR_UPDATE);
        body.put("key", key);
        return service.saveCalendar(c.tenant(), c.user(), body, false);
    }

    @DeleteMapping("/calendars/{key}")
    public ResponseEntity<Void> deleteCalendar(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.CALENDAR_DELETE);
        service.deleteCalendar(c.tenant(), c.user(), key);
        return ResponseEntity.noContent().build();
    }

    // Schedules
    @GetMapping
    public List<Map<String, Object>> schedules(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_VIEW);
        return service.listSchedules(c.tenant());
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody Map<String, Object> body) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_UPDATE);
        return ResponseEntity.status(HttpStatus.CREATED).body(
                service.saveSchedule(c.tenant(), c.user(), body, true));
    }

    @GetMapping("/{key}")
    public Map<String, Object> schedule(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_VIEW);
        return service.getSchedule(c.tenant(), key);
    }

    @PutMapping("/{key}")
    public Map<String, Object> update(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key,
            @RequestBody Map<String, Object> body) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_UPDATE);
        body.put("key", key);
        return service.saveSchedule(c.tenant(), c.user(), body, false);
    }

    @DeleteMapping("/{key}")
    public ResponseEntity<Void> delete(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_DELETE);
        service.deleteSchedule(c.tenant(), c.user(), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{key}/pause")
    public Map<String, Object> pause(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_UPDATE);
        return service.setStatus(c.tenant(), c.user(), key, "PAUSED");
    }

    @PostMapping("/{key}/resume")
    public Map<String, Object> resume(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_UPDATE);
        return service.setStatus(c.tenant(), c.user(), key, "ACTIVE");
    }

    @PostMapping("/{key}/cancel")
    public Map<String, Object> cancel(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_UPDATE);
        return service.setStatus(c.tenant(), c.user(), key,
                "CANCELLED");
    }

    @PostMapping("/{key}/materialize")
    public Map<String, Object> materialize(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_RUN);
        return service.materialize(c.tenant(), c.user(), key,
                Instant.now());
    }

    @GetMapping("/{key}/occurrences")
    public List<Map<String, Object>> occurrences(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable String key) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_VIEW);
        return service.occurrences(c.tenant(), key);
    }

    @PostMapping("/preview")
    public List<Map<String, Object>> preview(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody Map<String, Object> body) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_VIEW);
        return service.preview(c.tenant(), body);
    }

    @GetMapping("/dlq")
    public List<Map<String, Object>> dlq(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_VIEW);
        return service.deadLetters(c.tenant());
    }

    @GetMapping("/audit")
    public List<Map<String, Object>> audit(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_VIEW);
        return service.auditTrail(c.tenant());
    }

    @PostMapping("/occurrences/{id}/cancel")
    public Map<String, Object> cancelOccurrence(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable long id) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_UPDATE);
        return service.cancelOccurrence(c.tenant(), c.user(), id);
    }

    @PostMapping("/occurrences/{id}/reschedule")
    public Map<String, Object> rescheduleOccurrence(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable long id,
            @RequestBody Map<String, Object> body) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_UPDATE);
        return service.rescheduleOccurrence(c.tenant(), c.user(), id,
                body);
    }

    @PostMapping("/occurrences/{id}/requeue")
    public Map<String, Object> requeueOccurrence(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups, @PathVariable long id) {
        Caller c = caller(user, tenant, groups,
                SchedulePermissions.SCHEDULE_RUN);
        return service.requeueOccurrence(c.tenant(), c.user(), id);
    }

    /** Chạy một vòng dispatch ngay (vận hành/kiểm chứng). */
    @PostMapping("/dispatch")
    public Map<String, Object> dispatch(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        caller(user, tenant, groups, SchedulePermissions.SCHEDULE_RUN);
        return Map.of("processed",
                dispatcher.dispatchDue(Instant.now()));
    }

    @ExceptionHandler(ScheduleException.class)
    public ResponseEntity<Map<String, Object>> handle(
            ScheduleException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage()));
    }
}
