package com.example.spike.audit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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

/**
 * AuditTask stencil runtime: BPMN service task and CMMN task with
 * sr:reference auditTask/auditType write scoped audit entries read
 * back through GET /api/work/audit-trail (scope/subScope/definition,
 * type/subType, ${var} content + typed payload, category in payload,
 * creator from initiator, correlation from business key, missing
 * variable and secret redaction never fail the flow), deploy 422
 * when auditType is missing, tenant isolation 404.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class AuditTaskBackendTest {

    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String WORK = "access-forms";

    @Autowired WebApplicationContext context;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "atask-" + System.nanoTime();
    private final String otherTenant = "atask-other-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void bpmnAuditTaskWritesScopedEntry() throws Exception {
        String key = "auditProcess" + suffix;
        saveDefinition("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"auditLoan","type":"auditTask","props":{
                    "auditType":"approval","auditSubType":"approved",
                    "auditContent":"Approved ${customerName} ${missingVar}",
                    "auditCategory":"loan",
                    "auditPayload":"amount=${amount}; status; apiKey=${apiKey}"}},
                  {"id":"review","type":"userTask",
                   "props":{"assignee":"olivia"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"auditLoan"},
                          {"id":"f2","source":"auditLoan","target":"review"},
                          {"id":"f3","source":"review","target":"end"}]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="Audit" isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="auditLoan" name="Audit loan">
                      <extensionElements>
                        <sr:reference auditTask="true" auditType="approval"
                            auditSubType="approved"
                            auditContent="Approved ${customerName} ${missingVar}"
                            auditCategory="loan"
                            auditPayload="amount=${amount}; status; apiKey=${apiKey}"/>
                      </extensionElements>
                    </serviceTask>
                    <userTask id="review" name="Review"
                              flowable:assignee="olivia"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="auditLoan"/>
                    <sequenceFlow id="f2" sourceRef="auditLoan" targetRef="review"/>
                    <sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key));
        postJson("/api/modeling/definitions/bpmn/" + key + "/deploy",
                DESIGNER, tenant, "{}");
        JsonNode started = postJson(
                "/api/modeling/definitions/bpmn/" + key + "/start",
                DESIGNER, tenant, """
                {"variables":{"businessKey":"loan-%s",
                  "customerName":"Chi","amount":1500,"status":"APPROVED",
                  "apiKey":"should-not-leak","initiator":"alice"}}
                """.formatted(suffix));
        String processId = started.path("processInstanceId").asText();
        if (processId.isBlank()) {
            processId = started.path("id").asText();
        }
        assertThat(processId).isNotBlank();

        JsonNode trail = trail("bpmn", processId, tenant);
        // Generic process-created + task-created entries surround the
        // auditTask entry; select it by type.
        assertThat(trail.path("total").asLong()).isEqualTo(3);
        JsonNode entry = entryOfType(trail, "approval", "auditLoan");
        assertThat(entry.path("scopeType").asText()).isEqualTo("bpmn");
        assertThat(entry.path("scopeId").asText()).isEqualTo(processId);
        assertThat(entry.path("subScopeId").asText()).isEqualTo("auditLoan");
        assertThat(entry.path("scopeDefinitionId").asText()).isEqualTo(key);
        assertThat(entry.path("type").asText()).isEqualTo("approval");
        assertThat(entry.path("subType").asText()).isEqualTo("approved");
        // Missing variable resolves empty, flow does not fail.
        assertThat(entry.path("content").asText()).isEqualTo("Approved Chi ");
        assertThat(entry.path("creationType").asText()).isEqualTo("user");
        assertThat(entry.path("creatorId").asText()).isEqualTo("alice");
        assertThat(entry.path("correlationId").asText())
                .isEqualTo("loan-" + suffix);
        JsonNode payload = entry.path("payload");
        assertThat(payload.path("amount").asInt()).isEqualTo(1500);
        assertThat(payload.path("status").asText()).isEqualTo("APPROVED");
        assertThat(payload.path("category").asText()).isEqualTo("loan");
        assertThat(payload.path("apiKey").asText()).isEqualTo("[redacted]");

        // Tenant isolation: other tenant sees scope-not-found.
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "bpmn")
                        .param("scopeId", processId)
                        .param("includePayload", "true"),
                WORK, otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("auditTrailScopeNotFound"));
    }

    @Test
    void cmmnAuditTaskWritesScopedEntry() throws Exception {
        String key = "auditCase" + suffix;
        saveDefinition("cmmn", key, """
                {"nodes":[
                  {"id":"auditCaseTask","type":"auditTask","props":{
                    "auditType":"case","auditSubType":"opened",
                    "auditContent":"Case for ${customerName}",
                    "auditPayload":"amount=${amount}; note=Opened ${customerName}"}},
                  {"id":"main","type":"humanTask",
                   "props":{"assignee":"olivia"}}],
                 "edges":[],"sentries":[],"caseProps":{}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Audit Case">
                    <cmmn:casePlanModel id="plan" name="Plan"
                                        autoComplete="false">
                      <cmmn:planItem id="pi_audit" definitionRef="auditCaseTask"/>
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:task id="auditCaseTask" name="Audit case" flowable:type="java"
                                      flowable:delegateExpression="${auditTask}">
                        <cmmn:extensionElements>
                          <sr:reference auditTask="true" auditType="case"
                              auditSubType="opened"
                              auditContent="Case for ${customerName}"
                              auditPayload="amount=${amount}; note=Opened ${customerName}"/>
                        </cmmn:extensionElements>
                      </cmmn:task>
                      <cmmn:humanTask id="main" name="Main"
                                      flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key));
        // Start never deploys implicitly (fail-closed 409 when the
        // model was only saved): deploy first, like the BPMN case.
        postJson("/api/modeling/definitions/cmmn/" + key + "/deploy",
                DESIGNER, tenant, "{}");
        JsonNode started = postJson(
                "/api/modeling/definitions/cmmn/" + key + "/start",
                DESIGNER, tenant, """
                {"variables":{"customerName":"Dung","amount":2000,
                              "correlationId":"corr-%s"}}
                """.formatted(suffix));
        String caseId = started.path("caseInstanceId").asText();
        assertThat(caseId).isNotBlank();

        JsonNode trail = trail("cmmn", caseId, tenant);
        // D5+D6 merged: exact trail size and exactly one entry for
        // the audit task (no duplicate audit write).
        assertThat(trail.path("total").asLong()).isEqualTo(3);
        java.util.List<JsonNode> auditEntries = new java.util.ArrayList<>();
        trail.path("items").forEach(item -> {
            if ("auditCaseTask".equals(item.path("subScopeId").asText())) {
                auditEntries.add(item);
            }
        });
        assertThat(auditEntries).hasSize(1);
        JsonNode entry = entryOfType(trail, "case", "auditCaseTask");
        assertThat(entry.path("scopeType").asText()).isEqualTo("cmmn");
        assertThat(entry.path("scopeId").asText()).isEqualTo(caseId);
        assertThat(entry.path("subScopeId").asText())
                .isEqualTo("auditCaseTask");
        assertThat(entry.path("scopeDefinitionId").asText()).isEqualTo(key);
        assertThat(entry.path("type").asText()).isEqualTo("case");
        assertThat(entry.path("subType").asText()).isEqualTo("opened");
        assertThat(entry.path("content").asText())
                .isEqualTo("Case for Dung");
        // Case start injects the initiator variable: user entry.
        assertThat(entry.path("creationType").asText()).isEqualTo("user");
        assertThat(entry.path("creatorId").asText()).isEqualTo("olivia");
        assertThat(entry.path("correlationId").asText())
                .isEqualTo("corr-" + suffix);
        assertThat(entry.path("payload").path("amount").asInt())
                .isEqualTo(2000);
        assertThat(entry.path("payload").path("note").asText())
                .isEqualTo("Opened Dung");

        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "cmmn")
                        .param("scopeId", caseId)
                        .param("includePayload", "true"),
                WORK, otherTenant))
                .andExpect(status().isNotFound());
    }

    @Test
    void deployWithoutAuditTypeIs422() throws Exception {
        String key = "auditBad" + suffix;
        saveDefinition("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"auditLoan","type":"auditTask","props":{}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"auditLoan"},
                          {"id":"f2","source":"auditLoan","target":"end"}]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="Bad" isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="auditLoan" name="Audit">
                      <extensionElements>
                        <sr:reference auditTask="true"/>
                      </extensionElements>
                    </serviceTask>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="auditLoan"/>
                    <sequenceFlow id="f2" sourceRef="auditLoan" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key));
        MvcResult result = mvc.perform(as(post(
                        "/api/modeling/definitions/bpmn/" + key + "/deploy"),
                DESIGNER, tenant)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnprocessableEntity()).andReturn();
        assertThat(result.getResponse().getContentAsString())
                .contains("audit type");
    }

    private JsonNode entryOfType(JsonNode trail, String type,
                                 String subScopeId) {
        for (JsonNode item : trail.path("items")) {
            if (type.equals(item.path("type").asText())
                    && subScopeId.equals(
                            item.path("subScopeId").asText())) {
                return item;
            }
        }
        throw new AssertionError("No audit entry type " + type
                + " in " + trail);
    }

    private JsonNode trail(String scopeType, String scopeId,
                           String tenantId) throws Exception {
        return performOk(as(get("/api/work/audit-trail")
                .param("scopeType", scopeType)
                .param("scopeId", scopeId)
                .param("includePayload", "true"), WORK, tenantId));
    }

    private void saveDefinition(String type, String key, String content,
                                String xml) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree(content));
        body.put("xml", xml);
        performOk(as(post("/api/modeling/definitions"), DESIGNER, tenant)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode postJson(String path, String groups, String tenantId,
                              String body) throws Exception {
        return performOk(as(post(path), groups, tenantId)
                .contentType(MediaType.APPLICATION_JSON).content(body));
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

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups,
            String tenantId) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }
}
