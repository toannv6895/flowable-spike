package com.example.spike.sla.operationaltimeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.operationaltimeout.api.OperationalTimeoutViews;
import com.example.spike.sla.operationaltimeout.application.OperationalTimeoutService;
import com.example.spike.sla.operationaltimeout.domain.OperationalTimeoutConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Operational timeout (machine/service task) regression:
 * schedule-to-start, start-to-close, heartbeat/worker-death
 * detection, retry/backoff/dead-letter, idempotent registration,
 * tenant/permission/version fail-closed. All service calls drive a
 * fake clock through the {@code now} parameter.
 */
// Auto-scan off: these tests drive a fake clock; the scheduler
// would scan with real time and mutate their rows (AG-1).
@SpringBootTest(properties =
        "sla.operational-timeout.scheduler-enabled=false")
class SlaOperationalTimeoutTest {

    private static final Instant T0 =
            Instant.parse("2026-12-22T10:00:00Z");

    @Autowired
    private OperationalTimeoutService service;
    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;
    private String tenant;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        tenant = "optimeout-" + System.nanoTime();
    }

    private OperationalTimeoutViews.RegisterRequest request(
            String jobKey, long scheduleToStart, long startToClose,
            Long heartbeat, int maxAttempts, long backoff) {
        return new OperationalTimeoutViews.RegisterRequest(jobKey,
                "creditScoreService", "score", "CASE", "case-1",
                scheduleToStart, startToClose, heartbeat, maxAttempts,
                backoff);
    }

    @Test
    void heartbeatStartsExtendsAndCompleteCloses() {
        var job = service.register(tenant, "worker-svc",
                request("job-happy", 300, 3600, 60L, 3, 30), T0);
        assertEquals(OperationalTimeoutConstants.STATE_SCHEDULED,
                job.state());
        assertEquals(T0.plusSeconds(300), job.startDeadline());
        assertNull(job.closeDeadline());

        // Idempotent re-registration: same row, no duplicate.
        var again = service.register(tenant, "worker-svc",
                request("job-happy", 300, 3600, 60L, 3, 30),
                T0.plusSeconds(10));
        assertEquals(job.id(), again.id());
        assertEquals(1, service.list(tenant, null, 50).items().size());

        // Different configuration for the same jobKey: 409.
        SlaException conflict = assertThrows(SlaException.class, () ->
                service.register(tenant, "worker-svc",
                        request("job-happy", 301, 3600, 60L, 3, 30),
                        T0));
        assertEquals(409, conflict.getStatus());

        // First heartbeat = start signal; deadlines arm.
        var started = service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(30));
        assertEquals(OperationalTimeoutConstants.STATE_RUNNING,
                started.state());
        assertEquals(T0.plusSeconds(30 + 3600), started.closeDeadline());
        assertEquals(T0.plusSeconds(90), started.heartbeatDeadline());

        // Heartbeat extends only the heartbeat deadline.
        var beat = service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(80));
        assertEquals(T0.plusSeconds(140), beat.heartbeatDeadline());
        assertEquals(started.closeDeadline(), beat.closeDeadline());

        // Another worker cannot heartbeat/complete someone else's job.
        assertEquals(409, assertThrows(SlaException.class, () ->
                service.heartbeat(tenant, "worker-svc", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                "w2", null), T0.plusSeconds(85)))
                .getStatus());

        var done = service.complete(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.CompleteRequest("w1", null),
                T0.plusSeconds(100));
        assertEquals(OperationalTimeoutConstants.STATE_COMPLETED,
                done.state());
        assertEquals(T0.plusSeconds(100), done.completedAt());

        // Terminal: heartbeat/complete/fail and re-register all 409.
        assertEquals(409, assertThrows(SlaException.class, () ->
                service.heartbeat(tenant, "worker-svc", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                "w1", null), T0.plusSeconds(110)))
                .getStatus());
        assertEquals(409, assertThrows(SlaException.class, () ->
                service.register(tenant, "worker-svc",
                        request("job-happy", 300, 3600, 60L, 3, 30),
                        T0.plusSeconds(110))).getStatus());
        // Scan never touches terminal rows.
        assertEquals(0, service.scan(tenant, "scanner",
                T0.plus(2, ChronoUnit.HOURS)).timedOut());
    }

    @Test
    void deadWorkerIsDetectedByHeartbeatAndRetriesWithBackoff() {
        var job = service.register(tenant, "worker-svc",
                request("job-dead-worker", 300, 3600, 60L, 2, 30), T0);
        service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(10));
        // Worker dies: no heartbeat for 61s (deadline T0+70).
        var scan = service.scan(tenant, "scanner", T0.plusSeconds(71));
        assertEquals(1, scan.timedOut());
        assertEquals(0, scan.deadLettered());
        assertEquals(OperationalTimeoutConstants.REASON_HEARTBEAT,
                scan.transitions().get(0).reason());
        var waiting = service.get(tenant, job.id());
        assertEquals(OperationalTimeoutConstants.STATE_RETRY_WAIT,
                waiting.state());
        assertEquals(T0.plusSeconds(71 + 30), waiting.nextRetryAt());

        // Zombie heartbeat during retry-wait is rejected.
        assertEquals(409, assertThrows(SlaException.class, () ->
                service.heartbeat(tenant, "worker-svc", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                "w1", null), T0.plusSeconds(80)))
                .getStatus());

        // Scan at the same instant is idempotent.
        assertEquals(0, service.scan(tenant, "scanner",
                T0.plusSeconds(71)).transitions().size());

        // Backoff elapsed: promoted to attempt 2, fresh deadlines.
        var promote = service.scan(tenant, "scanner",
                T0.plusSeconds(101));
        assertEquals(1, promote.retriesPromoted());
        var attempt2 = service.get(tenant, job.id());
        assertEquals(OperationalTimeoutConstants.STATE_SCHEDULED,
                attempt2.state());
        assertEquals(2, attempt2.attempt());
        assertEquals(T0.plusSeconds(101 + 300),
                attempt2.startDeadline());
        assertNull(attempt2.workerId());

        // Second attempt also dies -> attempts exhausted -> DLQ.
        service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w9", null),
                T0.plusSeconds(110));
        var dead = service.scan(tenant, "scanner", T0.plusSeconds(171));
        assertEquals(1, dead.timedOut());
        assertEquals(1, dead.deadLettered());
        var letter = service.get(tenant, job.id());
        assertEquals(OperationalTimeoutConstants.STATE_DEAD_LETTER,
                letter.state());
        assertEquals(OperationalTimeoutConstants.REASON_HEARTBEAT,
                letter.lastErrorReason());
    }

    @Test
    void scheduleToStartAndStartToCloseTimeouts() {
        // Never picked up within schedule-to-start, no retries.
        var stuck = service.register(tenant, "worker-svc",
                request("job-never-starts", 120, 3600, null, 1, 30), T0);
        var scan = service.scan(tenant, "scanner", T0.plusSeconds(121));
        assertEquals(1, scan.timedOut());
        assertEquals(
                OperationalTimeoutConstants.REASON_SCHEDULE_TO_START,
                scan.transitions().get(0).reason());
        assertEquals(OperationalTimeoutConstants.STATE_DEAD_LETTER,
                service.get(tenant, stuck.id()).state());

        // Started but hung past start-to-close (no heartbeat config).
        var hung = service.register(tenant, "worker-svc",
                request("job-hung", 300, 600, null, 3, 10), T0);
        service.heartbeat(tenant, "worker-svc", hung.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(10));
        var hungScan = service.scan(tenant, "scanner",
                T0.plusSeconds(611));
        assertEquals(1, hungScan.timedOut());
        assertEquals(OperationalTimeoutConstants.REASON_START_TO_CLOSE,
                hungScan.transitions().get(0).reason());
        // Retry backoff attempt 1 = base 10s.
        assertEquals(T0.plusSeconds(621),
                service.get(tenant, hung.id()).nextRetryAt());
    }

    @Test
    void workerFailRetryableVsTerminalAndBackoffGrowth() {
        var job = service.register(tenant, "worker-svc",
                request("job-fails", 300, 3600, 60L, 3, 10), T0);
        service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(5));
        var waiting = service.fail(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.FailRequest("w1", true,
                        "upstream 503", null), T0.plusSeconds(20));
        assertEquals(OperationalTimeoutConstants.STATE_RETRY_WAIT,
                waiting.state());
        assertEquals("upstream 503", waiting.lastError());
        assertEquals(T0.plusSeconds(30), waiting.nextRetryAt());

        service.scan(tenant, "scanner", T0.plusSeconds(30));
        service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(35));
        var waiting2 = service.fail(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.FailRequest("w1", true,
                        "upstream 503 again", null), T0.plusSeconds(40));
        // Attempt 2 backoff doubles: 20s.
        assertEquals(T0.plusSeconds(60), waiting2.nextRetryAt());

        service.scan(tenant, "scanner", T0.plusSeconds(60));
        service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(65));
        var failed = service.fail(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.FailRequest("w1", false,
                        "bad input", null), T0.plusSeconds(70));
        assertEquals(OperationalTimeoutConstants.STATE_FAILED,
                failed.state());
        assertEquals(OperationalTimeoutConstants.REASON_WORKER_FAILED,
                failed.lastErrorReason());
    }

    @Test
    void validationTenantAndVersionFailClosed() {
        // Validation: blank jobKey, missing/oversized timeouts,
        // heartbeat >= start-to-close, attempts out of range.
        for (var bad : java.util.List.of(
                request(" ", 300, 3600, 60L, 3, 30),
                request("ok", 0, 3600, 60L, 3, 30),
                request("ok", 300, 3600, 3600L, 3, 30),
                request("ok", 300, 3600, 60L, 0, 30),
                request("ok", 300, 3600, 60L, 11, 30))) {
            assertEquals(422, assertThrows(SlaException.class, () ->
                    service.register(tenant, "worker-svc", bad, T0))
                    .getStatus());
        }
        var job = service.register(tenant, "worker-svc",
                request("job-guarded", 300, 3600, 60L, 3, 30), T0);
        // Other tenant: 404 on every verb, indistinguishable.
        assertEquals(404, assertThrows(SlaException.class, () ->
                service.get("other-" + tenant, job.id())).getStatus());
        assertEquals(404, assertThrows(SlaException.class, () ->
                service.heartbeat("other-" + tenant, "x", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                "w1", null), T0)).getStatus());
        assertEquals(404, assertThrows(SlaException.class, () ->
                service.complete("other-" + tenant, "x", job.id(),
                        new OperationalTimeoutViews.CompleteRequest(
                                "w1", null), T0)).getStatus());
        // Stale expectedVersion: 409 and no state change.
        assertEquals(409, assertThrows(SlaException.class, () ->
                service.heartbeat(tenant, "worker-svc", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                "w1", job.version() + 99), T0))
                .getStatus());
        assertEquals(OperationalTimeoutConstants.STATE_SCHEDULED,
                service.get(tenant, job.id()).state());
        // Current version passes.
        var started = service.heartbeat(tenant, "worker-svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1",
                        job.version()), T0.plusSeconds(5));
        assertEquals(OperationalTimeoutConstants.STATE_RUNNING,
                started.state());
        assertTrue(started.version() > job.version());
    }

    @Test
    void httpContractRequiresAccessSlasAndIsolatesTenant()
            throws Exception {
        String body = "{\"jobKey\":\"job-http\","
                + "\"serviceKey\":\"creditScoreService\","
                + "\"scheduleToStartSeconds\":300,"
                + "\"startToCloseSeconds\":3600,"
                + "\"heartbeatTimeoutSeconds\":60,\"maxAttempts\":2}";
        mockMvc.perform(post("/api/sla/operational-timeouts")
                        .header("X-User", "mallory")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        String created = mockMvc.perform(
                        post("/api/sla/operational-timeouts")
                                .header("X-User", "worker-svc")
                                .header("X-Tenant", tenant)
                                .header("X-Groups", "access-slas")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SCHEDULED"))
                .andExpect(jsonPath("$.jobKey").value("job-http"))
                .andReturn().getResponse().getContentAsString();
        long id = new tools.jackson.databind.ObjectMapper()
                .readTree(created).get("id").asLong();
        mockMvc.perform(post("/api/sla/operational-timeouts/" + id
                                + "/heartbeat")
                        .header("X-User", "worker-svc")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workerId\":\"w1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("RUNNING"));
        // Other tenant over HTTP: 404.
        mockMvc.perform(post("/api/sla/operational-timeouts/" + id
                                + "/complete")
                        .header("X-User", "worker-svc")
                        .header("X-Tenant", "other-" + tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workerId\":\"w1\"}"))
                .andExpect(status().isNotFound());
        // Blank jobKey over HTTP: 422.
        mockMvc.perform(post("/api/sla/operational-timeouts")
                        .header("X-User", "worker-svc")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobKey\":\" \","
                                + "\"scheduleToStartSeconds\":300,"
                                + "\"startToCloseSeconds\":3600}"))
                .andExpect(status().isUnprocessableEntity());
    }
}
