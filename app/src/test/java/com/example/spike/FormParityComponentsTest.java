package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceRepository;
import com.example.spike.kernel.context.CurrentUserContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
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
 * Form parity components backend: the 12 list/viewer/layout types
 * (taskList/processList/caseList/documentGallery/pdfViewer/queryTable/
 * blankSpace/textDisplay/textList/groupOfPeople/iframe/masterDetail)
 * validate and submit (display types drop payload, groupOfPeople binds an
 * array of strings), richText nested in a repeat subform is sanitized in
 * every row including ignoreValidation outcomes, POST /api/forms/query-table
 * filters dataObject instances and process variables safely, and page data
 * supports multi-sort {@code sorts=field:asc,field2:desc} plus a full
 * CSV export at GET /api/pages/{key}/data/export.csv.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-form-files-parity-components")
class FormParityComponentsTest {

    private static final String TENANT = "parity-components-tenant";
    private static final String ACCESS_FORMS = "access-forms,access-modeling-write";

    @Autowired private WebApplicationContext context;
    @Autowired private DataObjectDefinitionService dataObjectDefinitionService;
    @Autowired private DataObjectInstanceService dataObjectInstanceService;
    @Autowired private DataObjectInstanceRepository dataObjectInstanceRepository;
    @Autowired private CurrentUserContext userContext;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        deployForm(PARITY_FORM);
        deployForm(SUBFORM_RICH_TEXT_FORM);
    }

    @AfterEach
    void clearContext() {
        userContext.clear();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder) {
        return asTenant(builder, TENANT);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B asTenant(B builder,
                                                                            String tenant) {
        return builder.header("X-User", "olivia").header("X-Tenant", tenant)
                .header("X-Groups", ACCESS_FORMS);
    }

    /**
     * Setup redeploys the same keys before every test on a shared DB, so it
     * must follow the optimistic-lock contract: reload the current version
     * and save with it as {@code expectedVersion} (0 when creating).
     */
    private void deployForm(String form) throws Exception {
        deployForm(form, TENANT);
    }

    private void deployForm(String form, String tenant) throws Exception {
        ObjectNode definition = (ObjectNode) objectMapper.readTree(form);
        definition.put("expectedVersion", currentVersion(
                "/api/forms/" + definition.get("key").asString(), tenant));
        mockMvc.perform(asTenant(post("/api/forms"), tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(definition)))
                .andExpect(status().isOk());
    }

    private int currentVersion(String path) throws Exception {
        return currentVersion(path, TENANT);
    }

    private int currentVersion(String path, String tenant) throws Exception {
        var response = mockMvc.perform(asTenant(get(path), tenant))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isIn(200, 404);
        return response.getStatus() == 200
                ? objectMapper.readTree(response.getContentAsString())
                        .get("version").asInt()
                : 0;
    }

    // --- 1. The 12 new component types ----------------------------------------

    private static final String PARITY_FORM = """
            {"key":"parityComponentsForm","name":{"vi":"Form parity","en":"Parity form"},
             "components":[
              {"id":"tasks","type":"taskList","label":"My tasks","mineOnly":true,"maxRows":10,
               "columns":[{"name":"name","label":{"vi":"Tên","en":"Name"},"sortable":true,
                           "cellType":"link","linkTemplate":"/tasks/{id}"},
                          {"name":"dueDate","label":"Due","sortable":true,"cellType":"date"}]},
              {"id":"procs","type":"processList","maxRows":5,
               "columns":[{"name":"name","label":"Process"}]},
              {"id":"cases","type":"caseList","definitionKey":"loanCaseSample",
               "columns":[{"name":"name","label":"Case"}]},
              {"id":"gallery","type":"documentGallery","fileIds":["file-1","file-2"],"height":240},
              {"id":"pdf","type":"pdfViewer","fileIds":["file-3"],"height":600},
              {"id":"qt","type":"queryTable","maxRows":20,
               "columns":[{"name":"name","label":"Name","sortable":true},
                          {"name":"amount","label":"Amount","sortable":true,"cellType":"number"}],
               "query":{"source":"dataObject","definitionKey":"qtCustomer",
                        "filters":[{"field":"status","operator":"eq","value":"ACTIVE"},
                                   {"field":"amount","operator":"gte","value":100},
                                   {"field":"note","operator":"notEmpty"}]}},
              {"id":"spacer","type":"blankSpace","height":24},
              {"id":"intro","type":"textDisplay","text":{"vi":"Xin chào","en":"Hello"}},
              {"id":"bullets","type":"textList",
               "items":["First",{"vi":"Thứ hai","en":"Second"},{"label":"Third"}]},
              {"id":"approvers","type":"groupOfPeople","variable":"approvers","required":true,
               "label":{"vi":"Người duyệt","en":"Approvers"}},
              {"id":"frame","type":"iframe","src":"/embed/report","height":400},
              {"id":"frame2","type":"iframe","src":"https://example.com/embed","height":300},
              {"id":"md","type":"masterDetail","maxRows":10,
               "columns":[{"name":"name","label":"Name"}],
               "datasource":{"type":"dataObject","definitionKey":"qtCustomer"},
               "detailComponents":[
                 {"id":"mdText","type":"textDisplay","text":"Detail"},
                 {"id":"mdNote","type":"text","variable":"detailNote","label":"Note"}]}],
             "outcomes":[{"value":"save","label":"Save","primary":true},
                         {"value":"reject","label":"Reject","ignoreValidation":true}]}
            """;

    @Test
    void twelveNewTypesValidateAndSubmitDisplayDropsPayload() throws Exception {
        // groupOfPeople binds group ids and picker existence is verified
        // server-side; the seed groups (approvers/managers) live in the
        // default tenant, so deploy + submit there.
        deployForm(PARITY_FORM, "default");
        mockMvc.perform(asTenant(post("/api/forms/parityComponentsForm/validate"),
                        "default")
                        .contentType(MediaType.APPLICATION_JSON).content(PARITY_FORM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"))
                .andExpect(jsonPath("$.validations.length()").value(0));

        String body = mockMvc.perform(asTenant(
                        post("/api/forms/parityComponentsForm/submit"), "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "approvers":["approvers","managers"],
                                  "tasks":"junk","procs":"junk","cases":"junk",
                                  "gallery":"junk","pdf":"junk","qt":"junk",
                                  "spacer":"junk","intro":"junk","bullets":"junk",
                                  "frame":"junk","frame2":"junk","md":"junk",
                                  "detailNote":"must not be stored"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.approvers[0]").value("approvers"))
                .andExpect(jsonPath("$.variables.approvers[1]").value("managers"))
                .andReturn().getResponse().getContentAsString();
        JsonNode variables = objectMapper.readTree(body).get("variables");
        assertThat(variables.size()).isEqualTo(1);
    }

    @Test
    void groupOfPeopleRequiresArrayOfStrings() throws Exception {
        // Scalar instead of an array.
        mockMvc.perform(as(post("/api/forms/parityComponentsForm/submit"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{\"approvers\":\"olivia\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' "
                        + "&& @.variable=='approvers')]").isNotEmpty());
        // Non-string element.
        mockMvc.perform(as(post("/api/forms/parityComponentsForm/submit"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{\"approvers\":[123]}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' "
                        + "&& @.variable=='approvers')]").isNotEmpty());
        // Required: missing approvers.
        mockMvc.perform(as(post("/api/forms/parityComponentsForm/submit"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' "
                        + "&& @.variable=='approvers')]").isNotEmpty());
    }

    @Test
    void invalidNewComponentsReportProblemIds() throws Exception {
        String body = mockMvc.perform(as(post("/api/forms/badParityComponents/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badParityComponents","name":"Bad","components":[
                                  {"id":"f1","type":"iframe","src":"javascript:alert(1)"},
                                  {"id":"f2","type":"iframe","src":"//evil.example.com/x"},
                                  {"id":"f3","type":"iframe","src":"data:text/html,hi"},
                                  {"id":"f4","type":"iframe"},
                                  {"id":"q1","type":"queryTable",
                                   "query":{"source":"sql","filters":[]}},
                                  {"id":"q2","type":"queryTable",
                                   "query":{"source":"dataObject",
                                            "filters":[{"field":"name;drop","operator":"like",
                                                        "value":"x"},
                                                       {"field":"amount","operator":"gt"}]}},
                                  {"id":"q3","type":"queryTable"},
                                  {"id":"t1","type":"taskList","mineOnly":"yes","maxRows":0,
                                   "columns":[{"name":"1bad","label":"X"},
                                              {"name":"name","sortable":"yes"},
                                              {"name":"name"}]},
                                  {"id":"b1","type":"blankSpace","height":-5},
                                  {"id":"g1","type":"documentGallery","fileIds":[123]},
                                  {"id":"l1","type":"textList","items":[123]},
                                  {"id":"p1","type":"groupOfPeople","label":"No variable"}],
                                 "outcomes":[{"value":"save","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andReturn().getResponse().getContentAsString();
        List<String> problemIds = new ArrayList<>();
        objectMapper.readTree(body).get("validations")
                .forEach(v -> problemIds.add(v.get("problemId").asString()));
        // 4 bad iframes; bad source + missing definitionKey + bad field +
        // bad operator + missing value + queryTable without query;
        // bad/duplicate columns; missing groupOfPeople variable.
        assertThat(problemIds.stream().filter("invalidIframe"::equals).count()).isEqualTo(4);
        assertThat(problemIds.stream().filter("invalidQuery"::equals).count())
                .isGreaterThanOrEqualTo(5);
        assertThat(problemIds).contains("invalidColumns", "invalidComponent",
                "missingComponentVariable");
    }

    // --- 2. richText nested in a subform ---------------------------------------

    private static final String SUBFORM_RICH_TEXT_FORM = """
            {"key":"subformRichTextForm","name":"Subform rich text","components":[
              {"id":"lines","type":"subform","variable":"lines","repeat":true,"required":true,
               "components":[
                 {"id":"note","type":"richText","variable":"note","required":true},
                 {"id":"qty","type":"number","variable":"qty"}]}],
             "outcomes":[{"value":"save","label":"Save","primary":true},
                         {"value":"reject","label":"Reject","ignoreValidation":true}]}
            """;

    @Test
    void richTextInSubformSanitizedEveryRowAndWhenValidationIgnored() throws Exception {
        String dirtyRows = """
                {"variables":{"lines":[
                  {"note":"<p onclick=\\"x()\\">Hi <script>alert(1)</script><b>bold</b></p>","qty":1},
                  {"note":"<a href=\\"javascript:alert(1)\\">bad</a>","qty":2},
                  {"note":"plain & simple","qty":3}]}}
                """;
        mockMvc.perform(as(post("/api/forms/subformRichTextForm/submit"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\"," + dirtyRows.substring(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.lines[0].note").value("<p>Hi <b>bold</b></p>"))
                .andExpect(jsonPath("$.variables.lines[1].note").value("<a>bad</a>"))
                .andExpect(jsonPath("$.variables.lines[2].note").value("plain &amp; simple"));

        // ignoreValidation skips required/type checks but still sanitizes
        // every subform row.
        mockMvc.perform(as(post("/api/forms/subformRichTextForm/submit"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"reject\"," + dirtyRows.substring(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.lines[0].note").value("<p>Hi <b>bold</b></p>"))
                .andExpect(jsonPath("$.variables.lines[1].note").value("<a>bad</a>"))
                .andExpect(jsonPath("$.variables.lines[2].note").value("plain &amp; simple"));
    }

    // --- 3. Query table ---------------------------------------------------------

    private void deployQtCustomers() throws Exception {
        dataObjectDefinitionService.deploy(new DataObjectDefinition(
                "qtCustomer", "QT customer", TENANT, 0, null, null,
                "INTERNAL", null, Map.of(), "id", "id", List.of(), List.of()));
        userContext.set(new CurrentUserContext.Principal("olivia", TENANT, Set.of()));
        try {
            // Idempotent-ish: only seed when empty (tests share the tenant).
            if (dataObjectInstanceService.listAll("qtCustomer").isEmpty()) {
                createQt("{\"id\":\"C-1\",\"name\":\"Acme\",\"status\":\"ACTIVE\",\"amount\":150}");
                createQt("{\"id\":\"C-2\",\"name\":\"Beta\",\"status\":\"ACTIVE\",\"amount\":80}");
                createQt("{\"id\":\"C-3\",\"name\":\"acme west\",\"status\":\"CLOSED\",\"amount\":300}");
                createQt("{\"id\":\"C-4\",\"name\":\"Delta\",\"status\":\"ACTIVE\",\"amount\":250,"
                        + "\"customer\":{\"name\":\"Nested Co\"}}");
                createQt("{\"id\":\"C-5\",\"name\":\"Echo\",\"status\":\"ACTIVE\"}");
            }
        } finally {
            userContext.clear();
        }
    }

    private void createQt(String json) throws Exception {
        dataObjectInstanceService.create("qtCustomer", objectMapper.readTree(json));
    }

    private JsonNode queryTable(String body) throws Exception {
        String response = mockMvc.perform(as(post("/api/forms/query-table"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private List<String> itemIds(JsonNode data) {
        List<String> ids = new ArrayList<>();
        data.get("items").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    @Test
    void queryTableDataObjectFiltersSortsAndPages() throws Exception {
        deployQtCustomers();

        // eq + gt: ACTIVE with amount > 100 -> C-1, C-4; amount desc.
        JsonNode filtered = queryTable("""
                {"source":"dataObject","definitionKey":"qtCustomer",
                 "filters":[{"field":"status","operator":"eq","value":"ACTIVE"},
                            {"field":"amount","operator":"gt","value":100}],
                 "sorts":["amount:desc"],"page":1,"perPage":10}
                """);
        assertThat(filtered.get("total").asInt()).isEqualTo(2);
        assertThat(itemIds(filtered)).containsExactly("C-4", "C-1");

        // contains is case-insensitive; pagination keeps the full total.
        JsonNode contains = queryTable("""
                {"source":"dataObject","definitionKey":"qtCustomer",
                 "filters":[{"field":"name","operator":"contains","value":"ACME"}],
                 "sorts":[{"field":"amount","direction":"asc"}],"page":2,"perPage":1}
                """);
        assertThat(contains.get("total").asInt()).isEqualTo(2);
        assertThat(itemIds(contains)).containsExactly("C-3");

        // empty/notEmpty + dotted field.
        JsonNode emptyAmount = queryTable("""
                {"source":"dataObject","definitionKey":"qtCustomer",
                 "filters":[{"field":"amount","operator":"empty"}]}
                """);
        assertThat(itemIds(emptyAmount)).containsExactly("C-5");
        JsonNode nested = queryTable("""
                {"source":"dataObject","definitionKey":"qtCustomer",
                 "filters":[{"field":"customer.name","operator":"eq","value":"Nested Co"}]}
                """);
        assertThat(itemIds(nested)).containsExactly("C-4");

        // ne includes rows missing the field; string sorts form works too.
        JsonNode ne = queryTable("""
                {"source":"dataObject","definitionKey":"qtCustomer",
                 "filters":[{"field":"status","operator":"ne","value":"ACTIVE"}],
                 "sorts":"name:asc"}
                """);
        assertThat(itemIds(ne)).containsExactly("C-3");
    }

    @Test
    void queryTableRejectsUnsafeRequestsAndIsolatesTenant() throws Exception {
        deployQtCustomers();

        // Bad operator / field / source / missing definitionKey -> 400.
        for (String bad : List.of(
                "{\"source\":\"dataObject\",\"definitionKey\":\"qtCustomer\","
                        + "\"filters\":[{\"field\":\"name\",\"operator\":\"like\",\"value\":\"x\"}]}",
                "{\"source\":\"dataObject\",\"definitionKey\":\"qtCustomer\","
                        + "\"filters\":[{\"field\":\"name;DROP TABLE\",\"operator\":\"eq\","
                        + "\"value\":\"x\"}]}",
                "{\"source\":\"sql\",\"definitionKey\":\"qtCustomer\"}",
                "{\"source\":\"dataObject\"}",
                "{\"source\":\"dataObject\",\"definitionKey\":\"qtCustomer\",\"perPage\":\"many\"}")) {
            mockMvc.perform(as(post("/api/forms/query-table"))
                            .contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("FORM_QUERY_INVALID"))
                    .andExpect(jsonPath("$.problemId").value("invalidQuery"));
        }

        // Other tenant: the definition is not visible there.
        mockMvc.perform(asTenant(post("/api/forms/query-table"), "other-tenant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"dataObject\",\"definitionKey\":\"qtCustomer\"}"))
                .andExpect(status().isNotFound());

        // access-forms permission required, like the other form endpoints.
        mockMvc.perform(post("/api/forms/query-table")
                        .header("X-User", "mallory").header("X-Tenant", TENANT)
                        .header("X-Groups", "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"dataObject\",\"definitionKey\":\"qtCustomer\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void queryTablePerPageClampedTo200() throws Exception {
        dataObjectDefinitionService.deploy(new DataObjectDefinition(
                "qtBulk", "QT bulk", TENANT, 0, null, null,
                "INTERNAL", null, Map.of(), "id", "id", List.of(), List.of()));
        if (dataObjectInstanceRepository
                .findByTenantIdAndDefinitionKeyOrderByIdAsc(TENANT, "qtBulk").isEmpty()) {
            List<DataObjectInstanceEntity> entities = new ArrayList<>();
            for (int i = 1; i <= 205; i++) {
                entities.add(new DataObjectInstanceEntity(TENANT, "qtBulk", "B-" + i, null,
                        "{\"id\":\"B-" + i + "\",\"amount\":" + i + "}", "olivia"));
            }
            dataObjectInstanceRepository.saveAll(entities);
        }
        JsonNode data = queryTable("""
                {"source":"dataObject","definitionKey":"qtBulk","page":1,"perPage":500}
                """);
        assertThat(data.get("total").asInt()).isEqualTo(205);
        assertThat(data.get("items").size()).isEqualTo(200);
    }

    @Test
    void queryTableProcessVariablesFiltersByVariablesAndTenant() throws Exception {
        repositoryService.createDeployment().addString("query-table-process.bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="queryTableProcess" name="Query table process" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """).deploy();
        String marker = "qt-marker-" + System.nanoTime();
        String visible = runtimeService.startProcessInstanceByKey("queryTableProcess",
                Map.of("qtMarker", marker, "amount", 500, "applicant", "Olivia")).getId();
        // Same marker but a tenantId variable of another tenant: excluded
        // for the default tenant even though the engine tenant is blank.
        String hidden = runtimeService.startProcessInstanceByKey("queryTableProcess",
                Map.of("qtMarker", marker, "amount", 900, "tenantId", "other-tenant")).getId();
        try {
            String response = mockMvc.perform(asTenant(post("/api/forms/query-table"), "default")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"source\":\"processVariables\","
                                    + "\"definitionKey\":\"queryTableProcess\","
                                    + "\"filters\":[{\"field\":\"qtMarker\",\"operator\":\"eq\","
                                    + "\"value\":\"" + marker + "\"},"
                                    + "{\"field\":\"amount\",\"operator\":\"gte\",\"value\":100}]}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode data = objectMapper.readTree(response);
            assertThat(data.get("total").asInt()).isEqualTo(1);
            assertThat(data.get("items").get(0).get("id").asString()).isEqualTo(visible);
            assertThat(data.get("items").get(0).get("applicant").asString()).isEqualTo("Olivia");
            assertThat(data.get("items").get(0).get("processDefinitionKey").asString())
                    .isEqualTo("queryTableProcess");

            // A non-default tenant sees neither instance (engine tenant blank
            // reads as default).
            String otherResponse = mockMvc.perform(
                            asTenant(post("/api/forms/query-table"), "other-tenant")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"source\":\"processVariables\","
                                            + "\"definitionKey\":\"queryTableProcess\","
                                            + "\"filters\":[{\"field\":\"qtMarker\","
                                            + "\"operator\":\"eq\",\"value\":\"" + marker + "\"}]}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(objectMapper.readTree(otherResponse).get("total").asInt()).isZero();
        } finally {
            runtimeService.deleteProcessInstance(visible, "test cleanup");
            runtimeService.deleteProcessInstance(hidden, "test cleanup");
        }
    }

    // --- 4. Page multi-sort + CSV export ----------------------------------------

    private void deployExportPage() throws Exception {
        StringBuilder options = new StringBuilder();
        for (int i = 1; i <= 30; i++) {
            if (i > 1) {
                options.append(',');
            }
            String name = i == 7 ? "Export, \\\"quoted\\\" 7"
                    : i % 10 == 0 ? "Alpha " + i : "Row " + i;
            options.append(String.format(
                    "{\"id\":%d,\"name\":\"%s\",\"grp\":%d,\"amount\":%d}",
                    i, name, i % 3, i * 10));
        }
        ObjectNode page = (ObjectNode) objectMapper.readTree(
                "{\"key\":\"exportPage\",\"name\":\"Export\","
                                + "\"components\":[{\"id\":\"t\",\"type\":\"datatable\","
                                + "\"datasource\":{\"type\":\"static\",\"options\":["
                                + options + "]},"
                                + "\"columns\":[{\"field\":\"id\","
                                + "\"label\":{\"vi\":\"Mã\",\"en\":\"Id\"}},"
                                + "{\"field\":\"name\",\"label\":\"Name\"},"
                                + "{\"field\":\"grp\",\"label\":\"Group\"},"
                                + "{\"field\":\"amount\",\"label\":\"Amount\"}]}]}");
        page.put("expectedVersion", currentVersion("/api/pages/exportPage"));
        mockMvc.perform(as(post("/api/pages")).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(page)))
                .andExpect(status().isOk());
    }

    @Test
    void pageDataMultiSortWinsOverOrderBy() throws Exception {
        deployExportPage();
        // grp asc then amount desc; orderBy amount asc must be ignored.
        // grp 0 rows are 3,6,...,30 -> amount desc starts 30,27,24,21,18.
        String body = mockMvc.perform(as(get("/api/pages/exportPage/data"))
                        .param("sorts", "grp:asc,amount:desc")
                        .param("orderBy", "amount").param("orderDir", "asc")
                        .param("perPage", "5"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(body);
        assertThat(data.get("total").asInt()).isEqualTo(30);
        List<Integer> ids = new ArrayList<>();
        data.get("items").forEach(item -> ids.add(item.get("id").asInt()));
        assertThat(ids).containsExactly(30, 27, 24, 21, 18);
    }

    @Test
    void pageExportCsvReturnsAllFilteredRowsEscaped() throws Exception {
        deployExportPage();

        // No pagination: all 30 rows (more than one default page of 20),
        // amount desc via multi-sort, RFC 4180 escaping, vi header label.
        byte[] bytes = mockMvc.perform(as(get("/api/pages/exportPage/data/export.csv"))
                        .param("sorts", "amount:desc"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        org.hamcrest.Matchers.containsString("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString(
                                "attachment; filename=\"exportPage-export.csv\"")))
                .andReturn().getResponse().getContentAsByteArray();
        String csv = new String(bytes, StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFFMã,Name,Group,Amount\r\n");
        String[] lines = csv.split("\r\n");
        // Header + 30 rows (trailing CRLF leaves no extra split part).
        assertThat(lines).hasSize(31);
        assertThat(lines[1]).isEqualTo("30,Alpha 30,0,300");
        assertThat(lines[30]).isEqualTo("1,Row 1,1,10");
        assertThat(csv).contains("7,\"Export, \"\"quoted\"\" 7\",1,70");

        // Keyword filter applies to the export too.
        byte[] filteredBytes = mockMvc.perform(as(get("/api/pages/exportPage/data/export.csv"))
                        .param("keyword", "Alpha").param("sorts", "id:asc"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        String[] filteredLines = new String(filteredBytes, StandardCharsets.UTF_8)
                .split("\r\n");
        assertThat(filteredLines).hasSize(4);
        assertThat(filteredLines[1]).isEqualTo("10,Alpha 10,1,100");
        assertThat(filteredLines[3]).isEqualTo("30,Alpha 30,0,300");
    }
}
