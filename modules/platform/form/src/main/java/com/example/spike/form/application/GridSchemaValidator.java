package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.dataobject.api.GridDataQuery;
import tools.jackson.databind.JsonNode;

/**
 * Q2 S1: schema validation for grid batch/master-detail before any
 * write. Errors block the save (400 GRID_VALIDATION), warnings do
 * not (returned alongside a 200). Messages are Vietnamese for
 * direct display; {@code code} is the stable machine key
 * (required|type|enum|range|pattern|unknown-field).
 */
final class GridSchemaValidator {

    record Issue(int rowIndex, Object rowId, String field, String severity,
                 String code, String message, String scope) {
        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("rowIndex", rowIndex);
            if (rowId != null) {
                map.put("rowId", rowId);
            }
            map.put("field", field);
            map.put("severity", severity);
            map.put("code", code);
            map.put("message", message);
            if (scope != null) {
                map.put("scope", scope);
            }
            return map;
        }
    }

    private final List<Issue> errors = new ArrayList<>();
    private final List<Issue> warnings = new ArrayList<>();

    List<Map<String, Object>> errorMaps() {
        return errors.stream().map(Issue::toMap).toList();
    }

    List<Map<String, Object>> warningMaps() {
        return warnings.stream().map(Issue::toMap).toList();
    }

    boolean hasErrors() {
        return !errors.isEmpty();
    }

    boolean hasWarnings() {
        return !warnings.isEmpty();
    }

    /**
     * Validate one merged row. {@code changedFields} are the fields
     * the client edited (unknown/computed/masked among them are
     * errors); unknown fields already stored are warnings.
     */
    void validateRow(GridDataQuery.Schema schema, int rowIndex, Object rowId,
                     JsonNode data, Set<String> changedFields, String scope) {
        if (schema == null || schema.fields().isEmpty()
                || data == null || !data.isObject()) {
            return;
        }
        Map<String, GridDataQuery.Field> byName = new LinkedHashMap<>();
        schema.fields().forEach(f -> byName.put(f.field(), f));
        for (String changed : changedFields) {
            GridDataQuery.Field field = byName.get(changed);
            if (field == null) {
                if (!Set.of("id", "version", "externalId", "businessKey",
                        "definitionKey").contains(changed)) {
                    errors.add(new Issue(rowIndex, rowId, changed, "error",
                            "unknown-field",
                            "Trường " + changed + " không có trong định nghĩa",
                            scope));
                }
            } else if (field.computed()) {
                errors.add(new Issue(rowIndex, rowId, changed, "error",
                        "type",
                        "Trường " + label(field)
                                + " là trường tính toán, không sửa trực tiếp được",
                        scope));
            } else if (field.masked() && !isEchoMask(data.get(changed))) {
                // QA Q2 vong 4: echo "***" la giu nguyen gia tri dang
                // luu (preserve o instance service), gia tri khac ke
                // ca null/0 la blind-write bi chan.
                errors.add(new Issue(rowIndex, rowId, changed, "error",
                        "type",
                        "Trường " + label(field)
                                + " bị ẩn theo quyền, không sửa được",
                        scope));
            }
        }
        data.properties().forEach(entry -> {
            if (!byName.containsKey(entry.getKey())
                    && !changedFields.contains(entry.getKey())
                    && !Set.of("id", "version", "externalId", "businessKey",
                            "definitionKey").contains(entry.getKey())) {
                warnings.add(new Issue(rowIndex, rowId, entry.getKey(),
                        "warning", "unknown-field",
                        "Trường " + entry.getKey()
                                + " không có trong định nghĩa hiện tại",
                        scope));
            }
        });
        for (GridDataQuery.Field field : schema.fields()) {
            JsonNode value = data.get(field.field());
            if (field.masked() && isEchoMask(value)) {
                // Echo "***": khong validate kieu/enum/range tren
                // gia tri mask, ban luu duoc preserve khi ghi.
                continue;
            }
            boolean missing = value == null || value.isNull()
                    || value.isString() && value.asString().isBlank();
            if (missing) {
                if (field.required() && !field.computed()) {
                    errors.add(new Issue(rowIndex, rowId, field.field(),
                            "error", "required",
                            "Trường " + label(field) + " là bắt buộc", scope));
                }
                continue;
            }
            validateType(field, value, rowIndex, rowId, scope);
            if (field.enumValues() != null && !field.enumValues().isEmpty()
                    && !field.enumValues().contains(value.asString())) {
                errors.add(new Issue(rowIndex, rowId, field.field(), "error",
                        "enum",
                        "Trường " + label(field) + " phải là một trong: "
                                + String.join(", ", field.enumValues()),
                        scope));
            }
            if (field.pattern() != null && !field.pattern().isBlank()
                    && value.isString()
                    && !Pattern.matches(field.pattern(), value.asString())) {
                errors.add(new Issue(rowIndex, rowId, field.field(), "error",
                        "pattern",
                        "Trường " + label(field)
                                + " không đúng định dạng yêu cầu", scope));
            }
            validateRange(field, value, rowIndex, rowId, scope);
        }
    }

    private boolean isEchoMask(JsonNode value) {
        return value != null && value.isString()
                && "***".equals(value.asString());
    }

    private String label(GridDataQuery.Field field) {
        return field.label() == null || field.label().isBlank()
                ? field.field() : field.label();
    }

    private void validateType(GridDataQuery.Field field, JsonNode value,
                              int rowIndex, Object rowId, String scope) {
        String type = field.type() == null ? "" : field.type();
        boolean ok = switch (type) {
            case "string", "date" -> value.isString();
            case "integer", "long" -> value.isIntegralNumber()
                    || value.isString() && value.asString()
                            .matches("-?\\d+");
            case "double", "decimal", "float" -> value.isNumber()
                    || value.isString() && isNumeric(value.asString());
            case "boolean" -> value.isBoolean()
                    || value.isString() && ("true".equals(value.asString())
                            || "false".equals(value.asString()));
            default -> true;
        };
        if (!ok) {
            errors.add(new Issue(rowIndex, rowId, field.field(), "error",
                    "type",
                    "Trường " + label(field) + " phải có kiểu " + type,
                    scope));
        }
    }

    private boolean isNumeric(String text) {
        try {
            new BigDecimal(text.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void validateRange(GridDataQuery.Field field, JsonNode value,
                               int rowIndex, Object rowId, String scope) {
        if (field.min() == null && field.max() == null) {
            return;
        }
        BigDecimal numeric = value.isNumber() ? value.decimalValue()
                : value.isString() && isNumeric(value.asString())
                        ? new BigDecimal(value.asString().trim()) : null;
        if (field.min() != null && below(numeric, value, field.min())) {
            errors.add(new Issue(rowIndex, rowId, field.field(), "error",
                    "range",
                    "Trường " + label(field) + " phải lớn hơn hoặc bằng "
                            + field.min(), scope));
        }
        if (field.max() != null && above(numeric, value, field.max())) {
            errors.add(new Issue(rowIndex, rowId, field.field(), "error",
                    "range",
                    "Trường " + label(field) + " phải nhỏ hơn hoặc bằng "
                            + field.max(), scope));
        }
    }

    private boolean below(BigDecimal numeric, JsonNode value, String bound) {
        try {
            BigDecimal boundValue = new BigDecimal(bound.trim());
            return numeric != null && numeric.compareTo(boundValue) < 0;
        } catch (NumberFormatException e) {
            return value.isString() && value.asString().compareTo(bound) < 0;
        }
    }

    private boolean above(BigDecimal numeric, JsonNode value, String bound) {
        try {
            BigDecimal boundValue = new BigDecimal(bound.trim());
            return numeric != null && numeric.compareTo(boundValue) > 0;
        } catch (NumberFormatException e) {
            return value.isString() && value.asString().compareTo(bound) > 0;
        }
    }
}
