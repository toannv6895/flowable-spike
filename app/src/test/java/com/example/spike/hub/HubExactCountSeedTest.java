package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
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
 * hub-inspect-2 cluster A seed proof: 2,100 running processes
 * (each with an assigned task + timer job) in one tenant — past
 * the old 2,000 merge cap — plus a second tenant and a CMMN case
 * task. Exact totals come from engine count(), paging walks the
 * merged window without duplicates, q/derived status stay
 * honestly lower-bound, the oldest timer job is reachable by
 * direct lookup, and object/list variables round-trip with
 * nested secret masking.
 */
@SpringBootTest
class HubExactCountSeedTest {

    private static final String HUB = "access-forms,access-hub";
    private static final int SEED = 2100;

    @Autowired WebApplicationContext context;
    @Autowired RepositoryService repositoryService;
    @Autowired RuntimeService runtimeService;
    @Autowired ManagementService managementService;
    @Autowired CmmnRepositoryService cmmnRepositoryService;
    @Autowired CmmnRuntimeService cmmnRuntimeService;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "hubseed-" + System.nanoTime();
    private final String otherTenant = "hubseed-other-"
            + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void exactCountsPagingJobsAndVariablesBeyondOldCap()
            throws Exception {
        String processKey = "hubSeedProc" + suffix;
        String caseKey = "hubSeedCase" + suffix;
        deployProcess(processKey, tenant);
        deployCase(caseKey, tenant);
        String firstId = null;
        for (int i = 0; i < SEED; i++) {
            var instance = runtimeService
                    .createProcessInstanceBuilder()
                    .processDefinitionKey(processKey).tenantId(tenant)
                    .businessKey("BK-SEED-" + i).start();
            if (firstId == null) {
                firstId = instance.getId();
            }
        }
        // Second tenant: same definition key shape, 3 instances.
        deployProcess(processKey, otherTenant);
        for (int i = 0; i < 3; i++) {
            runtimeService.createProcessInstanceBuilder()
                    .processDefinitionKey(processKey)
                    .tenantId(otherTenant)
                    .businessKey("BK-OTHER-" + i).start();
        }
        var caseInstance = cmmnRuntimeService
                .createCaseInstanceBuilder().caseDefinitionKey(caseKey)
                .tenantId(tenant).start();
        try {
            // Exact process total beyond the old cap.
            JsonNode processes = ok(get("/api/hub/instances")
                    .param("type", "process")
                    .param("definitionKey", processKey)
                    .param("perPage", "20"), tenant);
            assertThat(processes.path("total").asLong())
                    .isEqualTo(SEED);
            assertThat(processes.path("truncated").asBoolean())
                    .isFalse();
            assertThat(processes.path("totalIsLowerBound")
                    .asBoolean()).isFalse();
            assertThat(processes.path("scanLimit").isNull()).isTrue();
            assertThat(processes.path("items")).hasSize(20);

            // Status=running is an exact engine predicate.
            JsonNode running = ok(get("/api/hub/instances")
                    .param("type", "process").param("status", "running")
                    .param("definitionKey", processKey), tenant);
            assertThat(running.path("total").asLong()).isEqualTo(SEED);
            assertThat(running.path("totalIsLowerBound").asBoolean())
                    .isFalse();

            // Walk every page: no duplicates, no missing rows.
            Set<String> seen = new HashSet<>();
            for (int page = 0; page * 200 < SEED; page++) {
                JsonNode slice = ok(get("/api/hub/instances")
                        .param("type", "process")
                        .param("definitionKey", processKey)
                        .param("page", String.valueOf(page))
                        .param("perPage", "200"), tenant);
                for (JsonNode item : slice.path("items")) {
                    assertThat(seen.add(item.path("id").asText()))
                            .as("duplicate id across pages")
                            .isTrue();
                }
            }
            assertThat(seen).hasSize(SEED);

            // Page too deep is a clean 400.
            mvc.perform(as(get("/api/hub/instances")
                    .param("page", "50").param("perPage", "200"),
                    tenant)).andExpect(status().isBadRequest());

            // Tenant isolation: other tenant sees only its 3,
            // and this tenant's instance detail is 404 there.
            JsonNode other = ok(get("/api/hub/instances")
                    .param("type", "process")
                    .param("definitionKey", processKey), otherTenant);
            assertThat(other.path("total").asLong()).isEqualTo(3);
            mvc.perform(as(get("/api/hub/instances/process/"
                    + firstId), otherTenant))
                    .andExpect(status().isNotFound());

            // q is not exact-pushable: honest lower bound.
            JsonNode queried = ok(get("/api/hub/instances")
                    .param("type", "process")
                    .param("definitionKey", processKey)
                    .param("q", "BK-SEED-2099")
                    .param("perPage", "20"), tenant);
            assertThat(queried.path("totalIsLowerBound").asBoolean())
                    .isTrue();

            // Tasks: BPMN tasks counted once; the CMMN human task
            // appears exactly once through the shared task table.
            JsonNode tasks = ok(get("/api/hub/instances")
                    .param("type", "task")
                    .param("definitionKey", "review")
                    .param("perPage", "5"), tenant);
            assertThat(tasks.path("total").asLong()).isEqualTo(SEED);
            JsonNode caseTasks = ok(get("/api/hub/instances")
                    .param("type", "task")
                    .param("definitionKey", "main"), tenant);
            assertThat(caseTasks.path("total").asLong())
                    .as(caseTasks.toString()).isEqualTo(1);
            assertThat(caseTasks.path("items").get(0)
                    .path("parentId").asText())
                    .isEqualTo(caseInstance.getId());

            // Derived status stays lower-bound beyond the window.
            JsonNode assigned = ok(get("/api/hub/instances")
                    .param("type", "task").param("status", "assigned")
                    .param("definitionKey", "review")
                    .param("perPage", "5"), tenant);
            assertThat(assigned.path("totalIsLowerBound").asBoolean())
                    .isTrue();
            assertThat(assigned.path("items")).hasSize(5);

            // Overview counts are engine counts, not scan sizes.
            JsonNode overview = ok(get("/api/hub/overview"), tenant);
            assertThat(overview.path("instances").path("processes")
                    .asLong()).isGreaterThanOrEqualTo(SEED);
            assertThat(overview.path("instances").path("truncated")
                    .asBoolean()).isFalse();
            assertThat(overview.path("jobs").path("timer").asLong())
                    .isGreaterThanOrEqualTo(SEED);
            assertThat(overview.path("jobs").path("truncated")
                    .asBoolean()).isFalse();

            // Timer jobs: exact total; oldest job (outside the
            // first window) reachable by direct lookup.
            JsonNode timerJobs = ok(get("/api/hub/jobs")
                    .param("kind", "timer").param("perPage", "5"),
                    tenant);
            assertThat(timerJobs.path("total").asLong())
                    .isGreaterThanOrEqualTo(SEED);
            assertThat(timerJobs.path("totalIsLowerBound")
                    .asBoolean()).isFalse();
            String oldestJobId = managementService
                    .createTimerJobQuery().jobTenantId(tenant)
                    .orderByJobCreateTime().asc().listPage(0, 1)
                    .get(0).getId();
            JsonNode jobDetail = ok(get("/api/hub/jobs/bpmn/timer/"
                    + oldestJobId), tenant);
            assertThat(jobDetail.path("id").asText())
                    .isEqualTo(oldestJobId);
            mvc.perform(as(get("/api/hub/jobs/bpmn/timer/"
                    + oldestJobId), otherTenant))
                    .andExpect(status().isNotFound());

            // Deployments: definitionKey exact filter.
            JsonNode deployments = ok(get("/api/hub/deployments")
                    .param("engine", "bpmn")
                    .param("definitionKey", processKey), tenant);
            assertThat(deployments.path("total").asLong())
                    .isGreaterThanOrEqualTo(1);
            assertThat(deployments.path("totalIsLowerBound")
                    .asBoolean()).isFalse();
            assertThat(deployments.path("items").get(0)
                    .path("definitions").get(0).path("key").asText())
                    .isEqualTo(processKey);

            // Object/list variable round-trip with nested mask.
            String setBody = """
                    {"action":"set","name":"payload","value":{
                      "customer":"Alice","apiToken":"nested-secret",
                      "amount":12,"ratio":1.5,
                      "lines":[{"sku":"A1","qty":2,
                                "password":"line-secret"}]}}
                    """;
            JsonNode afterSet = ok(post("/api/hub/instances/process/"
                    + firstId + "/variables"), tenant, setBody);
            String detailText = afterSet.toString();
            assertThat(detailText).contains("Alice").contains("A1")
                    .doesNotContain("nested-secret")
                    .doesNotContain("line-secret");
            String version = afterSet.path("variableVersions")
                    .path("payload").asText();
            assertThat(version).startsWith("v2:");

            JsonNode full = ok(get("/api/hub/instances/process/"
                    + firstId + "/variables/payload"), tenant);
            assertThat(full.path("kind").asText()).isEqualTo("object");
            assertThat(full.path("value").path("customer").asText())
                    .isEqualTo("Alice");
            assertThat(full.toString())
                    .doesNotContain("nested-secret");

            // Overwrite needs the v2 token; a v1 token conflicts.
            String overwrite = """
                    {"action":"set","name":"payload",
                     "expectedVersion":"%s",
                     "value":{"customer":"Bob","lines":[]}}
                    """.formatted(version);
            JsonNode afterOverwrite = ok(
                    post("/api/hub/instances/process/" + firstId
                            + "/variables"), tenant, overwrite);
            assertThat(afterOverwrite.path("variables")
                    .path("payload").path("customer").asText())
                    .isEqualTo("Bob");
            String stale = """
                    {"action":"set","name":"payload",
                     "expectedVersion":"v1:deadbeef",
                     "value":{"customer":"Eve"}}
                    """;
            mvc.perform(as(post("/api/hub/instances/process/"
                    + firstId + "/variables"), tenant, stale))
                    .andExpect(status().isConflict());

            // Too-deep object is a 400, nothing written.
            String deep = """
                    {"action":"set","name":"deep","value":
                     {"a":{"b":{"c":{"d":{"e":{"f":1}}}}}}}
                    """;
            mvc.perform(as(post("/api/hub/instances/process/"
                    + firstId + "/variables"), tenant, deep))
                    .andExpect(status().isBadRequest());
        } finally {
            cleanup(tenant);
            cleanup(otherTenant);
            try {
                cmmnRuntimeService.terminateCaseInstance(
                        caseInstance.getId());
            } catch (RuntimeException ignored) {
                // already finished
            }
        }
    }

    private void cleanup(String tenantId) {
        while (true) {
            var page = runtimeService.createProcessInstanceQuery()
                    .processInstanceTenantId(tenantId)
                    .listPage(0, 500);
            if (page.isEmpty()) {
                return;
            }
            for (var instance : page) {
                try {
                    runtimeService.deleteProcessInstance(
                            instance.getId(), "hub seed cleanup");
                } catch (RuntimeException ignored) {
                    // already gone
                }
            }
        }
    }

    private void deployProcess(String key, String tenantId) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="review" name="Review"
                        flowable:assignee="olivia"/>
                    <boundaryEvent id="timer" attachedToRef="review"
                        cancelActivity="false">
                      <timerEventDefinition>
                        <timeDuration>PT2H</timeDuration>
                      </timerEventDefinition>
                    </boundaryEvent>
                    <endEvent id="end"/>
                    <endEvent id="timerEnd"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <sequenceFlow id="f3" sourceRef="timer" targetRef="timerEnd"/>
                  </process>
                </definitions>
                """.formatted(key, key);
        repositoryService.createDeployment().tenantId(tenantId)
                .name(key).addString(key + ".bpmn20.xml", xml).deploy();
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

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String tenantId) {
        return as(builder, tenantId, null);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String tenantId, String body) {
        var request = builder.header("X-User", "olivia")
                .header("X-Tenant", tenantId)
                .header("X-Groups", HUB);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return request;
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String tenantId) throws Exception {
        return ok(builder, tenantId, null);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String tenantId, String body) throws Exception {
        MvcResult result = mvc.perform(as(builder, tenantId, body))
                .andExpect(status().isOk()).andReturn();
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }
}
