package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Multilevel SLA core (phase 2 + phase 3) table tests. All instants are
 * UTC; Asia/Ho_Chi_Minh is UTC+7, so 01:00Z = 08:00 local. 2026-12-14
 * is a Monday, 2026-12-18 a Friday, 2026-12-21 a Monday. The standard
 * preset works Mon-Fri 08:00-17:00 local. Each test uses its own
 * tenant so report aggregates stay isolated.
 */
@SpringBootTest
class SlaMultilevelTest {

    private static final String BASE = "/api/sla/multilevel";
    private static final String MON_08 = "2026-12-14T01:00:00Z";

    @Autowired
    private WebApplicationContext context;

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

    private JsonNode create(String tenant, String body) throws Exception {
        return call(tenant, "alice", "POST", BASE + "/clocks", body, 200);
    }

    private String clockBody(String subject, String level, String scope,
                             long deadlineMinutes, String occurredAt) {
        return """
                {"subjectId":"%s","level":"%s","scopeKey":"%s","deadlineMinutes":%d,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "recipient":"lead","occurredAt":"%s"}
                """.formatted(subject, level, scope, deadlineMinutes, occurredAt);
    }

    @Test
    void reEntryOpensNewRunAndParallelStagesDedupeNotifications() throws Exception {
        String tenant = "ml-reentry";
        JsonNode caseClock = create(tenant, """
                {"subjectId":"case-1","level":"CASE","scopeKey":"case",
                 "goalMinutes":240,"deadlineMinutes":540,
                 "passedIntervalMinutes":60,"passedMaxRepeats":2,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "recipient":"lead","occurredAt":"%s"}
                """.formatted(MON_08));
        assertThat(caseClock.get("goalAt").asString()).isEqualTo("2026-12-14T05:00:00Z");
        assertThat(caseClock.get("deadlineAt").asString()).isEqualTo("2026-12-14T10:00:00Z");
        assertThat(caseClock.get("passedDeadlineAts").size()).isEqualTo(2);
        assertThat(caseClock.get("passedDeadlineAts").get(0).asString())
                .isEqualTo("2026-12-15T02:00:00Z");

        JsonNode stageA = create(tenant, clockBody("case-1", "STAGE", "intake", 60, MON_08));
        JsonNode stageB = create(tenant, clockBody("case-1", "STAGE", "review", 60, MON_08));
        // Parallel stages dedupe per scope: intake and review are
        // different scopes, so each escalates on its own (QA2-09);
        // re-evaluating the same scope in the window dedupes.
        String evaluate = "{\"at\":\"2026-12-14T02:30:00Z\",\"recipients\":[\"lead\"]}";
        JsonNode first = call(tenant, "alice", "POST",
                BASE + "/clocks/" + stageA.get("id").asLong() + "/evaluate", evaluate, 200);
        assertThat(first.get("notificationsCreated").asInt()).isEqualTo(1);
        JsonNode second = call(tenant, "alice", "POST",
                BASE + "/clocks/" + stageB.get("id").asLong() + "/evaluate", evaluate, 200);
        assertThat(second.get("notificationsCreated").asInt()).isEqualTo(1);
        assertThat(second.get("notificationsDeduped").asInt()).isZero();
        JsonNode repeat = call(tenant, "alice", "POST",
                BASE + "/clocks/" + stageB.get("id").asLong() + "/evaluate", evaluate, 200);
        assertThat(repeat.get("notificationsCreated").asInt()).isZero();
        assertThat(repeat.get("notificationsDeduped").asInt()).isEqualTo(1);

        // Exit + re-entry opens run 2; a second active run conflicts.
        call(tenant, "alice", "POST", BASE + "/clocks/" + stageA.get("id").asLong() + "/close",
                "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 200);
        JsonNode reentered = create(tenant,
                clockBody("case-1", "STAGE", "intake", 60, "2026-12-14T04:00:00Z"));
        assertThat(reentered.get("runNumber").asInt()).isEqualTo(2);
        call(tenant, "alice", "POST", BASE + "/clocks",
                clockBody("case-1", "STAGE", "intake", 60, "2026-12-14T04:30:00Z"), 409);

        // Case escalation at deadline: GOAL+DEADLINE notify, urgency 10+10+20.
        JsonNode evaluated = call(tenant, "alice", "POST",
                BASE + "/clocks/" + caseClock.get("id").asLong() + "/evaluate",
                "{\"at\":\"2026-12-14T10:30:00Z\",\"recipients\":[\"lead\"]}", 200);
        assertThat(evaluated.get("milestonesCrossed").size()).isEqualTo(2);
        assertThat(evaluated.get("notificationsCreated").asInt()).isEqualTo(2);
        assertThat(evaluated.get("urgency").asInt()).isEqualTo(40);
        JsonNode again = call(tenant, "alice", "POST",
                BASE + "/clocks/" + caseClock.get("id").asLong() + "/evaluate",
                "{\"at\":\"2026-12-14T10:45:00Z\",\"recipients\":[\"lead\"]}", 200);
        assertThat(again.get("notificationsCreated").asInt()).isZero();
        assertThat(again.get("urgency").asInt()).isEqualTo(40);
    }

    @Test
    void childCaseAnchoringSelfParentRoot() throws Exception {
        String tenant = "ml-anchor";
        create(tenant, clockBody("root", "CASE", "case", 5400, MON_08));
        create(tenant, clockBody("parent", "CASE", "case", 5400, "2026-12-15T01:00:00Z"));
        String child = """
                {"subjectId":"%s","parentSubjectId":"parent","rootSubjectId":"root",
                 "level":"CASE","scopeKey":"case","anchor":"%s","deadlineMinutes":540,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "occurredAt":"2026-12-16T01:00:00Z"}
                """;
        JsonNode self = create(tenant, child.formatted("child-self", "SELF"));
        assertThat(self.get("startAt").asString()).isEqualTo("2026-12-16T01:00:00Z");
        assertThat(self.get("deadlineAt").asString()).isEqualTo("2026-12-16T10:00:00Z");
        JsonNode parent = create(tenant, child.formatted("child-parent", "PARENT"));
        assertThat(parent.get("startAt").asString()).isEqualTo("2026-12-15T01:00:00Z");
        assertThat(parent.get("deadlineAt").asString()).isEqualTo("2026-12-15T10:00:00Z");
        assertThat(parent.get("enteredAt").asString()).isEqualTo("2026-12-16T01:00:00Z");
        JsonNode root = create(tenant, child.formatted("child-root", "ROOT"));
        assertThat(root.get("startAt").asString()).isEqualTo(MON_08);
        assertThat(root.get("deadlineAt").asString()).isEqualTo("2026-12-14T10:00:00Z");
        // Missing anchor clock fails closed.
        call(tenant, "alice", "POST", BASE + "/clocks", """
                {"subjectId":"orphan","parentSubjectId":"nope","level":"CASE",
                 "anchor":"PARENT","deadlineMinutes":60,"occurredAt":"%s"}
                """.formatted(MON_08), 422);
    }

    @Test
    void pauseOverWeekendPropagatesToStageNotTaskAndRegulatorNeverMoves()
            throws Exception {
        String tenant = "ml-pause";
        String fri16 = "2026-12-18T09:00:00Z";
        JsonNode caseClock = create(tenant, """
                {"subjectId":"case-9","level":"CASE","scopeKey":"case",
                 "goalMinutes":240,"deadlineMinutes":540,"regulatorDeadlineMinutes":540,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "occurredAt":"%s"}
                """.formatted(fri16));
        // Fri 16:00 + 9 working hours = Mon 16:00 local.
        assertThat(caseClock.get("deadlineAt").asString()).isEqualTo("2026-12-21T09:00:00Z");
        JsonNode stage = create(tenant, clockBody("case-9", "STAGE", "intake", 540, fri16));
        JsonNode task = create(tenant, clockBody("case-9", "TASK", "verify", 540, fri16));

        long caseId = caseClock.get("id").asLong();
        call(tenant, "alice", "POST", BASE + "/clocks/" + caseId + "/pause",
                "{\"reasonCode\":\"WHATEVER\",\"note\":\"x\","
                        + "\"occurredAt\":\"2026-12-18T09:30:00Z\"}", 422);
        call(tenant, "alice", "POST", BASE + "/clocks/" + caseId + "/pause",
                "{\"reasonCode\":\"WAITING_CUSTOMER_INFO\",\"note\":\"missing docs\","
                        + "\"occurredAt\":\"2026-12-18T09:30:00Z\"}", 200);
        JsonNode stageAfter = call(tenant, "alice", "GET",
                BASE + "/clocks/" + stage.get("id").asLong(), null, 200);
        assertThat(stageAfter.get("state").asString()).isEqualTo("PAUSED");
        JsonNode taskAfter = call(tenant, "alice", "GET",
                BASE + "/clocks/" + task.get("id").asLong(), null, 200);
        assertThat(taskAfter.get("state").asString()).isEqualTo("RUNNING");
        // Propagated pause cannot be resumed directly (no reverse path).
        call(tenant, "alice", "POST",
                BASE + "/clocks/" + stage.get("id").asLong() + "/resume",
                "{\"occurredAt\":\"2026-12-21T03:00:00Z\"}", 409);

        // Resume Mon 10:00 local: business pause Fri 0.5h + Mon 2h = 2.5h.
        JsonNode resumed = call(tenant, "alice", "POST",
                BASE + "/clocks/" + caseId + "/resume",
                "{\"occurredAt\":\"2026-12-21T03:00:00Z\"}", 200);
        assertThat(resumed.get("deadlineAt").asString()).isEqualTo("2026-12-22T02:30:00Z");
        assertThat(resumed.get("regulatorDeadlineAt").asString())
                .isEqualTo("2026-12-21T09:00:00Z");
        assertThat(resumed.get("pauseBusinessSeconds").asLong()).isEqualTo(9000L);
        JsonNode stageResumed = call(tenant, "alice", "GET",
                BASE + "/clocks/" + stage.get("id").asLong(), null, 200);
        assertThat(stageResumed.get("state").asString()).isEqualTo("RUNNING");

        // Long pause needs an approver different from the actor.
        call(tenant, "alice", "POST", BASE + "/clocks/" + caseId + "/pause",
                "{\"reasonCode\":\"WAITING_THIRD_PARTY\",\"note\":\"vendor\","
                        + "\"plannedBusinessMinutes\":2000,"
                        + "\"occurredAt\":\"2026-12-21T04:00:00Z\"}", 422);
        call(tenant, "alice", "POST", BASE + "/clocks/" + caseId + "/pause",
                "{\"reasonCode\":\"WAITING_THIRD_PARTY\",\"note\":\"vendor\","
                        + "\"plannedBusinessMinutes\":2000,\"approverId\":\"alice\","
                        + "\"occurredAt\":\"2026-12-21T04:00:00Z\"}", 403);
    }

    @Test
    void overrideNeedsDifferentApproverAndVersionCheck() throws Exception {
        String tenant = "ml-override";
        JsonNode clock = create(tenant, clockBody("case-2", "CASE", "case", 540, MON_08));
        long id = clock.get("id").asLong();
        JsonNode override = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/overrides",
                "{\"extensionBusinessMinutes\":60,\"reason\":\"complex\","
                        + "\"expectedVersion\":0,\"occurredAt\":\"" + MON_08 + "\"}", 200);
        assertThat(override.get("previewOldDeadlineAt").asString())
                .isEqualTo("2026-12-14T10:00:00Z");
        assertThat(override.get("previewNewDeadlineAt").asString())
                .isEqualTo("2026-12-15T02:00:00Z");
        long overrideId = override.get("id").asLong();
        call(tenant, "alice", "POST", BASE + "/overrides/" + overrideId + "/approve",
                "{\"expectedVersion\":0}", 403);
        call(tenant, "bob", "POST", BASE + "/overrides/" + overrideId + "/approve",
                "{\"expectedVersion\":99}", 409);
        JsonNode approved = call(tenant, "bob", "POST",
                BASE + "/overrides/" + overrideId + "/approve",
                "{\"expectedVersion\":0,\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        assertThat(approved.get("state").asString()).isEqualTo("APPROVED");
        JsonNode after = call(tenant, "alice", "GET", BASE + "/clocks/" + id, null, 200);
        assertThat(after.get("deadlineAt").asString()).isEqualTo("2026-12-15T02:00:00Z");
        assertThat(after.get("version").asLong()).isEqualTo(1L);
        // Deciding twice conflicts; history is append-only and complete.
        call(tenant, "bob", "POST", BASE + "/overrides/" + overrideId + "/reject",
                "{}", 409);
        JsonNode history = call(tenant, "alice", "GET",
                BASE + "/clocks/" + id + "/history", null, 200);
        assertThat(history.size()).isEqualTo(3);
    }

    @Test
    void reopenCarriesAgeAndCustomerSignalsAreRecorded() throws Exception {
        String tenant = "ml-reopen";
        JsonNode clock = create(tenant, clockBody("case-3", "CASE", "case", 120, MON_08));
        long id = clock.get("id").asLong();
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/nudge",
                "{\"kind\":\"NUDGE\",\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-14T02:30:00Z\"}", 200);
        JsonNode reopened = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/reopen",
                "{\"occurredAt\":\"2026-12-14T06:00:00Z\"}", 200);
        // 90 business minutes carried; 30 remain from Mon 13:00 local.
        assertThat(reopened.get("reopenCount").asInt()).isEqualTo(1);
        assertThat(reopened.get("carriedBusinessSeconds").asLong()).isEqualTo(5400L);
        assertThat(reopened.get("deadlineAt").asString()).isEqualTo("2026-12-14T06:30:00Z");
        assertThat(reopened.get("businessElapsedSeconds").asLong()).isEqualTo(5400L);
        JsonNode closed = call(tenant, "alice", "POST",
                BASE + "/clocks/" + id + "/close",
                "{\"occurredAt\":\"2026-12-14T06:45:00Z\"}", 200);
        assertThat(closed.get("breached").asBoolean()).isTrue();
        JsonNode csat = call(tenant, "alice", "POST", BASE + "/clocks/" + id + "/csat",
                "{\"score\":5,\"comment\":\"ok\"}", 200);
        assertThat(csat.get("csatScore").asInt()).isEqualTo(5);
        JsonNode report = call(tenant, "alice", "GET",
                BASE + "/report?subjectId=case-3&at=2026-12-14T07:00:00Z", null, 200);
        assertThat(report.get("reopenRate").asDouble()).isEqualTo(1.0);
        assertThat(report.get("nudgeCount").asInt()).isEqualTo(1);
        assertThat(report.get("csatAverage").asDouble()).isEqualTo(5.0);
        assertThat(report.get("breachCredit").get(0).get("month").asString())
                .isEqualTo("2026-12");
    }

    @Test
    void reportUnionsParallelStageTimeOnce() throws Exception {
        String tenant = "ml-report";
        JsonNode caseClock = create(tenant, clockBody("case-4", "CASE", "case", 540, MON_08));
        JsonNode stageA = create(tenant, clockBody("case-4", "STAGE", "a", 60, MON_08));
        JsonNode stageB = create(tenant, clockBody("case-4", "STAGE", "b", 60, MON_08));
        for (JsonNode stage : new JsonNode[]{stageA, stageB}) {
            call(tenant, "alice", "POST",
                    BASE + "/clocks/" + stage.get("id").asLong() + "/close",
                    "{\"occurredAt\":\"2026-12-14T03:00:00Z\"}", 200);
        }
        call(tenant, "alice", "POST",
                BASE + "/clocks/" + caseClock.get("id").asLong() + "/close",
                "{\"occurredAt\":\"2026-12-14T05:00:00Z\"}", 200);
        JsonNode report = call(tenant, "alice", "GET",
                BASE + "/report?subjectId=case-4&at=2026-12-14T05:00:00Z", null, 200);
        JsonNode stageReport = null;
        for (JsonNode level : report.get("levels")) {
            if ("STAGE".equals(level.get("level").asString())) {
                stageReport = level;
            }
        }
        assertThat(stageReport).isNotNull();
        // Two parallel 2h stages union to 2h, not 4h.
        assertThat(stageReport.get("unionBusinessSeconds").asLong()).isEqualTo(7200L);
        assertThat(stageReport.get("unionElapsedSeconds").asLong()).isEqualTo(7200L);
        assertThat(stageReport.get("breachedRuns").asInt()).isEqualTo(2);
        assertThat(report.get("caseOnTimeRate").asDouble()).isEqualTo(1.0);
        assertThat(report.get("worstStageBreachBusinessMinutes").asLong()).isEqualTo(60L);
    }

    @Test
    void stepOverridesProcessEscalationForSameTask() throws Exception {
        String tenant = "ml-step";
        JsonNode process = create(tenant, """
                {"subjectId":"case-5","level":"PROCESS","scopeKey":"proc","taskId":"t1",
                 "deadlineMinutes":60,"calendarPreset":"standard",
                 "timezone":"Asia/Ho_Chi_Minh","recipient":"lead","occurredAt":"%s"}
                """.formatted(MON_08));
        JsonNode step = create(tenant, """
                {"subjectId":"case-5","level":"STEP","scopeKey":"step1","taskId":"t1",
                 "deadlineMinutes":30,"calendarPreset":"standard",
                 "timezone":"Asia/Ho_Chi_Minh","recipient":"lead","occurredAt":"%s"}
                """.formatted(MON_08));
        JsonNode processAfter = call(tenant, "alice", "GET",
                BASE + "/clocks/" + process.get("id").asLong(), null, 200);
        assertThat(processAfter.get("overridden").asBoolean()).isTrue();
        assertThat(processAfter.get("state").asString()).isEqualTo("RUNNING");
        JsonNode suppressed = call(tenant, "alice", "POST",
                BASE + "/clocks/" + process.get("id").asLong() + "/evaluate",
                "{\"at\":\"2026-12-14T03:00:00Z\"}", 200);
        assertThat(suppressed.get("suppressed").asBoolean()).isTrue();
        assertThat(suppressed.get("suppressionReason").asString())
                .isEqualTo("OVERRIDDEN_BY_STEP");
        JsonNode stepEval = call(tenant, "alice", "POST",
                BASE + "/clocks/" + step.get("id").asLong() + "/evaluate",
                "{\"at\":\"2026-12-14T01:45:00Z\"}", 200);
        assertThat(stepEval.get("actions").get(0).get("action").asString())
                .isEqualTo("REASSIGN");
        call(tenant, "alice", "POST", BASE + "/clocks/" + step.get("id").asLong() + "/close",
                "{\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        JsonNode processFinal = call(tenant, "alice", "GET",
                BASE + "/clocks/" + process.get("id").asLong(), null, 200);
        assertThat(processFinal.get("overridden").asBoolean()).isFalse();
    }

    @Test
    void tenantPermissionValidationAndNoDelete() throws Exception {
        String tenant = "ml-guard";
        JsonNode clock = create(tenant, clockBody("case-6", "CASE", "case", 60, MON_08));
        long id = clock.get("id").asLong();
        call("ml-other-tenant", "alice", "GET", BASE + "/clocks/" + id, null, 404);
        mockMvc.perform(get(BASE + "/clocks/" + id)
                        .header("X-User", "mallory").header("X-Tenant", tenant)
                        .header("X-Groups", "viewers"))
                .andExpect(status().isForbidden());
        call(tenant, "alice", "POST", BASE + "/clocks", """
                {"subjectId":"bad","level":"CASE","goalMinutes":120,
                 "deadlineMinutes":120,"occurredAt":"%s"}
                """.formatted(MON_08), 422);
        call(tenant, "alice", "POST", BASE + "/clocks", """
                {"subjectId":"bad","level":"CASE","deadlineMinutes":120,
                 "passedIntervalMinutes":30,"occurredAt":"%s"}
                """.formatted(MON_08), 422);
        call(tenant, "alice", "POST", BASE + "/clocks", """
                {"subjectId":"bad","level":"CASE","deadlineMinutes":120,
                 "passedIntervalMinutes":30,"passedMaxRepeats":0,"occurredAt":"%s"}
                """.formatted(MON_08), 422);
        mockMvc.perform(delete(BASE + "/clocks/" + id)
                        .header("X-User", "alice").header("X-Tenant", tenant)
                        .header("X-Groups", "access-slas"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void designWarningsAreNonBlocking() throws Exception {
        String tenant = "ml-design";
        JsonNode warnings = call(tenant, "alice", "POST", BASE + "/design-warnings", """
                {"caseDeadlineMinutes":540,"initialUrgency":80,
                 "stages":[{"key":"a","deadlineMinutes":300,"sequential":true},
                           {"key":"b","deadlineMinutes":300,"sequential":true}],
                 "steps":[{"key":"s1","hasSla":true},{"key":"s2","hasSla":false}]}
                """, 200);
        assertThat(warnings.get("blocking").asBoolean()).isFalse();
        java.util.Set<String> codes = new java.util.HashSet<>();
        warnings.get("warnings").forEach(w -> codes.add(w.get("code").asString()));
        assertThat(codes).containsExactlyInAnyOrder(
                "SEQUENTIAL_STAGE_SUM_EXCEEDS_CASE", "STAGE_EXCEEDS_CASE_REMAINING",
                "STEP_WITHOUT_SLA_IN_COMMITTED_CASE", "HIGH_INITIAL_URGENCY");
        JsonNode clean = call(tenant, "alice", "POST", BASE + "/design-warnings", """
                {"caseDeadlineMinutes":540,"initialUrgency":10,
                 "stages":[{"key":"a","deadlineMinutes":240,"sequential":true}],
                 "steps":[{"key":"s1","hasSla":true}]}
                """, 200);
        assertThat(clean.get("warnings").size()).isZero();
    }

    @Test
    void startAtPropertyAndDelayMinutes() throws Exception {
        String tenant = "ml-start";
        JsonNode delayed = create(tenant, """
                {"subjectId":"case-7","level":"CASE","deadlineMinutes":60,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "delayMinutes":120,"occurredAt":"%s"}
                """.formatted(MON_08));
        assertThat(delayed.get("startAt").asString()).isEqualTo("2026-12-14T03:00:00Z");
        assertThat(delayed.get("deadlineAt").asString()).isEqualTo("2026-12-14T04:00:00Z");
        JsonNode property = create(tenant, """
                {"subjectId":"case-8","level":"CASE","deadlineMinutes":60,
                 "calendarPreset":"standard","timezone":"Asia/Ho_Chi_Minh",
                 "startAt":"2026-12-16T01:00:00Z","occurredAt":"%s"}
                """.formatted(MON_08));
        assertThat(property.get("startAt").asString()).isEqualTo("2026-12-16T01:00:00Z");
        assertThat(property.get("deadlineAt").asString()).isEqualTo("2026-12-16T02:00:00Z");
    }
}
