package com.example.spike.audit.api;

/**
 * Hash-chain administration contract (đợt audit thống nhất
 * 2026-12-24): chain head, tamper verification and per-tenant
 * retention. Consumer allowlist is frozen in the architecture
 * ratchet (PORT_CONSUMERS): audit itself + the hub operator surface.
 *
 * <p>Chain semantics: every row written after V56 carries a
 * per-tenant {@code seq} (1-based, gapless under the chain-head row
 * lock), {@code prevHash} and {@code entryHash} =
 * SHA-256 over the canonical length-prefixed row content including
 * {@code prevHash}. Rows written before V56 have no seq/hash and
 * are reported as {@code legacyRows} — they are outside the chain
 * and verification never claims otherwise. Retention purge deletes
 * old chained rows only behind a checkpoint anchor
 * ({@code upToSeq} + hash of the last purged row), so verification
 * of the remaining suffix still starts from a known hash.
 */
public interface AuditChainAdmin {

    /** Current chain head of one tenant (seq 0 = nothing chained). */
    record Head(String tenantId, long lastSeq, String lastHash,
                long legacyRows, Long checkpointSeq,
                String checkpointHash) {
    }

    /**
     * Verification outcome. {@code ok=false} names the first bad
     * seq and a machine-readable reason: {@code SEQ_GAP},
     * {@code PREV_HASH_MISMATCH}, {@code ENTRY_HASH_MISMATCH} or
     * {@code HEAD_MISMATCH} (head table disagrees with the rows —
     * tail truncation or head tampering).
     */
    record VerifyResult(String tenantId, boolean ok, long checked,
                        long fromSeq, long toSeq, Long firstBadSeq,
                        String reason, long legacyRows,
                        long headSeq, String headHash) {
    }

    /** Effective retention of one tenant. {@code retentionDays=0}
     * means keep forever. {@code source} is {@code tenant} (stored
     * override) or {@code default} (platform property). */
    record Retention(String tenantId, int retentionDays, String source,
                     String updatedBy, String updatedAt,
                     boolean scheduleEnabled) {
    }

    /** One purge run. {@code dryRun} counts without deleting. */
    record PurgeResult(String tenantId, boolean dryRun,
                       int retentionDays, String cutoff,
                       long purgedRows, Long upToSeq,
                       String anchorHash) {
    }

    Head head(String tenantId);

    /** Verify the whole remaining chain of the tenant. */
    VerifyResult verify(String tenantId);

    Retention retention(String tenantId);

    /**
     * Store a per-tenant retention override (0 = keep forever,
     * otherwise {@link AuditDefaults#RETENTION_MIN_DAYS}..
     * {@link AuditDefaults#RETENTION_MAX_DAYS} days) and audit the
     * policy change with a masked diff. Throws
     * IllegalArgumentException outside the bounds.
     */
    Retention updateRetention(String tenantId, int retentionDays,
                              String actor);

    /**
     * Delete chained + legacy rows older than the effective
     * retention, behind a checkpoint anchor, and audit the purge.
     * A no-op result (0 rows) when retention is keep-forever.
     */
    PurgeResult purge(String tenantId, String actor, boolean dryRun);
}
