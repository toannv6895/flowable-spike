package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.QueryTypes;
import com.example.spike.kernel.context.CurrentUserContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Safe query-table backend for the {@code queryTable} component:
 * {@code POST /api/forms/query-table} with
 * {@code {source, definitionKey?, filters:[{field, operator, value}],
 * page, perPage, sorts?}} returns {@code {items:[rows], total}}.
 *
 * <p>Safety contract: the source and every operator come from whitelists
 * ({@link QueryTypes}), field/sort names must match
 * {@link QueryTypes#FIELD_NAME_REGEX}, filter values must be scalars, and
 * filtering/sorting runs in memory over rows the caller may already see -
 * no free-form SQL, JPQL or expression is ever built from the request.
 * {@code perPage} is clamped to {@value #MAX_PER_PAGE}, {@code page} is
 * 1-based (amis convention, like the page data endpoint), filters are
 * capped at {@value #MAX_FILTERS} and sorts at {@value #MAX_SORTS}.
 * {@code sorts} accepts {@code ["field:asc", "field2:desc"]},
 * {@code [{field, direction|dir}]} or one {@code "field:asc,field2:desc"}
 * string; earlier entries win, missing values sort last in both directions.
 *
 * <p>Sources:
 * <ul>
 *   <li>{@code dataObject}: instances of {@code definitionKey} in the
 *       caller's tenant via {@link DataObjectInstanceService#listAll}
 *       (definition existence, allowedGroups and service-backed delegation
 *       included). A row is the instance {@code data} object; {@code id},
 *       {@code externalId}, {@code businessKey} and {@code definitionKey}
 *       are filled in when the data does not already carry them. Filters
 *       run on those fields.</li>
 *   <li>{@code processVariables}: running process instances, optionally
 *       narrowed by {@code definitionKey} (process definition key). Tenant
 *       isolation follows the Work module: the engine instance tenantId
 *       (blank reads as the default tenant) must equal the caller's tenant,
 *       and when the variables carry a non-blank string {@code tenantId}
 *       that differs from the caller's tenant the instance is excluded too
 *       (defence for instances started without an engine tenant). A row is
 *       the instance variables (JSON-safe) plus {@code id},
 *       {@code processDefinitionKey}, {@code businessKey}, {@code name} and
 *       {@code startTime} when not already present as variables. Filters
 *       run on the variables.</li>
 * </ul>
 *
 * <p>Comparison semantics: {@code eq}/{@code ne} compare numbers
 * numerically (numeric strings included), booleans by value, strings
 * exactly; a missing field is {@code ne} any non-null value and {@code eq}
 * only a null value. {@code gt/gte/lt/lte} compare numerically when both
 * sides are numeric, else as strings (ISO dates order correctly).
 * {@code contains} is a case-insensitive substring test on strings, or
 * element equality when the field is an array. {@code empty} matches
 * missing/null/blank-string/empty-array/empty-object; {@code notEmpty} is
 * its inverse. {@code total} counts rows after filtering, before paging.
 */
@Service
public class FormQueryTableService {

    public static final int MAX_PER_PAGE = 200;
    public static final int DEFAULT_PER_PAGE = 20;
    public static final int MAX_FILTERS = 20;
    public static final int MAX_SORTS = 5;

    private static final Pattern FIELD_NAME = Pattern.compile(QueryTypes.FIELD_NAME_REGEX);

    private record Filter(String field, String operator, JsonNode value) {
    }

    private record Sort(String field, boolean descending) {
    }

    private record Query(String source, String definitionKey, List<Filter> filters,
                         int page, int perPage, List<Sort> sorts,
                         String keyword, List<String> searchFields) {
    }

    private final DataObjectInstanceService dataObjectInstanceService;
    private final RuntimeService runtimeService;
    private final CurrentUserContext userContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormQueryTableService(DataObjectInstanceService dataObjectInstanceService,
                                 RuntimeService runtimeService,
                                 CurrentUserContext userContext) {
        this.dataObjectInstanceService = dataObjectInstanceService;
        this.runtimeService = runtimeService;
        this.userContext = userContext;
    }

    public Map<String, Object> query(String userId, String tenantId, Set<String> groups,
                                     JsonNode body) {
        Query query = parse(body);
        List<ObjectNode> rows = switch (query.source()) {
            case QueryTypes.SOURCE_DATA_OBJECT ->
                    dataObjectRows(userId, tenantId, groups, query.definitionKey());
            case QueryTypes.SOURCE_PROCESS_VARIABLES ->
                    processVariableRows(tenantId, query.definitionKey());
            default -> throw invalid("Query source must be one of dataObject, processVariables");
        };
        List<ObjectNode> filtered = new ArrayList<>();
        for (ObjectNode row : rows) {
            if (matchesAll(row, query.filters())
                    && matchesKeyword(row, query)) {
                filtered.add(row);
            }
        }
        sort(filtered, query.sorts());
        int total = filtered.size();
        long from = (long) (query.page() - 1) * query.perPage();
        ArrayNode items = objectMapper.createArrayNode();
        if (from < total) {
            int to = (int) Math.min(from + query.perPage(), total);
            filtered.subList((int) from, to).forEach(items::add);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(FormFields.ITEMS, items);
        view.put(FormFields.TOTAL, total);
        return view;
    }

    // ---------- sources ----------

    private List<ObjectNode> dataObjectRows(String userId, String tenantId, Set<String> groups,
                                            String definitionKey) {
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        try {
            List<ObjectNode> rows = new ArrayList<>();
            for (DataObjectInstance instance : dataObjectInstanceService.listAll(definitionKey)) {
                ObjectNode row = instance.data() != null && instance.data().isObject()
                        ? (ObjectNode) instance.data().deepCopy()
                        : objectMapper.createObjectNode();
                putIfAbsent(row, "id", instance.id());
                putIfAbsent(row, "externalId", instance.externalId());
                putIfAbsent(row, "businessKey", instance.businessKey());
                putIfAbsent(row, FormFields.DEFINITION_KEY, instance.definitionKey());
                rows.add(row);
            }
            return rows;
        } catch (DataObjectException e) {
            throw new FormException(e.getStatus() == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.QUERY_INVALID, e.getStatus(),
                    ProblemIds.INVALID_QUERY,
                    e.getMessage());
        } finally {
            userContext.clear();
        }
    }

    private List<ObjectNode> processVariableRows(String tenantId, String definitionKey) {
        String tenant = effectiveTenant(tenantId);
        var processQuery = runtimeService.createProcessInstanceQuery();
        if (definitionKey != null) {
            processQuery.processDefinitionKey(definitionKey);
        }
        List<ProcessInstance> instances = processQuery.list().stream()
                .filter(i -> tenant.equals(effectiveTenant(i.getTenantId())))
                .sorted(Comparator.comparing(ProcessInstance::getStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        List<ObjectNode> rows = new ArrayList<>();
        for (ProcessInstance instance : instances) {
            Map<String, Object> variables = VariableViews.jsonSafeMap(
                    runtimeService.getVariables(instance.getId()));
            Object variableTenant = variables.get(FormFields.TENANT_ID);
            if (variableTenant instanceof String tenantValue && !tenantValue.isBlank()
                    && !tenant.equals(tenantValue)) {
                continue;
            }
            ObjectNode row = objectMapper.valueToTree(variables);
            putIfAbsent(row, "id", instance.getId());
            putIfAbsent(row, "processDefinitionKey", instance.getProcessDefinitionKey());
            putIfAbsent(row, "businessKey", instance.getBusinessKey());
            putIfAbsent(row, "name", instance.getName());
            putIfAbsent(row, "startTime", instance.getStartTime() == null
                    ? null : instance.getStartTime().toInstant().toString());
            rows.add(row);
        }
        return rows;
    }

    private void putIfAbsent(ObjectNode row, String field, Object value) {
        if (value != null && !row.has(field)) {
            row.set(field, objectMapper.valueToTree(value));
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
    }

    // ---------- request parsing ----------

    private Query parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("Query table request body must be a JSON object "
                    + "{source, definitionKey?, filters, page, perPage, sorts?}");
        }
        String source = text(body, FormFields.SOURCE);
        if (source == null || !QueryTypes.SOURCES.contains(source)) {
            throw invalid("Query source must be one of dataObject, processVariables");
        }
        String definitionKey = text(body, FormFields.DEFINITION_KEY);
        JsonNode definitionKeyNode = body.get(FormFields.DEFINITION_KEY);
        if (definitionKeyNode != null && !definitionKeyNode.isNull()
                && (definitionKey == null || definitionKey.isBlank())) {
            throw invalid("Query definitionKey must be a non-blank string");
        }
        if (QueryTypes.SOURCE_DATA_OBJECT.equals(source)
                && (definitionKey == null || definitionKey.isBlank())) {
            throw invalid("dataObject query requires a definitionKey");
        }
        String keyword = text(body, "keyword");
        if (keyword != null && keyword.length() > 200) {
            throw invalid("Query keyword is limited to 200 characters");
        }
        return new Query(source,
                definitionKey == null || definitionKey.isBlank() ? null : definitionKey.trim(),
                parseFilters(body.get(FormFields.FILTERS)),
                Math.max(1, parseInt(body.get(FormFields.PAGE), 1, FormFields.PAGE)),
                Math.min(MAX_PER_PAGE,
                        Math.max(1, parseInt(body.get(FormFields.PER_PAGE),
                                DEFAULT_PER_PAGE, FormFields.PER_PAGE))),
                parseSorts(body.get(FormFields.SORTS)),
                keyword == null || keyword.isBlank() ? null : keyword.trim(),
                parseSearchFields(body.get(FormFields.SEARCH_FIELDS)));
    }

    private List<String> parseSearchFields(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > 20) {
            throw invalid("Query searchFields must be an array of "
                    + "at most 20 field names");
        }
        List<String> fields = new ArrayList<>();
        for (JsonNode entry : node) {
            if (!entry.isString()
                    || !FIELD_NAME.matcher(entry.asString()).matches()) {
                throw invalid("Query searchFields entries must be "
                        + "identifiers or dotted paths");
            }
            fields.add(entry.asString());
        }
        return fields;
    }

    /** Keyword search over searchFields (all scalar fields when empty). */
    private boolean matchesKeyword(ObjectNode row, Query query) {
        if (query.keyword() == null) {
            return true;
        }
        String needle = query.keyword().toLowerCase(Locale.ROOT);
        if (!query.searchFields().isEmpty()) {
            for (String field : query.searchFields()) {
                JsonNode value = path(row, field);
                if (value != null && !value.isNull()
                        && !value.isObject() && !value.isArray()
                        && value.asString().toLowerCase(Locale.ROOT)
                                .contains(needle)) {
                    return true;
                }
            }
            return false;
        }
        for (JsonNode value : row.values()) {
            if (value != null && !value.isNull() && !value.isObject()
                    && !value.isArray()
                    && value.asString().toLowerCase(Locale.ROOT)
                            .contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private List<Filter> parseFilters(JsonNode filtersNode) {
        if (filtersNode == null || filtersNode.isNull()) {
            return List.of();
        }
        if (!filtersNode.isArray()) {
            throw invalid("Query filters must be an array of {field, operator, value}");
        }
        if (filtersNode.size() > MAX_FILTERS) {
            throw invalid("Query filters are limited to " + MAX_FILTERS);
        }
        List<Filter> filters = new ArrayList<>();
        for (int i = 0; i < filtersNode.size(); i++) {
            JsonNode filter = filtersNode.get(i);
            if (filter == null || !filter.isObject()) {
                throw invalid("filters[" + i + "] must be an object {field, operator, value}");
            }
            String field = text(filter, FormFields.FIELD);
            if (field == null || !FIELD_NAME.matcher(field).matches()) {
                throw invalid("filters[" + i + "] field must be an identifier or dotted path");
            }
            String operator = text(filter, FormFields.OPERATOR);
            if (operator == null || !QueryTypes.OPERATORS.contains(operator)) {
                throw invalid("filters[" + i + "] operator must be one of "
                        + "eq, ne, gt, gte, lt, lte, contains, empty, notEmpty");
            }
            JsonNode value = filter.get(FormFields.VALUE);
            if (!QueryTypes.VALUELESS_OPERATORS.contains(operator)
                    && (value == null || value.isObject() || value.isArray())) {
                throw invalid("filters[" + i + "] requires a scalar value");
            }
            filters.add(new Filter(field, operator, value));
        }
        return filters;
    }

    private List<Sort> parseSorts(JsonNode sortsNode) {
        if (sortsNode == null || sortsNode.isNull()) {
            return List.of();
        }
        List<Sort> sorts = new ArrayList<>();
        if (sortsNode.isString()) {
            for (String entry : sortsNode.asString().split(",")) {
                if (!entry.isBlank()) {
                    sorts.add(parseSortEntry(entry.trim()));
                }
            }
        } else if (sortsNode.isArray()) {
            for (JsonNode entry : sortsNode) {
                if (entry != null && entry.isString()) {
                    sorts.add(parseSortEntry(entry.asString().trim()));
                } else if (entry != null && entry.isObject()) {
                    String field = text(entry, FormFields.FIELD);
                    String direction = text(entry, FormFields.DIRECTION);
                    if (direction == null) {
                        direction = text(entry, FormFields.DIR);
                    }
                    sorts.add(sortOf(field, direction));
                } else {
                    throw invalid("Sorts entries must be \"field:asc|desc\" strings "
                            + "or {field, direction} objects");
                }
            }
        } else {
            throw invalid("Sorts must be an array or a \"field:asc,field2:desc\" string");
        }
        if (sorts.size() > MAX_SORTS) {
            throw invalid("Sorts are limited to " + MAX_SORTS);
        }
        return sorts;
    }

    private Sort parseSortEntry(String entry) {
        int colon = entry.lastIndexOf(':');
        if (colon < 0) {
            return sortOf(entry, QueryTypes.DIR_ASC);
        }
        return sortOf(entry.substring(0, colon).trim(), entry.substring(colon + 1).trim());
    }

    private Sort sortOf(String field, String direction) {
        if (field == null || !FIELD_NAME.matcher(field).matches()) {
            throw invalid("Sort field must be an identifier or dotted path");
        }
        if (direction == null || direction.isBlank()
                || QueryTypes.DIR_ASC.equalsIgnoreCase(direction)) {
            return new Sort(field, false);
        }
        if (QueryTypes.DIR_DESC.equalsIgnoreCase(direction)) {
            return new Sort(field, true);
        }
        throw invalid("Sort direction must be asc or desc");
    }

    private int parseInt(JsonNode value, int fallback, String field) {
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isIntegralNumber()) {
            throw invalid("Query " + field + " must be an integer");
        }
        long parsed = value.asLong();
        return parsed > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) parsed;
    }

    // ---------- filtering / sorting ----------

    private boolean matchesAll(ObjectNode row, List<Filter> filters) {
        for (Filter filter : filters) {
            if (!matches(path(row, filter.field()), filter)) {
                return false;
            }
        }
        return true;
    }

    private boolean matches(JsonNode actual, Filter filter) {
        JsonNode expected = filter.value();
        return switch (filter.operator()) {
            case QueryTypes.OP_EMPTY -> isEmpty(actual);
            case QueryTypes.OP_NOT_EMPTY -> !isEmpty(actual);
            case QueryTypes.OP_EQ -> equalsValue(actual, expected);
            case QueryTypes.OP_NE -> !equalsValue(actual, expected);
            case QueryTypes.OP_CONTAINS -> containsValue(actual, expected);
            case QueryTypes.OP_GT -> ordered(actual, expected, c -> c > 0);
            case QueryTypes.OP_GTE -> ordered(actual, expected, c -> c >= 0);
            case QueryTypes.OP_LT -> ordered(actual, expected, c -> c < 0);
            case QueryTypes.OP_LTE -> ordered(actual, expected, c -> c <= 0);
            default -> false;
        };
    }

    private boolean isEmpty(JsonNode value) {
        return value == null || value.isNull()
                || (value.isString() && value.asString().isBlank())
                || ((value.isArray() || value.isObject()) && value.isEmpty());
    }

    private boolean equalsValue(JsonNode actual, JsonNode expected) {
        boolean actualMissing = actual == null || actual.isNull();
        boolean expectedNull = expected == null || expected.isNull();
        if (actualMissing || expectedNull) {
            return actualMissing && expectedNull;
        }
        BigDecimal actualNumber = asNumber(actual);
        BigDecimal expectedNumber = asNumber(expected);
        if (actualNumber != null && expectedNumber != null) {
            return actualNumber.compareTo(expectedNumber) == 0;
        }
        if (actual.isBoolean() || expected.isBoolean()) {
            return actual.isBoolean() && expected.isBoolean()
                    && actual.asBoolean() == expected.asBoolean();
        }
        return actual.isString() && expected.isString()
                && actual.asString().equals(expected.asString());
    }

    private boolean containsValue(JsonNode actual, JsonNode expected) {
        if (actual == null || expected == null || expected.isNull()) {
            return false;
        }
        if (actual.isString() && expected.isString()) {
            return actual.asString().toLowerCase(Locale.ROOT)
                    .contains(expected.asString().toLowerCase(Locale.ROOT));
        }
        if (actual.isArray()) {
            for (JsonNode element : actual) {
                if (equalsValue(element, expected)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Ordered comparison; missing/incomparable values never match. */
    private boolean ordered(JsonNode actual, JsonNode expected,
                            java.util.function.IntPredicate test) {
        Integer comparison = compareOrdered(actual, expected);
        return comparison != null && test.test(comparison);
    }

    private Integer compareOrdered(JsonNode actual, JsonNode expected) {
        if (actual == null || actual.isNull() || expected == null || expected.isNull()
                || actual.isObject() || actual.isArray()
                || actual.isBoolean() || expected.isBoolean()) {
            return null;
        }
        BigDecimal actualNumber = asNumber(actual);
        BigDecimal expectedNumber = asNumber(expected);
        if (actualNumber != null && expectedNumber != null) {
            return actualNumber.compareTo(expectedNumber);
        }
        String actualText = actual.isString() ? actual.asString() : actual.toString();
        String expectedText = expected.isString() ? expected.asString() : expected.toString();
        return actualText.compareTo(expectedText);
    }

    private void sort(List<ObjectNode> rows, List<Sort> sorts) {
        if (sorts.isEmpty()) {
            return;
        }
        rows.sort((left, right) -> {
            for (Sort sort : sorts) {
                JsonNode leftValue = path(left, sort.field());
                JsonNode rightValue = path(right, sort.field());
                boolean leftMissing = leftValue == null || leftValue.isNull();
                boolean rightMissing = rightValue == null || rightValue.isNull();
                if (leftMissing || rightMissing) {
                    if (leftMissing != rightMissing) {
                        return leftMissing ? 1 : -1;
                    }
                    continue;
                }
                int comparison = compareForSort(leftValue, rightValue);
                if (comparison != 0) {
                    return sort.descending() ? -comparison : comparison;
                }
            }
            return 0;
        });
    }

    private int compareForSort(JsonNode left, JsonNode right) {
        BigDecimal leftNumber = asNumber(left);
        BigDecimal rightNumber = asNumber(right);
        if (leftNumber != null && rightNumber != null) {
            return leftNumber.compareTo(rightNumber);
        }
        if (left.isBoolean() && right.isBoolean()) {
            return Boolean.compare(left.asBoolean(), right.asBoolean());
        }
        String leftText = left.isString() ? left.asString() : left.toString();
        String rightText = right.isString() ? right.asString() : right.toString();
        int comparison = String.CASE_INSENSITIVE_ORDER.compare(leftText, rightText);
        return comparison != 0 ? comparison : leftText.compareTo(rightText);
    }

    private BigDecimal asNumber(JsonNode node) {
        if (node == null) {
            return null;
        }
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

    /** Dotted-path lookup, e.g. filter/sort field "customer.name". */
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

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private FormException invalid(String message) {
        return new FormException(ErrorCodes.QUERY_INVALID, 400, ProblemIds.INVALID_QUERY, message);
    }
}
