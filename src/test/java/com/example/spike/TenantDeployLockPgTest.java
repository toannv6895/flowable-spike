package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.example.spike.modeling.application.TenantDeployLock;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * Cross-node deploy lock against real PostgreSQL: while one
 * holder owns the tenant lock, an independent connection
 * (another backend instance) cannot take the same advisory
 * lock, a different tenant is unaffected, nesting is
 * reentrant, and release frees the lock. Skipped unless
 * PG_TEST_URL/PG_TEST_USER/PG_TEST_PASSWORD are set, e.g.
 * PG_TEST_URL=jdbc:postgresql://127.0.0.1:5433/spike.
 */
class TenantDeployLockPgTest {

    private static PGSimpleDataSource ds;

    @BeforeAll
    static void setup() {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(System.getenv().getOrDefault("PG_TEST_USER", "postgres"));
        ds.setPassword(System.getenv().getOrDefault("PG_TEST_PASSWORD", ""));
        new TenantDeployLock().setDataSource(ds);
    }

    @AfterAll
    static void teardown() throws Exception {
        if (ds != null) {
            // Restore JVM-only behaviour for other tests.
            var m = TenantDeployLock.class
                    .getDeclaredMethod("clearDataSourceForTest");
            m.setAccessible(true);
            m.invoke(null);
        }
    }

    private boolean tryAdvisory(String tenant) throws Exception {
        try (Connection c = ds.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT pg_try_advisory_lock("
                     + "hashtext('tenant-deploy'), hashtext(?))")) {
            ps.setString(1, tenant);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                boolean got = rs.getBoolean(1);
                if (got) {
                    try (PreparedStatement un = c.prepareStatement(
                            "SELECT pg_advisory_unlock("
                            + "hashtext('tenant-deploy'), hashtext(?))")) {
                        un.setString(1, tenant);
                        un.execute();
                    }
                }
                return got;
            }
        }
    }

    @Test
    void advisoryLockExcludesOtherConnectionPerTenant() throws Exception {
        TenantDeployLock lock = new TenantDeployLock();
        try (var outer = lock.acquire("tenant-pg-a")) {
            assertThat(tryAdvisory("tenant-pg-a"))
                    .as("other node must not take held tenant lock")
                    .isFalse();
            assertThat(tryAdvisory("tenant-pg-b"))
                    .as("other tenant unaffected")
                    .isTrue();
            try (var nested = lock.acquire("tenant-pg-a")) {
                assertThat(tryAdvisory("tenant-pg-a")).isFalse();
            }
            assertThat(tryAdvisory("tenant-pg-a"))
                    .as("still held after nested close")
                    .isFalse();
        }
        assertThat(tryAdvisory("tenant-pg-a"))
                .as("released after outermost close")
                .isTrue();
    }

    @Test
    void secondThreadBlocksUntilRelease() throws Exception {
        TenantDeployLock lock = new TenantDeployLock();
        CountDownLatch entered = new CountDownLatch(1);
        AtomicBoolean acquired = new AtomicBoolean(false);
        Thread t = new Thread(() -> {
            try (var h = lock.acquire("tenant-pg-c")) {
                acquired.set(true);
                entered.countDown();
            }
        });
        try (var held = lock.acquire("tenant-pg-c")) {
            t.start();
            assertThat(entered.await(2, TimeUnit.SECONDS))
                    .as("second acquire blocks while held")
                    .isFalse();
            assertThat(acquired.get()).isFalse();
        }
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        t.join(10_000);
    }
}
