package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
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
 * Hub instance migration (HUB-03 narrowed slice): real running
 * BPMN/CMMN instances migrate to a new definition version keeping
 * variables and the current task, dry-run validate, explicit 422
 * on invalid mapping with no state change, permission/tenant
 * fail-closed, suspended/finished 409, bulk ≤100 with retry
 * no-op, and HUB audit rows. Engine: OSS
 * ProcessMigrationService/CmmnMigrationService.
 */
@SpringBootTest
class HubMigrationTest {

    private static final String HUB = "access-forms,access-hub";
    private static final String READER =
            "access-forms,access-hub-readonly";
    private static final String MIGRATE_ONLY =
            "hub:instance:work:migrate";

    @Autowired WebApplicationContext context;
    @Autowired RepositoryService repositoryService;
    @Autowired RuntimeService runtimeService;
    @Autowired TaskService taskService;
    @Autowired CmmnRepositoryService cmmnRepositoryService;
    @Autowired CmmnRuntimeService cmmnRuntimeService;
    @Autowired CmmnTaskService cmmnTaskService;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "mig-" + System.nanoTime();
    private final String otherTenant = "mig-other-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void bpmnMigrateKeepsVariablesAndCurrentTask() throws Exception {
        String key = "migProc" + suffix;
        String v1 = deployProcess(key, tenant, "review", null);
        var instance = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(key).tenantId(tenant)
                .businessKey("BK-MIG-1")
                .variable("customerName", "Mig Alice")
                .variable("amount", 42L).start();
        assertThat(instance.getProcessDefinitionId()).isEqualTo(v1);
        Task before = onlyTask(instance.getId());
        assertThat(before.getTaskDefinitionKey()).isEqualTo("review");

        String v2 = deployProcess(key, tenant, "review", "approve");

        JsonNode validation = ok(post(migrationUrl("process",
                instance.getId()) + "/validate"), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\"}");
        assertThat(validation.path("valid").asBoolean()).isTrue();
        assertThat(validation.path("from").path("definitionVersion")
                .asInt()).isEqualTo(1);
        assertThat(validation.path("to").path("definitionVersion")
                .asInt()).isEqualTo(2);
        // Dry run changed nothing.
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance.getId()).singleResult()
                .getProcessDefinitionVersion()).isEqualTo(1);

        JsonNode migrated = ok(post(migrationUrl("process",
                instance.getId())), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\","
                        + "\"reason\":\"rollout v2\","
                        + "\"variables\":{\"migratedNote\":\"hello\","
                        + "\"nested\":{\"tier\":2}}}");
        assertThat(migrated.path("definitionId").asText())
                .isEqualTo(v2);
        assertThat(migrated.path("definitionVersion").asInt())
                .isEqualTo(2);
        assertThat(migrated.path("status").asText())
                .isEqualTo("running");
        assertThat(migrated.path("alreadyMigrated").asBoolean())
                .isFalse();

        var after = runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance.getId()).singleResult();
        assertThat(after.getProcessDefinitionId()).isEqualTo(v2);
        assertThat(runtimeService.getVariables(instance.getId()))
                .containsEntry("customerName", "Mig Alice")
                .containsEntry("amount", 42L)
                .containsEntry("migratedNote", "hello");
        Task current = onlyTask(instance.getId());
        assertThat(current.getTaskDefinitionKey()).isEqualTo("review");
        assertThat(current.getAssignee()).isEqualTo("olivia");

        JsonNode detail = ok(get("/api/hub/instances/process/"
                + instance.getId()), HUB, tenant);
        assertThat(detail.path("definitionVersion").asInt())
                .isEqualTo(2);

        // Running on v2 for real: completing review reaches the
        // approve task that only exists in v2.
        taskService.complete(current.getId());
        assertThat(onlyTask(instance.getId()).getTaskDefinitionKey())
                .isEqualTo("approve");

        // Retry to the same target is a no-op success.
        JsonNode retry = ok(post(migrationUrl("process",
                instance.getId())), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\"}");
        assertThat(retry.path("alreadyMigrated").asBoolean()).isTrue();

        JsonNode audit = ok(get("/api/hub/audit")
                .param("category", "HUB").param("limit", "200"),
                HUB, tenant);
        String auditText = audit.path("items").toString();
        assertThat(auditText).contains("instance.migrate");
        assertThat(auditText).contains("rollout v2");
        assertThat(auditText).doesNotContain("Mig Alice");
    }

    @Test
    void bpmnInvalidMappingIs422AndMappingFixesIt() throws Exception {
        String key = "migRename" + suffix;
        deployProcess(key, tenant, "review", null);
        var instance = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(key).tenantId(tenant)
                .variable("customerName", "Rename Bob").start();
        String v2 = deployProcess(key, tenant, "review2", null);

        JsonNode validation = ok(post(migrationUrl("process",
                instance.getId()) + "/validate"), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\"}");
        assertThat(validation.path("valid").asBoolean()).isFalse();
        assertThat(validation.path("errors").size())
                .isGreaterThan(0);

        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_MIGRATION_INVALID"))
                .andExpect(jsonPath("$.errors").isArray());
        // No state change after the 422.
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance.getId()).singleResult()
                .getProcessDefinitionVersion()).isEqualTo(1);
        assertThat(onlyTask(instance.getId()).getTaskDefinitionKey())
                .isEqualTo("review");

        JsonNode migrated = ok(post(migrationUrl("process",
                instance.getId())), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\","
                        + "\"activityMappings\":[{\"from\":\"review\","
                        + "\"to\":\"review2\"}]}");
        assertThat(migrated.path("definitionVersion").asInt())
                .isEqualTo(2);
        assertThat(onlyTask(instance.getId()).getTaskDefinitionKey())
                .isEqualTo("review2");
        assertThat(runtimeService.getVariable(instance.getId(),
                "customerName")).isEqualTo("Rename Bob");
    }

    @Test
    void permissionTenantAndKeyGuardsFailClosed() throws Exception {
        String key = "migGuard" + suffix;
        deployProcess(key, tenant, "review", null);
        var instance = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(key).tenantId(tenant).start();
        String v2 = deployProcess(key, tenant, "review", "approve");
        String body = "{\"toDefinitionId\":\"" + v2 + "\"}";

        // Reader and empty identity cannot even validate.
        mvc.perform(as(post(migrationUrl("process", instance.getId())
                + "/validate"), "olivia", READER, tenant, body))
                .andExpect(status().isForbidden());
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", READER, tenant, body))
                .andExpect(status().isForbidden());
        mvc.perform(post(migrationUrl("process", instance.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        // Fine-grained migrate permission alone is enough.
        JsonNode validation = ok(post(migrationUrl("process",
                instance.getId()) + "/validate"), MIGRATE_ONLY, tenant,
                body);
        assertThat(validation.path("valid").asBoolean()).isTrue();

        // Other tenant: instance and target are both 404.
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, otherTenant, body))
                .andExpect(status().isNotFound());
        String otherKey = "migOther" + suffix;
        String otherV1 = deployProcess(otherKey, otherTenant,
                "review", null);
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, tenant,
                "{\"toDefinitionId\":\"" + otherV1 + "\"}"))
                .andExpect(status().isNotFound());
        // Different key in the same tenant is a clear 400.
        String diffKey = "migDiff" + suffix;
        String diffV1 = deployProcess(diffKey, tenant, "review", null);
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, tenant,
                "{\"toDefinitionId\":\"" + diffV1 + "\"}"))
                .andExpect(status().isBadRequest());
        // Unknown target, missing target, task type.
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, tenant,
                "{\"toDefinitionId\":\"no-such-definition\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, tenant, "{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post(migrationUrl("task", "whatever")),
                "olivia", HUB, tenant, body))
                .andExpect(status().isBadRequest());
        // Nothing migrated through any of the rejected calls.
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance.getId()).singleResult()
                .getProcessDefinitionVersion()).isEqualTo(1);
    }

    @Test
    void suspendedAndFinishedAre409() throws Exception {
        String key = "migState" + suffix;
        deployProcess(key, tenant, "review", null);
        var instance = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(key).tenantId(tenant).start();
        String v2 = deployProcess(key, tenant, "review", "approve");
        String body = "{\"toDefinitionId\":\"" + v2 + "\"}";

        runtimeService.suspendProcessInstanceById(instance.getId());
        JsonNode validation = ok(post(migrationUrl("process",
                instance.getId()) + "/validate"), HUB, tenant, body);
        assertThat(validation.path("valid").asBoolean()).isFalse();
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, tenant, body))
                .andExpect(status().isConflict());
        runtimeService.activateProcessInstanceById(instance.getId());

        taskService.complete(onlyTask(instance.getId()).getId());
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance.getId()).count()).isZero();
        JsonNode finishedValidation = ok(post(migrationUrl("process",
                instance.getId()) + "/validate"), HUB, tenant, body);
        assertThat(finishedValidation.path("valid").asBoolean())
                .isFalse();
        mvc.perform(as(post(migrationUrl("process", instance.getId())),
                "olivia", HUB, tenant, body))
                .andExpect(status().isConflict());
    }

    @Test
    void bulkMigratesRetriesAndCapsAt100() throws Exception {
        String key = "migBulk" + suffix;
        deployProcess(key, tenant, "review", null);
        List<String> ids = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ids.add(runtimeService.createProcessInstanceBuilder()
                    .processDefinitionKey(key).tenantId(tenant)
                    .variable("seq", (long) i).start().getId());
        }
        String v2 = deployProcess(key, tenant, "review", "approve");
        String items = ids.stream()
                .map(id -> "{\"type\":\"process\",\"id\":\"" + id
                        + "\"}")
                .collect(java.util.stream.Collectors.joining(","));
        String body = "{\"toDefinitionId\":\"" + v2
                + "\",\"reason\":\"bulk rollout\",\"items\":["
                + items + "]}";

        JsonNode bulk = ok(post("/api/hub/instances/migration/bulk"),
                HUB, tenant, body);
        assertThat(bulk.path("succeeded").asInt()).isEqualTo(3);
        assertThat(bulk.path("failed").asInt()).isZero();
        for (String id : ids) {
            assertThat(runtimeService.createProcessInstanceQuery()
                    .processInstanceId(id).singleResult()
                    .getProcessDefinitionVersion()).isEqualTo(2);
            assertThat(runtimeService.getVariable(id, "seq"))
                    .isNotNull();
        }

        // Retry is a per-item no-op, not an error.
        JsonNode retry = ok(post("/api/hub/instances/migration/bulk"),
                HUB, tenant, body);
        assertThat(retry.path("succeeded").asInt()).isEqualTo(3);
        retry.path("results").forEach(row -> assertThat(
                row.path("alreadyMigrated").asBoolean()).isTrue());

        // Mixed bulk: one bad id fails per item, the rest succeed.
        String mixed = "{\"toDefinitionId\":\"" + v2 + "\",\"items\":["
                + "{\"type\":\"process\",\"id\":\"" + ids.get(0)
                + "\"},{\"type\":\"process\",\"id\":\"missing-id\"}]}";
        JsonNode mixedResult = ok(
                post("/api/hub/instances/migration/bulk"), HUB, tenant,
                mixed);
        assertThat(mixedResult.path("succeeded").asInt()).isEqualTo(1);
        assertThat(mixedResult.path("failed").asInt()).isEqualTo(1);
        assertThat(mixedResult.path("results").get(1)
                .path("errorCode").asText()).isEqualTo("HUB_NOT_FOUND");

        // Cap and empty items are whole-request 400s.
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 101; i++) {
            if (i > 0) {
                many.append(',');
            }
            many.append("{\"type\":\"process\",\"id\":\"x").append(i)
                    .append("\"}");
        }
        mvc.perform(as(post("/api/hub/instances/migration/bulk"),
                "olivia", HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\",\"items\":["
                        + many + "]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/hub/instances/migration/bulk"),
                "olivia", READER, tenant, body))
                .andExpect(status().isForbidden());
    }

    @Test
    void cmmnMigrateKeepsVariablesAndActiveTask() throws Exception {
        String key = "migCase" + suffix;
        deployCase(key, tenant, "main", null);
        var caseInstance = cmmnRuntimeService
                .createCaseInstanceBuilder().caseDefinitionKey(key)
                .tenantId(tenant).variable("customerName", "Case Alice")
                .start();
        assertThat(caseTasks(caseInstance.getId()))
                .extracting(Task::getTaskDefinitionKey)
                .containsExactly("main");

        String v2 = deployCase(key, tenant, "main", "second");
        JsonNode validation = ok(post(migrationUrl("case",
                caseInstance.getId()) + "/validate"), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\"}");
        assertThat(validation.path("valid").asBoolean())
                .as(validation.toString()).isTrue();

        JsonNode migrated = ok(post(migrationUrl("case",
                caseInstance.getId())), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2
                        + "\",\"reason\":\"case rollout\"}");
        assertThat(migrated.path("definitionVersion").asInt())
                .isEqualTo(2);
        assertThat(cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstance.getId()).singleResult()
                .getCaseDefinitionId()).isEqualTo(v2);
        assertThat(cmmnRuntimeService.getVariable(
                caseInstance.getId(), "customerName"))
                .isEqualTo("Case Alice");
        // Active main task survives; the v2-only second task is
        // created by automatic plan item creation.
        assertThat(caseTasks(caseInstance.getId()))
                .extracting(Task::getTaskDefinitionKey)
                .contains("main", "second");

        JsonNode detail = ok(get("/api/hub/instances/case/"
                + caseInstance.getId()), HUB, tenant);
        assertThat(detail.path("definitionVersion").asInt())
                .isEqualTo(2);
    }

    @Test
    void cmmnRenameWithPlanItemMapping() throws Exception {
        String key = "migCaseRename" + suffix;
        deployCase(key, tenant, "main", null);
        var caseInstance = cmmnRuntimeService
                .createCaseInstanceBuilder().caseDefinitionKey(key)
                .tenantId(tenant).variable("customerName", "Case Bob")
                .start();
        String v2 = deployCase(key, tenant, "main2", null);

        JsonNode migrated = ok(post(migrationUrl("case",
                caseInstance.getId())), HUB, tenant,
                "{\"toDefinitionId\":\"" + v2 + "\","
                        + "\"planItemMappings\":[{\"from\":\"main\","
                        + "\"to\":\"main2\","
                        + "\"toPlanItemId\":\"pi_main2\"}]}");
        assertThat(migrated.path("definitionVersion").asInt())
                .isEqualTo(2);
        assertThat(caseTasks(caseInstance.getId()))
                .extracting(Task::getTaskDefinitionKey)
                .containsExactly("main2");
        assertThat(cmmnRuntimeService.getVariable(
                caseInstance.getId(), "customerName"))
                .isEqualTo("Case Bob");
    }

    // --- helpers ------------------------------------------------------

    private String migrationUrl(String type, String id) {
        return "/api/hub/instances/" + type + "/" + id + "/migration";
    }

    private Task onlyTask(String processInstanceId) {
        List<Task> tasks = taskService.createTaskQuery()
                .processInstanceId(processInstanceId).list();
        assertThat(tasks).hasSize(1);
        return tasks.get(0);
    }

    private List<Task> caseTasks(String caseInstanceId) {
        return cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstanceId).list();
    }

    /** v1 shape when {@code secondTask} is null, else first task
     * flows into the second. Returns the definition id. */
    private String deployProcess(String key, String tenantId,
                                 String firstTask, String secondTask) {
        String second = secondTask == null ? "" : """
                    <userTask id="%s" name="%s"
                        flowable:assignee="olivia"/>
                """.formatted(secondTask, secondTask);
        String flows = secondTask == null ? """
                    <sequenceFlow id="f2" sourceRef="%s"
                        targetRef="end"/>
                """.formatted(firstTask) : """
                    <sequenceFlow id="f2" sourceRef="%s"
                        targetRef="%s"/>
                    <sequenceFlow id="f3" sourceRef="%s"
                        targetRef="end"/>
                """.formatted(firstTask, secondTask, secondTask);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="%s" name="%s"
                        flowable:assignee="olivia"/>
                %s
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start"
                        targetRef="%s"/>
                %s
                  </process>
                </definitions>
                """.formatted(key, key, firstTask, firstTask, second,
                firstTask, flows);
        repositoryService.createDeployment().tenantId(tenantId)
                .name(key).addString(key + ".bpmn20.xml", xml).deploy();
        return repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(key).processDefinitionTenantId(tenantId)
                .latestVersion().singleResult().getId();
    }

    private String deployCase(String key, String tenantId,
                              String firstTask, String secondTask) {
        // CMMN XSD order: every planItem before the
        // planItemDefinitions (humanTasks) they reference.
        String secondPlanItem = secondTask == null ? "" : """
                      <cmmn:planItem id="pi_%s" definitionRef="%s"/>
                """.formatted(secondTask, secondTask);
        String second = secondTask == null ? "" : """
                      <cmmn:humanTask id="%s" name="%s"
                          flowable:assignee="olivia"/>
                """.formatted(secondTask, secondTask);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="%s">
                    <cmmn:casePlanModel id="plan" name="Plan"
                        autoComplete="true">
                      <cmmn:planItem id="pi_%s" definitionRef="%s"/>
                %s
                      <cmmn:humanTask id="%s" name="%s"
                          flowable:assignee="olivia"/>
                %s
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key, key, firstTask, firstTask,
                secondPlanItem, firstTask, firstTask, second);
        cmmnRepositoryService.createDeployment().tenantId(tenantId)
                .name(key).addString(key + ".cmmn", xml).deploy();
        return cmmnRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey(key).caseDefinitionTenantId(tenantId)
                .latestVersion().singleResult().getId();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId) {
        return builder.header("X-User", user)
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId, String body) {
        var request = as(builder, user, groups, tenantId);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return request;
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String tenantId, String body)
            throws Exception {
        MvcResult result = mvc.perform(as(builder, "olivia", groups,
                tenantId, body)).andExpect(status().isOk()).andReturn();
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String tenantId)
            throws Exception {
        return ok(builder, groups, tenantId, null);
    }
}
