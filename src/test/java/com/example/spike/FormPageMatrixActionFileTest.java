package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.domain.FormException;
import com.example.spike.serviceregistry.application.ServiceDefinitionService;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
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
 * Matrix §11+§12 backend cluster: adv-1 permissionGroups fail-closed
 * (ref required + bound to the declared action), adv-8 service raw
 * response/mapping/variables, adv-9 file list/download scoping,
 * adv-13 scopeFormKey filtering + scopeType rejection, adv-14
 * work-action component matcher, runtime-11 password masking on reads.
 */
@SpringBootTest
class FormPageMatrixActionFileTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String FORM_KEY = "matrixActionForm";
    private static final String PROCESS_KEY = "matrixActionProc";
    private static final String SERVICE_KEY = "matrixActionSvc";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private FormDefinitionService formDefinitionService;
    @Autowired private ServiceDefinitionService serviceDefinitionService;
    @Autowired private ComponentPermissionService componentPermissions;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        if (repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(PROCESS_KEY).count() == 0) {
            repositoryService.createDeployment()
                    .addString(PROCESS_KEY + ".bpmn20.xml", """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                         xmlns:flowable="http://flowable.org/bpmn"
                                         targetNamespace="http://example.com/spike">
                              <process id="%s" isExecutable="true">
                                <startEvent id="start"/>
                                <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                                <userTask id="wait" flowable:assignee="olivia"/>
                                <sequenceFlow id="f2" sourceRef="wait" targetRef="end"/>
                                <endEvent id="end"/>
                              </process>
                            </definitions>
                            """.formatted(PROCESS_KEY))
                    .deploy();
        }
        formDefinitionService.deployForKeyInternal("default", FORM_KEY, objectMapper.readTree("""
                {"key":"%s","name":"Matrix action","components":[
                  {"id":"note","type":"text","variable":"note"},
                  {"id":"pwd","type":"password","variable":"secret"},
                  {"id":"createBtn","type":"button","label":"Create",
                   "permissionGroups":["matrix-admins"],
                   "actions":[{"kind":"createInstance",
                     "definitionKey":"%s"}]},
                  {"id":"plainBtn","type":"button","label":"Plain"},
                  {"id":"svcBtn","type":"serviceButton","label":"Calc",
                   "permissionGroups":["matrix-admins"],
                   "datasource":{"type":"serviceRegistry",
                     "serviceKey":"%s","operationKey":"calc"}},
                  {"id":"wa","type":"work-action","label":"Work",
                   "permissionGroups":["matrix-admins"],
                   "actiondefinitionkey":{"id":"x_matrixWork",
                     "key":"matrixWork"}}],
                 "outcomes":[{"value":"save","primary":true}]}
                """.formatted(FORM_KEY, PROCESS_KEY, SERVICE_KEY)), null);
        serviceDefinitionService.deploy(new ServiceDefinition(
                SERVICE_KEY, "matrix", "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of(
                        "calc", new ServiceDefinition.OperationDefinition(
                                "calc", "calc", null, null, Map.of(), null,
                                List.of(new ServiceDefinition.ParameterDef(
                                        "amount", "number", false, null)),
                                List.of(), List.of(),
                                "{'total': #amount * 1.21, 'status': 'ok'}",
                                null, null),
                        "rows", new ServiceDefinition.OperationDefinition(
                                "rows", "rows", null, null, Map.of(), null,
                                List.of(), List.of(), List.of(),
                                "{'items': {{'code':'C-1','name':'Alpha',"
                                        + "'amount':42,'status':'open'}}}",
                                null, null))));
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String user, String groups) {
        return builder.header(USER, user).header(TENANT, "default")
                .header(GROUPS, groups);
    }

    private String ref(String componentId) {
        return "\"componentRef\":{\"definitionKey\":\"" + FORM_KEY
                + "\",\"modelType\":\"form\",\"componentId\":\""
                + componentId + "\"}";
    }

    // --- adv-1 ---------------------------------------------------------

    @Test
    void createInstanceRequiresRefBoundToDeclaredAction() throws Exception {
        String url = "/api/forms/actions/create-instance";
        // No ref: 403 even though the caller has access-forms.
        mockMvc.perform(as(post(url), "olivia", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\",\"key\":\""
                                + PROCESS_KEY + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        // Ref to a component that does not declare the action: 403.
        mockMvc.perform(as(post(url), "olivia", "access-forms,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\",\"key\":\""
                                + PROCESS_KEY + "\"," + ref("plainBtn") + "}"))
                .andExpect(status().isForbidden());
        // Right component, missing group: 403.
        mockMvc.perform(as(post(url), "olivia", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\",\"key\":\""
                                + PROCESS_KEY + "\"," + ref("createBtn") + "}"))
                .andExpect(status().isForbidden());
        // Right component + group: created.
        mockMvc.perform(as(post(url), "olivia", "access-forms,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\",\"key\":\""
                                + PROCESS_KEY + "\"," + ref("createBtn") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instanceId").isNotEmpty());
        // User-event without ref: 403 before any case lookup.
        mockMvc.perform(as(post("/api/forms/actions/user-event"),
                        "olivia", "access-forms,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caseInstanceId\":\"nope\","
                                + "\"planItemDefinitionId\":\"listener\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void serviceCallRequiresRefAndDatasourceFetchCannotBypass()
            throws Exception {
        String url = "/api/forms/datasources/service-registry";
        // Service-button shape (variables) without ref: 403.
        mockMvc.perform(as(post(url), "olivia", "access-forms,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceKey\":\"" + SERVICE_KEY
                                + "\",\"operationKey\":\"calc\","
                                + "\"parameters\":{},"
                                + "\"variables\":{\"amount\":100}}"))
                .andExpect(status().isForbidden());
        // Datasource shape without ref, but svcBtn protects calc and
        // the caller lacks its group: 403 (no opt-in bypass).
        mockMvc.perform(as(post(url), "olivia", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceKey\":\"" + SERVICE_KEY
                                + "\",\"operationKey\":\"calc\","
                                + "\"parameters\":{\"amount\":100}}"))
                .andExpect(status().isForbidden());
        // Right ref + group: variables reach the operation (adv-8),
        // raw fields spread for responseMapping.
        mockMvc.perform(as(post(url), "olivia", "access-forms,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceKey\":\"" + SERVICE_KEY
                                + "\",\"operationKey\":\"calc\","
                                + "\"parameters\":{},"
                                + "\"variables\":{\"amount\":100},"
                                + ref("svcBtn") + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(121.0))
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.data.total").value(121.0));
    }

    // --- adv-8 ---------------------------------------------------------

    @Test
    void serviceRowsKeepRawFieldsForCustomColumns() throws Exception {
        mockMvc.perform(as(post("/api/forms/datasources/service-registry"),
                        "olivia", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceKey\":\"" + SERVICE_KEY
                                + "\",\"operationKey\":\"rows\","
                                + "\"parameters\":{},"
                                + "\"labelField\":\"name\","
                                + "\"valueField\":\"code\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].label").value("Alpha"))
                .andExpect(jsonPath("$.items[0].value").value("C-1"))
                .andExpect(jsonPath("$.items[0].amount").value(42))
                .andExpect(jsonPath("$.items[0].status").value("open"))
                .andExpect(jsonPath("$.rows[0].amount").value(42))
                .andExpect(jsonPath("$.total").value(1));
    }

    // --- adv-9 ---------------------------------------------------------

    @Test
    void fileListAndDownloadAreScopedToActor() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file",
                "matrix-note.txt", MediaType.TEXT_PLAIN_VALUE,
                "hello".getBytes(StandardCharsets.UTF_8));
        String body = mockMvc.perform(as(multipart("/api/forms/files")
                                .file(file), "olivia", "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String fileId = objectMapper.readTree(body).get("fileId").asString();

        String ownList = mockMvc.perform(as(get("/api/forms/files"),
                        "olivia", "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ownList).contains(fileId);
        String otherList = mockMvc.perform(as(get("/api/forms/files"),
                        "mallory", "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(otherList).doesNotContain(fileId);

        mockMvc.perform(as(get("/api/forms/files/" + fileId),
                        "mallory", "access-forms"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/forms/files/" + fileId),
                        "olivia", "access-forms"))
                .andExpect(status().isOk());
    }

    // --- adv-13 + runtime-11 -------------------------------------------

    @Test
    void scopeFormKeyFiltersVariablesAndPasswordIsMasked()
            throws Exception {
        var instance = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(PROCESS_KEY)
                .variables(Map.of("note", "visible", "secret", "s3cret",
                        "internalFlag", "hidden"))
                .start();
        String scoped = mockMvc.perform(as(get(
                                "/api/forms/process-instances/"
                                        + instance.getId())
                                .param("scopeFormKey", FORM_KEY),
                        "olivia", "access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.note").value("visible"))
                .andExpect(jsonPath("$.variables.secret")
                        .value("********"))
                .andReturn().getResponse().getContentAsString();
        assertThat(scoped).doesNotContain("internalFlag", "s3cret");
        // Unknown scopeType is rejected, not treated as process.
        mockMvc.perform(as(get("/api/forms/process-instances/"
                                + instance.getId())
                                .param("scopeType", "task"),
                        "olivia", "access-forms"))
                .andExpect(status().isBadRequest());
        // Unknown overview form fails loudly instead of dumping all.
        mockMvc.perform(as(get("/api/forms/process-instances/"
                                + instance.getId())
                                .param("scopeFormKey", "noSuchOverview"),
                        "olivia", "access-forms"))
                .andExpect(status().isNotFound());
    }

    @Test
    void submissionsMaskPasswordOnRead() throws Exception {
        mockMvc.perform(as(post("/api/forms/" + FORM_KEY + "/submit"),
                        "olivia", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":"
                                + "{\"note\":\"hi\",\"secret\":\"s3cret\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.note").value("hi"))
                .andExpect(jsonPath("$.variables.secret")
                        .value("********"));
        String submissions = mockMvc.perform(as(
                        get("/api/forms/" + FORM_KEY + "/submissions"),
                        "olivia", "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(submissions).contains("********")
                .doesNotContain("s3cret");
    }

    // --- adv-14 (matcher ready for the execute endpoint) ---------------

    @Test
    void workActionComponentPermissionMatcher() throws Exception {
        var refNode = objectMapper.readTree(
                "{\"definitionKey\":\"" + FORM_KEY
                        + "\",\"modelType\":\"form\",\"componentId\":\"wa\"}");
        var request = ComponentPermissionService.ActionRequest
                .workAction("matrixWork");
        assertThatThrownBy(() -> componentPermissions.requireAction(
                "default", Set.of("access-forms"), false, refNode,
                request, true))
                .isInstanceOf(FormException.class);
        // In the group + declaring component: allowed (no throw).
        componentPermissions.requireAction("default",
                Set.of("access-forms", "matrix-admins"), false, refNode,
                request, true);
        // Wrong action key on the same component: denied.
        assertThatThrownBy(() -> componentPermissions.requireAction(
                "default", Set.of("access-forms", "matrix-admins"), false,
                refNode,
                ComponentPermissionService.ActionRequest
                        .workAction("otherWork"),
                true))
                .isInstanceOf(FormException.class);
    }
}
