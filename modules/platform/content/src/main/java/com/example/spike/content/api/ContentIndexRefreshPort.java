package com.example.spike.content.api;

import java.util.Collection;

/**
 * Driven port (W2-GEN-5 stale half, parity ledger 2026-12-24):
 * content tells the search index that task documents changed, so a
 * document deleted through the content/Hub API stops matching Work
 * search without waiting for the next Work event or a rebuild.
 *
 * <p>The port lives in {@code content.api} and is implemented by
 * search, not the other way round: search already depends on
 * {@code content.api.ContentQuery} to read document names into the
 * task index text, so content referencing
 * {@code search.api.SearchIndexing} would close a Maven cycle
 * (architect-rules section 1: acyclic; redesign the port). Only the
 * owning module (content) and the adapter module (search) may
 * reference this port; ArchitectureRatchetTest enforces the
 * allowlist (ADR-0006).
 *
 * <p>Implementations refresh after the caller's transaction commits
 * (the existing SearchIndexing contract); a rolled-back delete must
 * not refresh.
 */
public interface ContentIndexRefreshPort {

    /**
     * Task documents of these tasks were deleted in this tenant;
     * refresh each task's index row so deleted names leave the
     * searchable text.
     */
    void taskDocumentsDeleted(String tenantId,
                              Collection<String> taskIds);
}
