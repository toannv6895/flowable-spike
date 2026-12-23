package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Wave-1 hub-audit regression: process scoped trail contains
 * process/created, terminate + variable edits land on the scoped
 * trail, audit reads reject an empty identity, creatorId cannot be
 * forged, malformed date/format is 400, CSV export neutralises
 * formulas and honours q, Hub variable edit + jobs bulk validation.
 */
@SpringBootTest
class HubAuditWave1RegressionTest {

    private static final String HUB = "access-forms,access-hub";

    @Autowired WebApplicationContext context;
    @Autowired RepositoryService repositoryService;
    @Autowired RuntimeService runtimeService;
    @Autowired TaskService taskService;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "army-hub-audit-dev-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void scopedTrailAndAuditHardening() throws Exception {
        String processKey = "armyHubProc" + suffix;
        deployProcess(processKey);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant).start();

        // runtime-1: process/created scoped by processInstanceId.
        JsonNode trail = ok(get("/api/work/audit-trail")
                .param("scopeType", "bpmn")
                .param("scopeId", process.getId()), HUB);
        assertThat(trail.toString()).contains("\"type\":\"process\"")
                .contains("\"subType\":\"created\"");

        // ui-1 + runtime-2: variable set/delete via Hub, on trail.
        // Writes echo the version token read from the detail
        // (optimistic lock; "absent" when creating) -- a tokenless
        // overwrite/delete is a 409, never a silent overwrite.
        JsonNode detail = ok(get("/api/hub/instances/process/"
                + process.getId()), HUB);
        String amountToken = detail.path("variableVersions")
                .path("amount").asText("absent");
        JsonNode afterSet = ok(post("/api/hub/instances/process/"
                + process.getId() + "/variables"), HUB,
                "{\"action\":\"set\",\"name\":\"amount\",\"value\":42,"
                        + "\"expectedVersion\":\"" + amountToken + "\"}");
        assertThat(afterSet.path("variables").path("amount").asLong())
                .isEqualTo(42);
        String setToken = afterSet.path("variableVersions")
                .path("amount").asText();
        assertThat(setToken).isNotBlank();
        JsonNode afterDelete = ok(post("/api/hub/instances/process/"
                + process.getId() + "/variables"), HUB,
                "{\"action\":\"delete\",\"name\":\"amount\","
                        + "\"expectedVersion\":\"" + setToken + "\"}");
        assertThat(afterDelete.path("variables").has("amount")).isFalse();
        trail = ok(get("/api/work/audit-trail")
                .param("scopeType", "bpmn")
                .param("scopeId", process.getId()), HUB);
        assertThat(trail.toString()).contains("\"type\":\"variable\"");

        // runtime-2: terminate lands on the scoped trail.
        ok(post("/api/hub/instances/process/" + process.getId()
                + "/actions"), HUB,
                "{\"action\":\"terminate\",\"reason\":\"wave1\"}");
        trail = ok(get("/api/work/audit-trail")
                .param("scopeType", "bpmn")
                .param("scopeId", process.getId()), HUB);
        assertThat(trail.toString()).contains("\"subType\":\"terminated\"");

        // adversarial-1: empty identity cannot read/export audit.
        mvc.perform(get("/api/audit/search"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/audit/export"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/audit/stats"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/work/audit-trail")
                        .param("scopeType", "bpmn")
                        .param("scopeId", process.getId()))
                .andExpect(status().isForbidden());

        // adversarial-2: forged creatorId is replaced by the caller.
        JsonNode created = created(post("/api/work/audit-trail"), HUB,
                "{\"scopeType\":\"custom\",\"scopeId\":\"army-"
                        + suffix + "\",\"type\":\"note\","
                        + "\"creationType\":\"user\","
                        + "\"creatorId\":\"forged-ceo\","
                        + "\"content\":\"=2+5 army\"}");
        assertThat(created.path("creatorId").asText()).isEqualTo("olivia");

        // regression adversarial-1 (round 2): omitting creationType
        // attributes the caller; explicit system is rejected, a
        // REST caller can never mint an anonymous system entry.
        JsonNode omitted = created(post("/api/work/audit-trail"), HUB,
                "{\"scopeType\":\"custom\",\"scopeId\":\"army-"
                        + suffix + "\",\"type\":\"note\","
                        + "\"content\":\"army-hub-audit-dev-r2 omit\"}");
        assertThat(omitted.path("creationType").asText())
                .isEqualTo("user");
        assertThat(omitted.path("creatorId").asText())
                .isEqualTo("olivia");
        assertThat(omitted.path("outcome").asText())
                .isEqualTo("SUCCESS");
        mvc.perform(as(post("/api/work/audit-trail"), HUB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"custom\","
                                + "\"scopeId\":\"army-" + suffix
                                + "\",\"type\":\"note\","
                                + "\"creationType\":\"system\"}"))
                .andExpect(status().isBadRequest());

        // regression adversarial-2 (round 2): a failed Hub action
        // on the scoped trail carries outcome=FAILURE, distinct
        // from events that actually happened.
        mvc.perform(as(post("/api/hub/instances/case/missing-"
                        + suffix + "/actions"), HUB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"suspend\"}"))
                .andExpect(status().is4xxClientError());
        JsonNode failedTrail = ok(get("/api/work/audit-trail")
                .param("scopeType", "cmmn")
                .param("scopeId", "missing-" + suffix), HUB);
        assertThat(failedTrail.toString())
                .contains("\"subType\":\"suspend\"")
                .contains("\"outcome\":\"FAILURE\"");

        // adversarial-6: malformed date / format is 400, not widened.
        mvc.perform(as(get("/api/audit/search").param("from", "garbage"),
                        HUB)).andExpect(status().isBadRequest());
        mvc.perform(as(get("/api/audit/export").param("from", "garbage"),
                        HUB)).andExpect(status().isBadRequest());
        mvc.perform(as(get("/api/audit/export").param("format", "xml"),
                        HUB)).andExpect(status().isBadRequest());

        // adversarial-7+8: export honours q, formula cell neutralised.
        String csv = mvc.perform(as(get("/api/audit/export")
                        .param("format", "csv").param("q", "2+5 army"),
                        HUB))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(csv).contains("'=2+5 army")
                .doesNotContain("\n\"=2+5");

        // ui-2 backend: bulk validation.
        mvc.perform(as(post("/api/hub/jobs/bulk"), HUB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"retry\",\"items\":[]}"))
                .andExpect(status().isBadRequest());
        JsonNode bulk = ok(post("/api/hub/jobs/bulk"), HUB,
                "{\"action\":\"delete\",\"items\":[{\"engine\":\"bpmn\","
                        + "\"kind\":\"timer\",\"id\":\"missing-" + suffix
                        + "\"}]}");
        assertThat(bulk.path("succeeded").asInt()).isZero();
        assertThat(bulk.path("failed").asInt()).isEqualTo(1);
    }

    @Test
    void ghostScopeWriteCommentAuditAndErrorShape() throws Exception {
        // runtime-1 (đợt mới): ghi vào engine scope không tồn tại
        // là 404 như GET, không tạo entry mồ côi.
        for (String scopeType : new String[] {"cmmn", "bpmn", "task"}) {
            String ghost = "ghost-" + scopeType + "-" + suffix;
            mvc.perform(as(post("/api/work/audit-trail"), HUB)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"scopeType\":\"" + scopeType
                                    + "\",\"scopeId\":\"" + ghost
                                    + "\",\"type\":\"note\","
                                    + "\"content\":\"x\"}"))
                    .andExpect(status().isNotFound());
            mvc.perform(as(get("/api/work/audit-trail")
                            .param("scopeType", scopeType)
                            .param("scopeId", ghost), HUB))
                    .andExpect(status().isNotFound());
        }

        // runtime-2 (đợt mới): comment trên task vào audit search
        // + scoped trail của process.
        String processKey = "armyHubComment" + suffix;
        deployProcess(processKey);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant).start();
        String taskId = taskService.createTaskQuery()
                .processInstanceId(process.getId()).singleResult().getId();
        String marker = "army-hub-audit-comment-" + suffix;
        ok(post("/api/work/tasks/" + taskId + "/comments"), HUB,
                "{\"message\":\"" + marker + "\"}");
        JsonNode search = ok(get("/api/audit/search")
                .param("q", marker), HUB);
        assertThat(search.toString()).contains("comment.create")
                .contains(marker);
        JsonNode trail = ok(get("/api/work/audit-trail")
                .param("scopeType", "bpmn")
                .param("scopeId", process.getId()), HUB);
        assertThat(trail.toString())
                .contains("\"type\":\"comment\"")
                .contains("\"subType\":\"create\"");

        // adversarial-2 (đợt mới): một contract lỗi duy nhất
        // {errorCode, message} cho audit/app-logs/hub.
        for (String path : new String[] {"/api/audit/search",
                "/api/audit/export", "/api/hub/app-logs",
                "/api/hub/overview"}) {
            String body = mvc.perform(get(path)
                            .header("X-User", "nobody")
                            .header("X-Tenant", tenant)
                            .header("X-Groups", ""))
                    .andExpect(status().isForbidden()).andReturn()
                    .getResponse().getContentAsString();
            JsonNode error = mapper.readTree(body);
            assertThat(error.hasNonNull("errorCode")).isTrue();
            assertThat(error.hasNonNull("message")).isTrue();
            assertThat(error.has("timestamp")).isFalse();
            assertThat(error.has("path")).isFalse();
        }
    }

    private void deployProcess(String key) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="review" name="Review"
                        flowable:assignee="olivia"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key, key);
        repositoryService.createDeployment().tenantId(tenant)
                .name(key).addString(key + ".bpmn20.xml", xml).deploy();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups) throws Exception {
        return ok(builder, groups, null);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String body) throws Exception {
        var request = as(builder, groups);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        String text = mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(text);
    }

    private JsonNode created(AbstractMockHttpServletRequestBuilder builder,
                             String groups, String body) throws Exception {
        String text = mvc.perform(as(builder, groups)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return mapper.readTree(text);
    }
}
