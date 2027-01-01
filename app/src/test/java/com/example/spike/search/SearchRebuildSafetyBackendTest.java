package com.example.spike.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.sql.DataSource;

import com.example.spike.search.api.SearchIndexAdmin;
import com.example.spike.search.application.SearchIndexPort;
import com.example.spike.search.domain.SearchIndexItem;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobEntity;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Search rebuild safety end to end (Hub/Inspect-2 cluster B):
 * extractor narrowing scrubs immediately (case + inheriting task,
 * search_text + variable table), widening reindexes, rebuild
 * purges verified stale rows without emptying the index, the DB
 * claim rejects a concurrent rebuild with 409 and reclaims a
 * killed holder, purge removes orphans, and refresh/delete during
 * a rebuild ends in the engine's final state.
 */
@SpringBootTest
class SearchRebuildSafetyBackendTest {

    private static final String WORK = "access-forms";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";

    @Autowired WebApplicationContext context;
    @Autowired CmmnRepositoryService cmmnRepositoryService;
    @Autowired CmmnRuntimeService cmmnRuntimeService;
    @Autowired SearchIndexPort index;
    @Autowired SearchIndexAdmin indexing;
    @Autowired SearchRebuildJobRepository jobs;
    @Autowired DataSource dataSource;

    private MockMvc mvc;
    private JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "srs-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void extractorNarrowingScrubsImmediatelyAndWideningReindexes()
            throws Exception {
        String caseKey = "srsCase" + suffix;
        deployCase(caseKey);
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                DESIGNER,
                "{\"variables\":[\"customerName\",\"internalNote\"]}");
        String token = "secrettoken" + suffix;
        var instance = startCase(caseKey, Map.of(
                "customerName", "Dana Le", "internalNote", token));
        assertThat(awaitSearchTotal(token, 1))
                .isGreaterThanOrEqualTo(1);

        // Narrow: revoked variable gone before the response returns,
        // on the case and on its inheriting task, in search, in
        // variables_json/search_text and in the variable table.
        JsonNode narrowed = ok(
                put("/api/search/variable-extractors/case/" + caseKey),
                DESIGNER, "{\"variables\":[\"customerName\"]}");
        assertThat(narrowed.path("removedVariables").toString())
                .contains("internalNote");
        assertThat(narrowed.path("scrubbedItems").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(narrowed.path("reindex").path("status").asText())
                .isEqualTo("completed");
        assertThat(searchTotal(token)).isZero();
        assertThat(searchTotal("dana")).isGreaterThanOrEqualTo(1);
        SearchIndexItem caseRow = index.find(tenant, "case",
                instance.getId()).orElseThrow();
        assertThat(caseRow.variables()).doesNotContainKey("internalNote");
        assertThat(caseRow.searchText()).doesNotContain(token);
        List<SearchIndexItem> tasks = index.query(
                new SearchIndexPort.Criteria(tenant, Set.of("task"),
                        null, null, null, null, null, null, null, true));
        assertThat(tasks).isNotEmpty();
        assertThat(tasks).allSatisfy(task -> {
            assertThat(task.variables())
                    .doesNotContainKey("internalNote");
            assertThat(task.searchText()).doesNotContain(token);
        });
        Long variableRows = jdbc.queryForObject(
                "select count(*) from work_index_variable"
                        + " where tenant_id = ?"
                        + " and variable_name = 'internalNote'",
                Long.class, tenant);
        assertThat(variableRows).isZero();

        // Widen again: scoped reindex restores the variable.
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                DESIGNER,
                "{\"variables\":[\"customerName\",\"internalNote\"]}");
        assertThat(searchTotal(token)).isGreaterThanOrEqualTo(1);

        // Delete: everything extracted is scrubbed at once.
        mvc.perform(as(delete("/api/search/variable-extractors/case/"
                        + caseKey), DESIGNER))
                .andExpect(status().isNoContent());
        assertThat(searchTotal(token)).isZero();
        assertThat(searchTotal("dana")).isZero();
    }

    @Test
    void rebuildPurgesStaleClaimConflictsAndReclaimsKilledHolder()
            throws Exception {
        String caseKey = "srsRebuild" + suffix;
        deployCase(caseKey);
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                DESIGNER, "{\"variables\":[\"customerName\"]}");
        startCase(caseKey, Map.of("customerName", "Eve Pham"));
        assertThat(awaitSearchTotal("eve", 1))
                .isGreaterThanOrEqualTo(1);

        // A ghost row the engine no longer has: rebuild purges it
        // after upserting the real rows; serving search never empties.
        index.upsert(new SearchIndexItem(tenant, "case", "ghost-"
                + suffix, caseKey, caseKey, "Ghost", null, null,
                "ACTIVE", "running", null, null, null, null, "cmmn",
                List.of(), List.of(), List.of(), List.of(), Set.of(),
                Map.of(), "ghost", Instant.now(), null, null, false,
                false, Instant.now().minusSeconds(3600)));
        JsonNode job = ok(post("/api/search/index/rebuild"), DESIGNER,
                null);
        assertThat(job.path("status").asText()).isEqualTo("completed");
        assertThat(job.path("kind").asText()).isEqualTo("full");
        assertThat(job.path("purgedStale").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(index.find(tenant, "case", "ghost-" + suffix))
                .isEmpty();
        assertThat(searchTotal("eve")).isGreaterThanOrEqualTo(1);

        // Live claim holder (another node mid-rebuild): 409. The
        // holder row goes through JPA so its heartbeat Instant is
        // stored exactly as production claim rows are.
        String holderId = UUID.randomUUID().toString();
        SearchRebuildJobEntity holder = new SearchRebuildJobEntity();
        holder.setId(holderId);
        holder.setTenantId(tenant);
        holder.setStatus("running");
        holder.setKind("full");
        holder.setPhase("upsert:case");
        holder.setStartedAt(Instant.now());
        holder.setHeartbeatAt(Instant.now());
        holder.setClaimKey(tenant);
        jobs.saveAndFlush(holder);
        mvc.perform(as(post("/api/search/index/rebuild"), DESIGNER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("SEARCH_REBUILD_IN_PROGRESS"));
        JsonNode statusView = ok(get("/api/search/index/status"), "access-hub",
                null);
        assertThat(statusView.path("activeJob").path("id").asText())
                .isEqualTo(holderId);

        // Killed holder (heartbeat expired): reclaimed, rebuild runs,
        // index keeps serving throughout.
        SearchRebuildJobEntity killed = jobs.findById(holderId)
                .orElseThrow();
        killed.setHeartbeatAt(Instant.now().minusSeconds(3600));
        jobs.saveAndFlush(killed);
        JsonNode after = ok(post("/api/search/index/rebuild"),
                DESIGNER, null);
        assertThat(after.path("status").asText())
                .isEqualTo("completed");
        String holderStatus = jdbc.queryForObject(
                "select status from search_rebuild_job where id = ?",
                String.class, holderId);
        assertThat(holderStatus).isEqualTo("failed");
        assertThat(searchTotal("eve")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void purgeRemovesOrphansAndKeepsServingIndex() throws Exception {
        String caseKey = "srsPurge" + suffix;
        deployCase(caseKey);
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                DESIGNER, "{\"variables\":[\"customerName\"]}");
        startCase(caseKey, Map.of("customerName", "Fay Tran"));
        jdbc.update("insert into work_index_variable (id, tenant_id,"
                + " item_type, item_id, variable_name, field_name,"
                + " value_type, text_value) values (?, ?, 'case',"
                + " 'no-such-item', 'internalNote', '', 'string',"
                + " 'orphan-secret')",
                UUID.randomUUID().toString(), tenant);
        // Purge needs the design write gate.
        mvc.perform(as(post("/api/search/index/purge"), WORK))
                .andExpect(status().isForbidden());
        JsonNode job = ok(post("/api/search/index/purge"), DESIGNER,
                null);
        assertThat(job.path("status").asText()).isEqualTo("completed");
        assertThat(job.path("kind").asText()).isEqualTo("purge");
        assertThat(job.path("purged").path("variableRows").asLong())
                .isGreaterThanOrEqualTo(1);
        assertThat(awaitSearchTotal("fay", 1))
                .isGreaterThanOrEqualTo(1);
        assertThat(searchTotal("orphan-secret")).isZero();
    }

    @Test
    void refreshAndDeleteDuringRebuildEndInEngineFinalState()
            throws Exception {
        String caseKey = "srsPar" + suffix;
        deployCase(caseKey);
        ok(put("/api/search/variable-extractors/case/" + caseKey),
                DESIGNER, "{\"variables\":[\"customerName\"]}");
        int seeded = 60;
        String firstId = null;
        for (int i = 0; i < seeded; i++) {
            var instance = startCase(caseKey,
                    Map.of("customerName", "Seed" + i + "x" + suffix));
            if (firstId == null) {
                firstId = instance.getId();
            }
        }
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<Map<String, Object>> rebuild =
                    executor.submit(() -> indexing.rebuild(tenant));
            // Live writes while the rebuild runs (or just after):
            // either way the final index must match the engine.
            var late = startCase(caseKey, Map.of("customerName",
                    "Latecomer" + suffix));
            cmmnRuntimeService.terminateCaseInstance(firstId);
            Map<String, Object> job = rebuild.get();
            assertThat(job.get("status")).isEqualTo("completed");
            assertThat(awaitSearchTotal("latecomer" + suffix, 1))
                    .isGreaterThanOrEqualTo(1);
            long deadline = System.currentTimeMillis() + 5000;
            SearchIndexItem terminated = index.find(tenant, "case",
                    firstId).orElseThrow();
            while (!terminated.status().equals("terminated")
                    && !terminated.status().equals("completed")
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
                terminated = index.find(tenant, "case", firstId)
                        .orElseThrow();
            }
            assertThat(terminated.status())
                    .isIn("terminated", "completed");
            assertThat(index.find(tenant, "case", late.getId()))
                    .isPresent();
        }
    }

    @Test
    void concurrentUpsertOfSameItemKeepsOneRow() throws Exception {
        // Hub rebuild flake 2026-12-24: "Index rebuild failed: Query
        // did not return a unique result: 2 results were returned".
        // Live after-commit refresh and a rebuild upsert the same
        // item concurrently; the V9 unique keys must admit exactly
        // one row per item/variable/participant in every profile
        // (dev/Hibernate DDL included) and the losing upsert must
        // retry as an update, not fail the rebuild.
        String itemId = "race-" + suffix;
        SearchIndexItem item = new SearchIndexItem(tenant, "task",
                itemId, "raceKey", "Race", "Race task", null, null,
                "ACTIVE", "assigned", "olivia", null, null, null,
                "bpmn", List.of("olivia"), List.of(), List.of(),
                List.of(), Set.of(), Map.of("customerName", "Dana"),
                "race task dana", Instant.now(), null, null, false,
                false, Instant.now());
        int writers = 16;
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(writers)) {
            var futures = new java.util.ArrayList<Future<?>>();
            for (int i = 0; i < writers; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return index.upsert(item);
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        }
        assertThat(index.find(tenant, "task", itemId)).isPresent();
        assertThat(jdbc.queryForObject(
                "select count(*) from work_index_item"
                        + " where tenant_id = ? and item_id = ?",
                Long.class, tenant, itemId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from work_index_variable"
                        + " where tenant_id = ? and item_id = ?",
                Long.class, tenant, itemId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from work_index_participant"
                        + " where tenant_id = ? and item_id = ?",
                Long.class, tenant, itemId)).isEqualTo(1L);
    }

    // --- helpers ---

    private long searchTotal(String q) throws Exception {
        JsonNode result = ok(get("/api/search/work").param("q", q),
                WORK, null);
        return result.path("total").asLong();
    }

    // Live refresh runs on the bounded after-commit executor
    // (prod-blocker 2026-12-23), so first visibility of a started
    // case is polled briefly; rebuild/scrub/purge endpoints stay
    // synchronous and are asserted immediately.
    private long awaitSearchTotal(String q, long atLeast)
            throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        long total = searchTotal(q);
        while (total < atLeast
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
            total = searchTotal(q);
        }
        return total;
    }

    private void deployCase(String key) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="%s">
                    <cmmn:casePlanModel id="plan" name="Plan" autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key, key);
        cmmnRepositoryService.createDeployment().tenantId(tenant)
                .addString(key + ".cmmn", xml).deploy();
    }

    private org.flowable.cmmn.api.runtime.CaseInstance startCase(
            String key, Map<String, Object> variables) {
        var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(key).tenantId(tenant);
        variables.forEach(builder::variable);
        return builder.start();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String groups) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String body) throws Exception {
        var request = as(builder, groups);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        MvcResult result = mvc.perform(request)
                .andExpect(status().isOk()).andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(content);
    }
}
