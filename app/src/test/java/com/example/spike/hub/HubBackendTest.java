package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

import com.example.spike.content.application.ContentService;
import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.job.api.Job;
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
 * Hub phase 1 backend: access-hub gate (403, incl. empty identity),
 * tenant isolation (404), instance list/detail/suspend/activate/
 * terminate/delete, real dead-letter retry+execute and timer
 * reschedule/execute on the engine, deployment delete guard +
 * cascade, content admin list/detail/download/delete, index rebuild,
 * identity read view, and HUB audit rows for writes.
 */
@SpringBootTest
class HubBackendTest {

    private static final String HUB = "access-forms,access-hub";
    private static final String NO_HUB = "access-forms,approvers";

    @Autowired WebApplicationContext context;
    @Autowired RepositoryService repositoryService;
    @Autowired RuntimeService runtimeService;
    @Autowired TaskService taskService;
    @Autowired ManagementService managementService;
    @Autowired CmmnRepositoryService cmmnRepositoryService;
    @Autowired CmmnRuntimeService cmmnRuntimeService;
    @Autowired ContentService contentService;
    @Autowired ContentItemRepository contentItems;
    @Autowired org.flowable.cmmn.api.CmmnTaskService cmmnTaskService;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "hub-" + System.nanoTime();
    private final String otherTenant = "hub-other-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void gateTenantIsolationAndInstanceLifecycle() throws Exception {
        String processKey = "hubProc" + suffix;
        String caseKey = "hubCase" + suffix;
        String deploymentId = deployProcess(processKey);
        deployCase(caseKey);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant)
                .businessKey("BK-HUB-1")
                .variable("customerName", "Hub Alice").start();
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(caseKey).tenantId(tenant)
                .variable("customerName", "Hub Bob").start();

        // 403 without access-hub, and for an empty identity (no bypass).
        mvc.perform(as(get("/api/hub/overview"), "olivia", NO_HUB, tenant))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("HUB_FORBIDDEN"));
        mvc.perform(get("/api/hub/overview"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/hub/indexes/rebuild"), "olivia", NO_HUB,
                tenant)).andExpect(status().isForbidden());

        // Overview least privilege: a job-only permission sees
        // jobs only, no instance/content/index counts.
        JsonNode jobOverview = ok(get("/api/hub/overview"),
                "access-forms,hub:job:read", tenant);
        assertThat(jobOverview.has("jobs")).isTrue();
        assertThat(jobOverview.has("instances")).isFalse();
        assertThat(jobOverview.has("contentItems")).isFalse();
        assertThat(jobOverview.has("index")).isFalse();
        JsonNode auditOverview = ok(get("/api/hub/overview"),
                "access-forms,hub:permission:audit:read", tenant);
        assertThat(auditOverview.has("instances")).isFalse();
        assertThat(auditOverview.has("jobs")).isFalse();

        // Overview + list + filters + detail.
        JsonNode overview = ok(get("/api/hub/overview"), HUB, tenant);
        assertThat(overview.path("instances").path("processes").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(overview.path("instances").path("cases").asLong())
                .isGreaterThanOrEqualTo(1);
        JsonNode processes = ok(get("/api/hub/instances")
                .param("type", "process")
                .param("definitionKey", processKey)
                .param("q", "BK-HUB"), HUB, tenant);
        assertThat(processes.path("total").asInt()).as(processes.toString()).isEqualTo(1);
        assertThat(processes.path("items").get(0).path("id").asText())
                .isEqualTo(process.getId());
        JsonNode detail = ok(get("/api/hub/instances/process/"
                + process.getId()), HUB, tenant);
        assertThat(detail.path("variables").path("customerName").asText())
                .isEqualTo("Hub Alice");
        assertThat(detail.path("currentActivities").toString())
                .contains("review");
        assertThat(detail.path("tasks").size()).isEqualTo(1);
        assertThat(detail.path("history").size()).isGreaterThanOrEqualTo(1);

        // Other tenant: list empty, detail/action 404.
        JsonNode otherList = ok(get("/api/hub/instances")
                .param("type", "process")
                .param("definitionKey", processKey), HUB, otherTenant);
        assertThat(otherList.path("total").asInt()).isZero();
        mvc.perform(as(get("/api/hub/instances/process/" + process.getId()),
                "olivia", HUB, otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(post("/api/hub/instances/process/" + process.getId()
                + "/actions"), "olivia", HUB, otherTenant,
                "{\"action\":\"suspend\"}"))
                .andExpect(status().isNotFound());

        // Suspend/activate process; case suspend is a clean 400.
        JsonNode suspended = ok(post("/api/hub/instances/process/"
                + process.getId() + "/actions"), HUB, tenant,
                "{\"action\":\"suspend\",\"reason\":\"maintenance\"}");
        assertThat(suspended.path("status").asText()).isEqualTo("suspended");
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(process.getId()).singleResult()
                .isSuspended()).isTrue();
        JsonNode activated = ok(post("/api/hub/instances/process/"
                + process.getId() + "/actions"), HUB, tenant,
                "{\"action\":\"activate\"}");
        assertThat(activated.path("status").asText()).isEqualTo("running");
        mvc.perform(as(post("/api/hub/instances/case/" + caseInstance.getId()
                + "/actions"), "olivia", HUB, tenant,
                "{\"action\":\"suspend\"}"))
                .andExpect(status().isBadRequest());

        // Deployment delete guard: running instance blocks, then
        // terminate the process and delete succeeds.
        mvc.perform(as(post("/api/hub/deployments/bpmn/" + deploymentId
                + "/delete"), "olivia", HUB, tenant, "{\"cascade\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("HUB_CONFLICT"));
        JsonNode resource = ok(get("/api/hub/deployments/bpmn/"
                + deploymentId + "/resource"), HUB, tenant);
        assertThat(resource.path("content").asText()).contains(processKey);
        JsonNode terminated = ok(post("/api/hub/instances/process/"
                + process.getId() + "/actions"), HUB, tenant,
                "{\"action\":\"terminate\",\"reason\":\"hub test\"}");
        assertThat(terminated.path("status").asText())
                .isEqualTo("terminated");
        JsonNode deleted = ok(post("/api/hub/deployments/bpmn/"
                + deploymentId + "/delete"), HUB, tenant,
                "{\"cascade\":false,\"reason\":\"cleanup\"}");
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
        assertThat(repositoryService.createDeploymentQuery()
                .deploymentId(deploymentId).count()).isZero();

        // Bogus action verb: 400, and no fake scoped "completed".
        mvc.perform(as(post("/api/hub/instances/case/"
                        + caseInstance.getId() + "/actions"),
                        "olivia", HUB, tenant,
                        "{\"action\":\"completed\"}"))
                .andExpect(status().isBadRequest());
        JsonNode trailBefore = ok(get("/api/work/audit-trail")
                .param("scopeType", "cmmn")
                .param("scopeId", caseInstance.getId()), HUB, tenant);
        assertThat(trailBefore.path("items").toString())
                .doesNotContain("\"subType\":\"completed\"");

        // Document uploaded onto the case's task shows on the
        // case detail (running and after completion), and the
        // completed detail still carries its variables.
        var caseTask = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstance.getId()).singleResult();
        assertThat(caseTask).isNotNull();
        ContentItemEntity doc = new ContentItemEntity();
        doc.setId(java.util.UUID.randomUUID().toString());
        doc.setTenantId(tenant);
        doc.setName("army-hub-audit-dev-task-doc.txt");
        doc.setScopeType("task");
        doc.setTaskId(caseTask.getId());
        doc.setVersion(1);
        doc.setCreatedAt(java.time.Instant.now());
        doc.setLastModifiedAt(java.time.Instant.now());
        contentItems.save(doc);
        JsonNode caseDetail = ok(get("/api/hub/instances/case/"
                + caseInstance.getId()), HUB, tenant);
        assertThat(caseDetail.path("documents").toString())
                .contains("army-hub-audit-dev-task-doc.txt");
        cmmnTaskService.complete(caseTask.getId());
        JsonNode caseDone = ok(get("/api/hub/instances/case/"
                + caseInstance.getId()), HUB, tenant);
        assertThat(caseDone.path("status").asText())
                .isEqualTo("completed");
        assertThat(caseDone.path("variables")
                .path("customerName").asText()).isEqualTo("Hub Bob");
        assertThat(caseDone.path("documents").toString())
                .contains("army-hub-audit-dev-task-doc.txt");
        // Natural completion lands on the scoped trail.
        JsonNode trailAfter = ok(get("/api/work/audit-trail")
                .param("scopeType", "cmmn")
                .param("scopeId", caseInstance.getId()), HUB, tenant);
        assertThat(trailAfter.path("items").toString())
                .contains("\"subType\":\"completed\"");

        // Case already completed above; delete its history.
        JsonNode caseDeleted = ok(post("/api/hub/instances/case/"
                + caseInstance.getId() + "/actions"), HUB, tenant,
                "{\"action\":\"delete\"}");
        assertThat(caseDeleted.path("status").asText()).isEqualTo("deleted");

        // Audit: HUB rows for suspend/terminate/deployment delete,
        // including the FAILURE of the blocked deployment delete.
        JsonNode audit = ok(get("/api/hub/audit")
                .param("category", "HUB").param("limit", "200"), HUB, tenant);
        String auditText = audit.path("items").toString();
        assertThat(auditText).contains("instance.suspend");
        assertThat(auditText).contains("instance.terminate");
        assertThat(auditText).contains("deployment.delete");
        assertThat(auditText).contains("FAILURE");
        assertThat(auditText).contains("maintenance");
    }

    @Test
    void deadLetterRetryExecuteAndTimerReschedule() throws Exception {
        String asyncKey = "hubAsync" + suffix;
        deployAsyncProcess(asyncKey);
        // The async task fails while hubShouldFail is set, so the
        // executor itself drives the job into dead-letter (moving a
        // healthy async job by hand races the always-on executor,
        // which usually runs it first). Fix the cause before retry.
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(asyncKey).tenantId(tenant)
                .variable("hubShouldFail", true).start();
        Job job = null;
        // Generous poll: under full-suite load the shared executor
        // queue drains slower; the job must still dead-letter.
        for (int i = 0; i < 900 && job == null; i++) {
            var dead = managementService.createDeadLetterJobQuery()
                    .processInstanceId(process.getId()).list();
            if (!dead.isEmpty()) {
                job = dead.get(0);
            } else {
                Thread.sleep(100);
            }
        }
        var stuck = managementService.createJobQuery()
                .processInstanceId(process.getId()).list();
        assertThat(job).as("dead-letter job for process %s "
                + "(executable=%s timer=%s stuck=%s)", process.getId(),
                stuck.size(),
                managementService.createTimerJobQuery()
                        .processInstanceId(process.getId()).count(),
                stuck.stream().map(j -> j.getId() + " retries="
                        + j.getRetries() + " due=" + j.getDuedate()
                        + " lockOwner=" + ((org.flowable.job.service.impl.persistence.entity.JobInfoEntity) j).getLockOwner()
                        + " lockExp=" + ((org.flowable.job.service.impl.persistence.entity.JobInfoEntity) j).getLockExpirationTime()
                        + " now=" + new java.util.Date()).toList())
                .isNotNull();
        runtimeService.setVariable(process.getId(), "hubShouldFail",
                false);

        JsonNode dead = ok(get("/api/hub/jobs")
                .param("kind", "deadletter").param("q", asyncKey), HUB, tenant);
        // q matches handler/element text; fall back to id lookup below.
        JsonNode deadAll = ok(get("/api/hub/jobs")
                .param("kind", "deadletter").param("perPage", "100"),
                HUB, tenant);
        assertThat(deadAll.toString()).contains(job.getId());
        assertThat(deadAll.path("counts").path("deadletter").asLong())
                .isGreaterThanOrEqualTo(1);
        JsonNode jobDetail = ok(get("/api/hub/jobs/bpmn/deadletter/"
                + job.getId()), HUB, tenant);
        assertThat(jobDetail.path("kind").asText()).isEqualTo("deadletter");
        assertThat(jobDetail.has("stacktrace")).isTrue();
        // Other tenant cannot see or retry it.
        mvc.perform(as(get("/api/hub/jobs/bpmn/deadletter/" + job.getId()),
                "olivia", HUB, otherTenant))
                .andExpect(status().isNotFound());

        // Retry + execute now: service task runs, review task appears.
        JsonNode retried = ok(post("/api/hub/jobs/bpmn/deadletter/"
                + job.getId() + "/actions"), HUB, tenant,
                "{\"action\":\"retry\",\"retries\":3,\"executeNow\":true,"
                        + "\"reason\":\"hub retry\"}");
        assertThat(retried.path("kind").asText()).isEqualTo("executed");
        assertThat(managementService.createDeadLetterJobQuery()
                .jobId(job.getId()).count()).isZero();
        // Manual execute or the executor may run it; either way the
        // review task appears and the variable lands exactly once.
        for (int i = 0; i < 150 && taskService.createTaskQuery()
                .processInstanceId(process.getId()).count() == 0; i++) {
            Thread.sleep(100);
        }
        assertThat(taskService.createTaskQuery()
                .processInstanceId(process.getId()).count()).isEqualTo(1);
        assertThat(runtimeService.getVariable(process.getId(), "hubJobRan"))
                .isEqualTo(true);

        // Timer job: reschedule then execute through Hub.
        String timerKey = "hubTimer" + suffix;
        deployTimerProcess(timerKey);
        var timerProcess = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(timerKey).tenantId(tenant).start();
        Job timer = managementService.createTimerJobQuery()
                .processInstanceId(timerProcess.getId()).singleResult();
        assertThat(timer).isNotNull();
        JsonNode timers = ok(get("/api/hub/jobs")
                .param("kind", "timer").param("perPage", "100"), HUB, tenant);
        assertThat(timers.toString()).contains(timer.getId());
        JsonNode rescheduleResult = ok(post("/api/hub/jobs/bpmn/timer/"
                + timer.getId() + "/actions"), HUB, tenant,
                "{\"action\":\"reschedule\","
                        + "\"dueDate\":\"2030-01-01T00:00:00Z\"}");
        String rescheduledId = rescheduleResult.path("id").asText();
        Job rescheduled = managementService.createTimerJobQuery()
                .jobId(rescheduledId).singleResult();
        assertThat(rescheduled).isNotNull();
        assertThat(rescheduled.getDuedate().toInstant().toString())
                .startsWith("2030-01-01");
        ok(post("/api/hub/jobs/bpmn/timer/" + rescheduledId + "/actions"),
                HUB, tenant, "{\"action\":\"execute\"}");
        for (int i = 0; i < 150 && taskService.createTaskQuery()
                .processInstanceId(timerProcess.getId()).count() == 0;
                i++) {
            Thread.sleep(100);
        }
        assertThat(taskService.createTaskQuery()
                .processInstanceId(timerProcess.getId()).count())
                .isEqualTo(1);

        JsonNode audit = ok(get("/api/hub/audit")
                .param("category", "HUB").param("limit", "200"), HUB, tenant);
        assertThat(audit.path("items").toString()).contains("job.retry");
        assertThat(audit.path("items").toString())
                .contains("job.reschedule");
    }

    @Test
    void contentAdminIndexRebuildAndIdentity() throws Exception {
        String name = "hub-note-" + suffix + ".txt";
        ContentItemEntity item = contentService.createLegacyFile(
                new ContentCaller(tenant, "someone-else", Set.of(), false),
                new com.example.spike.content.api.ContentFileService.LegacyFileCommand(null, name,
                        "hub content body".getBytes(StandardCharsets.UTF_8),
                        null, null, "library", "hub test", null, null));

        JsonNode list = ok(get("/api/hub/content-items")
                .param("q", name), HUB, tenant);
        assertThat(list.path("total").asInt()).isEqualTo(1);
        JsonNode detail = ok(get("/api/hub/content-items/" + item.getId()),
                HUB, tenant);
        assertThat(detail.path("name").asText()).isEqualTo(name);
        assertThat(detail.path("versions").size()).isEqualTo(1);
        assertThat(detail.path("previewAvailable").asBoolean()).isTrue();

        MvcResult download = mvc.perform(as(
                get("/api/hub/content-items/" + item.getId() + "/download"),
                "olivia", HUB, tenant))
                .andExpect(status().isOk()).andReturn();
        assertThat(download.getResponse().getContentAsString())
                .contains("hub content body");
        // Preview rendition (txt -> thumbnail PNG) is served.
        mvc.perform(as(get("/api/hub/content-items/" + item.getId()
                + "/preview"), "olivia", HUB, tenant))
                .andExpect(status().isOk());
        // Other tenant: 404 on detail/download/delete.
        mvc.perform(as(get("/api/hub/content-items/" + item.getId()),
                "olivia", HUB, otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(post("/api/hub/content-items/" + item.getId()
                + "/delete"), "olivia", HUB, otherTenant, "{}"))
                .andExpect(status().isNotFound());

        // Index status + rebuild through the Hub gate.
        String processKey = "hubIdx" + suffix;
        deployProcess(processKey);
        runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant).start();
        JsonNode statusBefore = ok(get("/api/hub/indexes"), HUB, tenant);
        assertThat(statusBefore.path("contentItems").asLong())
                .isGreaterThanOrEqualTo(1);
        JsonNode rebuild = ok(post("/api/hub/indexes/rebuild"), HUB, tenant,
                null);
        assertThat(rebuild.path("status").asText()).isEqualTo("completed");
        assertThat(rebuild.path("indexed").path("process").asLong())
                .isGreaterThanOrEqualTo(1);
        JsonNode statusAfter = ok(get("/api/hub/indexes"), HUB, tenant);
        assertThat(statusAfter.path("byType").path("process").asLong())
                .isGreaterThanOrEqualTo(1);

        // Identity read view: caller tenant only, no write widening.
        JsonNode identity = ok(get("/api/hub/identity"), HUB, tenant);
        assertThat(identity.path("tenantId").asText()).isEqualTo(tenant);
        assertThat(identity.path("tenants").size()).isEqualTo(1);
        assertThat(identity.has("users")).isTrue();
        assertThat(identity.has("groups")).isTrue();

        // Content delete + audit.
        JsonNode deleted = ok(post("/api/hub/content-items/" + item.getId()
                + "/delete"), HUB, tenant,
                "{\"reason\":\"hub cleanup\"}");
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
        mvc.perform(as(get("/api/hub/content-items/" + item.getId()),
                "olivia", HUB, tenant)).andExpect(status().isNotFound());
        JsonNode audit = ok(get("/api/hub/audit")
                .param("category", "HUB").param("limit", "200"), HUB, tenant);
        String auditText = audit.path("items").toString();
        assertThat(auditText).contains("content.delete");
        assertThat(auditText).contains("content.view");
        assertThat(auditText).contains("index.rebuild");
    }

    // --- deploy helpers --------------------------------------------------

    private String deployProcess(String key) {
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
        return repositoryService.createDeployment().tenantId(tenant)
                .name(key).addString(key + ".bpmn20.xml", xml).deploy()
                .getId();
    }

    private void deployAsyncProcess(String key) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="work" name="Work" flowable:async="true"
                        flowable:failedJobRetryTimeCycleValue="R3/PT1S"
                        flowable:expression="${hubShouldFail ? armyMissingBean.fail() : execution.setVariable('hubJobRan', true)}"/>
                    <userTask id="review" name="Review"
                        flowable:assignee="olivia"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                    <sequenceFlow id="f2" sourceRef="work" targetRef="review"/>
                    <sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key, key);
        repositoryService.createDeployment().tenantId(tenant)
                .name(key).addString(key + ".bpmn20.xml", xml).deploy();
    }

    private void deployTimerProcess(String key) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <intermediateCatchEvent id="wait" name="Wait">
                      <timerEventDefinition>
                        <timeDuration>PT2H</timeDuration>
                      </timerEventDefinition>
                    </intermediateCatchEvent>
                    <userTask id="review" name="Review"
                        flowable:assignee="olivia"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                    <sequenceFlow id="f2" sourceRef="wait" targetRef="review"/>
                    <sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key, key);
        repositoryService.createDeployment().tenantId(tenant)
                .name(key).addString(key + ".bpmn20.xml", xml).deploy();
    }

    private void deployCase(String key) {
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
        cmmnRepositoryService.createDeployment().tenantId(tenant)
                .name(key).addString(key + ".cmmn", xml).deploy();
    }

    // --- http helpers ------------------------------------------------------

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
                        String groups, String tenantId) throws Exception {
        return ok(builder, groups, tenantId, null);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String tenantId, String body)
            throws Exception {
        MvcResult result = mvc.perform(as(builder, "olivia", groups,
                tenantId, body)).andExpect(status().isOk()).andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(content);
    }

    @SuppressWarnings("unused")
    private Map<String, Object> unused(Map<String, Object> map) {
        return map;
    }
}
