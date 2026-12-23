package com.example.spike.search.application;

import java.time.Instant;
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

    void upsert(SearchIndexItem item);

    void delete(String tenantId, String type, String itemId);

    /** Removes every indexed item of the tenant (rebuild). */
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
}
