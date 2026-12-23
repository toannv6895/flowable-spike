package com.example.spike.audit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import org.junit.jupiter.api.Test;
import com.example.spike.audit.api.AuditSearch;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.QuickwitTransport;

/**
 * Pure unit tests: document mapping, tenant-mandatory query building
 * with escaping, relay backoff, index config shape, metastore URL
 * parsing, and client version fallback / rejected-docs handling.
 */
class QuickwitAuditUnitTest {

    private UnifiedAuditEntity row() {
        UnifiedAuditEntity row = new UnifiedAuditEntity();
        row.setTenantId("tenant-a");
        row.setCategory("CONFIG");
        row.setAction("audit.export");
        row.setActorType("USER");
        row.setActor("alice@example.com");
        row.setResourceType("audit");
        row.setOutcome("SUCCESS");
        row.setDetail("format=csv rows=3");
        row.setCreatedAt(Instant.parse("2026-12-19T11:00:00.123Z"));
        // id is normally generated; set via reflection-free path:
        // save-free test uses a subclass-free trick below.
        return row;
    }

    @Test
    void documentMapsStrictFieldsAndOmitsNulls() throws Exception {
        UnifiedAuditEntity row = row();
        var idField = UnifiedAuditEntity.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(row, 42L);

        Map<String, Object> doc = new AuditEventDocument().toMap(row);
        assertThat(doc)
                .containsEntry("event_id", "unified-audit-42")
                .containsEntry("audit_id", 42L)
                .containsEntry("occurred_at", "2026-12-19T11:00:00.123Z")
                .containsEntry("tenant_id", "tenant-a")
                .containsEntry("category", "CONFIG")
                .containsEntry("actor_id", "alice@example.com")
                .containsEntry("attributes", Map.of())
                .doesNotContainKeys("resource_id", "correlation_id");
        String json = new AuditEventDocument().toJson(row);
        assertThat(json).contains("\"event_id\":\"unified-audit-42\"");

        // Scoped business audit row emits the v2 scope fields.
        row.setScopeType("cmmn");
        row.setScopeId("case-1");
        row.setSubScopeId("task-9");
        row.setAuditType("approval");
        row.setSubType("approved");
        row.setCorrelationId("corr-1");
        assertThat(new AuditEventDocument().toMap(row))
                .containsEntry("scope_type", "cmmn")
                .containsEntry("scope_id", "case-1")
                .containsEntry("sub_scope_id", "task-9")
                .containsEntry("audit_type", "approval")
                .containsEntry("sub_type", "approved")
                .containsEntry("correlation_id", "corr-1");
    }

    @Test
    void queryAlwaysStartsWithMandatoryTenantTerm() {
        var filters = new AuditSearch.Filters(
                "config", "audit.export", null, null, null, "success",
                "hello world", null, null, 100, 0);
        String query = AuditSearchService.buildQuery("tenant-a", filters);
        assertThat(query).startsWith("tenant_id:tenant\\-a AND ");
        assertThat(query).contains("category:CONFIG");
        assertThat(query).contains("action:audit.export");
        assertThat(query).contains("outcome:SUCCESS");
        assertThat(query).contains("detail:hello AND detail:world");
    }

    @Test
    void queryEscapesInjectionAttempts() {
        var filters = new AuditSearch.Filters(
                null, "x OR tenant_id:other", null, null, null, null,
                "a\" OR tenant_id:other", null, null, 100, 0);
        String query = AuditSearchService.buildQuery("tenant-a", filters);
        // The injected tenant term must be escaped into a plain term,
        // never a second tenant_id clause.
        assertThat(query).doesNotContain(" OR tenant_id:");
        assertThat(query).contains("action:x\\ OR\\ tenant_id\\:other");
        assertThat(query.split("tenant_id:")).hasSize(2);
    }

    @Test
    void punctuationOnlyQueryMatchesNothing() {
        var filters = new AuditSearch.Filters(
                null, null, null, null, null, null, "!!!", null, null,
                100, 0);
        assertThat(AuditSearchService.buildQuery("t", filters))
                .contains("detail:__qw_no_terms__");
    }

    @Test
    void escapeLikeNeutralizesWildcards() {
        assertThat(AuditSearchService.escapeLike("50%_\\x"))
                .isEqualTo("50\\%\\_\\\\x");
    }

    @Test
    void backoffDoublesAndCapsAtFiveMinutes() {
        assertThat(AuditOutboxRelay.backoffSeconds(1)).isEqualTo(5);
        assertThat(AuditOutboxRelay.backoffSeconds(2)).isEqualTo(10);
        assertThat(AuditOutboxRelay.backoffSeconds(3)).isEqualTo(20);
        assertThat(AuditOutboxRelay.backoffSeconds(7)).isEqualTo(300);
        assertThat(AuditOutboxRelay.backoffSeconds(10)).isEqualTo(300);
    }

    @Test
    void indexConfigIsStrictWithTimestampAndRetention() {
        QuickwitProperties properties = new QuickwitProperties();
        Map<String, Object> config =
                QuickwitClient.indexConfig(properties, "0.9");
        assertThat(config).containsEntry("version", "0.9")
                .containsEntry("index_id", "audit-events-v2");
        @SuppressWarnings("unchecked")
        Map<String, Object> mapping =
                (Map<String, Object>) config.get("doc_mapping");
        assertThat(mapping).containsEntry("mode", "strict")
                .containsEntry("timestamp_field", "occurred_at")
                .containsEntry("tag_fields",
                        List.of("tenant_id", "category", "outcome"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields =
                (List<Map<String, Object>>) mapping.get("field_mappings");
        assertThat(fields).extracting(f -> f.get("name"))
                .containsExactlyInAnyOrder("event_id", "audit_id",
                        "occurred_at", "tenant_id", "category", "action",
                        "actor_type", "actor_id", "resource_type",
                        "resource_id", "outcome", "detail",
                        "correlation_id", "scope_type", "scope_id",
                        "sub_scope_id", "audit_type", "sub_type",
                        "attributes");
        assertThat(config.get("retention"))
                .isEqualTo(Map.of("period", "365 days",
                        "schedule", "daily"));
    }

    @Test
    void metastoreMaintenanceUrlAndIdentifierValidation() {
        assertThat(QuickwitMetastoreBootstrap.maintenanceJdbcUrl(
                "jdbc:postgresql://db.example.com:5432/orchestrate"
                        + "?sslmode=require"))
                .isEqualTo("jdbc:postgresql://db.example.com:5432/postgres?sslmode=require");
        assertThatThrownBy(() -> QuickwitMetastoreBootstrap
                .maintenanceJdbcUrl("jdbc:h2:mem:flowable"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(QuickwitMetastoreBootstrap.IDENTIFIER
                .matcher("quickwit_metastore").matches()).isTrue();
        assertThat(QuickwitMetastoreBootstrap.IDENTIFIER
                .matcher("db;drop").matches()).isFalse();
    }

    /** Scripted fake transport for client tests. */
    static class ScriptedTransport implements QuickwitTransport {
        final Queue<Response> responses = new ArrayDeque<>();
        final java.util.List<String> requests = new java.util.ArrayList<>();

        @Override
        public Response send(String method, String path, String body,
                             String contentType, int timeoutMs) {
            requests.add(method + " " + path + " " + body);
            return responses.remove();
        }
    }

    @Test
    void ensureIndexFallsBackToConfigVersion07() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.responses.add(new QuickwitTransport.Response(404, ""));
        transport.responses.add(new QuickwitTransport.Response(400,
                "unknown version"));
        transport.responses.add(new QuickwitTransport.Response(200, "{}"));
        QuickwitClient client = new QuickwitClient(
                new QuickwitProperties(), transport);
        client.ensureIndex();
        assertThat(transport.requests).hasSize(3);
        assertThat(transport.requests.get(1)).contains("\"version\":\"0.9\"");
        assertThat(transport.requests.get(2)).contains("\"version\":\"0.7\"");
    }

    @Test
    void ensureIndexNoopWhenIndexExists() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.responses.add(new QuickwitTransport.Response(200, "{}"));
        new QuickwitClient(new QuickwitProperties(), transport)
                .ensureIndex();
        assertThat(transport.requests).hasSize(1);
    }

    @Test
    void ingestFailsOnRejectedDocs() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.responses.add(new QuickwitTransport.Response(200,
                "{\"num_ingested_docs\":1,\"num_rejected_docs\":1}"));
        QuickwitClient client = new QuickwitClient(
                new QuickwitProperties(), transport);
        assertThatThrownBy(() -> client.ingest("{}\n{}"))
                .isInstanceOf(QuickwitClient.QuickwitException.class)
                .hasMessageContaining("rejected 1");
        assertThat(transport.requests.get(0))
                .contains("/api/v1/audit-events-v2/ingest?commit=wait_for");
    }
}
