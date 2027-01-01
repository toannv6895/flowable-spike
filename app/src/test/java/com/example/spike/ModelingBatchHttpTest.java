package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.flowable.engine.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Ad-hoc subprocess + standard loop, CMMN applicability/completion-neutral/
 * case-roles, app package deploy/rollback, modeling permission gate and
 * security-policy enforcement. Engine facts these tests pin down (probed
 * against Flowable OSS 8.0.0): ad-hoc subprocesses execute for real but
 * inner activities start on demand; standardLoopCharacteristics is
 * ignored by the converter (activity runs once) so deploy compiles it
 * to a gateway loop-back; the CMMN converter XSD rejects
 * completionNeutralRule in itemControl and wants caseRoles after the
 * plan model, and the engine ignores applicability rules/case roles.
 */
// Governance fail-closed fixture: explicit designer-group legacy
// owner opt-in + isolated DB (shipped default is group:admin).
@SpringBootTest(properties = {
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:govfix-modelingbatch;DB_CLOSE_DELAY=-1"})
class ModelingBatchHttpTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String WRITE = "access-modeling-write";
    private static final String BASE = "/api/modeling/definitions";
    private static final String DESIGN = "/api/design";

    @Autowired private WebApplicationContext context;
    @Autowired private TaskService taskService;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(org.springframework.test.web.servlet.request
                        .MockMvcRequestBuilders.get("/")
                        .header("X-Groups", "access-modeling-write,access-design"))
                .build();
    }

    // --- BPMN ad-hoc + standard loop validation ---

    @Test
    void validateAdhocAndLoopProblems() throws Exception {
        String key = "validateAdhoc" + System.nanoTime();
        String content = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"ah","type":"adHocSubProcess","props":{"adHoc":true,
                    "adHocOrdering":"random","adHocCompletionCondition":"done",
                    "adHocCancelRemainingInstances":"yes"}},
                  {"id":"t","type":"userTask","props":{"loopType":"standard",
                    "loopMaximum":"0","multiInstance":"parallel",
                    "miCollection":"${items}"}},
                  {"id":"t2","type":"userTask","props":{"loopType":"standard"}},
                  {"id":"g","type":"exclusiveGateway","props":{"loopType":"standard",
                    "loopCondition":"${again}"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"ah"},
                          {"id":"f2","source":"ah","target":"t"},
                          {"id":"f3","source":"t","target":"end"}]}
                """;
        JsonNode problems = validate("bpmn", key, content, null);
        assertThat(problemIds(problems)).contains(
                "BPMN_ADHOC_ORDERING_INVALID",
                "BPMN_ADHOC_COMPLETION_CONDITION_INVALID",
                "BPMN_ADHOC_CANCEL_REMAINING_INVALID",
                "BPMN_ADHOC_EMPTY",
                "BPMN_LOOP_MAXIMUM_INVALID",
                "BPMN_LOOP_CONFLICTS_MULTI_INSTANCE",
                "BPMN_LOOP_CONDITION_MISSING",
                "BPMN_LOOP_NOT_ACTIVITY");
        // Ad-hoc children need no inner start/end: no subprocess problems.
        assertThat(problemIds(problems)).doesNotContain(
                "BPMN_SUBPROCESS_START_MISSING", "BPMN_SUBPROCESS_END_MISSING");

        String okContent = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"ah","type":"adHocSubProcess","props":{"adHoc":true,
                    "adHocOrdering":"sequential",
                    "adHocCompletionCondition":"${done}",
                    "adHocCancelRemainingInstances":false}},
                  {"id":"review","type":"userTask","props":{"parentId":"ah"}},
                  {"id":"retry","type":"serviceTask","props":{"loopType":"standard",
                    "loopCondition":"${retry < 3}","loopMaximum":"3",
                    "loopTestBefore":true}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"ah"},
                          {"id":"f2","source":"ah","target":"retry"},
                          {"id":"f3","source":"retry","target":"end"}]}
                """;
        String okXml = """
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:adHocSubProcess id="ah" ordering="Sequential"
                        cancelRemainingInstances="false">
                      <bpmn:userTask id="review"/>
                    </bpmn:adHocSubProcess>
                    <bpmn:serviceTask id="retry">
                      <bpmn:standardLoopCharacteristics testBefore="true" loopMaximum="3">
                        <bpmn:loopCondition>${retry &lt; 3}</bpmn:loopCondition>
                      </bpmn:standardLoopCharacteristics>
                    </bpmn:serviceTask>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key);
        JsonNode okProblems = validate("bpmn", key, okContent, okXml);
        assertThat(problemIds(okProblems)).doesNotContain(
                "BPMN_ADHOC_ORDERING_INVALID", "BPMN_ADHOC_EMPTY",
                "BPMN_LOOP_MAXIMUM_INVALID", "BPMN_LOOP_CONDITION_MISSING",
                "BPMN_LOOP_NOT_ACTIVITY", "BPMN_LOOP_CONFLICTS_MULTI_INSTANCE");
    }

    @Test
    void adhocDeployStartExecuteAndComplete() throws Exception {
        String key = "adhocProcess" + System.nanoTime();
        String content = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"adhoc","type":"adHocSubProcess","props":{"adHoc":true,
                    "adHocOrdering":"parallel",
                    "adHocCompletionCondition":"${done}"}},
                  {"id":"review","type":"userTask","props":{"parentId":"adhoc"}},
                  {"id":"approve","type":"userTask","props":{"parentId":"adhoc"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"adhoc"},
                          {"id":"f2","source":"adhoc","target":"end"}]}
                """;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:adHocSubProcess id="adhoc" ordering="Parallel"
                        cancelRemainingInstances="true">
                      <bpmn:userTask id="review" name="Review"/>
                      <bpmn:userTask id="approve" name="Approve"/>
                      <bpmn:completionCondition>${done}</bpmn:completionCondition>
                    </bpmn:adHocSubProcess>
                    <bpmn:endEvent id="end"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="adhoc"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="adhoc" targetRef="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key);
        saveModeling("bpmn", key, content, xml);
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key));
        String processId = startBpmn(key, "{\"variables\":{\"done\":false}}");

        // Inner activities do not start on their own; both are enabled.
        assertThat(taskService.createTaskQuery()
                .processInstanceId(processId).count()).isZero();
        MvcResult view = mockMvc.perform(get("/api/modeling/processes/"
                        + processId + "/adhoc")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processExists").value(true))
                .andReturn();
        JsonNode executions = read(view).path("adhocExecutions");
        assertThat(executions.size()).isEqualTo(1);
        assertThat(executions.get(0).path("activityId").asText()).isEqualTo("adhoc");
        assertThat(executions.get(0).path("enabledActivities").toString())
                .contains("review", "approve");

        // Unknown activity is a clear 409; review executes for real.
        mockMvc.perform(post("/api/modeling/processes/" + processId + "/adhoc/execute")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":\"nope\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/modeling/processes/" + processId + "/adhoc/execute")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityId\":\"review\"}"))
                .andExpect(status().isOk());
        var tasks = taskService.createTaskQuery()
                .processInstanceId(processId).list();
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).getTaskDefinitionKey()).isEqualTo("review");
        taskService.complete(tasks.get(0).getId());

        // Completion condition ${done}=false keeps the ad-hoc alive;
        // explicit complete ends the process.
        mockMvc.perform(post("/api/modeling/processes/" + processId + "/adhoc/complete")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processExists").value(false));

        // Another tenant cannot see the (now ended) process either.
        mockMvc.perform(get("/api/modeling/processes/" + processId + "/adhoc")
                        .header(USER, "other").header(TENANT, "other-tenant")
                        .header(GROUPS, WRITE))
                .andExpect(status().isNotFound());
    }

    @Test
    void standardLoopCompilesAndRepeats() throws Exception {
        String key = "loopProcess" + System.nanoTime();
        String content = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"bump","type":"userTask","props":{"loopType":"standard",
                    "loopMaximum":"2","loopTestBefore":false}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"bump"},
                          {"id":"f2","source":"bump","target":"end"}]}
                """;
        String xml = loopXml(key, "false", "2", null);
        saveModeling("bpmn", key, content, xml);
        String processId = startBpmn(key, "{\"variables\":{}}");
        int occurrences = 0;
        for (int i = 0; i < 5; i++) {
            var tasks = taskService.createTaskQuery()
                    .processInstanceId(processId).list();
            if (tasks.isEmpty()) {
                break;
            }
            occurrences++;
            taskService.complete(tasks.get(0).getId());
        }
        // loopMaximum=2: the compiled loop-back runs the task twice,
        // where the raw engine would have run it once.
        assertThat(occurrences).isEqualTo(2);

        // testBefore=true with a false condition skips the activity.
        String skipKey = "loopSkip" + System.nanoTime();
        saveModeling("bpmn", skipKey, content, loopXml(skipKey, "true", null,
                "${again}"));
        String skippedId = startBpmn(skipKey, "{\"variables\":{\"again\":false}}");
        assertThat(taskService.createTaskQuery()
                .processInstanceId(skippedId).count()).isZero();

        // A shape the compiler cannot preserve blocks deploy clearly.
        String badKey = "loopBad" + System.nanoTime();
        String badXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:userTask id="bump" name="Bump">
                      <bpmn:standardLoopCharacteristics testBefore="false" loopMaximum="2"/>
                    </bpmn:userTask>
                    <bpmn:endEvent id="end"/>
                    <bpmn:userTask id="other" name="Other"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="bump"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="bump" targetRef="end"/>
                    <bpmn:sequenceFlow id="f3" sourceRef="bump" targetRef="other"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(badKey);
        String badContent = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"bump","type":"userTask","props":{"loopType":"standard",
                    "loopMaximum":"2","loopTestBefore":false}},
                  {"id":"other","type":"userTask","props":{}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"bump"},
                          {"id":"f2","source":"bump","target":"end"},
                          {"id":"f3","source":"bump","target":"other"}]}
                """;
        saveModeling("bpmn", badKey, badContent, badXml);
        mockMvc.perform(post(BASE + "/bpmn/" + badKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString(
                                "BPMN_LOOP_NOT_COMPILABLE")));
    }

    private String loopXml(String key, String testBefore, String maximum,
                           String condition) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:userTask id="bump" name="Bump">
                      <bpmn:standardLoopCharacteristics testBefore="%s"%s>
                        %s
                      </bpmn:standardLoopCharacteristics>
                    </bpmn:userTask>
                    <bpmn:endEvent id="end"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="bump"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="bump" targetRef="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key, testBefore,
                maximum == null ? "" : " loopMaximum=\"" + maximum + "\"",
                condition == null ? ""
                        : "<bpmn:loopCondition>" + condition
                                + "</bpmn:loopCondition>");
    }

    // --- CMMN rules ---

    @Test
    void cmmnRulesValidateDeployAndApplicabilityEnforced() throws Exception {
        String key = "rulesCase" + System.nanoTime();
        String content = """
                {"nodes":[
                  {"id":"main","type":"humanTask","props":{"assignee":"olivia",
                    "completionNeutralRule":"${optional}"}},
                  {"id":"extra","type":"humanTask","props":{"assignee":"olivia",
                    "discretionary":true,"applicabilityRule":"${eligible}"}},
                  {"id":"bad","type":"humanTask","props":{"assignee":"olivia",
                    "applicabilityRule":"eligible please"}}],
                 "edges":[],"sentries":[],
                 "caseProps":{"caseRoles":"reviewer:loan-reviewers,ops; approver; reviewer"}}
                """;
        JsonNode problems = validate("cmmn", key, content, null);
        assertThat(problemIds(problems)).contains(
                "CMMN_APPLICABILITY_ENGINE_IGNORED",
                "CMMN_APPLICABILITY_NOT_DISCRETIONARY",
                "CMMN_APPLICABILITY_RULE_INVALID",
                "CMMN_COMPLETION_NEUTRAL_NOT_RUNTIME",
                "CMMN_CASE_ROLE_DUPLICATE",
                "CMMN_CASE_ROLES_NOT_RUNTIME");

        // Editor-order XML: caseRoles before the plan model and a
        // completionNeutralRule in itemControl would both fail the
        // converter XSD; deploy compiles them away/reorders.
        String deployContent = """
                {"nodes":[
                  {"id":"main","type":"humanTask","props":{"assignee":"olivia",
                    "completionNeutralRule":"${true}"}},
                  {"id":"extra","type":"humanTask","props":{"assignee":"olivia",
                    "discretionary":true,"applicabilityRule":"${eligible}"}}],
                 "edges":[],"sentries":[],
                 "caseProps":{"caseRoles":"reviewer:loan-reviewers"}}
                """;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Rules">
                    <cmmn:caseRoles>
                      <cmmn:role id="role_reviewer" name="reviewer"/>
                    </cmmn:caseRoles>
                    <cmmn:casePlanModel id="plan" name="Rules" autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main">
                        <cmmn:itemControl>
                          <cmmn:completionNeutralRule>
                            <cmmn:condition><cmmn:expression>${true}</cmmn:expression></cmmn:condition>
                          </cmmn:completionNeutralRule>
                        </cmmn:itemControl>
                      </cmmn:planItem>
                      <cmmn:planningTable id="plan_planningTable">
                        <cmmn:discretionaryItem id="di_extra" definitionRef="extra"
                            applicabilityRuleRefs="extra_applicability"/>
                        <cmmn:applicabilityRule id="extra_applicability">
                          <cmmn:condition><cmmn:expression>${eligible}</cmmn:expression></cmmn:condition>
                        </cmmn:applicabilityRule>
                      </cmmn:planningTable>
                      <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                      <cmmn:humanTask id="extra" name="Extra" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key);
        saveModeling("cmmn", key, deployContent, xml);
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk());

        // eligible=false: extra is hidden and planning is refused.
        String ineligibleCase = startCmmn(key, "{\"variables\":{\"eligible\":false}}");
        JsonNode view = caseView(ineligibleCase);
        assertThat(definitionIds(view.path("discretionaryItems")))
                .doesNotContain("extra");
        mockMvc.perform(post("/api/modeling/cases/" + ineligibleCase + "/discretionary")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE + ",loan-reviewers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"extra\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("not applicable")));

        // eligible=true: extra is listed and plans for real.
        String eligibleCase = startCmmn(key, "{\"variables\":{\"eligible\":true}}");
        assertThat(definitionIds(caseView(eligibleCase)
                .path("discretionaryItems"))).contains("extra");
        mockMvc.perform(post("/api/modeling/cases/" + eligibleCase + "/discretionary")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE + ",loan-reviewers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"extra\"}"))
                .andExpect(status().isOk());
    }

    // --- permission gate + security policy ---

    @Test
    void permissionGateReadWriteAndNoGroupsDenied() throws Exception {
        String key = "gateProcess" + System.nanoTime();
        String body = modelingBody("bpmn", key,
                "{\"nodes\":[{\"id\":\"s\",\"type\":\"startEvent\",\"props\":{}},"
                        + "{\"id\":\"e\",\"type\":\"endEvent\",\"props\":{}}],"
                        + "\"edges\":[{\"id\":\"f\",\"source\":\"s\",\"target\":\"e\"}]}",
                "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                        + " id=\"Defs\" targetNamespace=\"http://example\">"
                        + "<bpmn:process id=\"" + key + "\" isExecutable=\"true\">"
                        + "<bpmn:startEvent id=\"s\"/><bpmn:endEvent id=\"e\"/>"
                        + "<bpmn:sequenceFlow id=\"f\" sourceRef=\"s\" targetRef=\"e\"/>"
                        + "</bpmn:process></bpmn:definitions>");
        // Declared groups without modeling permission: write and read 403.
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "approvers")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MODELING_FORBIDDEN"));
        mockMvc.perform(get(BASE + "/bpmn/loanApproval")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "approvers"))
                .andExpect(status().isForbidden());
        // access-design reads but cannot write.
        mockMvc.perform(get(BASE + "/bpmn/loanApproval")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design"))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        // access-modeling-write writes; admin writes. No groups and the
        // legacy seed bundle grant nothing (tenant header is only a
        // selector, never proof of membership).
        int expected = 0;
        for (String groups : List.of(WRITE, "admin")) {
            String versioned = body.replace("\"xml\"",
                    "\"expectedVersion\":" + expected + ",\"xml\"");
            mockMvc.perform(post(BASE).header(USER, "olivia")
                            .header(TENANT, "default").header(GROUPS, groups)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(versioned))
                    .andExpect(status().isOk());
            expected++;
        }
        for (String groups : List.of("",
                "access-forms,access-slas,access-events,access-channels,approvers,managers")) {
            mockMvc.perform(post(BASE).header(USER, "olivia")
                            .header(TENANT, "default").header(GROUPS, groups)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get(BASE + "/bpmn/loanApproval")
                        .header(TENANT, "default").header(GROUPS, ""))
                .andExpect(status().isForbidden());
        // Design package deploy is write-gated too.
        mockMvc.perform(post(DESIGN + "/apps/loanApp/package/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "approvers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"default\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void securityPolicyEnforcedOnStartAndTrigger() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String policyKey = "loanPolicy" + suffix;
        mockMvc.perform(post(DESIGN + "/security-policies")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + policyKey
                                + "\",\"allowedGroups\":[\"loan-reviewers\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowedGroups[0]").value("loan-reviewers"));

        String key = "policyProcess" + suffix;
        String content = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"review","type":"userTask","props":{"securityPolicyKey":"%s"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"review"},
                          {"id":"f2","source":"review","target":"end"}]}
                """.formatted(policyKey);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:userTask id="review" name="Review"/>
                    <bpmn:endEvent id="end"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key);
        saveModeling("bpmn", key, content, xml);
        // Write permission alone does not satisfy the policy.
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_SECURITY_POLICY_FORBIDDEN"));
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE + ",loan-reviewers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warnings.length()").value(0));

        // Missing policy definition blocks (422, fail closed).
        String missingKey = "missingPolicyProcess" + suffix;
        saveModeling("bpmn", missingKey,
                content.replace(policyKey, "noSuchPolicy" + suffix),
                xml.replace(key, missingKey));
        mockMvc.perform(post(BASE + "/bpmn/" + missingKey + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("DESIGN_SECURITY_POLICY_UNDEFINED"));

        // CMMN trigger enforcement via caseProps policy.
        String caseKey = "policyCase" + suffix;
        String caseContent = """
                {"nodes":[
                  {"id":"main","type":"humanTask","props":{"assignee":"olivia"}},
                  {"id":"gate","type":"userEventListener","props":{}}],
                 "edges":[],"sentries":[],
                 "caseProps":{"securityPolicyKey":"%s"}}
                """.formatted(policyKey);
        String caseXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Policy">
                    <cmmn:casePlanModel id="plan" name="Policy" autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:planItem id="pi_gate" definitionRef="gate"/>
                      <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                      <cmmn:userEventListener id="gate" name="Gate"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(caseKey);
        saveModeling("cmmn", caseKey, caseContent, caseXml);
        mockMvc.perform(post(BASE + "/cmmn/" + caseKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE + ",loan-reviewers"))
                .andExpect(status().isOk());
        // Start itself is policy-gated; start as a reviewer.
        MvcResult started = mockMvc.perform(post(BASE + "/cmmn/" + caseKey + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE + ",loan-reviewers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk()).andReturn();
        String caseId = read(started).path("caseInstanceId").asText();
        mockMvc.perform(post("/api/modeling/cases/" + caseId + "/user-events")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"gate\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_SECURITY_POLICY_FORBIDDEN"));
        mockMvc.perform(post("/api/modeling/cases/" + caseId + "/user-events")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE + ",loan-reviewers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"gate\"}"))
                .andExpect(status().isOk());
    }

    // --- app package ---

    @Test
    void packageDeployAtomicRollbackAndTenantIsolation() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String workspace = "pkgWs" + suffix;
        String app = "pkgApp" + suffix;
        String processKey = "pkgProcess" + suffix;
        designPost("/workspaces", "{\"key\":\"" + workspace
                + "\",\"name\":\"Package WS\"}");
        designPost("/apps", "{\"key\":\"" + app + "\",\"name\":\"Package App\","
                + "\"workspaceKey\":\"" + workspace + "\"}");

        String contentV1 = """
                {"nodes":[{"id":"start","type":"startEvent","props":{}},
                          {"id":"review","type":"userTask","props":{}},
                          {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"review"},
                          {"id":"f2","source":"review","target":"end"}]}
                """;
        saveModeling("bpmn", processKey, contentV1,
                simpleProcessXml(processKey, "Review V1"));
        registerModel(workspace, app, "bpmn", processKey);
        registerModel(workspace, app, "form", "loanApplication");
        registerModel(workspace, app, "form", "missingForm" + suffix);

        // v1: missing form fails the snapshot phase -> FAILED and
        // NOTHING deploys (atomic; no PARTIAL anymore).
        JsonNode v1 = packagePost(app, "/package/deploy", workspace);
        assertThat(v1.path("version").asInt()).isEqualTo(1);
        assertThat(v1.path("status").asText()).isEqualTo("FAILED");
        assertThat(modelStatus(v1, "bpmn", processKey)).isEqualTo("SKIPPED");
        assertThat(modelStatus(v1, "form", "loanApplication"))
                .isEqualTo("SKIPPED");
        JsonNode missing = modelEntry(v1, "form", "missingForm" + suffix);
        assertThat(missing.path("status").asText()).isEqualTo("FAILED");
        assertThat(missing.path("error").asText()).isNotBlank();

        // Create the missing form, change the process, deploy v2.
        mockMvc.perform(post("/api/forms")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"missingForm" + suffix
                                + "\",\"name\":\"Missing Form\","
                                + "\"components\":[{\"id\":\"title\","
                                + "\"type\":\"text\",\"variable\":\"title\"}],"
                                + "\"outcomes\":[{\"value\":\"submit\","
                                + "\"primary\":true}]}"))
                .andExpect(status().isOk());
        saveModeling("bpmn", processKey, contentV1,
                simpleProcessXml(processKey, "Review V2"));
        JsonNode v2 = packagePost(app, "/package/deploy", workspace);
        assertThat(v2.path("version").asInt()).isEqualTo(2);
        assertThat(v2.path("status").asText()).isEqualTo("DEPLOYED");

        // Deploy v3 (Review V3), then roll back to v2 snapshots.
        saveModeling("bpmn", processKey, contentV1,
                simpleProcessXml(processKey, "Review V3"));
        JsonNode v3 = packagePost(app, "/package/deploy", workspace);
        assertThat(v3.path("version").asInt()).isEqualTo(3);
        assertThat(v3.path("status").asText()).isEqualTo("DEPLOYED");
        JsonNode rolledBack = packagePost(app, "/package/rollback", workspace);
        assertThat(rolledBack.path("version").asInt()).isEqualTo(4);
        assertThat(rolledBack.path("action").asText()).isEqualTo("ROLLBACK");
        assertThat(rolledBack.path("sourceVersion").asInt()).isEqualTo(2);
        assertThat(rolledBack.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(modelStatus(rolledBack, "bpmn", processKey))
                .isEqualTo("DEPLOYED");
        // The modeling definition is back to the V2 snapshot content.
        MvcResult definition = mockMvc.perform(get(BASE + "/bpmn/" + processKey)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk()).andReturn();
        assertThat(read(definition).path("xml").asText()).contains("Review V2");

        // Status/versions reflect the rollback as latest.
        mockMvc.perform(get(DESIGN + "/apps/" + app + "/package/status")
                        .param("workspaceKey", workspace)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.action").value("ROLLBACK"));
        MvcResult versions = mockMvc.perform(get(
                        DESIGN + "/apps/" + app + "/package/versions")
                        .param("workspaceKey", workspace)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design"))
                .andExpect(status().isOk()).andReturn();
        assertThat(read(versions).size()).isEqualTo(4);

        // Tenant isolation: another tenant sees no app/package.
        mockMvc.perform(get(DESIGN + "/apps/" + app + "/package/status")
                        .param("workspaceKey", workspace)
                        .header(USER, "other").header(TENANT, "other-tenant")
                        .header(GROUPS, WRITE))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(DESIGN + "/apps/" + app + "/package/deploy")
                        .header(USER, "other").header(TENANT, "other-tenant")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"" + workspace + "\"}"))
                .andExpect(status().isNotFound());
    }

    private String simpleProcessXml(String key, String taskName) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:userTask id="review" name="%s"/>
                    <bpmn:endEvent id="end"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key, taskName);
    }

    /** Saving a definition auto-registers it (ensureModel), so
     *  assigning it to this app saves over an existing registry
     *  model and needs its loaded version; a new model has none. */
    private void registerModel(String workspace, String app, String type,
                               String key) throws Exception {
        MvcResult current = mockMvc.perform(
                        get(DESIGN + "/models/" + key)
                                .param("type", type)
                                .header(USER, "olivia")
                                .header(TENANT, "default")
                                .header(GROUPS, WRITE))
                .andReturn();
        String body = modelBody(workspace, app, type, key);
        if (current.getResponse().getStatus() == 200) {
            int version = read(current).path("version").asInt();
            body = body.substring(0, body.length() - 1)
                    + ",\"expectedVersion\":" + version + "}";
        } else {
            assertThat(current.getResponse().getStatus())
                    .as(current.getResponse().getContentAsString())
                    .isEqualTo(404);
        }
        designPost("/models", body);
    }

    private String modelBody(String workspace, String app, String type, String key) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + key + "\",\"type\":\""
                + type + "\",\"workspaceKey\":\"" + workspace
                + "\",\"appKey\":\"" + app + "\",\"refKey\":\"" + key + "\"}";
    }

    private void designPost(String path, String body) throws Exception {
        mockMvc.perform(post(DESIGN + path)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private JsonNode packagePost(String app, String path, String workspace)
            throws Exception {
        MvcResult result = mockMvc.perform(post(DESIGN + "/apps/" + app + path)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"" + workspace + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return read(result);
    }

    private JsonNode modelEntry(JsonNode manifest, String type, String key) {
        for (JsonNode model : manifest.path("models")) {
            if (type.equals(model.path("type").asText())
                    && key.equals(model.path("key").asText())) {
                return model;
            }
        }
        throw new AssertionError("No model " + type + "/" + key + " in " + manifest);
    }

    private String modelStatus(JsonNode manifest, String type, String key) {
        return modelEntry(manifest, type, key).path("status").asText();
    }

    // --- helpers ---

    private String modelingBody(String type, String key, String content, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        return objectMapper.writeValueAsString(body);
    }

    private void saveModeling(String type, String key, String content, String xml)
            throws Exception {
        // Overwrite protection is not opt-in: read the current version
        // and save against it (0 when the definition does not exist).
        MvcResult current = mockMvc.perform(get(BASE + "/" + type + "/" + key)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andReturn();
        int expected = current.getResponse().getStatus() == 200
                ? read(current).path("version").asInt() : 0;
        String body = modelingBody(type, key, content, xml)
                .replace("\"xml\"",
                        "\"expectedVersion\":" + expected + ",\"xml\"");
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private JsonNode validate(String type, String key, String content, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        MvcResult result = mockMvc.perform(post(BASE + "/" + type + "/" + key
                        + "/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn();
        return read(result).path("problems");
    }

    private String startBpmn(String key, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(BASE + "/bpmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        return read(result).path("processInstanceId").asText();
    }

    private String startCmmn(String key, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(BASE + "/cmmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        return read(result).path("caseInstanceId").asText();
    }

    private JsonNode caseView(String caseId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/modeling/cases/" + caseId
                        + "/view")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk()).andReturn();
        return read(result);
    }

    private List<String> problemIds(JsonNode problems) {
        List<String> ids = new java.util.ArrayList<>();
        problems.forEach(p -> ids.add(p.path("id").asText()));
        return ids;
    }

    private List<String> definitionIds(JsonNode items) {
        List<String> ids = new java.util.ArrayList<>();
        items.forEach(item -> ids.add(item.path("definitionId").asText()));
        return ids;
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
