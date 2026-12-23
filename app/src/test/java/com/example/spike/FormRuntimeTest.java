package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Form runtime on real engines: BPMN user task with form:reference (next to
 * sla:reference) + outcome gateway, standard flowable:formKey, CMMN human
 * task, and the Service Registry datasource endpoint.
 */
@SpringBootTest
class FormRuntimeTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS_FORMS = "access-forms";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private FormDefinitionService formDefinitionService;
    @Autowired private ServiceDefinitionService serviceDefinitionService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        deployForm("default", """
                {"key":"runtimeReview","name":"Runtime review",
                 "components":[
                   {"id":"a","type":"text","variable":"applicant","required":true},
                   {"id":"b","type":"number","variable":"amount","required":true},
                   {"id":"c","type":"textarea","variable":"comment"}],
                 "outcomes":[{"value":"approve","label":"Approve","primary":true},
                             {"value":"reject","label":"Reject","ignoreValidation":true}]}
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

    private String bpmn(String processId, String userTaskAttributes, String extensionElements) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:form="http://example.com/form"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review loan" flowable:assignee="olivia" %s>
                      %s
                    </userTask>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="decision"/>
                    <exclusiveGateway id="decision"/>
                    <sequenceFlow id="fApprove" sourceRef="decision" targetRef="approvedEnd">
                      <conditionExpression xsi:type="tFormalExpression">${outcome == 'approve'}</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="fReject" sourceRef="decision" targetRef="rework">
                      <conditionExpression xsi:type="tFormalExpression">${outcome == 'reject'}</conditionExpression>
                    </sequenceFlow>
                    <userTask id="rework" name="Rework" flowable:assignee="olivia"/>
                    <sequenceFlow id="f3" sourceRef="rework" targetRef="rejectedEnd"/>
                    <endEvent id="approvedEnd"/>
                    <endEvent id="rejectedEnd"/>
                  </process>
                </definitions>
                """.formatted(processId, userTaskAttributes, extensionElements);
    }

    private Task startReviewTask(String processId, String bpmnXml) {
        repositoryService.createDeployment()
                .addString(processId + ".bpmn20.xml", bpmnXml).deploy();
        var processInstance = runtimeService.startProcessInstanceByKey(processId,
                Map.of("applicant", "Olivia", "amount", 50000));
        var task = taskService.createTaskQuery()
                .processInstanceId(processInstance.getId()).singleResult();
        // Claim-first semantics: an unassigned task cannot complete.
        taskService.setAssignee(task.getId(), "olivia");
        return taskService.createTaskQuery().taskId(task.getId()).singleResult();
    }

    @Test
    void bpmnApproveCompletesTaskAndProcessEnds() throws Exception {
        // form:reference and sla:reference on the same task must not clash.
        Task task = startReviewTask("formApproveProcess", bpmn("formApproveProcess", "",
                "<extensionElements>"
                        + "<sla:reference key=\"loanApplicationSLA\"/>"
                        + "<form:reference key=\"runtimeReview\"/>"
                        + "</extensionElements>"));
        assertThat(task.getDueDate()).isNotNull(); // SLA still applied

        mockMvc.perform(get("/api/forms/tasks/" + task.getId())
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value(task.getId()))
                .andExpect(jsonPath("$.taskName").value("Review loan"))
                .andExpect(jsonPath("$.formKey").value("runtimeReview"))
                .andExpect(jsonPath("$.definition.key").value("runtimeReview"))
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"))
                .andExpect(jsonPath("$.variables.amount").value(50000))
                .andExpect(jsonPath("$.outcomes[0].value").value("approve"));

        String processInstanceId = task.getProcessInstanceId();
        mockMvc.perform(post("/api/forms/tasks/" + task.getId() + "/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"approve","variables":
                                  {"applicant":"Olivia","amount":60000,"comment":"ok"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submissionId").isNumber())
                .andExpect(jsonPath("$.outcome").value("approve"))
                .andExpect(jsonPath("$.taskCompleted").value(true));

        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult()).isNull();

        mockMvc.perform(get("/api/forms/runtimeReview/submissions")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.taskId=='" + task.getId() + "')].outcome").value("approve"));
    }

    @Test
    void bpmnRejectIgnoreValidationTakesRejectBranch() throws Exception {
        Task task = startReviewTask("formRejectProcess", bpmn("formRejectProcess", "",
                "<extensionElements><form:reference key=\"runtimeReview\"/></extensionElements>"));

        // Required fields missing: reject ignores validation.
        mockMvc.perform(post("/api/forms/tasks/" + task.getId() + "/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"reject\",\"variables\":{\"comment\":\"no\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskCompleted").value(true));

        Task rework = taskService.createTaskQuery()
                .processInstanceId(task.getProcessInstanceId()).singleResult();
        assertThat(rework).isNotNull();
        assertThat(rework.getTaskDefinitionKey()).isEqualTo("rework");
        assertThat(runtimeService.getVariable(task.getProcessInstanceId(), "outcome"))
                .isEqualTo("reject");
    }

    @Test
    void bpmnInvalidSubmit422AndTaskStays() throws Exception {
        Task task = startReviewTask("formInvalidProcess", bpmn("formInvalidProcess", "",
                "<extensionElements><form:reference key=\"runtimeReview\"/></extensionElements>"));
        mockMvc.perform(post("/api/forms/tasks/" + task.getId() + "/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' && @.variable=='applicant')]")
                        .isNotEmpty());
        assertThat(taskService.createTaskQuery().taskId(task.getId()).singleResult()).isNotNull();
    }

    @Test
    void standardFormKeyAttributeAlsoResolves() throws Exception {
        Task task = startReviewTask("formKeyProcess",
                bpmn("formKeyProcess", "flowable:formKey=\"runtimeReview\"", ""));
        mockMvc.perform(get("/api/forms/tasks/" + task.getId())
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formKey").value("runtimeReview"));
    }

    @Test
    void taskWithoutFormAndUnknownTask404WithProblemId() throws Exception {
        Task task = startReviewTask("formNoFormProcess", bpmn("formNoFormProcess", "", ""));
        mockMvc.perform(get("/api/forms/tasks/" + task.getId())
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("taskHasNoForm"));

        mockMvc.perform(get("/api/forms/tasks/no-such-task")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("taskNotFound"));

        // Another tenant cannot see the task form.
        Task formTask = startReviewTask("formTenantProcess", bpmn("formTenantProcess", "",
                "<extensionElements><form:reference key=\"runtimeReview\"/></extensionElements>"));
        mockMvc.perform(get("/api/forms/tasks/" + formTask.getId())
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound());
    }

    @Test
    void cmmnHumanTaskFormSubmitCompletes() throws Exception {
        String cmmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:form="http://example.com/form"
                             targetNamespace="http://example.com/spike">
                  <case id="formCase" name="Form Case">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="planItemReview" definitionRef="reviewTask"/>
                      <humanTask id="reviewTask" name="Review" flowable:assignee="olivia">
                        <extensionElements><form:reference key="runtimeReview"/></extensionElements>
                      </humanTask>
                    </casePlanModel>
                  </case>
                </definitions>
                """;
        cmmnRepositoryService.createDeployment().addString("form-case.cmmn", cmmn).deploy();
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("formCase")
                .variable("applicant", "Olivia")
                .start();
        List<Task> tasks = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstance.getId()).list();
        assertThat(tasks).hasSize(1);
        Task task = tasks.get(0);

        mockMvc.perform(get("/api/forms/tasks/" + task.getId())
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formKey").value("runtimeReview"))
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"));

        mockMvc.perform(post("/api/forms/tasks/" + task.getId() + "/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"approve","variables":
                                  {"applicant":"Olivia","amount":1000}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskCompleted").value(true));
        assertThat(cmmnTaskService.createTaskQuery().taskId(task.getId()).singleResult()).isNull();
    }

    @Test
    void serviceRegistryDatasourceEndpointNormalizesItems() throws Exception {
        serviceDefinitionService.deploy(new ServiceDefinition(
                "formCustomerService", "customers", "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("search", new ServiceDefinition.OperationDefinition(
                        "search", "search", null, null, Map.of(), null,
                        List.of(new ServiceDefinition.ParameterDef("q", "string", false, null)),
                        List.of(), List.of(),
                        "{'items': {{'code':'C-1','name':'Alpha'}, {'code':'C-2','name':'Beta'}}}",
                        null, null))));

        mockMvc.perform(post("/api/forms/datasources/service-registry")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"serviceKey":"formCustomerService","operationKey":"search",
                                 "parameters":{"q":"a"},"labelField":"name","valueField":"code"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].label").value("Alpha"))
                .andExpect(jsonPath("$.items[0].value").value("C-1"))
                .andExpect(jsonPath("$.items[1].label").value("Beta"));

        mockMvc.perform(post("/api/forms/datasources/service-registry")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"serviceKey":"noSuchService","operationKey":"search","parameters":{}}
                                """))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/forms/datasources/service-registry")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"serviceKey":"formCustomerService","operationKey":"search","parameters":{}}
                                """))
                .andExpect(status().isNotFound());
    }
}
