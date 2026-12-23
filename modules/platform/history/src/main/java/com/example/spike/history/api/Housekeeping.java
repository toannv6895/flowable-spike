package com.example.spike.history.api;

import java.util.Map;

/**
 * Historic-data housekeeping for the hub surface (step 6c,
 * DL-6-9): privileged write/execute operations; the caller gates
 * permission and tenant. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (hub only).
 */
public interface Housekeeping {

    public record RunFilter(String scopeType, String definitionKey,
                            Integer batchSize, String name) {
        public static final RunFilter ALL =
                new RunFilter(HistoryConstants.SCOPE_ALL, null, null,
                        null);

        public RunFilter normalized() {
            String scope = scopeType == null || scopeType.isBlank()
                    ? HistoryConstants.SCOPE_ALL
                    : scopeType.trim().toLowerCase();
            if (!HistoryConstants.HOUSEKEEPING_SCOPES.contains(scope)) {
                throw HistoryException.invalid(
                        "scopeType must be process, case or all");
            }
            String key = definitionKey == null
                    || definitionKey.isBlank()
                    ? null : definitionKey.trim();
            if (batchSize != null && (batchSize < 1 || batchSize
                    > HistoryConstants.MAX_INSTANCES_PER_RUN)) {
                throw HistoryException.invalid("batchSize must be"
                        + " between 1 and "
                        + HistoryConstants.MAX_INSTANCES_PER_RUN);
            }
            String runName = name == null || name.isBlank() ? null
                    : name.trim();
            if (runName != null && runName.length() > 255) {
                throw HistoryException.invalid(
                        "name must be at most 255 characters");
            }
            return new RunFilter(scope, key, batchSize, runName);
        }

        /** Narrowing beyond "everything": one engine scope or a
         * definition. Required before a real manual deletion
         * [docs: at least one filter, never delete blindly]. */
        public boolean hasNarrowingFilter() {
            String scope = scopeType == null ? ""
                    : scopeType.trim().toLowerCase();
            return HistoryConstants.SCOPE_PROCESS.equals(scope)
                    || HistoryConstants.SCOPE_CASE.equals(scope)
                    || (definitionKey != null
                            && !definitionKey.isBlank());
        }

        public int cap() {
            return batchSize == null
                    ? HistoryConstants.MAX_INSTANCES_PER_RUN
                    : batchSize;
        }
    }

    Map<String, Object> status(String tenant);

    Map<String, Object> config(String tenant);

    Map<String, Object> putConfig(String tenant,
                                  Integer retentionDays,
                                  Boolean scheduleEnabled,
                                  String actor);

    Map<String, Object> run(String tenant, String actor,
                            boolean dryRun,
                            Integer retentionOverride, String trigger,
                            RunFilter filter);

    Map<String, Object> startRun(String tenant, String actor,
                                 Integer retentionOverride,
                                 RunFilter filter);

    Map<String, Object> listRuns(String tenant, int start, int size,
                                 String status, String scopeType);

    Map<String, Object> runDetail(String tenant, String runId);

    Map<String, Object> preview(String tenant,
                                Integer retentionOverride,
                                RunFilter filter);

    Map<String, Object> stopRun(String tenant, String runId,
                                String actor);
}
