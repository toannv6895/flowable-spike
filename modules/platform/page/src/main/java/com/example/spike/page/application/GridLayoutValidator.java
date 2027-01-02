package com.example.spike.page.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Deep validation + normalisation of a persisted grid layout
 * (contract addendum section 6.2): columns (field/order/visible/
 * width/pinned), sorts, filters, groupBy and pageSize. Every problem
 * is collected as {path, code, message} with a Vietnamese message so
 * the UI can mark the exact field; nothing is written when the list
 * is non-empty. Field names are checked against a strict whitelist
 * pattern (the page module has no per-scope schema source; unknown
 * fields are still dropped client-side against the element schema).
 */
public final class GridLayoutValidator {

    public record Problem(String path, String code, String message) {
    }

    static final String FIELD_PATTERN = "[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}";
    private static final Set<String> LAYOUT_KEYS =
            Set.of("columns", "sorts", "filters", "groupBy", "pageSize");
    private static final Set<String> OPERATORS = Set.of(
            "eq", "ne", "gt", "gte", "lt", "lte", "contains",
            "startsWith", "endsWith", "in", "notIn", "isNull",
            "isNotNull", "between");
    private static final int MAX_COLUMNS = 200;
    private static final int MAX_SORTS = 5;
    private static final int MAX_FILTERS = 20;
    private static final int MAX_GROUP_BY = 3;

    private final ObjectMapper mapper = new ObjectMapper();

    List<Problem> validateLayout(JsonNode layout, String base) {
        List<Problem> problems = new ArrayList<>();
        if (layout == null || layout.isNull()) {
            return problems;
        }
        if (!layout.isObject()) {
            problems.add(new Problem(base, "TYPE",
                    "Layout phải là một đối tượng"));
            return problems;
        }
        layout.properties().forEach(entry -> {
            if (!LAYOUT_KEYS.contains(entry.getKey())) {
                problems.add(new Problem(base + "." + entry.getKey(),
                        "UNKNOWN_FIELD",
                        "Trường layout không được hỗ trợ: " + entry.getKey()));
            }
        });
        validateColumns(layout.get("columns"), base + ".columns", problems);
        validateSorts(layout.get("sorts"), base + ".sorts", problems);
        validateFilters(layout.get("filters"), base + ".filters", problems);
        validateGroupBy(layout.get("groupBy"), base + ".groupBy", problems);
        JsonNode pageSize = layout.get("pageSize");
        if (pageSize != null && !pageSize.isNull()) {
            if (!pageSize.isIntegralNumber()
                    || pageSize.asInt() < 1 || pageSize.asInt() > 200) {
                problems.add(new Problem(base + ".pageSize", "OUT_OF_RANGE",
                        "Số dòng mỗi trang phải từ 1 đến 200"));
            }
        }
        return problems;
    }

    private void validateColumns(JsonNode columns, String base,
                                 List<Problem> problems) {
        if (columns == null || columns.isNull()) {
            return;
        }
        if (!columns.isArray()) {
            problems.add(new Problem(base, "TYPE",
                    "Danh sách cột phải là một mảng"));
            return;
        }
        if (columns.size() > MAX_COLUMNS) {
            problems.add(new Problem(base, "TOO_MANY",
                    "Tối đa " + MAX_COLUMNS + " cột"));
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            JsonNode column = columns.get(i);
            String path = base + "[" + i + "]";
            if (column == null || !column.isObject()) {
                problems.add(new Problem(path, "TYPE",
                        "Mỗi cột phải là một đối tượng"));
                continue;
            }
            String field = text(column.get("field"));
            if (field == null || !field.matches(FIELD_PATTERN)) {
                problems.add(new Problem(path + ".field", "INVALID_FIELD",
                        "Tên cột không hợp lệ"));
            } else if (!seen.add(field)) {
                problems.add(new Problem(path + ".field", "DUPLICATE",
                        "Cột bị trùng: " + field));
            }
            JsonNode visible = column.get("visible");
            if (visible != null && !visible.isNull() && !visible.isBoolean()) {
                problems.add(new Problem(path + ".visible", "TYPE",
                        "Trạng thái hiển thị cột phải là đúng/sai"));
            }
            JsonNode width = column.get("width");
            if (width != null && !width.isNull()
                    && (!width.isNumber() || width.asDouble() < 40
                            || width.asDouble() > 2000)) {
                problems.add(new Problem(path + ".width", "OUT_OF_RANGE",
                        "Độ rộng cột phải từ 40 đến 2000"));
            }
            JsonNode pinned = column.get("pinned");
            if (pinned != null && !pinned.isNull() && !pinned.isBoolean()
                    && !(pinned.isString() && Set.of("left", "right", "none")
                            .contains(pinned.asString()))) {
                problems.add(new Problem(path + ".pinned", "INVALID_VALUE",
                        "Ghim cột phải là đúng/sai hoặc left/right/none"));
            }
        }
    }

    private void validateSorts(JsonNode sorts, String base,
                               List<Problem> problems) {
        if (sorts == null || sorts.isNull()) {
            return;
        }
        if (!sorts.isArray()) {
            problems.add(new Problem(base, "TYPE",
                    "Danh sách sắp xếp phải là một mảng"));
            return;
        }
        if (sorts.size() > MAX_SORTS) {
            problems.add(new Problem(base, "TOO_MANY",
                    "Tối đa " + MAX_SORTS + " tiêu chí sắp xếp"));
        }
        for (int i = 0; i < sorts.size(); i++) {
            JsonNode sort = sorts.get(i);
            String path = base + "[" + i + "]";
            String field = sort != null && sort.isObject()
                    ? text(sort.get("field")) : text(sort);
            if (field == null || !field.matches(FIELD_PATTERN)) {
                problems.add(new Problem(path + ".field", "INVALID_FIELD",
                        "Tên cột sắp xếp không hợp lệ"));
            }
            if (sort != null && sort.isObject()) {
                String direction = text(sort.get("direction"));
                if (direction != null && !Set.of("asc", "desc")
                        .contains(direction.toLowerCase())) {
                    problems.add(new Problem(path + ".direction",
                            "INVALID_VALUE",
                            "Chiều sắp xếp phải là asc hoặc desc"));
                }
            }
        }
    }

    private void validateFilters(JsonNode filters, String base,
                                 List<Problem> problems) {
        if (filters == null || filters.isNull()) {
            return;
        }
        if (!filters.isArray()) {
            problems.add(new Problem(base, "TYPE",
                    "Danh sách bộ lọc phải là một mảng"));
            return;
        }
        if (filters.size() > MAX_FILTERS) {
            problems.add(new Problem(base, "TOO_MANY",
                    "Tối đa " + MAX_FILTERS + " bộ lọc"));
        }
        for (int i = 0; i < filters.size(); i++) {
            JsonNode filter = filters.get(i);
            String path = base + "[" + i + "]";
            if (filter == null || !filter.isObject()) {
                problems.add(new Problem(path, "TYPE",
                        "Mỗi bộ lọc phải là một đối tượng"));
                continue;
            }
            String field = text(filter.get("field"));
            if (field == null || !field.matches(FIELD_PATTERN)) {
                problems.add(new Problem(path + ".field", "INVALID_FIELD",
                        "Tên cột lọc không hợp lệ"));
            }
            String operator = text(filter.get("operator"));
            if (operator == null || !OPERATORS.contains(operator)) {
                problems.add(new Problem(path + ".operator", "INVALID_VALUE",
                        "Toán tử lọc không được hỗ trợ"));
            } else if (!operator.equals("isNull")
                    && !operator.equals("isNotNull")
                    && (filter.get("value") == null
                            || filter.get("value").isNull())) {
                problems.add(new Problem(path + ".value", "REQUIRED",
                        "Bộ lọc cần giá trị so sánh"));
            }
        }
    }

    private void validateGroupBy(JsonNode groupBy, String base,
                                 List<Problem> problems) {
        if (groupBy == null || groupBy.isNull()) {
            return;
        }
        if (!groupBy.isArray()) {
            problems.add(new Problem(base, "TYPE",
                    "Danh sách nhóm phải là một mảng"));
            return;
        }
        if (groupBy.size() > MAX_GROUP_BY) {
            problems.add(new Problem(base, "TOO_MANY",
                    "Tối đa " + MAX_GROUP_BY + " cột nhóm"));
        }
        for (int i = 0; i < groupBy.size(); i++) {
            JsonNode item = groupBy.get(i);
            String field = item != null && item.isObject()
                    ? text(item.get("field")) : text(item);
            if (field == null || !field.matches(FIELD_PATTERN)) {
                problems.add(new Problem(base + "[" + i + "]",
                        "INVALID_FIELD", "Tên cột nhóm không hợp lệ"));
            }
        }
    }

    ObjectNode layoutFromLegacyColumns(JsonNode columns) {
        if (columns == null || !columns.isObject()) {
            return null;
        }
        JsonNode order = columns.get("order");
        JsonNode visible = columns.get("visible");
        Set<String> visibleSet = new HashSet<>();
        boolean hasVisible = visible != null && visible.isArray();
        if (hasVisible) {
            visible.forEach(v -> {
                if (v.isString()) {
                    visibleSet.add(v.asString());
                }
            });
        }
        ArrayNode out = mapper.createArrayNode();
        Set<String> seen = new HashSet<>();
        if (order != null && order.isArray()) {
            order.forEach(v -> {
                if (v.isString() && seen.add(v.asString())) {
                    ObjectNode column = mapper.createObjectNode();
                    column.put("field", v.asString());
                    column.put("visible",
                            !hasVisible || visibleSet.contains(v.asString()));
                    out.add(column);
                }
            });
        }
        visibleSet.forEach(field -> {
            if (seen.add(field)) {
                ObjectNode column = mapper.createObjectNode();
                column.put("field", field);
                column.put("visible", true);
                out.add(column);
            }
        });
        if (out.isEmpty()) {
            return null;
        }
        ObjectNode layout = mapper.createObjectNode();
        layout.set("columns", out);
        return layout;
    }

    static String text(JsonNode node) {
        return node != null && node.isString() ? node.asString() : null;
    }
}
