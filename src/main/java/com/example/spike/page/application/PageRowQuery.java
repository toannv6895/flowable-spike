package com.example.spike.page.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.example.spike.page.domain.PageDataQuery;
import com.example.spike.page.domain.PageDefaults;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Applies a {@link PageDataQuery} to already-resolved datatable rows,
 * whatever datasource produced them (static / masterData / serviceRegistry /
 * slaDefinitions, and any future page datasource): keyword filter, then
 * sort (multi-sort {@code sorts=field:asc,field2:desc} when present, else
 * orderBy/orderDir), then page/perPage slice. {@code total} is the row
 * count after filtering and before pagination, as the amis CRUD contract
 * expects. {@link #filterAndSort} exposes the unpaged result for the CSV
 * export.
 *
 * <p>Keyword matching is a case-insensitive substring test. When the page
 * definition names a filterField that is a real row field, only that field
 * (dotted paths allowed, string values nested under it included) is
 * searched; the frontend default filterField {@code "keyword"} is a sentinel
 * for the filter input name, not a row field, so it — like a missing
 * filterField — searches every string value in the row. The keyword itself
 * comes from the {@code keyword} parameter, falling back to a parameter
 * named after the filterField.
 *
 * <p>Sorting compares numbers numerically (numeric strings included),
 * strings case-insensitively, and booleans by value; rows missing the sort
 * field stay last in both directions and the sort is stable.
 */
@Component
public class PageRowQuery {

    /** One page of rows plus the filtered total before pagination. */
    public record Result(List<JsonNode> items, int total) {
    }

    public Result apply(List<JsonNode> rows, String filterField, PageDataQuery query) {
        PageDataQuery effective = query == null ? PageDataQuery.defaults() : query;
        List<JsonNode> sorted = filterAndSort(rows, filterField, effective);
        int total = sorted.size();
        long from = (long) (effective.page() - 1) * effective.perPage();
        if (from >= total) {
            return new Result(List.of(), total);
        }
        int to = (int) Math.min(from + effective.perPage(), total);
        return new Result(List.copyOf(sorted.subList((int) from, to)), total);
    }

    /** Keyword filter + sort without pagination (CSV export path). */
    public List<JsonNode> filterAndSort(List<JsonNode> rows, String filterField,
                                        PageDataQuery query) {
        PageDataQuery effective = query == null ? PageDataQuery.defaults() : query;
        return sort(filter(rows, filterField, effective), effective);
    }

    private List<JsonNode> filter(List<JsonNode> rows, String filterField, PageDataQuery query) {
        String targetedField = targetedField(filterField);
        String keyword = query.keyword();
        if (keyword == null && targetedField != null) {
            String byFieldName = query.params().get(targetedField);
            keyword = byFieldName == null || byFieldName.isBlank() ? null : byFieldName.trim();
        }
        if (keyword == null) {
            return new ArrayList<>(rows);
        }
        String needle = keyword.toLowerCase(Locale.ROOT);
        List<JsonNode> filtered = new ArrayList<>();
        for (JsonNode row : rows) {
            JsonNode searched = targetedField == null ? row : path(row, targetedField);
            if (searched != null && containsString(searched, needle)) {
                filtered.add(row);
            }
        }
        return filtered;
    }

    /**
     * The row field to search, or null for "every string value": a missing
     * filterField and the frontend sentinel {@code "keyword"} both mean the
     * latter.
     */
    private String targetedField(String filterField) {
        if (filterField == null || filterField.isBlank()
                || PageDefaults.FILTER_FIELD_KEYWORD.equalsIgnoreCase(filterField.trim())) {
            return null;
        }
        return filterField.trim();
    }

    /** Any string value at or nested under {@code node} containing the needle. */
    private boolean containsString(JsonNode node, String needle) {
        if (node.isString()) {
            return node.asString().toLowerCase(Locale.ROOT).contains(needle);
        }
        if (node.isObject() || node.isArray()) {
            for (JsonNode child : node) {
                if (containsString(child, needle)) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<JsonNode> sort(List<JsonNode> rows, PageDataQuery query) {
        // Multi-sort wins over the single orderBy/orderDir pair.
        List<PageDataQuery.Sort> sorts = !query.sorts().isEmpty() ? query.sorts()
                : query.orderBy() == null ? List.of()
                        : List.of(new PageDataQuery.Sort(query.orderBy(), query.descending()));
        if (sorts.isEmpty()) {
            return rows;
        }
        List<JsonNode> sorted = new ArrayList<>(rows);
        sorted.sort((left, right) -> {
            for (PageDataQuery.Sort sort : sorts) {
                JsonNode leftValue = path(left, sort.field());
                JsonNode rightValue = path(right, sort.field());
                boolean leftMissing = leftValue == null || leftValue.isNull();
                boolean rightMissing = rightValue == null || rightValue.isNull();
                if (leftMissing || rightMissing) {
                    // Missing sort values stay last whichever direction is asked.
                    if (leftMissing != rightMissing) {
                        return leftMissing ? 1 : -1;
                    }
                    continue;
                }
                int comparison = compareValues(leftValue, rightValue);
                if (comparison != 0) {
                    return sort.descending() ? -comparison : comparison;
                }
            }
            return 0;
        });
        return sorted;
    }

    private int compareValues(JsonNode left, JsonNode right) {
        BigDecimal leftNumber = asNumber(left);
        BigDecimal rightNumber = asNumber(right);
        if (leftNumber != null && rightNumber != null) {
            return leftNumber.compareTo(rightNumber);
        }
        if (left.isBoolean() && right.isBoolean()) {
            return Boolean.compare(left.asBoolean(), right.asBoolean());
        }
        int rank = Integer.compare(rank(left), rank(right));
        if (rank != 0) {
            return rank;
        }
        String leftText = left.isString() ? left.asString() : left.toString();
        String rightText = right.isString() ? right.asString() : right.toString();
        int comparison = String.CASE_INSENSITIVE_ORDER.compare(leftText, rightText);
        return comparison != 0 ? comparison : leftText.compareTo(rightText);
    }

    /** Numbers first, then strings, then booleans, then anything else. */
    private int rank(JsonNode node) {
        if (node.isNumber()) {
            return 0;
        }
        if (node.isString()) {
            return 1;
        }
        if (node.isBoolean()) {
            return 2;
        }
        return 3;
    }

    /** The numeric value of a number node or a numeric string, else null. */
    private BigDecimal asNumber(JsonNode node) {
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isString()) {
            try {
                return new BigDecimal(node.asString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** Dotted-path lookup, e.g. orderBy/filterField "customer.name". */
    private JsonNode path(JsonNode row, String fieldPath) {
        JsonNode current = row;
        for (String segment : fieldPath.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(segment);
        }
        return current;
    }
}
