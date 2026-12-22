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
 * EXP-W5-5 residual (assurance lane): the loanApplication form seed
 * and loanApplicationSLA seed must materialise lazily per tenant,
 * like the loanDecision/loanCase modeling seeds, so a fresh tenant's
 * seed loanCase validates, deploys and starts, and the per-tenant
 * action/businessApi seeds that start it run end to end. Seeding is
 * insert-only (a user edit is never overwritten), concurrent first
 * access creates exactly one version, and custom form/SLA keys stay
 * 404 across tenants.
 */
@SpringBootTest
class ExpW55FormSlaSeedTenantTest {

    private static final String ADMIN =
            "access-modeling-write,access-forms,access-design,access-slas";

    @Autowired private WebApplicationContext context;
    @Autowired private com.example.spike.form.application
            .FormDefinitionService forms;
    @Autowired private com.example.spike.sla.application
            .SlaDefinitionService slas;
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

    @Test
    void freshTenantLoanCaseValidateDeployStartActionBusinessApi()
            throws Exception {
        String tenant = tenant("army-w5-form-sla");

        // Validate is the FIRST touch: no prior form/SLA read may be
        // required for the seed references to resolve (§7.1).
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

        JsonNode started = ok(post("/api/modeling/definitions/cmmn/"
                + "loanCase/start"), tenant,
                "{\"variables\":{\"applicant\":\"An\",\"amount\":5000}}");
        assertThat(started.get("caseInstanceId").asText()).isNotBlank();
        assertThat(started.get("caseDefinitionKey").asText())
                .isEqualTo("loanCase");

        // Seed form/SLA read back as this tenant's own v1.
        JsonNode form = ok(get("/api/forms/loanApplication"), tenant, null);
        assertThat(form.get("key").asText()).isEqualTo("loanApplication");
        assertThat(form.get("version").asInt()).isEqualTo(1);
        assertThat(form.get("tenantId").asText()).isEqualTo(tenant);
        assertThat(form.toString()).contains("applicant");

        JsonNode sla = ok(get("/api/sla/definitions/loanApplicationSLA"),
                tenant, null);
        assertThat(sla.get("key").asText()).isEqualTo("loanApplicationSLA");
        assertThat(sla.get("version").asInt()).isEqualTo(1);
        assertThat(sla.get("tenantId").asText()).isEqualTo(tenant);
        assertThat(sla.get("completionDueDateValue").asText())
                .isEqualTo("4");

        // Per-tenant action seed starts a real case (form key
        // loanApplication, case loanCase).
        JsonNode action = ok(post("/api/platform-api/action-models/"
                + "createLoanCaseAction/execute"), tenant,
                "{\"formValues\":{\"applicant\":\"Binh\",\"amount\":7000,"
                        + "\"loanType\":\"personal\"}}");
        assertThat(action.get("executed").asBoolean()).isTrue();
        assertThat(action.get("caseInstanceId").asText()).isNotBlank();

        // Per-tenant businessApi seed route starts a real case: 201.
        MvcResult created = call(post("/api/business-api/loanBusinessApi"
                + "/loans"), tenant,
                "{\"customerName\":\"Chi\",\"amount\":9000}");
        assertThat(created.getResponse().getStatus())
                .as("body=%s", created.getResponse().getContentAsString())
                .isEqualTo(201);
        JsonNode createdBody = mapper.readTree(
                created.getResponse().getContentAsString());
        assertThat(createdBody.get("instanceId").asText()).isNotBlank();
        assertThat(createdBody.get("customerName").asText())
                .isEqualTo("Chi");
    }

    @Test
    void freshTenantFormSlaSeedListAndVersions() throws Exception {
        String tenant = tenant("army-w5-form-sla-list");

        JsonNode formList = ok(get("/api/forms"), tenant, null);
        assertThat(formList.toString()).contains("loanApplication");
        JsonNode formVersions = ok(
                get("/api/forms/loanApplication/versions"), tenant, null);
        assertThat(formVersions.size()).isEqualTo(1);
        assertThat(formVersions.get(0).get("tenantId").asText())
                .isEqualTo(tenant);

        JsonNode slaList = ok(get("/api/sla/definitions"), tenant, null);
        assertThat(slaList.toString()).contains("loanApplicationSLA");
        JsonNode slaVersions = ok(get(
                "/api/sla/definitions/loanApplicationSLA/versions"),
                tenant, null);
        assertThat(slaVersions.size()).isEqualTo(1);
        assertThat(slaVersions.get(0).get("tenantId").asText())
                .isEqualTo(tenant);
    }

    @Test
    void crossTenantCustomFormSlaStay404AndSeedIsPristine()
            throws Exception {
        String tenantA = tenant("army-w5-form-sla-a");
        String tenantB = tenant("army-w5-form-sla-b");

        ok(put("/api/forms/customForm"), tenantA,
                "{\"key\":\"customForm\",\"name\":\"Custom\","
                        + "\"components\":[{\"id\":\"c1\",\"type\":\"text\","
                        + "\"variable\":\"x\",\"label\":\"X\"}],"
                        + "\"outcomes\":[]}");
        ok(post("/api/sla/definitions"), tenantA,
                "{\"key\":\"customSla\",\"name\":\"Custom SLA\","
                        + "\"slaType\":\"completion\","
                        + "\"businessCalendarType\":\"24_7\","
                        + "\"completionDueDateValue\":\"2\","
                        + "\"completionDueDateTimeUnit\":\"hour\"}");

        assertThat(statusOf(get("/api/forms/customForm"), tenantB, null))
                .isEqualTo(404);
        assertThat(statusOf(get("/api/forms/customForm/versions"),
                tenantB, null)).isEqualTo(404);
        assertThat(statusOf(get("/api/sla/definitions/customSla"),
                tenantB, null)).isEqualTo(404);
        assertThat(statusOf(get("/api/sla/definitions/customSla/versions"),
                tenantB, null)).isEqualTo(404);

        // Tenant B's seeds are its own pristine v1.
        JsonNode formB = ok(get("/api/forms/loanApplication"), tenantB,
                null);
        assertThat(formB.get("version").asInt()).isEqualTo(1);
        assertThat(formB.get("tenantId").asText()).isEqualTo(tenantB);
        JsonNode slaB = ok(get("/api/sla/definitions/loanApplicationSLA"),
                tenantB, null);
        assertThat(slaB.get("version").asInt()).isEqualTo(1);
        assertThat(slaB.get("tenantId").asText()).isEqualTo(tenantB);
    }

    @Test
    void userEditOfSeedFormSlaIsNotOverwrittenByEnsure()
            throws Exception {
        String tenant = tenant("army-w5-form-sla-edit");

        JsonNode form = ok(get("/api/forms/loanApplication"), tenant, null);
        assertThat(form.get("version").asInt()).isEqualTo(1);
        // User edits the seed form (v2, expectedVersion from read-back).
        var editedForm = (tools.jackson.databind.node.ObjectNode)
                form.deepCopy();
        editedForm.put("name", "Edited loan form");
        JsonNode savedForm = ok(put("/api/forms/loanApplication"), tenant,
                mapper.writeValueAsString(editedForm));
        assertThat(savedForm.get("version").asInt()).isEqualTo(2);

        JsonNode sla = ok(get("/api/sla/definitions/loanApplicationSLA"),
                tenant, null);
        assertThat(sla.get("version").asInt()).isEqualTo(1);
        var editedSla = (tools.jackson.databind.node.ObjectNode)
                sla.deepCopy();
        editedSla.put("name", "Edited loan SLA");
        editedSla.put("completionDueDateValue", "8");
        JsonNode savedSla = ok(put("/api/sla/definitions"
                + "/loanApplicationSLA"), tenant,
                mapper.writeValueAsString(editedSla));
        assertThat(savedSla.get("version").asInt()).isEqualTo(2);

        // Repeated ensure triggers (list + read + loanCase validate)
        // keep v2 edits, never restore the seed (§7.5).
        ok(get("/api/forms"), tenant, null);
        ok(get("/api/sla/definitions"), tenant, null);
        JsonNode validated = ok(post("/api/modeling/definitions/cmmn/"
                + "loanCase/validate"), tenant, "{}");
        assertThat(validated.get("valid").asBoolean()).isTrue();

        JsonNode formAfter = ok(get("/api/forms/loanApplication"), tenant,
                null);
        assertThat(formAfter.get("version").asInt()).isEqualTo(2);
        assertThat(formAfter.get("name").asText())
                .isEqualTo("Edited loan form");
        JsonNode slaAfter = ok(
                get("/api/sla/definitions/loanApplicationSLA"), tenant,
                null);
        assertThat(slaAfter.get("version").asInt()).isEqualTo(2);
        assertThat(slaAfter.get("name").asText())
                .isEqualTo("Edited loan SLA");
        assertThat(slaAfter.get("completionDueDateValue").asText())
                .isEqualTo("8");
    }

    @Test
    void concurrentFirstAccessSeedsExactlyOnce() throws Exception {
        String tenant = tenant("army-w5-form-sla-race");
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                calls.add(() -> forms.getRequired(tenant,
                        "loanApplication", null).get("version").asInt());
                calls.add(() -> slas.getRequired(tenant,
                        "loanApplicationSLA", null).version());
            }
            for (Future<Integer> result : pool.invokeAll(calls)) {
                assertThat(result.get()).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(forms.versions(tenant, "loanApplication")).hasSize(1);
        assertThat(slas.versions(tenant, "loanApplicationSLA")).hasSize(1);
    }
}
