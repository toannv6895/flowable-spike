package com.example.spike.report.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.report.domain.ReportAclPolicy;

/**
 * Server-side store for designer report definitions and their
 * per-report ACL (migration V66). Definitions are versioned
 * draft → published with a content hash; publishing freezes the
 * version and retires the previous published one. Exactly one
 * draft and one published version exist per (tenant, report key),
 * enforced by partial unique indexes.
 *
 * <p>Every lookup is tenant-scoped: another tenant's report key
 * is indistinguishable from a missing one.
 */
public interface ReportPolicyStore {

    /** One stored definition version. */
    record StoredDefinition(String tenantId, String reportKey,
                            int version, String status,
                            Map<String, Object> definition,
                            String contentHash) {
    }

    Optional<StoredDefinition> findDraft(String tenantId,
                                         String reportKey);

    Optional<StoredDefinition> findPublished(String tenantId,
                                             String reportKey);

    List<StoredDefinition> findVersions(String tenantId,
                                        String reportKey);

    int maxVersion(String tenantId, String reportKey);

    /** Inserts or replaces the single draft version. */
    StoredDefinition upsertDraft(StoredDefinition draft,
                                 String actorId, Instant now);

    /**
     * L59 atomic compare-and-swap draft save (optimistic offline
     * lock, If-Match pattern): replaces the draft only while its
     * stored content hash still equals {@code expectedHash}.
     * False = another designer saved first; caller must surface a
     * conflict, never overwrite. {@code expectedHash} null/blank
     * is the legacy unconditional save. The JDBC store pushes the
     * hash predicate into the UPDATE so check+write are one atomic
     * statement; this default keeps in-memory stores honest with a
     * synchronized check+upsert.
     */
    default boolean upsertDraftIfHash(StoredDefinition draft,
                                      String actorId, Instant now,
                                      String expectedHash) {
        if (expectedHash == null || expectedHash.isBlank()) {
            upsertDraft(draft, actorId, now);
            return true;
        }
        synchronized (this) {
            var current = findDraft(draft.tenantId(), draft.reportKey());
            if (current.isEmpty()
                    || !expectedHash.equals(current.get().contentHash())) {
                return false;
            }
            upsertDraft(draft, actorId, now);
            return true;
        }
    }

    /**
     * L59 FIX-QA first-save guard: inserts the draft only while
     * no draft exists for (tenant, reportKey). False = another
     * designer created it first; caller surfaces a conflict,
     * never overwrites. The JDBC store pushes this into one
     * INSERT ... ON CONFLICT DO NOTHING statement; this default
     * keeps in-memory stores honest with a synchronized
     * check+upsert.
     */
    default boolean insertDraftIfAbsent(StoredDefinition draft,
                                        String actorId,
                                        Instant now) {
        synchronized (this) {
            if (findDraft(draft.tenantId(), draft.reportKey())
                    .isPresent()) {
                return false;
            }
            upsertDraft(draft, actorId, now);
            return true;
        }
    }

    /**
     * Freezes the draft as published and retires the previous
     * published version, atomically. False when the draft changed
     * under the caller (concurrent publish).
     */
    boolean markPublished(StoredDefinition published,
                          String actorId, Instant now);

    List<ReportAclPolicy.Entry> aclEntries(String tenantId,
                                           String reportKey);

    /** Replaces the whole ACL of one report, atomically. */
    void replaceAcl(String tenantId, String reportKey,
                    List<ReportAclPolicy.Entry> entries,
                    String actorId, Instant now);
}
