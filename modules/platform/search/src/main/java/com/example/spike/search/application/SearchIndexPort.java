package com.example.spike.search.application;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.example.spike.search.domain.SearchIndexItem;

/**
 * Storage port for the work search index. The current adapter is a DB
 * read-model on the app database (own-decision, no Quickwit /
 * Elasticsearch / OpenSearch dependency yet); swapping in an external
 * engine later means implementing this interface, not touching the
 * search/report/query services.
 *
 * <p>Rebuild safety contract (Hub/Inspect-2 cluster B): there is no
 * staging generation — the V9 unique keys on item/variable/
 * participant admit one row per item, so rebuild upserts into the
 * serving tables first and deletes stale rows afterwards by
 * seen-ids. A failed/killed rebuild therefore leaves old+new rows
 * mixed, never an empty index.
 */
public interface SearchIndexPort {

    /** Filter set pushed to the store; null/empty fields do not filter. */
    record Criteria(String tenantId, Set<String> types, String text,
                    String definitionKey, String state, String status,
                    String assignee, Instant from, Instant to,
                    boolean includeDeleted) {

        public static Criteria tenant(String tenantId) {
            return new Criteria(tenantId, null, null, null, null, null,
                    null, null, null, false);
        }

        public Criteria withTypes(Set<String> newTypes) {
            return new Criteria(tenantId, newTypes, text, definitionKey,
                    state, status, assignee, from, to, includeDeleted);
        }
    }

    /** One indexed row reference (tenant is the caller's scope). */
    record ItemRef(String type, String itemId) {
    }

    /** Outcome of an extractor scrub over explicit item refs. */
    record ScrubResult(long itemsChanged, long variablesRemoved) {
    }

    /** Outcome of an orphan purge (variable/participant rows only). */
    record PurgeResult(long variableRows, long participantRows) {
    }

    /**
     * Upsert one item, unless the stored row is newer than the item
     * snapshot ({@code indexedAt}): a rebuild/extractor snapshot
     * built before a live refresh or scrub must not overwrite it.
     * Returns whether the row was written.
     */
    boolean upsert(SearchIndexItem item);

    void delete(String tenantId, String type, String itemId);

    /**
     * Removes every indexed item of the tenant. Test/wipe helper
     * only — rebuild must never call this (it empties the serving
     * index before the replacement exists).
     */
    void deleteTenant(String tenantId);

    Optional<SearchIndexItem> find(String tenantId, String type,
                                   String itemId);

    /**
     * All items matching the criteria, newest start first. Permission
     * filtering happens in the caller before counting/aggregation, so
     * this deliberately returns the tenant-scoped candidate set.
     */
    List<SearchIndexItem> query(Criteria criteria);

    long count(String tenantId);

    /**
     * Ids of rows of one type that a rebuild did not see and that
     * were not refreshed after the rebuild started
     * ({@code indexedAt < indexedBefore}): stale-delete candidates.
     * The caller verifies each against the engine before deleting,
     * so a scan skip can never delete a live item.
     */
    List<String> staleCandidates(String tenantId, String type,
                                 Set<String> seenIds,
                                 Instant indexedBefore);

    /**
     * Remove the named extracted variables from the given rows in
     * one transaction: {@code variables_json}, the variable table
     * and {@code search_text} are rewritten together and
     * {@code indexedAt} is bumped, so a snapshot built before the
     * scrub cannot resurrect a removed variable afterwards.
     * {@code searchTextOf} recomputes the base search text of the
     * scrubbed item (document-name suffixes are restored by the
     * scoped reindex that follows a scrub).
     */
    ScrubResult scrubVariables(String tenantId,
                               Collection<ItemRef> items,
                               Set<String> removedNames,
                               java.util.function.Function<
                                       SearchIndexItem, String> searchTextOf);

    /**
     * Delete variable/participant rows whose item row no longer
     * exists for the tenant. Item rows themselves are never purged
     * here: completed/deleted retention is a policy decision.
     */
    PurgeResult purgeOrphans(String tenantId);
}
