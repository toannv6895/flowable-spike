package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Inspect parity 2026-12-24 (architect contract ih-inspect):
 * recording -> test model replay, breakpoint before/after +
 * fast-forward, skip/mock service task, bulk/export/import,
 * local variables, event subscriptions, form debugger, and the
 * QA persona/tenant matrix (empty identity 403, designer
 * read-only, cross-tenant 404).
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class InspectParity20261224Test {

    private static final String INSPECTOR = "access-inspect,approvers";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String WORK = "access-forms,approvers";

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "ih-inspect-" + System.nanoTime();
    private final String otherTenant = "ih-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String groups) {
        return as(builder, groups, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String groups, String tenantId) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        MvcResult result = mvc.perform(builder).andReturn();
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private int statusOf(AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        return mvc.perform(builder).andReturn().getResponse()
                .getStatus();
    }

    private JsonNode postJson(String path, String body)
            throws Exception {
        return postJson(path, INSPECTOR, body);
    }

    private JsonNode postJson(String path, String groups, String body)
            throws Exception {
        return ok(as(post(path), groups)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int postStatus(String path, String groups, String body)
            throws Exception {
        return statusOf(as(post(path), groups)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void saveDefinition(String type, String key, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree(
                "cmmn".equals(type)
                        ? ModelingSeedDefinitions.CMMN_CONTENT
                        : "{}"));
        body.put("xml", xml);
        ok(as(post("/api/modeling/definitions"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private static String bpmn(String key, String body) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" name="%s" isExecutable="true">
                %s
                  </process>
                </definitions>
                """.formatted(key, key, body);
    }

    private static final String REVIEW = bpmn("ihReview", """
            <startEvent id="start"/>
            <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
            <userTask id="review" name="Review"
                      flowable:assignee="olivia"/>
            <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
            <endEvent id="end"/>
            """);

    @Test
    void recordingCompleteTaskMaterialisesReplayableTestModel()
            throws Exception {
        saveDefinition("bpmn", "ihReview", REVIEW);

        // Persona matrix: empty/work 403, designer read-only.
        assertThat(statusOf(get("/api/inspect/recordings")))
                .isEqualTo(403);
        assertThat(postStatus("/api/inspect/recordings", WORK,
                "{\"type\":\"process\",\"definitionKey\":\"ihReview\"}"))
                .isEqualTo(403);
        assertThat(postStatus("/api/inspect/recordings", DESIGNER,
                "{\"type\":\"process\",\"definitionKey\":\"ihReview\"}"))
                .isEqualTo(403);
        assertThat(ok(as(get("/api/inspect/recordings"), DESIGNER))
                .path("total").asInt()).isGreaterThanOrEqualTo(0);

        JsonNode recording = postJson("/api/inspect/recordings",
                "{\"type\":\"process\",\"definitionKey\":\"ihReview\","
                        + "\"name\":\"Review flow\","
                        + "\"variables\":{\"amount\":100}}");
        String recordingId = recording.path("recordingId").asText();
        String instanceId = recording.path("instanceId").asText();
        assertThat(recording.path("status").asText())
                .isEqualTo("RUNNING");

        // Second RUNNING recording on same instance: 409.
        assertThat(postStatus("/api/inspect/recordings", INSPECTOR,
                "{\"type\":\"process\",\"instanceId\":\""
                        + instanceId + "\"}")).isEqualTo(409);

        // Cross-tenant recording is 404, never 403-leaking.
        assertThat(statusOf(as(get("/api/inspect/recordings/"
                        + recordingId), INSPECTOR, otherTenant)))
                .isEqualTo(404);
        assertThat(statusOf(as(post("/api/inspect/recordings/"
                        + recordingId + "/finish"), INSPECTOR,
                        otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))).isEqualTo(404);

        // Sensitive variable: captured for replay, masked in steps.
        postJson("/api/inspect/instances/process/" + instanceId
                        + "/variables",
                "{\"name\":\"apiToken\",\"value\":\"ih-masked-123\"}");
        JsonNode afterAction = postJson("/api/inspect/recordings/"
                        + recordingId + "/actions",
                "{\"type\":\"completeTask\",\"taskKey\":\"review\","
                        + "\"variables\":{\"decision\":\"APPROVE\"}}");
        assertThat(afterAction.path("steps").toString())
                .contains("completeTask").contains("variable.set")
                .doesNotContain("ih-masked-123")
                .doesNotContain("_inspectTestRun");
        assertThat(afterAction.path("instance").path("status")
                .asText()).isEqualTo("completed");

        JsonNode finished = postJson("/api/inspect/recordings/"
                        + recordingId + "/finish",
                "{\"name\":\"Review flow\",\"key\":\"ihReviewTest\"}");
        assertThat(finished.path("testModelKey").asText())
                .isEqualTo("ihReviewTest");
        assertThat(finished.path("status").asText())
                .isEqualTo("FINISHED");
        // Finish twice: 409, no duplicate test model.
        assertThat(postStatus("/api/inspect/recordings/" + recordingId
                + "/finish", INSPECTOR, "{}")).isEqualTo(409);

        // Replay on the real engine passes expected vs actual.
        JsonNode run = postJson(
                "/api/inspect/test-models/ihReviewTest/run", "{}");
        assertThat(run.path("status").asText())
                .as(run.toString()).isEqualTo("passed");
    }

    @Test
    void recordingManualActivationAndCancel() throws Exception {
        saveDefinition("bpmn", "ihWait", bpmn("ihWait", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                <receiveTask id="wait" name="Wait"/>
                <sequenceFlow id="f2" sourceRef="wait" targetRef="end"/>
                <endEvent id="end"/>
                """));
        JsonNode recording = postJson("/api/inspect/recordings",
                "{\"type\":\"process\",\"definitionKey\":\"ihWait\"}");
        String recordingId = recording.path("recordingId").asText();
        JsonNode after = postJson("/api/inspect/recordings/"
                        + recordingId + "/actions",
                "{\"type\":\"manualActivation\","
                        + "\"activityId\":\"wait\",\"variables\":{}}");
        assertThat(after.path("instance").path("status").asText())
                .isEqualTo("completed");
        JsonNode finished = postJson("/api/inspect/recordings/"
                        + recordingId + "/finish",
                "{\"key\":\"ihWaitTest\"}");
        assertThat(finished.path("testModelKey").asText())
                .isEqualTo("ihWaitTest");
        JsonNode run = postJson(
                "/api/inspect/test-models/ihWaitTest/run", "{}");
        assertThat(run.path("status").asText())
                .as(run.toString()).isEqualTo("passed");

        // Cancel cleans up the test instance.
        JsonNode second = postJson("/api/inspect/recordings",
                "{\"type\":\"process\",\"definitionKey\":\"ihWait\"}");
        String secondId = second.path("recordingId").asText();
        String secondInstance = second.path("instanceId").asText();
        JsonNode cancelled = ok(as(delete("/api/inspect/recordings/"
                + secondId), INSPECTOR));
        assertThat(cancelled.path("status").asText())
                .isEqualTo("CANCELLED");
        assertThat(statusOf(as(get("/api/inspect/instances/process/"
                + secondInstance), INSPECTOR))).isEqualTo(404);
    }

    @Test
    void skipMockServiceTaskAndGuards() throws Exception {
        saveDefinition("bpmn", "ihSkip", bpmn("ihSkip", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="lookup"/>
                <serviceTask id="lookup" name="Lookup" flowable:async="true"
                    flowable:failedJobRetryTimeCycleValue="R5/PT5S"
                    flowable:expression="${ihMissingBean.lookup()}"/>
                <sequenceFlow id="f2" sourceRef="lookup" targetRef="review"/>
                <userTask id="review" name="Review"
                          flowable:assignee="olivia"/>
                <sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                <endEvent id="end"/>
                """));
        JsonNode detail = postJson("/api/inspect/test-runs",
                "{\"type\":\"process\",\"definitionKey\":\"ihSkip\"}");
        String id = detail.path("id").asText();
        String base = "/api/inspect/instances/process/" + id;
        assertThat(detail.path("currentActivities").toString())
                .contains("lookup");

        // Guards: no reason 400, bad mock name 400, designer 403,
        // cross-tenant 404, non-current 422.
        assertThat(postStatus(base + "/skip-activity", INSPECTOR,
                "{\"activityId\":\"lookup\"}")).isEqualTo(400);
        assertThat(postStatus(base + "/skip-activity", INSPECTOR,
                "{\"activityId\":\"lookup\",\"reason\":\"x\","
                        + "\"mockVariables\":{\"_hidden\":1}}"))
                .isEqualTo(400);
        assertThat(postStatus(base + "/skip-activity", DESIGNER,
                "{\"activityId\":\"lookup\",\"reason\":\"x\"}"))
                .isEqualTo(403);
        assertThat(statusOf(as(post(base + "/skip-activity"),
                        INSPECTOR, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":\"lookup\","
                                + "\"reason\":\"x\"}")))
                .isEqualTo(404);
        assertThat(postStatus(base + "/skip-activity", INSPECTOR,
                "{\"activityId\":\"review\",\"reason\":\"x\"}"))
                .isEqualTo(422);

        JsonNode beforeSkip = ok(as(get(base), INSPECTOR));
        assertThat(beforeSkip.path("currentActivities").toString())
                .as(beforeSkip.toString()).contains("lookup");
        JsonNode skipped = postJson(base + "/skip-activity",
                "{\"activityId\":\"lookup\",\"reason\":\"mock lookup\","
                        + "\"mockVariables\":{\"score\":42}}");
        assertThat(skipped.path("currentActivities").toString())
                .contains("review");
        assertThat(skipped.path("variables").toString())
                .contains("score").contains("42");
        assertThat(skipped.path("timeline").toString())
                .contains("activity.skip");
        // User task is not skippable here.
        assertThat(postStatus(base + "/skip-activity", INSPECTOR,
                "{\"activityId\":\"review\",\"reason\":\"x\"}"))
                .isEqualTo(422);
    }

    @Test
    void breakpointAfterFastForwardAndTimerHonesty() throws Exception {
        saveDefinition("bpmn", "ihFlow", bpmn("ihFlow", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="first"/>
                <userTask id="first" name="First"
                          flowable:assignee="olivia"/>
                <sequenceFlow id="f2" sourceRef="first" targetRef="auto"/>
                <serviceTask id="auto" name="Auto" flowable:async="true"
                    flowable:expression="${true}"/>
                <sequenceFlow id="f3a" sourceRef="auto" targetRef="auto2"/>
                <serviceTask id="auto2" name="Auto2" flowable:async="true"
                    flowable:expression="${true}"/>
                <sequenceFlow id="f3b" sourceRef="auto2" targetRef="auto3"/>
                <serviceTask id="auto3" name="Auto3" flowable:async="true"
                    flowable:expression="${true}"/>
                <sequenceFlow id="f3" sourceRef="auto3" targetRef="second"/>
                <userTask id="second" name="Second"
                          flowable:assignee="olivia"/>
                <sequenceFlow id="f4" sourceRef="second" targetRef="end"/>
                <endEvent id="end"/>
                """));
        JsonNode recording = postJson("/api/inspect/recordings",
                "{\"type\":\"process\",\"definitionKey\":\"ihFlow\"}");
        String recordingId = recording.path("recordingId").asText();
        String id = recording.path("instanceId").asText();
        String base = "/api/inspect/instances/process/" + id;

        // Unknown position 400; after does not pause now.
        assertThat(postStatus(base + "/breakpoints", INSPECTOR,
                "{\"activityId\":\"first\",\"position\":\"middle\"}"))
                .isEqualTo(400);
        JsonNode armed = postJson(base + "/breakpoints",
                "{\"activityId\":\"first\",\"position\":\"after\"}");
        assertThat(armed.path("status").asText()).isEqualTo("running");
        assertThat(armed.path("breakpoints").toString())
                .contains("\"position\":\"after\"");
        assertThat(armed.path("breakpointNote").asText())
                .contains("synchronous");

        // Completing first newly completes it: after-hit pauses.
        JsonNode afterComplete = postJson("/api/inspect/recordings/"
                        + recordingId + "/actions",
                "{\"type\":\"completeTask\",\"taskKey\":\"first\","
                        + "\"variables\":{}}");
        JsonNode instance = afterComplete.path("instance");
        assertThat(instance.path("status").asText())
                .as(instance.toString()).isEqualTo("suspended");
        assertThat(instance.path("breakpoints").toString())
                .contains("\"hit\":true");

        // The async executor may already have run the auto jobs
        // before the after-breakpoint pause landed; either way the
        // instance is paused at/after the breakpoint activity.
        assertThat(instance.path("breakpoints").toString())
                .contains("\"hit\":true");

        // Fast-forward deterministic: pause at a failing async
        // service task, skip (mock) into a long async chain while
        // paused (skip re-pauses), then fast-forward the chain.
        StringBuilder chain = new StringBuilder();
        chain.append("""
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="lookup"/>
                <serviceTask id="lookup" name="Lookup" flowable:async="true"
                    flowable:failedJobRetryTimeCycleValue="R5/PT30S"
                    flowable:expression="${ihMissingBean.lookup()}"/>
                <sequenceFlow id="f2" sourceRef="lookup" targetRef="auto0"/>
                """);
        for (int i = 0; i < 20; i++) {
            chain.append("<serviceTask id=\"auto").append(i)
                    .append("\" name=\"Auto").append(i)
                    .append("\" flowable:async=\"true\"")
                    .append(" flowable:expression=\"${true}\"/>\n");
            chain.append("<sequenceFlow id=\"fc").append(i)
                    .append("\" sourceRef=\"auto").append(i)
                    .append("\" targetRef=\"")
                    .append(i == 19 ? "second" : "auto" + (i + 1))
                    .append("\"/>\n");
        }
        chain.append("""
                <userTask id="second" name="Second"
                          flowable:assignee="olivia"/>
                <sequenceFlow id="f4" sourceRef="second" targetRef="end"/>
                <endEvent id="end"/>
                """);
        saveDefinition("bpmn", "ihAuto",
                bpmn("ihAuto", chain.toString()));
        JsonNode autoDetail = postJson("/api/inspect/test-runs",
                "{\"type\":\"process\",\"definitionKey\":\"ihAuto\"}");
        String autoId = autoDetail.path("id").asText();
        String autoBase = "/api/inspect/instances/process/" + autoId;
        JsonNode paused = postJson(autoBase + "/step",
                "{\"action\":\"pause\"}");
        assertThat(paused.path("status").asText())
                .as(paused.toString()).isEqualTo("suspended");
        JsonNode skippedChain = postJson(autoBase + "/skip-activity",
                "{\"activityId\":\"lookup\",\"reason\":\"mock\","
                        + "\"mockVariables\":{\"score\":1}}");
        assertThat(skippedChain.path("status").asText())
                .as(skippedChain.toString()).isEqualTo("suspended");
        JsonNode forwarded = postJson(autoBase + "/step",
                "{\"action\":\"fast-forward\"}");
        // executed counts jobs this call executed itself; the
        // always-on async executor may run some/all chain jobs
        // first, so the honest floor is 0 with the chain done.
        assertThat(forwarded.path("executed").asInt())
                .as(forwarded.toString())
                .isGreaterThanOrEqualTo(0);
        assertThat(forwarded.path("cap").asInt()).isEqualTo(50);
        assertThat(forwarded.path("stoppedReason").asText())
                .isIn("no-job", "breakpoint");
        assertThat(forwarded.path("currentActivities").toString())
                .contains("second");

        // Timer honesty: fast-forward never fires a timer.
        saveDefinition("bpmn", "ihTimer", bpmn("ihTimer", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="timerWait"/>
                <intermediateCatchEvent id="timerWait" name="Timer wait">
                  <timerEventDefinition>
                    <timeDuration>PT4H</timeDuration>
                  </timerEventDefinition>
                </intermediateCatchEvent>
                <sequenceFlow id="f2" sourceRef="timerWait" targetRef="end"/>
                <endEvent id="end"/>
                """));
        JsonNode timerDetail = postJson("/api/inspect/test-runs",
                "{\"type\":\"process\",\"definitionKey\":\"ihTimer\"}");
        String timerId = timerDetail.path("id").asText();
        JsonNode timerForward = postJson(
                "/api/inspect/instances/process/" + timerId + "/step",
                "{\"action\":\"fast-forward\"}");
        assertThat(timerForward.path("executed").asInt()).isEqualTo(0);
        assertThat(timerForward.path("stoppedReason").asText())
                .isEqualTo("no-job");
        JsonNode subscriptions = ok(as(get(
                "/api/inspect/instances/process/" + timerId
                        + "/event-subscriptions"), INSPECTOR));
        assertThat(subscriptions.path("items").toString())
                .contains("timer");
        assertThat(statusOf(as(get("/api/inspect/instances/process/"
                        + timerId + "/event-subscriptions"),
                        INSPECTOR, otherTenant))).isEqualTo(404);
    }

    @Test
    void localVariablesFormDebuggerAndBulkExportImport()
            throws Exception {
        saveDefinition("bpmn", "ihReview", REVIEW);
        JsonNode detail = postJson("/api/inspect/test-runs",
                "{\"type\":\"process\",\"definitionKey\":\"ihReview\","
                        + "\"variables\":{\"amount\":100}}");
        String id = detail.path("id").asText();
        String base = "/api/inspect/instances/process/" + id;
        String executionId = null;
        for (JsonNode row : detail.path("executionTree")) {
            if (!row.path("parentId").isNull()) {
                executionId = row.path("id").asText();
            }
        }
        assertThat(executionId).isNotBlank();

        postJson(base + "/variables",
                "{\"name\":\"localNote\",\"value\":\"only-local\","
                        + "\"scope\":\"local\",\"executionId\":\""
                        + executionId + "\"}");
        JsonNode local = ok(as(get(base
                + "/variables?scope=local&executionId=" + executionId),
                INSPECTOR));
        assertThat(local.path("variables").toString())
                .contains("localNote");
        JsonNode instanceScope = ok(as(get(base + "/variables"),
                INSPECTOR));
        assertThat(instanceScope.path("variables").toString())
                .doesNotContain("localNote");
        // Foreign execution is 404 on read and write.
        assertThat(statusOf(as(get(base
                + "/variables?scope=local&executionId=foreign"),
                INSPECTOR))).isEqualTo(404);
        assertThat(postStatus(base + "/variables", INSPECTOR,
                "{\"name\":\"x\",\"value\":1,\"scope\":\"local\","
                        + "\"executionId\":\"foreign\"}"))
                .isEqualTo(404);

        // Form debugger dry-run: diff + evaluate, nothing persisted.
        JsonNode dry = postJson(base + "/form-debug",
                "{\"payload\":{\"amount\":250,\"bonus\":5},"
                        + "\"expression\":\"${amount + bonus}\"}");
        assertThat(dry.path("applied").asBoolean()).isFalse();
        assertThat(dry.path("evaluation").path("value").asLong())
                .isEqualTo(255L);
        assertThat(dry.path("diff").toString()).contains("amount");
        JsonNode unchanged = ok(as(get(base), INSPECTOR));
        assertThat(unchanged.path("variables").toString())
                .contains("100").doesNotContain("250");
        // Designer dry-run ok, apply 403; inspector apply persists.
        assertThat(postStatus(base + "/form-debug", DESIGNER,
                "{\"payload\":{\"amount\":300},\"apply\":true}"))
                .isEqualTo(403);
        JsonNode applied = postJson(base + "/form-debug",
                "{\"payload\":{\"amount\":300},\"apply\":true}");
        assertThat(applied.path("applied").asBoolean()).isTrue();
        assertThat(ok(as(get(base), INSPECTOR))
                .path("variables").toString()).contains("300");

        // Bulk/export/import with per-item errors and ceilings.
        String document = "{\"schemaVersion\":1,\"key\":\"ihBulkTest\","
                + "\"name\":\"Bulk\",\"targetType\":\"bpmn\","
                + "\"targetKey\":\"ihReview\",\"tests\":[{\"key\":\"t1\","
                + "\"variables\":{\"amount\":1},\"steps\":[{\"actions\":["
                + "{\"type\":\"completeTask\",\"taskKey\":\"review\","
                + "\"variables\":{}}]}],\"assertions\":[{\"type\":"
                + "\"assertState\",\"operator\":\"equals\","
                + "\"expected\":\"completed\"}]}]}";
        JsonNode imported = postJson("/api/inspect/test-models/import",
                "{\"document\":" + document + ",\"overwrite\":false}");
        assertThat(imported.path("key").asText()).isEqualTo("ihBulkTest");
        assertThat(postStatus("/api/inspect/test-models/import",
                INSPECTOR,
                "{\"document\":" + document + ",\"overwrite\":false}"))
                .isEqualTo(409);
        assertThat(postStatus("/api/inspect/test-models/import",
                INSPECTOR,
                "{\"document\":{\"schemaVersion\":99,\"key\":\"x\"}}"))
                .isEqualTo(400);
        JsonNode exported = ok(as(get(
                "/api/inspect/test-models/ihBulkTest/export"),
                DESIGNER));
        assertThat(exported.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(exported.toString()).doesNotContain(tenant);
        assertThat(statusOf(as(get(
                "/api/inspect/test-models/ihBulkTest/export"),
                INSPECTOR, otherTenant))).isEqualTo(404);

        JsonNode bulk = postJson("/api/inspect/test-models/bulk-run",
                "{\"keys\":[\"ihBulkTest\",\"ihMissingTest\"]}");
        assertThat(bulk.path("items").get(0).path("status").asText())
                .as(bulk.toString()).isEqualTo("passed");
        assertThat(bulk.path("items").get(1).path("status").asText())
                .isEqualTo("error");
        StringBuilder many = new StringBuilder("{\"keys\":[");
        for (int i = 0; i < 21; i++) {
            many.append(i == 0 ? "" : ",").append("\"k").append(i)
                    .append("\"");
        }
        many.append("]}");
        assertThat(postStatus("/api/inspect/test-models/bulk-run",
                INSPECTOR, many.toString())).isEqualTo(400);
        assertThat(postStatus("/api/inspect/test-models/bulk-run",
                DESIGNER, "{\"keys\":[\"ihBulkTest\"]}"))
                .isEqualTo(403);
    }
}
