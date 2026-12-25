package com.example.spike.form.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.domain.GridTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Pure grouping / aggregate / pivot / header-value computation over
 * already-filtered grid rows. Semantics mirror server row models
 * (AG Grid SSRM / DevExtreme remote grouping): the server returns
 * group buckets with measures, never asks the client to total a
 * page. Bucket caps are hard: exceeding one is an error, so a pivot
 * can never silently drop buckets. Small-cell suppression is opt-in
 * via {@code minCellSize}: buckets below it report the measure as
 * null with {@code suppressed:true} (taint defence for aggregates
 * over sensitive measures).
 */
final class GridAggregates {

    record Measure(String function, String field, String alias) {
    }

    private GridAggregates() {
    }

    static List<Measure> parseMeasures(JsonNode node, Set<String> masked) {
        List<Measure> measures = new ArrayList<>();
        if (node == null || node.isNull()) {
            return measures;
        }
        if (!node.isArray() || node.size() > GridTypes.MAX_AGGREGATES) {
            throw GridRowValues.invalid("aggregates must be an array of at most "
                    + GridTypes.MAX_AGGREGATES + " {function, field?, alias?}");
        }
        Set<String> aliases = new LinkedHashSet<>();
        for (JsonNode entry : node) {
            if (entry == null || !entry.isObject()) {
                throw GridRowValues.invalid("aggregates entries must be objects");
            }
            String function = GridRowValues.text(entry, GridTypes.FUNCTION);
            if (function == null
                    || !GridTypes.AGGREGATE_FUNCTIONS.contains(function)) {
                throw GridRowValues.invalid("aggregate function must be one of "
                        + "count, sum, avg, min, max, countDistinct");
            }
            String field = GridRowValues.text(entry, GridTypes.FIELD);
            if (!GridTypes.FN_COUNT.equals(function)) {
                GridRowValues.requireField(field, "aggregate field");
                GridRowValues.requireNotMasked(field, masked, "aggregate");
            } else if (field != null) {
                GridRowValues.requireField(field, "aggregate field");
                GridRowValues.requireNotMasked(field, masked, "aggregate");
            }
            String alias = GridRowValues.text(entry, GridTypes.ALIAS);
            if (alias == null || alias.isBlank()) {
                alias = field == null ? function : function + "_" + field;
            }
            if (!aliases.add(alias)) {
                throw GridRowValues.invalid("duplicate aggregate alias " + alias);
            }
            measures.add(new Measure(function, field, alias));
        }
        return measures;
    }

    /** Measure values for one bucket of rows, keyed by alias. */
    static ObjectNode measureValues(List<ObjectNode> rows, List<Measure> measures,
                                    int minCellSize) {
        ObjectNode out = GridRowValues.MAPPER.createObjectNode();
        boolean suppressed = minCellSize > 1 && rows.size() < minCellSize;
        for (Measure measure : measures) {
            if (suppressed && !GridTypes.FN_COUNT.equals(measure.function())) {
                out.putNull(measure.alias());
                continue;
            }
            switch (measure.function()) {
                case GridTypes.FN_COUNT -> out.put(measure.alias(),
                        measure.field() == null ? rows.size()
                                : rows.stream().filter(r -> !GridRowValues.isBlank(
                                        GridRowValues.path(r, measure.field()))).count());
                case GridTypes.FN_COUNT_DISTINCT -> {
                    Set<String> seen = new LinkedHashSet<>();
                    for (ObjectNode row : rows) {
                        String value = GridRowValues.bucketText(
                                GridRowValues.path(row, measure.field()));
                        if (value != null) {
                            seen.add(value);
                        }
                    }
                    out.put(measure.alias(), seen.size());
                }
                case GridTypes.FN_SUM, GridTypes.FN_AVG,
                        GridTypes.FN_MIN, GridTypes.FN_MAX -> {
                    BigDecimal result = null;
                    long numericCount = 0;
                    for (ObjectNode row : rows) {
                        BigDecimal value = GridRowValues.asNumber(
                                GridRowValues.path(row, measure.field()));
                        if (value == null) {
                            continue;
                        }
                        numericCount++;
                        result = switch (measure.function()) {
                            case GridTypes.FN_SUM, GridTypes.FN_AVG ->
                                    result == null ? value : result.add(value);
                            case GridTypes.FN_MIN ->
                                    result == null || value.compareTo(result) < 0
                                            ? value : result;
                            default ->
                                    result == null || value.compareTo(result) > 0
                                            ? value : result;
                        };
                    }
                    if (result == null) {
                        out.putNull(measure.alias());
                    } else if (GridTypes.FN_AVG.equals(measure.function())) {
                        putNumber(out, measure.alias(), result.divide(
                                BigDecimal.valueOf(numericCount), 6,
                                RoundingMode.HALF_UP));
                    } else {
                        putNumber(out, measure.alias(), result);
                    }
                }
                default -> out.putNull(measure.alias());
            }
        }
        if (suppressed) {
            out.put("suppressed", true);
        }
        return out;
    }

    /** Plain decimal JSON number: 450, never 4.5E+2. */
    private static void putNumber(ObjectNode out, String alias, BigDecimal value) {
        BigDecimal plain = new BigDecimal(
                value.stripTrailingZeros().toPlainString());
        if (plain.scale() <= 0) {
            try {
                out.put(alias, plain.longValueExact());
                return;
            } catch (ArithmeticException tooBig) {
                // fall through to decimal
            }
        }
        out.put(alias, plain);
    }

    /**
     * Flat multi-field grouping: one entry per distinct key tuple in
     * first-seen order of the (already sorted) rows, each with key,
     * count and measures. Group order follows row order so a sort by
     * the group field yields ordered groups.
     */
    static ArrayNode groups(List<ObjectNode> rows, List<String> groupBy,
                            List<Measure> measures, int minCellSize) {
        Map<List<String>, List<ObjectNode>> buckets = new LinkedHashMap<>();
        for (ObjectNode row : rows) {
            List<String> key = new ArrayList<>();
            for (String field : groupBy) {
                key.add(GridRowValues.bucketText(GridRowValues.path(row, field)));
            }
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
            if (buckets.size() > GridTypes.MAX_GROUPS) {
                throw GridRowValues.tooLarge("grouping exceeds "
                        + GridTypes.MAX_GROUPS + " groups; narrow the filter");
            }
        }
        ArrayNode out = GridRowValues.MAPPER.createArrayNode();
        buckets.forEach((key, bucketRows) -> {
            ObjectNode group = GridRowValues.MAPPER.createObjectNode();
            ObjectNode keyNode = group.putObject("key");
            for (int i = 0; i < groupBy.size(); i++) {
                if (key.get(i) == null) {
                    keyNode.putNull(groupBy.get(i));
                } else {
                    keyNode.put(groupBy.get(i), key.get(i));
                }
            }
            group.put("count", bucketRows.size());
            group.set("measures", measureValues(bucketRows, measures, minCellSize));
            out.add(group);
        });
        return out;
    }

    /**
     * Excel header-filter values: distinct values of one field over
     * the filtered set (the caller excludes this field's own filter
     * when it wants Excel semantics), with counts, optional search
     * substring, blank count and truncation flag.
     */
    static ObjectNode headerValues(List<ObjectNode> rows, String field,
                                   String search, int limit) {
        Map<String, Long> counts = new LinkedHashMap<>();
        long blanks = 0;
        for (ObjectNode row : rows) {
            String value = GridRowValues.bucketText(GridRowValues.path(row, field));
            if (value == null) {
                blanks++;
            } else {
                counts.merge(value, 1L, Long::sum);
            }
        }
        String needle = search == null ? null : search.toLowerCase(Locale.ROOT);
        List<Map.Entry<String, Long>> entries = counts.entrySet().stream()
                .filter(e -> needle == null
                        || e.getKey().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(Comparator
                        .comparing((Map.Entry<String, Long> e) -> e.getKey(),
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Map.Entry::getKey))
                .toList();
        ObjectNode out = GridRowValues.MAPPER.createObjectNode();
        out.put(GridTypes.FIELD, field);
        ArrayNode values = out.putArray("values");
        entries.stream().limit(limit).forEach(e -> {
            ObjectNode item = values.addObject();
            item.put("value", e.getKey());
            item.put("count", e.getValue());
        });
        out.put("blankCount", blanks);
        out.put("distinct", counts.size());
        out.put("truncated", entries.size() > limit);
        return out;
    }

    /**
     * Pivot aggregate: row-field tuples x one column field, one
     * measure, row/column/grand totals. Bucket caps are hard errors.
     */
    static ObjectNode pivot(List<ObjectNode> rows, List<String> rowFields,
                            String colField, Measure measure, int minCellSize) {
        Map<List<String>, Map<String, List<ObjectNode>>> cells = new LinkedHashMap<>();
        Set<String> colBuckets = new LinkedHashSet<>();
        for (ObjectNode row : rows) {
            List<String> rowKey = new ArrayList<>();
            for (String field : rowFields) {
                rowKey.add(GridRowValues.bucketText(GridRowValues.path(row, field)));
            }
            String colKey = GridRowValues.bucketText(
                    GridRowValues.path(row, colField));
            colBuckets.add(colKey);
            if (colBuckets.size() > GridTypes.MAX_PIVOT_COL_BUCKETS) {
                throw GridRowValues.tooLarge("pivot exceeds "
                        + GridTypes.MAX_PIVOT_COL_BUCKETS
                        + " column buckets; narrow the filter");
            }
            cells.computeIfAbsent(rowKey, k -> new LinkedHashMap<>())
                    .computeIfAbsent(colKey, k -> new ArrayList<>()).add(row);
            if (cells.size() > GridTypes.MAX_PIVOT_ROW_BUCKETS) {
                throw GridRowValues.tooLarge("pivot exceeds "
                        + GridTypes.MAX_PIVOT_ROW_BUCKETS
                        + " row buckets; narrow the filter");
            }
        }
        List<String> columns = new ArrayList<>(colBuckets);
        columns.sort(Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));

        ObjectNode out = GridRowValues.MAPPER.createObjectNode();
        ArrayNode rowFieldsNode = out.putArray("rowFields");
        rowFields.forEach(rowFieldsNode::add);
        out.put("colField", colField);
        ArrayNode columnsNode = out.putArray("columns");
        columns.forEach(c -> {
            if (c == null) {
                columnsNode.addNull();
            } else {
                columnsNode.add(c);
            }
        });
        ArrayNode rowsNode = out.putArray("rows");
        Map<String, List<ObjectNode>> colTotals = new LinkedHashMap<>();
        cells.forEach((rowKey, byCol) -> {
            ObjectNode pivotRow = rowsNode.addObject();
            ObjectNode keyNode = pivotRow.putObject("key");
            for (int i = 0; i < rowFields.size(); i++) {
                if (rowKey.get(i) == null) {
                    keyNode.putNull(rowFields.get(i));
                } else {
                    keyNode.put(rowFields.get(i), rowKey.get(i));
                }
            }
            ObjectNode cellsNode = pivotRow.putObject("cells");
            List<ObjectNode> rowAll = new ArrayList<>();
            byCol.forEach((colKey, bucketRows) -> {
                rowAll.addAll(bucketRows);
                colTotals.computeIfAbsent(colKey, k -> new ArrayList<>())
                        .addAll(bucketRows);
                cellsNode.set(colKey == null ? "" : colKey,
                        measureValues(bucketRows, List.of(measure), minCellSize)
                                .get(measure.alias()));
            });
            pivotRow.set("total", measureValues(rowAll, List.of(measure),
                    minCellSize).get(measure.alias()));
        });
        ObjectNode totalsNode = out.putObject("columnTotals");
        colTotals.forEach((colKey, bucketRows) -> totalsNode.set(
                colKey == null ? "" : colKey,
                measureValues(bucketRows, List.of(measure), minCellSize)
                        .get(measure.alias())));
        out.set("grandTotal", measureValues(rows, List.of(measure), minCellSize)
                .get(measure.alias()));
        out.put("rowCount", rows.size());
        return out;
    }
}
