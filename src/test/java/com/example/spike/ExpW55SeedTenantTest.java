package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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

/**
 * EXP-W5-5 (assurance lane): a fresh tenant must be able to save the
 * editor-default decisionService (which references the loanDecision
 * DMN seed), read it back, evaluate it and deploy an app package
 * containing it. The modeling seeds loanDecision/loanCase that every
 * other module's per-tenant seed/default references must exist in a
 * fresh tenant, without leaking another tenant's edited definitions
 * and without overwriting an existing tenant's versions.
 */
@SpringBootTest
class ExpW55SeedTenantTest {

    private static final String ADMIN =
            "access-modeling-write,access-forms,access-design";

    @Autowired private WebApplicationContext context;
    @Autowired private com.example.spike.modeling.application
            .ModelingDefinitionService definitions;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String tenant(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private MvcResult call(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        var request = builder.header("X-User", "admin")
                .header("X-Tenant", tenant).header("X-Groups", ADMIN);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mvc.perform(request).andReturn();
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        MvcResult result = call(builder, tenant, body);
        assertThat(result.getResponse().getStatus())
                .as("body=%s", result.getResponse().getContentAsString())
                .isEqualTo(200);
        String text = result.getResponse().getContentAsString();
        return text.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(text);
    }

    private int statusOf(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        return call(builder, tenant, body).getResponse().getStatus();
    }

    /** Editor defaultContent('decisionService', key, name) verbatim shape. */
    private String defaultDecisionService(String key) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + key + "\","
                + "\"outputDecisions\":[{\"decisionKey\":\"loanDecision\","
                + "\"inputMappings\":[],\"outputMappings\":[]}],"
                + "\"encapsulatedDecisions\":[],\"inputMappings\":[],"
                + "\"outputMappings\":[],\"expectedVersion\":0}";
    }

    @Test
    void freshTenantDefaultDecisionServiceSaveReadBackEvaluatePackage()
            throws Exception {
        String tenant = tenant("army-w5-seedfix");
        ok(post("/api/design/workspaces"), tenant,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"seedfixDecision\",\"name\":\"Seedfix Decision\","
                        + "\"type\":\"decisionService\","
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"seedfixDecision\"}");

        // Save (PUT) of the editor default must not 422 on the
        // loanDecision seed reference in a fresh tenant.
        JsonNode saved = ok(put("/api/platform-api/decision-service-models/"
                + "seedfixDecision"), tenant,
                defaultDecisionService("seedfixDecision"));
        assertThat(saved.get("version").asInt()).isEqualTo(1);

        // Save <=> read-back: content round-trips intact.
        JsonNode readBack = ok(get("/api/platform-api/decision-service-models/"
                + "seedfixDecision"), tenant, null);
        assertThat(readBack.get("content").get("outputDecisions").get(0)
                .get("decisionKey").asText()).isEqualTo("loanDecision");
        assertThat(readBack.get("version").asInt()).isEqualTo(1);

        // Evaluate runs the seed DMN: salary 2000 / LOW -> APPROVE.
        JsonNode evaluated = ok(post("/api/platform-api/"
                + "decision-service-models/seedfixDecision/evaluate"),
                tenant, "{\"salary\":2000,\"riskTier\":\"LOW\"}");
        assertThat(evaluated.get("outputs").get("decision").asText())
                .isEqualTo("APPROVE");
        assertThat(evaluated.get("outputs").get("approved").asBoolean())
                .isTrue();

        // Package containing the decisionService deploys (no orphan
        // registry entry blocking the snapshot phase).
        JsonNode deployed = ok(post("/api/design/apps/appOne/package/deploy"),
                tenant, "{\"workspaceKey\":\"ws\"}");
        assertThat(deployed.get("status").asText()).isEqualTo("DEPLOYED");
        JsonNode status = ok(get("/api/design/apps/appOne/package/status"
                + "?workspaceKey=ws"), tenant, null);
        assertThat(status.get("status").asText()).isEqualTo("DEPLOYED");
    }

    @Test
    void freshTenantSeedDefinitionsAndSeededTestRun() throws Exception {
        String tenant = tenant("army-w5-seedfix-seeds");

        JsonNode dmn = ok(get("/api/modeling/definitions/dmn/loanDecision"),
                tenant, null);
        assertThat(dmn.get("key").asText()).isEqualTo("loanDecision");
        assertThat(dmn.get("version").asInt()).isEqualTo(1);

        JsonNode cmmn = ok(get("/api/modeling/definitions/cmmn/loanCase"),
                tenant, null);
        assertThat(cmmn.get("key").asText()).isEqualTo("loanCase");
        assertThat(cmmn.get("version").asInt()).isEqualTo(1);

        // The per-tenant test seed targets the loanDecision DMN and
        // expects the seed table's APPROVE / MANUAL_REVIEW outputs.
        JsonNode run = ok(post("/api/platform-api/test-models/"
                + "loanDecisionTest/run"), tenant, "{}");
        assertThat(run.get("status").asText()).isEqualTo("passed");
        assertThat(run.get("failed").asInt()).isEqualTo(0);

        // The seed CMMN references the loanApplication form and
        // loanApplicationSLA; both seeds now materialise per tenant
        // too (EXP-W5-5 residual fix), so validate and deploy agree
        // clean in a fresh tenant (section 7.1). Full journey
        // (start/action/businessApi) is in
        // ExpW55FormSlaSeedTenantTest.
        JsonNode validated = ok(post("/api/modeling/definitions/cmmn/"
                + "loanCase/validate"), tenant, "{}");
        assertThat(validated.get("valid").asBoolean())
                .as("problems=%s", validated.get("problems"))
                .isTrue();
        assertThat(validated.get("problems").toString())
                .doesNotContain("FORM_REFERENCE_NOT_FOUND")
                .doesNotContain("SLA_REFERENCE_NOT_FOUND");
        JsonNode deployed = ok(post("/api/modeling/definitions/cmmn/"
                + "loanCase/deploy"), tenant, "{}");
        assertThat(deployed.get("key").asText()).isEqualTo("loanCase");
    }

    @Test
    void crossTenantCustomModelsStay404AndSeedIsPristinePerTenant()
            throws Exception {
        String tenantA = tenant("army-w5-seedfix-a");
        String tenantB = tenant("army-w5-seedfix-b");

        // Custom decisionService + custom DMN in tenant A only.
        ok(put("/api/platform-api/decision-service-models/customDecision"),
                tenantA, defaultDecisionService("customDecision"));
        ok(post("/api/modeling/definitions"), tenantA,
                "{\"type\":\"dmn\",\"key\":\"customDmn\","
                        + "\"name\":\"Custom DMN\",\"content\":{"
                        + "\"hitPolicy\":\"FIRST\",\"inputs\":[{\"id\":\"i1\","
                        + "\"label\":\"Salary\",\"expression\":\"salary\","
                        + "\"typeRef\":\"number\"}],\"outputs\":[{\"id\":\"o1\","
                        + "\"label\":\"Decision\",\"name\":\"decision\","
                        + "\"typeRef\":\"string\"}],\"rules\":[{\"id\":\"r1\","
                        + "\"inputEntries\":[\"-\"],"
                        + "\"outputEntries\":[\"\\\"CUSTOM\\\"\"]}]}}");

        // Tenant B sees neither custom model (404 every verb probed).
        assertThat(statusOf(get("/api/platform-api/decision-service-models/"
                + "customDecision"), tenantB, null)).isEqualTo(404);
        assertThat(statusOf(post("/api/platform-api/decision-service-models/"
                + "customDecision/evaluate"), tenantB, "{}")).isEqualTo(404);
        assertThat(statusOf(get("/api/modeling/definitions/dmn/customDmn"),
                tenantB, null)).isEqualTo(404);

        // Tenant B's loanDecision is its own pristine seed v1, not
        // anything tenant A did.
        JsonNode seedB = ok(get("/api/modeling/definitions/dmn/loanDecision"),
                tenantB, null);
        assertThat(seedB.get("version").asInt()).isEqualTo(1);
        assertThat(seedB.get("tenantId").asText()).isEqualTo(tenantB);
    }

    @Test
    void existingTenantSeedEditIsNotOverwrittenByEnsure() throws Exception {
        String tenant = tenant("army-w5-seedfix-edit");

        JsonNode seed = ok(get("/api/modeling/definitions/dmn/loanDecision"),
                tenant, null);
        assertThat(seed.get("version").asInt()).isEqualTo(1);

        // User edits the seed DMN (v2), then repeated reads/ensures
        // must keep v2, never silently restore the seed (section 7.5).
        String edited = "{\"type\":\"dmn\",\"key\":\"loanDecision\","
                + "\"name\":\"Loan Decision edited\",\"expectedVersion\":1,"
                + "\"content\":{\"hitPolicy\":\"FIRST\",\"inputs\":["
                + "{\"id\":\"inputSalary\",\"label\":\"Salary\","
                + "\"expression\":\"salary\",\"typeRef\":\"number\"}],"
                + "\"outputs\":[{\"id\":\"outputDecision\","
                + "\"label\":\"Decision\",\"name\":\"decision\","
                + "\"typeRef\":\"string\"}],\"rules\":[{\"id\":\"r1\","
                + "\"inputEntries\":[\"-\"],"
                + "\"outputEntries\":[\"\\\"EDITED\\\"\"]}]}}";
        JsonNode saved = ok(post("/api/modeling/definitions"), tenant, edited);
        assertThat(saved.get("version").asInt()).isEqualTo(2);

        JsonNode reread = ok(get("/api/modeling/definitions/dmn/loanDecision"),
                tenant, null);
        assertThat(reread.get("version").asInt()).isEqualTo(2);
        assertThat(reread.get("name").asText())
                .isEqualTo("Loan Decision edited");

        // Default tenant (pre-existing seed from startup) still reads.
        JsonNode defaultSeed = ok(
                get("/api/modeling/definitions/dmn/loanDecision"),
                "default", null);
        assertThat(defaultSeed.get("key").asText()).isEqualTo("loanDecision");
    }

    @Test
    void concurrentFirstAccessSeedsExactlyOnce() throws Exception {
        String tenant = tenant("army-w5-seedfix-race");
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                calls.add(() -> definitions.getRequired(tenant, "dmn",
                        "loanDecision").version());
                calls.add(() -> definitions.getRequired(tenant, "cmmn",
                        "loanCase").version());
            }
            for (Future<Integer> result : pool.invokeAll(calls)) {
                // No 409 race, and every caller sees seed v1 exactly.
                assertThat(result.get()).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(definitions.listVersions(tenant, "dmn", "loanDecision"))
                .hasSize(1);
        assertThat(definitions.listVersions(tenant, "cmmn", "loanCase"))
                .hasSize(1);
    }
}
