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
    private static final String ACCESS_FORMS = "access-forms";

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
                                {"name":"HTTP Form v2",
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
                .andExpect(jsonPath("$[?(@.key=='httpForm')].version").value(2));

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

    @Test
    void seedLoanApplicationExistsForDefaultTenantAndSystemIdentityIsAllowed() throws Exception {
        // No identity headers at all = system, like the SLA module.
        mockMvc.perform(get("/api/forms/loanApplication"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("loanApplication"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.components[0].variable").value("applicant"))
                .andExpect(jsonPath("$.outcomes[?(@.primary==true)].value").value("approve"));
    }
}
