package com.example.spike.audit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.example.spike.audit.api.AuditDefaults;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitConstants;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.QuickwitTransport;

/**
 * Quickwit audit backend: transactional outbox capture (redacted
 * payload), PostgreSQL fallback search with tenant isolation and
 * permission gates, exact stats/aggregations, Hub status + rebuild,
 * relay delivery/failure against a fake Quickwit transport, and
 * Quickwit search with duplicate dedup + degraded fallback.
 * Quickwit is disabled by default; tests flip the properties bean.
 */
@SpringBootTest
class QuickwitAuditBackendTest {

    /** Fake Quickwit: records requests, serves canned responses. */
    static class FakeTransport implements QuickwitTransport {
        final List<String> requests = new CopyOnWriteArrayList<>();
        volatile boolean indexExists;
        volatile boolean failIngest;
        volatile boolean failSearch;
        volatile String searchBody = "{\"num_hits\":0,\"hits\":[]}";

        @Override
        public Response send(String method, String path, String body,
                             String contentType, int timeoutMs)
                throws Exception {
            requests.add(method + " " + path + " " + body);
            if (path.equals(QuickwitConstants.PATH_HEALTH_READY)) {
                return new Response(200, "{}");
            }
            if (method.equals("GET")
                    && path.equals(QuickwitConstants.indexPath(
                            QuickwitConstants.DEFAULT_INDEX))) {
                return new Response(indexExists ? 200 : 404, "{}");
            }
            if (method.equals("POST")
                    && path.equals(QuickwitConstants.PATH_INDEXES)) {
                indexExists = true;
                return new Response(200, "{}");
            }
            if (path.contains("/ingest")) {
                if (failIngest) {
                    return new Response(500, "ingest down");
                }
                long lines = body == null || body.isBlank() ? 0
                        : body.lines().count();
                return new Response(200, "{\"num_ingested_docs\":" + lines
                        + ",\"num_rejected_docs\":0}");
            }
            if (path.contains("/search")) {
                if (failSearch) {
                    throw new java.io.IOException("quickwit down");
                }
                return new Response(200, searchBody);
            }
            if (path.contains("/describe")) {
                return new Response(200, "{\"num_published_docs\":42}");
            }
            return new Response(404, "{}");
        }
    }

    @TestConfiguration
    static class FakeConfig {
        @Bean
        @Primary
        FakeTransport fakeTransport() {
            return new FakeTransport();
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired UnifiedAuditService audit;
    @Autowired AuditOutboxRepository outboxRepository;
    @Autowired AuditOutboxRelay relay;
    @Autowired QuickwitProperties properties;
    @Autowired FakeTransport fake;
    @Autowired QuickwitClient client;

    private MockMvc mvc;
    private final String tenant = "qw-" + System.nanoTime();
    private final String otherTenant = "qw-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        // Shared singleton state must not leak between tests: the
        // fake transport, and the client circuit breaker (a health
        // probe against the healthy fake closes it).
        fake.failIngest = false;
        fake.failSearch = false;
        fake.searchBody = "{\"num_hits\":0,\"hits\":[]}";
        fake.requests.clear();
        assertThat(client.health()).isTrue();
    }

    @AfterEach
    void restore() {
        properties.setEnabled(false);
        fake.failIngest = false;
        fake.failSearch = false;
    }

    private MockHttpServletRequestBuilder asHub(
            MockHttpServletRequestBuilder request, String tenantId) {
        return request.header("X-User", "operator")
                .header("X-Tenant", tenantId)
                .header("X-Groups", "access-forms,access-hub");
    }

    private Long record(String tenantId, String action, String detail) {
        return audit.record(tenantId, AuditDefaults.CONFIG, action,
                "alice", "audit", null, AuditDefaults.SUCCESS, detail);
    }

    @Test
    void captureOutboxAndPostgresFallbackSearch() throws Exception {
        Long id = record(tenant, "qw.test",
                "hello quickwit world password=hunter2");
        record(otherTenant, "qw.test", "hello quickwit other tenant");
        assertThat(id).isNotNull();

        var outbox = outboxRepository.findByAuditId(id).orElseThrow();
        assertThat(outbox.getStatus()).isEqualTo(QuickwitConstants.PENDING);
        assertThat(outbox.getEventId())
                .isEqualTo(QuickwitConstants.eventId(id));
        assertThat(outbox.getPayloadJson())
                .contains("\"tenant_id\":\"" + tenant + "\"")
                .contains("[redacted]")
                .doesNotContain("hunter2");

        // Disabled Quickwit: PostgreSQL source, not degraded,
        // tenant-isolated.
        mvc.perform(asHub(get("/api/audit/search"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("postgres"))
                .andExpect(jsonPath("$.degraded").value(false))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].action").value("qw.test"))
                .andExpect(jsonPath("$.items[0].tenantId").value(tenant));
        mvc.perform(asHub(get("/api/audit/search").param("q", "quickwit"),
                        tenant))
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(asHub(get("/api/audit/search").param("q", "nomatch"),
                        tenant))
                .andExpect(jsonPath("$.items.length()").value(0));

        // Permission gate: ordinary group 403, empty identity 403
        // (no system bypass on audit reads, wave1 hub-audit).
        mvc.perform(get("/api/audit/search")
                        .header("X-User", "bob")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms,approvers"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/audit/search"))
                .andExpect(status().isForbidden());

        mvc.perform(asHub(get("/api/audit/stats"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exact").value(true))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(asHub(get("/api/audit/aggregations"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("postgres"))
                .andExpect(jsonPath("$.byAction[0].key").value("qw.test"))
                .andExpect(jsonPath("$.byAction[0].count").value(1));

        // Hub status: access-hub only, no system bypass.
        mvc.perform(asHub(get("/api/hub/audit-index"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.index").doesNotExist())
                .andExpect(jsonPath("$.outbox.pending").value(1));
        mvc.perform(get("/api/hub/audit-index"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/hub/audit-index")
                        .header("X-User", "bob")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "approvers"))
                .andExpect(status().isForbidden());
    }

    @Test
    void rebuildRequeuesMissingAndSentRows() throws Exception {
        // Rebuild is only available while the index+relay are on
        // (503 otherwise, so queued rows always drain).
        properties.setEnabled(true);
        Long first = record(tenant, "qw.rebuild", "one");
        Long second = record(tenant, "qw.rebuild", "two");
        // Simulate pre-capture row (no outbox) + already-sent row.
        outboxRepository.delete(
                outboxRepository.findByAuditId(first).orElseThrow());
        var sent = outboxRepository.findByAuditId(second).orElseThrow();
        sent.setStatus(QuickwitConstants.SENT);
        sent.setSentAt(Instant.now());
        outboxRepository.save(sent);

        mvc.perform(asHub(post("/api/hub/audit-index/rebuild"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scanned").value(2))
                .andExpect(jsonPath("$.queued").value(2));
        assertThat(outboxRepository.findByAuditId(first).orElseThrow()
                .getStatus()).isEqualTo(QuickwitConstants.PENDING);
        assertThat(outboxRepository.findByAuditId(second).orElseThrow()
                .getStatus()).isEqualTo(QuickwitConstants.PENDING);

        // Second rebuild: everything already PENDING still counts as
        // queued (it will relay), never queued=0 with pending rows.
        mvc.perform(asHub(post("/api/hub/audit-index/rebuild"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queued").value(3));
    }

    @Test
    void relayDeliversAndQuickwitSearchDedupes() throws Exception {
        Long id = record(tenant, "qw.relay", "relay me");
        String eventId = QuickwitConstants.eventId(id);
        String hit = "{\"event_id\":\"" + eventId + "\",\"audit_id\":" + id
                + ",\"occurred_at\":\"2026-12-19T11:00:00Z\""
                + ",\"tenant_id\":\"" + tenant + "\""
                + ",\"category\":\"CONFIG\",\"action\":\"qw.relay\""
                + ",\"actor_type\":\"USER\",\"actor_id\":\"alice\""
                + ",\"outcome\":\"SUCCESS\",\"detail\":\"relay me\"}";
        String older = hit.replace(eventId, "unified-audit-1")
                .replace("\"audit_id\":" + id, "\"audit_id\":1")
                .replace("2026-12-19T11:00:00Z", "2026-12-18T11:00:00Z");
        // Duplicate of the same event (at-least-once) + one older hit.
        fake.searchBody = "{\"num_hits\":3,\"hits\":[" + hit + "," + hit
                + "," + older + "]}";

        properties.setEnabled(true);
        int sent = relay.runOnce();
        assertThat(sent).isGreaterThanOrEqualTo(1);
        var outbox = outboxRepository.findByAuditId(id).orElseThrow();
        assertThat(outbox.getStatus()).isEqualTo(QuickwitConstants.SENT);
        assertThat(outbox.getSentAt()).isNotNull();
        assertThat(fake.requests)
                .anyMatch(r -> r.contains("/ingest?commit=wait_for")
                        && r.contains(eventId));
        assertThat(fake.requests)
                .anyMatch(r -> r.startsWith("POST /api/v1/indexes")
                        && r.contains("\"mode\":\"strict\""));

        mvc.perform(asHub(get("/api/audit/search"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("quickwit"))
                .andExpect(jsonPath("$.degraded").value(false))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].eventId").value(eventId));
        // Tenant term is mandatory in the query sent to Quickwit.
        assertThat(fake.requests)
                .anyMatch(r -> r.contains("/search")
                        && r.contains("tenant_id:"));

        // Quickwit down while enabled: degraded PostgreSQL fallback.
        fake.failSearch = true;
        mvc.perform(asHub(get("/api/audit/search"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("postgres"))
                .andExpect(jsonPath("$.degraded").value(true))
                .andExpect(jsonPath("$.items.length()").value(1));

        // Hub status sees reachability + published doc count once
        // Quickwit is back (health probes through the circuit).
        fake.failSearch = false;
        mvc.perform(asHub(get("/api/hub/audit-index"), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reachable").value(true))
                .andExpect(jsonPath("$.indexDocCount").value(42));
    }

    @Test
    void relayFailureBacksOff() {
        Long id = record(tenant, "qw.fail", "will fail once");
        fake.failIngest = true;
        properties.setEnabled(true);
        relay.runOnce();
        var outbox = outboxRepository.findByAuditId(id).orElseThrow();
        assertThat(outbox.getStatus()).isEqualTo(QuickwitConstants.PENDING);
        assertThat(outbox.getAttempts()).isGreaterThanOrEqualTo(1);
        assertThat(outbox.getLastError()).contains("ingest");
        assertThat(outbox.getNextAttemptAt())
                .isAfter(Instant.now().minusSeconds(1));
    }
}
