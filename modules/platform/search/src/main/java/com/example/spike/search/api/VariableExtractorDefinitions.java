package com.example.spike.search.api;

import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Variable-extractor definition snapshot/deploy for app-package
 * composition and where-used scans (PLAN-20261227 B9/B10), following
 * {@code ActionDefinitions}. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (design only).
 *
 * <p>Unlike the other definition doors, {@link #deployModel}
 * suppresses the per-model scoped reindex: a package may deploy
 * several extractors (and compensate them on failure), so reindexing
 * after each one would rebuild the same rows repeatedly against
 * intermediate definitions. The synchronous scrub of removed
 * targets still runs inside the deploy transaction; the caller must
 * call {@link #flushPendingReindex} once after the package deploy
 * (success, rollback or compensation) to schedule one batched
 * scoped reindex per touched extractor.
 */
public interface VariableExtractorDefinitions {

    /** Latest non-deleted definition content, for reference scans. */
    record DefinitionRow(String key, String contentJson) {
    }

    ObjectNode modelSnapshot(String tenant, String key);

    int modelVersion(String tenant, String key);

    /**
     * Deploys the snapshot content as a new version with the scoped
     * reindex suppressed (see class javadoc); returns the new
     * version.
     */
    int deployModel(String tenant, String key, JsonNode content);

    /**
     * Schedules the batched scoped reindex for every extractor
     * deployed with suppression on this thread since the last flush.
     * No-op when nothing is pending. Failures are logged by the
     * implementation, never thrown into a finished package deploy.
     */
    void flushPendingReindex(String tenant);

    /** Latest non-deleted definitions, for where-used text scans. */
    List<DefinitionRow> rows(String tenant);
}
