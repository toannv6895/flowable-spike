package com.example.spike.schedule.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.example.spike.schedule.api.ScheduleActionHandler;
import com.example.spike.schedule.domain.SchedulePolicies;
import com.example.spike.schedule.infrastructure.JdbcScheduleStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Dispatcher occurrence: claim CAS + lease (mẫu db-scheduler),
 * heartbeat gia hạn lease khi handler chạy lâu, retry backoff mũ,
 * hết lượt vào DLQ (DEAD). Nhiều instance cùng chạy an toàn: chỉ
 * một instance thắng claim; worker chết thì lease hết hạn và
 * occurrence được claim lại — handler khử trùng bằng idempotency
 * key nên hiệu ứng không nhân đôi.
 */
@Component
public class ScheduleDispatcher {

    private static final Logger LOG =
            LoggerFactory.getLogger(ScheduleDispatcher.class);
    private final JdbcScheduleStore store;
    private final Map<String, ScheduleActionHandler> handlers;
    private final String workerId =
            "sched-" + UUID.randomUUID().toString().substring(0, 8);
    private final boolean enabled;
    private final int batchSize;
    private final Duration lease;
    private final ObjectMapper mapper = new ObjectMapper();

    public ScheduleDispatcher(JdbcScheduleStore store,
            List<ScheduleActionHandler> handlers,
            @Value("${spike.schedule.dispatch.enabled:true}")
            boolean enabled,
            @Value("${spike.schedule.dispatch.batch:50}") int batchSize,
            @Value("${spike.schedule.dispatch.lease-seconds:120}")
            long leaseSeconds) {
        this.store = store;
        this.handlers = handlers.stream().collect(Collectors.toMap(
                ScheduleActionHandler::key, Function.identity(),
                (a, b) -> a));
        this.enabled = enabled;
        this.batchSize = Math.max(1, Math.min(200, batchSize));
        this.lease = Duration.ofSeconds(Math.max(10, leaseSeconds));
    }

    @Scheduled(fixedDelayString =
            "${spike.schedule.dispatch.poll-ms:15000}")
    public void poll() {
        if (enabled) {
            dispatchDue(Instant.now());
        }
    }

    /** Một vòng dispatch; trả số occurrence đã xử lý xong/thử lại. */
    public int dispatchDue(Instant now) {
        int processed = 0;
        for (Map<String, Object> row
                : store.dueCandidates(now, batchSize)) {
            long id = ((Number) row.get("id")).longValue();
            if (!store.claim(id, workerId, now, now.plus(lease))) {
                continue;
            }
            processed++;
            executeClaimed(row, id, now);
        }
        return processed;
    }

    private void executeClaimed(Map<String, Object> row, long id,
            Instant now) {
        String tenant = ScheduleService.str(row, "tenant_id");
        String scheduleKey = ScheduleService.str(row, "schedule_key");
        String actionKey = ScheduleService.str(row, "action_key");
        String idem = ScheduleService.str(row, "idempotency_key");
        int attempts = ScheduleService.num(row, "attempts") + 1;
        int maxAttempts = Math.max(1,
                ScheduleService.num(row, "max_attempts"));
        ScheduleActionHandler handler = handlers.get(actionKey);
        try {
            if (handler == null) {
                throw new IllegalStateException(
                        "Không có handler cho actionKey " + actionKey);
            }
            Instant scheduledFor = java.sql.Timestamp.valueOf(
                    String.valueOf(row.get("scheduled_for")))
                    .toInstant();
            handler.execute(new ScheduleActionHandler.Context(tenant,
                    scheduleKey, id, idem, scheduledFor,
                    payload(row)));
            store.markDone(id, workerId, Instant.now());
            store.audit(tenant, workerId, "occurrence.done",
                    "occurrence:" + id, "SUCCESS",
                    scheduleKey + " attempt=" + attempts, Instant.now());
        } catch (Exception e) {
            String error = truncate(String.valueOf(e.getMessage()));
            if (attempts >= maxAttempts) {
                store.markDead(id, workerId, attempts, error,
                        Instant.now());
                store.audit(tenant, workerId, "occurrence.dead",
                        "occurrence:" + id, "FAILED",
                        scheduleKey + " " + error, Instant.now());
            } else {
                Instant next = Instant.now().plus(
                        SchedulePolicies.backoff(attempts, idem));
                store.markRetry(id, workerId, attempts, next, error,
                        Instant.now());
                store.audit(tenant, workerId, "occurrence.retry",
                        "occurrence:" + id, "FAILED",
                        scheduleKey + " next=" + next, Instant.now());
            }
            LOG.warn("schedule occurrence {} failed attempt {}/{}: {}",
                    id, attempts, maxAttempts, error);
        }
    }

    /** Gia hạn lease cho occurrence đang chạy (heartbeat). */
    public boolean heartbeat(long occurrenceId) {
        return store.heartbeat(occurrenceId, workerId,
                Instant.now().plus(lease));
    }

    private Map<String, Object> payload(Map<String, Object> row) {
        String json = ScheduleService.str(row, "payload_json");
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed =
                    mapper.readValue(json, Map.class);
            return parsed == null ? Map.of() : parsed;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private static String truncate(String text) {
        return text == null ? null
                : text.substring(0, Math.min(2000, text.length()));
    }
}
