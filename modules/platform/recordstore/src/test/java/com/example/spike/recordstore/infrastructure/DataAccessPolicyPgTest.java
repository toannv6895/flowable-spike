package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;

/**
 * PostgreSQL thật GĐ5 lát A: V43 + repository draft/publish/retire,
 * một published duy nhất mỗi (tenant, key). Bỏ qua khi PG_TEST_URL
 * chưa đặt, vd PG_TEST_URL=jdbc:postgresql://127.0.0.1:18091/gd5a.
 * Schema riêng gd5a_test, migration áp từ file thật.
 */
class DataAccessPolicyPgTest {

    private static JdbcDataAccessPolicyRepository repository;

    @BeforeAll
    static void setUp() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(System.getenv().getOrDefault("PG_TEST_USER", "postgres"));
        ds.setPassword(System.getenv().getOrDefault("PG_TEST_PASSWORD", ""));
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("drop schema if exists gd5a_test cascade");
            st.execute("create schema gd5a_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd5a_test");
            st.execute("set search_path to gd5a_test");
            Path migration = Path.of("../../../app/src/main/resources/"
                    + "db/migration/V46__data_access_policy.sql");
            st.execute(Files.readString(migration));
        }
        ds.setCurrentSchema("gd5a_test,public");
        repository = new JdbcDataAccessPolicyRepository(
                new JdbcTemplate(ds));
    }

    @Test
    void draftPublishRetireRoundTrip() {
        DataGrant grant = new DataGrant(DataGrant.SubjectKind.GROUP,
                "sales", "salesOrder", Set.of(Operation.READ),
                "{\"op\":\"cmp\",\"field\":\"region\",\"cmp\":\"eq\","
                        + "\"subjectAttr\":\"region\"}",
                FieldAccess.READ,
                Map.of("salary", FieldAccess.HIDDEN), Set.of());
        DataAccessPolicy draft = new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 1,
                DataAccessPolicy.Status.DRAFT, List.of(grant), null);
        repository.upsertDraft(draft, "root", Instant.now());
        assertEquals(1, repository.findDraft("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY)
                .orElseThrow().version());

        DataAccessPolicy published = new DataAccessPolicy("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, 1,
                DataAccessPolicy.Status.PUBLISHED, List.of(grant),
                "a".repeat(64));
        assertTrue(repository.markPublished(published, "root",
                Instant.now()));
        DataAccessPolicy loaded = repository.findPublished("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY).orElseThrow();
        assertEquals(List.of(grant), loaded.safeGrants());
        assertEquals("a".repeat(64), loaded.contentHash());

        assertTrue(repository.markRetired("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY, "root",
                Instant.now()));
        assertTrue(repository.findPublished("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY).isEmpty());
        assertEquals(1, repository.findVersions("tenant-a",
                DataAccessPolicy.DEFAULT_POLICY_KEY).size());
    }
}
