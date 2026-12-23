package com.example.spike.sla.phase1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import com.example.spike.audit.application.UnifiedAuditService;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.operationaltimeout.api.OperationalTimeoutViews;
import com.example.spike.sla.operationaltimeout.application.OperationalTimeoutService;
import com.example.spike.sla.operationaltimeout.domain.OperationalTimeoutConstants;
import com.example.spike.sla.phase1.application.SlaOverviewService;
import com.example.spike.sla.phase1.application.SlaRiskEventDetector;
import com.example.spike.sla.phase1.infrastructure.persistence.SlaRiskDedupeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;

/**
 * Dev fix round regression (2026-12-22 SLA full QA): F-08/F-09/F-11/
 * F-12, QA2-05/06/07/12/13/16, QA3-4, AG-1/AG-2/AG-3.
 * Auto-scan is off here (fake clocks); the scheduler entry point is
 * exercised directly via scanAllTenants.
 */
@SpringBootTest(properties =
        "sla.operational-timeout.scheduler-enabled=false")
class SlaFixRoundTest {

    private static final Instant T0 =
            Instant.parse("2026-12-22T10:00:00Z");

    @Autowired
    private OperationalTimeoutService timeouts;
    @Autowired
    private SlaOverviewService overviewService;
    @Autowired
    private SlaInstanceRepository instanceRepository;
    @Autowired
    private SlaAuditRepository auditRepository;
    @Autowired
    private UnifiedAuditRepository unifiedAuditRepository;
    @Autowired
    private SlaRiskDedupeRepository dedupeRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;
    private String tenant;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        tenant = "fixround-" + System.nanoTime();
    }

    private OperationalTimeoutViews.RegisterRequest request(
            String jobKey, long scheduleToStart, long startToClose,
            Long heartbeat, int maxAttempts) {
        return new OperationalTimeoutViews.RegisterRequest(jobKey,
                "creditScoreService", "score", "CASE", "case-1",
                scheduleToStart, startToClose, heartbeat, maxAttempts,
                30L);
    }

    // --- F-08 / QA2-05: deadlines + worker ownership ---------------

    @Test
    void lateHeartbeatTimesOutInsteadOfResurrecting() {
        var job = timeouts.register(tenant, "svc",
                request("late-start", 60, 3600, 60L, 1), T0);
        SlaException e = assertThrows(SlaException.class, () ->
                timeouts.heartbeat(tenant, "svc", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                "w1", null), T0.plusSeconds(3600)));
        assertEquals(409, e.getStatus());
        var after = timeouts.get(tenant, job.id());
        assertEquals(OperationalTimeoutConstants.STATE_DEAD_LETTER,
                after.state());
        assertEquals(OperationalTimeoutConstants
                .REASON_SCHEDULE_TO_START, after.lastErrorReason());
    }

    @Test
    void completeAndHeartbeatAfterDeadlineAreRejected() {
        var job = timeouts.register(tenant, "svc",
                request("late-complete", 300, 600, 60L, 2), T0);
        timeouts.heartbeat(tenant, "svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(10));
        // Heartbeat deadline was T0+70; a beat at T0+120 is late.
        assertEquals(409, assertThrows(SlaException.class, () ->
                timeouts.heartbeat(tenant, "svc", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                "w1", null), T0.plusSeconds(120)))
                .getStatus());
        assertEquals(OperationalTimeoutConstants.STATE_RETRY_WAIT,
                timeouts.get(tenant, job.id()).state());

        var job2 = timeouts.register(tenant, "svc",
                request("late-close", 300, 600, null, 1), T0);
        timeouts.heartbeat(tenant, "svc", job2.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(10));
        // Close deadline T0+610; completing at T0+700 must not win.
        assertEquals(409, assertThrows(SlaException.class, () ->
                timeouts.complete(tenant, "svc", job2.id(),
                        new OperationalTimeoutViews.CompleteRequest(
                                "w1", null), T0.plusSeconds(700)))
                .getStatus());
        assertEquals(OperationalTimeoutConstants.STATE_DEAD_LETTER,
                timeouts.get(tenant, job2.id()).state());
    }

    @Test
    void workerIdIsMandatoryAndFailBeforeStartIsBlocked() {
        var job = timeouts.register(tenant, "svc",
                request("ownership", 300, 3600, 60L, 2), T0);
        // Fail before start: blocked even with a workerId.
        assertEquals(409, assertThrows(SlaException.class, () ->
                timeouts.fail(tenant, "svc", job.id(),
                        new OperationalTimeoutViews.FailRequest(
                                "stranger", false, "x", null),
                        T0.plusSeconds(5))).getStatus());
        // Start without workerId: 422.
        assertEquals(422, assertThrows(SlaException.class, () ->
                timeouts.heartbeat(tenant, "svc", job.id(),
                        new OperationalTimeoutViews.HeartbeatRequest(
                                null, null), T0.plusSeconds(5)))
                .getStatus());
        timeouts.heartbeat(tenant, "svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(10));
        // Omitting workerId no longer bypasses ownership.
        assertEquals(422, assertThrows(SlaException.class, () ->
                timeouts.complete(tenant, "svc", job.id(),
                        new OperationalTimeoutViews.CompleteRequest(
                                null, null), T0.plusSeconds(20)))
                .getStatus());
        assertEquals(422, assertThrows(SlaException.class, () ->
                timeouts.fail(tenant, "svc", job.id(),
                        new OperationalTimeoutViews.FailRequest(
                                " ", false, "x", null),
                        T0.plusSeconds(20))).getStatus());
        // Another worker: 409.
        assertEquals(409, assertThrows(SlaException.class, () ->
                timeouts.complete(tenant, "svc", job.id(),
                        new OperationalTimeoutViews.CompleteRequest(
                                "w2", null), T0.plusSeconds(20)))
                .getStatus());
        assertEquals(OperationalTimeoutConstants.STATE_RUNNING,
                timeouts.get(tenant, job.id()).state());
    }

    // --- QA2-06/07: concurrency + bounds ---------------------------

    @Test
    void concurrentRegisterAndScanNever500AndTransitionOnce()
            throws Exception {
        var pool = Executors.newFixedThreadPool(10);
        try {
            List<Callable<Long>> registers = java.util.stream
                    .IntStream.range(0, 10)
                    .mapToObj(i -> (Callable<Long>) () -> timeouts
                            .register(tenant, "svc",
                                    request("race-job", 60, 600, null,
                                            1), T0).id())
                    .toList();
            var ids = pool.invokeAll(registers).stream()
                    .map(f -> {
                        try {
                            return f.get();
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    }).distinct().toList();
            assertEquals(1, ids.size());

            List<Callable<Integer>> scans = java.util.stream
                    .IntStream.range(0, 10)
                    .mapToObj(i -> (Callable<Integer>) () -> timeouts
                            .scan(tenant, "svc", T0.plusSeconds(3600))
                            .transitions().size())
                    .toList();
            int totalTransitions = pool.invokeAll(scans).stream()
                    .mapToInt(f -> {
                        try {
                            return f.get();
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    }).sum();
            assertEquals(1, totalTransitions);
            assertEquals(OperationalTimeoutConstants
                            .STATE_DEAD_LETTER,
                    timeouts.get(tenant, ids.get(0)).state());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void boundsAndFractionalInputAre422Not500() throws Exception {
        assertEquals(422, assertThrows(SlaException.class, () ->
                timeouts.register(tenant, "svc",
                        new OperationalTimeoutViews.RegisterRequest(
                                "long-service", "s".repeat(200), "op",
                                "CASE", "c1", 60L, 600L, null, 1, 30L),
                        T0)).getStatus());
        assertEquals(422, assertThrows(SlaException.class, () ->
                timeouts.register(tenant, "svc",
                        new OperationalTimeoutViews.RegisterRequest(
                                "long-scope", "svc", "op",
                                "x".repeat(100), "c1", 60L, 600L, null,
                                1, 30L), T0)).getStatus());

        // Fractional seconds over HTTP: 422, never truncated to 1.
        mockMvc.perform(post("/api/sla/operational-timeouts")
                        .header("X-User", "svc")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobKey\":\"frac\","
                                + "\"scheduleToStartSeconds\":1.5,"
                                + "\"startToCloseSeconds\":600}"))
                .andExpect(status().isUnprocessableEntity());
        // Fractional template interval: 422.
        mockMvc.perform(post("/api/sla/escalation-templates/expand")
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"intervalValue\":1.5}"))
                .andExpect(status().isUnprocessableEntity());
    }

    // --- F-09 + AG-1: promote event/audit, auto-scan, listener -----

    @Test
    void scanPromotionAndDeadLetterAreAuditedAndAutoScanWorks() {
        var job = timeouts.register(tenant, "svc",
                request("promote-me", 60, 600, null, 2), T0);
        timeouts.heartbeat(tenant, "svc", job.id(),
                new OperationalTimeoutViews.HeartbeatRequest("w1", null),
                T0.plusSeconds(5));
        timeouts.fail(tenant, "svc", job.id(),
                new OperationalTimeoutViews.FailRequest("w1", true,
                        "boom", null), T0.plusSeconds(10));
        assertEquals(OperationalTimeoutConstants.STATE_RETRY_WAIT,
                timeouts.get(tenant, job.id()).state());

        // Scheduler entry point promotes the due retry (backoff 30s).
        int transitions = timeouts.scanAllTenants(T0.plusSeconds(100));
        assertTrue(transitions >= 1);
        var promoted = timeouts.get(tenant, job.id());
        assertEquals(OperationalTimeoutConstants.STATE_SCHEDULED,
                promoted.state());
        assertEquals(2, promoted.attempt());
        assertTrue(auditActions(tenant).contains(
                OperationalTimeoutConstants.AUDIT_RETRY_PROMOTED));

        // Exhaust attempts -> dead letter + listener notification.
        timeouts.scan(tenant, "svc", T0.plusSeconds(1000));
        assertEquals(OperationalTimeoutConstants.STATE_DEAD_LETTER,
                timeouts.get(tenant, job.id()).state());
        List<String> actions = auditActions(tenant);
        assertTrue(actions.contains(
                OperationalTimeoutConstants.AUDIT_DEAD_LETTER));
        assertTrue(actions.contains(
                OperationalTimeoutConstants
                        .AUDIT_DEAD_LETTER_NOTIFIED));
    }

    private List<String> auditActions(String tenantId) {
        return unifiedAuditRepository.findAll().stream()
                .filter(e -> tenantId.equals(e.getTenantId()))
                .map(e -> e.getAction()).toList();
    }

    // --- F-11: business percentile suspend -------------------------

    @Test
    void businessPercentileSubtractsBusinessSuspendTimeOnly()
            throws Exception {
        ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
        // Created Fri 15:00, suspended Fri 16:00 -> Mon 09:00,
        // completed Mon 10:00 (standard Mon-Fri 08:00-17:00).
        // Business worked: Fri 15-16 + Mon 09-10 = 120 minutes.
        // Wall-clock suspend is ~65h; subtracting it gave 0 (F-11).
        Instant created = ZonedDateTime.of(2026, 12, 18, 15, 0, 0, 0,
                zone).toInstant();
        Instant suspendedAt = ZonedDateTime.of(2026, 12, 18, 16, 0, 0,
                0, zone).toInstant();
        Instant resumedAt = ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0,
                zone).toInstant();
        Instant completedAt = ZonedDateTime.of(2026, 12, 21, 10, 0, 0,
                0, zone).toInstant();
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId(tenant);
        instance.setDefinitionKey("loanApplicationSLA");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot(
                "{\"key\":\"loanApplicationSLA\","
                        + "\"businessCalendarType\":\"working_week\","
                        + "\"businessCalendarValue\":\"standard\","
                        + "\"timezone\":\"Asia/Ho_Chi_Minh\"}");
        instance.setScopeType(ScopeTypes.CASE);
        instance.setScopeId("case-f11");
        instance.setState(InstanceStates.COMPLETED);
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(created);
        instance.setCompletionActual(completedAt);
        instance.setSuspendCount(1);
        instance.setSuspendedTotalSeconds(
                java.time.Duration.between(suspendedAt, resumedAt)
                        .getSeconds());
        instance = instanceRepository.save(instance);
        auditAt(tenant, instance.getId(), AuditEventTypes.SUSPENDED,
                suspendedAt);
        auditAt(tenant, instance.getId(), AuditEventTypes.RESUMED,
                resumedAt);

        var overview = overviewService.overview(tenant, 4, completedAt);
        assertEquals(1, overview.completionDuration()
                .businessSampleCount());
        assertEquals(Long.valueOf(120), overview.completionDuration()
                .businessP50Minutes());
    }

    private void auditAt(String tenantId, long instanceId, String type,
                         Instant at) throws Exception {
        SlaAuditEntity event = new SlaAuditEntity(tenantId, instanceId,
                type, "tester", null);
        Field createdAt = SlaAuditEntity.class
                .getDeclaredField("createdAt");
        createdAt.setAccessible(true);
        createdAt.set(event, at);
        auditRepository.save(event);
    }

    // --- F-12: durable risk dedupe ---------------------------------

    @Test
    void riskDedupeSurvivesDetectorRestart() {
        Instant now = Instant.now();
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId(tenant);
        instance.setDefinitionKey("loanApplicationSLA");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot("{}");
        instance.setScopeType(ScopeTypes.TASK);
        instance.setScopeId("task-risk");
        instance.setState(InstanceStates.ACTIVE);
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(now.minus(1, ChronoUnit.HOURS));
        instance.setCompletionDue(now.plus(30, ChronoUnit.MINUTES));
        instance = instanceRepository.save(instance);

        ApplicationEventPublisher publisher =
                mock(ApplicationEventPublisher.class);
        UnifiedAuditService audit = mock(UnifiedAuditService.class);
        var first = new SlaRiskEventDetector(publisher, audit,
                dedupeRepository, transactionManager)
                .detect(tenant, List.of(instance), 4, now);
        assertEquals(1, first.eventsPublished());
        // A fresh detector (process restart) must not re-publish:
        // the slot is in the DB, not in memory.
        var afterRestart = new SlaRiskEventDetector(publisher, audit,
                dedupeRepository, transactionManager)
                .detect(tenant, List.of(instance), 4, now);
        assertEquals(0, afterRestart.eventsPublished());
        assertEquals(1, afterRestart.eventsDeduped());
    }

    // --- QA2-12/16: duplicate stepId + PUT upsert ------------------

    @Test
    void duplicateStepIdRejectedAndPutIsUpdateOnly() throws Exception {
        String definition = "{\"key\":\"fixSla\",\"name\":\"Fix SLA\","
                + "\"slaType\":\"completion\","
                + "\"businessCalendarType\":\"24_7\","
                + "\"completionDueDateValue\":\"4\","
                + "\"completionDueDateTimeUnit\":\"hour\","
                + "\"initializationDefinitions\":[],"
                + "\"assignmentDefinitions\":[],"
                + "\"escalationDefinitions\":["
                + "{\"stepId\":\"esc-r1\","
                + "\"escalationType\":\"completion\","
                + "\"escalationRelativeType\":\"after\","
                + "\"escalationTimeValue\":\"1\","
                + "\"escalationTimeUnit\":\"hour\","
                + "\"action\":\"priority\",\"actionConfig\":"
                + "{\"priorityPayload\":{\"value\":70}}},"
                + "{\"stepId\":\"esc-r1\","
                + "\"escalationType\":\"completion\","
                + "\"escalationRelativeType\":\"after\","
                + "\"escalationTimeValue\":\"2\","
                + "\"escalationTimeUnit\":\"hour\","
                + "\"action\":\"priority\",\"actionConfig\":"
                + "{\"priorityPayload\":{\"value\":80}}}],"
                + "\"completionDefinitions\":[]}";
        mockMvc.perform(post("/api/sla/definitions/fixSla/validate")
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(definition))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath(
                        "$.validations[?(@.problemId=='duplicateStepId')]")
                        .isNotEmpty());
        // Create is rejected too (validate == deployable).
        mockMvc.perform(post("/api/sla/definitions")
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(definition))
                .andExpect(status().isBadRequest());

        String clean = definition.replace(
                "\"stepId\":\"esc-r1\",\"escalationType\":\"completion\","
                        + "\"escalationRelativeType\":\"after\","
                        + "\"escalationTimeValue\":\"2\"",
                "\"stepId\":\"esc-r2\",\"escalationType\":\"completion\","
                        + "\"escalationRelativeType\":\"after\","
                        + "\"escalationTimeValue\":\"2\"");
        mockMvc.perform(post("/api/sla/definitions")
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clean))
                .andExpect(status().isOk());

        // PUT from another tenant: 404, no silent upsert there.
        String otherTenant = tenant + "-other";
        mockMvc.perform(put("/api/sla/definitions/fixSla")
                        .header("X-User", "olivia")
                        .header("X-Tenant", otherTenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clean))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/sla/definitions/fixSla")
                        .header("X-User", "olivia")
                        .header("X-Tenant", otherTenant)
                        .header("X-Groups", "access-slas"))
                .andExpect(status().isNotFound());
        // Body key disagreeing with path: 422.
        mockMvc.perform(put("/api/sla/definitions/fixSla")
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clean.replace("\"key\":\"fixSla\"",
                                "\"key\":\"otherSla\"")))
                .andExpect(status().isUnprocessableEntity());
        // Legit update in the owning tenant still works.
        mockMvc.perform(put("/api/sla/definitions/fixSla")
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clean))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("fixSla"));
    }

    // --- QA2-13 / QA3-4: work-next typing + instances urgency ------

    @Test
    void workNextStrictTypesAndInstancesAcceptUrgencySort()
            throws Exception {
        mockMvc.perform(post("/api/work/tasks/next")
                        .header("X-User", "officer1")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claim\":\"false\"}"))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(post("/api/work/tasks/next")
                        .header("X-User", "officer1")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"queue\":12345}"))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(post("/api/work/tasks/next")
                        .header("X-User", "officer1")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claim\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reason")
                        .value("NO_ELIGIBLE_WORK"));

        // Shared sort state: instances must not 400 on urgency.
        mockMvc.perform(get("/api/work/instances")
                        .param("sort", "urgency")
                        .header("X-User", "officer1")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
        mockMvc.perform(get("/api/work/instances")
                        .param("sort", "urgency").param("filter", "all")
                        .header("X-User", "officer1")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isOk());
    }
}
