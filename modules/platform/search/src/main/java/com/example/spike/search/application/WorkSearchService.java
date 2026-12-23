package com.example.spike.search.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.domain.SearchIndexItem;
import org.springframework.stereotype.Service;

/**
 * Global Work search over the index: free text (tokenised LIKE over
 * the indexed text, not full-text ranking) plus type/state/status/
 * definition/assignee/date filters. Permission filtering runs before
 * counting, so {@code total} only counts items the caller may view.
 */
@Service
public class WorkSearchService {

    private final SearchIndexPort index;
    private final SearchIndexingService indexing;
    private final SearchVisibilityService visibility;

    public WorkSearchService(SearchIndexPort index,
                             SearchIndexingService indexing,
                             SearchVisibilityService visibility) {
        this.index = index;
        this.indexing = indexing;
        this.visibility = visibility;
    }

    public record SearchRequest(String text, Set<String> types,
                                String definitionKey, String state,
                                String status, String assignee,
                                Instant from, Instant to, int page,
                                int perPage) {
    }

    public Map<String, Object> search(String tenantId, String userId,
                                      Set<String> groups,
                                      SearchRequest request) {
        String tenant = SearchIndexingService.effectiveTenant(tenantId);
        validate(request);
        // No synchronous rebuild on the read path: report the index
        // state instead of blocking on a backfill (rebuild is an
        // explicit admin action).
        String indexState = indexing.indexState(tenant);
        List<SearchIndexItem> candidates = index.query(
                new SearchIndexPort.Criteria(tenant, request.types(),
                        request.text(), request.definitionKey(),
                        request.state(), request.status(),
                        request.assignee(), request.from(), request.to(),
                        false));
        List<SearchIndexItem> visible =
                visibility.visible(tenant, userId, groups, candidates);
        int page = SearchPaging.page(request.page());
        int perPage = SearchPaging.perPage(request.perPage());
        int from = SearchPaging.from(visible.size(), page, perPage);
        int to = SearchPaging.to(visible.size(), from, perPage);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", visible.subList(from, to).stream()
                .map(SearchItemViews::view).toList());
        result.put("total", visible.size());
        result.put("page", page);
        result.put("perPage", perPage);
        result.put("indexState", indexState);
        return result;
    }

    private void validate(SearchRequest request) {
        String text = request.text();
        if (text != null && !text.isBlank()) {
            if (text.length() > SearchConstants.MAX_QUERY_LENGTH) {
                throw SearchException.invalid("q must be at most "
                        + SearchConstants.MAX_QUERY_LENGTH
                        + " characters");
            }
            int tokens = text.trim().split("\\s+").length;
            if (tokens > SearchConstants.MAX_QUERY_TOKENS) {
                throw SearchException.invalid("q must be at most "
                        + SearchConstants.MAX_QUERY_TOKENS + " tokens");
            }
        }
        if (request.types() != null) {
            for (String type : request.types()) {
                if (!SearchConstants.ITEM_TYPES.contains(type)) {
                    throw SearchException.invalid(
                            "type must be one of case/process/task: "
                                    + type);
                }
            }
        }
        if (request.from() != null && request.to() != null
                && !request.from().isBefore(request.to())) {
            throw SearchException.invalid("from must be before to");
        }
    }

    /** Parses {@code case,process} / repeated values into a type set. */
    public static Set<String> parseTypes(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Set<String> types = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            if (!part.isBlank()) {
                types.add(part.trim().toLowerCase());
            }
        }
        return types;
    }

    /**
     * Date-range bound: ISO instant as-is; date-only {@code from} is
     * start of day in the business timezone (Asia/Ho_Chi_Minh),
     * date-only {@code to} is exclusive start of the next business
     * day (so {@code to=2026-12-18} includes that day).
     */
    public static Instant parseBound(String raw, boolean isTo) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            if (value.length() == 10) {
                LocalDate date = LocalDate.parse(value);
                return (isTo ? date.plusDays(1) : date)
                        .atStartOfDay(SearchConstants.BUSINESS_ZONE)
                        .toInstant();
            }
            return Instant.parse(value);
        } catch (RuntimeException e) {
            try {
                return java.time.OffsetDateTime.parse(value).toInstant();
            } catch (RuntimeException ignored) {
                throw SearchException.invalid(
                        "Date bound must be ISO date or instant: " + raw);
            }
        }
    }
}
