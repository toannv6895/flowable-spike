package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * Model types đợt 2 (dashboardComponent/notification/decisionService)
 * backend: authoring CRUD/versioned/409/tenant-404, dashboard
 * component catalog + data (source/queryModel/pinned), notification
 * preview/test-send/teams-422/template/trigger hooks + notification
 * task, decision service orchestration over real DMN (encapsulated ->
 * output, cycle 422) + BPMN/CMMN decision task, app-package order.
 */
// Governance fail-closed fixture: explicit designer-group legacy
// owner opt-in + isolated DB (shipped default is group:admin).
@SpringBootTest(properties = {"spike.form.files.directory=target/test-content-files",
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:govfix-modeltypes2;DB_CLOSE_DELAY=-1"})
class ModelTypesBatch2Test {

    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String READER = "access-forms,access-design";
    private static final String WORK = "access-forms";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private org.flowable.engine.HistoryService historyService;
    @Autowired
    private org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntime;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "mt2-" + System.nanoTime();
    private final String otherTenant = "mt2-other-" + System.nanoTime();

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

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private JsonNode performOk(
            AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        MvcResult result = mvc.perform(builder).andReturn();
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return json(result);
    }

    private JsonNode putJson(String path, String groups, String body)
            throws Exception {
        return performOk(as(put(path), groups)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode postJson(String path, String user, String groups,
                              String body) throws Exception {
        return performOk(as(post(path), user, groups, tenant)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode getJson(String path, String groups) throws Exception {
        return performOk(as(get(path), groups));
    }

    private void saveDefinition(String type, String key, String content,
                                String xml) throws Exception {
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

    /**
     * Assigns a model to an app with the registry version read back
     * (§7.3/§7.5): modeling-API saves already register bpmn/cmmn/dmn
     * at v1 in the default app, so a blind re-save conflicts (409);
     * a not-yet-registered model reads back as version 0.
     */
    private void assignModel(String type, String key,
                             String workspaceKey, String appKey)
            throws Exception {
        MvcResult existing = mvc.perform(as(
                get("/api/design/models/" + key).param("type", type),
                DESIGNER)).andReturn();
        int expectedVersion = existing.getResponse().getStatus() == 200
                ? json(existing).path("version").asInt() : 0;
        performOk(as(post("/api/design/models"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"%s","name":"%s","type":"%s",
                         "workspaceKey":"%s","appKey":"%s",
                         "refKey":"%s","expectedVersion":%d}
                        """.formatted(key, key, type, workspaceKey,
                        appKey, key, expectedVersion)));
    }

    private void saveDmn(String key) throws Exception {
        saveDefinition("dmn", key, "{}", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
                    id="defs-%s" name="%s" namespace="http://example/%s">
                  <decision id="riskScore" name="Risk Score">
                    <decisionTable id="riskScoreTable" hitPolicy="FIRST">
                      <input id="inSalary" label="Salary">
                        <inputExpression id="ieSalary" typeRef="number">
                          <text>salary</text>
                        </inputExpression>
                      </input>
                      <output id="outScore" label="Score" name="score"
                              typeRef="number"/>
                      <rule id="r1">
                        <inputEntry id="ie1"><text>&gt;= 1000</text></inputEntry>
                        <outputEntry id="oe1"><text>10</text></outputEntry>
                      </rule>
                      <rule id="r2">
                        <inputEntry id="ie2"><text>-</text></inputEntry>
                        <outputEntry id="oe2"><text>90</text></outputEntry>
                      </rule>
                    </decisionTable>
                  </decision>
                  <decision id="%s" name="%s">
                    <decisionTable id="mainTable" hitPolicy="FIRST">
                      <input id="inScore" label="Score">
                        <inputExpression id="ieScore" typeRef="number">
                          <text>score</text>
                        </inputExpression>
                      </input>
                      <output id="outApproved" label="Approved"
                              name="approved" typeRef="boolean"/>
                      <output id="outDecision" label="Decision"
                              name="decision" typeRef="string"/>
                      <rule id="r3">
                        <inputEntry id="ie3"><text>&lt; 50</text></inputEntry>
                        <outputEntry id="oe3"><text>true</text></outputEntry>
                        <outputEntry id="oe4"><text>"APPROVE"</text></outputEntry>
                      </rule>
                      <rule id="r4">
                        <inputEntry id="ie4"><text>-</text></inputEntry>
                        <outputEntry id="oe5"><text>false</text></outputEntry>
                        <outputEntry id="oe6"><text>"MANUAL"</text></outputEntry>
                      </rule>
                    </decisionTable>
                  </decision>
                </definitions>
                """.formatted(key, key, key, key, key));
    }

    // --- dashboardComponent ---

    @Test
    void dashboardComponentCatalogDataPinnedAndDelete409()
            throws Exception {
        JsonNode v1 = putJson(
                "/api/platform-api/dashboard-component-models/caseCount",
                DESIGNER, """
                {"name":"Case Count","type":"value","category":"case",
                 "inputParameters":[{"name":"status","label":"Status",
                   "type":"string","required":false}],
                 "configuration":{"source":"cases","aggregate":"count"},
                 "queryResultMapping":{"aggregationDefinitions":
                   [{"name":"count"}]},
                 "customField":{"keep":true}}
                """);
        assertThat(v1.path("version").asInt()).isEqualTo(1);
        assertThat(v1.path("content").path("customField").path("keep")
                .asBoolean()).isTrue();

        // Tenant isolation + catalog (Work gate).
        mvc.perform(as(get("/api/platform-api/dashboard-component-models"
                        + "/caseCount"), "olivia", DESIGNER, otherTenant))
                .andExpect(status().isNotFound());
        JsonNode catalog = getJson(
                "/api/platform-api/dashboard-component-definitions", WORK);
        assertThat(catalog.path("items").toString())
                .contains("caseCount", "loanCasesByStatus");

        JsonNode data = postJson("/api/platform-api/"
                        + "dashboard-component-definitions/caseCount/query",
                "olivia", WORK, "{\"parameters\":{}}");
        assertThat(data.path("type").asText()).isEqualTo("value");
        assertThat(data.has("value")).isTrue();

        // Query-model backed component + no-query 404 + required param.
        putJson("/api/platform-api/dashboard-component-models/loanTable",
                DESIGNER, """
                {"name":"Loan Table","type":"table","category":"case",
                 "queryModel":{"key":"loanCaseQuery"}}
                """);
        JsonNode table = postJson("/api/platform-api/"
                        + "dashboard-component-definitions/loanTable/query",
                "olivia", WORK, "{\"parameters\":{}}");
        assertThat(table.has("items")).isTrue();

        putJson("/api/platform-api/dashboard-component-models/noQuery",
                DESIGNER, """
                {"name":"No Query","type":"value","category":null,
                 "inputParameters":[{"name":"must","type":"string",
                   "required":true}]}
                """);
        mvc.perform(as(post("/api/platform-api/"
                                + "dashboard-component-definitions"
                                + "/noQuery/query"), WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{\"must\":\"x\"}}"))
                .andExpect(status().isNotFound());
        mvc.perform(as(post("/api/platform-api/"
                                + "dashboard-component-definitions"
                                + "/noQuery/query"), WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{}}"))
                .andExpect(status().isBadRequest());

        // Dashboard widget instance: pinned v1, then v2 -> updateAvailable.
        JsonNode dashboard = postJson("/api/dashboards", "olivia", WORK,
                """
                {"name":"MT2 Dash","widgets":[
                  {"id":"w1","type":"component","componentKey":"caseCount",
                   "pinnedVersion":1,"span":4,"title":"Cases"}]}
                """);
        String dashKey = dashboard.path("key").asText();
        assertThat(dashboard.path("widgets").get(0)
                .path("componentType").asText()).isEqualTo("value");
        assertThat(dashboard.path("widgets").get(0)
                .path("updateAvailable").asBoolean()).isFalse();

        putJson("/api/platform-api/dashboard-component-models/caseCount",
                DESIGNER, """
                {"name":"Case Count v2","type":"value","category":"case",
                 "configuration":{"source":"cases","aggregate":"count"}}
                """);
        JsonNode listed = getJson("/api/dashboards", WORK);
        JsonNode widget = null;
        for (JsonNode dash : listed) {
            if (dashKey.equals(dash.path("key").asText())) {
                widget = dash.path("widgets").get(0);
            }
        }
        assertThat(widget).isNotNull();
        assertThat(widget.path("resolvedVersion").asInt()).isEqualTo(1);
        assertThat(widget.path("latestVersion").asInt()).isEqualTo(2);
        assertThat(widget.path("updateAvailable").asBoolean()).isTrue();

        JsonNode instanceData = postJson("/api/dashboards/" + dashKey
                        + "/components/w1/query", "olivia", WORK, "{}");
        assertThat(instanceData.path("version").asInt()).isEqualTo(1);
        assertThat(instanceData.path("updateAvailable").asBoolean())
                .isTrue();

        // Delete blocked while the dashboard uses it.
        mvc.perform(as(delete("/api/platform-api/"
                        + "dashboard-component-models/caseCount"), DESIGNER))
                .andExpect(status().isConflict());

        // Dashboard leak fix: invisible dashboard update -> 404,
        // shared-but-not-owned -> 403.
        mvc.perform(as(put("/api/dashboards/" + dashKey), "mallory", WORK,
                        tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hijack\"}"))
                .andExpect(status().isNotFound());
        performOk(as(put("/api/dashboards/" + dashKey), WORK)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sharedGroups\":[\"access-forms\"]}"));
        mvc.perform(as(put("/api/dashboards/" + dashKey), "mallory", WORK,
                        tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hijack\"}"))
                .andExpect(status().isForbidden());
    }

    // --- notification ---

    @Test
    void notificationPreviewTestSendTeamsTemplateAndValidation()
            throws Exception {
        // Empty entries -> observed error code.
        MvcResult empty = mvc.perform(as(put(
                        "/api/platform-api/notification-models/emptyNote"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Empty\",\"entries\":[]}"))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(json(empty).path("errorCode").asText())
                .isEqualTo("missingNotificationEntries");

        // Credential field refused.
        mvc.perform(as(put("/api/platform-api/notification-models/credNote"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Cred","entries":[
                                  {"event":"custom","customEventKey":"x",
                                   "deliveryMethods":["email"],
                                   "recipients":["users"],
                                   "users":["olivia"],
                                   "smtpPassword":"plain"}]}
                                """))
                .andExpect(status().isBadRequest());

        putJson("/api/platform-api/notification-models/loanNote", DESIGNER,
                """
                {"name":"Loan Note",
                 "inputParameters":[{"name":"customerName",
                   "type":"string","required":true}],
                 "entries":[
                   {"event":"custom","customEventKey":"remind",
                    "deliveryMethods":["email"],"recipients":["users"],
                    "users":["olivia"],"groups":[],
                    "title":"Remind ${customerName}",
                    "body":"Body ${customerName}",
                    "titleSource":"text","bodySource":"text"},
                   {"event":"custom","customEventKey":"teamsOnly",
                    "deliveryMethods":["teams"],"recipients":["users"],
                    "users":["olivia"],"title":"T","body":"B"}]}
                """);

        int before = getJson("/api/notifications/emails", "access-forms,access-hub").size();
        JsonNode preview = postJson("/api/platform-api/notification-models"
                        + "/loanNote/preview", "olivia", READER,
                """
                {"event":"custom","customEventKey":"remind",
                 "variables":{"customerName":"An"}}
                """);
        assertThat(preview.path("items").get(0).path("title").asText())
                .isEqualTo("Remind An");
        assertThat(preview.path("items").get(0).path("status").asText())
                .isEqualTo("PREVIEW");
        assertThat(getJson("/api/notifications/emails", "access-forms,access-hub").size())
                .isEqualTo(before);

        JsonNode sent = postJson("/api/platform-api/notification-models"
                        + "/loanNote/test-send", "olivia", DESIGNER,
                """
                {"event":"custom","customEventKey":"remind",
                 "variables":{"customerName":"An"}}
                """);
        assertThat(sent.path("items").get(0).path("status").asText())
                .isEqualTo("QUEUED");
        JsonNode emails = getJson("/api/notifications/emails", "access-forms,access-hub");
        assertThat(emails.size()).isEqualTo(before + 1);
        assertThat(emails.get(0).path("notificationKey").asText())
                .isEqualTo("loanNote");
        assertThat(emails.get(0).path("subject").asText())
                .isEqualTo("Remind An");

        // Teams-only -> 422, missing required -> 400.
        mvc.perform(as(post("/api/platform-api/notification-models"
                                + "/loanNote/test-send"), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"event":"custom",
                                 "customEventKey":"teamsOnly",
                                 "variables":{"customerName":"An"}}
                                """))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(as(post("/api/platform-api/notification-models"
                                + "/loanNote/test-send"), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"event":"custom",
                                 "customEventKey":"remind","variables":{}}
                                """))
                .andExpect(status().isBadRequest());

        // Template body via text template model.
        String templateBody = mapper.writeValueAsString(Map.of(
                "name", "Note Template", "templateType", "text",
                "variations", List.of(Map.of(
                        "fileName", "note.txt",
                        "contentBase64", java.util.Base64.getEncoder()
                                .encodeToString(
                                        "Hello ${customerName}"
                                                .getBytes(
                                                        java.nio.charset
                                                                .StandardCharsets
                                                                .UTF_8))))));
        performOk(as(put("/api/platform-api/template-models/noteTemplate"),
                        DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(templateBody));
        putJson("/api/platform-api/notification-models/templateNote",
                DESIGNER, """
                {"name":"Template Note","entries":[
                  {"event":"custom","customEventKey":"hi",
                   "deliveryMethods":["email"],"recipients":["users"],
                   "users":["olivia"],"title":"Hi",
                   "titleSource":"text","bodySource":"template",
                   "templateKey":"noteTemplate"}]}
                """);
        JsonNode templatePreview = postJson(
                "/api/platform-api/notification-models/templateNote/preview",
                "olivia", READER, """
                {"event":"custom","customEventKey":"hi",
                 "variables":{"customerName":"Binh"}}
                """);
        assertThat(templatePreview.path("items").get(0).path("body")
                .asText()).isEqualTo("Hello Binh");
    }

    @Test
    void notificationTaskAndLifecycleHooks() throws Exception {
        putJson("/api/platform-api/notification-models/taskNote", DESIGNER,
                """
                {"name":"Task Note","entries":[
                  {"event":"taskCreated","deliveryMethods":["email"],
                   "recipients":["taskAssignee"],
                   "title":"Task for ${customerName}","body":"B"},
                  {"event":"custom","customEventKey":"ping",
                   "deliveryMethods":["email"],"recipients":["users"],
                   "users":["olivia"],
                   "title":"Ping ${customerName}","body":"B"}]}
                """);

        // BPMN: notification service task (custom ping) -> user task.
        // The instance variable notificationKey also binds taskCreated.
        saveDefinition("bpmn", "noteProcess", """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"notify","type":"serviceTask",
                   "props":{"notificationKey":"taskNote",
                            "customEventKey":"ping"}},
                  {"id":"review","type":"userTask",
                   "props":{"assignee":"olivia"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"notify"},
                          {"id":"f2","source":"notify","target":"review"},
                          {"id":"f3","source":"review","target":"end"}]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <process id="noteProcess" name="Note" isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="notify" name="Notify">
                      <extensionElements>
                        <sr:reference notificationKey="taskNote"
                                      customEventKey="ping"/>
                      </extensionElements>
                    </serviceTask>
                    <userTask id="review" name="Review"
                              flowable:assignee="olivia"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="notify"/>
                    <sequenceFlow id="f2" sourceRef="notify" targetRef="review"/>
                    <sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                  </process>
                </definitions>
                """);
        postJson("/api/modeling/definitions/bpmn/noteProcess/deploy",
                "olivia", DESIGNER, "{}");
        postJson("/api/modeling/definitions/bpmn/noteProcess/start",
                "olivia", DESIGNER, """
                {"variables":{"customerName":"Chi",
                              "notificationKey":"taskNote"}}
                """);
        // Notification triggers run on the after-commit executor
        // (prod-blocker 2026-12-23), so poll briefly for both.
        List<String> subjects = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            subjects.clear();
            getJson("/api/notifications/emails", "access-forms,access-hub")
                    .forEach(e -> subjects.add(e.path("subject").asText()));
            if (subjects.contains("Ping Chi")
                    && subjects.contains("Task for Chi")) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(subjects).contains("Ping Chi", "Task for Chi");

        // Delete blocked while the BPMN model references it.
        mvc.perform(as(delete(
                        "/api/platform-api/notification-models/taskNote"),
                        DESIGNER))
                .andExpect(status().isConflict());

        // CMMN: human task + notificationKey variable -> taskCreated.
        saveDefinition("cmmn", "noteCase", """
                {"nodes":[{"id":"main","type":"humanTask",
                           "props":{"assignee":"olivia"}}],
                 "edges":[],"sentries":[],"caseProps":{}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="noteCase" name="Note Case">
                    <cmmn:casePlanModel id="plan" name="Plan"
                                        autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:humanTask id="main" name="Main"
                                      flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """);
        // Deploy is deliberate and separate from CMMN start.
        postJson("/api/modeling/definitions/cmmn/noteCase/deploy",
                "olivia", DESIGNER, "{}");
        postJson("/api/modeling/definitions/cmmn/noteCase/start",
                "olivia", DESIGNER, """
                {"variables":{"customerName":"Dung",
                              "notificationKey":"taskNote"}}
                """);
        List<String> subjectsAfter = new ArrayList<>();
        long cmmnDeadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < cmmnDeadline) {
            subjectsAfter.clear();
            getJson("/api/notifications/emails", "access-forms,access-hub")
                    .forEach(e -> subjectsAfter.add(
                            e.path("subject").asText()));
            if (subjectsAfter.contains("Task for Dung")) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(subjectsAfter).contains("Task for Dung");
    }

    // --- decisionService ---

    @Test
    void decisionServiceOrchestrationAndTasks() throws Exception {
        saveDmn("creditDecision");

        // Empty / unlinked validation codes.
        MvcResult empty = mvc.perform(as(put(
                        "/api/platform-api/decision-service-models/emptySvc"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Empty\"}"))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(json(empty).path("errorCode").asText())
                .isEqualTo("noDecisionService");
        MvcResult unlinked = mvc.perform(as(put(
                        "/api/platform-api/decision-service-models/unlinkedSvc"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Unlinked","outputDecisions":[{}]}
                                """))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(json(unlinked).path("errorCode").asText())
                .isEqualTo("decisionWithoutDecisionTable");

        // Encapsulated sub-decision (riskScore) -> output main decision.
        putJson("/api/platform-api/decision-service-models/creditService",
                DESIGNER, """
                {"name":"Credit Service",
                 "encapsulatedDecisions":[
                   {"decisionKey":"creditDecision",
                    "decisionId":"riskScore",
                    "inputMappings":[{"source":"salary",
                                      "target":"salary"}],
                    "outputMappings":[{"source":"score",
                                       "target":"score"}]}],
                 "outputDecisions":[
                   {"decisionKey":"creditDecision",
                    "inputMappings":[{"source":"score",
                                      "target":"score"}]}],
                 "stencil":{"id":"ExpandedDecisionService"}}
                """);
        JsonNode evaluated = postJson("/api/platform-api/"
                        + "decision-service-models/creditService/evaluate",
                "olivia", WORK, "{\"variables\":{\"salary\":2000}}");
        assertThat(evaluated.path("outputs").path("approved").asBoolean())
                .isTrue();
        assertThat(evaluated.path("outputs").path("decision").asText())
                .isEqualTo("APPROVE");
        assertThat(evaluated.path("steps").size()).isEqualTo(2);
        assertThat(evaluated.path("steps").get(0).path("decisionId")
                .asText()).isEqualTo("riskScore");

        JsonNode low = postJson("/api/platform-api/"
                        + "decision-service-models/creditService/evaluate",
                "olivia", WORK, "{\"variables\":{\"salary\":100}}");
        assertThat(low.path("outputs").path("decision").asText())
                .isEqualTo("MANUAL");

        // Unknown field round-trip + tenant isolation.
        JsonNode model = getJson("/api/platform-api/decision-service-models"
                + "/creditService", READER);
        assertThat(model.path("content").path("stencil").path("id")
                .asText()).isEqualTo("ExpandedDecisionService");
        mvc.perform(as(get("/api/platform-api/decision-service-models"
                        + "/creditService"), "olivia", DESIGNER,
                        otherTenant))
                .andExpect(status().isNotFound());

        // Cycle/duplicate -> 422 at PUT (wave2 dmn-qa-adversarial-8),
        // not discovered at evaluate.
        mvc.perform(as(put("/api/platform-api/decision-service-models"
                                + "/cycleService"), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                {"name":"Cycle",
                 "encapsulatedDecisions":[
                   {"decisionKey":"creditDecision",
                    "decisionId":"riskScore",
                    "inputMappings":[{"source":"b","target":"salary"}],
                    "outputMappings":[{"source":"score","target":"a"}]},
                   {"decisionKey":"creditDecision",
                    "decisionId":"riskScore",
                    "inputMappings":[{"source":"a","target":"salary"}],
                    "outputMappings":[{"source":"score","target":"b"}]}],
                 "outputDecisions":[{"decisionKey":"creditDecision"}]}
                """))
                .andExpect(status().isUnprocessableEntity());

        // BPMN DMN task with decisionServiceKey (excludes table).
        saveDefinition("bpmn", "creditProcess", """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"decide","type":"dmnTask",
                   "props":{"decisionServiceKey":"creditService"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"decide"},
                          {"id":"f2","source":"decide","target":"end"}]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <process id="creditProcess" name="Credit"
                           isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="decide" name="Decide"
                                 flowable:type="dmn">
                      <extensionElements>
                        <sr:reference decisionServiceKey="creditService"/>
                        <flowable:field name="decisionTableReferenceKey">
                          <flowable:string>creditDecision</flowable:string>
                        </flowable:field>
                      </extensionElements>
                    </serviceTask>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="decide"/>
                    <sequenceFlow id="f2" sourceRef="decide" targetRef="end"/>
                  </process>
                </definitions>
                """);
        postJson("/api/modeling/definitions/bpmn/creditProcess/deploy",
                "olivia", DESIGNER, "{}");
        JsonNode started = postJson(
                "/api/modeling/definitions/bpmn/creditProcess/start",
                "olivia", DESIGNER, "{\"variables\":{\"salary\":2000}}");
        String processId = started.path("processInstanceId").asText();
        if (processId.isBlank()) {
            processId = started.path("id").asText();
        }
        assertThat(processId).isNotBlank();
        var historic = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(processId)
                .includeProcessVariables().singleResult();
        assertThat(historic).isNotNull();
        assertThat(historic.getProcessVariables().get("decision"))
                .isEqualTo("APPROVE");

        // CMMN decision task with decisionServiceKey.
        saveDefinition("cmmn", "creditCase", """
                {"nodes":[
                  {"id":"decide","type":"decisionTask",
                   "props":{"decisionServiceKey":"creditService"}},
                  {"id":"main","type":"humanTask",
                   "props":{"assignee":"olivia"}}],
                 "edges":[],"sentries":[],"caseProps":{}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="creditCase" name="Credit Case">
                    <cmmn:casePlanModel id="plan" name="Plan"
                                        autoComplete="false">
                      <cmmn:planItem id="pi_decide" definitionRef="decide"/>
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:decisionTask id="decide" name="Decide">
                        <cmmn:extensionElements>
                          <sr:reference decisionServiceKey="creditService"/>
                        </cmmn:extensionElements>
                      </cmmn:decisionTask>
                      <cmmn:humanTask id="main" name="Main"
                                      flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """);
        // Deploy is deliberate and separate from CMMN start; deploy
        // first (also proves the decision-service reference validates:
        // creditService + its packaged creditDecision exist here).
        postJson("/api/modeling/definitions/cmmn/creditCase/deploy",
                "olivia", DESIGNER, "{}");
        JsonNode caseStarted = postJson(
                "/api/modeling/definitions/cmmn/creditCase/start",
                "olivia", DESIGNER, "{\"variables\":{\"salary\":2000}}");
        String caseId = caseStarted.path("caseInstanceId").asText();
        assertThat(cmmnRuntime.getVariables(caseId).get("decision"))
                .isEqualTo("APPROVE");

        // Delete blocked while BPMN/CMMN reference it.
        mvc.perform(as(delete("/api/platform-api/decision-service-models"
                        + "/creditService"), DESIGNER))
                .andExpect(status().isConflict());
    }

    // --- app package order ---

    @Test
    void appPackageOrderBatch2() throws Exception {
        saveDmn("pkgDecision");
        performOk(as(post("/api/design/workspaces"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"key\":\"pws2\",\"name\":\"WS2\"}"));
        performOk(as(post("/api/design/apps"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"papp2","name":"App2","workspaceKey":"pws2"}
                        """));
        putJson("/api/platform-api/notification-models/pkgNote", DESIGNER,
                """
                {"name":"Pkg Note","entries":[
                  {"event":"custom","customEventKey":"x",
                   "deliveryMethods":["email"],"recipients":["users"],
                   "users":["olivia"],"title":"T","body":"B"}]}
                """);
        putJson("/api/platform-api/dashboard-component-models/pkgComp",
                DESIGNER, """
                {"name":"Pkg Comp","type":"value","category":"case",
                 "configuration":{"source":"cases"}}
                """);
        putJson("/api/platform-api/decision-service-models/pkgService",
                DESIGNER, """
                {"name":"Pkg Service",
                 "outputDecisions":[{"decisionKey":"pkgDecision"}]}
                """);
        saveDefinition("bpmn", "pkgProcess", """
                {"nodes":[{"id":"start","type":"startEvent","props":{}},
                          {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"end"}]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <process id="pkgProcess" name="Pkg" isExecutable="true">
                    <startEvent id="start"/><endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="end"/>
                  </process>
                </definitions>
                """);
        for (String[] model : List.of(
                new String[]{"bpmn", "pkgProcess"},
                new String[]{"decisionService", "pkgService"},
                new String[]{"dmn", "pkgDecision"},
                new String[]{"dashboardComponent", "pkgComp"},
                new String[]{"notification", "pkgNote"})) {
            assignModel(model[0], model[1], "pws2", "papp2");
        }
        JsonNode deployed = postJson(
                "/api/design/apps/papp2/package/deploy", "olivia",
                DESIGNER, "{\"workspaceKey\":\"pws2\"}");
        assertThat(deployed.path("status").asText())
                .isEqualTo("DEPLOYED");
        List<String> order = new ArrayList<>();
        deployed.path("models").forEach(
                entry -> order.add(entry.path("type").asText()));
        assertThat(order).containsExactly("notification",
                "dashboardComponent", "dmn", "decisionService", "bpmn");
    }
}
