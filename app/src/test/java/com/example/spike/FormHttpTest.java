package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** HTTP-layer tests for the Form API: deploy/version, validate, permission, tenant isolation. */
@SpringBootTest
class FormHttpTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS_FORMS = "access-forms,access-modeling-write";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void deployCreatesVersionsAndLatestWins() throws Exception {
        mockMvc.perform(post("/api/forms")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"httpForm","name":"HTTP Form v1",
                                 "components":[{"id":"title","type":"text","variable":"title"}],
                                 "outcomes":[{"value":"submit","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("httpForm"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andExpect(jsonPath("$.deployedAt").isNotEmpty());

        // PUT deploys a new version; body key may be omitted (filled from path).
        mockMvc.perform(put("/api/forms/httpForm")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"HTTP Form v2","expectedVersion":1,
                                 "components":[{"id":"title","type":"text","variable":"title"},
                                               {"id":"amount","type":"number","variable":"amount"}],
                                 "outcomes":[{"value":"submit","primary":true},{"value":"cancel"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.name").value("HTTP Form v2"));

        mockMvc.perform(get("/api/forms/httpForm")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.components.length()").value(2));

        mockMvc.perform(get("/api/forms/httpForm").param("version", "1")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("HTTP Form v1"));

        mockMvc.perform(get("/api/forms/httpForm/versions")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].version").value(2))
                .andExpect(jsonPath("$[1].version").value(1));

        // List returns the latest version per key.
        mockMvc.perform(get("/api/forms")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.key=='httpForm')].version").value(2));

        mockMvc.perform(delete("/api/forms/httpForm")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/forms/httpForm")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("FORM_DEFINITION_NOT_FOUND"));
    }

    @Test
    void validateReportsProblemIds() throws Exception {
        mockMvc.perform(post("/api/forms/badForm/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badForm",
                                 "components":[{"id":"a","type":"bogus","variable":"x"},
                                               {"id":"a","type":"text","variable":"x"},
                                               {"type":"text"}],
                                 "outcomes":[{"value":"go","primary":true},
                                             {"value":"go","primary":true},{}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingName')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidComponentType')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='duplicateComponentId')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='duplicateVariable')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingComponentId')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingComponentVariable')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='duplicateOutcomeValue')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='multiplePrimaryOutcomes')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingOutcomeValue')]").isNotEmpty());
    }

    @Test
    void validateWrongTypesAndBadConditionDoNot500() throws Exception {
        mockMvc.perform(post("/api/forms/whatever/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":123,\"name\":[],\"components\":\"nope\",\"outcomes\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingKey')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingName')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidComponents')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidOutcomes')]").isNotEmpty());

        mockMvc.perform(post("/api/forms/condForm/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"condForm","name":"Cond",
                                 "components":[{"id":"a","type":"number","variable":"amount",
                                   "condition":{"type":"and","children":[
                                     {"type":"comparison","variable":"amount","operator":"~~","value":1},
                                     {"type":"empty"}]}}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidCondition')]").isNotEmpty());

        // A well-formed form (incl. condition tree + subform) validates clean.
        mockMvc.perform(post("/api/forms/goodForm/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"goodForm","name":"Good",
                                 "components":[
                                   {"id":"amount","type":"number","variable":"amount"},
                                   {"id":"extra","type":"subform","variable":"extra",
                                    "components":[{"id":"note","type":"textarea","variable":"note"}],
                                    "condition":{"type":"or","children":[
                                      {"type":"comparison","variable":"amount","operator":"gt","value":10},
                                      {"type":"not","child":{"type":"notEmpty","variable":"amount"}}]}}],
                                 "outcomes":[{"value":"submit","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"))
                .andExpect(jsonPath("$.validations.length()").value(0));
    }

    @Test
    void validateLayoutSpanOffset() throws Exception {
        // span/offset hợp lệ (kể cả trong panel/subform) validate sạch.
        mockMvc.perform(post("/api/forms/layoutForm/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"layoutForm","name":"Layout",
                                 "components":[
                                   {"id":"a","type":"text","variable":"a","span":6},
                                   {"id":"b","type":"text","variable":"b","span":6,"offset":0},
                                   {"id":"c","type":"text","variable":"c","span":6,"offset":3},
                                   {"id":"p","type":"panel","label":"P","components":[
                                     {"id":"d","type":"text","variable":"d","span":4}]}],
                                 "outcomes":[{"value":"submit","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));

        // span ngoài 1-12, offset ngoài 0-11, span+offset > 12, sai kiểu.
        mockMvc.perform(post("/api/forms/badLayout/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badLayout","name":"Bad layout",
                                 "components":[
                                   {"id":"a","type":"text","variable":"a","span":13},
                                   {"id":"b","type":"text","variable":"b","span":0},
                                   {"id":"c","type":"text","variable":"c","offset":12},
                                   {"id":"d","type":"text","variable":"d","span":8,"offset":6},
                                   {"id":"e","type":"text","variable":"e","span":"6"}],
                                 "outcomes":[{"value":"submit","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidLayout')]").isNotEmpty())
                .andExpect(jsonPath("$.validations.length()").value(5));
    }

    @Test
    void deployInvalidReturns400WithValidations() throws Exception {
        mockMvc.perform(post("/api/forms")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"invalidDeploy\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("FORM_DEFINITION_INVALID"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingName')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidComponents')]").isNotEmpty());
    }

    @Test
    void managementEndpointsRequireAccessForms() throws Exception {
        mockMvc.perform(get("/api/forms")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORM_FORBIDDEN"));

        mockMvc.perform(post("/api/forms")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"nope\",\"name\":\"Nope\",\"components\":[]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void tenantIsolationReturns404AndVersionsArePerTenant() throws Exception {
        mockMvc.perform(post("/api/forms")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"tenantForm","name":"Default tenant form",
                                 "components":[{"id":"a","type":"text","variable":"a"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        // Another tenant cannot see, list versions of, or delete it.
        mockMvc.perform(get("/api/forms/tenantForm")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/forms/tenantForm/versions")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/forms/tenantForm")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound());

        // The same key in the other tenant is an independent version 1.
        mockMvc.perform(post("/api/forms")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"tenantForm","name":"Other tenant form",
                                 "components":[{"id":"b","type":"text","variable":"b"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value("other"));

        mockMvc.perform(get("/api/forms/tenantForm")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Default tenant form"));
    }

    private void deploySubmitForm(String key) throws Exception {
        mockMvc.perform(post("/api/forms")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"%s","name":"Submit form",
                                 "components":[
                                   {"id":"a","type":"text","variable":"applicant","required":true},
                                   {"id":"b","type":"number","variable":"amount","required":true},
                                   {"id":"c","type":"date","variable":"disbursementDate"},
                                   {"id":"d","type":"switch","variable":"hasDebt"},
                                   {"id":"e","type":"textarea","variable":"debtDetails",
                                    "visibleWhen":{"op":"eq","variable":"hasDebt","value":true},
                                    "requiredWhen":{"op":"eq","variable":"hasDebt","value":true}},
                                   {"id":"f","type":"textarea","variable":"collateral",
                                    "visibleWhen":{"op":"gt","variable":"amount","value":100000},
                                    "requiredWhen":{"op":"gt","variable":"amount","value":100000}},
                                   {"id":"g","type":"checkbox","variable":"confirmed","required":true},
                                   {"id":"h","type":"subform","variable":"guarantors","repeat":true,
                                    "components":[
                                      {"id":"h1","type":"text","variable":"name","required":true},
                                      {"id":"h2","type":"number","variable":"guaranteedAmount"}]}],
                                 "outcomes":[{"value":"approve","primary":true},
                                             {"value":"reject","ignoreValidation":true}]}
                                """.formatted(key)))
                .andExpect(status().isOk());
    }

    @Test
    void submitValidCleansHiddenAndUnknownVariablesAndAudits() throws Exception {
        deploySubmitForm("submitValidForm");
        mockMvc.perform(post("/api/forms/submitValidForm/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"approve","variables":{
                                  "applicant":"Olivia","amount":50000,"hasDebt":false,
                                  "debtDetails":"hidden value","collateral":"hidden too",
                                  "confirmed":true,"disbursementDate":"2026-12-20",
                                  "guarantors":[{"name":"An","guaranteedAmount":"1000"}],
                                  "unknownVariable":"dropped"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submissionId").isNumber())
                .andExpect(jsonPath("$.outcome").value("approve"))
                .andExpect(jsonPath("$.definitionVersion").value(1))
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"))
                .andExpect(jsonPath("$.variables.amount").value(50000))
                .andExpect(jsonPath("$.variables.debtDetails").doesNotExist())
                .andExpect(jsonPath("$.variables.collateral").doesNotExist())
                .andExpect(jsonPath("$.variables.unknownVariable").doesNotExist())
                .andExpect(jsonPath("$.variables.guarantors[0].guaranteedAmount").value(1000));

        mockMvc.perform(get("/api/forms/submitValidForm/submissions")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("approve"))
                .andExpect(jsonPath("$[0].actor").value("olivia"))
                .andExpect(jsonPath("$[0].taskId").isEmpty())
                .andExpect(jsonPath("$[0].variables.applicant").value("Olivia"))
                .andExpect(jsonPath("$[0].createdAt").isNotEmpty());
    }

    @Test
    void submitInvalidReturns422Problems() throws Exception {
        deploySubmitForm("submitInvalidForm");
        // Missing applicant, collateral required (amount > 100000), debtDetails
        // required (hasDebt), confirmed unchecked, bad date, bad subform row.
        mockMvc.perform(post("/api/forms/submitInvalidForm/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"approve","variables":{
                                  "amount":200000,"hasDebt":true,"confirmed":false,
                                  "disbursementDate":"not-a-date",
                                  "guarantors":[{"guaranteedAmount":"abc"}]}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' && @.variable=='applicant')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' && @.variable=='collateral')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' && @.variable=='debtDetails')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' && @.variable=='confirmed')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' && @.variable=='disbursementDate')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required' && @.variable=='guarantors[0].name')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' && @.variable=='guarantors[0].guaranteedAmount')]").isNotEmpty());

        // Wrong basic types.
        mockMvc.perform(post("/api/forms/submitInvalidForm/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"approve","variables":{
                                  "applicant":123,"amount":"abc","hasDebt":"maybe","confirmed":true}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' && @.variable=='applicant')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' && @.variable=='amount')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType' && @.variable=='hasDebt')]").isNotEmpty());
    }

    @Test
    void submitIgnoreValidationOutcomeSkipsRequiredAndTypeChecks() throws Exception {
        deploySubmitForm("submitRejectForm");
        mockMvc.perform(post("/api/forms/submitRejectForm/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"reject\",\"variables\":{\"amount\":\"not-a-number\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("reject"))
                .andExpect(jsonPath("$.variables.amount").value("not-a-number"));

        mockMvc.perform(post("/api/forms/submitRejectForm/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"maybe\",\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='unknownOutcome')]").isNotEmpty());

        mockMvc.perform(post("/api/forms/submitRejectForm/submit")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='missingOutcome')]").isNotEmpty());
    }

    @Test
    void submitTenantIsolation404AndPermission403() throws Exception {
        // The loanApplication seed materialises per tenant
        // (EXP-W5-5 residual fix): another tenant submits against
        // its own pristine seed v1, never the default tenant's.
        // Custom-form cross-tenant 404 is covered in
        // ExpW55FormSlaSeedTenantTest.
        String otherTenant = "other-" + System.nanoTime();
        mockMvc.perform(post("/api/forms/loanApplication/submit")
                        .header(USER, "mallory").header(TENANT, otherTenant).header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"reject\",\"variables\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("reject"))
                .andExpect(jsonPath("$.definitionVersion").value(1));
        mockMvc.perform(get("/api/forms/loanApplication/submissions")
                        .header(USER, "mallory").header(TENANT, otherTenant).header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(post("/api/forms/loanApplication/submit")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"reject\",\"variables\":{}}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void datasourceValidationAndMasterDataEndpoint() throws Exception {
        // Canonical type-based datasources validate clean.
        mockMvc.perform(post("/api/forms/datasourceForm/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"datasourceForm","name":"DS",
                                 "components":[
                                   {"id":"a","type":"select","variable":"loanType",
                                    "datasource":{"type":"masterData","collectionKey":"businessTypes"}},
                                   {"id":"b","type":"select","variable":"customer",
                                    "datasource":{"type":"serviceRegistry","serviceKey":"customerService",
                                      "operationKey":"search","parameters":{"q":""},
                                      "labelField":"name","valueField":"id"}},
                                   {"id":"c","type":"radio","variable":"channel",
                                    "datasource":{"kind":"static","options":[{"label":"Branch","value":"branch"}]}}],
                                 "outcomes":[{"value":"submit","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));

        mockMvc.perform(post("/api/forms/badDatasourceForm/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badDatasourceForm","name":"Bad DS",
                                 "components":[
                                   {"id":"a","type":"select","variable":"a",
                                    "datasource":{"type":"masterData"}},
                                   {"id":"b","type":"select","variable":"b",
                                    "datasource":{"type":"serviceRegistry","serviceKey":"only"}},
                                   {"id":"c","type":"select","variable":"c",
                                    "datasource":{"type":"bogus"}},
                                   {"id":"d","type":"select","variable":"d",
                                    "datasource":{"type":"static","options":[{"label":"No value"}]}}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations.length()").value(4))
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidDatasource')]").isNotEmpty());

        // Seed master-data collection, normalized and sorted by sortOrder.
        mockMvc.perform(get("/api/forms/datasources/master-data/businessTypes")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].value").value("MANUFACTURING"))
                .andExpect(jsonPath("$.items[0].label").value("Sản xuất"));

        // labelField/valueField mapping.
        mockMvc.perform(get("/api/forms/datasources/master-data/businessTypes")
                        .param("labelField", "id").param("valueField", "label")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].label").value("MANUFACTURING"))
                .andExpect(jsonPath("$.items[0].value").value("Sản xuất"));

        mockMvc.perform(get("/api/forms/datasources/master-data/noSuchCollection")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/forms/datasources/master-data/businessTypes")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isNotFound());
    }

    @Test
    void seedLoanApplicationExistsForDefaultTenantAndNoIdentityIsForbidden()
            throws Exception {
        // Fail-closed (wave2 form-page-qa-adversarial-2): no identity
        // headers grants nothing, like modeling/audit.
        mockMvc.perform(get("/api/forms/loanApplication"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/forms/loanApplication")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("loanApplication"))
                .andExpect(jsonPath("$.version").value(1))
                // Seed mirrors frontend loanForm: badge/progress display
                // components first, then the applicant field.
                .andExpect(jsonPath("$.components[2].variable").value("applicant"))
                .andExpect(jsonPath("$.outcomes[?(@.primary==true)].value").value("approve"));
    }
}
