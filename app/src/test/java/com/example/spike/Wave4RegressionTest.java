package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import com.example.spike.content.application.ContentDefinitionService;

/**
 * Wave-4 assurance regressions: W4-IDO-1 org authz fail-closed,
 * W2-GEN-6 documents readable after task complete (involved only),
 * W2-GEN-5 Work search finds a task by its attached document name.
 */
// W4-DOC-1 reopen: tiny pool (4) + real HTTP so first-use seed
// concurrency reproduces pool pressure the service-level test missed.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.hikari.maximum-pool-size=4",
                "spring.datasource.hikari.minimum-idle=1",
                "spring.datasource.hikari.connection-timeout=5000"})
class Wave4RegressionTest {

    @org.springframework.boot.test.web.server.LocalServerPort
    private int port;

    private static final String NO_GROUPS = "__oidc_no_groups__";
    private static final String WORK = "access-forms";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ContentDefinitionService definitions;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "wave4-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups) {
        return builder.header("X-User", user)
                .header("X-Tenant", tenant).header("X-Groups", groups);
    }

    @Test
    void orgWritesRequireIdentityAdminAndReadsFailClosed()
            throws Exception {
        mvc.perform(as(post("/api/org/units"), "mallory", NO_GROUPS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"evil\",\"name\":\"Evil\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ORG_FORBIDDEN"));
        mvc.perform(as(post("/api/org/units"), "mallory", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"evil\",\"name\":\"Evil\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/org/units"), "mallory", NO_GROUPS))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/org/tree"), "mallory", NO_GROUPS))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/org/units"), "alice",
                        "access-identity-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"hq\",\"name\":\"HQ\"}"))
                .andExpect(status().isCreated());
        mvc.perform(as(delete("/api/org/units/hq"), "mallory", NO_GROUPS))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/org/units/hq"), "alice", WORK))
                .andExpect(status().isOk());
    }

    @Test
    void parallelFirstUseSeedsDocumentDefinitionsOnce() throws Exception {
        // 24 concurrent first-use HTTP requests on a fresh tenant with
        // pool=4: every request succeeds fast, seed rows exactly once.
        String fresh = "wave4-seed-" + System.nanoTime();
        var docResults = concurrentGet(
                "/api/platform-api/document-definitions", fresh, 24);
        org.assertj.core.api.Assertions.assertThat(docResults)
                .allSatisfy(body -> {
                    try {
                        var items = mapper.readTree(body).get("items");
                        org.assertj.core.api.Assertions
                                .assertThat(items.size()).isEqualTo(3);
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                });
        org.assertj.core.api.Assertions.assertThat(
                definitions.list(fresh)).hasSize(3);

        // Same first-use pressure on the template seed (same defect
        // class): all succeed, exactly one seed template.
        String freshTemplate = "wave4-seed-tpl-" + System.nanoTime();
        var tplResults = concurrentGet(
                "/api/platform-api/template-models", freshTemplate, 24);
        org.assertj.core.api.Assertions.assertThat(tplResults)
                .allSatisfy(body -> {
                    try {
                        var items = mapper.readTree(body).get("items");
                        org.assertj.core.api.Assertions
                                .assertThat(items.size()).isEqualTo(1);
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                });
    }

    private java.util.List<String> concurrentGet(
            String path, String tenantId, int count) throws Exception {
        var client = java.net.http.HttpClient.newHttpClient();
        var start = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(count);
        long began = System.nanoTime();
        try {
            var futures = new java.util.ArrayList<
                    java.util.concurrent.Future<String>>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    var request = java.net.http.HttpRequest.newBuilder(
                                    java.net.URI.create("http://localhost:"
                                            + port + path))
                            .header("X-User", "olivia")
                            .header("X-Tenant", tenantId)
                            .header("X-Groups", "access-forms,access-design")
                            .timeout(java.time.Duration.ofSeconds(20))
                            .GET().build();
                    var response = client.send(request,
                            java.net.http.HttpResponse.BodyHandlers
                                    .ofString());
                    org.assertj.core.api.Assertions
                            .assertThat(response.statusCode())
                            .as("body=%s", response.body())
                            .isEqualTo(200);
                    return response.body();
                }));
            }
            start.countDown();
            var bodies = new java.util.ArrayList<String>();
            for (var f : futures) {
                bodies.add(f.get(30, java.util.concurrent.TimeUnit.SECONDS));
            }
            long elapsedMs = (System.nanoTime() - began) / 1_000_000;
            org.assertj.core.api.Assertions.assertThat(elapsedMs)
                    .as("concurrent first-use must not stall on pool/lock")
                    .isLessThan(15_000);
            return bodies;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void dashboardCreateFailsClosedForNoGroupCaller() throws Exception {
        mvc.perform(as(post("/api/dashboards"), "mallory", NO_GROUPS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"evil\",\"name\":\"Evil\","
                                + "\"widgets\":[]}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/dashboards"), "mallory", NO_GROUPS))
                .andExpect(status().isForbidden());
    }

    @Test
    void dashboardDuplicateExplicitKeyConflictsNotSilentRename()
            throws Exception {
        String body = "{\"key\":\"w4-dup\",\"name\":\"Dup\",\"widgets\":[]}";
        mvc.perform(as(post("/api/dashboards"), "olivia", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("w4-dup"));
        mvc.perform(as(post("/api/dashboards"), "olivia", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());
    }

    @Test
    void documentsReadableAfterCompleteAndSearchableByName()
            throws Exception {
        mvc.perform(as(post("/api/work/sample-case/start"), "olivia", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        String tasks = mvc.perform(as(get("/api/work/tasks")
                        .param("filter", "open"), "olivia", WORK))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String taskId = mapper.readTree(tasks).get("items").get(0)
                .get("taskId").asString();
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"),
                        "olivia", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        String name = "wave4-gen-doc-" + tenant + ".txt";
        String doc = mvc.perform(as(post("/api/work/tasks/" + taskId
                                + "/documents"), "olivia", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name
                                + "\",\"contentType\":\"text/plain\","
                                + "\"contentBase64\":\"Z2VuLWRvYw==\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String docId = mapper.readTree(doc).get("id").asString();

        // GEN-5: search finds the task by the attached document name.
        // Index refresh runs on the bounded after-commit executor
        // (prod-blocker 2026-12-23), so first visibility is eventual:
        // poll with a deadline instead of asserting the same instant
        // the document was attached. The assertion itself is
        // unchanged (total >= 1); a refresh that never lands still
        // fails, with the real total in the message.
        int foundTotal = 0;
        long searchDeadline = System.currentTimeMillis() + 30000;
        while (System.currentTimeMillis() < searchDeadline) {
            String found = mvc.perform(as(get("/api/search/work")
                            .param("q", name), "olivia", WORK))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode foundJson = mapper.readTree(found);
            foundTotal = foundJson.get("total").asInt();
            if (foundTotal >= 1) {
                break;
            }
            Thread.sleep(100);
        }
        org.assertj.core.api.Assertions.assertThat(foundTotal)
                .isGreaterThanOrEqualTo(1);

        mvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"),
                        "olivia", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\",\"outcome\":\"approve\","
                                + "\"variables\":{\"applicant\":\"Olivia\","
                                + "\"amount\":50000,\"loanType\":\"personal\","
                                + "\"confirmed\":true}}"))
                .andExpect(status().isOk());

        // GEN-6: involved reader still lists + downloads after complete.
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents"),
                        "olivia", WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + docId + "')]")
                        .exists());
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents/"
                        + docId + "/content"), "olivia", WORK))
                .andExpect(status().isOk())
                .andExpect(content().string("gen-doc"));
        // Outsider stays denied; writes stay blocked.
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents/"
                        + docId + "/content"), "mallory", WORK))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/documents"),
                        "olivia", WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"late.txt\","
                                + "\"contentType\":\"text/plain\","
                                + "\"contentBase64\":\"aGk=\"}"))
                .andExpect(status().isConflict());
    }
}
