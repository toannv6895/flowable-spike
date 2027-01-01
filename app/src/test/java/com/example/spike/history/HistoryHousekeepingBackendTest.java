package com.example.spike.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Batch D backend: historic activity/plan-item/variables with tenant
 * isolation + pagination, DMN decision audit written by
 * decisionService/direct DMN evaluate and read back (redacted),
 * per-model history level applied at deploy, housekeeping
 * config/dry-run/run/monitor deleting completed instances with
 * audit/document/comment/index/decision rows (other tenant
 * untouched), and the domain-event trend aggregation.
 */
@SpringBootTest(properties =
        "spike.form.files.directory=target/test-content-files")
class HistoryHousekeepingBackendTest {

    private static final String WORK = "access-forms";
    private static final String HUB = "access-forms,access-hub";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";

    @Autowired WebApplicationContext context;
    @Autowired RepositoryService repositoryService;
    @Autowired RuntimeService runtimeService;
    @Autowired TaskService taskService;
    @Autowired HistoryService historyService;
    @Autowired CmmnRepositoryService cmmnRepositoryService;
    @Autowired CmmnRuntimeService cmmnRuntimeService;
    @Autowired CmmnTaskService cmmnTaskService;
    @Autowired CmmnHistoryService cmmnHistoryService;
    @Autowired ContentItemRepository contentItems;
    @Autowired JdbcTemplate jdbc;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "hist-" + System.nanoTime();
    private final String otherTenant = "hist-other-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void historicActivityPlanItemVariablesAndTenantIsolation()
            throws Exception {
        String processKey = "histProc" + suffix;
        String caseKey = "histCase" + suffix;
        deployProcess(processKey, tenant);
        deployCase(caseKey, tenant);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant)
                .variable("customerName", "Hist Alice")
                .variable("apiToken", "should-not-leak").start();
        var task = taskService.createTaskQuery()
                .processInstanceId(process.getId()).singleResult();
        taskService.complete(task.getId());
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(caseKey).tenantId(tenant)
                .variable("customerName", "Hist Bob").start();
        var caseTask = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstance.getId()).singleResult();
        cmmnTaskService.complete(caseTask.getId());

        JsonNode activities = ok(get("/api/work/process-instances/"
                + process.getId() + "/history/activities"), WORK, tenant);
        assertThat(activities.path("total").asLong())
                .isGreaterThanOrEqualTo(3);
        assertThat(activities.path("items").toString())
                .contains("\"activityId\":\"review\"")
                .contains("\"assignee\":\"olivia\"")
                .contains("durationInMillis");
        JsonNode page = ok(get("/api/work/process-instances/"
                + process.getId() + "/history/activities")
                .param("start", "0").param("size", "2"), WORK, tenant);
        assertThat(page.path("items").size()).isEqualTo(2);
        assertThat(page.path("size").asInt()).isEqualTo(2);

        JsonNode planItems = ok(get("/api/work/case-instances/"
                + caseInstance.getId() + "/history/plan-items"),
                WORK, tenant);
        assertThat(planItems.path("total").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(planItems.path("items").toString())
                .contains("main").contains("state");

        JsonNode variables = ok(get("/api/work/process-instances/"
                + process.getId() + "/history/variables"), WORK, tenant);
        assertThat(variables.path("items").toString())
                .contains("Hist Alice").doesNotContain("should-not-leak");

        // Other tenant reads as 404; no access-forms is 403.
        mvc.perform(as(get("/api/work/process-instances/"
                        + process.getId() + "/history/activities"),
                        "olivia", WORK, otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/work/case-instances/"
                        + caseInstance.getId() + "/history/plan-items"),
                        "olivia", WORK, otherTenant))
                .andExpect(status().isNotFound());
        // Approver role (system group approvers) is a Work
        // participant by design; a plain users group is refused.
        mvc.perform(as(get("/api/work/process-instances/"
                        + process.getId() + "/history/activities"),
                        "olivia", "approvers", tenant))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/work/process-instances/"
                        + process.getId() + "/history/activities"),
                        "olivia", "users", tenant))
                .andExpect(status().isForbidden());
    }

    @Test
    void decisionAuditWrittenByDecisionServiceAndDmnEvaluate()
            throws Exception {
        String dmnKey = "histDecision" + suffix;
        String serviceKey = "histService" + suffix;
        String processKey = "histDecProc" + suffix;
        saveDmn(dmnKey);
        deployProcess(processKey, tenant);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant).start();
        ok(put("/api/platform-api/decision-service-models/" + serviceKey),
                DESIGNER, tenant,
                "{\"name\":\"Hist Service\",\"outputDecisions\":["
                        + "{\"decisionKey\":\"" + dmnKey + "\"}]}");
        JsonNode evaluated = ok(post("/api/platform-api/"
                        + "decision-service-models/" + serviceKey
                        + "/evaluate"), WORK, tenant,
                "{\"variables\":{\"salary\":2000,"
                        + "\"password\":\"p@ss\"},"
                        + "\"processInstanceId\":\"" + process.getId()
                        + "\"}");
        assertThat(evaluated.path("outputs").path("approved").asBoolean())
                .isTrue();

        JsonNode decisions = ok(get("/api/work/decisions")
                .param("processInstanceId", process.getId()), WORK, tenant);
        assertThat(decisions.path("total").asLong())
                .isGreaterThanOrEqualTo(1);
        JsonNode row = decisions.path("items").get(0);
        assertThat(row.path("source").asText())
                .isEqualTo("decisionService");
        assertThat(row.path("decisionServiceKey").asText())
                .isEqualTo(serviceKey);
        assertThat(row.path("decisionKey").asText()).isEqualTo(dmnKey);
        assertThat(row.path("inputs").path("password").asText())
                .isEqualTo("***");
        assertThat(row.path("outputs").path("approved").asBoolean())
                .isTrue();
        String id = row.path("id").asText();
        JsonNode detail = ok(get("/api/work/decisions/" + id), WORK,
                tenant);
        assertThat(detail.path("id").asText()).isEqualTo(id);
        mvc.perform(as(get("/api/work/decisions/" + id), "olivia", WORK,
                        otherTenant))
                .andExpect(status().isNotFound());
        JsonNode otherList = ok(get("/api/work/decisions")
                .param("decisionKey", dmnKey), WORK, otherTenant);
        assertThat(otherList.path("total").asLong()).isEqualTo(0);

        // Direct DMN evaluate is recorded too (unscoped).
        ok(post("/api/modeling/definitions/dmn/" + dmnKey + "/evaluate"),
                DESIGNER, tenant,
                "{\"variables\":{\"salary\":100}}");
        JsonNode byKey = ok(get("/api/work/decisions")
                .param("decisionKey", dmnKey), WORK, tenant);
        assertThat(byKey.path("items").toString())
                .contains("dmnEvaluate").contains("decisionService");
    }

    @Test
    void historyLevelConfigAppliedAtDeploy() throws Exception {
        String processKey = "histLevelProc" + suffix;
        JsonNode before = ok(get("/api/design/history-level-configs/bpmn/"
                + processKey), DESIGNER, tenant);
        assertThat(before.path("effectiveHistoryLevel").asText())
                .isEqualTo("audit");
        assertThat(before.path("source").asText())
                .isEqualTo("engineDefault");
        mvc.perform(as(put("/api/design/history-level-configs/bpmn/"
                        + processKey), "olivia", DESIGNER, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"historyLevel\":\"bogus\"}"))
                .andExpect(status().isBadRequest());
        JsonNode put = ok(put("/api/design/history-level-configs/bpmn/"
                + processKey), DESIGNER, tenant,
                "{\"historyLevel\":\"instance\"}");
        assertThat(put.path("historyLevel").asText()).isEqualTo("instance");

        saveDefinition("bpmn", processKey, processXml(processKey));
        ok(post("/api/modeling/definitions/bpmn/" + processKey
                + "/deploy"), DESIGNER, tenant, null);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant).start();
        var task = taskService.createTaskQuery()
                .processInstanceId(process.getId()).singleResult();
        taskService.complete(task.getId());
        // Instance level: historic instance exists, no activity rows.
        assertThat(historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(process.getId()).count()).isEqualTo(1);
        JsonNode activities = ok(get("/api/work/process-instances/"
                + process.getId() + "/history/activities"), WORK, tenant);
        assertThat(activities.path("total").asLong()).isEqualTo(0);
    }

    @Test
    void housekeepingDryRunRunMonitorAndTrend() throws Exception {
        String processKey = "hkProc" + suffix;
        String caseKey = "hkCase" + suffix;
        deployProcess(processKey, tenant);
        deployCase(caseKey, tenant);
        deployProcess(processKey, otherTenant);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant).start();
        var task = taskService.createTaskQuery()
                .processInstanceId(process.getId()).singleResult();
        taskService.addComment(task.getId(), process.getId(),
                "housekeeping comment");
        taskService.complete(task.getId());
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(caseKey).tenantId(tenant).start();
        cmmnRuntimeService.terminateCaseInstance(caseInstance.getId());
        var other = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(otherTenant)
                .start();
        var otherTask = taskService.createTaskQuery()
                .processInstanceId(other.getId()).singleResult();
        taskService.complete(otherTask.getId());

        seedScopedAudit(process.getId(), "bpmn");
        seedDocument(process.getId());
        seedIndexRow(process.getId());
        seedDecisionRow(process.getId());

        // Hub gate: no access-hub -> 403, empty identity -> 403.
        mvc.perform(as(get("/api/hub/housekeeping"), "olivia", WORK,
                        tenant))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/hub/housekeeping"))
                .andExpect(status().isForbidden());

        JsonNode statusView = ok(get("/api/hub/housekeeping"), HUB, tenant);
        assertThat(statusView.path("config").path("retentionDays")
                .asInt()).isEqualTo(365);
        assertThat(statusView.path("projectionRetention")
                .path("retentionDays").asInt()).isEqualTo(365);
        assertThat(statusView.toString()).doesNotContain("index\"");
        JsonNode config = ok(put("/api/hub/housekeeping/config"), HUB,
                tenant, "{\"retentionDays\":365,"
                        + "\"scheduleEnabled\":false}");
        assertThat(config.path("retentionDays").asInt()).isEqualTo(365);

        // Retention 0 is rejected (wave1); backdate the finished
        // instances and run with the minimum retention instead.
        mvc.perform(as(post("/api/hub/housekeeping/run"), "olivia", HUB,
                        tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRun\":true,"
                                + "\"retentionDays\":0}"))
                .andExpect(status().isBadRequest());
        java.sql.Timestamp old = java.sql.Timestamp.from(
                java.time.Instant.now().minusSeconds(3L * 86400));
        jdbc.update("update act_hi_procinst set end_time_ = ?"
                + " where id_ = ?", old, process.getId());
        jdbc.update("update act_cmmn_hi_case_inst set end_time_ = ?"
                + " where id_ = ?", old, caseInstance.getId());
        // Manual gate (wave1): no filter stated -> 400, preview too;
        // a real run scoped "all" without a definition -> 400.
        mvc.perform(as(post("/api/hub/housekeeping/preview"), "olivia",
                        HUB, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/hub/housekeeping/run"), "olivia", HUB,
                        tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRun\":true,"
                                + "\"retentionDays\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/hub/housekeeping/run"), "olivia", HUB,
                        tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRun\":false,"
                                + "\"retentionDays\":1,"
                                + "\"scopeType\":\"all\"}"))
                .andExpect(status().isBadRequest());
        // Preview/dry-run scope "all" without a definition is not
        // a filter either (wave1 regression adversarial-2).
        mvc.perform(as(post("/api/hub/housekeeping/preview"), "olivia",
                        HUB, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"retentionDays\":1,"
                                + "\"scopeType\":\"all\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/hub/housekeeping/run"), "olivia",
                        HUB, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRun\":true,"
                                + "\"retentionDays\":1,"
                                + "\"scopeType\":\"all\"}"))
                .andExpect(status().isBadRequest());
        JsonNode dry = ok(post("/api/hub/housekeeping/run"), HUB, tenant,
                "{\"dryRun\":true,\"retentionDays\":1,"
                        + "\"scopeType\":\"process\"}");
        assertThat(dry.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(dry.path("counts").path("processInstances").asLong())
                .isGreaterThanOrEqualTo(1);
        JsonNode dryCase = ok(post("/api/hub/housekeeping/run"), HUB,
                tenant,
                "{\"dryRun\":true,\"retentionDays\":1,"
                        + "\"scopeType\":\"case\"}");
        assertThat(dryCase.path("counts").path("caseInstances")
                .asLong()).isGreaterThanOrEqualTo(1);
        assertThat(dry.path("counts").path("auditRows").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(dry.path("counts").path("documentRows").asLong())
                .isGreaterThanOrEqualTo(2);
        assertThat(dry.path("counts").path("commentRows").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(dry.path("counts").path("indexRows").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(dry.path("counts").path("decisionRows").asLong())
                .isGreaterThanOrEqualTo(1);
        // Dry-run deleted nothing.
        assertThat(historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(process.getId()).count()).isEqualTo(1);

        // Unknown categories are a 400 (fail-closed vocabulary), so
        // the seed uses a real category and the trend is isolated
        // by its unique action instead of a fake category.
        JsonNode trend = ok(get("/api/hub/domain-events/trend")
                .param("days", "7").param("category", "BUSINESS")
                .param("action", "hk.seed"),
                HUB, tenant);
        assertThat(trend.path("total").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(trend.path("byCategory").toString())
                .contains("BUSINESS");

        JsonNode run = ok(post("/api/hub/housekeeping/run"), HUB, tenant,
                "{\"dryRun\":false,\"retentionDays\":1,"
                        + "\"scopeType\":\"process\"}");
        // Real runs are async: wait for completion before the
        // next run (one running run per tenant) and assertions.
        run = waitForRun(run.path("id").asText());
        JsonNode caseRun = ok(post("/api/hub/housekeeping/run"), HUB,
                tenant,
                "{\"dryRun\":false,\"retentionDays\":1,"
                        + "\"scopeType\":\"case\"}");
        waitForRun(caseRun.path("id").asText());
        assertThat(run.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(process.getId()).count()).isEqualTo(0);
        assertThat(cmmnHistoryService.createHistoricCaseInstanceQuery()
                .caseInstanceId(caseInstance.getId()).count()).isEqualTo(0);
        assertThat(count("select count(*) from unified_audit"
                + " where tenant_id = ? and scope_id = ?",
                process.getId())).isEqualTo(0);
        assertThat(count("select count(*) from content_item"
                + " where tenant_id = ? and scope_id = ?",
                process.getId())).isEqualTo(0);
        assertThat(count("select count(*) from work_index_item"
                + " where tenant_id = ? and item_id = ?",
                process.getId())).isEqualTo(0);
        assertThat(count("select count(*) from decision_audit"
                + " where tenant_id = ? and process_instance_id = ?",
                process.getId())).isEqualTo(0);
        Long comments = jdbc.queryForObject(
                "select count(*) from act_hi_comment"
                        + " where proc_inst_id_ = ?",
                Long.class, process.getId());
        assertThat(comments).isEqualTo(0);
        // Other tenant untouched.
        assertThat(historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(other.getId()).count()).isEqualTo(1);

        JsonNode runs = ok(get("/api/hub/housekeeping/runs"), HUB, tenant);
        assertThat(runs.path("items").size()).isGreaterThanOrEqualTo(2);
        assertThat(runs.path("total").asLong())
                .isGreaterThanOrEqualTo(2);
        JsonNode detail = ok(get("/api/hub/housekeeping/runs/"
                + run.path("id").asText()), HUB, tenant);
        assertThat(detail.path("dryRun").asBoolean()).isFalse();
        mvc.perform(as(get("/api/hub/housekeeping/runs/"
                        + run.path("id").asText()), "olivia", HUB,
                        otherTenant))
                .andExpect(status().isNotFound());
    }

    // --- seeds -----------------------------------------------------------

    private long count(String sql, String instanceId) {
        Long count = jdbc.queryForObject(sql, Long.class, tenant,
                instanceId);
        return count == null ? 0 : count;
    }

    private JsonNode waitForRun(String runId) throws Exception {
        JsonNode detail = null;
        for (int i = 0; i < 100; i++) {
            detail = ok(get("/api/hub/housekeeping/runs/" + runId),
                    HUB, tenant);
            if (!"RUNNING".equals(detail.path("status").asText())) {
                return detail;
            }
            Thread.sleep(100);
        }
        return detail;
    }

    private void seedScopedAudit(String scopeId, String scopeType) {
        jdbc.update("insert into unified_audit (tenant_id, category,"
                + " action, actor_type, actor, outcome, scope_type,"
                + " scope_id, sensitive, created_at)"
                + " values (?,?,?,?,?,?,?,?,?,?)",
                tenant, "BUSINESS", "hk.seed", "USER", "olivia", "SUCCESS",
                scopeType, scopeId, false,
                java.sql.Timestamp.from(Instant.now()));
    }

    private void seedDocument(String scopeId) {
        Instant now = Instant.now();
        ContentItemEntity folder = new ContentItemEntity();
        folder.setId(UUID.randomUUID().toString());
        folder.setTenantId(tenant);
        folder.setName("scope");
        folder.setFolder(true);
        folder.setSpecial(true);
        folder.setScopeType("bpmn");
        folder.setScopeId(scopeId);
        folder.setVersion(1);
        folder.setCreatedAt(now);
        folder.setLastModifiedAt(now);
        contentItems.save(folder);
        ContentItemEntity file = new ContentItemEntity();
        file.setId(UUID.randomUUID().toString());
        file.setTenantId(tenant);
        file.setName("doc.txt");
        file.setFolder(false);
        file.setSpecial(false);
        file.setScopeType("bpmn");
        file.setScopeId(scopeId);
        file.setProcessInstanceId(scopeId);
        file.setParentFolderId(folder.getId());
        file.setVersion(1);
        file.setCreatedAt(now);
        file.setLastModifiedAt(now);
        contentItems.save(file);
    }

    private void seedIndexRow(String instanceId) {
        // The live after-commit refresh may already have indexed
        // this process (unique key tenant/type/id, enforced in
        // dev/test since prod-fix-tests-20261224): seed idempotently
        // by updating that row to the same completed state instead
        // of inserting a duplicate. A refresh landing between the
        // update and the insert loses the insert race and falls
        // back to the update. Assertion unchanged: exactly the
        // completed index row the housekeeping counts expect.
        java.sql.Timestamp now =
                java.sql.Timestamp.from(Instant.now());
        if (updateIndexRow(instanceId, now) > 0) {
            return;
        }
        try {
            jdbc.update("insert into work_index_item (id, tenant_id,"
                    + " item_type, item_id, status, completed, deleted,"
                    + " indexed_at) values (?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), tenant, "process",
                    instanceId, "completed", true, false, now);
        } catch (org.springframework.dao.DuplicateKeyException race) {
            updateIndexRow(instanceId, now);
        }
    }

    private int updateIndexRow(String instanceId,
            java.sql.Timestamp now) {
        return jdbc.update("update work_index_item set"
                + " status = 'completed', completed = true,"
                + " deleted = false, indexed_at = ?"
                + " where tenant_id = ? and item_type = 'process'"
                + " and item_id = ?",
                now, tenant, instanceId);
    }

    private void seedDecisionRow(String instanceId) {
        jdbc.update("insert into decision_audit (id, tenant_id, source,"
                + " decision_key, scope_type, scope_id,"
                + " process_instance_id, failed, created_at)"
                + " values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), tenant, "decisionService",
                "seedDecision", "bpmn", instanceId, instanceId, false,
                java.sql.Timestamp.from(Instant.now()));
    }

    // --- deploy / model helpers -------------------------------------------

    private String processXml(String key) {
        return """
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
    }

    private void deployProcess(String key, String tenantId) {
        repositoryService.createDeployment().tenantId(tenantId)
                .name(key).addString(key + ".bpmn20.xml", processXml(key))
                .deploy();
    }

    private void deployCase(String key, String tenantId) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="%s">
                    <cmmn:casePlanModel id="plan" name="Plan" autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key, key);
        cmmnRepositoryService.createDeployment().tenantId(tenantId)
                .name(key).addString(key + ".cmmn", xml).deploy();
    }

    private void saveDefinition(String type, String key, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree("{}"));
        body.put("xml", xml);
        ok(post("/api/modeling/definitions"), DESIGNER, tenant,
                mapper.writeValueAsString(body));
    }

    private void saveDmn(String key) throws Exception {
        saveDefinition("dmn", key, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
                    id="defs-%s" name="%s" namespace="http://example/%s">
                  <decision id="%s" name="%s">
                    <decisionTable id="mainTable" hitPolicy="FIRST">
                      <input id="inSalary" label="Salary">
                        <inputExpression id="ieSalary" typeRef="number">
                          <text>salary</text>
                        </inputExpression>
                      </input>
                      <output id="outApproved" label="Approved"
                              name="approved" typeRef="boolean"/>
                      <rule id="r1">
                        <inputEntry id="ie1"><text>&gt;= 1000</text></inputEntry>
                        <outputEntry id="oe1"><text>true</text></outputEntry>
                      </rule>
                      <rule id="r2">
                        <inputEntry id="ie2"><text>-</text></inputEntry>
                        <outputEntry id="oe2"><text>false</text></outputEntry>
                      </rule>
                    </decisionTable>
                  </decision>
                </definitions>
                """.formatted(key, key, key, key, key));
    }

    // --- http helpers ------------------------------------------------------

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId) {
        return builder.header("X-User", user).header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String tenantId) throws Exception {
        return ok(builder, groups, tenantId, null);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String tenantId, String body)
            throws Exception {
        var request = as(builder, "olivia", groups, tenantId);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(result.getResponse().getContentAsString());
    }
}
