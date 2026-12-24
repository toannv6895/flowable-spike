package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.QueryTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Definition + submission contract for the P0 desktop slice B elements:
 * {@code gridData} (server-side query grid binding the selected row
 * key), {@code propertyGrid} (editable property list binding one
 * object), {@code splitter} (two-pane container, children flat) and
 * the {@code masterDetail} splitter/server-query upgrade.
 *
 * <p>Permission: {@code permissionGroups} on gridData/propertyGrid is
 * enforced at submit (a value from a caller outside the groups is
 * rejected, never stored); a property field with its own
 * {@code permissionGroups} is stripped from the stored object for
 * callers outside the groups. Audit: property fields marked
 * {@code sensitive} (or type {@code password}) are masked in the
 * stored submission like password variables.
 */
public final class FormP0GridValidator {

    static final String GRID_DATA = "gridData";
    static final String PROPERTY_GRID = "propertyGrid";
    static final String SPLITTER = "splitter";
    static final String MASTER_DETAIL = "masterDetail";
    private static final Set<String> PROPERTY_TYPES = Set.of(
            "text", "number", "select", "switch", "date", "textarea",
            "password");
    private static final Set<String> ORIENTATIONS = Set.of(
            "horizontal", "vertical");
    private static final Pattern FIELD_NAME =
            Pattern.compile(QueryTypes.FIELD_NAME_REGEX);
    private static final Pattern VARIABLE =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final int MAX_FIELDS = 100;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FormP0GridValidator() {
    }

    public static boolean isP0GridType(String type) {
        return ComponentTypes.GRID_DATA.equals(type)
                || ComponentTypes.PROPERTY_GRID.equals(type)
                || ComponentTypes.SPLITTER.equals(type)
                || ComponentTypes.MASTER_DETAIL.equals(type);
    }

    // ---------- definition ----------

    public static void validateDefinition(JsonNode component, String type,
                                          List<ValidationProblem> problems) {
        if (ComponentTypes.GRID_DATA.equals(type)) {
            validateGridData(component, problems);
        } else if (ComponentTypes.PROPERTY_GRID.equals(type)) {
            validatePropertyGrid(component, problems);
        } else if (ComponentTypes.SPLITTER.equals(type)) {
            validateSplitterConfig(component.get(SPLITTER), SPLITTER, problems);
            JsonNode sections = component.get(FormFields.SECTIONS);
            if (sections == null || !sections.isArray()
                    || sections.size() != 2) {
                problems.add(problem(
                        "Splitter requires exactly two sections (panes)"));
            }
        } else if (ComponentTypes.MASTER_DETAIL.equals(type)) {
            JsonNode config = component.get(MASTER_DETAIL);
            if (config != null && !config.isNull()) {
                validateSplitterConfig(config, MASTER_DETAIL, problems);
                String layout = text(config, "layout");
                if (layout != null && !Set.of("splitter", "stacked")
                        .contains(layout)) {
                    problems.add(problem(
                            "masterDetail layout must be splitter or stacked"));
                }
                validateSearchFields(config, MASTER_DETAIL, problems);
                validateRowKeyField(config, MASTER_DETAIL, problems);
            }
            validatePageSize(component, problems);
        }
    }

    private static void validateGridData(JsonNode component,
                                         List<ValidationProblem> problems) {
        JsonNode query = component.get(FormFields.QUERY);
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        boolean hasQuery = query != null && query.isObject();
        boolean hasDatasource = datasource != null && datasource.isObject();
        if (!hasQuery && !hasDatasource) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "gridData requires a query {source, definitionKey?, "
                            + "filters[]} or a datasource"));
        }
        JsonNode config = component.get(GRID_DATA);
        if (config != null && !config.isNull()) {
            if (!config.isObject()) {
                problems.add(problem("gridData config must be an object"));
            } else {
                validateSearchFields(config, GRID_DATA, problems);
                validateRowKeyField(config, GRID_DATA, problems);
                JsonNode fill = config.get(FormFields.FILL);
                if (fill != null && !fill.isNull()) {
                    if (!fill.isObject()) {
                        problems.add(problem(
                                "gridData fill must be an object "
                                        + "{variable: rowField}"));
                    } else {
                        fill.properties().forEach(entry -> {
                            if (!VARIABLE.matcher(entry.getKey()).matches()
                                    || !entry.getValue().isString()
                                    || !FIELD_NAME.matcher(
                                            entry.getValue().asString())
                                            .matches()) {
                                problems.add(problem(
                                        "gridData fill entries must map a "
                                                + "variable to a row field"));
                            }
                        });
                    }
                }
                JsonNode showSearch = config.get("showSearch");
                if (showSearch != null && !showSearch.isNull()
                        && !showSearch.isBoolean()) {
                    problems.add(problem(
                            "gridData showSearch must be a boolean"));
                }
            }
        }
        String selectable = text(component, "selectable");
        if (selectable != null
                && !Set.of("none", "single", "multiple").contains(selectable)) {
            problems.add(problem(
                    "gridData selectable must be none, single or multiple"));
        }
        validatePageSize(component, problems);
    }

    private static void validatePropertyGrid(JsonNode component,
                                             List<ValidationProblem> problems) {
        JsonNode config = component.get(PROPERTY_GRID);
        JsonNode fields = config != null && config.isObject()
                ? config.get("fields") : null;
        if (fields == null || !fields.isArray() || fields.isEmpty()) {
            problems.add(problem(
                    "propertyGrid requires propertyGrid.fields "
                            + "(non-empty array)"));
            return;
        }
        if (fields.size() > MAX_FIELDS) {
            problems.add(problem(
                    "propertyGrid fields are limited to " + MAX_FIELDS));
        }
        JsonNode columns = config.get(FormFields.COLUMNS);
        if (columns != null && !columns.isNull()
                && (!columns.isIntegralNumber()
                        || (columns.asInt() != 1 && columns.asInt() != 2))) {
            problems.add(problem("propertyGrid columns must be 1 or 2"));
        }
        Set<String> names = new HashSet<>();
        for (int i = 0; i < fields.size(); i++) {
            JsonNode field = fields.get(i);
            String prefix = "propertyGrid.fields[" + i + "]";
            if (field == null || !field.isObject()) {
                problems.add(problem(prefix + " must be an object"));
                continue;
            }
            String name = text(field, FormFields.NAME);
            if (name == null || !VARIABLE.matcher(name).matches()) {
                problems.add(problem(
                        prefix + " name must be an identifier"));
            } else if (!names.add(name)) {
                problems.add(problem(
                        prefix + " duplicate property name: " + name));
            }
            String fieldType = text(field, FormFields.TYPE);
            if (fieldType != null && !PROPERTY_TYPES.contains(fieldType)) {
                problems.add(problem(prefix + " type must be one of "
                        + "text, number, select, switch, date, textarea, "
                        + "password"));
            }
            for (String flag : List.of(FormFields.REQUIRED, "readOnly",
                    "sensitive")) {
                JsonNode value = field.get(flag);
                if (value != null && !value.isNull() && !value.isBoolean()) {
                    problems.add(problem(
                            prefix + " " + flag + " must be a boolean"));
                }
            }
            JsonNode groups = field.get(FormFields.PERMISSION_GROUPS);
            if (groups != null && !groups.isNull()
                    && (!groups.isArray() || groups.size() > 50
                            || !allNonBlankStrings(groups))) {
                problems.add(ValidationProblem.of(
                        ProblemIds.INVALID_PERMISSION_GROUPS,
                        prefix + " permissionGroups must be an array of "
                                + "group names"));
            }
            JsonNode min = field.get(FormFields.MIN);
            JsonNode max = field.get(FormFields.MAX);
            if (min != null && !min.isNull() && !min.isNumber()
                    || max != null && !max.isNull() && !max.isNumber()) {
                problems.add(problem(prefix + " min/max must be numbers"));
            } else if (min != null && max != null && min.isNumber()
                    && max.isNumber() && min.asDouble() > max.asDouble()) {
                problems.add(problem(prefix + " min must not exceed max"));
            }
            if ("select".equals(fieldType)) {
                JsonNode options = field.get(FormFields.OPTIONS);
                if (options == null || !options.isArray()
                        || options.isEmpty()) {
                    problems.add(problem(prefix
                            + " select property requires options"));
                } else {
                    Set<String> values = new HashSet<>();
                    for (JsonNode option : options) {
                        String value = option != null && option.isObject()
                                ? text(option, FormFields.VALUE) : null;
                        if (value == null || value.isBlank()
                                || !values.add(value)) {
                            problems.add(problem(prefix
                                    + " options need unique non-blank "
                                    + "string values"));
                            break;
                        }
                    }
                }
            }
        }
    }

    private static void validateSplitterConfig(JsonNode config, String owner,
                                               List<ValidationProblem> problems) {
        if (config == null || config.isNull()) {
            return;
        }
        if (!config.isObject()) {
            problems.add(problem(owner + " config must be an object"));
            return;
        }
        String orientation = text(config, "orientation");
        if (orientation != null && !ORIENTATIONS.contains(orientation)) {
            problems.add(problem(owner
                    + " orientation must be horizontal or vertical"));
        }
        validatePercentPair(config.get("sizes"), owner + " sizes", problems);
        validatePercentPair(config.get("minSizes"), owner + " minSizes",
                problems);
        JsonNode collapsible = config.get("collapsible");
        if (collapsible != null && !collapsible.isNull()
                && (!collapsible.isArray() || collapsible.size() != 2
                        || !collapsible.get(0).isBoolean()
                        || !collapsible.get(1).isBoolean())) {
            problems.add(problem(owner
                    + " collapsible must be [boolean, boolean]"));
        }
        JsonNode height = config.get(FormFields.HEIGHT);
        if (height != null && !height.isNull()
                && (!height.isNumber() || height.asDouble() < 160
                        || height.asDouble() > 1200)) {
            problems.add(problem(owner
                    + " height must be a number between 160 and 1200"));
        }
    }

    private static void validatePercentPair(JsonNode pair, String label,
                                            List<ValidationProblem> problems) {
        if (pair == null || pair.isNull()) {
            return;
        }
        if (!pair.isArray() || pair.size() != 2
                || !pair.get(0).isNumber() || !pair.get(1).isNumber()
                || pair.get(0).asDouble() < 5 || pair.get(0).asDouble() > 95
                || pair.get(1).asDouble() < 5
                || pair.get(1).asDouble() > 95) {
            problems.add(problem(label
                    + " must be [percent, percent] each between 5 and 95"));
        }
    }

    private static void validateSearchFields(JsonNode config, String owner,
                                             List<ValidationProblem> problems) {
        JsonNode searchFields = config.get(FormFields.SEARCH_FIELDS);
        if (searchFields == null || searchFields.isNull()) {
            return;
        }
        if (!searchFields.isArray() || searchFields.size() > 20) {
            problems.add(problem(owner
                    + " searchFields must be an array of at most 20 fields"));
            return;
        }
        for (JsonNode field : searchFields) {
            if (!field.isString()
                    || !FIELD_NAME.matcher(field.asString()).matches()) {
                problems.add(problem(owner
                        + " searchFields entries must be field names"));
                return;
            }
        }
    }

    private static void validateRowKeyField(JsonNode config, String owner,
                                            List<ValidationProblem> problems) {
        String rowKeyField = text(config, "rowKeyField");
        JsonNode raw = config.get("rowKeyField");
        if (raw != null && !raw.isNull()
                && (rowKeyField == null
                        || !FIELD_NAME.matcher(rowKeyField).matches())) {
            problems.add(problem(owner
                    + " rowKeyField must be a field name"));
        }
    }

    private static void validatePageSize(JsonNode component,
                                         List<ValidationProblem> problems) {
        JsonNode pageSize = component.get("pageSize");
        if (pageSize != null && !pageSize.isNull()
                && (!pageSize.isIntegralNumber() || pageSize.asLong() < 1
                        || pageSize.asLong() > 200)) {
            problems.add(problem("pageSize must be an integer "
                    + "between 1 and 200"));
        }
    }

    // ---------- submission ----------

    /** True when permissionGroups allow the caller (system bypasses). */
    public static boolean groupsAllow(JsonNode component,
                                      Set<String> groups, boolean system) {
        if (system) {
            return true;
        }
        return groupsAllow(component.get(FormFields.PERMISSION_GROUPS),
                groups);
    }

    private static boolean groupsAllow(JsonNode permissionGroups,
                                       Set<String> groups) {
        if (permissionGroups == null || !permissionGroups.isArray()
                || permissionGroups.isEmpty()) {
            return true;
        }
        Set<String> caller = groups == null ? Set.of() : groups;
        for (JsonNode group : permissionGroups) {
            if (group != null && group.isString()
                    && caller.contains(group.asString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Cleans a gridData/propertyGrid submitted value. Returns the value
     * to store, or null after recording problems (or when empty and not
     * required — the caller owns required/empty handling).
     */
    public static JsonNode cleanSubmission(JsonNode component, String type,
                                           JsonNode value, String path,
                                           Set<String> groups,
                                           boolean system,
                                           List<ValidationProblem> problems) {
        if (!groupsAllow(component, groups, system)) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.COMPONENT_PERMISSION_DENIED, path,
                    "Variable " + path + " requires one of the permission "
                            + "groups declared on the component"));
            return null;
        }
        if (ComponentTypes.GRID_DATA.equals(type)) {
            return cleanGridData(component, value, path, problems);
        }
        return cleanPropertyGrid(component, value, path, groups, system,
                problems);
    }

    private static JsonNode cleanGridData(JsonNode component, JsonNode value,
                                          String path,
                                          List<ValidationProblem> problems) {
        String selectable = text(component, "selectable");
        if (selectable == null) {
            selectable = text(component.path("gridData"), "selectable");
        }
        boolean multiple = "multiple".equals(selectable);
        if (multiple) {
            if (!value.isArray()) {
                problems.add(invalidType(path,
                        "must be an array of selected row keys"));
                return null;
            }
            Set<String> seen = new HashSet<>();
            ArrayNode cleaned = MAPPER.createArrayNode();
            for (JsonNode entry : value) {
                if (!isScalarKey(entry)) {
                    problems.add(invalidType(path,
                            "selected row keys must be scalars"));
                    return null;
                }
                if (seen.add(entry.getNodeType() + ":" + entry.asString())) {
                    cleaned.add(entry.deepCopy());
                }
            }
            return cleaned;
        }
        if (!isScalarKey(value)) {
            problems.add(invalidType(path,
                    "must be a selected row key (scalar)"));
            return null;
        }
        return value.deepCopy();
    }

    private static boolean isScalarKey(JsonNode value) {
        return value != null && (value.isString() && !value.asString().isBlank()
                || value.isNumber() || value.isBoolean());
    }

    private static JsonNode cleanPropertyGrid(JsonNode component,
                                              JsonNode value, String path,
                                              Set<String> groups,
                                              boolean system,
                                              List<ValidationProblem> problems) {
        if (!value.isObject()) {
            problems.add(invalidType(path,
                    "must be an object of property values"));
            return null;
        }
        JsonNode fields = component.path(PROPERTY_GRID).get("fields");
        ObjectNode cleaned = MAPPER.createObjectNode();
        if (fields == null || !fields.isArray()) {
            return cleaned;
        }
        for (JsonNode field : fields) {
            String name = text(field, FormFields.NAME);
            if (name == null) {
                continue;
            }
            // A field the caller may not see is stripped, never stored.
            if (!system && !groupsAllow(
                    field.get(FormFields.PERMISSION_GROUPS), groups)) {
                continue;
            }
            JsonNode fieldValue = value.get(name);
            String fieldPath = path + "." + name;
            boolean required = field.path(FormFields.REQUIRED)
                    .asBoolean(false);
            if (fieldValue == null || fieldValue.isNull()
                    || fieldValue.isString()
                            && fieldValue.asString().isBlank()) {
                if (required) {
                    problems.add(ValidationProblem.ofVariable(
                            ProblemIds.REQUIRED, fieldPath,
                            "Variable " + fieldPath + " is required"));
                }
                continue;
            }
            JsonNode coerced = coerceProperty(field, fieldValue, fieldPath,
                    problems);
            if (coerced != null) {
                cleaned.set(name, coerced);
            }
        }
        return cleaned;
    }

    private static JsonNode coerceProperty(JsonNode field, JsonNode value,
                                           String path,
                                           List<ValidationProblem> problems) {
        String type = text(field, FormFields.TYPE);
        if (type == null) {
            type = "text";
        }
        switch (type) {
            case "number" -> {
                Double numeric = value.isNumber() ? value.asDouble()
                        : value.isString() ? parseNumber(value.asString())
                                : null;
                if (numeric == null) {
                    problems.add(invalidType(path, "must be a number"));
                    return null;
                }
                JsonNode min = field.get(FormFields.MIN);
                JsonNode max = field.get(FormFields.MAX);
                if (min != null && min.isNumber()
                        && numeric < min.asDouble()) {
                    problems.add(invalidType(path,
                            "must be at least " + trim(min.asDouble())));
                    return null;
                }
                if (max != null && max.isNumber()
                        && numeric > max.asDouble()) {
                    problems.add(invalidType(path,
                            "must be at most " + trim(max.asDouble())));
                    return null;
                }
                return MAPPER.getNodeFactory().numberNode(
                        java.math.BigDecimal.valueOf(numeric)
                                .stripTrailingZeros());
            }
            case "switch" -> {
                if (!value.isBoolean()) {
                    problems.add(invalidType(path, "must be a boolean"));
                    return null;
                }
                return value.deepCopy();
            }
            case "date" -> {
                if (!value.isString() || !value.asString()
                        .matches("\\d{4}-\\d{2}-\\d{2}")) {
                    problems.add(invalidType(path,
                            "must be a YYYY-MM-DD date"));
                    return null;
                }
                return value.deepCopy();
            }
            case "select" -> {
                JsonNode options = field.get(FormFields.OPTIONS);
                boolean allowed = value.isString() && options != null
                        && options.isArray()
                        && stream(options).anyMatch(option -> value.asString()
                                .equals(text(option, FormFields.VALUE)));
                if (!allowed) {
                    problems.add(invalidType(path,
                            "is not one of the configured options"));
                    return null;
                }
                return value.deepCopy();
            }
            default -> {
                if (!value.isString()) {
                    problems.add(invalidType(path, "must be a string"));
                    return null;
                }
                return value.deepCopy();
            }
        }
    }

    private static java.util.stream.Stream<JsonNode> stream(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items.stream();
    }

    private static Double parseNumber(String value) {
        try {
            return new java.math.BigDecimal(value.trim()).doubleValue();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String trim(double value) {
        return value == Math.rint(value)
                ? String.valueOf((long) value) : String.valueOf(value);
    }

    // ---------- audit masking ----------

    /**
     * propertyGrid variable -> sensitive field names, recursively over
     * containers (splitter sections included), for audit masking.
     */
    public static Map<String, Set<String>> sensitivePropertyFields(
            JsonNode components) {
        Map<String, Set<String>> result = new HashMap<>();
        collectSensitive(components, result);
        return result;
    }

    private static void collectSensitive(JsonNode components,
                                         Map<String, Set<String>> result) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            if (ComponentTypes.PROPERTY_GRID.equals(
                    text(component, FormFields.TYPE))) {
                String variable = text(component, FormFields.VARIABLE);
                JsonNode fields = component.path(PROPERTY_GRID)
                        .get("fields");
                if (variable != null && fields != null && fields.isArray()) {
                    Set<String> sensitive = new HashSet<>();
                    for (JsonNode field : fields) {
                        if (field.path("sensitive").asBoolean(false)
                                || "password".equals(
                                        text(field, FormFields.TYPE))) {
                            String name = text(field, FormFields.NAME);
                            if (name != null) {
                                sensitive.add(name);
                            }
                        }
                    }
                    if (!sensitive.isEmpty()) {
                        result.put(variable, sensitive);
                    }
                }
            }
            collectSensitive(component.get(FormFields.COMPONENTS), result);
            collectSensitive(component.get(FormFields.DETAIL_COMPONENTS),
                    result);
            for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                    FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        if (group != null) {
                            collectSensitive(
                                    group.get(FormFields.COMPONENTS), result);
                        }
                    }
                }
            }
        }
    }

    /** Masks sensitive property values in a stored variables copy. */
    public static void maskSensitiveProperties(JsonNode components,
                                               ObjectNode variables,
                                               String mask) {
        sensitivePropertyFields(components).forEach((variable, fields) -> {
            JsonNode value = variables.get(variable);
            if (value != null && value.isObject()) {
                ObjectNode object = (ObjectNode) value;
                fields.forEach(name -> {
                    JsonNode fieldValue = object.get(name);
                    if (fieldValue != null && !fieldValue.isNull()
                            && !(fieldValue.isString()
                                    && fieldValue.asString().isEmpty())) {
                        object.put(name, mask);
                    }
                });
            }
        });
    }

    private static boolean allNonBlankStrings(JsonNode array) {
        for (JsonNode entry : array) {
            if (!entry.isString() || entry.asString().isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static ValidationProblem problem(String message) {
        return ValidationProblem.of(ProblemIds.INVALID_COMPONENT, message);
    }

    private static ValidationProblem invalidType(String path, String detail) {
        return ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                "Variable " + path + " " + detail);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
