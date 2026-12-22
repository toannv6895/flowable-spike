package com.example.spike.modeling.application;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import javax.sql.DataSource;

import com.example.spike.modeling.domain.ModelingDefaults;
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
 */
@Component
public class TenantDeployLock {

    private static final ConcurrentHashMap<String, ReentrantLock>
            LOCKS = new ConcurrentHashMap<>();

    /** Shared datasource, set by Spring on the component
     *  instance; direct {@code new TenantDeployLock()} users
     *  share it through this static, like {@link #LOCKS}. */
    private static volatile DataSource dataSource;
    private static volatile Boolean postgres;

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
    }

    /** Test/ops hook: forget the datasource (JVM lock only). */
    static void clearDataSourceForTest() {
        dataSource = null;
        postgres = null;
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
                ? ModelingDefaults.DEFAULT_TENANT : tenantId;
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
                Connection c = dataSource.getConnection();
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
