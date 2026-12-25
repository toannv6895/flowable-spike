package com.example.spike.report.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.report.domain.ReportAclPolicy;

/**
 * Server-side store for designer report definitions and their
 * per-report ACL (migration V65). Definitions are versioned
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
