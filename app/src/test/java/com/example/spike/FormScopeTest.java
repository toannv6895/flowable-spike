package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.FormScopeService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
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
 * Process/case scope forms on real engines: form:reference on the BPMN
 * {@code <process>} element and on the CMMN {@code <case>} element (plus the
 * {@code <casePlanModel>} fallback), submit writing variables back to the
 * scope without completing any task, tenant isolation, no-form reads as an
 * empty 200 view while submit still 404s,
 * display components, and the seeded sample process/case scope forms with
 * the Work instance lists. Scope submits write the namespaced
 * {@code outcome_<formKey>} variable and never overwrite the shared
 * {@code outcome} variable (task submits keep writing plain {@code outcome}).
 */
@SpringBootTest
class FormScopeTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS_FORMS = "access-forms,access-modeling-write";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private FormDefinitionService formDefinitionService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        deployForm("default", """
                {"key":"scopeProcessForm","name":"Scope process form",
                 "components":[
                   {"id":"h","type":"heading","label":"Overview"},
                   {"id":"a","type":"textarea","variable":"overviewNote","required":true},
                   {"id":"b","type":"number","variable":"overviewAmount"}],
                 "outcomes":[{"value":"save","label":"Save","primary":true}]}
                """);
        deployForm("default", """
                {"key":"scopeCaseForm","name":"Scope case form",
                 "components":[
                   {"id":"a","type":"textarea","variable":"caseOverviewNote","required":true}],
                 "outcomes":[{"value":"save","label":"Save","primary":true}]}
                """);
    }

    /**
     * Setup redeploys the same key before every test on a shared DB, so it
     * must follow the optimistic-lock contract: reload the current version
     * and save with it as {@code expectedVersion} (0 when creating).
     */
    private void deployForm(String tenant, String definitionJson) throws Exception {
        ObjectNode definition = (ObjectNode) objectMapper.readTree(definitionJson);
        definition.put("expectedVersion", currentVersion(tenant,
                definition.get("key").asString()));
        formDefinitionService.deploy(tenant, definition);
    }

    private int currentVersion(String tenant, String key) {
        return formDefinitionService.listSummaries(tenant).stream()
                .filter(row -> key.equals(row.get("key").asString()))
                .mapToInt(row -> row.get("version").asInt())
                .findFirst().orElse(0);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder, String user,
                                             String tenant) {
        return builder.header(USER, user).header(TENANT, tenant).header(GROUPS, ACCESS_FORMS);
    }

    private String startScopeProcess() {
        repositoryService.createDeployment().addString("scope-process.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:form="http://example.com/form"
                             targetNamespace="http://example.com/spike">
                  <process id="scopeProcess" name="Scope process" isExecutable="true">
                    <extensionElements><form:reference key="scopeProcessForm"/></extensionElements>
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """).deploy();
        return runtimeService.startProcessInstanceByKey("scopeProcess",
                Map.of("applicant", "Olivia")).getId();
    }

    private String startScopeCase(String caseId, String caseExtension, String planExtension) {
        String cmmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:form="http://example.com/form"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Scope case">
                    %s
                    <casePlanModel id="plan" name="Plan">
                      %s
                      <planItem id="planItemReview" definitionRef="reviewTask"/>
                      <humanTask id="reviewTask" name="Review" flowable:assignee="olivia">
                        <extensionElements><form:reference key="scopeCaseForm"/></extensionElements>
                      </humanTask>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(caseId, caseExtension, planExtension);
        cmmnRepositoryService.createDeployment().addString(caseId + ".cmmn", cmmn).deploy();
        return cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(caseId)
                .variable("applicant", "Olivia")
                .start().getId();
    }

    @Test
    void processScopeFormSubmitWritesProcessVariablesWithoutCompletingTask() throws Exception {
        String processInstanceId = startScopeProcess();
        runtimeService.setVariable(processInstanceId, "outcome", "keep");

        mockMvc.perform(as(get("/api/forms/process-instances/" + processInstanceId),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("process"))
                .andExpect(jsonPath("$.scopeId").value(processInstanceId))
                .andExpect(jsonPath("$.processInstanceId").value(processInstanceId))
                .andExpect(jsonPath("$.processDefinitionKey").value("scopeProcess"))
                .andExpect(jsonPath("$.formKey").value("scopeProcessForm"))
                .andExpect(jsonPath("$.definition.key").value("scopeProcessForm"))
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"))
                .andExpect(jsonPath("$.outcomes[0].value").value("save"));

        mockMvc.perform(as(post("/api/forms/process-instances/" + processInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":
                                  {"overviewNote":"looks good","overviewAmount":12345}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submissionId").isNumber())
                .andExpect(jsonPath("$.outcome").value("save"))
                .andExpect(jsonPath("$.scopeType").value("process"))
                .andExpect(jsonPath("$.scopeId").value(processInstanceId))
                .andExpect(jsonPath("$.variables.overviewNote").value("looks good"))
                .andExpect(jsonPath("$.outcomeVariable").value("outcome_scopeProcessForm"))
                .andExpect(jsonPath("$.definitionVersion").isNumber());

        assertThat(runtimeService.getVariable(processInstanceId, "overviewNote"))
                .isEqualTo("looks good");
        assertThat(runtimeService.getVariable(processInstanceId, "overviewAmount"))
                .isEqualTo(12345);
        // Namespaced outcome only: the shared outcome variable is untouched.
        assertThat(runtimeService.getVariable(processInstanceId, "outcome")).isEqualTo("keep");
        assertThat(runtimeService.getVariable(processInstanceId, "outcome_scopeProcessForm"))
                .isEqualTo("save");
        // The review task is untouched: scope submit completes no task.
        assertThat(taskService.createTaskQuery()
                .processInstanceId(processInstanceId).singleResult()).isNotNull();

        // Audit record carries the scope.
        mockMvc.perform(as(get("/api/forms/scopeProcessForm/submissions"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.scopeId=='" + processInstanceId + "')].scopeType")
                        .value("process"));
    }

    @Test
    void caseScopeFormSubmitWritesCaseVariables() throws Exception {
        String caseInstanceId = startScopeCase("scopeCase",
                "<extensionElements><form:reference key=\"scopeCaseForm\"/></extensionElements>", "");
        cmmnRuntimeService.setVariable(caseInstanceId, "outcome", "keep");

        mockMvc.perform(as(get("/api/forms/case-instances/" + caseInstanceId), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("case"))
                .andExpect(jsonPath("$.scopeId").value(caseInstanceId))
                .andExpect(jsonPath("$.caseInstanceId").value(caseInstanceId))
                .andExpect(jsonPath("$.caseDefinitionKey").value("scopeCase"))
                .andExpect(jsonPath("$.formKey").value("scopeCaseForm"))
                .andExpect(jsonPath("$.definition.key").value("scopeCaseForm"))
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"))
                .andExpect(jsonPath("$.outcomes[0].value").value("save"));

        mockMvc.perform(as(post("/api/forms/case-instances/" + caseInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{"caseOverviewNote":"case ok"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("case"))
                .andExpect(jsonPath("$.scopeId").value(caseInstanceId))
                .andExpect(jsonPath("$.outcomeVariable").value("outcome_scopeCaseForm"))
                .andExpect(jsonPath("$.variables.caseOverviewNote").value("case ok"));

        assertThat(cmmnRuntimeService.getVariable(caseInstanceId, "caseOverviewNote"))
                .isEqualTo("case ok");
        assertThat(cmmnRuntimeService.getVariable(caseInstanceId, "outcome")).isEqualTo("keep");
        assertThat(cmmnRuntimeService.getVariable(caseInstanceId, "outcome_scopeCaseForm"))
                .isEqualTo("save");
        assertThat(cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstanceId).list()).hasSize(1);

        mockMvc.perform(as(get("/api/forms/scopeCaseForm/submissions"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.scopeId=='" + caseInstanceId + "')].scopeType")
                        .value("case"));
    }

    @Test
    void casePlanModelReferenceAlsoResolves() throws Exception {
        String caseInstanceId = startScopeCase("planModelScopeCase", "",
                "<extensionElements><form:reference key=\"scopeCaseForm\"/></extensionElements>");
        mockMvc.perform(as(get("/api/forms/case-instances/" + caseInstanceId), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formKey").value("scopeCaseForm"));
    }

    @Test
    void otherTenantAndUnknownInstance404() throws Exception {
        String processInstanceId = startScopeProcess();
        String caseInstanceId = startScopeCase("scopeTenantCase",
                "<extensionElements><form:reference key=\"scopeCaseForm\"/></extensionElements>", "");

        mockMvc.perform(as(get("/api/forms/process-instances/" + processInstanceId),
                        "mallory", "other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processInstanceNotFound"));
        mockMvc.perform(as(post("/api/forms/process-instances/" + processInstanceId + "/submit"),
                        "mallory", "other")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{\"overviewNote\":\"x\"}}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processInstanceNotFound"));

        mockMvc.perform(as(get("/api/forms/case-instances/" + caseInstanceId), "mallory", "other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("caseInstanceNotFound"));
        mockMvc.perform(as(post("/api/forms/case-instances/" + caseInstanceId + "/submit"),
                        "mallory", "other")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{\"caseOverviewNote\":\"x\"}}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("caseInstanceNotFound"));

        mockMvc.perform(as(get("/api/forms/process-instances/no-such-instance"),
                        "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processInstanceNotFound"));
        mockMvc.perform(as(get("/api/forms/case-instances/no-such-instance"), "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("caseInstanceNotFound"));

        // Missing access-forms permission is forbidden, like the other form APIs.
        mockMvc.perform(get("/api/forms/process-instances/" + processInstanceId)
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());
    }

    @Test
    void instanceWithoutScopeFormReadsEmptyAndSubmit404() throws Exception {
        repositoryService.createDeployment().addString("no-scope-form.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="noScopeFormProcess" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """).deploy();
        String processInstanceId = runtimeService
                .startProcessInstanceByKey("noScopeFormProcess",
                        Map.of("loanId", "L-NOFORM-1")).getId();
        // No scope form is a legitimate state (event/system-started process):
        // the read returns the usual view shape with null formKey/definition.
        mockMvc.perform(as(get("/api/forms/process-instances/" + processInstanceId),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("process"))
                .andExpect(jsonPath("$.scopeId").value(processInstanceId))
                .andExpect(jsonPath("$.processInstanceId").value(processInstanceId))
                .andExpect(jsonPath("$.processDefinitionKey").value("noScopeFormProcess"))
                .andExpect(jsonPath("$.formKey").value(
                        org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.definition").value(
                        org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.outcomes").isArray())
                .andExpect(jsonPath("$.outcomes").isEmpty())
                .andExpect(jsonPath("$.variables.loanId").value("L-NOFORM-1"));
        // Another tenant still cannot read it (distinct not-found code).
        mockMvc.perform(as(get("/api/forms/process-instances/" + processInstanceId),
                        "mallory", "other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processInstanceNotFound"));
        // Submitting to a no-form instance still fails 404.
        mockMvc.perform(as(post("/api/forms/process-instances/" + processInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{}}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processHasNoForm"))
                .andExpect(jsonPath("$.errorCode").value("FORM_PROCESS_HAS_NO_FORM"));

        String caseInstanceId = startScopeCase("noScopeFormCase", "", "");
        mockMvc.perform(as(get("/api/forms/case-instances/" + caseInstanceId), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("case"))
                .andExpect(jsonPath("$.scopeId").value(caseInstanceId))
                .andExpect(jsonPath("$.caseInstanceId").value(caseInstanceId))
                .andExpect(jsonPath("$.caseDefinitionKey").value("noScopeFormCase"))
                .andExpect(jsonPath("$.formKey").value(
                        org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.definition").value(
                        org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.outcomes").isArray())
                .andExpect(jsonPath("$.outcomes").isEmpty())
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"));
        mockMvc.perform(as(post("/api/forms/case-instances/" + caseInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{}}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("caseHasNoForm"))
                .andExpect(jsonPath("$.errorCode").value("FORM_CASE_HAS_NO_FORM"));
    }

    @Test
    void invalidScopeSubmit422AndVariablesUnchanged() throws Exception {
        String processInstanceId = startScopeProcess();
        mockMvc.perform(as(post("/api/forms/process-instances/" + processInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required'"
                        + " && @.variable=='overviewNote')]").isNotEmpty());
        assertThat(runtimeService.getVariable(processInstanceId, "overviewNote")).isNull();

        String caseInstanceId = startScopeCase("scopeInvalidCase",
                "<extensionElements><form:reference key=\"scopeCaseForm\"/></extensionElements>", "");
        mockMvc.perform(as(post("/api/forms/case-instances/" + caseInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required'"
                        + " && @.variable=='caseOverviewNote')]").isNotEmpty());
        assertThat(cmmnRuntimeService.getVariable(caseInstanceId, "caseOverviewNote")).isNull();
    }

    @Test
    void displayComponentsValidateAndSubmitWithoutVariables() throws Exception {
        String definition = """
                {"key":"displayForm","name":"Display form",
                 "components":[
                   {"id":"h","type":"heading","label":{"vi":"Tiêu đề","en":"Heading"}},
                   {"id":"l","type":"label","text":"Some explanation"},
                   {"id":"d","type":"divider"},
                   {"id":"h2","type":"heading","variable":"headingVar","required":true,
                    "label":"Required flag on a display component is ignored"},
                   {"id":"n","type":"text","variable":"note"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """;
        mockMvc.perform(as(post("/api/forms/displayForm/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(definition))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));

        ObjectNode deployBody = (ObjectNode) objectMapper.readTree(definition);
        deployBody.put("expectedVersion", currentVersion("default", "displayForm"));
        mockMvc.perform(as(post("/api/forms"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(deployBody)))
                .andExpect(status().isOk());

        String body = mockMvc.perform(as(post("/api/forms/displayForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":
                                  {"note":"hello","headingVar":"junk"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.note").value("hello"))
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(body).get("variables").has("headingVar")).isFalse();
    }

    @Test
    void seededSampleScopeFormsAndWorkInstanceLists() throws Exception {
        // Sample process carries the process-scope form.
        String processInstanceId = runtimeService.startProcessInstanceByKey("loanApprovalSample",
                Map.of("applicant", "Olivia", "amount", 50000)).getId();
        mockMvc.perform(as(get("/api/forms/process-instances/" + processInstanceId),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formKey").value("loanProcessOverview"))
                .andExpect(jsonPath("$.processDefinitionKey").value("loanApprovalSample"));
        mockMvc.perform(as(post("/api/forms/process-instances/" + processInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":
                                  {"processNote":"sample note","priority":"high"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcomeVariable").value("outcome_loanProcessOverview"))
                .andExpect(jsonPath("$.scopeType").value("process"));
        assertThat(runtimeService.getVariable(processInstanceId, "outcome_loanProcessOverview"))
                .isEqualTo("save");
        assertThat(runtimeService.getVariable(processInstanceId, "processNote"))
                .isEqualTo("sample note");
        assertThat(runtimeService.getVariable(processInstanceId, "priority")).isEqualTo("high");

        // Sample case: deploy idempotent, start, case-scope form, human task form.
        mockMvc.perform(as(post("/api/work/sample-case/deploy"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseDefinitionKey").value("loanCaseSample"))
                .andExpect(jsonPath("$.deployed").value(false));
        String startBody = mockMvc.perform(as(post("/api/work/sample-case/start"),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseDefinitionKey").value("loanCaseSample"))
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String caseInstanceId = objectMapper.readTree(startBody).get("caseInstanceId").asString();

        mockMvc.perform(as(get("/api/forms/case-instances/" + caseInstanceId), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formKey").value("loanCaseOverview"))
                .andExpect(jsonPath("$.caseDefinitionKey").value("loanCaseSample"))
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"));
        mockMvc.perform(as(post("/api/forms/case-instances/" + caseInstanceId + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":
                                  {"caseNote":"sample case note","casePriority":"normal"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcomeVariable").value("outcome_loanCaseOverview"))
                .andExpect(jsonPath("$.scopeType").value("case"));
        assertThat(cmmnRuntimeService.getVariable(caseInstanceId, "outcome_loanCaseOverview"))
                .isEqualTo("save");
        assertThat(cmmnRuntimeService.getVariable(caseInstanceId, "caseNote"))
                .isEqualTo("sample case note");

        var caseTasks = cmmnTaskService.createTaskQuery().caseInstanceId(caseInstanceId).list();
        assertThat(caseTasks).hasSize(1);
        mockMvc.perform(as(get("/api/forms/tasks/" + caseTasks.get(0).getId()),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formKey").value("loanApplication"));

        // Work instance lists, tenant-filtered.
        JsonNode processes = objectMapper.readTree(mockMvc
                .perform(as(get("/api/work/process-instances"), "olivia", "default"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("items");
        JsonNode processItem = findById(processes, processInstanceId);
        assertThat(processItem).isNotNull();
        assertThat(processItem.get("processDefinitionKey").asString())
                .isEqualTo("loanApprovalSample");
        assertThat(processItem.get("name").asString()).isEqualTo("Loan approval");
        assertThat(processItem.get("startTime").asString()).isNotBlank();

        JsonNode cases = objectMapper.readTree(mockMvc
                .perform(as(get("/api/work/case-instances"), "olivia", "default"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("items");
        JsonNode caseItem = findById(cases, caseInstanceId);
        assertThat(caseItem).isNotNull();
        assertThat(caseItem.get("caseDefinitionKey").asString()).isEqualTo("loanCaseSample");
        assertThat(caseItem.get("name").asString()).isEqualTo("Loan case");
        assertThat(caseItem.get("startTime").asString()).isNotBlank();

        JsonNode otherProcesses = objectMapper.readTree(mockMvc
                .perform(as(get("/api/work/process-instances"), "mallory", "other"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("items");
        assertThat(findById(otherProcesses, processInstanceId)).isNull();
        JsonNode otherCases = objectMapper.readTree(mockMvc
                .perform(as(get("/api/work/case-instances"), "mallory", "other"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("items");
        assertThat(findById(otherCases, caseInstanceId)).isNull();
    }

    @Test
    void outcomeVariableSanitizesFormKey() {
        assertThat(FormScopeService.outcomeVariable("loanProcessOverview"))
                .isEqualTo("outcome_loanProcessOverview");
        assertThat(FormScopeService.outcomeVariable("my-form.v2/x y"))
                .isEqualTo("outcome_my_form_v2_x_y");
    }

    private JsonNode findById(JsonNode items, String id) {
        for (JsonNode item : items) {
            if (id.equals(item.path("id").asString())) {
                return item;
            }
        }
        return null;
    }
}
