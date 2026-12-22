package com.example.spike.modeling.application;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import com.example.spike.modeling.domain.ModelingDefaults;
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
 * <p>Limitation, recorded not hidden (IDREF61): this is a
 * JVM-local lock. The registry is static so every instance
 * in this JVM shares one lock per tenant, but multiple
 * backend instances (autoscaling) are NOT protected against
 * each other — that needs a database advisory lock around
 * the same sections, which is a BLOCKED residual until the
 * deployment runs more than the current single instance
 * (desired_count=1). Do not claim cross-node protection
 * from this class.
 */
@Component
public class TenantDeployLock {

    private static final ConcurrentHashMap<String, ReentrantLock>
            LOCKS = new ConcurrentHashMap<>();

    /** Held lock; closing releases it (no checked failure). */
    public static final class LockHandle implements AutoCloseable {
        private final ReentrantLock lock;

        private LockHandle(ReentrantLock lock) {
            this.lock = lock;
        }

        @Override
        public void close() {
            lock.unlock();
        }
    }

    /** Acquire the per-tenant deploy/start/evaluate lock. */
    public LockHandle acquire(String tenantId) {
        String key = tenantId == null || tenantId.isBlank()
                ? ModelingDefaults.DEFAULT_TENANT : tenantId;
        ReentrantLock lock = LOCKS.computeIfAbsent(key,
                ignored -> new ReentrantLock());
        lock.lock();
        return new LockHandle(lock);
    }
}
