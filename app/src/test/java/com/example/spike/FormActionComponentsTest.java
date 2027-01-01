package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceDefinition;

import com.example.spike.form.api.ComponentTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
 * Action/select/table parity batch (+14 types, 59 in total): button, link,
 * list, person, createInstanceButton, userEventListenerButton,
 * expressionButton, serviceButton, dataObjectSelect, dataObjectTable,
 * serviceModelSelect, serviceModelTable, attachmentList, imageGallery -
 * definition validation, submission semantics (display submits nothing;
 * person/dataObjectSelect/serviceModelSelect bind a string honouring
 * required/ignored/disabled), and the two action endpoints
 * POST /api/forms/actions/create-instance (process + case, tenant-scoped)
 * and POST /api/forms/actions/user-event (real CMMN user event listener).
 */
@SpringBootTest
class FormActionComponentsTest {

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
    @Autowired private ServiceDefinitionService serviceDefinitionService;
    @Autowired private DataObjectInstanceService dataObjectInstanceService;
    @Autowired private CurrentUserContext userContext;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        // Runtime-1 existence: submitted record values must be real.
        // Seed the customer record and a script tier service offering
        // gold/silver, the values these tests submit.
        serviceDefinitionService.deploy(new ServiceDefinition(
                "tierService", "Tiers", "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("listTiers", new ServiceDefinition.OperationDefinition(
                        "listTiers", "search", null, null, Map.of(), null,
                        List.of(), List.of(), List.of(),
                        "{'items': {{'value':'gold','label':'Gold'},"
                                + " {'value':'silver','label':'Silver'}}}",
                        null, null))));
        userContext.set(new CurrentUserContext.Principal(
                "olivia", "default", Set.of(ACCESS_FORMS)));
        try {
            boolean exists = dataObjectInstanceService.listAll("customer")
                    .stream().anyMatch(instance -> instance.data() != null
                            && "C-1".equals(instance.data()
                                    .path("id").asString()));
            if (!exists) {
                dataObjectInstanceService.create("customer",
                        objectMapper.readTree(
                                "{\"id\":\"C-1\",\"name\":\"Alpha\"}"));
            }
        } finally {
            userContext.clear();
        }
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder, String user,
                                             String tenant) {
        return asGroups(builder, user, tenant, ACCESS_FORMS);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B asGroups(B builder, String user,
                                             String tenant, String groups) {
        return builder.header(USER, user).header(TENANT, tenant).header(GROUPS, groups);
    }

    // --- 1. Component type registry ----------------------------------------

    @Test
    void componentTypeRegistryHas97TypesWithExpectedClassification() {
        assertThat(ComponentTypes.VALUES).hasSize(97);
        for (String display : List.of("button", "link", "list", "createInstanceButton",
                "userEventListenerButton", "expressionButton", "serviceButton",
                "dataObjectTable", "serviceModelTable", "attachmentList", "imageGallery")) {
            assertThat(ComponentTypes.VALUES).contains(display);
            assertThat(ComponentTypes.isDisplay(display)).as(display).isTrue();
        }
        for (String bind : List.of("person", "dataObjectSelect", "serviceModelSelect")) {
            assertThat(ComponentTypes.VALUES).contains(bind);
            assertThat(ComponentTypes.isDisplay(bind)).as(bind).isFalse();
            assertThat(ComponentTypes.isContainer(bind)).as(bind).isFalse();
        }
    }

    // --- 2. All 14 types: definition + submission ---------------------------

    private static final String ACTION_FORM = """
            {"key":"actionParityForm","name":"Action parity form","components":[
              {"id":"btn","type":"button","label":"Plain",
               "action":{"kind":"script","script":"status = 'clicked'"}},
              {"id":"lnk","type":"link","label":"Docs",
               "href":"https://example.com/docs/{applicant}"},
              {"id":"lst","type":"list","label":"Items",
               "items":[{"vi":"Mục 1","en":"Item 1"},"Item 2"]},
              {"id":"per","type":"person","label":"Owner","variable":"owner",
               "required":true},
              {"id":"cib","type":"createInstanceButton","label":"New loan",
               "instanceKind":"process","definitionKey":"loanApprovalSample"},
              {"id":"uel","type":"userEventListenerButton","label":"Approve",
               "planItemDefinitionId":"approveListener",
               "caseInstanceIdVariable":"caseInstanceId"},
              {"id":"exp","type":"expressionButton","label":"Done",
               "expression":"status = 'done'; amount = 100"},
              {"id":"svc","type":"serviceButton","label":"Lookup",
               "datasource":{"type":"serviceRegistry","serviceKey":"customerService",
                             "operationKey":"lookupCustomer"}},
              {"id":"dos","type":"dataObjectSelect","label":"Customer",
               "variable":"customerRef","required":true,
               "datasource":{"type":"dataObject","definitionKey":"customer",
                             "labelField":"name","valueField":"id"}},
              {"id":"dot","type":"dataObjectTable","label":"Customers",
               "definitionKey":"customer",
               "query":{"source":"dataObject","definitionKey":"customer","filters":[]},
               "columns":[{"name":"id","label":"ID"},{"name":"name","label":"Name"}],
               "maxRows":10},
              {"id":"sms","type":"serviceModelSelect","label":"Tier",
               "variable":"tierRef",
               "datasource":{"type":"serviceRegistry","serviceKey":"tierService",
                             "operationKey":"listTiers"}},
              {"id":"smt","type":"serviceModelTable","label":"Tiers",
               "serviceKey":"customerService","operationKey":"lookupCustomer",
               "columns":[{"name":"label","label":"Name"},
                          {"name":"value","label":"Value"}],
               "maxRows":10},
              {"id":"att","type":"attachmentList","label":"Files",
               "fileIds":["file-1","file-2"]},
              {"id":"gal","type":"imageGallery","label":"Photos",
               "srcs":["https://example.com/a.png","/images/b.png"],
               "height":160}],
             "outcomes":[{"value":"save","primary":true}]}
            """;

    @Test
    void allFourteenTypesValidateAndSubmit() throws Exception {
        mockMvc.perform(as(post("/api/forms/actionParityForm/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(ACTION_FORM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));
        mockMvc.perform(as(post("/api/forms"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(ACTION_FORM))
                .andExpect(status().isOk());

        // Bind types keep their string values; every display type submits
        // nothing even when the payload carries junk under its id/variable.
        String body = mockMvc.perform(as(post("/api/forms/actionParityForm/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "owner":"olivia","customerRef":"C-1","tierRef":"gold",
                                  "btn":"junk","lnk":"junk","lst":["junk"],
                                  "cib":"junk","uel":"junk","exp":"junk","svc":"junk",
                                  "dot":"junk","smt":"junk","att":"junk","gal":"junk"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.owner").value("olivia"))
                .andExpect(jsonPath("$.variables.customerRef").value("C-1"))
                .andExpect(jsonPath("$.variables.tierRef").value("gold"))
                .andReturn().getResponse().getContentAsString();
        JsonNode variables = objectMapper.readTree(body).get("variables");
        assertThat(variables.size()).isEqualTo(3);

        // Required bind types are enforced.
        mockMvc.perform(as(post("/api/forms/actionParityForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{\"tierRef\":\"gold\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required'"
                        + " && @.variable=='owner')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required'"
                        + " && @.variable=='customerRef')]").isNotEmpty());

        // Bind types must be strings.
        mockMvc.perform(as(post("/api/forms/actionParityForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "owner":123,"customerRef":{"id":"C-1"},
                                  "tierRef":["gold"]}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType'"
                        + " && @.variable=='owner')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType'"
                        + " && @.variable=='customerRef')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType'"
                        + " && @.variable=='tierRef')]").isNotEmpty());
    }

    @Test
    void bindTypesHonourIgnoredAndDisabled() throws Exception {
        String form = """
                {"key":"actionParityIgnoredForm","name":"Ignored/disabled","components":[
                  {"id":"per","type":"person","label":"Owner","variable":"owner",
                   "required":true,"ignored":true},
                  {"id":"dos","type":"dataObjectSelect","label":"Customer",
                   "variable":"customerRef","required":true,"disabled":true,
                   "definitionKey":"customer"},
                  {"id":"sms","type":"serviceModelSelect","label":"Tier",
                   "variable":"tierRef","required":true,
                   "serviceKey":"tierService","operationKey":"listTiers"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """;
        mockMvc.perform(as(post("/api/forms"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(form))
                .andExpect(status().isOk());

        // Ignored: neither required nor kept. Disabled: not required, but a
        // submitted value is kept (type-checked) like every other binding.
        String body = mockMvc.perform(as(post("/api/forms/actionParityIgnoredForm/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "owner":"olivia","customerRef":"C-9",
                                  "tierRef":"silver"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.customerRef").value("C-9"))
                .andExpect(jsonPath("$.variables.tierRef").value("silver"))
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(body).get("variables").has("owner")).isFalse();

        // Disabled + ignored missing is fine; only the enabled required fails.
        mockMvc.perform(as(post("/api/forms/actionParityIgnoredForm/submit"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems.length()").value(1))
                .andExpect(jsonPath("$.problems[0].variable").value("tierRef"));
    }

    // --- 3. Definition problems for the new types ---------------------------

    @Test
    void newTypeDefinitionProblems() throws Exception {
        // button / link
        assertInvalid("""
                {"key":"badButton","name":"x","components":[
                  {"id":"b","type":"button","action":{"kind":"teleport"}}]}
                """, "invalidAction");
        assertInvalid("""
                {"key":"badLink","name":"x","components":[{"id":"l","type":"link"}]}
                """, "invalidLink");
        assertInvalid("""
                {"key":"badLinkJs","name":"x","components":[
                  {"id":"l","type":"link","href":"javascript:alert(1)"}]}
                """, "invalidLink");
        assertInvalid("""
                {"key":"badLinkProtoRel","name":"x","components":[
                  {"id":"l","type":"link","href":"//evil.example.com/x"}]}
                """, "invalidLink");
        // list
        assertInvalid("""
                {"key":"badList","name":"x","components":[{"id":"l","type":"list"}]}
                """, "invalidComponent");
        assertInvalid("""
                {"key":"badListItems","name":"x","components":[
                  {"id":"l","type":"list","items":[123]}]}
                """, "invalidComponent");
        // person
        assertInvalid("""
                {"key":"badPerson","name":"x","components":[{"id":"p","type":"person"}]}
                """, "missingComponentVariable");
        // createInstanceButton
        assertInvalid("""
                {"key":"badCreate","name":"x","components":[
                  {"id":"c","type":"createInstanceButton","instanceKind":"process"}]}
                """, "invalidAction");
        assertInvalid("""
                {"key":"badCreateKind","name":"x","components":[
                  {"id":"c","type":"createInstanceButton","instanceKind":"task",
                   "definitionKey":"loanApprovalSample"}]}
                """, "invalidAction");
        // userEventListenerButton
        assertInvalid("""
                {"key":"badUserEvent","name":"x","components":[
                  {"id":"u","type":"userEventListenerButton",
                   "caseInstanceIdVariable":"caseInstanceId"}]}
                """, "invalidAction");
        assertInvalid("""
                {"key":"badUserEventVar","name":"x","components":[
                  {"id":"u","type":"userEventListenerButton",
                   "planItemDefinitionId":"approveListener",
                   "caseInstanceIdVariable":""}]}
                """, "invalidAction");
        // expressionButton
        assertInvalid("""
                {"key":"badExpression","name":"x","components":[
                  {"id":"e","type":"expressionButton"}]}
                """, "invalidExpression");
        assertInvalid("""
                {"key":"badExpressionCall","name":"x","components":[
                  {"id":"e","type":"expressionButton","expression":"alert(1)"}]}
                """, "invalidExpression");
        assertInvalid("""
                {"key":"badExpressionMath","name":"x","components":[
                  {"id":"e","type":"expressionButton","expression":"x = y + 1"}]}
                """, "invalidExpression");
        // serviceButton
        assertInvalid("""
                {"key":"badServiceButton","name":"x","components":[
                  {"id":"s","type":"serviceButton","serviceKey":"customerService"}]}
                """, "invalidAction");
        assertInvalid("""
                {"key":"badServiceButtonDs","name":"x","components":[
                  {"id":"s","type":"serviceButton",
                   "datasource":{"type":"masterData","collectionKey":"businessTypes"}}]}
                """, "invalidDatasource");
        // dataObjectSelect / serviceModelSelect
        assertInvalid("""
                {"key":"badDoSelect","name":"x","components":[
                  {"id":"d","type":"dataObjectSelect","variable":"customerRef"}]}
                """, "invalidDatasource");
        assertInvalid("""
                {"key":"badDoSelectDs","name":"x","components":[
                  {"id":"d","type":"dataObjectSelect","variable":"customerRef",
                   "datasource":{"type":"masterData","collectionKey":"businessTypes"}}]}
                """, "invalidDatasource");
        assertInvalid("""
                {"key":"badSmSelect","name":"x","components":[
                  {"id":"s","type":"serviceModelSelect","variable":"tierRef",
                   "serviceKey":"customerService"}]}
                """, "invalidDatasource");
        assertInvalid("""
                {"key":"badSmSelectDs","name":"x","components":[
                  {"id":"s","type":"serviceModelSelect","variable":"tierRef",
                   "datasource":{"type":"dataObject","definitionKey":"customer"}}]}
                """, "invalidDatasource");
        // dataObjectTable / serviceModelTable
        assertInvalid("""
                {"key":"badDoTable","name":"x","components":[
                  {"id":"d","type":"dataObjectTable",
                   "columns":[{"name":"id","label":"ID"}]}]}
                """, "invalidDatasource");
        assertInvalid("""
                {"key":"badDoTableDs","name":"x","components":[
                  {"id":"d","type":"dataObjectTable","definitionKey":"customer",
                   "datasource":{"type":"serviceRegistry","serviceKey":"s",
                                 "operationKey":"o"}}]}
                """, "invalidDatasource");
        assertInvalid("""
                {"key":"badSmTable","name":"x","components":[
                  {"id":"s","type":"serviceModelTable",
                   "columns":[{"name":"label","label":"Name"}]}]}
                """, "invalidDatasource");
        // attachmentList / imageGallery
        assertInvalid("""
                {"key":"badAttachments","name":"x","components":[
                  {"id":"a","type":"attachmentList","fileIds":"file-1"}]}
                """, "invalidComponent");
        assertInvalid("""
                {"key":"badGallery","name":"x","components":[
                  {"id":"g","type":"imageGallery","srcs":["javascript:alert(1)"]}]}
                """, "invalidComponent");
        // Duplicate variable: person binding vs text binding.
        assertInvalid("""
                {"key":"dupPerson","name":"x","components":[
                  {"id":"p","type":"person","variable":"owner"},
                  {"id":"t","type":"text","variable":"owner"}]}
                """, "duplicateVariable");
    }

    @Test
    void newTypeValidVariants() throws Exception {
        // Every accepted config spelling: bare keys vs datasource vs action,
        // mailto/relative links, script alias, query-only data object table,
        // variable-only list, empty attachment/gallery (all optional).
        assertValid("""
                {"key":"okVariants","name":"x","components":[
                  {"id":"b","type":"button","label":"Plain"},
                  {"id":"l1","type":"link","href":"mailto:olivia@example.com"},
                  {"id":"l2","type":"link","href":"/work/tasks/${taskId}"},
                  {"id":"l3","type":"link","href":"#details"},
                  {"id":"lst","type":"list","variable":"rows"},
                  {"id":"c","type":"createInstanceButton","definitionKey":"someCase",
                   "instanceKind":"case"},
                  {"id":"u","type":"userEventListenerButton",
                   "planItemDefinitionId":"approveListener"},
                  {"id":"e","type":"expressionButton","script":"ok = true; note = null"},
                  {"id":"s1","type":"serviceButton","serviceKey":"customerService",
                   "operationKey":"lookupCustomer"},
                  {"id":"s2","type":"serviceButton",
                   "action":{"kind":"service","serviceKey":"customerService",
                             "operationKey":"lookupCustomer"}},
                  {"id":"d","type":"dataObjectSelect","variable":"customerRef",
                   "definitionKey":"customer"},
                  {"id":"dot","type":"dataObjectTable",
                   "query":{"source":"dataObject","definitionKey":"customer",
                            "filters":[{"field":"tier","operator":"eq",
                                        "value":"gold"}]},
                   "columns":[{"name":"id","label":"ID"}]},
                  {"id":"sms","type":"serviceModelSelect","variable":"tierRef",
                   "serviceKey":"customerService","operationKey":"lookupCustomer"},
                  {"id":"smt","type":"serviceModelTable",
                   "datasource":{"type":"serviceRegistry",
                                 "serviceKey":"customerService",
                                 "operationKey":"lookupCustomer"}},
                  {"id":"att","type":"attachmentList"},
                  {"id":"gal","type":"imageGallery","fileIds":[],
                   "items":["https://example.com/a.png"]}]}
                """);
    }

    private void assertInvalid(String definition, String problemId) throws Exception {
        String key = objectMapper.readTree(definition).get("key").asString();
        mockMvc.perform(as(post("/api/forms/" + key + "/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(definition))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='" + problemId + "')]")
                        .isNotEmpty());
    }

    private void assertValid(String definition) throws Exception {
        String key = objectMapper.readTree(definition).get("key").asString();
        mockMvc.perform(as(post("/api/forms/" + key + "/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(definition))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));
    }

    // --- 4. POST /api/forms/actions/create-instance -------------------------

    private void deployActionProcess(String key, String tenantId) {
        var deployment = repositoryService.createDeployment()
                .addString(key + ".bpmn20.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     xmlns:flowable="http://flowable.org/bpmn"
                                     targetNamespace="http://example.com/spike">
                          <process id="%s" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                            <userTask id="work" name="Action work"
                                      flowable:assignee="olivia"/>
                            <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """.formatted(key));
        if (tenantId != null) {
            deployment.tenantId(tenantId);
        }
        deployment.deploy();
    }

    private void deployActionCase(String key, String tenantId) {
        var deployment = cmmnRepositoryService.createDeployment()
                .addString(key + ".cmmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                                     xmlns:flowable="http://flowable.org/cmmn"
                                     targetNamespace="http://example.com/spike">
                          <case id="%s" name="Action case">
                            <casePlanModel id="plan" name="Plan">
                              <planItem id="planItemReview" definitionRef="reviewTask"/>
                              <humanTask id="reviewTask" name="Review"
                                         flowable:assignee="olivia"/>
                            </casePlanModel>
                          </case>
                        </definitions>
                        """.formatted(key));
        if (tenantId != null) {
            deployment.tenantId(tenantId);
        }
        deployment.deploy();
    }


    /**
     * Fail-closed action binding (adv-1): the pure button-action
     * endpoints require a componentRef naming a form component that
     * declares exactly the requested action, in the caller's tenant.
     * Each test deploys its own form (unique key, so the form
     * version-lock never collides) declaring the buttons it clicks.
     */
    private void deployActionForm(String tenant, String formKey,
                                  String components) throws Exception {
        mockMvc.perform(as(post("/api/forms"), "olivia", tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + formKey + "\",\"name\":\""
                                + formKey + "\",\"components\":[" + components
                                + "],\"outcomes\":[{\"value\":\"save\","
                                + "\"primary\":true}]}"))
                .andExpect(status().isOk());
    }

    private String ref(String formKey, String componentId) {
        return "\"componentRef\":{\"definitionKey\":\"" + formKey
                + "\",\"modelType\":\"form\",\"componentId\":\""
                + componentId + "\"}";
    }

    private String createButton(String id, String kind, String key) {
        return "{\"id\":\"" + id + "\",\"type\":\"createInstanceButton\","
                + "\"label\":\"" + id + "\",\"instanceKind\":\"" + kind
                + "\",\"definitionKey\":\"" + key + "\"}";
    }

    private String userEventButton(String id, String planItemDefinitionId) {
        return "{\"id\":\"" + id
                + "\",\"type\":\"userEventListenerButton\",\"label\":\""
                + id + "\",\"planItemDefinitionId\":\""
                + planItemDefinitionId + "\"}";
    }

    @Test
    void createInstanceStartsProcessAndCaseForTenant() throws Exception {
        deployActionProcess("actionParityProcess", null);
        deployActionCase("actionParityCase", null);
        deployActionForm("default", "actionCreateForm",
                createButton("createProcessBtn", "process", "actionParityProcess")
                        + "," + createButton("createCaseBtn", "case",
                                "actionParityCase"));

        String processBody = mockMvc.perform(as(post("/api/forms/actions/create-instance"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"process","key":"actionParityProcess",
                                 "variables":{"applicant":"Olivia","amount":1000},
                                 %s}
                                """.formatted(ref("actionCreateForm",
                                        "createProcessBtn"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("process"))
                .andExpect(jsonPath("$.key").value("actionParityProcess"))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.instanceId").isNotEmpty())
                .andExpect(jsonPath("$.processInstanceId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String processInstanceId = objectMapper.readTree(processBody)
                .get("processInstanceId").asString();
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).count()).isEqualTo(1);
        assertThat(runtimeService.getVariable(processInstanceId, "applicant"))
                .isEqualTo("Olivia");
        assertThat(taskService.createTaskQuery().processInstanceId(processInstanceId)
                .singleResult().getName()).isEqualTo("Action work");

        String caseBody = mockMvc.perform(as(post("/api/forms/actions/create-instance"),
                        "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"case","key":"actionParityCase",
                                 "variables":{"applicant":"Olivia"},
                                 %s}
                                """.formatted(ref("actionCreateForm",
                                        "createCaseBtn"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("case"))
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String caseInstanceId = objectMapper.readTree(caseBody)
                .get("caseInstanceId").asString();
        assertThat(cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstanceId).count()).isEqualTo(1);
        assertThat(cmmnRuntimeService.getVariable(caseInstanceId, "applicant"))
                .isEqualTo("Olivia");
        assertThat(cmmnTaskService.createTaskQuery().caseInstanceId(caseInstanceId)
                .singleResult().getName()).isEqualTo("Review");
    }

    @Test
    void createInstanceErrorsAndTenantIsolation() throws Exception {
        deployActionProcess("actionParityTenantProcess", "acme");
        deployActionForm("default", "actionCreateErrorsForm",
                createButton("unknownProcessBtn", "process", "noSuchProcess")
                        + "," + createButton("unknownCaseBtn", "case",
                                "noSuchCase")
                        + "," + createButton("tenantProcessBtn", "process",
                                "actionParityTenantProcess")
                        + "," + createButton("processBtn", "process",
                                "actionParityProcess"));
        deployActionForm("acme", "actionCreateAcmeForm",
                createButton("tenantProcessBtn", "process",
                        "actionParityTenantProcess"));

        // Unknown definition keys: clear 404s per kind (the button
        // declares the key, so the request reaches the definition lookup).
        mockMvc.perform(as(post("/api/forms/actions/create-instance"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\",\"key\":\"noSuchProcess\","
                                + ref("actionCreateErrorsForm",
                                        "unknownProcessBtn") + "}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processDefinitionNotFound"));
        mockMvc.perform(as(post("/api/forms/actions/create-instance"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"case\",\"key\":\"noSuchCase\","
                                + ref("actionCreateErrorsForm",
                                        "unknownCaseBtn") + "}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("caseDefinitionNotFound"));

        // Malformed requests no component can declare (kind other than
        // process/case, missing key): fail-closed 403 before the service
        // validation, exactly like a missing componentRef (adv-1).
        mockMvc.perform(as(post("/api/forms/actions/create-instance"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"task\",\"key\":\"actionParityProcess\","
                                + ref("actionCreateErrorsForm", "processBtn")
                                + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        mockMvc.perform(as(post("/api/forms/actions/create-instance"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\","
                                + ref("actionCreateErrorsForm", "processBtn")
                                + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        // No componentRef at all: also fail-closed 403.
        mockMvc.perform(as(post("/api/forms/actions/create-instance"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\","
                                + "\"key\":\"actionParityProcess\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        mockMvc.perform(as(post("/api/forms/actions/create-instance"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"process","key":"actionParityProcess",
                                 "variables":[1,2],
                                 %s}
                                """.formatted(ref("actionCreateErrorsForm",
                                        "processBtn"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("invalidCreateInstanceRequest"));

        // Tenant isolation: acme's definition is invisible to default and
        // startable by acme (instance carries the acme tenant).
        mockMvc.perform(as(post("/api/forms/actions/create-instance"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"process","key":"actionParityTenantProcess",
                                 %s}
                                """.formatted(ref("actionCreateErrorsForm",
                                        "tenantProcessBtn"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("processDefinitionNotFound"));
        String body = mockMvc.perform(as(post("/api/forms/actions/create-instance"),
                        "olivia", "acme")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"process","key":"actionParityTenantProcess",
                                 "variables":{"applicant":"Acme"},
                                 %s}
                                """.formatted(ref("actionCreateAcmeForm",
                                        "tenantProcessBtn"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String processInstanceId = objectMapper.readTree(body)
                .get("processInstanceId").asString();
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult().getTenantId())
                .isEqualTo("acme");

        // Same permission as the form runtime.
        mockMvc.perform(asGroups(post("/api/forms/actions/create-instance"),
                        "mallory", "default", "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\",\"key\":\"actionParityProcess\"}"))
                .andExpect(status().isForbidden());
    }

    // --- 5. POST /api/forms/actions/user-event ------------------------------

    private String startUserEventCase() {
        cmmnRepositoryService.createDeployment()
                .addString("actionParityUserEventCase.cmmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                                     xmlns:flowable="http://flowable.org/cmmn"
                                     targetNamespace="http://example.com/spike">
                          <case id="actionParityUserEventCase" name="User event case">
                            <casePlanModel id="plan" name="Plan">
                              <planItem id="planItemApprove"
                                        definitionRef="approveListener"/>
                              <planItem id="planItemReview" definitionRef="reviewTask">
                                <entryCriterion id="entryReview"
                                                sentryRef="sentryReview"/>
                              </planItem>
                              <sentry id="sentryReview">
                                <planItemOnPart id="onPartApprove"
                                                sourceRef="planItemApprove">
                                  <standardEvent>occur</standardEvent>
                                </planItemOnPart>
                              </sentry>
                              <userEventListener id="approveListener" name="Approve"/>
                              <humanTask id="reviewTask" name="Review"
                                         flowable:assignee="olivia"/>
                            </casePlanModel>
                          </case>
                        </definitions>
                        """).deploy();
        return cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("actionParityUserEventCase")
                .variable("applicant", "Olivia")
                .start().getId();
    }

    @Test
    void userEventTriggersRealCmmnListener() throws Exception {
        String caseInstanceId = startUserEventCase();
        deployActionForm("default", "actionUserEventForm",
                userEventButton("approveBtn", "approveListener"));
        // Review task waits behind the user event listener.
        assertThat(cmmnTaskService.createTaskQuery().caseInstanceId(caseInstanceId)
                .count()).isZero();

        mockMvc.perform(as(post("/api/forms/actions/user-event"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"caseInstanceId":"%s",
                                 "planItemDefinitionId":"approveListener",
                                 %s}
                                """.formatted(caseInstanceId,
                                        ref("actionUserEventForm",
                                                "approveBtn"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.triggered").value(true))
                .andExpect(jsonPath("$.caseInstanceId").value(caseInstanceId))
                .andExpect(jsonPath("$.planItemDefinitionId").value("approveListener"))
                .andExpect(jsonPath("$.planItemInstanceId").isNotEmpty());

        // Sentry fired: the review human task now exists.
        assertThat(cmmnTaskService.createTaskQuery().caseInstanceId(caseInstanceId)
                .singleResult().getName()).isEqualTo("Review");

        // Triggering again conflicts: the listener already occurred.
        mockMvc.perform(as(post("/api/forms/actions/user-event"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"caseInstanceId":"%s",
                                 "planItemDefinitionId":"approveListener",
                                 %s}
                                """.formatted(caseInstanceId,
                                        ref("actionUserEventForm",
                                                "approveBtn"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.problemId")
                        .value("userEventListenerNotTriggerable"));
    }

    @Test
    void userEventErrorsAndTenantIsolation() throws Exception {
        String caseInstanceId = startUserEventCase();
        deployActionForm("default", "actionUserEventErrorsForm",
                userEventButton("approveBtn", "approveListener")
                        + "," + userEventButton("noSuchBtn", "noSuchListener")
                        + "," + userEventButton("reviewBtn", "reviewTask"));
        deployActionForm("other", "actionUserEventOtherForm",
                userEventButton("approveBtn", "approveListener"));

        // Unknown case / other tenant: 404 caseInstanceNotFound.
        mockMvc.perform(as(post("/api/forms/actions/user-event"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"caseInstanceId":"no-such-case",
                                 "planItemDefinitionId":"approveListener",
                                 %s}
                                """.formatted(ref("actionUserEventErrorsForm",
                                        "approveBtn"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("caseInstanceNotFound"));
        mockMvc.perform(as(post("/api/forms/actions/user-event"), "mallory", "other")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"caseInstanceId":"%s",
                                 "planItemDefinitionId":"approveListener",
                                 %s}
                                """.formatted(caseInstanceId,
                                        ref("actionUserEventOtherForm",
                                                "approveBtn"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("caseInstanceNotFound"));

        // Unknown plan item definition: 404 userEventListenerNotFound.
        mockMvc.perform(as(post("/api/forms/actions/user-event"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"caseInstanceId":"%s",
                                 "planItemDefinitionId":"noSuchListener",
                                 %s}
                                """.formatted(caseInstanceId,
                                        ref("actionUserEventErrorsForm",
                                                "noSuchBtn"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("userEventListenerNotFound"));

        // A human task plan item is not triggerable as a user event: 409.
        mockMvc.perform(as(post("/api/forms/actions/user-event"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"caseInstanceId":"%s",
                                 "planItemDefinitionId":"reviewTask",
                                 %s}
                                """.formatted(caseInstanceId,
                                        ref("actionUserEventErrorsForm",
                                                "reviewBtn"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.problemId")
                        .value("userEventListenerNotTriggerable"));

        // Malformed request no component can declare (missing
        // planItemDefinitionId): fail-closed 403 (adv-1).
        // Missing permission: 403.
        mockMvc.perform(as(post("/api/forms/actions/user-event"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caseInstanceId\":\"" + caseInstanceId
                                + "\"," + ref("actionUserEventErrorsForm",
                                        "approveBtn") + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        mockMvc.perform(asGroups(post("/api/forms/actions/user-event"),
                        "mallory", "default", "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"caseInstanceId":"%s",
                                 "planItemDefinitionId":"approveListener"}
                                """.formatted(caseInstanceId)))
                .andExpect(status().isForbidden());

        // None of the failed calls triggered the listener.
        assertThat(cmmnTaskService.createTaskQuery().caseInstanceId(caseInstanceId)
                .count()).isZero();
    }
}
