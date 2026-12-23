package com.example.spike.sla.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Records pending-signal intents (S5/S6, design §4) inside the
 * source transaction and marks them done when the afterCommit fast
 * path succeeds. The sweeper ({@link SlaPendingSignalSweeper}) is
 * only the safety net for the crash/failure window between source
 * commit and fast-path execution; the happy path observes exactly
 * the same timing as before this net existed.
 *
 * <p>Recording joins the caller's transaction (no transaction
 * annotation here): a source rollback takes the intent row with it,
 * so there is no phantom completion for a task that stayed open and
 * no escalation action for a dedupe row that never committed.
 * Recording the same dedupe key twice is a no-op (exists check;
 * the unique constraint is the backstop, the same pattern the
 * escalation dedupe ledger already uses).
 *
 * <p>{@code next_attempt_at} starts at {@code created + staleDelay}
 * so the sweeper never races the fast path for a fresh signal; a
 * signal whose fast path failed becomes sweepable after that delay,
 * a crashed one likewise after restart.
 *
 * <p>Payload overflow (F-QA-6): every payload column has a finite
 * length, and an oversized value must not fail the source
 * transaction (engine completion / evaluate commit) or poison
 * every evaluate scan. Payload fields are truncated to their
 * column length when recorded — the fast path still executes with
 * the original values, so truncation only degrades a replay of a
 * signal whose ids exceed the column, instead of blocking the
 * business operation. A dedupe key longer than its column is
 * replaced by {@code kind|sha256:<hex>} over the full canonical
 * key: deterministic, so recording, exists-check and mark-done
 * all agree, and distinct tuples cannot alias through truncation.
 */
@Service
public class SlaPendingSignalService {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaPendingSignalService.class);

    // Column lengths of sla_pending_signal (entity @Column); payload
    // is truncated to these on record (F-QA-6).
    static final int MAX_TENANT_LENGTH = 128;
    static final int MAX_KIND_LENGTH = 32;
    static final int MAX_DEDUPE_KEY_LENGTH = 1024;
    static final int MAX_SHORT_LENGTH = 32;
    static final int MAX_ID_LENGTH = 256;
    static final int MAX_MILESTONE_LENGTH = 64;
    static final int MAX_WINDOW_KEY_LENGTH = 128;

    private final SlaPendingSignalRepository signals;
    private final Clock wallClock;
    private final Duration staleDelay;

    public SlaPendingSignalService(
            SlaPendingSignalRepository signals,
            @Qualifier(SlaClockConfig.BEAN_NAME) Clock wallClock,
            @Value("${sla.pending-signal.stale-seconds:60}")
            long staleSeconds) {
        this.signals = signals;
        this.wallClock = wallClock;
        this.staleDelay = Duration.ofSeconds(Math.max(0, staleSeconds));
    }

    /**
     * Dedupe key for a scope completion. Engine scope ids are
     * unique per lifecycle (a task/case/stage/process instance id is
     * never reborn), so scope type + id identifies the signal.
     * Parts are length-prefixed so ids containing separators cannot
     * collide with a different tuple.
     */
    public static String completionDedupeKey(String scopeType, String scopeId) {
        return key(SlaPendingSignalEntity.KIND_COMPLETION, scopeType, scopeId);
    }

    /**
     * Dedupe key for an escalation action: exactly the tuple of the
     * {@code sla_ml_notification} dedupe ledger (tenant, subject,
     * level, scope, milestone, recipient, window), so one dedupe
     * row and one pending row always describe the same action.
     */
    public static String escalationDedupeKey(String tenantId, String subjectId,
                                             String level, String scopeKey,
                                             String milestone, String recipient,
                                             String windowKey) {
        return key(SlaPendingSignalEntity.KIND_ESCALATION_ACTION, tenantId,
                subjectId, level, scopeKey, milestone, recipient, windowKey);
    }

    private static String key(String kind, String... parts) {
        StringBuilder builder = new StringBuilder(kind);
        boolean oversizedPart = false;
        for (String part : parts) {
            String value = part == null ? "" : part;
            // A part longer than its payload column is truncated on
            // record, so two tuples differing only past the column
            // would alias on replay; hash the full canonical key
            // instead of keeping a readable-but-ambiguous form.
            oversizedPart |= value.length() > MAX_ID_LENGTH;
            builder.append('|').append(value.length()).append(':').append(value);
        }
        String canonical = builder.toString();
        return oversizedPart ? hashDedupeKey(kind, canonical)
                : boundDedupeKey(kind, canonical);
    }

    /**
     * Fit a dedupe key into its column: keys within the limit pass
     * through unchanged; longer keys become a SHA-256 digest of the
     * full canonical key (never a truncated prefix, which distinct
     * tuples sharing a long prefix would alias).
     */
    static String boundDedupeKey(String kind, String dedupeKey) {
        if (dedupeKey == null
                || dedupeKey.length() <= MAX_DEDUPE_KEY_LENGTH) {
            return dedupeKey;
        }
        return hashDedupeKey(kind, dedupeKey);
    }

    private static String hashDedupeKey(String kind, String dedupeKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(dedupeKey.getBytes(StandardCharsets.UTF_8));
            return kind + "|sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is guaranteed on every JVM; unreachable.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Truncate a payload value to its column length (null-safe). */
    static String truncate(String value, int maxLength) {
        return value == null || value.length() <= maxLength
                ? value : value.substring(0, maxLength);
    }

    /**
     * Record a scope-completion intent. Called by the engine
     * listeners synchronously inside the engine transaction, before
     * the afterCommit fast path is registered. Returns the dedupe
     * key the fast path marks done on success.
     */
    public String recordCompletion(String tenantId, String scopeType,
                                   String scopeId, String actor,
                                   String clockLevel, String clockSubjectId,
                                   String clockScopeKey, String clockOutcome) {
        String dedupeKey = completionDedupeKey(scopeType, scopeId);
        if (signals.existsByDedupeKey(dedupeKey)) {
            return dedupeKey;
        }
        Instant now = wallClock.instant();
        SlaPendingSignalEntity signal = new SlaPendingSignalEntity();
        signal.setTenantId(truncate(tenantOrDefault(tenantId),
                MAX_TENANT_LENGTH));
        signal.setKind(SlaPendingSignalEntity.KIND_COMPLETION);
        signal.setDedupeKey(dedupeKey);
        signal.setScopeType(truncate(scopeType, MAX_SHORT_LENGTH));
        signal.setScopeId(truncate(scopeId, MAX_ID_LENGTH));
        signal.setActor(truncate(actor, MAX_ID_LENGTH));
        signal.setClockLevel(truncate(clockLevel, MAX_SHORT_LENGTH));
        signal.setClockSubjectId(truncate(clockSubjectId, MAX_ID_LENGTH));
        signal.setClockScopeKey(truncate(clockScopeKey, MAX_ID_LENGTH));
        signal.setClockOutcome(truncate(clockOutcome, MAX_SHORT_LENGTH));
        stampNew(signal, now);
        signals.saveAndFlush(signal);
        return dedupeKey;
    }

    /**
     * Record an escalation-action intent in the evaluate
     * transaction. Runs in the BEFORE_COMMIT phase of the same
     * transaction that wrote the dedupe ledger row, so intent and
     * dedupe commit or roll back together; a failure here fails the
     * evaluate commit rather than losing the action silently.
     * Events without a window key (legacy/manual publication) are
     * not tracked — there is no dedupe tuple to key on.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void recordEscalationAction(
            MlEscalationEvents.EscalationActionRequested event) {
        if (event.windowKey() == null) {
            LOG.debug("Escalation action without windowKey is not "
                    + "pending-tracked clock={} milestone={}",
                    event.clockId(), event.milestone());
            return;
        }
        String dedupeKey = escalationDedupeKey(event.tenantId(),
                event.subjectId(), event.level(), event.scopeKey(),
                event.milestone(), event.recipient(), event.windowKey());
        if (signals.existsByDedupeKey(dedupeKey)) {
            return;
        }
        Instant now = wallClock.instant();
        SlaPendingSignalEntity signal = new SlaPendingSignalEntity();
        signal.setTenantId(truncate(tenantOrDefault(event.tenantId()),
                MAX_TENANT_LENGTH));
        signal.setKind(SlaPendingSignalEntity.KIND_ESCALATION_ACTION);
        signal.setDedupeKey(dedupeKey);
        signal.setClockLevel(truncate(event.level(), MAX_SHORT_LENGTH));
        signal.setClockSubjectId(truncate(event.subjectId(), MAX_ID_LENGTH));
        signal.setClockScopeKey(truncate(event.scopeKey(), MAX_ID_LENGTH));
        signal.setClockId(event.clockId());
        signal.setTaskId(truncate(event.taskId(), MAX_ID_LENGTH));
        signal.setMilestone(truncate(event.milestone(),
                MAX_MILESTONE_LENGTH));
        signal.setAction(truncate(event.action(), MAX_SHORT_LENGTH));
        signal.setRecipient(truncate(event.recipient(), MAX_ID_LENGTH));
        signal.setWindowKey(truncate(event.windowKey(),
                MAX_WINDOW_KEY_LENGTH));
        signal.setOccurredAt(event.occurredAt());
        stampNew(signal, now);
        signals.saveAndFlush(signal);
    }

    /**
     * Fast path succeeded: PENDING → DONE in its own transaction
     * (the caller runs after the source commit). A failure to mark
     * done is not fatal — the row stays PENDING and the sweeper
     * replays idempotently — but it is logged, never silent.
     */
    public void markDone(String dedupeKey) {
        if (dedupeKey == null) {
            return;
        }
        try {
            // An oversized canonical key was recorded in hashed
            // form; bound the lookup the same way so mark-done
            // still finds the row.
            String kind = dedupeKey.startsWith(
                    SlaPendingSignalEntity.KIND_COMPLETION)
                    ? SlaPendingSignalEntity.KIND_COMPLETION
                    : SlaPendingSignalEntity.KIND_ESCALATION_ACTION;
            signals.markDoneByDedupeKey(boundDedupeKey(kind, dedupeKey),
                    SlaPendingSignalEntity.STATE_PENDING,
                    SlaPendingSignalEntity.STATE_DONE, wallClock.instant());
        } catch (RuntimeException e) {
            LOG.warn("Pending signal mark-done failed dedupeKey={}: {} "
                    + "(sweeper will replay idempotently)",
                    dedupeKey, e.getMessage());
        }
    }

    private void stampNew(SlaPendingSignalEntity signal, Instant now) {
        signal.setState(SlaPendingSignalEntity.STATE_PENDING);
        signal.setAttempts(0);
        signal.setCreatedAt(now);
        signal.setUpdatedAt(now);
        signal.setNextAttemptAt(now.plus(staleDelay));
    }

    private static String tenantOrDefault(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? SlaDefaults.DEFAULT_TENANT : tenantId;
    }
}
