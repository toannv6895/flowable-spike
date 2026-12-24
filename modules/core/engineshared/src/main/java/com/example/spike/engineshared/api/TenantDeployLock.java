package com.example.spike.engineshared.api;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Per-tenant lock around every deploy/start/evaluate path
 * that can promote or roll back a referenced DMN
 * (MRR-330/333, IDREF58/61): two concurrent starts in one
 * tenant sharing an undeployed DMN raced — A promoted, B saw
 * it deployed and started successfully, then A failed and
 * its rollback deleted the DMN B's instance still needs.
 * The same race ran through the paths outside the original
 * BPMN/CMMN deploy/start lock: an explicit DMN deploy, an
 * evaluate refresh, a decision-service deploy or an
 * app-package DMN deploy could observe A's promotion, report
 * success, and then lose it to A's rollback. Serialising
 * every promote/rollback path per tenant makes
 * ensure+command+rollback atomic against each other: a
 * successful path either completes before the failing path
 * ensures (its promotion then governs and the rollback owns
 * nothing), or waits and re-promotes for itself after the
 * rollback. Other tenants run in parallel; the lock is
 * reentrant so a BPMN start auto-deploy (MRR-329) and the
 * DMN deploy/evaluate nested inside a start nest inside it.
 *
 * <p>Cross-node (unblocked 2026-12-22): when the datasource
 * is PostgreSQL, the outermost acquire in a thread also
 * takes a session-level {@code pg_advisory_lock} on a
 * dedicated pooled connection, held until the matching
 * outermost close, so multiple backend instances serialise
 * against each other per tenant. The JVM lock is still taken
 * first (cheap, preserves in-JVM semantics and reentrancy);
 * on H2 or any non-PostgreSQL datasource the behaviour is
 * exactly the previous JVM-local lock. If the advisory lock
 * cannot be taken the acquire fails closed with
 * {@link IllegalStateException} rather than silently running
 * unprotected across nodes. The dedicated connection is
 * returned to the pool on close; if the JVM dies the session
 * ends and PostgreSQL releases the lock automatically.
 * Verified against real PostgreSQL 15 with two independent
 * lock instances/connections (TenantDeployLockPgTest).
 *
 * <p>The advisory-lock connection comes from a dedicated small
 * pool derived from the main pool's configuration, never from
 * the main pool itself (ADR-0004): the lock is held across the
 * whole deploy/start/evaluate, whose engine work needs a main
 * connection, so borrowing the lock connection from the main
 * pool means every holder waits for a second main connection
 * while holding the first — at pool-size concurrency across
 * tenants that is a self-deadlock (start-process concurrency
 * 50, pool 30). Waiters for the lock pool hold no main
 * connection, so the main pool always drains. A non-Hikari
 * main datasource (tests, custom wiring) keeps the previous
 * behaviour of borrowing from it directly.
 */
@Component
public class TenantDeployLock {

    private static final ConcurrentHashMap<String, ReentrantLock>
            LOCKS = new ConcurrentHashMap<>();

    /** Shared datasource, set by Spring on the component
     *  instance; direct {@code new TenantDeployLock()} users
     *  share it through this static, like {@link #LOCKS}. */
    private static final Logger LOG =
            LoggerFactory.getLogger(TenantDeployLock.class);

    /** Cap on dedicated lock connections per node: distinct
     *  tenants beyond this queue for the lock pool (holding no
     *  main connection) instead of exhausting the main pool. */
    static final int MAX_LOCK_CONNECTIONS = 8;
    /** Queueing budget for a lock connection: a start may wait
     *  behind other tenants' starts, it must not fail fast. */
    static final long LOCK_CONNECTION_TIMEOUT_MS = 60_000;

    private static volatile DataSource dataSource;
    private static volatile Boolean postgres;
    /** Dedicated advisory-lock pool, derived lazily from the
     *  main Hikari configuration; null until first use. */
    private static volatile HikariDataSource lockPool;
    /** Test seam: explicit lock datasource, wins over deriving. */
    private static volatile DataSource lockDataSourceForTest;

    /** Per-thread nesting depth + held DB connection per
     *  tenant, so only the outermost acquire touches the DB. */
    private static final ThreadLocal<Map<String, Held>>
            HELD = ThreadLocal.withInitial(HashMap::new);

    private static final class Held {
        int depth;
        Connection connection;
    }

    @Autowired
    public void setDataSource(DataSource ds) {
        dataSource = ds;
        postgres = null;
        closeLockPool();
    }

    /** Test/ops hook: forget the datasource (JVM lock only). */
    static void clearDataSourceForTest() {
        dataSource = null;
        postgres = null;
        lockDataSourceForTest = null;
        closeLockPool();
    }

    /** Test seam: lock connections come from {@code ds} instead
     *  of a pool derived from the main datasource. */
    static void setLockDataSourceForTest(DataSource ds) {
        lockDataSourceForTest = ds;
    }

    private static synchronized void closeLockPool() {
        HikariDataSource pool = lockPool;
        lockPool = null;
        if (pool != null) {
            pool.close();
        }
    }

    /**
     * The datasource advisory-lock connections are borrowed
     * from: the test seam when set, else a dedicated pool
     * cloned from the main Hikari configuration (same database
     * and credentials, small cap, queueing timeout), else —
     * non-Hikari main datasource — the main datasource itself.
     */
    private static DataSource lockDataSource() {
        DataSource test = lockDataSourceForTest;
        if (test != null) {
            return test;
        }
        HikariDataSource pool = lockPool;
        if (pool != null) {
            return pool;
        }
        synchronized (TenantDeployLock.class) {
            if (lockPool != null) {
                return lockPool;
            }
            DataSource main = dataSource;
            if (!(main instanceof HikariDataSource hikari)) {
                LOG.warn("tenant deploy lock: main datasource is"
                        + " not Hikari; advisory-lock connections"
                        + " borrow from the main pool");
                return main;
            }
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(hikari.getJdbcUrl());
            config.setUsername(hikari.getUsername());
            config.setPassword(hikari.getPassword());
            config.setDriverClassName(hikari.getDriverClassName());
            config.setPoolName("tenant-deploy-lock");
            config.setMaximumPoolSize(Math.max(2, Math.min(
                    MAX_LOCK_CONNECTIONS,
                    hikari.getMaximumPoolSize() / 2)));
            config.setMinimumIdle(0);
            config.setConnectionTimeout(
                    LOCK_CONNECTION_TIMEOUT_MS);
            config.setValidationTimeout(
                    hikari.getValidationTimeout());
            config.setMaxLifetime(hikari.getMaxLifetime());
            // Held legitimately for a whole deploy/start; the
            // main pool's leak threshold would false-positive.
            config.setLeakDetectionThreshold(0);
            lockPool = new HikariDataSource(config);
            return lockPool;
        }
    }

    /** Held lock; closing releases it (no checked failure). */
    public static final class LockHandle implements AutoCloseable {
        private final String key;
        private final ReentrantLock lock;
        private boolean closed;

        private LockHandle(String key, ReentrantLock lock) {
            this.key = key;
            this.lock = lock;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                releaseDb(key);
            } finally {
                lock.unlock();
            }
        }
    }

    /** Acquire the per-tenant deploy/start/evaluate lock. */
    public LockHandle acquire(String tenantId) {
        String key = tenantId == null || tenantId.isBlank()
                ? EngineDefaults.DEFAULT_TENANT : tenantId;
        ReentrantLock lock = LOCKS.computeIfAbsent(key,
                ignored -> new ReentrantLock());
        lock.lock();
        try {
            acquireDb(key);
        } catch (RuntimeException e) {
            lock.unlock();
            throw e;
        }
        return new LockHandle(key, lock);
    }

    private static boolean isPostgres() {
        Boolean cached = postgres;
        if (cached != null) {
            return cached;
        }
        DataSource ds = dataSource;
        if (ds == null) {
            return false;
        }
        try (Connection c = ds.getConnection()) {
            boolean pg = c.getMetaData().getDatabaseProductName()
                    .toLowerCase().contains("postgres");
            postgres = pg;
            return pg;
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "deploy lock: cannot inspect datasource", e);
        }
    }

    private static void acquireDb(String key) {
        Map<String, Held> held = HELD.get();
        Held h = held.get(key);
        if (h != null) {
            h.depth++;
            return;
        }
        h = new Held();
        h.depth = 1;
        if (isPostgres()) {
            try {
                Connection c = lockDataSource().getConnection();
                c.setAutoCommit(true);
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT pg_advisory_lock("
                        + "hashtext('tenant-deploy'), hashtext(?))")) {
                    ps.setString(1, key);
                    ps.execute();
                }
                h.connection = c;
            } catch (SQLException e) {
                throw new IllegalStateException(
                        "deploy lock: pg_advisory_lock failed for tenant "
                        + key, e);
            }
        }
        held.put(key, h);
    }

    private static void releaseDb(String key) {
        Map<String, Held> held = HELD.get();
        Held h = held.get(key);
        if (h == null) {
            return;
        }
        if (--h.depth > 0) {
            return;
        }
        held.remove(key);
        if (h.connection != null) {
            try (Connection c = h.connection;
                 PreparedStatement ps = c.prepareStatement(
                        "SELECT pg_advisory_unlock("
                        + "hashtext('tenant-deploy'), hashtext(?))")) {
                ps.setString(1, key);
                ps.execute();
            } catch (SQLException e) {
                // Closing the session releases the lock anyway;
                // never mask the caller's outcome.
            }
        }
    }
}
