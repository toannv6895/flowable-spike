package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.org.api.OrgModels;
import com.example.spike.org.application.OrgDirectoryService;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.application.MlClockService;
import com.example.spike.sla.multilevel.application.MlEscalationScheduler;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regressions for the QA1/QA2/architect multilevel fix
 * round (2026-12-22). Each test names the finding it pins. Instants
 * are UTC; Asia/Ho_Chi_Minh is UTC+7, Mon 2026-12-14T01:00Z = 08:00
 * local, standard preset Mon-Fri 08:00-17:00.
 */
@SpringBootTest
class SlaMultilevelRegressionTest {

    private static final String BASE = "/api/sla/multilevel";
    private static final String MON_08 = "2026-12-14T01:00:00Z";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private MlClockService clockService;
    @Autowired
    private MlEscalationScheduler scheduler;
    @Autowired
    private OrgDirectoryService orgDirectory;
    @Autowired
    private UnifiedAuditRepository unifiedAudit;

    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private JsonNode call(String tenant, String user, String method, String path,
                          String body, int expectedStatus) throws Exception {
        var request = "GET".equals(method) ? get(path) : post(path);
        request.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", "access-slas");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        String response = mockMvc.perform(request)
                .andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
        return response.isBlank() ? null : mapper.readTree(response);
    }

    private String clockBody(String subject, String level, String scope,
                             long deadlineMinutes, String occurredAt) {
        return """
                {"subjectId":"%s","level":"%s","scopeKey":"%s","deadlineMinutes":%d,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "recipient":"lead","occurredAt":"%s"}
                """.formatted(subject, level, scope, deadlineMinutes, occurredAt);
    }

    private JsonNode create(String tenant, String body) throws Exception {
        return call(tenant, "alice", "POST", BASE + "/clocks", body, 200);
    }

    private void orgUser(String tenant, String userId) {
        orgDirectory.createUser(tenant, new OrgModels.UserRequest(
                userId, userId, userId + "@example.com", null, null, null,
                List.of(), null, true, null, null));
    }

    /** QA1 F-01: a new reminder window re-notifies, never re-boosts. */
    @Test
    void urgencyBoostAppliesOncePerMilestoneAcrossWindows() throws Exception {
        String tenant = "mlr-boost";
        JsonNode clock = create(tenant, clockBody("case-1", "CASE", "case", 60, MON_08));
        long id = clock.get("id").asLong();
        JsonNode first = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"2026-12-14T02:30:00Z\",\"recipients\":[\"lead\"]}", 200);
        assertThat(first.get("urgency").asInt()).isEqualTo(30);
        JsonNode secondWindow = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"2026-12-14T03:30:00Z\",\"recipients\":[\"lead\"]}", 200);
        assertThat(secondWindow.get("notificationsCreated").asInt()).isEqualTo(1);
        assertThat(secondWindow.get("urgency").asInt()).isEqualTo(30);
    }

    /** QA1 F-02 + QA2-11: parallel union, propagated pause counted once. */
    @Test
    void reportUnionParallelPauseAndPropagatedPauseOnce() throws Exception {
        String tenant = "mlr-union";
        JsonNode caseClock = create(tenant, clockBody("case-2", "CASE", "case", 540, MON_08));
        JsonNode stageA = create(tenant, clockBody("case-2", "STAGE", "a", 540, MON_08));
        JsonNode stageB = create(tenant, clockBody("case-2", "STAGE", "b", 540, MON_08));
        // Pause only stage A 08:00-09:00 local; both stages run to 10:00.
        call(tenant, "alice", "POST", BASE + "/clocks/" + stageA.get("id").asLong()
                        + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"docs\","
                        + "\"occurredAt\":\"" + MON_08 + "\"}", 200);
        call(tenant, "alice", "POST", BASE + "/clocks/" + stageA.get("id").asLong()
                        + "/resume",
                "{\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        for (JsonNode stage : new JsonNode[]{stageA, stageB}) {
            call(tenant, "alice", "POST", BASE + "/clocks/" + stage.get("id").asLong()
                            + "/close",
                    "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 200);
        }
        JsonNode report = call(tenant, "alice", "GET",
                BASE + "/report?subjectId=case-2&at=2026-12-14T03:00:00Z", null, 200);
        JsonNode stageReport = null;
        for (JsonNode level : report.get("levels")) {
            if ("STAGE".equals(level.get("level").asString())) {
                stageReport = level;
            }
        }
        // Stage B accumulated the whole 2h union; A's pause must not
        // be subtracted from B.
        assertThat(stageReport.get("unionBusinessSeconds").asLong()).isEqualTo(7200L);

        // CASE pause propagates to stages: counted once by reason.
        String tenant2 = "mlr-propagate";
        JsonNode parent = create(tenant2, clockBody("case-3", "CASE", "case", 540, MON_08));
        create(tenant2, clockBody("case-3", "STAGE", "a", 540, MON_08));
        call(tenant2, "alice", "POST", BASE + "/clocks/" + parent.get("id").asLong()
                        + "/pause",
                "{\"reasonCode\":\"WAITING_THIRD_PARTY\",\"note\":\"vendor\","
                        + "\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        call(tenant2, "alice", "POST", BASE + "/clocks/" + parent.get("id").asLong()
                        + "/resume",
                "{\"occurredAt\":\"2026-12-14T04:00:00Z\"}", 200);
        JsonNode report2 = call(tenant2, "alice", "GET",
                BASE + "/report?subjectId=case-3&at=2026-12-14T04:00:00Z", null, 200);
        assertThat(report2.get("pauseBusinessMinutesByReason")
                .get("WAITING_THIRD_PARTY").asLong()).isEqualTo(120L);
        assertThat(caseClock.get("id").asLong()).isPositive();
    }

    /** QA1 F-03/F-04 + QA2-11: reopenRate<=1, PAUSED not breached,
     *  CANCELLED is not on-time. */
    @Test
    void reopenRatePausedBreachedAndCancelledOnTime() throws Exception {
        String tenant = "mlr-rates";
        for (int i = 0; i < 2; i++) {
            JsonNode clock = create(tenant,
                    clockBody("case-r" + i, "CASE", "case", 540, MON_08));
            long id = clock.get("id").asLong();
            call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/close",
                    "{\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
            call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/reopen",
                    "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 200);
        }
        JsonNode closed = create(tenant, clockBody("case-r2", "CASE", "case", 540, MON_08));
        call(tenant, "alice", "POST",
                BASE + "/clocks/" + closed.get("id").asLong() + "/close",
                "{\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        JsonNode report = call(tenant, "alice", "GET",
                BASE + "/report?at=2026-12-14T04:00:00Z", null, 200);
        assertThat(report.get("reopenRate").asDouble())
                .isEqualTo(2.0 / 3.0);

        String tenant2 = "mlr-paused";
        JsonNode paused = create(tenant2, clockBody("case-p", "CASE", "case", 60, MON_08));
        long pausedId = paused.get("id").asLong();
        call(tenant2, "alice", "POST", BASE + "/clocks/" + pausedId + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"docs\","
                        + "\"occurredAt\":\"2026-12-14T01:30:00Z\"}", 200);
        JsonNode view = call(tenant2, "alice", "GET",
                BASE + "/clocks/" + pausedId + "?at=2026-12-14T03:00:00Z", null, 200);
        assertThat(view.get("breached").asBoolean()).isFalse();
        JsonNode pausedReport = call(tenant2, "alice", "GET",
                BASE + "/report?subjectId=case-p&at=2026-12-14T03:00:00Z", null, 200);
        assertThat(pausedReport.get("breachCredit").size()).isZero();
        assertThat(pausedReport.get("levels").get(0)
                .get("breachedRuns").asInt()).isZero();

        String tenant3 = "mlr-cancelled";
        JsonNode cancelled = create(tenant3,
                clockBody("case-c", "CASE", "case", 540, MON_08));
        call(tenant3, "alice", "POST",
                BASE + "/clocks/" + cancelled.get("id").asLong() + "/close",
                "{\"outcome\":\"CANCELLED\",\"occurredAt\":\"2026-12-14T02:00:00Z\"}",
                200);
        JsonNode cancelReport = call(tenant3, "alice", "GET",
                BASE + "/report?subjectId=case-c&at=2026-12-14T03:00:00Z", null, 200);
        assertThat(cancelReport.get("caseOnTimeRate").isNull()).isTrue();
    }

    /** QA1 F-05/QA2-04: approve override on a closed clock is 409. */
    @Test
    void approveOverrideOnClosedClockConflicts() throws Exception {
        String tenant = "mlr-override-closed";
        JsonNode clock = create(tenant, clockBody("case-4", "CASE", "case", 540, MON_08));
        long id = clock.get("id").asLong();
        JsonNode override = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/overrides",
                "{\"extensionBusinessMinutes\":100000,\"reason\":\"x\","
                        + "\"occurredAt\":\"" + MON_08 + "\"}", 422);
        assertThat(override.get("errorCode").asString()).isNotBlank();
        JsonNode pending = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/overrides",
                "{\"extensionBusinessMinutes\":60,\"reason\":\"complex\","
                        + "\"expectedVersion\":"
                        + clock.get("version").asLong()
                        + ",\"occurredAt\":\"" + MON_08 + "\"}", 200);
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        call(tenant, "bob", "POST",
                BASE + "/overrides/" + pending.get("id").asLong() + "/approve",
                "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 409);
        JsonNode after = call(tenant, "alice", "GET", BASE + "/clocks/" + id, null, 200);
        assertThat(after.get("deadlineAt").asString())
                .isEqualTo(clock.get("deadlineAt").asString());
    }

    /** QA1 F-06: recalc-preview with unchanged calendar equals the
     *  current deadline after pause + approved override. */
    @Test
    void recalcPreviewIncludesPauseOverrideAndCarriedAge() throws Exception {
        String tenant = "mlr-recalc";
        JsonNode clock = create(tenant, clockBody("case-5", "CASE", "case", 540, MON_08));
        long id = clock.get("id").asLong();
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"docs\","
                        + "\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        JsonNode resumed = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/resume",
                "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 200);
        JsonNode pending = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/overrides",
                "{\"extensionBusinessMinutes\":60,\"reason\":\"complex\","
                        + "\"expectedVersion\":"
                        + resumed.get("version").asLong()
                        + ",\"occurredAt\":\"2026-12-14T03:30:00Z\"}", 200);
        call(tenant, "bob", "POST",
                BASE + "/overrides/" + pending.get("id").asLong() + "/approve",
                "{\"expectedVersion\":" + resumed.get("version").asLong()
                        + ",\"occurredAt\":\"2026-12-14T04:00:00Z\"}", 200);
        JsonNode current = call(tenant, "alice", "GET", BASE + "/clocks/" + id, null, 200);
        assertThat(current.get("deadlineAt").asString())
                .isNotEqualTo(resumed.get("deadlineAt").asString());
        JsonNode preview = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/recalc-preview", "{}", 200);
        assertThat(preview.get("previewDeadlineAt").asString())
                .isEqualTo(current.get("deadlineAt").asString());
    }

    /** R-1 (residual F-06): reopen with carried age (9000s) beyond
     *  the budget (3600s), then pause 1h. Resume shifts the stored
     *  deadline by the pause, so the unchanged-calendar preview must
     *  shift by the same hour instead of clamping to segment start. */
    @Test
    void recalcPreviewCarriedBeyondBudgetKeepsPauseShift() throws Exception {
        String tenant = "mlr-recalc-carried";
        // Mon 08:00 local, 60m budget; close 10:30 local (breached).
        JsonNode clock = create(tenant, clockBody("case-5b", "CASE", "case", 60, MON_08));
        long id = clock.get("id").asLong();
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-14T03:30:00Z\"}", 200);
        // Reopen Tue 08:00 local: carried 9000s > budget 3600s, so the
        // deadline sits at the reopen instant.
        JsonNode reopened = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/reopen",
                "{\"occurredAt\":\"2026-12-15T01:00:00Z\"}", 200);
        assertThat(reopened.get("carriedBusinessSeconds").asLong())
                .isEqualTo(9000L);
        assertThat(reopened.get("deadlineAt").asString())
                .isEqualTo("2026-12-15T01:00:00Z");
        // Pause Tue 09:00-10:00 local: deadline shifts +1h business.
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"docs\","
                        + "\"occurredAt\":\"2026-12-15T02:00:00Z\"}", 200);
        JsonNode resumed = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/resume",
                "{\"occurredAt\":\"2026-12-15T03:00:00Z\"}", 200);
        assertThat(resumed.get("deadlineAt").asString())
                .isEqualTo("2026-12-15T02:00:00Z");
        JsonNode preview = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/recalc-preview", "{}", 200);
        assertThat(preview.get("previewDeadlineAt").asString())
                .isEqualTo(resumed.get("deadlineAt").asString());
    }

    /** QA2-02: ghost approver, split pauses, pause before start. */
    @Test
    void longPauseApproverMustBeRealAndCumulative() throws Exception {
        String tenant = "mlr-approver";
        orgUser(tenant, "boss");
        JsonNode clock = create(tenant, clockBody("case-6", "CASE", "case", 5400, MON_08));
        long id = clock.get("id").asLong();
        // Pause before the clock start is rejected.
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"x\","
                        + "\"occurredAt\":\"2026-12-13T01:00:00Z\"}", 422);
        // Ghost approver for a planned long pause is rejected.
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"x\","
                        + "\"plannedBusinessMinutes\":2000,"
                        + "\"approverId\":\"ghost-approver-nonexistent\","
                        + "\"occurredAt\":\"" + MON_08 + "\"}", 422);
        // Real approver works; the approver cannot also resume it
        // (resumer must not be the approver), a third person can.
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"x\","
                        + "\"plannedBusinessMinutes\":2000,\"approverId\":\"boss\","
                        + "\"occurredAt\":\"" + MON_08 + "\"}", 200);
        call(tenant, "boss", "POST", BASE + "/clocks/" + id + "/resume",
                "{\"occurredAt\":\"2026-12-17T01:00:00Z\"}", 403);
        call(tenant, "carol", "POST", BASE + "/clocks/" + id + "/resume",
                "{\"occurredAt\":\"2026-12-17T01:00:00Z\"}", 200);

        // Split pauses: 3 x 23 business hours without approver. The
        // cumulative total crosses 24h at the second resume.
        String tenant2 = "mlr-split";
        orgUser(tenant2, "boss");
        JsonNode split = create(tenant2, clockBody("case-7", "CASE", "case", 54000, MON_08));
        long splitId = split.get("id").asLong();
        // Pause Mon 08:00 -> Wed 13:00 local = 23 business hours.
        call(tenant2, "alice", "POST", BASE + "/clocks/" + splitId + "/pause",
                "{\"reasonCode\":\"WAITING_THIRD_PARTY\",\"note\":\"x\","
                        + "\"occurredAt\":\"" + MON_08 + "\"}", 200);
        call(tenant2, "alice", "POST", BASE + "/clocks/" + splitId + "/resume",
                "{\"occurredAt\":\"2026-12-16T06:00:00Z\"}", 200);
        call(tenant2, "alice", "POST", BASE + "/clocks/" + splitId + "/pause",
                "{\"reasonCode\":\"WAITING_THIRD_PARTY\",\"note\":\"x\","
                        + "\"occurredAt\":\"2026-12-16T06:00:00Z\"}", 200);
        // Second 23h pause: cumulative 46h crosses the threshold, so
        // resuming without a real approver is rejected...
        call(tenant2, "alice", "POST", BASE + "/clocks/" + splitId + "/resume",
                "{\"occurredAt\":\"2026-12-21T02:00:00Z\"}", 422);
        // ...and with approver boss + a different resumer it succeeds.
        call(tenant2, "carol", "POST", BASE + "/clocks/" + splitId + "/resume",
                "{\"approverId\":\"boss\","
                        + "\"occurredAt\":\"2026-12-21T02:00:00Z\"}", 200);
    }

    /** QA2-03: close backdating floors; close after deadline breached. */
    @Test
    void closeBackdateBlockedAndLateCloseStaysBreached() throws Exception {
        String tenant = "mlr-backdate";
        JsonNode clock = create(tenant, clockBody("case-8", "CASE", "case", 60, MON_08));
        long id = clock.get("id").asLong();
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-13T01:00:00Z\"}", 422);
        // Escalation event at 09:30 local floors any later close.
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"2026-12-14T02:30:00Z\",\"recipients\":[\"lead\"]}", 200);
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-14T01:30:00Z\"}", 422);
        JsonNode closed = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 200);
        assertThat(closed.get("breached").asBoolean()).isTrue();
        // Reopen before the close instant is rejected; age carries.
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/reopen",
                "{\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 422);
        JsonNode reopened = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/reopen",
                "{\"occurredAt\":\"2026-12-15T01:00:00Z\"}", 200);
        assertThat(reopened.get("carriedBusinessSeconds").asLong())
                .isEqualTo(7200L);
    }

    /** QA2-08: regulator milestone, notification and breached flag,
     *  including while paused. */
    @Test
    void regulatorEscalatesAndBreachesEvenWhilePaused() throws Exception {
        String tenant = "mlr-regulator";
        JsonNode clock = create(tenant, """
                {"subjectId":"case-9","level":"CASE","scopeKey":"case",
                 "deadlineMinutes":600,"regulatorDeadlineMinutes":120,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "recipient":"lead","occurredAt":"%s"}
                """.formatted(MON_08));
        long id = clock.get("id").asLong();
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"docs\","
                        + "\"occurredAt\":\"2026-12-14T01:30:00Z\"}", 200);
        JsonNode evaluated = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"2026-12-14T04:00:00Z\",\"recipients\":[\"lead\"]}", 200);
        assertThat(evaluated.get("milestonesCrossed").toString())
                .contains("REGULATOR");
        assertThat(evaluated.get("notificationsCreated").asInt()).isEqualTo(1);
        JsonNode view = call(tenant, "alice", "GET",
                BASE + "/clocks/" + id + "?at=2026-12-14T04:00:00Z", null, 200);
        assertThat(view.get("regulatorBreached").asBoolean()).isTrue();
        assertThat(view.get("breached").asBoolean()).isFalse();
        JsonNode report = call(tenant, "alice", "GET",
                BASE + "/report?subjectId=case-9&at=2026-12-14T04:00:00Z", null, 200);
        assertThat(report.get("levels").get(0)
                .get("regulatorBreachedRuns").asInt()).isEqualTo(1);
    }

    /** QA2-09: future evaluate, window floor, recipient cap/dedupe. */
    @Test
    void evaluateFutureWindowAndRecipientsBounded() throws Exception {
        String tenant = "mlr-evaluate";
        JsonNode clock = create(tenant, clockBody("case-10", "CASE", "case", 60, MON_08));
        long id = clock.get("id").asLong();
        // Future evaluate is rejected; compute relative to now so
        // the case cannot expire as wall-clock passes a fixed date.
        String future = java.time.Instant.now()
                .plus(2, java.time.temporal.ChronoUnit.DAYS).toString();
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"" + future + "\"}", 422);
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"2026-12-14T02:30:00Z\",\"windowMinutes\":1}", 422);
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"2026-12-14T02:30:00Z\","
                        + "\"recipients\":[\"dup\",\"dup\",\"\",\"  \"]}", 422);
        StringBuilder many = new StringBuilder(
                "{\"at\":\"2026-12-14T02:30:00Z\",\"recipients\":[");
        for (int i = 0; i < 21; i++) {
            many.append(i == 0 ? "" : ",").append("\"r").append(i).append("\"");
        }
        many.append("]}");
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/evaluate",
                many.toString(), 422);
        JsonNode deduped = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/evaluate",
                "{\"at\":\"2026-12-14T02:30:00Z\","
                        + "\"recipients\":[\"dup\",\"dup\"]}", 200);
        assertThat(deduped.get("notificationsCreated").asInt()).isEqualTo(1);
    }

    /** QA2-07/QA2-14: bounds are 422, never 500 or silent truncation. */
    @Test
    void inputBoundsAre422() throws Exception {
        String tenant = "mlr-bounds";
        String longText = "x".repeat(300);
        call(tenant, "alice", "POST", BASE + "/clocks",
                clockBody(longText, "CASE", "case", 60, MON_08), 422);
        call(tenant, "alice", "POST", BASE + "/clocks",
                "{\"subjectId\":\"a\",\"level\":\"CASE\","
                        + "\"deadlineMinutes\":9223372036854775807}", 422);
        call(tenant, "alice", "POST", BASE + "/clocks",
                "{\"subjectId\":\"a\",\"level\":\"CASE\","
                        + "\"deadlineMinutes\":1000000000000}", 422);
        call(tenant, "alice", "POST", BASE + "/clocks",
                "{\"subjectId\":\"a\",\"level\":\"CASE\",\"deadlineMinutes\":1.5}",
                422);
        call(tenant, "alice", "POST", BASE + "/clocks",
                "{\"subjectId\":\"a\",\"level\":\"CASE\",\"deadlineMinutes\":60,"
                        + "\"passedIntervalMinutes\":1000000000000,"
                        + "\"passedMaxRepeats\":2}", 422);
        call(tenant, "alice", "POST", BASE + "/design-warnings",
                "{\"caseDeadlineMinutes\":540,\"caseElapsedMinutes\":-1000,"
                        + "\"stages\":[{\"key\":\"a\",\"deadlineMinutes\":60,"
                        + "\"elapsedBeforeMinutes\":-5000}]}", 422);
    }

    /** QA1 F-07/QA2-10: CSAT overwrite needs version; nudge is capped. */
    @Test
    void csatOverwriteAndNudgeCap() throws Exception {
        String tenant = "mlr-signals";
        JsonNode clock = create(tenant, clockBody("case-11", "CASE", "case", 540, MON_08));
        long id = clock.get("id").asLong();
        for (int i = 0; i < 20; i++) {
            call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/nudge",
                    "{\"kind\":\"NUDGE\",\"occurredAt\":\"2026-12-14T02:00:00Z\"}",
                    200);
        }
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/nudge",
                "{\"kind\":\"NUDGE\",\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 409);
        JsonNode closed = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 200);
        JsonNode csat = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/csat",
                "{\"score\":5,\"occurredAt\":\"2026-12-14T04:00:00Z\"}", 200);
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/csat",
                "{\"score\":1,\"occurredAt\":\"2026-12-14T05:00:00Z\"}", 409);
        long version = csat.get("version").asLong();
        JsonNode replaced = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/csat",
                "{\"score\":1,\"expectedVersion\":" + version
                        + ",\"occurredAt\":\"2026-12-14T05:00:00Z\"}", 200);
        assertThat(replaced.get("csatScore").asInt()).isEqualTo(1);
        assertThat(closed.get("nudgeCount").asInt()).isEqualTo(20);
    }

    /** QA2-01/QA1 F-10: concurrent create/pause/approve — exactly one
     *  winner, losers get a conflict, never a double effect. */
    @Test
    void concurrentCreatePauseApproveSingleWinner() throws Exception {
        String tenant = "mlr-race";
        MlRequests.CreateClock request = new MlRequests.CreateClock(
                "case-12", null, null, "CASE", "case", null, null, null, "540",
                null, null, null, "standard", "Asia/Ho_Chi_Minh", null, null,
                "lead", null, null, Instant.parse(MON_08));
        AtomicInteger created = race(() ->
                clockService.create(tenant, "alice", request));
        assertThat(created.get()).isEqualTo(1);
        long id = clockService.list(tenant, "case-12", null).get(0).id();

        AtomicInteger paused = race(() -> clockService.pause(tenant, "alice", id,
                new MlRequests.Pause("WAITING_CUSTOMER_INFO", "docs",
                        Instant.parse("2026-12-14T02:00:00Z"), null, null,
                        null, null)));
        assertThat(paused.get()).isEqualTo(1);
        assertThat(clockService.pauses(tenant, id)).hasSize(1);
        clockService.resume(tenant, "alice", id, new MlRequests.Resume(
                Instant.parse("2026-12-14T03:00:00Z"), null, null, null));

        String version = String.valueOf(
                clockService.list(tenant, "case-12", null).get(0).version());
        var override = clockService.requestOverride(tenant, "alice", id,
                new MlRequests.OverrideRequest("60", "complex", version,
                        Instant.parse("2026-12-14T03:30:00Z")));
        AtomicInteger approved = race(() -> clockService.decideOverride(
                tenant, "bob", override.id(), true,
                new MlRequests.Decide(version,
                        Instant.parse("2026-12-14T04:00:00Z"), null)));
        assertThat(approved.get()).isEqualTo(1);
    }

    private AtomicInteger race(Runnable action) throws Exception {
        int threads = 8;
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        action.run();
                        successes.incrementAndGet();
                    } catch (SlaException | DataIntegrityViolationException
                             | ObjectOptimisticLockingFailureException
                             | OptimisticLockException e) {
                        conflicts.incrementAndGet();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(successes.get() + conflicts.get()).isEqualTo(threads);
        return successes;
    }

    /** AG-1: scheduler evaluates due clocks; NOTIFY executes through
     *  the notification module and lands in unified audit. */
    @Test
    void schedulerEvaluatesAndNotifyExecutesWithUnifiedAudit() throws Exception {
        String tenant = "mlr-scheduler";
        JsonNode clock = create(tenant, """
                {"subjectId":"case-13","level":"CASE","scopeKey":"case",
                 "deadlineMinutes":60,"calendarPreset":"standard",
                 "timezone":"Asia/Ho_Chi_Minh",
                 "recipient":"lead@example.com","occurredAt":"%s"}
                """.formatted(MON_08));
        long id = clock.get("id").asLong();
        int evaluated = scheduler.scanAt(tenant,
                Instant.parse("2026-12-14T03:00:00Z"));
        assertThat(evaluated).isEqualTo(1);
        JsonNode view = call(tenant, "alice", "GET", BASE + "/clocks/" + id, null, 200);
        assertThat(view.get("urgency").asInt()).isEqualTo(30);
        boolean audited = unifiedAudit.findAll().stream()
                .anyMatch(row -> tenant.equals(row.getTenantId())
                        && row.getAction() != null
                        && row.getAction().startsWith("sla.multilevel."));
        assertThat(audited).isTrue();
        boolean notifyExecuted = unifiedAudit.findAll().stream()
                .anyMatch(row -> tenant.equals(row.getTenantId())
                        && "sla.multilevel.escalation_notify"
                                .equals(row.getAction()));
        assertThat(notifyExecuted).isTrue();
    }
}
