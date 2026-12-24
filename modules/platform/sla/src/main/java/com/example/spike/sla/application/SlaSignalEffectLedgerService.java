package com.example.spike.sla.application;

import java.time.Clock;

import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.api.SlaSignalEffectLedger;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalEntity;
import com.example.spike.sla.infrastructure.persistence.SlaSignalEffectEntity;
import com.example.spike.sla.infrastructure.persistence.SlaSignalEffectRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link SlaSignalEffectLedger} over {@code sla_signal_effect}.
 * The ledger row is inserted (and flushed, so a unique-key race
 * surfaces before the effect runs) and the effect executes in the
 * same transaction; an effect failure rolls both back, so replay
 * retries instead of suppressing a lost effect.
 *
 * <p>Sequential replay is suppressed by the exists check. A truly
 * concurrent duplicate (two executors past the pending-signal
 * claim, e.g. a manual re-publish) races the unique constraint:
 * one transaction commits, the other fails and its caller keeps
 * the signal PENDING; the next replay sees the ledger row and
 * suppresses. Convergence is at-least-once delivery with
 * exactly-once database effect.
 *
 * <p>A null/blank dedupe key is the legacy/manual path with no
 * pending-signal identity: the effect runs untracked, as before.
 */
@Service
public class SlaSignalEffectLedgerService implements SlaSignalEffectLedger {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaSignalEffectLedgerService.class);

    private final SlaSignalEffectRepository effects;
    private final Clock wallClock;
    private final TransactionTemplate transaction;

    public SlaSignalEffectLedgerService(
            SlaSignalEffectRepository effects,
            @Qualifier(SlaClockConfig.BEAN_NAME) Clock wallClock,
            PlatformTransactionManager transactionManager) {
        this.effects = effects;
        this.wallClock = wallClock;
        this.transaction = new TransactionTemplate(transactionManager);
        // REQUIRES_NEW is load-bearing: the fast path runs from an
        // AFTER_COMMIT listener, where a REQUIRED template would
        // join the completing transaction (resources still bound,
        // no actual transaction active) and the Flowable effect
        // then fails with "No active transaction" (integrator
        // merge 2026-12-24, SlaIntegrationWiringTest). Suspending
        // it gives ledger row + effect a real transaction, the
        // same pattern the pending-signal claim/mark-done updates
        // already use.
        this.transaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public boolean executeOnce(String tenantId, String dedupeKey,
                               String action, Runnable effect) {
        if (dedupeKey == null || dedupeKey.isBlank()) {
            effect.run();
            return true;
        }
        // Same bounded form the pending row was recorded with, so
        // an oversized canonical key hashes identically here.
        String bounded = SlaPendingSignalService.boundDedupeKey(
                SlaPendingSignalEntity.KIND_ESCALATION_ACTION, dedupeKey);
        Boolean applied = transaction.execute(status -> {
            if (effects.existsByDedupeKey(bounded)) {
                return false;
            }
            effects.saveAndFlush(new SlaSignalEffectEntity(
                    truncate(tenantOrDefault(tenantId), 128), bounded,
                    truncate(action == null ? "" : action, 32),
                    wallClock.instant()));
            effect.run();
            return true;
        });
        boolean ran = Boolean.TRUE.equals(applied);
        if (!ran) {
            LOG.info("SLA signal effect duplicate suppressed action={} "
                    + "dedupeKey={}", action, bounded);
        }
        return ran;
    }

    private static String tenantOrDefault(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? SlaDefaults.DEFAULT_TENANT : tenantId;
    }

    private static String truncate(String value, int maxLength) {
        return value == null || value.length() <= maxLength
                ? value : value.substring(0, maxLength);
    }
}
