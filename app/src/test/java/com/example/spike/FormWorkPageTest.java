package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Work inbox + sample process + start form, page backend, real file upload,
 * identity stand-in and flw.* conditions over HTTP on the real engines.
 * File storage is redirected under target/ and capped at 1 KB for the
 * oversize case.
 */
@SpringBootTest(properties = {
        "spike.form.files.directory=target/test-form-files",
        "spike.form.files.max-size-bytes=1024"})
class FormWorkPageTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS_FORMS = "access-forms,access-modeling-write";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private ServiceDefinitionService serviceDefinitionService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder, String user,
                                             String tenant) {
        return builder.header(USER, user).header(TENANT, tenant).header(GROUPS, ACCESS_FORMS);
    }

    private JsonNode workTasks(String tenant) throws Exception {
        String body = mockMvc.perform(as(get("/api/work/tasks"), "olivia", tenant))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("items");
    }

    private JsonNode taskForProcess(String tenant, String processInstanceId) throws Exception {
        for (JsonNode item : workTasks(tenant)) {
            if (processInstanceId.equals(item.path("processInstanceId").asString())) {
                return item;
            }
        }
        return null;
    }

    private String startSample(String outcome, String variablesJson) throws Exception {
        String body = mockMvc.perform(as(post("/api/forms/start/loanApprovalSample/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"" + outcome + "\",\"variables\":" + variablesJson + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submissionId").isNumber())
                .andExpect(jsonPath("$.outcome").value(outcome))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("processInstanceId").asString();
    }

    @Test
    void sampleProcessStartFormWorkTaskSlaAndApproveEndsProcess() throws Exception {
        // Idempotent deploy endpoint (startup already seeded the default tenant).
        mockMvc.perform(as(post("/api/work/sample-process/deploy"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processDefinitionKey").value("loanApprovalSample"))
                .andExpect(jsonPath("$.processDefinitionId").isNotEmpty())
                .andExpect(jsonPath("$.deployed").isBoolean());
        mockMvc.perform(as(post("/api/work/sample-process/deploy"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deployed").value(false));

        mockMvc.perform(as(get("/api/forms/start/loanApprovalSample"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processDefinitionKey").value("loanApprovalSample"))
                .andExpect(jsonPath("$.formKey").value("loanApplication"))
                .andExpect(jsonPath("$.definition.key").value("loanApplication"))
                .andExpect(jsonPath("$.outcomes[0].value").value("approve"));

        String processInstanceId = startSample("approve",
                "{\"applicant\":\"Olivia\",\"amount\":50000,\"loanType\":\"personal\","
                        + "\"confirmed\":true}");

        JsonNode task = taskForProcess("default", processInstanceId);
        assertThat(task).isNotNull();
        assertThat(task.get("name").asString()).isEqualTo("Review loan application");
        assertThat(task.get("assignee").asString()).isEqualTo("olivia");
        assertThat(task.get("createTime").asString()).isNotBlank();
        assertThat(task.get("dueDate").asString()).isNotBlank();
        assertThat(task.get("formKey").asString()).isEqualTo("loanApplication");
        assertThat(task.get("sla").get("state").asString()).isEqualTo("ACTIVE");
        assertThat(task.get("sla").get("completionDue").asString()).isNotBlank();
        assertThat(task.get("sla").get("breached").asBoolean()).isFalse();

        String taskId = task.get("taskId").asString();
        mockMvc.perform(as(post("/api/forms/tasks/" + taskId + "/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\",\"variables\":{\"applicant\":\"Olivia\","
                                + "\"amount\":50000,\"loanType\":\"personal\",\"confirmed\":true}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskCompleted").value(true));
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult()).isNull();
        assertThat(taskForProcess("default", processInstanceId)).isNull();
    }

    @Test
    void sampleRejectGoesToReworkTaskWithoutFormOrSla() throws Exception {
        // Reject outcome ignores validation, even at start.
        String processInstanceId = startSample("reject", "{}");
        JsonNode review = taskForProcess("default", processInstanceId);
        assertThat(review).isNotNull();

        mockMvc.perform(as(post("/api/forms/tasks/" + review.get("taskId").asString() + "/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"reject\",\"variables\":{}}"))
                .andExpect(status().isOk());

        JsonNode rework = taskForProcess("default", processInstanceId);
        assertThat(rework).isNotNull();
        assertThat(rework.get("name").asString()).isEqualTo("Rework loan application");
        assertThat(rework.get("formKey").isNull()).isTrue();
        assertThat(rework.get("sla").isNull()).isTrue();
    }

    @Test
    void startFormNotFoundCasesAndTenantIsolation() throws Exception {
        mockMvc.perform(as(get("/api/forms/start/noSuchProcess"), "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processDefinitionNotFound"));

        repositoryService.createDeployment().addString("no-start-form.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             targetNamespace="http://example.com/spike">
                  <process id="noStartFormProcess" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """).deploy();
        mockMvc.perform(as(get("/api/forms/start/noStartFormProcess"), "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processHasNoStartForm"));

        // Another tenant cannot see the default tenant's sample process.
        mockMvc.perform(as(get("/api/forms/start/loanApprovalSample"), "mallory", "other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processDefinitionNotFound"));

        // Invalid start submit: 422 and no process started.
        long before = runtimeService.createProcessInstanceQuery()
                .processDefinitionKey("loanApprovalSample").count();
        mockMvc.perform(as(post("/api/forms/start/loanApprovalSample/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required')]").isNotEmpty());
        assertThat(runtimeService.createProcessInstanceQuery()
                .processDefinitionKey("loanApprovalSample").count()).isEqualTo(before);
    }

    @Test
    void sampleDeployForOtherTenantCopiesSeedDefinitions() throws Exception {
        mockMvc.perform(as(post("/api/work/sample-process/deploy"), "olivia", "acme"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("acme"));
        mockMvc.perform(as(get("/api/forms/start/loanApprovalSample"), "olivia", "acme"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formKey").value("loanApplication"));

        String body = mockMvc.perform(as(post("/api/forms/start/loanApprovalSample/submit"),
                        "olivia", "acme")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\",\"variables\":{\"applicant\":\"Acme\","
                                + "\"amount\":1000,\"loanType\":\"personal\",\"confirmed\":true}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String processInstanceId = objectMapper.readTree(body).get("processInstanceId").asString();
        JsonNode task = taskForProcess("acme", processInstanceId);
        assertThat(task).isNotNull();
        assertThat(task.get("sla").get("state").asString()).isEqualTo("ACTIVE");
        assertThat(taskForProcess("default", processInstanceId)).isNull();
    }

    @Test
    void workTasksRequireAccessFormsAndFilterByAssignee() throws Exception {
        mockMvc.perform(get("/api/work/tasks")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("WORK_FORBIDDEN"));

        String processInstanceId = startSample("approve",
                "{\"applicant\":\"Olivia\",\"amount\":1000,\"loanType\":\"personal\","
                        + "\"confirmed\":true}");
        String body = mockMvc.perform(as(get("/api/work/tasks").param("assignee", "nobody"),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (JsonNode item : objectMapper.readTree(body).get("items")) {
            assertThat(item.path("processInstanceId").asString()).isNotEqualTo(processInstanceId);
        }
    }

    @Test
    void pageSeedCrudValidateAndTenantIsolation() throws Exception {
        mockMvc.perform(as(get("/api/pages"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.key=='slaDefinitionsPage')].version").value(1));

        mockMvc.perform(as(get("/api/pages/slaDefinitionsPage/data"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.items[?(@.key=='loanApplicationSLA')].slaType")
                        .value("completion"));

        // Client cũ gửi componentId mặc định "table" cho seed một bảng
        // (id thật slaTable): fallback êm thay vì 404 đỏ.
        mockMvc.perform(as(get("/api/pages/slaDefinitionsPage/data")
                        .param("componentId", "table"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.key=='loanApplicationSLA')].slaType")
                        .value("completion"));

        mockMvc.perform(as(post("/api/pages"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"httpPage","name":"HTTP Page v1","components":[
                                  {"id":"t","type":"datatable",
                                   "datasource":{"type":"masterData","collectionKey":"businessTypes"},
                                   "columns":[{"field":"label","label":"Label"}]}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value("default"));

        mockMvc.perform(as(get("/api/pages/httpPage/data"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].label").isNotEmpty())
                .andExpect(jsonPath("$.total").isNumber());

        mockMvc.perform(as(put("/api/pages/httpPage"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"HTTP Page v2","expectedVersion":1,"components":[
                                  {"id":"t","type":"datatable",
                                   "datasource":{"type":"static","options":[
                                     {"label":"One","value":1},{"label":"Two","value":2}]}}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(as(get("/api/pages/httpPage/data"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[1].label").value("Two"));
        mockMvc.perform(as(get("/api/pages/httpPage/versions"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(as(post("/api/pages/badPage/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badPage","components":[
                                  {"id":"a","type":"datatable"},
                                  {"id":"a","type":"bogus"},
                                  {"id":"b","type":"datatable","datasource":{"type":"nope"}},
                                  {"id":"c","type":"datatable",
                                   "datasource":{"type":"masterData"}}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingName')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingDatasource')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='duplicateComponentId')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidComponentType')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidDatasource')]")
                        .isNotEmpty());

        mockMvc.perform(as(get("/api/pages/httpPage/data").param("componentId", "nope"),
                        "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("componentNotFound"));
        mockMvc.perform(as(get("/api/pages/httpPage"), "mallory", "other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("pageNotFound"));
        mockMvc.perform(get("/api/pages")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PAGE_FORBIDDEN"));

        mockMvc.perform(as(delete("/api/pages/httpPage"), "olivia", "default"))
                .andExpect(status().isNoContent());
        mockMvc.perform(as(get("/api/pages/httpPage"), "olivia", "default"))
                .andExpect(status().isNotFound());
    }

    @Test
    void pageServiceRegistryDatasourceRows() throws Exception {
        serviceDefinitionService.deploy(new ServiceDefinition(
                "pageCustomerService", "customers", "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("search", new ServiceDefinition.OperationDefinition(
                        "search", "search", null, null, Map.of(), null,
                        List.of(), List.of(), List.of(),
                        "{'items': {{'code':'C-1','name':'Alpha'}, {'code':'C-2','name':'Beta'}}}",
                        null, null))));
        mockMvc.perform(as(post("/api/pages"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"customerPage","name":"Customers","components":[
                                  {"id":"t","type":"datatable",
                                   "datasource":{"type":"serviceRegistry",
                                     "serviceKey":"pageCustomerService",
                                     "operationKey":"search","parameters":{}}}]}
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/pages/customerPage/data"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].code").value("C-1"))
                .andExpect(jsonPath("$.items[1].name").value("Beta"));
        mockMvc.perform(as(delete("/api/pages/customerPage"), "olivia", "default"))
                .andExpect(status().isNoContent());
    }

    @Test
    void fileUploadDownloadTenantTypeSizeAndSubmissionKeepsFileId() throws Exception {
        byte[] bytes = "hello form file".getBytes(StandardCharsets.UTF_8);
        String body = mockMvc.perform(as(multipart("/api/forms/files")
                                .file(new MockMultipartFile("file", "note.txt", "text/plain", bytes)),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("note.txt"))
                .andExpect(jsonPath("$.size").value(bytes.length))
                .andExpect(jsonPath("$.contentType").value("text/plain"))
                .andReturn().getResponse().getContentAsString();
        String fileId = objectMapper.readTree(body).get("fileId").asString();
        assertThat(fileId).isNotBlank();

        mockMvc.perform(as(get("/api/forms/files/" + fileId), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(bytes))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("note.txt")));
        mockMvc.perform(as(get("/api/forms/files/" + fileId), "mallory", "other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("fileNotFound"));

        mockMvc.perform(as(multipart("/api/forms/files")
                                .file(new MockMultipartFile("file", "evil.exe",
                                        "application/octet-stream", bytes)),
                        "olivia", "default"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("fileTypeNotAllowed"));

        mockMvc.perform(as(multipart("/api/forms/files")
                                .file(new MockMultipartFile("file", "big.txt", "text/plain",
                                        new byte[2048])),
                        "olivia", "default"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.problemId").value("fileTooLarge"));

        // The fileId is what the form variable keeps on submit.
        mockMvc.perform(as(post("/api/forms/loanApplication/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\",\"variables\":{\"applicant\":\"Olivia\","
                                + "\"amount\":1000,\"loanType\":\"personal\",\"confirmed\":true,"
                                + "\"document\":\"" + fileId + "\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.document").value(fileId));
    }

    @Test
    void identityUsersAndGroupsStandIn() throws Exception {
        mockMvc.perform(as(get("/api/identity/users"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='olivia')].label").value("Olivia"))
                // Email is directory-admin data, stripped for pickers.
                .andExpect(jsonPath("$.items[?(@.id=='olivia')].email")
                        .doesNotExist());
        mockMvc.perform(get("/api/identity/users")
                        .header(USER, "root").header(TENANT, "default")
                        .header(GROUPS, "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='olivia')].email")
                        .value("olivia@example.com"));
        mockMvc.perform(as(get("/api/identity/groups"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='approvers')].label").value("Approvers"));
        mockMvc.perform(get("/api/identity/users")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("IDENTITY_FORBIDDEN"));
    }

    @Test
    void flwConditionsGateVisibilityAndRequiredByActor() throws Exception {
        mockMvc.perform(as(post("/api/forms"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"flwForm","name":"FLW form","components":[
                                  {"id":"a","type":"text","variable":"applicant","required":true},
                                  {"id":"b","type":"textarea","variable":"note",
                                   "visibleWhen":"flw.isNotEmpty(applicant)",
                                   "requiredWhen":"flw.currentUser == 'olivia'"}],
                                 "outcomes":[{"value":"submit","primary":true}]}
                                """))
                .andExpect(status().isOk());

        // Olivia must fill note when applicant is present.
        mockMvc.perform(as(post("/api/forms/flwForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"submit\",\"variables\":{\"applicant\":\"Olivia\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' && @.variable=='note')]")
                        .isNotEmpty());

        // Another actor is not required to fill note.
        mockMvc.perform(as(post("/api/forms/flwForm/submit"), "reviewer", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"submit\",\"variables\":{\"applicant\":\"Olivia\"}}"))
                .andExpect(status().isOk());

        // Applicant empty: note is hidden, so only applicant is required.
        String body = mockMvc.perform(as(post("/api/forms/flwForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"submit\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        JsonNode problems = objectMapper.readTree(body).get("problems");
        assertThat(problems.size()).isEqualTo(1);
        assertThat(problems.get(0).get("variable").asString()).isEqualTo("applicant");

        // Unsupported flw.* expression is blocked at validate/deploy with
        // rawConditionNotSupported, not silent fail-open at submit.
        mockMvc.perform(as(post("/api/forms/badFlw/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badFlw","name":"Bad","components":[
                                  {"id":"a","type":"text","variable":"x",
                                   "visibleWhen":"flw.bogus(x)"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validations[?(@.problemId=='rawConditionNotSupported')]")
                        .isNotEmpty());
    }
}
