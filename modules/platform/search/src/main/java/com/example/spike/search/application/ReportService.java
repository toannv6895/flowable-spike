package com.example.spike.search.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.domain.SearchIndexItem;
import org.springframework.stereotype.Service;

/**
 * The six demo Reports [observed-demo 2026-12-18] aggregated over the
 * search index: case/process count + instances, heat-map and
 * human-tasks. Permission filtering runs before aggregation, so no
 * count includes items the caller may not view. The demo heat-map
 * reads an activities index; locally there is no activity index yet,
 * so heat-map cells count indexed case/process/task items by start
 * time (own-decision, recorded as partial).
 */
@Service
public class ReportService {

    private final SearchIndexPort index;
    private final SearchIndexingService indexing;
    private final SearchVisibilityService visibility;

    public ReportService(SearchIndexPort index,
                         SearchIndexingService indexing,
                         SearchVisibilityService visibility) {
        this.index = index;
        this.indexing = indexing;
        this.visibility = visibility;
    }

    public record ReportRequest(Instant from, Instant to,
                                String groupBy, String bucket,
                                String type, String definitionKey,
                                String state, String status,
                                String assignee, int page, int perPage) {
    }

    public Map<String, Object> list() {
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(report(SearchConstants.REPORT_CASE_COUNT,
                "Case instance count", "count"));
        items.add(report(SearchConstants.REPORT_CASE_INSTANCES,
                "Case instances", "instances"));
        items.add(report(SearchConstants.REPORT_PROCESS_COUNT,
                "Process instance count", "count"));
        items.add(report(SearchConstants.REPORT_PROCESS_INSTANCES,
                "Process instances", "instances"));
        items.add(report(SearchConstants.REPORT_HEAT_MAP, "Heat map",
                "heat-map"));
        items.add(report(SearchConstants.REPORT_HUMAN_TASKS,
                "Human tasks", "human-tasks"));
        return Map.of("items", items);
    }

    private Map<String, Object> report(String key, String name,
                                       String type) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("name", name);
        item.put("category", "work");
        item.put("type", type);
        return item;
    }

    public Map<String, Object> execute(String tenantId, String userId,
                                       Set<String> groups, String key,
                                       ReportRequest request) {
        if (!SearchConstants.REPORT_KEYS.contains(key)) {
            throw SearchException.reportNotFound(key);
        }
        String tenant = SearchIndexingService.effectiveTenant(tenantId);
        validate(request);
        // No synchronous rebuild on the read path (see Work search).
        String indexState = indexing.indexState(tenant);
        Set<String> types = typesFor(key, request);
        List<SearchIndexItem> candidates = index.query(
                new SearchIndexPort.Criteria(tenant, types, null,
                        request.definitionKey(), request.state(),
                        request.status(), request.assignee(),
                        request.from(), request.to(), false));
        List<SearchIndexItem> visible =
                visibility.visible(tenant, userId, groups, candidates);
        Map<String, Object> result = switch (key) {
            case SearchConstants.REPORT_CASE_COUNT,
                    SearchConstants.REPORT_PROCESS_COUNT ->
                    countReport(key, visible, request);
            case SearchConstants.REPORT_CASE_INSTANCES,
                    SearchConstants.REPORT_PROCESS_INSTANCES ->
                    instancesReport(key, visible, request);
            case SearchConstants.REPORT_HUMAN_TASKS ->
                    humanTasksReport(key, visible, request);
            case SearchConstants.REPORT_HEAT_MAP ->
                    heatMapReport(key, visible, request);
            default -> throw SearchException.reportNotFound(key);
        };
        result.put("indexState", indexState);
        return result;
    }

    private Set<String> typesFor(String key, ReportRequest request) {
        return switch (key) {
            case SearchConstants.REPORT_CASE_COUNT,
                    SearchConstants.REPORT_CASE_INSTANCES ->
                    Set.of(SearchConstants.TYPE_CASE);
            case SearchConstants.REPORT_PROCESS_COUNT,
                    SearchConstants.REPORT_PROCESS_INSTANCES ->
                    Set.of(SearchConstants.TYPE_PROCESS);
            case SearchConstants.REPORT_HUMAN_TASKS ->
                    Set.of(SearchConstants.TYPE_TASK);
            default -> request.type() == null
                    || request.type().isBlank()
                    || "all".equals(request.type())
                    ? SearchConstants.ITEM_TYPES
                    : Set.of(request.type());
        };
    }

    private void validate(ReportRequest request) {
        if (request.groupBy() != null && !request.groupBy().isBlank()
                && !SearchConstants.GROUP_BY.contains(
                        request.groupBy())) {
            throw SearchException.reportInvalid(
                    "groupBy must be one of definition/state/status/"
                            + "assignee/day/week/type");
        }
        if (request.bucket() != null && !request.bucket().isBlank()
                && !SearchConstants.BUCKETS.contains(request.bucket())) {
            throw SearchException.reportInvalid(
                    "bucket must be day or week");
        }
        if (request.type() != null && !request.type().isBlank()
                && !"all".equals(request.type())
                && !SearchConstants.ITEM_TYPES.contains(
                        request.type())) {
            throw SearchException.reportInvalid(
                    "type must be one of case/process/task/all");
        }
        if (request.from() != null && request.to() != null
                && !request.from().isBefore(request.to())) {
            throw SearchException.reportInvalid(
                    "from must be before to");
        }
    }

    // --- report shapes ---

    private Map<String, Object> countReport(
            String key, List<SearchIndexItem> items,
            ReportRequest request) {
        String groupBy = groupBy(request, "definition");
        Map<String, Object> result = base(key, items, request);
        result.put("groupBy", groupBy);
        result.put("groups", groups(items, groupBy));
        return result;
    }

    private Map<String, Object> instancesReport(
            String key, List<SearchIndexItem> items,
            ReportRequest request) {
        String groupBy = groupBy(request, "definition");
        Map<String, Object> result = base(key, items, request);
        result.put("groupBy", groupBy);
        result.put("groups", groups(items, groupBy));
        page(result, items, request);
        return result;
    }

    private Map<String, Object> humanTasksReport(
            String key, List<SearchIndexItem> items,
            ReportRequest request) {
        String groupBy = groupBy(request, "assignee");
        Map<String, Object> result = base(key, items, request);
        result.put("groupBy", groupBy);
        Instant now = Instant.now();
        Map<String, List<SearchIndexItem>> grouped =
                groupItems(items, groupBy);
        List<Map<String, Object>> groups = new ArrayList<>();
        grouped.forEach((groupKey, groupItems) -> {
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("key", groupKey);
            group.put("label", label(groupKey));
            group.put("count", groupItems.size());
            group.put("open", groupItems.stream()
                    .filter(i -> !i.completed()).count());
            group.put("completed", groupItems.stream()
                    .filter(SearchIndexItem::completed).count());
            group.put("overdue", groupItems.stream()
                    .filter(i -> !i.completed() && i.dueDate() != null
                            && i.dueDate().isBefore(now))
                    .count());
            groups.add(group);
        });
        sortGroups(groups);
        result.put("groups", groups);
        page(result, items, request);
        return result;
    }

    private Map<String, Object> heatMapReport(
            String key, List<SearchIndexItem> items,
            ReportRequest request) {
        String bucket = request.bucket() == null
                || request.bucket().isBlank() ? "day"
                : request.bucket();
        String rowGroup = groupBy(request, "status");
        if ("day".equals(rowGroup) || "week".equals(rowGroup)) {
            throw SearchException.reportInvalid(
                    "heat-map groupBy is the row dimension"
                            + " (definition/state/status/assignee/type);"
                            + " use bucket=day|week for time columns");
        }
        List<SearchIndexItem> dated = items.stream()
                .filter(i -> i.startTime() != null).toList();
        Map<String, Integer> rowIndex = new LinkedHashMap<>();
        List<String> rowKeys = new ArrayList<>();
        for (SearchIndexItem item : dated) {
            String rowKey = groupKey(item, rowGroup);
            if (!rowIndex.containsKey(rowKey)) {
                rowIndex.put(rowKey, rowKeys.size());
                rowKeys.add(rowKey);
            }
        }
        rowKeys.sort(Comparator.nullsLast(String::compareTo));
        rowIndex.clear();
        for (int i = 0; i < rowKeys.size(); i++) {
            rowIndex.put(rowKeys.get(i), i);
        }
        if (rowKeys.size() > SearchConstants.MAX_HEAT_ROWS) {
            throw SearchException.reportInvalid(
                    "heat-map spans " + rowKeys.size() + " rows (max "
                            + SearchConstants.MAX_HEAT_ROWS
                            + "); narrow the filters or group by a"
                            + " coarser dimension");
        }
        List<LocalDate> columns = columns(dated, bucket, request);
        if (columns.size() > SearchConstants.MAX_HEAT_COLUMNS) {
            throw SearchException.reportInvalid(
                    "heat-map range spans " + columns.size()
                            + " " + bucket + " columns (max "
                            + SearchConstants.MAX_HEAT_COLUMNS
                            + "); narrow from/to or use bucket=week");
        }
        Map<LocalDate, Integer> columnIndex = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            columnIndex.put(columns.get(i), i);
        }
        long[][] matrix = new long[rowKeys.size()][columns.size()];
        long max = 0;
        for (SearchIndexItem item : dated) {
            int row = rowIndex.get(groupKey(item, rowGroup));
            Integer column = columnIndex.get(
                    bucketStart(item.startTime(), bucket));
            if (column == null) {
                continue;
            }
            matrix[row][column]++;
            max = Math.max(max, matrix[row][column]);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String rowKey : rowKeys) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", rowKey);
            row.put("label", label(rowKey));
            rows.add(row);
        }
        List<Map<String, Object>> cols = new ArrayList<>();
        for (LocalDate column : columns) {
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("key", column.toString());
            col.put("label", "week".equals(bucket)
                    ? weekLabel(column) : column.toString());
            cols.add(col);
        }
        List<Map<String, Object>> cells = new ArrayList<>();
        List<List<Long>> matrixView = new ArrayList<>();
        for (int r = 0; r < rowKeys.size(); r++) {
            List<Long> rowView = new ArrayList<>();
            for (int c = 0; c < columns.size(); c++) {
                long count = matrix[r][c];
                rowView.add(count);
                Map<String, Object> cell = new LinkedHashMap<>();
                cell.put("row", rowKeys.get(r));
                cell.put("col", columns.get(c).toString());
                cell.put("count", count);
                cell.put("intensity",
                        max == 0 ? 0.0 : (double) count / max);
                cells.add(cell);
            }
            matrixView.add(rowView);
        }
        Map<String, Object> result = base(key, items, request);
        result.put("bucket", bucket);
        result.put("groupBy", rowGroup);
        result.put("rows", rows);
        result.put("cols", cols);
        result.put("cells", cells);
        result.put("matrix", matrixView);
        result.put("max", max);
        return result;
    }

    private List<LocalDate> columns(List<SearchIndexItem> dated,
                                    String bucket,
                                    ReportRequest request) {
        if (dated.isEmpty()) {
            return List.of();
        }
        LocalDate min = dated.stream()
                .map(i -> bucketStart(i.startTime(), bucket))
                .min(LocalDate::compareTo).orElseThrow();
        LocalDate max = dated.stream()
                .map(i -> bucketStart(i.startTime(), bucket))
                .max(LocalDate::compareTo).orElseThrow();
        if (request.from() != null) {
            min = bucketStart(request.from(), bucket);
        }
        if (request.to() != null) {
            LocalDate toBucket = bucketStart(
                    request.to().minusMillis(1), bucket);
            if (toBucket.isAfter(max)) {
                max = toBucket;
            }
        }
        List<LocalDate> columns = new ArrayList<>();
        LocalDate cursor = min;
        while (!cursor.isAfter(max)
                && columns.size() <= SearchConstants.MAX_HEAT_COLUMNS) {
            columns.add(cursor);
            cursor = "week".equals(bucket) ? cursor.plusWeeks(1)
                    : cursor.plusDays(1);
        }
        return columns;
    }

    static LocalDate bucketStart(Instant instant, String bucket) {
        // Business-day bucket (Asia/Ho_Chi_Minh): an item starting
        // 00:30 ICT belongs to that ICT day, not the previous UTC day.
        LocalDate date = instant.atZone(SearchConstants.BUSINESS_ZONE)
                .toLocalDate();
        if ("week".equals(bucket)) {
            return date.with(WeekFields.ISO.dayOfWeek(), 1);
        }
        return date;
    }

    private String weekLabel(LocalDate monday) {
        WeekFields iso = WeekFields.ISO;
        return monday.get(iso.weekBasedYear()) + "-W"
                + String.format("%02d", monday.get(iso.weekOfWeekBasedYear()));
    }

    // --- grouping helpers ---

    private Map<String, Object> base(String key,
                                     List<SearchIndexItem> items,
                                     ReportRequest request) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", key);
        result.put("total", items.size());
        result.put("from", SearchItemViews.iso(request.from()));
        result.put("to", SearchItemViews.iso(request.to()));
        return result;
    }

    private void page(Map<String, Object> result,
                      List<SearchIndexItem> items,
                      ReportRequest request) {
        int page = SearchPaging.page(request.page());
        int perPage = SearchPaging.perPage(request.perPage());
        int from = SearchPaging.from(items.size(), page, perPage);
        int to = SearchPaging.to(items.size(), from, perPage);
        result.put("items", items.subList(from, to).stream()
                .map(SearchItemViews::view).toList());
        result.put("page", page);
        result.put("perPage", perPage);
    }

    private String groupBy(ReportRequest request, String fallback) {
        return request.groupBy() == null || request.groupBy().isBlank()
                ? fallback : request.groupBy();
    }

    private List<Map<String, Object>> groups(
            List<SearchIndexItem> items, String groupBy) {
        List<Map<String, Object>> groups = new ArrayList<>();
        groupItems(items, groupBy).forEach((groupKey, groupItems) -> {
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("key", groupKey);
            group.put("label", label(groupKey));
            group.put("count", groupItems.size());
            groups.add(group);
        });
        sortGroups(groups);
        return groups;
    }

    private void sortGroups(List<Map<String, Object>> groups) {
        groups.sort(Comparator
                .<Map<String, Object>>comparingInt(
                        g -> -((Number) g.get("count")).intValue())
                .thenComparing(g -> String.valueOf(g.get("key"))));
    }

    private Map<String, List<SearchIndexItem>> groupItems(
            List<SearchIndexItem> items, String groupBy) {
        Map<String, List<SearchIndexItem>> grouped = new TreeMap<>(
                Comparator.nullsLast(String::compareTo));
        for (SearchIndexItem item : items) {
            grouped.computeIfAbsent(groupKey(item, groupBy),
                    k -> new ArrayList<>()).add(item);
        }
        return grouped;
    }

    static String groupKey(SearchIndexItem item, String groupBy) {
        return switch (groupBy) {
            case "definition" -> item.definitionKey();
            case "state" -> item.state();
            case "status" -> item.status();
            case "assignee" -> item.assignee();
            case "type" -> item.type();
            case "day", "week" -> item.startTime() == null ? null
                    : bucketStart(item.startTime(), groupBy).toString();
            default -> item.definitionKey();
        };
    }

    private String label(String key) {
        return key == null ? "(none)" : key;
    }
}
