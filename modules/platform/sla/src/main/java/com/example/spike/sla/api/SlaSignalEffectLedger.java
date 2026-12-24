package com.example.spike.sla.api;

/**
 * Consumer-side effect ledger for at-least-once SLA signals: the
 * pending-signal claim/lease stops the fast path and the sweeper
 * from executing the same signal concurrently, but a crash after
 * the effect committed and before the pending row was marked DONE
 * still replays the handler. This ledger closes that window for
 * effects that live in the same database (email-queue enqueue,
 * Flowable task reassign/complete): the ledger row and the effect
 * commit or roll back in one transaction, so a replay either sees
 * the ledger row and suppresses the duplicate effect, or sees no
 * row because the effect never committed and executes it.
 *
 * <p>Effects outside the database (the actual SMTP send behind the
 * queue row) keep their own delivery semantics; this ledger makes
 * the enqueue exactly-once, not the wire send.
 */
public interface SlaSignalEffectLedger {

    /**
     * Run {@code effect} exactly once for {@code dedupeKey}: in one
     * transaction, record the ledger row and run the effect; if a
     * ledger row already exists, run nothing.
     *
     * @return true when the effect ran in this call, false when a
     *         previous execution already applied it (duplicate
     *         suppressed — the caller should audit that outcome,
     *         not silently pretend it executed)
     * @throws RuntimeException when the effect fails; the ledger
     *         row rolls back with it, so a later replay retries
     *         the effect instead of suppressing a lost one
     */
    boolean executeOnce(String tenantId, String dedupeKey, String action,
                        Runnable effect);
}
