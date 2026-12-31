package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import com.example.spike.form.application.SafeExpressionEvaluator;
import com.example.spike.page.application.PageDefinitionValidator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.RepositoryService;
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
 * Validation regex/custom + event/action backend batch: safe expression
 * parser/evaluator (valid + hostile), definition validation of the new
 * contract fields on Form and Page, submission rule enforcement with
 * custom messages, server-side computed override, button permissionGroups
 * enforcement via componentRef on the action endpoints, and the
 * validationEventDemoPage seed.
 */
@SpringBootTest
class ValidationEventBackendTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;

    private final ObjectMapper mapper = new ObjectMapper();
    private final SafeExpressionEvaluator expressions = new SafeExpressionEvaluator();
    private final FormDefinitionValidator formValidator = new FormDefinitionValidator();
    private final PageDefinitionValidator pageValidator = new PageDefinitionValidator(new FormValidationServiceImpl());
    private final FormSubmissionValidator submissionValidator =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B asGroups(
            B builder, String groups) {
        return builder.header(USER, "olivia").header(TENANT, "default")
                .header(GROUPS, groups);
    }

    // --- 1. Safe expression evaluator ---------------------------------------

    @Test
    void expressionEvaluatesValidGrammar() {
        Map<String, Object> vars = Map.of(
                "principal", 10_000_000L, "fee", 100_000L,
                "name", "loan", "termMonths", 24L);
        assertThat(expressions.evaluate("principal + fee", vars))
                .isEqualTo(10_100_000L);
        assertThat(expressions.evaluate("principal * 0.01", vars))
                .isEqualTo(100_000L);
        assertThat(expressions.evaluate("termMonths >= 12 ? 'Dài hạn' : 'Ngắn hạn'", vars))
                .isEqualTo("Dài hạn");
        assertThat(expressions.evaluate("'Mã: ' + name", vars)).isEqualTo("Mã: loan");
        assertThat(expressions.evaluate("upper(name) + len(name)", vars))
                .isEqualTo("LOAN4");
        assertThat(expressions.evaluate("coalesce(missing, fee, 1)", vars))
                .isEqualTo(100_000L);
        assertThat(expressions.evaluate("round(2.567, 2)", vars))
                .isEqualTo(new java.math.BigDecimal("2.57"));
        assertThat(expressions.evaluate("min(principal, fee)", vars)).isEqualTo(100_000L);
        assertThat(expressions.evaluate("max(1, 9, 3)", vars)).isEqualTo(9L);
        assertThat(expressions.evaluate("abs(0 - 5)", vars)).isEqualTo(5L);
        assertThat(expressions.evaluate("!false && (1 < 2 || 3 < 2)", vars))
                .isEqualTo(true);
        assertThat(expressions.evaluate("missing + 5", vars)).isEqualTo(5L);
        assertThat(expressions.evaluate("$temp.principal + $route.bonus",
                Map.of("principal", 7L, "$route", Map.of("bonus", 3L))))
                .isEqualTo(10L);
        assertThat(expressions.evaluate("$currentUser.id", Map.of(), "olivia"))
                .isEqualTo("olivia");
        assertThat(expressions.evaluate("a.b.c",
                Map.of("a", Map.of("b", Map.of("c", "deep"))))).isEqualTo("deep");
        assertThat(expressions.evaluate("10 % 3", vars)).isEqualTo(1L);
        assertThat(expressions.evaluate("7 / 2", vars))
                .isEqualTo(new java.math.BigDecimal("3.5"));
    }

    @Test
    void expressionBlocksHostileInput() {
        List<String> hostile = List.of(
                "x.constructor", "x.__proto__", "__proto__", "a.prototype",
                "alert(1)", "eval('1')", "x = 1", "1; 2", "x[0]", "x['y']",
                "a ? b", "(1 + 2", "1 +", "len()", "len(1, 2)", "unknownFn(1)",
                "x.y()", "{a: 1}", "1 == 1 == true ? evil() : 2",
                "constructor('return 1')()", "a".repeat(1001),
                "(".repeat(40) + "1" + ")".repeat(40),
                "!" .repeat(40) + "true");
        for (String expression : hostile) {
            assertThat(expressions.isValid(expression))
                    .as("must reject: %s", expression).isFalse();
        }
        assertThatThrownBy(() -> expressions.evaluate("1 / 0", Map.of()))
                .isInstanceOf(SafeExpressionEvaluator.ExpressionException.class);
        assertThatThrownBy(() -> expressions.evaluate("'abc' - 1", Map.of()))
                .isInstanceOf(SafeExpressionEvaluator.ExpressionException.class);
    }

    @Test
    void assignmentScriptsParseAndRun() {
        assertThat(expressions.isValidAssignments(
                "status = 'done'; total = principal + fee; $temp.label = upper(name)"))
                .isTrue();
        assertThat(expressions.isValidAssignments("x = 1\ny = x + 1")).isTrue();
        assertThat(expressions.isValidAssignments("return 1;")).isFalse();
        assertThat(expressions.isValidAssignments("x.constructor = 1")).isFalse();
        assertThat(expressions.isValidAssignments("x == 1")).isFalse();
        Map<String, Object> result = expressions.evaluateAssignments(
                "total = principal + fee; doubled = total * 2",
                Map.of("principal", 10L, "fee", 5L), null);
        assertThat(result).containsEntry("total", 15L)
                .containsEntry("doubled", 30L);
    }

    // --- 2. Definition validation (Form + Page) ------------------------------

    private static final String CONTRACT_FORM = """
            {"key":"contractForm","name":"Contract","components":[
              {"id":"loanCode","type":"text","variable":"loanCode","required":true,
               "label":"Loan code",
               "validations":[{"type":"pattern","pattern":"^LN-[0-9]{4}$",
                 "message":{"vi":"Sai định dạng","en":"Bad format"}}],
               "onChange":[
                 {"kind":"assign","targetVariable":"$temp.label",
                  "expression":"'Mã: ' + loanCode"},
                 {"kind":"reload","targetComponentId":"loanTable"}]},
              {"id":"principal","type":"number","variable":"principal",
               "defaultValue":10000000,
               "validations":[{"type":"min","value":1000000},
                              {"type":"max","value":500000000}]},
              {"id":"fee","type":"number","variable":"fee",
               "defaultValue":"{{round(principal * 0.01)}}"},
              {"id":"total","type":"number","variable":"totalAmount",
               "computed":"principal + fee"},
              {"id":"create","type":"button","label":"Create","variant":"primary",
               "confirm":{"title":{"vi":"Chắc chắn?","en":"Sure?"},
                          "message":"Create the case?"},
               "permissionGroups":["loan-approvers"],
               "responseMapping":{"createdCaseId":"id"},
               "actions":[
                 {"kind":"script","script":"status = 'creating'"},
                 {"kind":"createInstance","instanceKind":"case",
                  "definitionKey":"loanCaseSample",
                  "responseMapping":{"createdCaseId":"data.id"},
                  "navigationUrl":"/work#/cases/{{createdCaseId}}"},
                 {"kind":"event","channelKey":"loanEvents","eventKey":"created"},
                 {"kind":"service","serviceKey":"customerService",
                  "operationKey":"lookupCustomer"},
                 {"kind":"navigation","navigationUrl":"https://example.com/x"}]}],
             "outcomes":[{"value":"save","label":"Save","primary":true}]}
            """;

    @Test
    void contractFieldsValidateOnFormAndPage() throws Exception {
        assertThat(formValidator.validate(mapper.readTree(CONTRACT_FORM)))
                .isEmpty();
        String page = CONTRACT_FORM.replace("\"contractForm\"",
                "\"contractPage\"");
        assertThat(pageValidator.validate(mapper.readTree(page))).isEmpty();
        // Legacy definition without any new field still validates; a
        // legacy free-form singular script action is rejected (adv-5).
        String legacy = """
                {"key":"legacyForm","name":"Legacy","components":[
                  {"id":"a","type":"actionButton","label":"Run",
                   "action":{"kind":"script","script":"return 1;"}},
                  {"id":"t","type":"text","variable":"t"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """;
        assertThat(formValidator.validate(mapper.readTree(legacy))).isNotEmpty();
    }

    @Test
    void invalidContractFieldsAreRejected() throws Exception {
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"text","variable":"t",
                 "validations":[{"type":"pattern","pattern":"(a+)+$"}]}
                """), "invalidValidationRule");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"text","variable":"t",
                 "validations":[{"type":"pattern","pattern":"(.*)*"}]}
                """), "invalidValidationRule");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"text","variable":"t",
                 "validations":[{"type":"pattern","pattern":"[unclosed"}]}
                """), "invalidValidationRule");
        assertProblemIds(formWithComponent(
                "{\"id\":\"t\",\"type\":\"text\",\"variable\":\"t\","
                        + "\"validations\":[{\"type\":\"pattern\",\"pattern\":\""
                        + "a".repeat(201) + "\"}]}"),
                "invalidValidationRule");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"number","variable":"t",
                 "validations":[{"type":"min","value":10},{"type":"max","value":5}]}
                """), "invalidValidationRule");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"text","variable":"t",
                 "validations":[{"type":"minLength","value":-1}]}
                """), "invalidValidationRule");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"text","variable":"t",
                 "validations":[{"type":"teleport"}]}
                """), "invalidValidationRule");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"number","variable":"t",
                 "validations":[{"type":"custom","condition":"value.constructor == 1"}]}
                """), "invalidExpression");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"number","variable":"t","computed":"evil() + 1"}
                """), "invalidExpression");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"number","variable":"t",
                 "defaultValue":"{{x; drop()}}"}
                """), "invalidExpression");
        assertProblemIds(formWithComponent("""
                {"id":"b","type":"button","label":"Go","confirm":"really?"}
                """), "invalidConfirm");
        assertProblemIds(formWithComponent("""
                {"id":"b","type":"button","label":"Go","permissionGroups":["ok",""]}
                """), "invalidPermissionGroups");
        assertProblemIds(formWithComponent("""
                {"id":"b","type":"button","label":"Go",
                 "responseMapping":{"x":"data.__proto__.polluted"}}
                """), "invalidResponseMapping");
        assertProblemIds(formWithComponent("""
                {"id":"b","type":"button","label":"Go",
                 "actions":[{"kind":"reload","targetComponentId":"tbl"}]}
                """), "invalidAction");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"text","variable":"t",
                 "onChange":[{"kind":"assign","targetVariable":"x"}]}
                """), "invalidAction");
        assertProblemIds(formWithComponent("""
                {"id":"t","type":"text","variable":"t",
                 "onChange":[{"kind":"assign","targetVariable":"x",
                              "expression":"y = 1"}]}
                """), "invalidExpression");
        assertProblemIds(formWithComponent("""
                {"id":"b","type":"button","label":"Go",
                 "actions":[{"kind":"navigation","navigationUrl":"javascript:alert(1)"}]}
                """), "invalidAction");
        assertProblemIds(formWithComponent("""
                {"id":"b","type":"button","label":"Go",
                 "actions":[{"kind":"createInstance","instanceKind":"task",
                             "definitionKey":"x"}]}
                """), "invalidAction");
        // Page validator rejects the same shapes.
        String badPage = """
                {"key":"badContractPage","name":"Bad","components":[
                  {"id":"t","type":"text","variable":"t",
                   "validations":[{"type":"pattern","pattern":"(a+)+"}]}]}
                """;
        assertThat(pageValidator.validate(mapper.readTree(badPage)))
                .anyMatch(p -> p.problemId().equals("invalidValidationRule"));
    }

    private String formWithComponent(String component) {
        return "{\"key\":\"f\",\"name\":\"F\",\"components\":[" + component
                + "],\"outcomes\":[{\"value\":\"save\",\"primary\":true}]}";
    }

    private void assertProblemIds(String form, String problemId) throws Exception {
        assertThat(formValidator.validate(mapper.readTree(form)))
                .as(form)
                .anyMatch(p -> p.problemId().equals(problemId));
    }

    // --- 3. Submission validation + computed ---------------------------------

    @Test
    void submissionEnforcesRulesWithCustomMessages() throws Exception {
        JsonNode definition = mapper.readTree(CONTRACT_FORM);
        var bad = submissionValidator.validate(definition, "save",
                mapper.readTree("""
                        {"loanCode":"XX-1","principal":500,"fee":10,
                         "totalAmount":999999}
                        """), "olivia");
        assertThat(bad.problems()).anyMatch(p ->
                p.problemId().equals("patternMismatch")
                        && "loanCode".equals(p.variable())
                        && p.description().equals("Sai định dạng"));
        assertThat(bad.problems()).anyMatch(p ->
                p.problemId().equals("belowMin")
                        && "principal".equals(p.variable()));
        // Computed overrides the client-sent total even when rules fail.
        assertThat(bad.variables().get("totalAmount").asLong()).isEqualTo(510L);

        var good = submissionValidator.validate(definition, "save",
                mapper.readTree("""
                        {"loanCode":"LN-1234","principal":10000000,"fee":100000,
                         "totalAmount":1}
                        """), "olivia");
        assertThat(good.problems()).isEmpty();
        assertThat(good.variables().get("totalAmount").asLong())
                .isEqualTo(10_100_000L);
    }

    @Test
    void submissionEmailUrlLengthAndCustomRules() throws Exception {
        JsonNode definition = mapper.readTree("""
                {"key":"rulesForm","name":"Rules","components":[
                  {"id":"email","type":"text","variable":"email",
                   "validations":[{"type":"email"}]},
                  {"id":"site","type":"text","variable":"site",
                   "validations":[{"type":"url"}]},
                  {"id":"code","type":"text","variable":"code",
                   "validations":[{"type":"minLength","value":3},
                                  {"type":"maxLength","value":5}]},
                  {"id":"term","type":"number","variable":"termMonths",
                   "validations":[{"type":"custom","condition":"value % 3 == 0",
                     "message":{"vi":"Phải là bội số của 3","en":"Multiple of 3"}}]},
                  {"id":"tags","type":"checkboxGroup","variable":"tags",
                   "datasource":{"type":"static","options":[
                     {"label":"A","value":"a"},{"label":"B","value":"b"},
                     {"label":"C","value":"c"}]},
                   "validations":[{"type":"maxLength","value":2}]}],
                 "outcomes":[{"value":"save","primary":true}]}
                """);
        var bad = submissionValidator.validate(definition, "save",
                mapper.readTree("""
                        {"email":"not-an-email","site":"ftp://example.com",
                         "code":"toolongcode","termMonths":10,
                         "tags":["a","b","c"]}
                        """), "olivia");
        assertThat(bad.problems().stream().map(p -> p.problemId()).toList())
                .contains("invalidEmail", "invalidUrl", "tooLong",
                        "customValidationFailed");
        assertThat(bad.problems()).anyMatch(p ->
                p.description().equals("Phải là bội số của 3"));
        // Empty optional values skip the rules entirely.
        var empty = submissionValidator.validate(definition, "save",
                mapper.readTree("{}"), "olivia");
        assertThat(empty.problems()).isEmpty();
        var good = submissionValidator.validate(definition, "save",
                mapper.readTree("""
                        {"email":"a@example.com","site":"https://example.com/x",
                         "code":"abc","termMonths":12,"tags":["a"]}
                        """), "olivia");
        assertThat(good.problems()).isEmpty();
    }

    @Test
    void computedFailureIsAProblemAndIgnoreValidationDropsIt() throws Exception {
        JsonNode definition = mapper.readTree("""
                {"key":"computedForm","name":"Computed","components":[
                  {"id":"a","type":"number","variable":"a"},
                  {"id":"ratio","type":"number","variable":"ratio",
                   "computed":"100 / a"}],
                 "outcomes":[{"value":"save","primary":true},
                             {"value":"draft","ignoreValidation":true}]}
                """);
        // Division by zero yields an empty computed result, matching the
        // frontend (matrix runtime-5): no 422 on a field the user cannot
        // edit, and the client-sent value is still dropped.
        var failed = submissionValidator.validate(definition, "save",
                mapper.readTree("{\"a\":0,\"ratio\":42}"), "olivia");
        assertThat(failed.problems()).isEmpty();
        assertThat(failed.variables().has("ratio")).isFalse();

        var draft = submissionValidator.validate(definition, "draft",
                mapper.readTree("{\"a\":0,\"ratio\":42}"), "olivia");
        assertThat(draft.problems()).isEmpty();
        assertThat(draft.variables().has("ratio")).isFalse();

        // Any other computation failure is a computedFailed problem on a
        // validating outcome, and silently dropped under ignoreValidation.
        JsonNode broken = mapper.readTree("""
                {"key":"brokenComputedForm","name":"Broken","components":[
                  {"id":"a","type":"number","variable":"a"},
                  {"id":"ratio","type":"number","variable":"ratio",
                   "computed":"len(a)"}],
                 "outcomes":[{"value":"save","primary":true},
                             {"value":"draft","ignoreValidation":true}]}
                """);
        var brokenSave = submissionValidator.validate(broken, "save",
                mapper.readTree("{\"a\":1,\"ratio\":42}"), "olivia");
        assertThat(brokenSave.problems()).anyMatch(p ->
                p.problemId().equals("computedFailed")
                        && "ratio".equals(p.variable()));
        assertThat(brokenSave.variables().has("ratio")).isFalse();
        var brokenDraft = submissionValidator.validate(broken, "draft",
                mapper.readTree("{\"a\":1,\"ratio\":42}"), "olivia");
        assertThat(brokenDraft.problems()).isEmpty();
        assertThat(brokenDraft.variables().has("ratio")).isFalse();

        // Chained computed fields see fresh server values, not client ones.
        JsonNode chained = mapper.readTree("""
                {"key":"chainedForm","name":"Chained","components":[
                  {"id":"a","type":"number","variable":"a"},
                  {"id":"b","type":"number","variable":"b","computed":"a + 1"},
                  {"id":"c","type":"number","variable":"c","computed":"b + 1"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """);
        var result = submissionValidator.validate(chained, "save",
                mapper.readTree("{\"a\":1,\"b\":100,\"c\":100}"), "olivia");
        assertThat(result.problems()).isEmpty();
        assertThat(result.variables().get("b").asLong()).isEqualTo(2L);
        assertThat(result.variables().get("c").asLong()).isEqualTo(3L);
    }

    // --- 4. Permission groups on action endpoints -----------------------------

    @Test
    void componentPermissionGroupsEnforcedOnActionEndpoints() throws Exception {
        deployValidationProcess("validationEventProcess");
        // Deploy a form whose button requires loan-approvers.
        mockMvc.perform(asGroups(post("/api/forms"), "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"permissionDemoForm","name":"Perm","components":[
                                  {"id":"createBtn","type":"button","label":"Create",
                                   "permissionGroups":["loan-approvers"],
                                   "actions":[{"kind":"createInstance",
                                     "definitionKey":"validationEventProcess"}]},
                                  {"id":"openBtn","type":"button","label":"Open"}],
                                 "outcomes":[{"value":"save","primary":true}]}
                                """))
                .andExpect(status().isOk());

        String ref = "\"componentRef\":{\"definitionKey\":\"permissionDemoForm\","
                + "\"modelType\":\"form\",\"componentId\":\"createBtn\"}";
        // Without the group: 403 before any instance is created.
        mockMvc.perform(asGroups(post("/api/forms/actions/create-instance"),
                        "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\","
                                + "\"key\":\"validationEventProcess\"," + ref + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        // With the group: created.
        mockMvc.perform(asGroups(post("/api/forms/actions/create-instance"),
                        "access-forms,loan-approvers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\","
                                + "\"key\":\"validationEventProcess\"," + ref + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instanceId").isNotEmpty());
        // No componentRef: fail closed (adv-1).
        mockMvc.perform(asGroups(post("/api/forms/actions/create-instance"),
                        "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\","
                                + "\"key\":\"validationEventProcess\"}"))
                .andExpect(status().isForbidden());
        // Malformed ref: 400; unresolvable ref: 403 (fail closed).
        mockMvc.perform(asGroups(post("/api/forms/actions/create-instance"),
                        "access-forms,loan-approvers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\","
                                + "\"key\":\"validationEventProcess\","
                                + "\"componentRef\":{\"definitionKey\":\"x\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("invalidComponentRef"));
        mockMvc.perform(asGroups(post("/api/forms/actions/create-instance"),
                        "access-forms,loan-approvers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"process\","
                                + "\"key\":\"validationEventProcess\","
                                + "\"componentRef\":{\"definitionKey\":\"noSuchForm\","
                                + "\"modelType\":\"form\",\"componentId\":\"createBtn\"}}"))
                .andExpect(status().isForbidden());
        // User-event from the same button: denied before the case lookup.
        mockMvc.perform(asGroups(post("/api/forms/actions/user-event"),
                        "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caseInstanceId\":\"nope\","
                                + "\"planItemDefinitionId\":\"listener\"," + ref + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        // Service-registry datasource from the same button: denied first.
        mockMvc.perform(asGroups(post("/api/forms/datasources/service-registry"),
                        "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceKey\":\"nope\",\"operationKey\":\"nope\","
                                + ref + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("componentPermissionDenied"));
        // Event publish from the same button: denied first.
        mockMvc.perform(asGroups(post("/api/event-registry/runtime/publish"),
                        "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channelKey\":\"nope\",\"payload\":{},"
                                + "\"componentRef\":{\"definitionKey\":"
                                + "\"permissionDemoForm\",\"modelType\":\"form\","
                                + "\"componentId\":\"createBtn\"}}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.validations[0].problemId")
                        .value("componentPermissionDenied"));
    }

    private void deployValidationProcess(String key) {
        if (repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(key).count() > 0) {
            return;
        }
        repositoryService.createDeployment()
                .addString(key + ".bpmn20.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     xmlns:flowable="http://flowable.org/bpmn"
                                     targetNamespace="http://example.com/spike">
                          <process id="%s" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                            <userTask id="work" name="Work"
                                      flowable:assignee="olivia"/>
                            <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """.formatted(key))
                .deploy();
    }

    // --- 5. Seed demo page -----------------------------------------------------

    @Test
    void seedValidationEventDemoPageExistsAndValidates() throws Exception {
        String body = mockMvc.perform(asGroups(
                        get("/api/pages/validationEventDemoPage"), "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode page = mapper.readTree(body);
        JsonNode definition = page.has("definition") ? page.get("definition") : page;
        assertThat(definition.get("key").asString())
                .isEqualTo("validationEventDemoPage");
        assertThat(pageValidator.validate(definition)).isEmpty();
        String json = definition.toString();
        assertThat(json).contains("^LN-[0-9]{4}$", "principal + fee",
                "\"approvers\"", "createdCaseId", "onChange", "confirm");
        // The pre-existing dashboard seed is untouched.
        mockMvc.perform(asGroups(get("/api/pages/operationsDashboard"),
                        "access-forms"))
                .andExpect(status().isOk());
    }
}
