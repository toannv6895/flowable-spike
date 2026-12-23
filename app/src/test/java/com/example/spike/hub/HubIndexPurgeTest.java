package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Hub index purge endpoint (integrator wiring of cluster B):
 * POST /api/hub/indexes/purge sits behind the same write gate as
 * rebuild (operator or hub:index:rebuild; reader and empty
 * identity are 403), runs the audited purge job synchronously,
 * and records index.purge on the Hub audit trail.
 */
@SpringBootTest
class HubIndexPurgeTest {

    private static final String OPERATOR = "access-forms,access-hub";
    private static final String READER =
            "access-forms,access-hub-readonly";
    private static final String FINE_GRAINED =
            "access-forms,hub:index:rebuild";

    @Autowired WebApplicationContext context;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "hub-purge-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void purgeNeedsIndexWriteGateAndAudits() throws Exception {
        mvc.perform(as(post("/api/hub/indexes/purge"), READER))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/hub/indexes/purge")
                        .header("X-Tenant", tenant))
                .andExpect(status().isForbidden());

        JsonNode job = ok(post("/api/hub/indexes/purge"), OPERATOR);
        assertThat(job.path("status").asText()).isEqualTo("completed");
        assertThat(job.path("kind").asText()).isEqualTo("purge");
        assertThat(job.has("purged")).isTrue();

        JsonNode fine = ok(post("/api/hub/indexes/purge"),
                FINE_GRAINED);
        assertThat(fine.path("status").asText())
                .isEqualTo("completed");

        JsonNode audit = ok(get("/api/hub/audit"), OPERATOR);
        assertThat(audit.path("items").toString())
                .contains("index.purge");
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups) throws Exception {
        String body = mvc.perform(as(builder, groups))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String groups) {
        return builder.header("X-User", "hub-purge-operator")
                .header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }
}
