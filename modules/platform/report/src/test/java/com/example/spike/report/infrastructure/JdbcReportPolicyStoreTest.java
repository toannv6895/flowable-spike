package com.example.spike.report.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.domain.ReportAclPolicy;

/**
 * JDBC store on H2 with the V66 table shape (jsonb as varchar):
 * draft upsert, publish retire, ACL replace, tenant isolation.
 * The migration itself runs on PostgreSQL; SQL here is portable.
 */
class JdbcReportPolicyStoreTest {

    private JdbcReportPolicyStore store;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:report-policy-"
                + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("create table report_designer_definition ("
                + "id uuid primary key, tenant_id varchar not null, "
                + "report_key varchar not null, "
                + "version int not null, status varchar not null, "
                + "definition_json varchar not null, "
                + "content_hash varchar not null, "
                + "created_at timestamp with time zone not null, "
                + "created_by varchar not null, "
                + "updated_at timestamp with time zone not null, "
                + "updated_by varchar not null, "
                + "published_at timestamp with time zone, "
                + "published_by varchar, "
                + "unique (tenant_id, report_key, version))");
        // H2 has no partial indexes; generated keys give the
        // same one-draft/one-published uniqueness as V66.
        jdbc.execute("alter table report_designer_definition "
                + "add column draft_key varchar generated "
                + "always as (case when status = 'draft' "
                + "then tenant_id || '/' || report_key end)");
        jdbc.execute("alter table report_designer_definition "
                + "add column published_key varchar generated "
                + "always as (case when status = 'published' "
                + "then tenant_id || '/' || report_key end)");
        jdbc.execute("create unique index "
                + "uq_report_designer_one_draft "
                + "on report_designer_definition (draft_key)");
        jdbc.execute("create unique index "
                + "uq_report_designer_one_published "
                + "on report_designer_definition (published_key)");
        jdbc.execute("create table report_designer_acl ("
                + "tenant_id varchar not null, "
                + "report_key varchar not null, "
                + "subject_type varchar not null, "
                + "subject_id varchar not null, "
                + "action varchar not null, "
                + "effect varchar not null, "
                + "created_at timestamp with time zone not null, "
                + "created_by varchar not null, "
                + "primary key (tenant_id, report_key, "
                + "subject_type, subject_id, action, effect))");
        store = new JdbcReportPolicyStore(jdbc);
    }

    private ReportPolicyStore.StoredDefinition def(
            String tenant, int version, String status,
            String name) {
        return new ReportPolicyStore.StoredDefinition(tenant,
                "hoa-don", version, status,
                Map.of("key", "hoa-don", "name", name,
                        "version", version, "status", status),
                "sha256:" + "a".repeat(64));
    }

    @Test
    void draftPublishRetireAndTenantIsolation() {
        Instant now = Instant.now();
        store.upsertDraft(def("tenant-a", 1, "draft", "v1"),
                "user-a", now);
        // Upsert replaces the same draft version.
        store.upsertDraft(def("tenant-a", 1, "draft", "v1b"),
                "user-a", now);
        assertEquals("v1b", store.findDraft("tenant-a", "hoa-don")
                .orElseThrow().definition().get("name"));
        assertTrue(store.markPublished(
                def("tenant-a", 1, "published", "v1b"),
                "user-a", now));
        assertTrue(store.findDraft("tenant-a", "hoa-don")
                .isEmpty());
        assertEquals(1, store.findPublished("tenant-a", "hoa-don")
                .orElseThrow().version());
        // Next draft version publishes and retires the old one.
        store.upsertDraft(def("tenant-a", 2, "draft", "v2"),
                "user-a", now);
        assertTrue(store.markPublished(
                def("tenant-a", 2, "published", "v2"),
                "user-a", now));
        assertEquals(2, store.findPublished("tenant-a", "hoa-don")
                .orElseThrow().version());
        assertEquals(2, store.maxVersion("tenant-a", "hoa-don"));
        assertEquals(2, store.findVersions("tenant-a", "hoa-don")
                .size());
        // Cross-tenant sees nothing.
        assertTrue(store.findPublished("tenant-b", "hoa-don")
                .isEmpty());
        assertEquals(0, store.maxVersion("tenant-b", "hoa-don"));
    }

    @Test
    void draftCasOnlyOneWriterOnSameHashWins() {
        // L59 seeded pairwise: hai writer cùng dựa trên hash A,
        // writer đầu thắng (hash B), writer sau CAS phải false và
        // bản thắng còn nguyên; hash đúng hiện tại thì qua.
        Instant now = Instant.now();
        var base = new ReportPolicyStore.StoredDefinition(
                "tenant-a", "hoa-don", 1, "draft",
                Map.of("key", "hoa-don", "name", "base"), "hash-a");
        store.upsertDraft(base, "user-a", now);
        var winner = new ReportPolicyStore.StoredDefinition(
                "tenant-a", "hoa-don", 1, "draft",
                Map.of("key", "hoa-don", "name", "winner"), "hash-b");
        var loser = new ReportPolicyStore.StoredDefinition(
                "tenant-a", "hoa-don", 1, "draft",
                Map.of("key", "hoa-don", "name", "loser"), "hash-c");
        assertTrue(store.upsertDraftIfHash(winner, "user-a", now,
                "hash-a"));
        assertFalse(store.upsertDraftIfHash(loser, "user-b", now,
                "hash-a"));
        assertEquals("winner", store.findDraft("tenant-a", "hoa-don")
                .orElseThrow().definition().get("name"));
        assertTrue(store.upsertDraftIfHash(loser, "user-b", now,
                "hash-b"));
        // Tenant khác không CAS được vào bản nháp này.
        var cross = new ReportPolicyStore.StoredDefinition(
                "tenant-b", "hoa-don", 1, "draft",
                Map.of("key", "hoa-don", "name", "cross"), "hash-d");
        assertFalse(store.upsertDraftIfHash(cross, "user-x", now,
                "hash-c"));
    }

    @Test
    void aclReplaceIsTenantScoped() {
        Instant now = Instant.now();
        store.replaceAcl("tenant-a", "hoa-don", List.of(
                new ReportAclPolicy.Entry("group", "ke-toan",
                        "export", "allow"),
                new ReportAclPolicy.Entry("user", "user-x",
                        "export", "deny")), "admin", now);
        assertEquals(2, store.aclEntries("tenant-a", "hoa-don")
                .size());
        assertTrue(store.aclEntries("tenant-b", "hoa-don")
                .isEmpty());
        store.replaceAcl("tenant-a", "hoa-don", List.of(),
                "admin", now);
        assertTrue(store.aclEntries("tenant-a", "hoa-don")
                .isEmpty());
    }
}
