package com.example.spike.recordstore.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.Statement;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * Kho chính sách GĐ5 trên PostgreSQL thật: vòng đời draft →
 * publish (retire bản cũ) → retire, cách ly tenant, một draft
 * duy nhất. Bỏ qua khi PG_TEST_URL chưa đặt.
 */
class JdbcDataAccessPolicyStorePgTest {

    private static JdbcDataAccessPolicyStore store;

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource adminDs = new PGSimpleDataSource();
        adminDs.setUrl(url);
        adminDs.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        adminDs.setPassword(System.getenv().getOrDefault(
                "PG_TEST_PASSWORD", ""));
        try (Connection conn = adminDs.getConnection();
                Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd5c_policy_test CASCADE");
            st.execute("CREATE SCHEMA gd5c_policy_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd5c_policy_test");
        }
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd5c_policy_test,public");
        store = new JdbcDataAccessPolicyStore(ds);
    }

    @Test
    void lifecycleAndTenantIsolation() {
        var draft = store.upsertDraft("tenant-a", "sales-own", "[]",
                "admin-1");
        assertEquals(1, draft.version());
        assertEquals("draft", draft.status());
        // Sửa draft tái dùng version, không sinh version mới.
        var edited = store.upsertDraft("tenant-a", "sales-own",
                "[{\"subject\":{\"kind\":\"group\",\"key\":\"sales\"},"
                        + "\"typeKey\":\"asset\","
                        + "\"operations\":[\"read\"]}]",
                "admin-1");
        assertEquals(1, edited.version());

        var published = store.publish("tenant-a", "sales-own",
                "sha256:abc", "admin-1").orElseThrow();
        assertEquals("published", published.status());
        assertEquals("sha256:abc", published.contentHash());
        assertTrue(store.findDraft("tenant-a", "sales-own").isEmpty());

        var draft2 = store.upsertDraft("tenant-a", "sales-own", "[]",
                "admin-1");
        assertEquals(2, draft2.version());
        store.publish("tenant-a", "sales-own", "sha256:def",
                "admin-1");
        assertEquals("retired",
                store.find("tenant-a", "sales-own", 1).orElseThrow()
                        .status());
        assertEquals(2, store.findPublished("tenant-a", "sales-own")
                .orElseThrow().version());

        assertTrue(store.retire("tenant-a", "sales-own", "admin-1"));
        assertFalse(store.retire("tenant-a", "sales-own", "admin-1"));
        assertTrue(store.findPublished("tenant-a", "sales-own")
                .isEmpty());

        // Tenant khác không thấy, không publish/retire được.
        assertTrue(store.list("tenant-b").isEmpty());
        assertTrue(store.publish("tenant-b", "sales-own", "sha256:x",
                "admin-2").isEmpty());
        assertFalse(store.retire("tenant-b", "sales-own", "admin-2"));
    }
}
