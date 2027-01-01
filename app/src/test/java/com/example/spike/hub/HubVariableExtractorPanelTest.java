package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
 * Seeded regression (fixall 2027-01-01): the Hub Indexes panel
 * read variable extractors through the Design gate, so a Hub-only
 * caller got "unavailable". The Hub panel endpoint must serve the
 * latest definition per key to Hub readers, 403 everyone else,
 * and stay tenant-bound.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:hub-extractor-panel;DB_CLOSE_DELAY=-1"})
class HubVariableExtractorPanelTest {

    private static final String DESIGN_WRITE =
            "access-design,access-modeling-write";

    @Autowired WebApplicationContext context;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "hubext-" + System.nanoTime();
    private final String other = "hubext-other-" + System.nanoTime();
    private final String key = "loanFields" + Math.abs(
            System.nanoTime() % 100000000);

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void hubPanelServesLatestExtractorToHubReadersOnly()
            throws Exception {
        deploy(tenant, key, "Loan fields v1", 1);
        deploy(tenant, key, "Loan fields", 2);

        // Hub operator + reader + fine-grained panel permission.
        for (String groups : new String[] {"access-hub",
                "access-hub-readonly",
                "hub:panel:variable-extractors:read"}) {
            JsonNode panel = ok(get(
                    "/api/hub/panels/variable-extractors"),
                    groups, tenant);
            assertThat(panel.path("panel").asText())
                    .isEqualTo("variable-extractors");
            assertThat(panel.path("sourceAvailable").asBoolean())
                    .isTrue();
            assertThat(panel.path("total").asLong()).isEqualTo(1);
            JsonNode item = panel.path("items").get(0);
            assertThat(item.path("name").asText())
                    .isEqualTo("Loan fields");
            assertThat(item.path("detail").path("extractorKey")
                    .asText()).isEqualTo(key);
            assertThat(item.path("detail").path("version").asInt())
                    .isEqualTo(2);
            assertThat(item.path("detail").path("ruleCount").asInt())
                    .isEqualTo(2);
        }

        // No Hub permission (incl. Design-only and empty): 403.
        mvc.perform(as(get("/api/hub/panels/variable-extractors"),
                DESIGN_WRITE, tenant))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/hub/panels/variable-extractors")
                .header("X-Tenant", tenant))
                .andExpect(status().isForbidden());

        // Tenant isolation: other tenant sees no rows.
        JsonNode otherPanel = ok(get(
                "/api/hub/panels/variable-extractors"),
                "access-hub", other);
        assertThat(otherPanel.path("total").asLong()).isZero();
        assertThat(otherPanel.toString()).doesNotContain(key);
    }

    private void deploy(String tenantId, String extractorKey,
                        String name, int rules) throws Exception {
        StringBuilder ruleJson = new StringBuilder();
        for (int i = 0; i < rules; i++) {
            if (i > 0) {
                ruleJson.append(',');
            }
            ruleJson.append("{\"filter\":{\"name\":\"amount").append(i)
                    .append("\"},\"to\":\"amount").append(i)
                    .append("\",\"type\":\"long\"}");
        }
        String body = "{\"key\":\"" + extractorKey
                + "\",\"name\":\"" + name
                + "\",\"extends\":\"work\",\"variableProperties\":[{\"name\":\"amount0\",\"type\":\"long\"},{\"name\":\"amount1\",\"type\":\"long\"}],\"variableExtractors\":["
                + ruleJson + "]}";
        mvc.perform(as(put("/api/platform-api/"
                        + "variable-extractor-models/" + extractorKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body), DESIGN_WRITE, tenantId))
                .andExpect(status().isOk());
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder request,
                        String groups, String tenantId)
            throws Exception {
        String body = mvc.perform(as(request, groups, tenantId))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return mapper.readTree(body);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder request,
            String groups, String tenantId) {
        return request.header("X-User", "hub-extractor-tester")
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }
}
