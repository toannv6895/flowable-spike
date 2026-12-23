package com.example.spike.search.api;

/**
 * Work-side search index refresh hooks (step 6c, DL-6-9): refresh
 * runs after the caller's transaction commits. Consumer modules
 * are allowlisted in ArchitectureRatchetTest (work only).
 */
public interface SearchIndexing {

    void scheduleRefresh(String type, String itemId,
                         String hintStatus);

    void markLifecycle(String tenantId, String type, String itemId,
                       String status);
}
