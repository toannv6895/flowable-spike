package com.example.spike.engineshared.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Pool-deadlock regression (ADR-0004): the advisory-lock
 * connection must not come from the main pool. With a main pool
 * of 2 and 4 tenants starting concurrently, each holder keeps
 * its lock connection while borrowing a main connection for the
 * engine work; if the lock borrowed from the main pool, the
 * first two holders would hold both main connections as locks
 * and wait forever for a second one (start-process concurrency
 * above pool size, measured at concurrency 50 / pool 30).
 * Here lock connections come from their own pool of 2: two
 * tenants proceed, two queue holding no main connection, and
 * all four complete.
 */
class TenantDeployLockPoolTest {

    @AfterEach
    void clear() {
        TenantDeployLock.clearDataSourceForTest();
    }

    @Test
    void concurrentTenantsAboveMainPoolSizeDoNotDeadlock()
            throws Exception {
        FakePool mainPool = new FakePool(2);
        FakePool lockPool = new FakePool(2);
        TenantDeployLock lock = new TenantDeployLock();
        lock.setDataSource(mainPool);
        TenantDeployLock.setLockDataSourceForTest(lockPool);
        // Warm the PostgreSQL detection cache so its one main-pool
        // borrow is not counted in the concurrent phase.
        try (var warm = lock.acquire("pool-warmup")) {
        }
        mainPool.borrowed.set(0);
        lockPool.borrowed.set(0);

        int tenants = 4;
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(tenants);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < tenants; i++) {
                String tenant = "pool-tenant-" + i;
                futures.add(executor.submit(() -> {
                    start.await();
                    try (var held = lock.acquire(tenant);
                         Connection work = mainPool.getConnection()) {
                        // Engine work while the lock is held.
                        Thread.sleep(50);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
        assertThat(mainPool.borrowed).hasValue(tenants);
        assertThat(lockPool.borrowed).hasValue(tenants);
    }

    /** Semaphore-bounded fake pool; connections are proxies
     *  reporting PostgreSQL so the advisory-lock path runs. */
    private static final class FakePool implements DataSource {
        private final Semaphore permits;
        final java.util.concurrent.atomic.AtomicInteger borrowed =
                new java.util.concurrent.atomic.AtomicInteger();

        FakePool(int size) {
            this.permits = new Semaphore(size);
        }

        @Override
        public Connection getConnection() throws SQLException {
            try {
                if (!permits.tryAcquire(8, TimeUnit.SECONDS)) {
                    throw new SQLException("pool exhausted");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException(e);
            }
            borrowed.incrementAndGet();
            boolean[] closed = {false};
            return (Connection) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "prepareStatement" ->
                                preparedStatement();
                        case "getMetaData" -> metaData();
                        case "close" -> {
                            if (!closed[0]) {
                                closed[0] = true;
                                permits.release();
                            }
                            yield null;
                        }
                        case "isClosed" -> closed[0];
                        default -> defaultValue(method.getReturnType());
                    });
        }

        private PreparedStatement preparedStatement() {
            return (PreparedStatement) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "execute" -> true;
                        default -> defaultValue(method.getReturnType());
                    });
        }

        private DatabaseMetaData metaData() {
            return (DatabaseMetaData) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{DatabaseMetaData.class},
                    (proxy, method, args) ->
                            "getDatabaseProductName".equals(
                                    method.getName())
                                    ? "PostgreSQL"
                                    : defaultValue(
                                            method.getReturnType()));
        }

        private static Object defaultValue(Class<?> type) {
            if (!type.isPrimitive()) {
                return null;
            }
            if (type == boolean.class) {
                return false;
            }
            if (type == char.class) {
                return '\0';
            }
            return 0;
        }

        @Override
        public Connection getConnection(String u, String p)
                throws SQLException {
            return getConnection();
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger()
                throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
