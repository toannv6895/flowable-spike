package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRuntimeService;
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
 * Work Create New catalog: latest deployed process/case definitions of
 * the caller's tenant and starting a real instance from the catalog.
 * Seeded definitions appear as ordinary definitions (no sample label);
 * another tenant sees neither the catalog entries nor a start (404).
 */
@SpringBootTest
class WorkCreationTest {

    private static final String ACCESS_FORMS = "access-forms";

    @Autowired private WebApplicationContext context;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String tenant) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant)
                .header("X-Groups", ACCESS_FORMS);
    }

    private JsonNode definitions(String tenant) throws Exception {
        String body = mockMvc.perform(as(get("/api/work/definitions"), tenant))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("items");
    }

    private JsonNode find(JsonNode items, String kind, String key) {
        for (JsonNode item : items) {
            if (kind.equals(item.path("kind").asString())
                    && key.equals(item.path("key").asString())) {
                return item;
            }
        }
        return null;
    }

    @Test
    void catalogListsDeployedDefinitionsWithStartFormFlag() throws Exception {
        JsonNode items = definitions("default");
        JsonNode process = find(items, "process", "loanApprovalSample");
        assertThat(process).isNotNull();
        assertThat(process.get("name").asString()).isEqualTo("Loan approval");
        assertThat(process.get("hasStartForm").asBoolean()).isTrue();
        assertThat(process.get("version").asInt()).isGreaterThanOrEqualTo(1);

        JsonNode caseDefinition = find(items, "case", "loanCaseSample");
        assertThat(caseDefinition).isNotNull();
        assertThat(caseDefinition.get("name").asString()).isEqualTo("Loan case");
        assertThat(caseDefinition.get("hasStartForm").asBoolean()).isFalse();
    }

    @Test
    void startCaseAndProcessCreateRealInstances() throws Exception {
        String caseBody = mockMvc.perform(as(
                        post("/api/work/definitions/case/loanCaseSample/start"),
                        "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"applicant\":\"Lan\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("case"))
                .andExpect(jsonPath("$.definitionKey").value("loanCaseSample"))
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String caseInstanceId = objectMapper.readTree(caseBody)
                .get("caseInstanceId").asString();
        assertThat(cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstanceId).count()).isEqualTo(1);
        assertThat(cmmnRuntimeService.getVariables(caseInstanceId))
                .containsEntry("applicant", "Lan")
                .containsEntry("initiator", "olivia");

        mockMvc.perform(as(
                        post("/api/work/definitions/process/loanApprovalSample/start"),
                        "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"outcome\":\"approve\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("process"))
                .andExpect(jsonPath("$.processInstanceId").isNotEmpty());
    }

    @Test
    void otherTenantSeesNoCatalogEntryAndStartIs404() throws Exception {
        JsonNode items = definitions("creation-other-tenant");
        assertThat(find(items, "process", "loanApprovalSample")).isNull();
        assertThat(find(items, "case", "loanCaseSample")).isNull();

        mockMvc.perform(as(
                        post("/api/work/definitions/case/loanCaseSample/start"),
                        "creation-other-tenant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("WORK_DEFINITION_NOT_FOUND"));
    }

    @Test
    void invalidKindIs400AndMissingPermissionIs403() throws Exception {
        mockMvc.perform(as(post("/api/work/definitions/thing/loanCaseSample/start"),
                        "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/work/definitions")
                        .header("X-User", "mallory")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "viewers"))
                .andExpect(status().isForbidden());
    }
}
