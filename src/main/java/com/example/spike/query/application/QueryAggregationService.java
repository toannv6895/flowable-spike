package com.example.spike.query.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.example.spike.query.domain.QueryConstants;
import com.example.spike.query.domain.QueryException;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Query model aggregations [bundle: demo aggregation builder;
 * execution own-decision over the matched rows before paging, so
 * counts never leak rows the caller cannot see]. Content shape:
 * {@code aggregations:[{name,type,field,size?,interval?}]} with
 * type terms/count/sum/avg/min/max/dateHistogram. Result shape:
 * {@code {name:[{key,docCount,value?}]}} — terms/dateHistogram are
 * bucket lists, metrics are one bucket with the computed value.
 */
@Component
public class QueryAggregationService {

    public void validate(JsonNode content) {
        JsonNode aggregations = content == null ? null
                : content.get("aggregations");
        if (aggregations == null || aggregations.isNull()) {
            return;
        }
        if (!aggregations.isArray()) {
            throw QueryException.invalid(
                    "Field 'aggregations' must be an array");
        }
        List<String> names = new ArrayList<>();
        for (JsonNode aggregation : aggregations) {
            String name = text(aggregation, "name");
            String type = text(aggregation, "type");
            String field = text(aggregation, "field");
            if (name == null) {
                throw QueryException.invalid(
                        "Aggregation name is required");
            }
            if (names.contains(name)) {
                throw QueryException.invalid(
                        "Duplicate aggregation name " + name);
            }
            names.add(name);
            if (type == null
                    || !QueryConstants.AGGREGATION_TYPES.contains(type)) {
                throw QueryException.invalid("Aggregation '" + name
                        + "' type must be one of "
                        + QueryConstants.AGGREGATION_TYPES);
            }
            if (!"count".equals(type) && field == null) {
                throw QueryException.invalid("Aggregation '" + name
                        + "' field is required");
            }
            String interval = text(aggregation, "interval");
            if ("dateHistogram".equals(type) && interval != null
                    && !QueryConstants.DATE_INTERVALS.contains(interval)) {
                throw QueryException.invalid("Aggregation '" + name
                        + "' interval must be one of "
                        + QueryConstants.DATE_INTERVALS);
            }
        }
        JsonNode builder = content.get("builder");
        if (builder != null && !builder.isNull() && !builder.isObject()) {
            throw QueryException.invalid(
                    "Field 'builder' must be an object");
        }
    }

    public Map<String, Object> compute(JsonNode content,
                                       List<Map<String, Object>> rows) {
        Map<String, Object> result = new LinkedHashMap<>();
        JsonNode aggregations = content == null ? null
                : content.get("aggregations");
        if (aggregations == null || !aggregations.isArray()) {
            return result;
        }
        for (JsonNode aggregation : aggregations) {
            String name = text(aggregation, "name");
            String type = text(aggregation, "type");
            String field = text(aggregation, "field");
            if (name == null || type == null) {
                continue;
            }
            result.put(name, switch (type) {
                case "terms" -> terms(field, rows,
                        aggregation.path("size").asInt(10));
                case "dateHistogram" -> dateHistogram(field, rows,
                        text(aggregation, "interval"));
                case "count" -> List.of(bucket("count", rows.size(),
                        (double) rows.size()));
                default -> List.of(metric(type, field, rows));
            });
        }
        return result;
    }

    private List<Map<String, Object>> terms(
            String field, List<Map<String, Object>> rows, int size) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Object value = BoolQueryEvaluator.fieldValue(row, field);
            String key = value == null ? "(empty)"
                    : String.valueOf(value);
            counts.merge(key, 1L, Long::sum);
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue()
                        .reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(Math.max(1, Math.min(size, 100)))
                .map(entry -> bucket(entry.getKey(), entry.getValue(),
                        null))
                .toList();
    }

    private List<Map<String, Object>> dateHistogram(
            String field, List<Map<String, Object>> rows,
            String interval) {
        String step = interval == null ? "month" : interval;
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Object value = BoolQueryEvaluator.fieldValue(row, field);
            LocalDate date = parseDate(value);
            if (date == null) {
                continue;
            }
            String key = switch (step) {
                case "day" -> date.toString();
                case "week" -> date.get(WeekFields.ISO.weekBasedYear())
                        + "-W" + String.format("%02d",
                        date.get(WeekFields.ISO.weekOfWeekBasedYear()));
                default -> date.format(
                        DateTimeFormatter.ofPattern("yyyy-MM"));
            };
            counts.merge(key, 1L, Long::sum);
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> bucket(entry.getKey(), entry.getValue(),
                        null))
                .toList();
    }

    private Map<String, Object> metric(String type, String field,
                                       List<Map<String, Object>> rows) {
        List<Double> values = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object value = BoolQueryEvaluator.fieldValue(row, field);
            Double number = number(value);
            if (number != null) {
                values.add(number);
            }
        }
        Double result = values.isEmpty() ? null : switch (type) {
            case "sum" -> values.stream().mapToDouble(d -> d).sum();
            case "avg" -> values.stream().mapToDouble(d -> d)
                    .average().orElse(0);
            case "min" -> values.stream().mapToDouble(d -> d)
                    .min().orElse(0);
            case "max" -> values.stream().mapToDouble(d -> d)
                    .max().orElse(0);
            default -> null;
        };
        return bucket(type, values.size(), result);
    }

    private Map<String, Object> bucket(String key, long docCount,
                                       Double value) {
        Map<String, Object> bucket = new LinkedHashMap<>();
        bucket.put("key", key);
        bucket.put("docCount", docCount);
        if (value != null) {
            bucket.put("value", value);
        }
        return bucket;
    }

    private Double number(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private LocalDate parseDate(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        try {
            return Instant.parse(text).atZone(ZoneOffset.UTC)
                    .toLocalDate();
        } catch (RuntimeException ignored) {
            // fall through to plain date
        }
        try {
            return LocalDate.parse(text.substring(0,
                    Math.min(10, text.length())));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : null;
    }
}
