package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
 * W2-GEN-5 stale half (parity ledger backend slice 2, 2026-12-24):
 * deleting an attached document through the content API must refresh
 * the task search index, so the document name stops matching without
 * a manual rebuild. Refresh is after-commit async (the existing
 * SearchIndexing contract), so the assertions poll briefly.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ParityBackend2ContentSearchDeleteTest {

    private static final String WORK = "access-forms";

    @Autowired
    private WebApplicationContext context;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "parity2-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", WORK);
    }

    private int searchTotal(String query) throws Exception {
        String found = mvc.perform(as(get("/api/search/work")
                        .param("q", query)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(found).get("total").asInt();
    }

    private void awaitSearchTotal(String query, boolean present)
            throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        int total = searchTotal(query);
        while ((total >= 1) != present
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
            total = searchTotal(query);
        }
        if (present) {
            assertThat(total).as("search finds %s", query)
                    .isGreaterThanOrEqualTo(1);
        } else {
            assertThat(total).as("search no longer finds %s", query)
                    .isZero();
        }
    }

    @Test
    void deleteViaContentApiRefreshesTaskSearchIndex()
            throws Exception {
        mvc.perform(as(post("/api/work/sample-case/start"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        String tasks = mvc.perform(as(get("/api/work/tasks")
                        .param("filter", "open")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String taskId = mapper.readTree(tasks).get("items").get(0)
                .get("taskId").asString();
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        String name = "parity2-stale-doc-" + tenant + ".txt";
        String doc = mvc.perform(as(post("/api/work/tasks/" + taskId
                                + "/documents"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name
                                + "\",\"contentType\":\"text/plain\","
                                + "\"contentBase64\":\"Z2VuLWRvYw==\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode docJson = mapper.readTree(doc);
        String docId = docJson.get("id").asString();

        awaitSearchTotal(name, true);

        // Delete through the content API, not the Work documents API:
        // this path used to leave the name in the task index (stale
        // until the next Work event or a rebuild).
        mvc.perform(as(delete(
                        "/api/content-api/content-service/content-items/"
                                + docId)))
                .andExpect(status().isNoContent());

        awaitSearchTotal(name, false);
    }
}
