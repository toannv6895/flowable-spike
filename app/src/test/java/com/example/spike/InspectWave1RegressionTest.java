package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.TaskService;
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
 * Wave-1 Inspect regressions: truncated variables (top-level and
 * nested), system-variable guard, evaluate bracket-access guard,
 * breakpoint validation, finished-instance 409 + historic cleanup,
 * terminated case variables/tree, variable search + pagination,
 * clean trigger errors, timer trigger audit.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class InspectWave1RegressionTest {

    private static final String INSPECTOR = "access-inspect,approvers";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private TaskService taskService;
    @Autowired
    private CmmnRuntimeService cmmnRuntimeService;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "inspect-w1-" + System.nanoTime();

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        saveDefinition("bpmn", "loanApproval",
                ModelingSeedDefinitions.BPMN_XML);
        saveDefinition("cmmn", "loanCase",
                ModelingSeedDefinitions.CMMN_XML);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", groups);
    }

    private MvcResult perform(
            AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        return mvc.perform(builder).andReturn();
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        MvcResult result = perform(builder);
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode postJson(String path, String body) throws Exception {
        return ok(as(post(path), INSPECTOR)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int postStatus(String path, String body) throws Exception {
        return perform(as(post(path), INSPECTOR)
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .getResponse().getStatus();
    }

    private void saveDefinition(String type, String key, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        // Editor content must agree with the XML (empty graph over
        // full XML is CMMN_CONTENT_XML_MISMATCH, deploy blocked).
        body.put("content", mapper.readTree("cmmn".equals(type)
                ? ModelingSeedDefinitions.CMMN_CONTENT
                : ModelingSeedDefinitions.BPMN_CONTENT));
        body.put("xml", xml);
        ok(as(post("/api/modeling/definitions"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode variable(JsonNode detail, String name) {
        for (JsonNode variable : detail.path("variables")) {
            if (name.equals(variable.path("name").asText())) {
                return variable;
            }
        }
        return mapper.createObjectNode();
    }

    @Test
    void processVariablesEvaluateBreakpointsAndFinishedCleanup()
            throws Exception {
        String marker = "army-inspect-dev-" + System.nanoTime();
        JsonNode detail = postJson("/api/inspect/test-runs",
                "{\"type\":\"process\",\"definitionKey\":\"loanApproval\","
                        // Seed process declares customerId as a
                        // required start variable (service input
                        // mapping); a test run must provide it.
                        + "\"variables\":{\"customerId\":\"C-1\","
                        + "\"outcome\":\"reject\","
                        + "\"armyMarker\":\"" + marker
                        + "\",\"longText\":\"" + "x".repeat(3000)
                        + "\"}}");
        String id = detail.path("id").asText();
        assertThat(detail.path("isTestRun").asBoolean()).isTrue();
        // No duplicate current activities.
        java.util.List<String> current = new java.util.ArrayList<>();
        detail.path("currentActivities")
                .forEach(node -> current.add(node.asText()));
        assertThat(current).doesNotHaveDuplicates();
        // Long variable: truncated flag + original length.
        JsonNode longVar = variable(detail, "longText");
        assertThat(longVar.path("value").asText()).hasSize(2000);
        assertThat(longVar.path("truncated").asBoolean()).isTrue();
        assertThat(longVar.path("originalLength").asInt())
                .isEqualTo(3000);
        // Nested long string is capped too.
        JsonNode nested = postJson(
                "/api/inspect/instances/process/" + id + "/variables",
                "{\"name\":\"armyNested\",\"value\":{\"blob\":\""
                        + "y".repeat(20000) + "\"}}");
        JsonNode nestedVar = variable(nested, "armyNested");
        assertThat(nestedVar.path("value").path("blob").asText())
                .hasSize(2000);
        assertThat(nestedVar.path("truncated").asBoolean()).isTrue();
        assertThat(nestedVar.path("originalLength").asInt())
                .isEqualTo(20000);
        // System variables cannot be set.
        assertThat(postStatus(
                "/api/inspect/instances/process/" + id + "/variables",
                "{\"name\":\"_armyHidden\",\"value\":\"secretish\"}"))
                .isEqualTo(400);
        assertThat(postStatus(
                "/api/inspect/instances/process/" + id + "/variables",
                "{\"name\":\"_inspectTestRun\",\"value\":false}"))
                .isEqualTo(400);
        // Evaluate: bracket access to class/bytes blocked, clean error.
        for (String expression : new String[] {
                "armyMarker.class", "armyMarker['class']",
                "armyMarker[\"class\"]", "'x'['class']",
                "armyMarker['bytes']", "unknownVar"}) {
            MvcResult result = perform(as(post(
                    "/api/inspect/instances/process/" + id + "/evaluate"),
                    INSPECTOR).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"expression\":\"" + expression
                            .replace("\"", "\\\"") + "\"}"));
            assertThat(result.getResponse().getStatus())
                    .as(expression).isEqualTo(400);
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain("InspectInstanceService")
                    .doesNotContain("[B@")
                    .doesNotContain("java.lang");
        }
        // Breakpoint validation + duplicate + remove-missing.
        assertThat(postStatus(
                "/api/inspect/instances/process/" + id + "/breakpoints",
                "{\"activityId\":\"army-nonexistent-activity-zzz\"}"))
                .isEqualTo(400);
        String activity = current.get(0);
        postJson("/api/inspect/instances/process/" + id + "/breakpoints",
                "{\"activityId\":\"" + activity + "\"}");
        JsonNode dup = postJson(
                "/api/inspect/instances/process/" + id + "/breakpoints",
                "{\"activityId\":\"" + activity + "\"}");
        assertThat(dup.path("breakpoints").size()).isEqualTo(1);
        long addAudits = 0;
        for (JsonNode event : dup.path("timeline")) {
            if ("breakpoint.add".equals(event.path("label").asText())) {
                addAudits++;
            }
        }
        assertThat(addAudits).isEqualTo(1);
        assertThat(perform(as(delete("/api/inspect/instances/process/"
                + id + "/breakpoints/never-existed"), INSPECTOR))
                .getResponse().getStatus()).isEqualTo(404);
        // Signal with no subscription: clean 409, no raw UUID.
        MvcResult signal = perform(as(post(
                "/api/inspect/instances/process/" + id + "/trigger"),
                INSPECTOR).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"signal\","
                        + "\"name\":\"army-no-such-signal\"}"));
        assertThat(signal.getResponse().getStatus()).isEqualTo(409);
        assertThat(signal.getResponse().getContentAsString())
                .doesNotContainPattern(
                        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-"
                                + "[0-9a-f]{4}-[0-9a-f]{12}");
        // List search by variable value + pagination fields.
        JsonNode found = ok(as(get("/api/inspect/instances?q=" + marker
                + "&page=0&size=5"), INSPECTOR));
        assertThat(found.path("items").toString()).contains(id);
        assertThat(found.path("total").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(found.path("size").asInt()).isEqualTo(5);

        // Complete the process: writes become 409 read-only. The
        // breakpoint above suspended the process, so resume first
        // (the engine refuses to complete a suspended task).
        postJson("/api/inspect/instances/process/" + id + "/step",
                "{\"action\":\"resume\"}");
        taskService.createTaskQuery().processInstanceId(id).list()
                .forEach(task -> taskService.complete(task.getId()));
        JsonNode finished = ok(as(get(
                "/api/inspect/instances/process/" + id), INSPECTOR));
        assertThat(finished.path("status").asText())
                .isIn("completed", "terminated");
        assertThat(variable(finished, "armyMarker").path("value")
                .asText()).isEqualTo(marker);
        assertThat(postStatus(
                "/api/inspect/instances/process/" + id + "/variables",
                "{\"name\":\"amount\",\"value\":1}")).isEqualTo(409);
        assertThat(postStatus(
                "/api/inspect/instances/process/" + id + "/evaluate",
                "{\"expression\":\"armyMarker\"}")).isEqualTo(409);
        // Deleting a finished test run removes history too.
        JsonNode deleted = ok(as(delete(
                "/api/inspect/instances/process/" + id), INSPECTOR));
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
        assertThat(perform(as(get("/api/inspect/instances/process/" + id),
                INSPECTOR)).getResponse().getStatus()).isEqualTo(404);
        JsonNode list = ok(as(get("/api/inspect/instances?q=" + marker),
                INSPECTOR));
        assertThat(list.path("items").toString()).doesNotContain(id);
    }

    @Test
    void caseTerminatedKeepsVariablesTreeAndTimerTriggerAudits()
            throws Exception {
        String marker = "army-inspect-case-" + System.nanoTime();
        JsonNode detail = postJson("/api/inspect/test-runs",
                "{\"type\":\"case\",\"definitionKey\":\"loanCase\","
                        + "\"variables\":{\"customerName\":\"" + marker
                        + "\"}}");
        String id = detail.path("id").asText();
        // Timer trigger: success + audit, or clean conflict with no
        // side effect; never 409-after-it-ran without audit.
        boolean hasTimer = false;
        for (JsonNode event : detail.path("waitingEvents")) {
            if ("timer".equals(event.path("kind").asText())) {
                hasTimer = true;
            }
        }
        if (hasTimer) {
            MvcResult triggered = perform(as(post(
                    "/api/inspect/instances/case/" + id + "/trigger"),
                    INSPECTOR).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"kind\":\"timer\"}"));
            assertThat(triggered.getResponse().getStatus())
                    .as(triggered.getResponse().getContentAsString())
                    .isEqualTo(200);
            JsonNode after = mapper.readTree(
                    triggered.getResponse().getContentAsString());
            assertThat(after.path("timeline").toString())
                    .contains("trigger.timer");
        }
        // Terminate: status terminated, variables + tree retained.
        if (cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(id).count() > 0) {
            cmmnRuntimeService.terminateCaseInstance(id);
        }
        JsonNode finished = ok(as(get("/api/inspect/instances/case/" + id),
                INSPECTOR));
        assertThat(finished.path("status").asText())
                .isEqualTo("terminated");
        assertThat(variable(finished, "customerName").path("value")
                .asText()).isEqualTo(marker);
        assertThat(finished.path("executionTree").size())
                .isGreaterThan(0);
        assertThat(postStatus("/api/inspect/instances/case/" + id
                + "/variables",
                "{\"name\":\"x\",\"value\":1}")).isEqualTo(409);
        // Finished test-run cleanup removes it everywhere.
        ok(as(delete("/api/inspect/instances/case/" + id), INSPECTOR));
        assertThat(perform(as(get("/api/inspect/instances/case/" + id),
                INSPECTOR)).getResponse().getStatus()).isEqualTo(404);
    }
}
