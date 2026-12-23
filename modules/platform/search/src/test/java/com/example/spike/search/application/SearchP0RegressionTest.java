package com.example.spike.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.domain.SearchIndexItem;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorEntity;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorRepository;
import org.junit.jupiter.api.Test;

/**
 * P0 regressions (scout-search-reports 2026-12-23): extractor default
 * deny, no variables in the list view, no synchronous rebuild on the
 * read path (indexState instead), page overflow + q/heat-row caps,
 * and Asia/Ho_Chi_Minh day/week buckets + date-only bounds.
 */
class SearchP0RegressionTest {

    private static SearchIndexItem item(String id, String assignee,
                                        Instant start) {
        return new SearchIndexItem("t1", SearchConstants.TYPE_CASE, id,
                "caseKey", "Case", "name-" + id, null, null, "ACTIVE",
                SearchConstants.STATUS_RUNNING, assignee, null, null,
                null, null, List.of(), List.of(), List.of(), List.of(),
                Set.of(), Map.of("secretNote", "s3cr3t"), "name-" + id,
                start, null, null, false, false, Instant.now());
    }

    private static SearchIndexPort indexOf(List<SearchIndexItem> items) {
        return new SearchIndexPort() {
            @Override public boolean upsert(SearchIndexItem item) {
                return true;
            }
            @Override public void delete(String t, String y, String i) { }
            @Override public void deleteTenant(String t) { }
            @Override public Optional<SearchIndexItem> find(
                    String t, String y, String i) {
                return Optional.empty();
            }
            @Override public List<SearchIndexItem> query(
                    Criteria criteria) {
                return items;
            }
            @Override public long count(String tenantId) {
                return items.size();
            }
            @Override public List<String> staleCandidates(
                    String t, String y, Set<String> seen,
                    Instant before) {
                return List.of();
            }
            @Override public ScrubResult scrubVariables(
                    String t, java.util.Collection<ItemRef> refs,
                    Set<String> removed,
                    java.util.function.Function<SearchIndexItem,
                            String> textOf) {
                return new ScrubResult(0, 0);
            }
            @Override public PurgeResult purgeOrphans(String t) {
                return new PurgeResult(0, 0);
            }
        };
    }

    /** Visibility pass-through: permission filtering is not under test. */
    private static SearchVisibilityService passThrough() {
        return new SearchVisibilityService(null, null, null) {
            @Override public List<SearchIndexItem> visible(
                    String tenantId, String userId, Set<String> groups,
                    List<SearchIndexItem> items) {
                return items;
            }
        };
    }

    /** Indexing stub: any rebuild on a read path fails the test. */
    private static SearchIndexingService indexing(String state) {
        return new SearchIndexingService(null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, null) {
            @Override public String indexState(String tenantId) {
                return state;
            }
            @Override public Map<String, Object> rebuild(
                    String tenantId) {
                throw new AssertionError(
                        "read path must not rebuild synchronously");
            }
        };
    }

    // --- extractor default deny ---

    @Test
    void extractorWithoutConfigurationExtractsNothing() {
        SearchVariableExtractorRepository repo =
                mock(SearchVariableExtractorRepository.class);
        when(repo.findByTenantIdAndItemTypeAndDefinitionKey(
                "t1", "case", "caseKey")).thenReturn(Optional.empty());
        VariableExtractorService extractor =
                new VariableExtractorService(repo, indexOf(List.of()));
        Map<String, Object> variables = Map.of(
                "customerName", "Alice", "secretNote", "s3cr3t",
                "salary", 123);
        assertThat(extractor.extract("t1", "case", "caseKey", variables))
                .isEmpty();
        // Task with neither task nor parent extractor: also deny.
        when(repo.findByTenantIdAndItemTypeAndDefinitionKey(
                "t1", "task", "taskKey")).thenReturn(Optional.empty());
        assertThat(extractor.extractForTask("t1", "taskKey", "case",
                "caseKey", variables)).isEmpty();
        assertThat(extractor.extract("t1", "case", null, variables))
                .isEmpty();
    }

    @Test
    void extractorWithConfigurationExtractsOnlyAllowlistedScalars() {
        SearchVariableExtractorRepository repo =
                mock(SearchVariableExtractorRepository.class);
        SearchVariableExtractorEntity entity =
                new SearchVariableExtractorEntity();
        entity.setVariableNamesJson("[\"customerName\",\"nested\"]");
        when(repo.findByTenantIdAndItemTypeAndDefinitionKey(
                "t1", "case", "caseKey")).thenReturn(Optional.of(entity));
        VariableExtractorService extractor =
                new VariableExtractorService(repo, indexOf(List.of()));
        assertThat(extractor.extract("t1", "case", "caseKey",
                Map.of("customerName", "Alice", "secretNote", "s3cr3t",
                        "nested", Map.of("a", 1))))
                .containsExactly(Map.entry("customerName", "Alice"));
    }

    // --- list view ---

    @Test
    void listViewOmitsVariables() {
        Map<String, Object> view = SearchItemViews.view(
                item("1", "olivia", Instant.now()));
        assertThat(view).doesNotContainKey("variables");
        assertThat(view.toString()).doesNotContain("s3cr3t");
    }

    // --- search read path ---

    @Test
    void searchReturnsIndexStateWithoutRebuilding() {
        WorkSearchService search = new WorkSearchService(
                indexOf(List.of()), indexing(SearchConstants.INDEX_STALE),
                passThrough());
        Map<String, Object> result = search.search("t1", "olivia",
                Set.of(), new WorkSearchService.SearchRequest(null, null,
                        null, null, null, null, null, null, 0, 50));
        assertThat(result.get("indexState"))
                .isEqualTo(SearchConstants.INDEX_STALE);
        assertThat(result.get("total")).isEqualTo(0);
    }

    @Test
    void searchHugePageIsEmptyPageNotOverflow() {
        List<SearchIndexItem> items = List.of(
                item("1", "olivia", Instant.now()),
                item("2", "olivia", Instant.now()));
        WorkSearchService search = new WorkSearchService(indexOf(items),
                indexing(SearchConstants.INDEX_READY), passThrough());
        Map<String, Object> result = search.search("t1", "olivia",
                Set.of(), new WorkSearchService.SearchRequest(null, null,
                        null, null, null, null, null, null,
                        Integer.MAX_VALUE, 200));
        assertThat(result.get("total")).isEqualTo(2);
        assertThat((List<?>) result.get("items")).isEmpty();
    }

    @Test
    void searchCapsQueryLengthAndTokens() {
        WorkSearchService search = new WorkSearchService(
                indexOf(List.of()), indexing(SearchConstants.INDEX_EMPTY),
                passThrough());
        assertThatThrownBy(() -> search.search("t1", "olivia", Set.of(),
                new WorkSearchService.SearchRequest(
                        "x".repeat(SearchConstants.MAX_QUERY_LENGTH + 1),
                        null, null, null, null, null, null, null, 0, 50)))
                .isInstanceOf(SearchException.class);
        assertThatThrownBy(() -> search.search("t1", "olivia", Set.of(),
                new WorkSearchService.SearchRequest(
                        "a ".repeat(SearchConstants.MAX_QUERY_TOKENS + 1),
                        null, null, null, null, null, null, null, 0, 50)))
                .isInstanceOf(SearchException.class);
    }

    // --- reports ---

    private ReportService reports(List<SearchIndexItem> items) {
        return new ReportService(indexOf(items),
                indexing(SearchConstants.INDEX_READY), passThrough());
    }

    private static ReportService.ReportRequest reportRequest(
            String groupBy, String bucket, int page, int perPage) {
        return new ReportService.ReportRequest(null, null, groupBy,
                bucket, null, null, null, null, null, page, perPage);
    }

    @Test
    void reportHugePageIsEmptyPageNotOverflowAndCarriesIndexState() {
        Map<String, Object> result = reports(List.of(
                item("1", "olivia", Instant.now()))).execute("t1",
                "olivia", Set.of(),
                SearchConstants.REPORT_CASE_INSTANCES,
                reportRequest(null, null, Integer.MAX_VALUE, 200));
        assertThat(result.get("total")).isEqualTo(1);
        assertThat((List<?>) result.get("items")).isEmpty();
        assertThat(result.get("indexState"))
                .isEqualTo(SearchConstants.INDEX_READY);
    }

    @Test
    void heatMapCapsRows() {
        List<SearchIndexItem> items = new ArrayList<>();
        for (int i = 0; i <= SearchConstants.MAX_HEAT_ROWS; i++) {
            items.add(item(String.valueOf(i), "user-" + i,
                    Instant.now()));
        }
        assertThatThrownBy(() -> reports(items).execute("t1", "olivia",
                Set.of(), SearchConstants.REPORT_HEAT_MAP,
                reportRequest("assignee", "day", 0, 50)))
                .isInstanceOf(SearchException.class);
    }

    // --- Asia/Ho_Chi_Minh buckets and bounds ---

    @Test
    void dayAndWeekBucketsUseBusinessTimezone() {
        // 2026-12-23T17:30Z = 2026-12-24 00:30 ICT (Thursday).
        Instant instant = Instant.parse("2026-12-23T17:30:00Z");
        assertThat(ReportService.bucketStart(instant, "day"))
                .isEqualTo(LocalDate.of(2026, 12, 24));
        assertThat(ReportService.bucketStart(instant, "week"))
                .isEqualTo(LocalDate.of(2026, 12, 21));
        // Group-by day uses the same bucket.
        assertThat(ReportService.groupKey(item("1", "olivia", instant),
                "day")).isEqualTo("2026-12-24");
    }

    @Test
    void dateOnlyBoundsUseBusinessTimezone() {
        assertThat(WorkSearchService.parseBound("2026-12-24", false))
                .isEqualTo(Instant.parse("2026-12-23T17:00:00Z"));
        assertThat(WorkSearchService.parseBound("2026-12-24", true))
                .isEqualTo(Instant.parse("2026-12-24T17:00:00Z"));
        // Full instants pass through unchanged.
        assertThat(WorkSearchService.parseBound(
                "2026-12-24T00:00:00Z", false))
                .isEqualTo(Instant.parse("2026-12-24T00:00:00Z"));
    }

    @Test
    void queryItemsReadDoesNotBackfill() {
        SearchItemsAdapter adapter = new SearchItemsAdapter(
                indexOf(List.of()), passThrough());
        assertThat(adapter.visibleItems("t1", "olivia", Set.of(), null))
                .isEmpty();
    }
}
