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
 * Inspect: gate 403 (incl. empty identity), tenant 404, test run
 * from Design model, execution tree + diagram current highlight,
 * variable edit with audit timeline, breakpoint pause/resume,
 * trigger validation, test-set expected/actual, cleanup delete,
 * CMMN pause unsupported 422 (no fake).
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class InspectBackendTest {

    private static final String INSPECTOR = "access-inspect,approvers,managers";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String WORK = "access-forms,approvers";

    private static final String SIMPLE_BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:flowable="http://flowable.org/bpmn"
                         targetNamespace="http://example.com/spike">
              <process id="loanApproval" name="Loan Approval" isExecutable="true">
                <startEvent id="start" name="Start"/>
                <sequenceFlow id="flowStart" sourceRef="start" targetRef="reviewApplication"/>
                <userTask id="reviewApplication" name="Review application"
                          flowable:assignee="olivia"/>
                <sequenceFlow id="flowEnd" sourceRef="reviewApplication" targetRef="end"/>
                <endEvent id="end" name="End"/>
              </process>
              <bpmndi:BPMNDiagram xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                                 xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" id="diagram">
                <bpmndi:BPMNPlane id="plane" bpmnElement="loanApproval">
                  <bpmndi:BPMNShape id="shapeStart" bpmnElement="start">
                    <dc:Bounds x="80" y="160" width="36" height="36"/>
                  </bpmndi:BPMNShape>
                  <bpmndi:BPMNShape id="shapeReview" bpmnElement="reviewApplication">
                    <dc:Bounds x="180" y="140" width="120" height="80"/>
                  </bpmndi:BPMNShape>
                  <bpmndi:BPMNShape id="shapeEnd" bpmnElement="end">
                    <dc:Bounds x="380" y="160" width="36" height="36"/>
                  </bpmndi:BPMNShape>
                </bpmndi:BPMNPlane>
              </bpmndi:BPMNDiagram>
            </definitions>
            """;

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "inspect-" + System.nanoTime();
    private final String otherTenant = "inspect-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return as(builder, "olivia", groups, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId) {
        return builder.header("X-User", user).header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode performOk(
            AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        MvcResult result = mvc.perform(builder).andReturn();
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode postJson(String path, String groups, String body)
            throws Exception {
        return performOk(as(post(path), groups)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // Editor content must agree with the XML (diagram = XML, one
    // model): saving an empty graph over full XML is a validation
    // error (CMMN_CONTENT_XML_MISMATCH) and deploy is blocked, so
    // fixtures carry the matching editor content, like the seeds.
    private static final String SIMPLE_BPMN_CONTENT = """
            {"nodes":[
              {"id":"start","type":"startEvent","label":"Start",
               "props":{}},
              {"id":"reviewApplication","type":"userTask",
               "label":"Review application",
               "props":{"assignee":"olivia"}},
              {"id":"end","type":"endEvent","label":"End","props":{}}],
             "edges":[
              {"id":"flowStart","source":"start",
               "target":"reviewApplication"},
              {"id":"flowEnd","source":"reviewApplication",
               "target":"end"}]}
            """;

    private void saveDefinition(String type, String key, String xml)
            throws Exception {
        String content = switch (type) {
            case "cmmn" -> ModelingSeedDefinitions.CMMN_CONTENT;
            case "dmn" -> ModelingSeedDefinitions.DMN_CONTENT;
            default -> SIMPLE_BPMN_CONTENT;
        };
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree(content));
        body.put("xml", xml);
        performOk(as(post("/api/modeling/definitions"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    @Test
    void inspectGateTenantTestRunVariablesBreakpointAndCleanup()
            throws Exception {
        saveDefinition("bpmn", "loanApproval", SIMPLE_BPMN);
        saveDefinition("cmmn", "loanCase",
                ModelingSeedDefinitions.CMMN_XML);

        // Gate: work groups and empty identity are 403.
        mvc.perform(as(get("/api/inspect/instances"), WORK))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/inspect/instances"))
                .andExpect(status().isForbidden());

        // Definitions + ad-hoc test run from Design model.
        JsonNode definitions = performOk(
                as(get("/api/inspect/definitions"), INSPECTOR));
        assertThat(definitions.path("items").toString())
                .contains("loanApproval").contains("loanCase");

        JsonNode detail = postJson("/api/inspect/test-runs", INSPECTOR,
                "{\"type\":\"process\",\"definitionKey\":\"loanApproval\","
                        + "\"variables\":{\"amount\":5000}}");
        String id = detail.path("id").asText();
        assertThat(id).isNotBlank();
        assertThat(detail.path("status").asText()).isEqualTo("running");
        assertThat(detail.path("currentActivities").size())
                .isGreaterThan(0);
        assertThat(detail.path("executionTree").size()).isGreaterThan(0);
        assertThat(detail.path("diagram").toString())
                .contains("\"state\":\"current\"");
        // System marker variable stays internal, never in the UI list.
        assertThat(detail.path("variables").toString())
                .contains("amount").doesNotContain("_inspectTestRun");
        // Real sequence-flow connectors + display names, not raw ids.
        assertThat(detail.path("connectors").toString())
                .contains("\"kind\":\"sequence\"")
                .contains("\"sourceId\":\"start\"");
        assertThat(detail.path("currentActivityNames").toString())
                .doesNotContain("reviewApplication");
        assertThat(detail.path("timeline").size()).isGreaterThan(0);

        // Tenant isolation: other tenant sees 404, list is empty there.
        mvc.perform(as(get("/api/inspect/instances/process/" + id),
                        "olivia", INSPECTOR, otherTenant))
                .andExpect(status().isNotFound());
        JsonNode otherList = performOk(as(get("/api/inspect/instances"),
                "olivia", INSPECTOR, otherTenant));
        assertThat(otherList.path("items").toString())
                .doesNotContain(id);

        // Variable edit is applied and audited into the timeline.
        JsonNode edited = postJson(
                "/api/inspect/instances/process/" + id + "/variables",
                INSPECTOR, "{\"name\":\"amount\",\"value\":9000}");
        assertThat(edited.path("variables").toString()).contains("9000");
        assertThat(edited.path("timeline").toString())
                .contains("variable.set").contains("amount");

        // Detail carries waiting/exceptions/details + variable type.
        assertThat(edited.path("variables").get(0).path("type").asText())
                .isNotBlank();
        assertThat(edited.path("variables").get(0).path("scope")
                .asText()).isEqualTo("instance");
        assertThat(edited.has("waitingEvents")).isTrue();
        assertThat(edited.has("exceptions")).isTrue();
        assertThat(edited.path("details").path("definitionKey")
                .asText()).isEqualTo("loanApproval");
        assertThat(edited.path("details").has("identityLinks"))
                .isTrue();

        // Evaluate expression in instance scope (safe subset).
        JsonNode evaluated = postJson(
                "/api/inspect/instances/process/" + id + "/evaluate",
                INSPECTOR,
                "{\"expression\":\"${amount > 1000}\"}");
        assertThat(evaluated.path("value").asBoolean()).isTrue();
        assertThat(evaluated.path("type").asText()).isEqualTo("Boolean");
        JsonNode bare = postJson(
                "/api/inspect/instances/process/" + id + "/evaluate",
                INSPECTOR, "{\"expression\":\"amount + 1\"}");
        assertThat(bare.path("value").asLong()).isEqualTo(9001L);
        // Method/bean calls and broken EL are clean 400s.
        mvc.perform(as(post("/api/inspect/instances/process/" + id
                        + "/evaluate"), INSPECTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expression\":"
                                + "\"${amount.toString()}\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/inspect/instances/process/" + id
                        + "/evaluate"), INSPECTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expression\":\"${amount +}\"}"))
                .andExpect(status().isBadRequest());

        // Delete variable: applied, audited, second delete 404.
        JsonNode afterDelete = performOk(as(delete(
                "/api/inspect/instances/process/" + id
                        + "/variables/amount"), INSPECTOR));
        assertThat(afterDelete.path("variables").toString())
                .doesNotContain("amount");
        assertThat(afterDelete.path("timeline").toString())
                .contains("variable.delete")
                .contains("expression.evaluate");
        mvc.perform(as(delete("/api/inspect/instances/process/" + id
                        + "/variables/amount"), INSPECTOR))
                .andExpect(status().isNotFound());

        // Breakpoint on the current activity pauses the process.
        String current = detail.path("currentActivities").get(0).asText();
        JsonNode paused = postJson(
                "/api/inspect/instances/process/" + id + "/breakpoints",
                INSPECTOR, "{\"activityId\":\"" + current + "\"}");
        assertThat(paused.path("breakpoints").toString())
                .contains(current).contains("\"hit\":true");
        assertThat(paused.path("status").asText()).isEqualTo("suspended");
        assertThat(paused.path("canResume").asBoolean()).isTrue();

        JsonNode resumed = postJson(
                "/api/inspect/instances/process/" + id + "/step",
                INSPECTOR, "{\"action\":\"resume\"}");
        assertThat(resumed.path("status").asText()).isEqualTo("running");

        // Trigger validation: unknown kind 400, missing timer 409.
        mvc.perform(as(post("/api/inspect/instances/process/" + id
                        + "/trigger"), INSPECTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"bogus\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/inspect/instances/process/" + id
                        + "/trigger"), INSPECTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"timer\"}"))
                .andExpect(status().isConflict());

        // Cleanup: only test-run instances can be deleted here.
        JsonNode deleted = performOk(as(
                delete("/api/inspect/instances/process/" + id), INSPECTOR));
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
    }

    @Test
    void inspectCaseDetailPauseUnsupportedAndTestSetRun()
            throws Exception {
        saveDefinition("cmmn", "loanCase",
                ModelingSeedDefinitions.CMMN_XML);
        saveDefinition("dmn", "loanDecision",
                ModelingSeedDefinitions.DMN_XML);

        JsonNode detail = postJson("/api/inspect/test-runs", INSPECTOR,
                "{\"type\":\"case\",\"definitionKey\":\"loanCase\","
                        + "\"variables\":{\"customerName\":\"An\"}}");
        String id = detail.path("id").asText();
        assertThat(detail.path("type").asText()).isEqualTo("case");
        assertThat(detail.path("diagram").size()).isGreaterThan(0);
        // Stage/step/sentry kinds + sentry entry/exit connectors.
        assertThat(detail.path("diagram").toString())
                .contains("\"kind\":\"stage\"")
                .contains("\"kind\":\"step\"")
                .contains("\"kind\":\"sentry\"")
                .contains("\"parentId\":\"reviewStage\"");
        assertThat(detail.path("connectors").toString())
                .contains("sentry-entry").contains("sentry-exit")
                .contains("\"sourceId\":\"approveLoan\"")
                .contains("\"targetId\":\"reviewLoan\"");
        assertThat(detail.path("variables").toString())
                .doesNotContain("_inspectTestRun");
        assertThat(detail.path("executionTree").size()).isGreaterThan(0);
        assertThat(detail.path("canPause").asBoolean()).isFalse();

        // OSS engine cannot suspend a case: clean 422, never fake.
        mvc.perform(as(post("/api/inspect/instances/case/" + id + "/step"),
                        INSPECTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"pause\"}"))
                .andExpect(status().isUnprocessableEntity());

        // Test set run: expected vs actual per assertion.
        performOk(as(org.springframework.test.web.servlet.request
                        .MockMvcRequestBuilders.put(
                                "/api/platform-api/test-models/inspectDmnTest"),
                        DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name":"Inspect DMN","targetType":"dmn",
                         "targetKey":"loanDecision",
                         "tests":[{"key":"t1",
                           "variables":{"salary":5000,"riskTier":"LOW"},
                           "assertions":[{"variable":"decision",
                             "operator":"equals","expected":"APPROVE"}]}]}
                        """));
        JsonNode models = performOk(
                as(get("/api/inspect/test-models"), INSPECTOR));
        assertThat(models.path("items").toString())
                .contains("inspectDmnTest");
        JsonNode result = postJson(
                "/api/inspect/test-models/inspectDmnTest/run", INSPECTOR,
                "{}");
        assertThat(result.path("tests").get(0).path("assertions")
                .get(0).path("expected").asText()).isEqualTo("APPROVE");
        assertThat(result.path("tests").get(0).path("assertions")
                .get(0).path("actual").asText()).isEqualTo("APPROVE");
        assertThat(result.path("status").asText()).isEqualTo("passed");

        JsonNode deleted = performOk(as(
                delete("/api/inspect/instances/case/" + id), INSPECTOR));
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
    }
}
