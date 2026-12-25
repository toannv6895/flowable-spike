package com.example.spike.form.api;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.expression.api.GridCellDef;
import com.example.spike.expression.api.GridColumnDef;
import com.example.spike.expression.api.GridFormulaDef;
import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.expression.api.GridRowDef;
import com.example.spike.expression.api.GridValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Cầu JSON definition/row ↔ grid formula engine. Khai qua field
 * element hiện có: {@code columns[].computed} (chuỗi hoặc
 * {source,scope,currency,scale}), {@code rowDefs}/{@code columnDefs}/
 * {@code cellDefs}/{@code params}/{@code ledger} trên component
 * datatable — không builder riêng, không element mới.
 *
 * <p>Giá trị lỗi typed ra JSON dạng chuỗi mã lỗi ({@code #DIV/0!});
 * Money ra số amount kèm {@code <code>__currency}. Decimal luôn
 * BigDecimal, không qua double.</p>
 */
public final class GridFormulaJson {

    private GridFormulaJson() {
    }

    public static boolean hasComputed(JsonNode component) {
        return columns(component).stream()
                .anyMatch(GridColumnDef::isComputed);
    }

    public static boolean hasReport(JsonNode component) {
        return component != null && component.has("rowDefs")
                && component.get("rowDefs").isArray()
                && !component.get("rowDefs").isEmpty();
    }

    public static boolean hasLedger(JsonNode component) {
        return component != null && component.has("ledger")
                && component.get("ledger").isObject();
    }

    /** Cột từ component.columns, hoặc trực tiếp mảng columns. */
    public static List<GridColumnDef> columns(JsonNode node) {
        JsonNode array = node == null ? null
                : node.isArray() ? node : node.get("columns");
        return parseColumns(array);
    }

    public static List<GridColumnDef> columnDefs(JsonNode component) {
        JsonNode array = component == null ? null
                : component.get("columnDefs");
        if (array != null && array.isArray() && !array.isEmpty()) {
            return parseColumns(array);
        }
        return columns(component);
    }

    private static List<GridColumnDef> parseColumns(JsonNode array) {
        List<GridColumnDef> out = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return out;
        }
        for (JsonNode column : array) {
            if (column == null || !column.isObject()) {
                continue;
            }
            String code = firstText(column, "code", "name", "field");
            if (code == null || code.isBlank()) {
                continue;
            }
            GridFormulaDef formula = formula(code, column.get("computed"),
                    column.get("formula"));
            GridColumnDef.Kind kind = kind(text(column, "kind"), formula);
            out.add(new GridColumnDef(code.trim(), kind,
                    firstText(column, "field", "name", "code"), formula,
                    text(column, "measure"), text(column, "dateScope"),
                    intOf(column, "periodOffset", 0),
                    text(column, "orderBy"), text(column, "format"),
                    intOf(column, "sign", 1)));
        }
        return out;
    }

    private static GridColumnDef.Kind kind(String raw,
                                           GridFormulaDef formula) {
        if (raw != null) {
            try {
                return GridColumnDef.Kind.valueOf(raw.trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                // rơi xuống suy từ formula
            }
        }
        if (formula == null) {
            return GridColumnDef.Kind.DATA;
        }
        return switch (formula.scope()) {
            case AGGREGATE -> GridColumnDef.Kind.AGGREGATE;
            case WINDOW -> GridColumnDef.Kind.WINDOW;
            default -> GridColumnDef.Kind.FORMULA;
        };
    }

    private static GridFormulaDef formula(String code, JsonNode computed,
                                          JsonNode formulaNode) {
        JsonNode node = computed != null && !computed.isNull()
                ? computed : formulaNode;
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isString()) {
            String source = node.asString();
            return source.isBlank() ? null
                    : GridFormulaDef.of(code, inferScope(source), source);
        }
        if (!node.isObject()) {
            return null;
        }
        String source = text(node, "source");
        if (source == null || source.isBlank()) {
            return null;
        }
        GridFormulaDef.Scope scope = scope(text(node, "scope"), source);
        Integer scale = node.has("scale") && node.get("scale").isNumber()
                ? node.get("scale").asInt() : null;
        return new GridFormulaDef(code, scope, source,
                intOf(node, "semanticsVersion", 1),
                text(node, "resultType"),
                text(node, "nullPolicy") == null ? "propagate"
                        : text(node, "nullPolicy"),
                text(node, "divZeroPolicy") == null ? "error"
                        : text(node, "divZeroPolicy"),
                text(node, "currency"), scale);
    }

    private static GridFormulaDef.Scope scope(String raw, String source) {
        if (raw != null) {
            try {
                return GridFormulaDef.Scope.valueOf(
                        raw.trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                // suy từ source
            }
        }
        return inferScope(source);
    }

    /** Suy scope khi khai chuỗi ngắn: aggregate/window/row. */
    static GridFormulaDef.Scope inferScope(String source) {
        String upper = source.toUpperCase();
        if (upper.matches(".*\\b(SUM|COUNT|AVG|MIN|MAX)\\s*\\(\\s*\\[[^@].*")) {
            return GridFormulaDef.Scope.AGGREGATE;
        }
        return GridFormulaDef.Scope.ROW;
    }

    public static List<GridRowDef> rowDefs(JsonNode component) {
        List<GridRowDef> out = new ArrayList<>();
        JsonNode array = component == null ? null
                : component.get("rowDefs");
        if (array == null || !array.isArray()) {
            return out;
        }
        for (JsonNode row : array) {
            if (row == null || !row.isObject()) {
                continue;
            }
            String code = firstText(row, "code", "name");
            if (code == null || code.isBlank()) {
                continue;
            }
            GridRowDef.Kind kind;
            try {
                kind = GridRowDef.Kind.valueOf(
                        text(row, "kind") == null ? "SOURCE"
                                : text(row, "kind").trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                kind = GridRowDef.Kind.SOURCE;
            }
            GridRowDef.Selector selector = null;
            JsonNode selectorNode = row.get("selector");
            if (selectorNode != null && selectorNode.isObject()) {
                List<String> accounts = new ArrayList<>();
                JsonNode accountsNode = selectorNode.get("accounts");
                if (accountsNode != null && accountsNode.isArray()) {
                    accountsNode.forEach(a -> {
                        if (a.isString() || a.isNumber()) {
                            accounts.add(a.asString());
                        }
                    });
                } else if (text(selectorNode, "account") != null) {
                    accounts.add(text(selectorNode, "account"));
                }
                Map<String, String> dimension = new LinkedHashMap<>();
                JsonNode dimNode = selectorNode.get("dimensionFilter");
                if (dimNode != null && dimNode.isObject()) {
                    dimNode.properties().forEach(entry -> dimension.put(
                            entry.getKey(), entry.getValue().asString()));
                }
                selector = new GridRowDef.Selector(
                        text(selectorNode, "source") == null
                                ? "ledgerBalance"
                                : text(selectorNode, "source"),
                        accounts, dimension,
                        intOf(selectorNode, "sign", 1),
                        text(selectorNode, "measure"));
            }
            GridFormulaDef formula = formula(code.trim(),
                    row.get("computed"), row.get("formula"));
            if (formula == null && text(row, "source") != null
                    && kind != GridRowDef.Kind.SOURCE) {
                formula = GridFormulaDef.of(code.trim(),
                        kind == GridRowDef.Kind.CONTROL
                                ? GridFormulaDef.Scope.CONTROL
                                : GridFormulaDef.Scope.COLUMN,
                        text(row, "source"));
            }
            out.add(new GridRowDef(code.trim(), text(row, "parentCode"),
                    kind, selector, formula,
                    labelText(row.get("label"))));
        }
        return out;
    }

    public static List<GridCellDef> cellDefs(JsonNode component) {
        List<GridCellDef> out = new ArrayList<>();
        JsonNode array = component == null ? null
                : component.get("cellDefs");
        if (array == null || !array.isArray()) {
            return out;
        }
        for (JsonNode cell : array) {
            if (cell == null || !cell.isObject()) {
                continue;
            }
            String rowCode = text(cell, "rowCode");
            String colCode = text(cell, "columnCode");
            if (rowCode == null || colCode == null) {
                continue;
            }
            GridValue value = cell.has("value")
                    ? scalarValue(cell.get("value")) : null;
            out.add(new GridCellDef(rowCode, colCode,
                    formula(rowCode + "/" + colCode, cell.get("computed"),
                            cell.get("formula")),
                    value));
        }
        return out;
    }

    /** Params đóng băng trên component + override từ request. */
    public static Map<String, GridValue> params(JsonNode component,
                                                Map<String, String> request) {
        Map<String, GridValue> out = new LinkedHashMap<>();
        JsonNode node = component == null ? null : component.get("params");
        if (node != null && node.isObject()) {
            node.properties().forEach(entry -> out.put(entry.getKey(),
                    scalarValue(entry.getValue())));
        }
        if (request != null) {
            for (String key : List.of("periodStart", "periodEnd",
                    "businessDate", "openingBalance", "accountCode")) {
                String value = request.get(key);
                if (value == null) {
                    value = request.get("p_" + key);
                }
                if (value != null && !value.isBlank()) {
                    out.put(key, key.equals("openingBalance")
                            ? numberOrText(value)
                            : new GridValue.Str(value.trim()));
                }
            }
        }
        return out;
    }

    private static GridValue numberOrText(String value) {
        try {
            return new GridValue.Num(new BigDecimal(value.trim()));
        } catch (NumberFormatException e) {
            return new GridValue.Str(value.trim());
        }
    }

    public static GridValue scalarValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return GridValue.NULL;
        }
        if (node.isNumber()) {
            return new GridValue.Num(node.decimalValue());
        }
        if (node.isBoolean()) {
            return new GridValue.Bool(node.asBoolean());
        }
        return new GridValue.Str(node.asString());
    }

    /** Vấn đề định nghĩa grid trên một component; rỗng = sạch. */
    public static List<String> validateComponent(
            GridFormulaEngine engine, JsonNode component) {
        List<String> problems = new ArrayList<>();
        List<GridColumnDef> columns = columns(component);
        if (columns.stream().anyMatch(GridColumnDef::isComputed)) {
            problems.addAll(engine.validateComputedColumns(columns));
        }
        if (hasReport(component)) {
            problems.addAll(engine.validateReport(rowDefs(component),
                    columnDefs(component), cellDefs(component)));
        }
        return problems;
    }

    // ---------- row conversion ----------

    public static List<Map<String, Object>> toMaps(List<JsonNode> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode row : rows) {
            out.add(toMap(row));
        }
        return out;
    }

    public static Map<String, Object> toMap(JsonNode row) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (row != null && row.isObject()) {
            row.properties().forEach(entry -> out.put(entry.getKey(),
                    toObject(entry.getValue())));
        }
        return out;
    }

    private static Object toObject(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isObject()) {
            return toMap(node);
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            node.forEach(item -> list.add(toObject(item)));
            return list;
        }
        return node.asString();
    }

    public static List<JsonNode> toRows(List<Map<String, Object>> rows,
                                        ObjectMapper mapper) {
        List<JsonNode> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(toRow(row, mapper));
        }
        return out;
    }

    public static ObjectNode toRow(Map<String, Object> row,
                                   ObjectMapper mapper) {
        ObjectNode out = mapper.createObjectNode();
        row.forEach((key, value) -> {
            out.set(key, toNode(value, mapper));
            if (value instanceof GridValue.Money money) {
                out.put(key + "__currency", money.currency());
            }
        });
        return out;
    }

    public static JsonNode toNode(Object value, ObjectMapper mapper) {
        return switch (value) {
            case null -> mapper.nullNode();
            case GridValue.Num num -> mapper.getNodeFactory()
                    .numberNode(num.value());
            case GridValue.Money money -> mapper.getNodeFactory()
                    .numberNode(money.amount());
            case GridValue.Str str -> mapper.getNodeFactory()
                    .textNode(str.value());
            case GridValue.Bool bool -> mapper.getNodeFactory()
                    .booleanNode(bool.value());
            case GridValue.Null ignored -> mapper.nullNode();
            case GridValue.Err err -> mapper.getNodeFactory()
                    .textNode(err.code());
            case BigDecimal decimal -> mapper.getNodeFactory()
                    .numberNode(decimal);
            case String str -> mapper.getNodeFactory().textNode(str);
            case Boolean bool -> mapper.getNodeFactory().booleanNode(bool);
            case Number number -> mapper.getNodeFactory()
                    .numberNode(new BigDecimal(number.toString()));
            default -> mapper.valueToTree(value);
        };
    }

    public static ArrayNode summaryNode(Map<String, GridValue> summary,
                                        ObjectMapper mapper) {
        ArrayNode out = mapper.createArrayNode();
        summary.forEach((code, value) -> {
            ObjectNode entry = mapper.createObjectNode();
            entry.put("code", code);
            entry.set("value", toNode(value, mapper));
            if (value instanceof GridValue.Money money) {
                entry.put("currency", money.currency());
            }
            out.add(entry);
        });
        return out;
    }

    private static String labelText(JsonNode label) {
        if (label == null || label.isNull()) {
            return null;
        }
        if (label.isString()) {
            return label.asString();
        }
        if (label.isObject()) {
            String vi = text(label, "vi");
            return vi != null ? vi : text(label, "en");
        }
        return null;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && (value.isString() || value.isNumber())
                ? value.asString() : null;
    }

    private static int intOf(JsonNode node, String field, int fallback) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isNumber() ? value.asInt() : fallback;
    }
}
