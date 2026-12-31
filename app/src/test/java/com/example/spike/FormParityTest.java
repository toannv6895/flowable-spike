package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.kernel.context.CurrentUserContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.AfterEach;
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
 * Form parity backend: wizard/accordion/modal/slider/password/
 * checkboxGroup/multiSelect/alert/actionButton/chart/validationPanel,
 * base props (enabledWhen/disabled/tooltip/description/labelPosition/
 * tabIndex/ignored), dataObject datasource, richText sanitization,
 * raw-string condition rejection, page cellType/exportCsv/pollingSeconds,
 * CMMN candidate claim, and the vi-localized loanApplication seed.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-form-files-parity")
class FormParityTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS_FORMS = "access-forms,access-modeling-write";
    private static final String APPROVER = "access-forms,approvers";

    @Autowired private WebApplicationContext context;
    @Autowired private DataObjectDefinitionService dataObjectDefinitionService;
    @Autowired private DataObjectInstanceService dataObjectInstanceService;
    @Autowired private CurrentUserContext userContext;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnTaskService cmmnTaskService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @AfterEach
    void clearContext() {
        userContext.clear();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder, String user,
                                             String tenant) {
        return asGroups(builder, user, tenant, ACCESS_FORMS);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B asGroups(B builder, String user,
                                             String tenant, String groups) {
        return builder.header(USER, user).header(TENANT, tenant).header(GROUPS, groups);
    }

    // --- 1. New components + base props validate and submit ------------------

    private static final String PARITY_FORM = """
            {"key":"parityForm","name":{"vi":"Form parity","en":"Parity form"},"components":[
              {"id":"al","type":"alert","level":"warning",
               "text":{"vi":"Cẩn thận","en":"Careful"}},
              {"id":"act1","type":"actionButton","label":{"vi":"Chạy script","en":"Run script"},
               "action":{"kind":"script","script":"status='done'"}},
              {"id":"act2","type":"actionButton","triggerLabel":{"vi":"Gọi dịch vụ","en":"Call service"},
               "action":{"kind":"service","serviceKey":"customerService","operationKey":"lookupCustomer"}},
              {"id":"ch1","type":"chart","chartType":"bar",
               "label":{"vi":"Biểu đồ","en":"Chart"},
               "data":[{"label":{"vi":"Một","en":"One"},"value":3},{"label":"Two","value":5}]},
              {"id":"ch2","type":"chart","chartType":"line",
               "datasource":{"type":"dataObject","definitionKey":"parityCustomer",
                             "labelField":"name","valueField":"id"}},
              {"id":"vp","type":"validationPanel","label":{"vi":"Lỗi","en":"Errors"}},
              {"id":"applicant","type":"text","variable":"applicant","required":true,
               "label":{"vi":"Người vay","en":"Applicant"},"labelPosition":"left","tabIndex":1,
               "tooltip":{"vi":"Họ tên đầy đủ","en":"Full name"},
               "description":{"vi":"Nhập họ tên","en":"Enter the name"},
               "placeholder":{"vi":"Họ và tên","en":"Full name"}},
              {"id":"flag","type":"checkbox","variable":"flag","label":"Flag"},
              {"id":"wz","type":"wizard","label":{"vi":"Các bước","en":"Steps"},"steps":[
                {"label":{"vi":"Bước 1","en":"Step 1"},"components":[
                  {"id":"score","type":"slider","variable":"riskScore","min":0,"max":10,"step":1,
                   "required":true,"label":{"vi":"Điểm rủi ro","en":"Risk score"},"tabIndex":2},
                  {"id":"secret","type":"password","variable":"secret","required":true,
                   "label":{"vi":"Mật khẩu","en":"Password"}}]},
                {"label":{"vi":"Bước 2","en":"Step 2"},"components":[
                  {"id":"tags","type":"checkboxGroup","variable":"tags","required":true,
                   "label":{"vi":"Thẻ","en":"Tags"},
                   "datasource":{"type":"static","options":[
                     {"label":"A","value":"a"},{"label":"B","value":"b"}]}},
                  {"id":"channels","type":"multiSelect","variable":"channels",
                   "label":{"vi":"Kênh","en":"Channels"},
                   "datasource":{"type":"dataObject","definitionKey":"parityCustomer",
                                 "labelField":"name","valueField":"id"}}]}]},
              {"id":"acc","type":"accordion","sections":[
                {"label":{"vi":"Mục 1","en":"Section 1"},"components":[
                  {"id":"accNote","type":"text","variable":"accordionNote",
                   "label":{"vi":"Ghi chú","en":"Note"}}]}]},
              {"id":"md","type":"modal","triggerLabel":{"vi":"Mở","en":"Open"},
               "label":{"vi":"Hộp thoại","en":"Dialog"},"components":[
                {"id":"modalNote","type":"text","variable":"modalNote",
                 "label":{"vi":"Ghi chú modal","en":"Modal note"}}]},
              {"id":"ign","type":"text","variable":"ignoredNote","required":true,"ignored":true,
               "label":"Ignored"},
              {"id":"dis","type":"text","variable":"disabledNote","required":true,"disabled":true,
               "label":"Disabled"},
              {"id":"cond","type":"text","variable":"conditionalNote","required":true,
               "label":"Conditional",
               "enabledWhen":{"op":"eq","variable":"flag","value":true}},
              {"id":"desc","type":"richText","variable":"description","required":true,
               "label":{"vi":"Mô tả","en":"Description"}}],
             "outcomes":[
               {"value":"save","label":{"vi":"Lưu","en":"Save"},"primary":true},
               {"value":"reject","label":{"vi":"Từ chối","en":"Reject"},"ignoreValidation":true}]}
            """;

    @Test
    void newComponentsValidateAndSubmitFlat() throws Exception {
        mockMvc.perform(as(post("/api/forms/parityForm/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(PARITY_FORM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"))
                .andExpect(jsonPath("$.validations.length()").value(0));
        deployParityForm();
        // channels values are verified against the parityCustomer
        // dataObject items server-side; seed them first.
        seedParityCustomers();

        // Wizard/accordion/modal children bind flat; display + ignored +
        // unknown variables are dropped; disabled keeps its value but is not
        // required; enabledWhen=false is not required; richText sanitized.
        String body = mockMvc.perform(as(post("/api/forms/parityForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "applicant":"Olivia","flag":false,
                                  "riskScore":7,"secret":"p@ss",
                                  "tags":["a","b"],"channels":["C-1","C-2"],
                                  "accordionNote":"acc","modalNote":"modal",
                                  "ignoredNote":"must not be stored",
                                  "disabledNote":"kept",
                                  "description":"<p onclick=\\"x()\\">Hi <b>bold</b> <script>alert(1)</script><a href=\\"javascript:alert(1)\\">bad</a> <a href=\\"https://example.com\\" onclick=\\"evil()\\">good</a> <img src=x onerror=alert(1)> tail</p>",
                                  "al":"junk","act1":"junk","act2":"junk","ch1":"junk",
                                  "ch2":"junk","vp":"junk","unknownVar":"junk"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"))
                .andExpect(jsonPath("$.variables.riskScore").value(7))
                // Password values are never read back in plaintext.
                .andExpect(jsonPath("$.variables.secret")
                        .value("********"))
                .andExpect(jsonPath("$.variables.tags[0]").value("a"))
                .andExpect(jsonPath("$.variables.tags[1]").value("b"))
                .andExpect(jsonPath("$.variables.channels[0]").value("C-1"))
                .andExpect(jsonPath("$.variables.accordionNote").value("acc"))
                .andExpect(jsonPath("$.variables.modalNote").value("modal"))
                .andExpect(jsonPath("$.variables.disabledNote").value("kept"))
                .andExpect(jsonPath("$.variables.description").value(
                        "<p>Hi <b>bold</b> <a>bad</a> "
                                + "<a href=\"https://example.com\">good</a>  tail</p>"))
                .andReturn().getResponse().getContentAsString();
        JsonNode variables = objectMapper.readTree(body).get("variables");
        for (String dropped : List.of("ignoredNote", "conditionalNote", "unknownVar",
                "al", "act1", "act2", "ch1", "ch2", "vp")) {
            assertThat(variables.has(dropped)).as("variable %s dropped", dropped).isFalse();
        }
    }

    @Test
    void sliderRangeAndArrayTypesAreEnforced() throws Exception {
        deployParityForm();
        // Slider above max -> outOfRange; checkboxGroup scalar -> invalidType;
        // password number -> invalidType.
        mockMvc.perform(as(post("/api/forms/parityForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "applicant":"Olivia","flag":true,"conditionalNote":"x",
                                  "riskScore":11,"secret":123,"tags":"a",
                                  "description":"<p>x</p>"}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='outOfRange' "
                        + "&& @.variable=='riskScore')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' "
                        + "&& @.variable=='tags')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' "
                        + "&& @.variable=='secret')]").isNotEmpty());

        // enabledWhen=true makes conditionalNote required again.
        mockMvc.perform(as(post("/api/forms/parityForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "applicant":"Olivia","flag":true,
                                  "riskScore":5,"secret":"x","tags":["a"],
                                  "description":"<p>x</p>"}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' "
                        + "&& @.variable=='conditionalNote')]").isNotEmpty());
    }

    @Test
    void richTextSanitizedEvenWhenValidationIgnored() throws Exception {
        deployParityForm();
        mockMvc.perform(as(post("/api/forms/parityForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"reject","variables":{
                                  "description":"<style>body{}</style><ul><li>one</li></ul><p onmouseover=\\"x\\">a & b</p><a href='http://example.com/?a=1&b=2'>link</a>"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.description").value(
                        "<ul><li>one</li></ul><p>a &amp; b</p>"
                                + "<a href=\"http://example.com/?a=1&amp;b=2\">link</a>"));
    }

    private List<String> problemIds(String validateBody) throws Exception {
        List<String> ids = new java.util.ArrayList<>();
        objectMapper.readTree(validateBody).get("validations")
                .forEach(v -> ids.add(v.get("problemId").asString()));
        return ids;
    }

    /**
     * Several tests deploy the same key on a shared DB, so redeploying must
     * follow the optimistic-lock contract: reload the current version and
     * save with it as {@code expectedVersion} (0 when creating).
     */
    private void deployParityForm() throws Exception {
        var current = mockMvc.perform(as(get("/api/forms/parityForm"), "olivia", "default"))
                .andReturn().getResponse();
        assertThat(current.getStatus()).isIn(200, 404);
        ObjectNode definition = (ObjectNode) objectMapper.readTree(PARITY_FORM);
        definition.put("expectedVersion", current.getStatus() == 200
                ? objectMapper.readTree(current.getContentAsString())
                        .get("version").asInt()
                : 0);
        mockMvc.perform(as(post("/api/forms"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(definition)))
                .andExpect(status().isOk());
    }

    // --- 2. Definition validation problem ids --------------------------------

    @Test
    void invalidNewComponentsReportProblemIds() throws Exception {
        String body = mockMvc.perform(as(post("/api/forms/badParity/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badParity","name":"Bad","components":[
                                  {"id":"s1","type":"slider","variable":"s1","min":10,"max":10},
                                  {"id":"s2","type":"slider","variable":"s2","step":0},
                                  {"id":"w","type":"wizard","steps":[]},
                                  {"id":"a","type":"accordion"},
                                  {"id":"m","type":"modal","triggerLabel":"Open"},
                                  {"id":"act","type":"actionButton",
                                   "action":{"kind":"service","serviceKey":"svc"}},
                                  {"id":"act2","type":"actionButton",
                                   "action":{"kind":"script","script":"  "}},
                                  {"id":"ch","type":"chart","chartType":"pie",
                                   "data":[{"label":"x","value":"not-a-number"}]},
                                  {"id":"ch2","type":"chart","chartType":"bar"},
                                  {"id":"al","type":"alert","level":"bogus","text":"hi"},
                                  {"id":"t1","type":"text","variable":"t1","labelPosition":"middle"},
                                  {"id":"t2","type":"text","variable":"t2","tabIndex":-1},
                                  {"id":"t3","type":"text","variable":"t3","disabled":"yes"},
                                  {"id":"t4","type":"text","variable":"t4","tooltip":123},
                                  {"id":"t5","type":"multiSelect","variable":"t5",
                                   "datasource":{"type":"dataObject"}}],
                                 "outcomes":[{"value":"save","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andReturn().getResponse().getContentAsString();
        JsonNode validations = objectMapper.readTree(body).get("validations");
        List<String> problemIds = new java.util.ArrayList<>();
        validations.forEach(v -> problemIds.add(v.get("problemId").asString()));
        assertThat(problemIds).contains("invalidSlider", "invalidComponent",
                "invalidComponents", "invalidAction", "invalidChart",
                "invalidComponentProps", "invalidDatasource");
    }

    // --- 3. Raw string conditions ---------------------------------------------

    @Test
    void rawStringConditionBlockedAtDeployFlwStillAllowed() throws Exception {
        String rawForm = """
                {"key":"rawCondForm","name":"Raw","components":[
                  {"id":"amount","type":"number","variable":"amount"},
                  {"id":"note","type":"text","variable":"note",
                   "visibleWhen":"amount > 1000"},
                  {"id":"extra","type":"text","variable":"extra",
                   "enabledWhen":{"op":"and","conditions":["amount > 5"]}}],
                 "outcomes":[{"value":"save","primary":true,
                              "condition":"amount > 1"}]}
                """;
        String validateBody = mockMvc.perform(
                        as(post("/api/forms/rawCondForm/validate"), "olivia", "default")
                                .contentType(MediaType.APPLICATION_JSON).content(rawForm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andReturn().getResponse().getContentAsString();
        // visibleWhen + nested enabledWhen child + outcome condition.
        assertThat(problemIds(validateBody))
                .filteredOn("rawConditionNotSupported"::equals).hasSize(3);
        mockMvc.perform(as(post("/api/forms"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(rawForm))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validations[?(@.problemId=='rawConditionNotSupported')]")
                        .isNotEmpty());

        // Supported flw.* helper expressions still validate and deploy.
        mockMvc.perform(as(post("/api/forms/flwCondForm/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"flwCondForm","name":"Flw","components":[
                                  {"id":"applicant","type":"text","variable":"applicant"},
                                  {"id":"note","type":"text","variable":"note",
                                   "visibleWhen":"flw.isNotEmpty(applicant)",
                                   "enabledWhen":"flw.currentUser == 'olivia'"}],
                                 "outcomes":[{"value":"save","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));
    }

    /** Idempotent: tests share the default tenant and run in any order. */
    private void seedParityCustomers() throws Exception {
        dataObjectDefinitionService.deploy(new DataObjectDefinition(
                "parityCustomer", "Parity customer", "default", 0, null, null,
                "INTERNAL", null, Map.of(), "id", "id", List.of(), List.of()));
        userContext.set(new CurrentUserContext.Principal("olivia", "default", Set.of()));
        try {
            if (dataObjectInstanceService.listAll("parityCustomer").isEmpty()) {
                dataObjectInstanceService.create("parityCustomer",
                        objectMapper.readTree("{\"id\":\"C-1\",\"name\":\"Acme\"}"));
                dataObjectInstanceService.create("parityCustomer",
                        objectMapper.readTree("{\"id\":\"C-2\",\"name\":\"Beta\"}"));
            }
        } finally {
            userContext.clear();
        }
    }

    // --- 4. dataObject datasource ----------------------------------------------

    @Test
    void dataObjectDatasourceResolvesItems() throws Exception {
        seedParityCustomers();

        mockMvc.perform(as(get("/api/forms/datasources/data-object/parityCustomer")
                        .param("labelField", "name").param("valueField", "id"),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.value=='C-1')].label").value("Acme"))
                .andExpect(jsonPath("$.items[?(@.value=='C-2')].label").value("Beta"));

        // Default mapping: label from name, value from id.
        mockMvc.perform(as(get("/api/forms/datasources/data-object/parityCustomer"),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.value=='C-1')].label").value("Acme"));

        // Unknown definition 404; other tenant sees nothing (404, isolated).
        mockMvc.perform(as(get("/api/forms/datasources/data-object/noSuchDefinition"),
                        "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("FORM_DATASOURCE_NOT_FOUND"));
        mockMvc.perform(as(get("/api/forms/datasources/data-object/parityCustomer"),
                        "mallory", "other"))
                .andExpect(status().isNotFound());

        // Same access-forms permission as the other datasource endpoints.
        mockMvc.perform(get("/api/forms/datasources/data-object/parityCustomer")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());
    }

    // --- 5. Page cellType / exportCsv / pollingSeconds -------------------------

    @Test
    void pageValidatorAcceptsCellTypeAndOptions() throws Exception {
        mockMvc.perform(as(post("/api/pages/parityPage/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"parityPage","name":{"vi":"Trang","en":"Page"},
                                 "exportCsv":true,"pollingSeconds":30,
                                 "columns":[
                                   {"name":"status","label":"Status","cellType":"badge"},
                                   {"field":"id","label":"Id","cellType":"link",
                                    "linkTemplate":"/cases/{id}"}],
                                 "components":[
                                   {"id":"t","type":"datatable","exportCsv":false,
                                    "pollingSeconds":0,
                                    "datasource":{"type":"slaDefinitions"},
                                    "columns":[
                                      {"field":"key","label":"Key","cellType":"badge"}]}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));

        String badBody = mockMvc.perform(
                        as(post("/api/pages/badParityPage/validate"), "olivia", "default")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"key":"badParityPage","name":"Bad",
                                         "exportCsv":"yes","pollingSeconds":-5,
                                         "columns":[
                                           {"name":"a","cellType":"bogus"},
                                           {"name":"b","cellType":"link"}],
                                         "components":[
                                           {"id":"t","type":"datatable",
                                            "datasource":{"type":"slaDefinitions"}}]}
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andReturn().getResponse().getContentAsString();
        assertThat(problemIds(badBody)).filteredOn("invalidPageOption"::equals).hasSize(2);
        assertThat(problemIds(badBody)).filteredOn("invalidColumns"::equals).hasSize(2);
    }

    // --- 6. CMMN candidate claim ------------------------------------------------

    @Test
    void cmmnHumanTaskCandidateGroupClaim() throws Exception {
        cmmnRepositoryService.createDeployment()
                .addString("parityClaimCase.cmmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                                     xmlns:flowable="http://flowable.org/cmmn"
                                     targetNamespace="http://example.com/spike">
                          <case id="parityClaimCase" name="Parity claim case">
                            <casePlanModel id="plan" name="Plan">
                              <planItem id="planItemReview" definitionRef="reviewTask"/>
                              <humanTask id="reviewTask" name="Review case"
                                         flowable:candidateGroups="approvers"/>
                            </casePlanModel>
                          </case>
                        </definitions>
                        """)
                .deploy();
        String caseInstanceId = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("parityClaimCase").start().getId();
        Task task = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstanceId).singleResult();
        assertThat(task).isNotNull();
        assertThat(task.getAssignee()).isNull();

        // Non-candidate cannot claim the CMMN human task.
        mockMvc.perform(as(post("/api/work/tasks/" + task.getId() + "/claim"),
                        "requester", "default"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId").value("taskNotCandidate"));

        // Candidate-group member claims it through the same Work API.
        mockMvc.perform(asGroups(post("/api/work/tasks/" + task.getId() + "/claim"),
                        "reviewer", "default", APPROVER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("reviewer"))
                .andExpect(jsonPath("$.candidateGroups[0]").value("approvers"));

        // Another candidate now conflicts. Olivia is a seed directory
        // member of the default tenant (a non-directory caller would be
        // refused 403 by the workspace-membership gate before the claim).
        mockMvc.perform(asGroups(post("/api/work/tasks/" + task.getId() + "/claim"),
                        "olivia", "default", APPROVER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.problemId").value("taskAlreadyClaimed"));
    }

    // --- 7. Seed loanApplication vi labels ---------------------------------------

    @Test
    void loanSeedHasVietnameseLabelsEverywhere() throws Exception {
        String body = mockMvc.perform(as(get("/api/forms/loanApplication"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name.vi").value("Đơn vay"))
                .andExpect(jsonPath("$.name.en").value("Loan application"))
                .andReturn().getResponse().getContentAsString();
        JsonNode definition = objectMapper.readTree(body);
        assertLocalizedLabels(definition.get("components"));
        for (JsonNode outcome : definition.get("outcomes")) {
            assertThat(outcome.get("label").get("vi").asString())
                    .as("outcome %s vi label", outcome.get("value").asString()).isNotBlank();
            assertThat(outcome.get("label").get("en").asString()).isNotBlank();
        }
        // Placeholders localized too (applicant + collateral).
        JsonNode applicant = findComponent(definition.get("components"), "c1");
        assertThat(applicant.get("placeholder").get("vi").asString()).isEqualTo("Họ và tên");
        JsonNode collateral = findComponent(definition.get("components"), "c4");
        assertThat(collateral.get("placeholder").get("vi").asString())
                .isEqualTo("Bắt buộc với khoản vay trên 100,000");
    }

    private void assertLocalizedLabels(JsonNode components) {
        for (JsonNode component : components) {
            String id = component.get("id").asString();
            JsonNode label = component.get("label");
            if (!"c5".equals(id)) { // hidden outcome component keeps label ""
                assertThat(label).as("component %s label", id).isNotNull();
                assertThat(label.get("vi").asString()).as("component %s vi label", id).isNotBlank();
                assertThat(label.get("en").asString()).as("component %s en label", id).isNotBlank();
            }
            JsonNode nested = component.get("components");
            if (nested != null && nested.isArray()) {
                assertLocalizedLabels(nested);
            }
        }
    }

    private JsonNode findComponent(JsonNode components, String id) {
        for (JsonNode component : components) {
            if (id.equals(component.get("id").asString())) {
                return component;
            }
        }
        throw new AssertionError("component " + id + " not found");
    }
}
