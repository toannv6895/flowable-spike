package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP-layer tests for the Modeling module: save/version, tenant isolation,
 * DMN/BPMN validation problems, real BPMN deploy+start and DMN evaluate on
 * the Flowable engines, and the default-tenant seeds.
 */
@SpringBootTest
class ModelingHttpTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String BASE = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void saveIncrementsVersionAndTenantIsolationHidesDefinition() throws Exception {
        String key = "loanCheck" + System.nanoTime();
        String otherTenant = "other" + System.nanoTime();
        String body = """
                {"type":"dmn","key":"%s","name":"Loan Check",
                 "content":{"hitPolicy":"FIRST",
                   "inputs":[{"id":"in1","label":"Salary","expression":"salary","typeRef":"number"}],
                   "outputs":[{"id":"out1","label":"Approved","name":"approved","typeRef":"boolean"}],
                   "rules":[{"id":"r1","inputEntries":[">= 1000"],"outputEntries":["true"]}]},
                 "xml":"<definitions/>"}
                """.formatted(key);

        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "managers")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("dmn"))
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andExpect(jsonPath("$.content.hitPolicy").value("FIRST"))
                .andExpect(jsonPath("$.xml").value("<definitions/>"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());

        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        mockMvc.perform(get(BASE + "/dmn/" + key).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        // Latest-per-key list, filtered by type.
        mockMvc.perform(get(BASE).param("type", "dmn")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='" + key + "')].version").value(hasItem(2)));

        // Another tenant sees neither the definition nor the seed.
        mockMvc.perform(get(BASE + "/dmn/" + key)
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_DEFINITION_NOT_FOUND"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        mockMvc.perform(get(BASE + "/dmn/loanDecision")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound());
    }

    @Test
    void validateDmnReportsBadHitPolicyAndRuleColumnMismatch() throws Exception {
        String body = """
                {"content":{"hitPolicy":"SOMETIMES",
                   "inputs":[{"id":"in1","label":"Salary","expression":"salary","typeRef":"number"},
                             {"id":"in2","label":"Tier","expression":"","typeRef":"string"}],
                   "outputs":[{"id":"out1","label":"Approved","name":"not a name","typeRef":"boolean"}],
                   "rules":[{"id":"r1","inputEntries":[">= 1000"],"outputEntries":["true","extra"]}]},
                 "xml":"<definitions><decision id=\\"otherKey\\"/></definitions>"}
                """;
        MvcResult result = mockMvc.perform(post(BASE + "/dmn/loanCheck/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andReturn();
        JsonNode problems = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "DMN_HIT_POLICY_INVALID",
                "DMN_RULE_INPUT_ENTRIES_MISMATCH",
                "DMN_RULE_OUTPUT_ENTRIES_MISMATCH",
                "DMN_INPUT_EXPRESSION_EMPTY",
                "DMN_OUTPUT_NAME_INVALID",
                "MODELING_XML_ID_MISMATCH");
    }

    @Test
    void validateBpmnReportsMissingStartAndBrokenEdges() throws Exception {
        String body = """
                {"content":{"nodes":[
                    {"id":"task1","type":"userTask","label":"Review"},
                    {"id":"task1","type":"userTask","label":"Duplicate"},
                    {"id":"timer1","type":"boundaryEvent","label":"Timer"},
                    {"id":"end1","type":"endEvent","label":"End"}],
                   "edges":[{"id":"e1","source":"task1","target":"ghost"}]},
                 "xml":"<definitions><process id=\\"otherProcess\\"/></definitions>"}
                """;
        MvcResult result = mockMvc.perform(post(BASE + "/bpmn/loanApproval/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andReturn();
        JsonNode problems = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "BPMN_START_MISSING",
                "BPMN_NODE_ID_DUPLICATE",
                "BPMN_EDGE_TARGET_UNKNOWN",
                "BPMN_BOUNDARY_ATTACHED_TO_MISSING",
                "MODELING_XML_ID_MISMATCH");
        // Process-id mismatch is a warning, not an error.
        for (JsonNode problem : problems) {
            if ("MODELING_XML_ID_MISMATCH".equals(problem.path("id").asString())) {
                assertThat(problem.path("severity").asString()).isEqualTo("warning");
            }
        }
    }

    @Test
    void seedsExistAndValidateClean() throws Exception {
        mockMvc.perform(get(BASE + "/dmn/loanDecision")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Loan Decision"))
                .andExpect(jsonPath("$.content.hitPolicy").value("FIRST"))
                .andExpect(jsonPath("$.content.inputs.length()").value(2))
                .andExpect(jsonPath("$.content.outputs.length()").value(2))
                .andExpect(jsonPath("$.content.rules.length()").value(2))
                .andExpect(jsonPath("$.xml").value(org.hamcrest.Matchers.containsString("loanDecision")));

        MvcResult bpmn = mockMvc.perform(get(BASE + "/bpmn/loanApproval")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Loan Approval"))
                .andExpect(jsonPath("$.xml").value(
                        org.hamcrest.Matchers.containsString("${serviceRegistryTask}")))
                .andReturn();
        JsonNode definition = objectMapper.readTree(bpmn.getResponse().getContentAsString());
        String validateBody = objectMapper.writeValueAsString(java.util.Map.of(
                "content", definition.path("content"),
                "xml", definition.path("xml").asString()));
        mockMvc.perform(post(BASE + "/bpmn/loanApproval/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(validateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.problems.length()").value(0));
    }

    @Test
    void deployAndStartSeedBpmnOnRealEngine() throws Exception {
        mockMvc.perform(post(BASE + "/bpmn/loanApproval/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentId").isNotEmpty())
                .andExpect(jsonPath("$.key").value("loanApproval"))
                .andExpect(jsonPath("$.version").isNumber());

        mockMvc.perform(post(BASE + "/bpmn/loanApproval/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"customerId\":\"C-1\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processInstanceId").isNotEmpty())
                .andExpect(jsonPath("$.processDefinitionKey").value("loanApproval"));
    }

    @Test
    void evaluateSeedDmnDiffersBySalaryAndRiskTier() throws Exception {
        mockMvc.perform(post(BASE + "/dmn/loanDecision/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentId").isNotEmpty())
                .andExpect(jsonPath("$.key").value("loanDecision"))
                .andExpect(jsonPath("$.version").isNumber());

        mockMvc.perform(post(BASE + "/dmn/loanDecision/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000,\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.result.approved").value(true))
                .andExpect(jsonPath("$.result.decision").value("APPROVE"));

        mockMvc.perform(post(BASE + "/dmn/loanDecision/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":500,\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.approved").value(false))
                .andExpect(jsonPath("$.result.decision").value("MANUAL_REVIEW"));

        // High salary but HIGH risk tier also falls through to manual review.
        mockMvc.perform(post(BASE + "/dmn/loanDecision/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000,\"riskTier\":\"HIGH\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.decision").value("MANUAL_REVIEW"));
    }

    private java.util.List<String> problemIds(JsonNode problems) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        problems.forEach(p -> ids.add(p.path("id").asString()));
        return ids;
    }
}
