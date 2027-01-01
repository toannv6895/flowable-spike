package com.example.spike.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.search.application.SearchIndexPort;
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
 * Search index + Reports backend: after-commit indexing on a
 * bounded executor (prod-blocker 2026-12-23: synchronous afterCommit
 * held a second pool connection and self-deadlocked the pool), so
 * assertions poll briefly for the index to catch up. Global Work
 * search, the six demo reports
 * (incl. heat-map matrix), variable extractor, rebuild idempotence,
 * query-model execution on the index, and permission/tenant
 * filtering before counts.
 */
@SpringBootTest
class SearchReportsBackendTest {

    private static final String WORK = "access-forms";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";

    @Autowired WebApplicationContext context;
    @Autowired RepositoryService repositoryService;
    @Autowired RuntimeService runtimeService;
    @Autowired TaskService taskService;
    @Autowired CmmnRepositoryService cmmnRepositoryService;
    @Autowired CmmnRuntimeService cmmnRuntimeService;
    @Autowired CmmnTaskService cmmnTaskService;
    @Autowired SearchIndexPort index;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "sr-" + System.nanoTime();
    private final String otherTenant = "sr-other-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void indexLifecycleSearchAndReports() throws Exception {
        String caseKey = "srCase" + suffix;
        String processKey = "srProc" + suffix;
        deployCase(caseKey);
        deployProcess(processKey);
        // Extractor is opt-in (default deny): allowlist the variables
        // this test searches/reports on before starting instances.
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                "olivia", DESIGNER, tenant,
                "{\"variables\":[\"customerName\",\"businessStatus\"]}");
        ok(put("/api/search/variable-extractors/process/" + processKey),
                "olivia", DESIGNER, tenant,
                "{\"variables\":[\"customerName\"]}");
        var alice = startCase(caseKey, Map.of(
                "customerName", "Alice Nguyen",
                "businessStatus", "APPROVED"));
        var bob = startCase(caseKey, Map.of(
                "customerName", "Bob Tran",
                "businessStatus", "PENDING"));
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(processKey).tenantId(tenant)
                .businessKey("BK-P1")
                .variable("customerName", "Carol Pham").start();

        // Indexed synchronously after commit: text + type filters.
        JsonNode aliceSearch = awaitSearchTotal(() -> get("/api/search/work")
                .param("q", "alice").param("type", "case"),
                "olivia", WORK, tenant, 1);
        assertThat(aliceSearch.path("total").asInt()).isEqualTo(1);
        assertThat(aliceSearch.path("items").get(0).path("id").asText())
                .isEqualTo(alice.getId());
        // List view carries no extracted variables (bulk disclosure).
        assertThat(aliceSearch.path("items").get(0).has("variables"))
                .isFalse();
        assertThat(aliceSearch.path("indexState").asText())
                .isEqualTo("READY");
        JsonNode taskSearch = awaitSearchTotal(() -> get("/api/search/work")
                .param("type", "task").param("assignee", "olivia"),
                "olivia", WORK, tenant, 3);
        assertThat(taskSearch.path("total").asInt()).isEqualTo(3);

        // Terminate Alice, complete Bob's task through Work actions.
        cmmnRuntimeService.terminateCaseInstance(alice.getId());
        Task bobTask = cmmnTaskService.createTaskQuery()
                .caseInstanceId(bob.getId()).singleResult();
        ok(post("/api/work/tasks/" + bobTask.getId() + "/actions"),
                "olivia", WORK, tenant, "{\"action\":\"complete\"}");
        JsonNode aliceAfter = awaitSearchTotal(() -> get("/api/search/work")
                .param("q", "alice").param("type", "case"),
                "olivia", WORK, tenant, 1);
        long aliceDeadline = System.currentTimeMillis() + 5000;
        while (!aliceAfter.path("items").get(0).path("status")
                .asText().matches("terminated|completed")
                && System.currentTimeMillis() < aliceDeadline) {
            Thread.sleep(50);
            aliceAfter = ok(get("/api/search/work")
                    .param("q", "alice").param("type", "case"),
                    "olivia", WORK, tenant);
        }
        assertThat(aliceAfter.path("items").get(0).path("status")
                .asText()).isIn("terminated", "completed");
        assertThat(aliceAfter.path("items").get(0).path("endTime")
                .isNull()).isFalse();
        JsonNode bobTaskAfter = awaitSearchTotal(() -> get("/api/search/work")
                .param("type", "task").param("status", "completed"),
                "olivia", WORK, tenant, 1);
        assertThat(bobTaskAfter.toString()).contains(bobTask.getId());

        // Reports cross-checked against engine truth for the tenant.
        long engineCases = cmmnRuntimeService.createCaseInstanceQuery()
                .list().stream()
                .filter(i -> tenant.equals(i.getTenantId())).count();
        JsonNode caseCount = ok(get("/api/reports/case-instance-count"),
                "olivia", WORK, tenant);
        assertThat(caseCount.path("total").asInt()).isEqualTo(2);
        assertThat(caseCount.path("groups").get(0).path("key").asText())
                .isEqualTo(caseKey);
        assertThat(caseCount.path("groups").get(0).path("count")
                .asInt()).isEqualTo(2);
        assertThat(engineCases).isLessThanOrEqualTo(2);
        JsonNode processCount = ok(
                get("/api/reports/process-instance-count")
                        .param("groupBy", "status"),
                "olivia", WORK, tenant);
        assertThat(processCount.path("total").asInt()).isEqualTo(1);
        JsonNode caseInstances = ok(get("/api/reports/case-instances")
                .param("definitionKey", caseKey)
                .param("perPage", "1"),
                "olivia", WORK, tenant);
        assertThat(caseInstances.path("total").asInt()).isEqualTo(2);
        assertThat(caseInstances.path("items").size()).isEqualTo(1);
        JsonNode processInstances = ok(
                get("/api/reports/process-instances"),
                "olivia", WORK, tenant);
        assertThat(processInstances.path("items").get(0).path("id")
                .asText()).isEqualTo(process.getId());

        // Human tasks grouped by assignee with open/completed split.
        JsonNode human = ok(get("/api/reports/human-tasks"),
                "olivia", WORK, tenant);
        assertThat(human.path("total").asInt()).isEqualTo(3);
        JsonNode oliviaGroup = human.path("groups").get(0);
        assertThat(oliviaGroup.path("key").asText()).isEqualTo("olivia");
        assertThat(oliviaGroup.path("count").asInt()).isEqualTo(3);
        assertThat(oliviaGroup.path("completed").asInt())
                .isGreaterThanOrEqualTo(1);

        // Heat-map: status rows x day columns, matrix sums to total.
        String from = LocalDate.now(ZoneOffset.UTC).minusDays(1)
                .toString();
        String to = LocalDate.now(ZoneOffset.UTC).plusDays(1).toString();
        JsonNode heat = ok(get("/api/reports/heat-map")
                .param("type", "case").param("groupBy", "status")
                .param("bucket", "day").param("from", from)
                .param("to", to),
                "olivia", WORK, tenant);
        assertThat(heat.path("total").asInt()).isEqualTo(2);
        assertThat(heat.path("cols").size()).isEqualTo(3);
        assertThat(heat.path("rows").size()).isGreaterThanOrEqualTo(1);
        long matrixSum = 0;
        for (JsonNode row : heat.path("matrix")) {
            for (JsonNode cell : row) {
                matrixSum += cell.asLong();
            }
        }
        assertThat(matrixSum).isEqualTo(2);
        assertThat(heat.path("max").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(heat.path("cells").size()).isEqualTo(
                heat.path("rows").size() * heat.path("cols").size());
        for (JsonNode cell : heat.path("cells")) {
            assertThat(cell.path("intensity").asDouble())
                    .isBetween(0.0, 1.0);
        }
        // Report library lists the six demo keys; unknown key 404s.
        JsonNode library = ok(get("/api/reports"), "olivia", WORK,
                tenant);
        assertThat(library.path("items").size()).isEqualTo(6);
        mvc.perform(as(get("/api/reports/nope"), "olivia", WORK, tenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("SEARCH_REPORT_NOT_FOUND"));
        mvc.perform(as(get("/api/reports/heat-map")
                        .param("groupBy", "day"),
                        "olivia", WORK, tenant))
                .andExpect(status().isBadRequest());
    }

    @Test
    void extractorRebuildIdempotentAndDefaultDeny() throws Exception {
        String caseKey = "srExt" + suffix;
        deployCase(caseKey);
        // Extractor limits indexed variables to customerName only.
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                "olivia", DESIGNER, tenant,
                "{\"variables\":[\"customerName\"]}");
        String hiddenToken = "secretToken" + suffix;
        startCase(caseKey, Map.of("customerName", "Dana Le",
                "secretNote", hiddenToken));
        JsonNode bySecret = ok(get("/api/search/work")
                .param("q", hiddenToken), "olivia", WORK, tenant);
        assertThat(bySecret.path("total").asInt()).isZero();
        JsonNode byName = awaitSearchTotal(() -> get("/api/search/work")
                .param("q", "dana").param("type", "case"),
                "olivia", WORK, tenant, 1);
        assertThat(byName.path("total").asInt()).isEqualTo(1);
        assertThat(byName.path("items").get(0).has("variables"))
                .isFalse();

        // Wipe the tenant index, rebuild, verify + idempotence.
        index.deleteTenant(tenant);
        JsonNode job = ok(post("/api/search/index/rebuild"), "olivia",
                DESIGNER, tenant, null);
        assertThat(job.path("status").asText()).isEqualTo("completed");
        assertThat(job.path("indexed").path("case").asLong())
                .isEqualTo(1);
        JsonNode jobAgain = ok(
                get("/api/search/index/rebuild/" + job.path("id")
                        .asText()),
                "olivia", WORK, tenant);
        assertThat(jobAgain.path("status").asText())
                .isEqualTo("completed");
        JsonNode rebuilt = ok(post("/api/search/index/rebuild"),
                "olivia", DESIGNER, tenant, null);
        assertThat(rebuilt.path("indexed").path("total").asLong())
                .isEqualTo(job.path("indexed").path("total").asLong());
        JsonNode after = ok(get("/api/search/work")
                .param("q", "dana").param("type", "case"),
                "olivia", WORK, tenant);
        assertThat(after.path("total").asInt()).isEqualTo(1);
        JsonNode statusView = ok(get("/api/search/index/status"),
                "olivia", "access-hub", tenant);
        assertThat(statusView.path("byType").path("case").asLong())
                .isEqualTo(1);
        // Rebuild needs the design write gate.
        mvc.perform(as(post("/api/search/index/rebuild"), "olivia",
                        WORK, tenant))
                .andExpect(status().isForbidden());
        // Removing the extractor + rebuild extracts nothing again
        // (default deny): neither the secret nor the name is indexed.
        mvc.perform(as(delete(
                        "/api/search/variable-extractors/case/"
                                + caseKey),
                        "olivia", DESIGNER, tenant))
                .andExpect(status().isNoContent());
        ok(post("/api/search/index/rebuild"), "olivia", DESIGNER,
                tenant, null);
        JsonNode secretNow = ok(get("/api/search/work")
                .param("q", hiddenToken), "olivia", WORK, tenant);
        assertThat(secretNow.path("total").asInt()).isZero();
        JsonNode nameNow = ok(get("/api/search/work")
                .param("q", "dana").param("type", "case"),
                "olivia", WORK, tenant);
        assertThat(nameNow.path("total").asInt()).isZero();
    }

    @Test
    void permissionAndTenantFilteringBeforeCounts() throws Exception {
        String caseKey = "srPol" + suffix;
        deployCase(caseKey);
        String policyKey = "srPolicy" + suffix;
        ok(put("/api/platform-api/security-models/" + policyKey),
                "olivia", DESIGNER, tenant,
                "{\"name\":\"SR Policy\",\"permissionMappings\":["
                        + matrixEntry("case.view", true, false, false,
                                false, false)
                        + "]}");
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                "olivia", DESIGNER, tenant,
                "{\"variables\":[\"customerName\",\"owner\","
                        + "\"securityPolicyKey\"]}");
        startCase(caseKey, Map.of("customerName", "Eve Owner",
                "owner", "alice", "securityPolicyKey", policyKey));
        JsonNode alice = awaitSearchTotal(() -> get("/api/search/work")
                .param("q", "eve").param("type", "case"),
                "alice", WORK, tenant, 1);
        assertThat(alice.path("total").asInt()).isEqualTo(1);
        JsonNode outsider = ok(get("/api/search/work")
                .param("q", "eve").param("type", "case"),
                "outsider", WORK, tenant);
        assertThat(outsider.path("total").asInt()).isZero();
        JsonNode outsiderReport = ok(
                get("/api/reports/case-instance-count"),
                "outsider", WORK, tenant);
        assertThat(outsiderReport.path("total").asInt()).isZero();
        JsonNode aliceReport = ok(
                get("/api/reports/case-instance-count"),
                "alice", WORK, tenant);
        assertThat(aliceReport.path("total").asInt()).isEqualTo(1);
        JsonNode otherTenantSearch = ok(get("/api/search/work")
                .param("q", "eve"), "alice", WORK, otherTenant);
        assertThat(otherTenantSearch.path("total").asInt()).isZero();
    }

    @Test
    void queryModelExecutesOnIndexWithoutReadBackfill() throws Exception {
        String caseKey = "srQry" + suffix;
        deployCase(caseKey);
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                "olivia", DESIGNER, tenant,
                "{\"variables\":[\"customerName\",\"urgencyFlag\"]}");
        var done = startCase(caseKey, Map.of(
                "customerName", "Frank Done", "urgencyFlag", true));
        startCase(caseKey, Map.of(
                "customerName", "Grace Live", "urgencyFlag", false));
        cmmnRuntimeService.terminateCaseInstance(done.getId());
        String template = """
                {"bool":{"must":[{"term":{"caseDefinitionKey":"%s"}}
                <#if state == "completed">,{"exists":{"field":"endTime"}}</#if>
                ]<#if state == "active">,"must_not":[{"exists":{"field":"endTime"}}]</#if>}}
                """.formatted(caseKey);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "SR Query");
        body.put("type", "template-query");
        body.put("subType", "safe-query");
        body.put("sourceIndex", "case-instances");
        body.put("parameters", mapper.readTree(
                "{\"state\":{\"type\":\"string\",\"index\":0,"
                        + "\"mandatory\":true}}"));
        body.put("templateFilter", template);
        ok(put("/api/platform-api/query-models/srQuery" + suffix),
                "olivia", DESIGNER, tenant,
                mapper.writeValueAsString(body));
        String url = "/api/search/query-case-instances/query/srQuery"
                + suffix;
        // Index refresh is eventual (after-commit executor): the
        // terminated case can still read as active and the live
        // case may not be indexed yet in the same instant, so poll
        // until both query states settle. Assertions unchanged.
        JsonNode active = null;
        JsonNode completed = null;
        long settleDeadline = System.currentTimeMillis() + 30000;
        while (System.currentTimeMillis() < settleDeadline) {
            active = ok(post(url), "olivia", WORK, tenant,
                    "{\"parameters\":{\"state\":\"active\"}}");
            completed = ok(post(url), "olivia", WORK, tenant,
                    "{\"parameters\":{\"state\":\"completed\"}}");
            if (active.path("total").asInt() == 1
                    && "Grace Live".equals(active.path("data").get(0)
                            .path("variables").path("customerName")
                            .asText())
                    && completed.path("total").asInt() == 1) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(active.path("total").asInt()).isEqualTo(1);
        assertThat(active.path("data").get(0).path("variables")
                .path("customerName").asText()).isEqualTo("Grace Live");
        assertThat(completed.path("total").asInt()).isEqualTo(1);
        // Reads never backfill: an empty index yields no rows until
        // an explicit admin rebuild runs.
        index.deleteTenant(tenant);
        JsonNode stale = ok(post(url), "olivia", WORK, tenant,
                "{\"parameters\":{\"state\":\"active\"}}");
        assertThat(stale.path("total").asInt()).isZero();
        ok(post("/api/search/index/rebuild"), "olivia", DESIGNER,
                tenant, null);
        JsonNode backfilled = ok(post(url), "olivia", WORK, tenant,
                "{\"parameters\":{\"state\":\"active\"}}");
        assertThat(backfilled.path("total").asInt()).isEqualTo(1);
    }

    @Test
    void taskClaimCompleteAbandonIndexLifecycle() throws Exception {
        Task task = taskService.newTask();
        task.setName("claimable-" + suffix);
        task.setTenantId(tenant);
        taskService.saveTask(task);
        taskService.addCandidateGroup(task.getId(), "approvers");
        // Candidate change has no engine event; claim refreshes it.
        ok(post("/api/work/tasks/" + task.getId() + "/claim"),
                "reviewer", "access-forms,approvers", tenant, "{}");
        JsonNode claimed = awaitSearchTotal(() -> get("/api/search/work")
                .param("type", "task").param("assignee", "reviewer"),
                "reviewer", WORK, tenant, 1);
        assertThat(claimed.path("total").asInt()).as(claimed.toString()).isEqualTo(1);
        assertThat(claimed.path("items").get(0)
                .path("candidateGroups").toString())
                .contains("approvers");
        ok(post("/api/work/tasks/" + task.getId() + "/actions"),
                "reviewer", WORK, tenant, "{\"action\":\"complete\"}");
        JsonNode completed = awaitSearchTotal(() -> get("/api/search/work")
                .param("type", "task").param("status", "completed")
                .param("q", "claimable-" + suffix),
                "reviewer", WORK, tenant, 1);
        assertThat(completed.path("total").asInt()).isEqualTo(1);

        Task abandoned = taskService.newTask();
        abandoned.setName("abandoned-" + suffix);
        abandoned.setTenantId(tenant);
        abandoned.setAssignee("olivia");
        taskService.saveTask(abandoned);
        ok(post("/api/work/tasks/" + abandoned.getId() + "/actions"),
                "olivia", WORK, tenant,
                "{\"action\":\"abandon\",\"reason\":\"no longer needed\"}");
        JsonNode gone = awaitSearchTotal(() -> get("/api/search/work")
                .param("q", "abandoned-" + suffix),
                "olivia", WORK, tenant, 0);
        assertThat(gone.path("total").asInt()).isZero();
    }

    // --- helpers ---

    /**
     * Polls a search until its total reaches {@code expected} (the
     * after-commit index refresh runs on an executor) or ~5 s pass;
     * returns the last response either way so the assertion that
     * follows reports the real total.
     */
    private JsonNode awaitSearchTotal(
            java.util.function.Supplier<
                    AbstractMockHttpServletRequestBuilder> request,
            String user, String groups, String tenantId,
            int expected) throws Exception {
        JsonNode last = null;
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            last = ok(request.get(), user, groups, tenantId);
            if (last.path("total").asInt() == expected) {
                return last;
            }
            Thread.sleep(50);
        }
        return last;
    }


    private String matrixEntry(String key, boolean owner,
                               boolean assignee, boolean candidate,
                               boolean participant, boolean watcher) {
        return """
                {"key":"%s","definition":{"label":"%s",
                 "permissionValues":{"owner":%s,"assignee":%s,
                  "candidate":%s,"participant":%s,"watcher":%s}}}
                """.formatted(key, key, owner, assignee, candidate,
                participant, watcher);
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
                .addString(key + ".cmmn", xml).deploy();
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
                        flowable:assignee="olivia"
                        flowable:candidateGroups="approvers"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key, key);
        repositoryService.createDeployment().tenantId(tenant)
                .addString(key + ".bpmn20.xml", xml).deploy();
    }

    private org.flowable.cmmn.api.runtime.CaseInstance startCase(
            String key, Map<String, Object> variables) {
        var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(key).tenantId(tenant);
        variables.forEach(builder::variable);
        return builder.start();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId) {
        return builder.header("X-User", user)
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String user, String groups, String tenantId)
            throws Exception {
        return ok(builder, user, groups, tenantId, null);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String user, String groups, String tenantId,
                        String body) throws Exception {
        var request = as(builder, user, groups, tenantId);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        MvcResult result = mvc.perform(request)
                .andExpect(status().isOk()).andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(content);
    }
}
