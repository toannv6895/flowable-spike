package com.example.spike.datasource.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.example.spike.datasource.api.AggregateRequest;
import com.example.spike.datasource.api.AggregateResult;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.FilterNode;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.QueryResult;
import com.example.spike.datasource.api.SortKey;

/**
 * Filter/sort/page/aggregate over bounded provider rows.
 * Comparison is type-aware (numbers as BigDecimal, dates as
 * instants/dates) so "10" never sorts before "2".
 */
@Component
public class RowQueryEngine {

    public QueryResult query(DataSourceDescriptor descriptor,
                             List<FieldDescriptor> projection,
                             List<Map<String, Object>> rows,
                             QueryRequest request, int limit) {
        List<Map<String, Object>> filtered = filterRows(
                descriptor, rows, request.filter(), request.search());
        sortRows(filtered, request.sort());
        long total = filtered.size();
        int offset = request.page().effectiveOffset();
        List<Map<String, Object>> page = slice(filtered, offset, limit);
        boolean hasMore = offset + page.size() < total;
        return new QueryResult(descriptor.id(), page,
                projection.stream().map(FieldDescriptor::key).toList(),
                projection.stream().filter(FieldDescriptor::sensitive)
                        .map(FieldDescriptor::key).toList(),
                total, offset, limit, hasMore,
                hasMore ? String.valueOf(offset + page.size()) : null);
    }

    public AggregateResult aggregate(DataSourceDescriptor descriptor,
                                     List<Map<String, Object>> rows,
                                     AggregateRequest request, int limit) {
        List<Map<String, Object>> filtered = filterRows(
                descriptor, rows, request.filter(), null);
        Map<List<Object>, List<Map<String, Object>>> groups =
                new LinkedHashMap<>();
        if (request.groupBy().isEmpty()) {
            groups.put(List.of(), filtered);
        } else {
            for (Map<String, Object> row : filtered) {
                List<Object> key = new ArrayList<>();
                for (String field : request.groupBy()) {
                    key.add(row.get(field));
                }
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<List<Object>, List<Map<String, Object>>> entry
                : groups.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 0; i < request.groupBy().size(); i++) {
                row.put(request.groupBy().get(i), entry.getKey().get(i));
            }
            for (AggregateRequest.Measure measure : request.measures()) {
                row.put(measure.effectiveAlias(),
                        measureValue(measure, entry.getValue()));
            }
            out.add(row);
        }
        sortRows(out, request.sort());
        long total = out.size();
        int offset = request.page().effectiveOffset();
        List<Map<String, Object>> page = slice(out, offset, limit);
        boolean hasMore = offset + page.size() < total;
        return new AggregateResult(descriptor.id(), page, total, offset,
                limit, hasMore,
                hasMore ? String.valueOf(offset + page.size()) : null);
    }

    private Object measureValue(AggregateRequest.Measure measure,
                                List<Map<String, Object>> rows) {
        return switch (measure.function()) {
            case COUNT -> (long) rows.size();
            case COUNT_DISTINCT -> rows.stream()
                    .map(r -> r.get(measure.field()))
                    .filter(v -> v != null).distinct().count();
            case SUM, AVG, MIN, MAX -> numericMeasure(measure, rows);
        };
    }

    private Object numericMeasure(AggregateRequest.Measure measure,
                                  List<Map<String, Object>> rows) {
        List<BigDecimal> values = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            BigDecimal value = decimal(row.get(measure.field()));
            if (value != null) {
                values.add(value);
            }
        }
        if (values.isEmpty()) {
            return measure.function() == AggregateRequest.Function.SUM
                    ? BigDecimal.ZERO : null;
        }
        return switch (measure.function()) {
            case SUM -> values.stream().reduce(BigDecimal.ZERO,
                    BigDecimal::add);
            case AVG -> values.stream().reduce(BigDecimal.ZERO,
                    BigDecimal::add).divide(
                            BigDecimal.valueOf(values.size()),
                            10, java.math.RoundingMode.HALF_UP)
                    .stripTrailingZeros();
            case MIN -> values.stream().min(BigDecimal::compareTo)
                    .orElse(null);
            case MAX -> values.stream().max(BigDecimal::compareTo)
                    .orElse(null);
            default -> null;
        };
    }

    private List<Map<String, Object>> filterRows(
            DataSourceDescriptor descriptor,
            List<Map<String, Object>> rows, FilterNode filter,
            String search) {
        Set<String> searchable = new LinkedHashSet<>();
        for (FieldDescriptor field : descriptor.fields()) {
            if (field.filterable() && !field.sensitive()) {
                searchable.add(field.key());
            }
        }
        String needle = search == null ? "" : search.trim().toLowerCase();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (filter != null && !matches(row, filter)) {
                continue;
            }
            if (!needle.isEmpty() && searchable.stream().noneMatch(key -> {
                Object value = row.get(key);
                return value != null && String.valueOf(value)
                        .toLowerCase().contains(needle);
            })) {
                continue;
            }
            out.add(row);
        }
        return out;
    }

    private boolean matches(Map<String, Object> row, FilterNode node) {
        return switch (node) {
            case FilterNode.And and -> and.children().stream()
                    .allMatch(child -> matches(row, child));
            case FilterNode.Or or -> or.children().stream()
                    .anyMatch(child -> matches(row, child));
            case FilterNode.Not not -> !matches(row, not.child());
            case FilterNode.IsNull isNull -> {
                boolean isNullValue = row.get(isNull.field()) == null;
                yield isNull.negated() ? !isNullValue : isNullValue;
            }
            case FilterNode.Comparison comparison ->
                    compare(row.get(comparison.field()), comparison);
        };
    }

    private boolean compare(Object actual,
                            FilterNode.Comparison comparison) {
        Object expected = comparison.value();
        return switch (comparison.op()) {
            case EQ -> equalValues(actual, expected);
            case NE -> !equalValues(actual, expected);
            case LT -> ordered(actual, expected) < 0;
            case LTE -> ordered(actual, expected) <= 0;
            case GT -> ordered(actual, expected) > 0;
            case GTE -> ordered(actual, expected) >= 0;
            case IN -> list(expected).stream()
                    .anyMatch(v -> equalValues(actual, v));
            case NOT_IN -> list(expected).stream()
                    .noneMatch(v -> equalValues(actual, v));
            case RANGE -> {
                List<?> range = list(expected);
                yield ordered(actual, range.get(0)) >= 0
                        && ordered(actual, range.get(1)) <= 0;
            }
            case CONTAINS -> actual != null && String.valueOf(actual)
                    .toLowerCase().contains(
                            String.valueOf(expected).toLowerCase());
            case STARTS_WITH -> actual != null && String.valueOf(actual)
                    .toLowerCase().startsWith(
                            String.valueOf(expected).toLowerCase());
            case ENDS_WITH -> actual != null && String.valueOf(actual)
                    .toLowerCase().endsWith(
                            String.valueOf(expected).toLowerCase());
        };
    }

    private List<?> list(Object value) {
        return value instanceof List<?> list ? list : List.of(value);
    }

    private boolean equalValues(Object actual, Object expected) {
        if (actual == null || expected == null) {
            return actual == expected;
        }
        BigDecimal a = decimal(actual);
        BigDecimal b = decimal(expected);
        if (a != null && b != null) {
            return a.compareTo(b) == 0;
        }
        return String.valueOf(actual).equals(String.valueOf(expected));
    }

    private int ordered(Object actual, Object expected) {
        if (actual == null || expected == null) {
            return actual == expected ? 0 : actual == null ? -1 : 1;
        }
        BigDecimal a = decimal(actual);
        BigDecimal b = decimal(expected);
        if (a != null && b != null) {
            return a.compareTo(b);
        }
        Instant ia = instant(actual);
        Instant ib = instant(expected);
        if (ia != null && ib != null) {
            return ia.compareTo(ib);
        }
        return String.valueOf(actual).compareTo(String.valueOf(expected));
    }

    private BigDecimal decimal(Object value) {
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    private Instant instant(Object value) {
        try {
            if (value instanceof Instant instant) {
                return instant;
            }
            if (value instanceof LocalDateTime dateTime) {
                return dateTime.toInstant(java.time.ZoneOffset.UTC);
            }
            if (value instanceof LocalDate date) {
                return date.atStartOfDay(java.time.ZoneOffset.UTC)
                        .toInstant();
            }
            if (value instanceof String text) {
                try {
                    return Instant.parse(text);
                } catch (RuntimeException ex) {
                    return LocalDate.parse(text)
                            .atStartOfDay(java.time.ZoneOffset.UTC)
                            .toInstant();
                }
            }
        } catch (RuntimeException ex) {
            return null;
        }
        return null;
    }

    private void sortRows(List<Map<String, Object>> rows,
                          List<SortKey> sort) {
        if (sort.isEmpty()) {
            return;
        }
        Comparator<Map<String, Object>> comparator = null;
        for (SortKey key : sort) {
            Comparator<Map<String, Object>> next = (a, b) -> {
                Object va = a.get(key.field());
                Object vb = b.get(key.field());
                if (va == null || vb == null) {
                    // Nulls last in both directions.
                    return va == vb ? 0 : va == null ? 1 : -1;
                }
                int result = ordered(va, vb);
                return key.ascending() ? result : -result;
            };
            comparator = comparator == null ? next
                    : comparator.thenComparing(next);
        }
        rows.sort(comparator);
    }

    private List<Map<String, Object>> slice(
            List<Map<String, Object>> rows, int offset, int limit) {
        if (offset >= rows.size()) {
            return List.of();
        }
        return new ArrayList<>(rows.subList(offset,
                Math.min(rows.size(), offset + limit)));
    }
}
