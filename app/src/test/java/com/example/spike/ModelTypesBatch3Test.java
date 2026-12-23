package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Model types đợt 3 (user/businessApi/test): authoring
 * CRUD/versioned/409/tenant-404/Design gate, user resolve,
 * businessApi invoke (start/get/search/executeAction, route +
 * responseStatus), test run over real DMN/CMMN/form with
 * passed/failed/skipped and instance cleanup, app-package order.
 */
// Governance fail-closed fixture: explicit designer-group legacy
// owner opt-in + isolated DB (shipped default is group:admin).
@SpringBootTest(properties = {"spike.form.files.directory=target/test-content-files",
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:govfix-modeltypes3;DB_CLOSE_DELAY=-1"})
class ModelTypesBatch3Test {

    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String READER = "access-forms,access-design";
    private static final String WORK = "access-forms";

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "mt3-" + System.nanoTime();
    private final String otherTenant = "mt3-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return as(builder, "olivia", groups, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId) {
        return builder.header("X-User", user).header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private JsonNode performOk(
            AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        MvcResult result = mvc.perform(builder).andReturn();
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return json(result);
    }

    private JsonNode putJson(String path, String groups, String body)
            throws Exception {
        return performOk(as(put(path), groups)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode postJson(String path, String groups, String body)
            throws Exception {
        return performOk(as(post(path), groups)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void saveDefinition(String type, String key, String content,
                                String xml) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree(content));
        body.put("xml", xml);
        performOk(as(post("/api/modeling/definitions"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private void seedLoanModels() throws Exception {
        // Editor content must match the XML (§7.1/§7.3): empty
        // content with plan items in the XML blocks deploy.
        saveDefinition("cmmn", "loanCase",
                ModelingSeedDefinitions.CMMN_CONTENT,
                ModelingSeedDefinitions.CMMN_XML);
        saveDefinition("bpmn", "loanApproval",
                ModelingSeedDefinitions.BPMN_CONTENT,
                ModelingSeedDefinitions.BPMN_XML);
        saveDefinition("dmn", "loanDecision",
                ModelingSeedDefinitions.DMN_CONTENT,
                ModelingSeedDefinitions.DMN_XML);
        // Deploy is deliberate and separate from CMMN start:
        // businessApi startInstance/executeAction and the CMMN test
        // runner start loanCase, so deploy it first (its form/SLA
        // seed references resolve per-tenant at deploy).
        postJson("/api/modeling/definitions/cmmn/loanCase/deploy",
                DESIGNER, "{}");
    }

    @Test
    void userModelResolveGateTenantAndDelete409() throws Exception {
        JsonNode v1 = putJson("/api/platform-api/user-models/loanUser",
                DESIGNER, """
                {"name":"Loan User","initialState":"active",
                 "initialUserType":"external","icon":"user",
                 "memberGroups":["loanOfficers"],
                 "lookupGroups":["flowableUser"],
                 "allowedFeatures":["tasks","documents"],
                 "forms":[{"action":"view","form":{"key":"loanForm"}}],
                 "actionPermissions":[{"action":"create",
                   "permissions":["loanOfficers"]}],
                 "actionHandlers":[{"action":"create","key":"loanCase",
                   "type":"case"}],
                 "initialValues":[{"variable":"locale","value":"vi"}],
                 "restAccessibleVariables":[{"name":"all",
                   "values":["locale"]}],
                 "customField":{"keep":true}}
                """);
        assertThat(v1.path("version").asInt()).isEqualTo(1);
        assertThat(v1.path("content").path("customField").path("keep")
                .asBoolean()).isTrue();

        // Invalid user type + credential guard.
        mvc.perform(as(put("/api/platform-api/user-models/badUser"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"initialUserType\":\"alien\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(put("/api/platform-api/user-models/badUser"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"plain\"}"))
                .andExpect(status().isBadRequest());

        // Design gate: reader cannot write, work cannot read.
        mvc.perform(as(put("/api/platform-api/user-models/loanUser"),
                        READER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/platform-api/user-models/loanUser"),
                        WORK))
                .andExpect(status().isForbidden());
        // Tenant isolation.
        mvc.perform(as(get("/api/platform-api/user-models/loanUser"),
                        "olivia", DESIGNER, otherTenant))
                .andExpect(status().isNotFound());

        JsonNode resolved = postJson(
                "/api/platform-api/user-models/loanUser/resolve", WORK,
                "{\"userId\":\"olivia\",\"action\":\"create\"}");
        assertThat(resolved.path("state").asText()).isEqualTo("active");
        assertThat(resolved.path("userType").asText())
                .isEqualTo("external");
        assertThat(resolved.path("groups").toString())
                .contains("loanOfficers");
        assertThat(resolved.path("actionAllowed").asBoolean()).isTrue();
        assertThat(resolved.path("actionHandler").path("key").asText())
                .isEqualTo("loanCase");
        assertThat(resolved.path("initialValues").path("locale")
                .asText()).isEqualTo("vi");

        // Referenced by a test model content -> delete 409.
        putJson("/api/platform-api/test-models/userRefTest", DESIGNER,
                """
                {"name":"Ref","targetType":"dmn",
                 "targetKey":"loanDecision","userModelKey":"loanUser",
                 "tests":[{"key":"t1","variables":{},
                   "assertions":[]}]}
                """);
        mvc.perform(as(delete("/api/platform-api/user-models/loanUser"),
                        DESIGNER))
                .andExpect(status().isConflict());
        mvc.perform(as(delete(
                        "/api/platform-api/test-models/userRefTest"),
                        DESIGNER))
                .andExpect(status().isNoContent());
        mvc.perform(as(delete("/api/platform-api/user-models/loanUser"),
                        DESIGNER))
                .andExpect(status().isNoContent());
    }

    @Test
    void businessApiInvokeStartGetSearchActionAndValidation()
            throws Exception {
        seedLoanModels();
        // Seed action for executeAction.
        putJson("/api/platform-api/action-models/createLoanCaseAction",
                DESIGNER, """
                {"name":"Create Loan Case",
                 "botKey":"cmmn-start-case-instance-bot",
                 "signalName":"loanCase","global":true,
                 "channels":["menu"],"ignoreConfirmationMessage":true}
                """);
        JsonNode api = putJson(
                "/api/platform-api/business-api-models/loanApi",
                DESIGNER, """
                {"name":"Loan API","endpoints":[
                 {"key":"createLoan","path":"/loans","method":"POST",
                  "responseStatus":201,
                  "inputParameters":[
                   {"name":"customerName","displayName":"Customer",
                    "type":"string","source":"body","required":true,
                    "target":{"type":"variable",
                              "value":"customerName"}},
                   {"name":"amount","displayName":"Amount",
                    "type":"long","source":"body","required":false,
                    "target":{"type":"variable","value":"amount"}}],
                  "outputParameters":[
                   {"name":"customerName","displayName":"Customer",
                    "type":"string",
                    "source":{"type":"variable",
                              "value":"customerName"}}],
                  "operation":{"type":"startInstance",
                    "targetScopeKey":"loanCase",
                    "targetScopeType":"cmmn"}},
                 {"key":"getLoan","path":"/loans/{id}","method":"GET",
                  "responseStatus":200,
                  "inputParameters":[
                   {"name":"id","displayName":"Id","type":"string",
                    "source":"path","required":true,
                    "target":{"type":"correlation",
                              "value":"instanceId"}}],
                  "outputParameters":[
                   {"name":"customerName","displayName":"Customer",
                    "type":"string",
                    "source":{"type":"variable",
                              "value":"customerName"}}],
                  "operation":{"type":"getInstance",
                    "targetScopeKey":"loanCase",
                    "targetScopeType":"cmmn"}},
                 {"key":"searchLoans","path":"/loans/search",
                  "method":"GET","responseStatus":200,
                  "inputParameters":[
                   {"name":"start","displayName":"Start",
                    "type":"long","source":"query","required":false,
                    "target":{"type":"paging","value":"start"}},
                   {"name":"size","displayName":"Size","type":"long",
                    "source":"query","required":false,
                    "target":{"type":"paging","value":"size"}},
                   {"name":"sortProperty","displayName":"Sort",
                    "type":"string","source":"query","required":false,
                    "target":{"type":"sorting","value":"property"}},
                   {"name":"sortOrder","displayName":"Order",
                    "type":"string","source":"query","required":false,
                    "target":{"type":"sorting","value":"order"}}],
                  "outputParameters":[
                   {"name":"customerName","displayName":"Customer",
                    "type":"string",
                    "source":{"type":"variable",
                              "value":"customerName"}}],
                  "operation":{"type":"search",
                    "targetScopeKey":"loanCase",
                    "targetScopeType":"cmmn"}},
                 {"key":"createViaAction","path":"/loans/action",
                  "method":"POST","responseStatus":200,
                  "inputParameters":[
                   {"name":"customerName","displayName":"Customer",
                    "type":"string","source":"body","required":true,
                    "target":{"type":"variable",
                              "value":"customerName"}}],
                  "operation":{"type":"executeAction",
                    "targetScopeKey":"createLoanCaseAction",
                    "targetScopeType":"action"}}]}
                """);
        assertThat(api.path("version").asInt()).isEqualTo(1);

        // Observed validation problem ids.
        MvcResult invalid = mvc.perform(as(put(
                        "/api/platform-api/business-api-models/badApi"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"endpoints":[{"key":"e1",
                                  "path":"/x","method":"GET",
                                  "operation":{"type":"nope"}}]}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();
        assertThat(json(invalid).path("errorCode").asText())
                .isEqualTo("invalidOperationType");

        // Invoke by route: responseStatus 201 + real case started.
        MvcResult created = mvc.perform(as(post(
                        "/api/business-api/loanApi/loans"), WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerName\":\"An\","
                                + "\"amount\":5000}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode createdBody = json(created);
        String instanceId = createdBody.path("instanceId").asText();
        assertThat(instanceId).isNotBlank();
        assertThat(createdBody.path("customerName").asText())
                .isEqualTo("An");

        // Missing required input -> 400.
        mvc.perform(as(post("/api/business-api/loanApi/loans"), WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        // Get by correlation + search paging.
        JsonNode got = performOk(as(get(
                "/api/business-api/loanApi/loans/" + instanceId),
                WORK));
        assertThat(got.path("customerName").asText()).isEqualTo("An");
        JsonNode search = performOk(as(get(
                "/api/business-api/loanApi/loans/search"
                        + "?start=0&size=10&sortProperty=id"
                        + "&sortOrder=asc"), WORK));
        assertThat(search.path("total").asInt())
                .isGreaterThanOrEqualTo(1);
        assertThat(search.path("data").toString()).contains("An");

        // Execute action endpoint starts another case.
        JsonNode actionResult = postJson(
                "/api/platform-api/business-api-models/loanApi"
                        + "/invoke/createViaAction", WORK,
                "{\"customerName\":\"Binh\"}");
        assertThat(actionResult.path("executed").asBoolean()).isTrue();
        assertThat(actionResult.path("caseInstanceId").asText())
                .isNotBlank();

        // Tenant isolation on invoke.
        mvc.perform(as(post("/api/business-api/loanApi/loans"),
                        "olivia", WORK, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerName\":\"X\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void testModelRunDmnCmmnFormPassedFailedSkipped()
            throws Exception {
        seedLoanModels();
        putJson("/api/platform-api/test-models/loanTests", DESIGNER,
                """
                {"name":"Loan Tests","targetType":"dmn",
                 "targetKey":"loanDecision","tests":[
                  {"key":"approve","name":"Approve",
                   "variables":{"salary":2000,"riskTier":"LOW"},
                   "assertions":[{"output":"decision",
                     "operator":"equals","expected":"APPROVE"}]},
                  {"key":"wrong","name":"Wrong",
                   "variables":{"salary":2000,"riskTier":"LOW"},
                   "assertions":[{"output":"decision",
                     "operator":"equals","expected":"REJECT"}]},
                  {"key":"later","name":"Later","skip":true,
                   "variables":{},"assertions":[]}]}
                """);
        JsonNode run = postJson(
                "/api/platform-api/test-models/loanTests/run", DESIGNER,
                "{}");
        assertThat(run.path("passed").asInt()).isEqualTo(1);
        assertThat(run.path("failed").asInt()).isEqualTo(1);
        assertThat(run.path("skipped").asInt()).isEqualTo(1);
        assertThat(run.path("tests").get(1).path("assertions").get(0)
                .path("actual").asText()).isEqualTo("APPROVE");

        // CMMN test: real case, assert variable + state, cleanup.
        putJson("/api/platform-api/test-models/caseTests", DESIGNER,
                """
                {"name":"Case Tests","targetType":"cmmn",
                 "targetKey":"loanCase","tests":[
                  {"key":"starts","name":"Starts",
                   "variables":{"customerName":"An","amount":100},
                   "steps":[{"activityId":"loanCasePlan",
                     "actions":[{"type":"assertVariable",
                       "variable":"customerName",
                       "operator":"equals","expected":"An"}]}],
                   "assertions":[{"state":"active",
                     "operator":"equals","expected":"active"}]}]}
                """);
        JsonNode caseRun = postJson(
                "/api/platform-api/test-models/caseTests/run", DESIGNER,
                "{}");
        assertThat(caseRun.path("status").asText())
                .isEqualTo("passed");

        // Form test: real submission validator.
        putJson("/api/forms/loanTestForm", DESIGNER, """
                {"key":"loanTestForm",
                 "name":{"vi":"Loan","en":"Loan"},
                 "components":[{"id":"customerName","type":"text",
                   "variable":"customerName",
                   "label":{"vi":"Tên","en":"Name"},
                   "required":true}],
                 "outcomes":[{"value":"submit",
                   "label":{"vi":"Gửi","en":"Submit"},
                   "primary":true}]}
                """);
        putJson("/api/platform-api/test-models/formTests", DESIGNER,
                """
                {"name":"Form Tests","targetType":"form",
                 "targetKey":"loanTestForm","tests":[
                  {"key":"valid","name":"Valid","outcome":"submit",
                   "variables":{"customerName":"An"},
                   "assertions":[{"variable":"problems",
                     "operator":"equals","expected":0}]},
                  {"key":"missing","name":"Missing",
                   "outcome":"submit","variables":{},
                   "assertions":[{"variable":"problems",
                     "operator":"greaterThan","expected":0}]}]}
                """);
        JsonNode formRun = postJson(
                "/api/platform-api/test-models/formTests/run", DESIGNER,
                "{}");
        assertThat(formRun.path("passed").asInt()).isEqualTo(2);

        // Run requires Design write.
        mvc.perform(as(post(
                        "/api/platform-api/test-models/loanTests/run"),
                        WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void seedsAndAppPackageOrder() throws Exception {
        JsonNode users = performOk(as(get(
                "/api/platform-api/user-models"), DESIGNER));
        assertThat(users.path("items").toString())
                .contains("defaultUser");
        JsonNode apis = performOk(as(get(
                "/api/platform-api/business-api-models"), DESIGNER));
        assertThat(apis.path("items").toString())
                .contains("loanBusinessApi");
        JsonNode tests = performOk(as(get(
                "/api/platform-api/test-models"), DESIGNER));
        assertThat(tests.path("items").toString())
                .contains("loanDecisionTest");

        // Registry knows the 3 types (24 total) in the default app.
        JsonNode models = performOk(as(get(
                "/api/design/models?appKey=loanApp"), "olivia",
                DESIGNER, "default"));
        assertThat(models.toString()).contains("\"user\"",
                "\"businessApi\"", "\"test\"", "defaultUser",
                "loanBusinessApi", "loanDecisionTest");
    }
}
