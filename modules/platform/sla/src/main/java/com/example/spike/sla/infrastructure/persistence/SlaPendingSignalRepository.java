package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pending-signal ledger access (S5/S6). Every state transition is a
 * single conditional UPDATE, the same claim pattern as
 * {@code SlaTimerClaimService} / the S4 escalation claim: exactly one
 * caller across threads/nodes wins (1 row), everyone else sees 0 and
 * must not act. Claim/finalise updates run in their own transaction
 * so the claim is visible to other nodes before replay starts; the
 * recording insert deliberately has no transaction annotation of its
 * own — it joins the source transaction (engine / evaluate) so a
 * source rollback takes the intent row with it.
 */
public interface SlaPendingSignalRepository
        extends JpaRepository<SlaPendingSignalEntity, Long> {

    boolean existsByDedupeKey(String dedupeKey);

    /** FAILED rows of one tenant, newest first (operator list). */
    List<SlaPendingSignalEntity>
            findByTenantIdAndStateOrderByUpdatedAtDescIdDesc(
                    String tenantId, String state, Pageable pageable);

    long countByState(String state);

    /**
     * Rows the sweeper may claim now: still PENDING, backoff/stale
     * threshold passed, no live claim lease. Oldest first so a
     * backlog drains in signal order.
     */
    @Query("select s from SlaPendingSignalEntity s "
            + "where s.state = :pending and s.nextAttemptAt <= :now "
            + "and (s.claimedUntil is null or s.claimedUntil <= :now) "
            + "order by s.nextAttemptAt asc, s.id asc")
    List<SlaPendingSignalEntity> findDue(@Param("pending") String pending,
                                         @Param("now") Instant now,
                                         Pageable pageable);

    /**
     * Claim one row for replay: sets the lease only when the row is
     * still PENDING, due, and unclaimed (or its lease expired — a
     * dead node's claim must not wedge the signal).
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.claimedUntil = :leaseUntil, "
            + "s.updatedAt = :now "
            + "where s.id = :id and s.state = :pending "
            + "and s.nextAttemptAt <= :now "
            + "and (s.claimedUntil is null or s.claimedUntil <= :now)")
    int claim(@Param("id") Long id,
              @Param("pending") String pending,
              @Param("now") Instant now,
              @Param("leaseUntil") Instant leaseUntil);

    /**
     * Fast-path claim, taken before the afterCommit handler runs
     * its effect: the same lease the sweeper claims with, so a
     * slow fast path (past the stale threshold) and a sweeper
     * replay can never execute one signal concurrently — exactly
     * one of them wins this conditional update. Unlike the
     * sweeper claim it ignores {@code nextAttemptAt}: the fast
     * path is due immediately, the stale threshold only gates the
     * sweeper. An expired lease is reclaimable (dead holder).
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.claimedUntil = :leaseUntil, "
            + "s.updatedAt = :now "
            + "where s.dedupeKey = :dedupeKey and s.state = :pending "
            + "and (s.claimedUntil is null or s.claimedUntil <= :now)")
    int claimByDedupeKey(@Param("dedupeKey") String dedupeKey,
                         @Param("pending") String pending,
                         @Param("now") Instant now,
                         @Param("leaseUntil") Instant leaseUntil);

    /** State lookup to tell DONE apart from claimed-by-other/absent
     *  after a lost fast-path claim. */
    @Query("select s.state from SlaPendingSignalEntity s "
            + "where s.dedupeKey = :dedupeKey")
    java.util.Optional<String> findStateByDedupeKey(
            @Param("dedupeKey") String dedupeKey);

    /**
     * Fast-path completion under its claim lease: PENDING → DONE
     * only while this holder's lease is still the recorded one.
     * A holder whose lease expired and was taken over sees 0 rows
     * and must not steal the new holder's outcome.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.state = :done, "
            + "s.claimedUntil = null, s.updatedAt = :now "
            + "where s.dedupeKey = :dedupeKey and s.state = :pending "
            + "and s.claimedUntil = :leaseUntil")
    int markDoneClaimedByDedupeKey(@Param("dedupeKey") String dedupeKey,
                                   @Param("pending") String pending,
                                   @Param("done") String done,
                                   @Param("leaseUntil") Instant leaseUntil,
                                   @Param("now") Instant now);

    /**
     * Fast-path failure: release only this holder's lease, leaving
     * the row PENDING with its stale/backoff threshold unchanged
     * for the sweeper. Guarded by the lease so a stale holder
     * cannot release a takeover holder's claim.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.claimedUntil = null, "
            + "s.updatedAt = :now "
            + "where s.dedupeKey = :dedupeKey and s.state = :pending "
            + "and s.claimedUntil = :leaseUntil")
    int releaseClaimByDedupeKey(@Param("dedupeKey") String dedupeKey,
                                @Param("pending") String pending,
                                @Param("leaseUntil") Instant leaseUntil,
                                @Param("now") Instant now);

    /**
     * Unclaimed fast-path completion (legacy callers without a
     * claim): PENDING → DONE only when no claim lease is held, so
     * it can no longer clear a sweeper's live claim mid-replay.
     * Already DONE/FAILED rows are untouched.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.state = :done, "
            + "s.claimedUntil = null, s.updatedAt = :now "
            + "where s.dedupeKey = :dedupeKey and s.state = :pending "
            + "and s.claimedUntil is null")
    int markDoneByDedupeKey(@Param("dedupeKey") String dedupeKey,
                            @Param("pending") String pending,
                            @Param("done") String done,
                            @Param("now") Instant now);

    /**
     * Sweeper replay succeeded. Guarded by the claim lease the
     * sweeper holds: if the lease expired and another node took
     * over (or the fast path already finished the row), this update
     * sees 0 rows and the other outcome stands.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.state = :done, "
            + "s.claimedUntil = null, s.updatedAt = :now "
            + "where s.id = :id and s.state = :pending "
            + "and s.claimedUntil = :leaseUntil")
    int markDoneClaimed(@Param("id") Long id,
                        @Param("pending") String pending,
                        @Param("done") String done,
                        @Param("leaseUntil") Instant leaseUntil,
                        @Param("now") Instant now);

    /**
     * Replay failed but attempts remain: back to claimable after
     * the backoff instant, claim released. Same lease guard as
     * {@link #markDoneClaimed} — a stale holder cannot resurrect a
     * row another node already finished.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.attempts = :attempts, "
            + "s.nextAttemptAt = :nextAttemptAt, s.claimedUntil = null, "
            + "s.lastError = :lastError, s.updatedAt = :now "
            + "where s.id = :id and s.state = :pending "
            + "and s.claimedUntil = :leaseUntil")
    int rescheduleClaimed(@Param("id") Long id,
                          @Param("pending") String pending,
                          @Param("leaseUntil") Instant leaseUntil,
                          @Param("attempts") int attempts,
                          @Param("nextAttemptAt") Instant nextAttemptAt,
                          @Param("lastError") String lastError,
                          @Param("now") Instant now);

    /**
     * Attempt budget exhausted: terminal FAILED with the last error
     * kept on the row (the sweeper also writes unified audit and
     * logs ERROR — a FAILED signal is visible, never retried
     * silently forever).
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.state = :failed, "
            + "s.attempts = :attempts, s.claimedUntil = null, "
            + "s.lastError = :lastError, s.updatedAt = :now "
            + "where s.id = :id and s.state = :pending "
            + "and s.claimedUntil = :leaseUntil")
    int markFailedClaimed(@Param("id") Long id,
                          @Param("pending") String pending,
                          @Param("failed") String failed,
                          @Param("leaseUntil") Instant leaseUntil,
                          @Param("attempts") int attempts,
                          @Param("lastError") String lastError,
                          @Param("now") Instant now);

    /**
     * Operator requeue of a FAILED signal (F-QA-5): back to PENDING
     * with a fresh attempt budget, claim and last error cleared,
     * due immediately. Conditional on FAILED + tenant so a racing
     * requeue, a live PENDING row, or another tenant's row sees 0
     * rows and nothing changes.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("update SlaPendingSignalEntity s set s.state = :pending, "
            + "s.attempts = 0, s.claimedUntil = null, "
            + "s.nextAttemptAt = :now, s.lastError = null, "
            + "s.updatedAt = :now "
            + "where s.id = :id and s.tenantId = :tenantId "
            + "and s.state = :failed")
    int requeueFailed(@Param("id") Long id,
                      @Param("tenantId") String tenantId,
                      @Param("failed") String failed,
                      @Param("pending") String pending,
                      @Param("now") Instant now);

    /** Retention: DONE rows are audit/debug residue, deleted by age. */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("delete from SlaPendingSignalEntity s "
            + "where s.state = :done and s.updatedAt < :before")
    int deleteDoneBefore(@Param("done") String done,
                         @Param("before") Instant before);

    /**
     * Retention for FAILED rows (F-QA-5): kept longer than DONE so
     * an operator can still requeue, then deleted by age — a FAILED
     * row must not accumulate (and be re-logged) forever. The
     * PENDING_SIGNAL_FAILED audit row is the durable record after
     * the row itself is gone.
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("delete from SlaPendingSignalEntity s "
            + "where s.state = :failed and s.updatedAt < :before")
    int deleteFailedBefore(@Param("failed") String failed,
                           @Param("before") Instant before);
}
