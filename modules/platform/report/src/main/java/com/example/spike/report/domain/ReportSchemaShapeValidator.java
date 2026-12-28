package com.example.spike.report.domain;

import com.example.spike.report.api.ReportValidationError;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Runtime shape validation of a report definition against the
 * canonical JSON Schema ({@code contracts/report/
 * report-definition.schema.json}), S13c.
 *
 * <p>Adopt-vs-build (2026-12-28): {@code networknt/
 * json-schema-validator} 3.x (Apache-2.0, Jackson 3 line, actively
 * maintained, draft 2020-12) is the right library and remains the
 * planned runtime validator. It is not wired yet because adding
 * the dependency requires editing the generated-pom contract
 * ({@code tools/arch/import-artifact.tsv} + root
 * dependencyManagement + regenerate {@code modules/platform/report/
 * pom.xml}), which is outside this change's file ownership; see
 * {@code docs/report-designer/ADR-mixed-engine-s12.md} sibling
 * note in the S13 report. Until that wiring lands, this checker
 * validates the exact keyword subset the canonical schema uses —
 * and fails closed on any schema keyword outside that subset, so
 * a schema extension can never silently pass unvalidated. The
 * contract test pins the subset against the schema file and
 * seeded drift, so replacing this class with networknt later is a
 * wiring change, not a semantics change.
 *
 * <p>Input is plain maps/lists/scalars for both definition and
 * schema (callers parse JSON at their boundary, as with
 * {@link ReportDefinitionValidator}). Errors use the same
 * {@link ReportValidationError} format with code
 * {@code REPORT_SCHEMA_SHAPE} and a JSON path into the definition.
 * Shape errors are reported before semantic validation; this class
 * knows nothing about references, taint or geometry.
 *
 * <p>S13 wiring (2026-12-28): {@link ReportDefinitionValidator}
 * runs {@link #validate(Map)} first on every save/render/export/
 * import path. The canonical schema ships as the classpath
 * resource {@code report/report-definition.schema.json}, a byte
 * copy of {@code contracts/report/report-definition.schema.json}
 * pinned equal by the S13 contract test, so the deployed jar
 * validates against the same contract the FE types mirror.
 */
public final class ReportSchemaShapeValidator {

    public static final String CODE = "REPORT_SCHEMA_SHAPE";

    /** Keywords this checker implements. Annotation keywords
     *  ({@code title}, {@code description}, {@code default},
     *  {@code $id}, {@code $schema}) carry no validation semantics
     *  and are accepted; anything else in a schema node is a
     *  fail-closed error at that path. */
    public static final Set<String> SUPPORTED_KEYWORDS = Set.of(
            "$defs", "$id", "$schema", "$ref", "additionalProperties",
            "anyOf", "const", "default", "description", "enum",
            "items", "maxItems", "maxLength", "maximum", "minItems",
            "minLength", "minimum", "pattern", "properties",
            "required", "title", "type", "uniqueItems");

    private static final int MAX_ERRORS = 100;
    private static final int MAX_DEPTH = 64;

    private ReportSchemaShapeValidator() {
    }

    private static volatile Map<String, Object> canonical;

    /** Canonical schema from the classpath resource, parsed
     *  once. Fail-closed: a missing/corrupt resource is a shape
     *  error on every definition, never a skipped check. */
    public static Map<String, Object> canonicalSchema() {
        Map<String, Object> schema = canonical;
        if (schema == null) {
            synchronized (ReportSchemaShapeValidator.class) {
                schema = canonical;
                if (schema == null) {
                    schema = loadCanonicalSchema();
                    canonical = schema;
                }
            }
        }
        return schema;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadCanonicalSchema() {
        try (java.io.InputStream in =
                ReportSchemaShapeValidator.class
                        .getResourceAsStream(
                                "/report/report-definition"
                                        + ".schema.json")) {
            if (in == null) {
                return Map.of();
            }
            return new tools.jackson.databind.ObjectMapper()
                    .readValue(in, Map.class);
        } catch (java.io.IOException | RuntimeException e) {
            return Map.of();
        }
    }

    /** Shape-validate against the canonical schema. */
    public static List<ReportValidationError> validate(
            Map<String, Object> definition) {
        return validate(definition, canonicalSchema());
    }

    public static List<ReportValidationError> validate(
            Map<String, Object> definition,
            Map<String, Object> schema) {
        List<ReportValidationError> errors = new ArrayList<>();
        if (definition == null) {
            errors.add(error("$", "Định nghĩa báo cáo trống"));
            return errors;
        }
        if (schema == null || schema.isEmpty()) {
            errors.add(error("$",
                    "Thiếu schema báo cáo để kiểm tra hình dạng"));
            return errors;
        }
        check(definition, schema, schema, "$", 0, errors);
        return errors;
    }

    private static void check(Object value,
                              Map<String, Object> node,
                              Map<String, Object> root,
                              String path, int depth,
                              List<ReportValidationError> errors) {
        if (errors.size() >= MAX_ERRORS) {
            return;
        }
        if (depth > MAX_DEPTH) {
            errors.add(error(path, "Định nghĩa lồng quá sâu"));
            return;
        }
        for (String keyword : node.keySet()) {
            if (!SUPPORTED_KEYWORDS.contains(keyword)) {
                errors.add(error(path,
                        "Schema dùng từ khoá chưa được hỗ trợ: "
                                + keyword));
                return;
            }
        }
        Object ref = node.get("$ref");
        if (ref != null) {
            Map<String, Object> target = resolveRef(
                    String.valueOf(ref), root);
            if (target == null) {
                errors.add(error(path,
                        "Schema tham chiếu không tồn tại: " + ref));
                return;
            }
            check(value, target, root, path, depth + 1, errors);
            return;
        }
        Object anyOf = node.get("anyOf");
        if (anyOf instanceof List<?> options) {
            for (Object option : options) {
                List<ReportValidationError> probe = new ArrayList<>();
                check(value, map(option), root, path, depth + 1,
                        probe);
                if (probe.isEmpty()) {
                    return;
                }
            }
            errors.add(error(path,
                    "Giá trị không khớp bất kỳ dạng cho phép nào"));
            return;
        }
        if (node.containsKey("const")
                && !valuesEqual(value, node.get("const"))) {
            errors.add(error(path, "Giá trị phải là "
                    + node.get("const")));
            return;
        }
        if (node.get("enum") instanceof List<?> allowed
                && allowed.stream().noneMatch(
                        candidate -> valuesEqual(value, candidate))) {
            errors.add(error(path,
                    "Giá trị không thuộc danh sách cho phép "
                            + allowed));
            return;
        }
        Object type = node.get("type");
        if (type instanceof String expected
                && !typeMatches(value, expected)) {
            errors.add(error(path, "Kiểu dữ liệu phải là "
                    + expected));
            return;
        }
        if (type instanceof List<?> expectedTypes
                && expectedTypes.stream().noneMatch(
                        expected -> typeMatches(value,
                                String.valueOf(expected)))) {
            errors.add(error(path, "Kiểu dữ liệu phải thuộc "
                    + expectedTypes));
            return;
        }
        if (value instanceof String text) {
            checkString(text, node, path, errors);
        }
        if (value instanceof Number number) {
            checkNumber(number, node, path, errors);
        }
        if (value instanceof List<?> items) {
            checkArray(items, node, root, path, depth, errors);
        }
        if (value instanceof Map<?, ?> object) {
            checkObject(object, node, root, path, depth, errors);
        }
    }

    private static void checkString(String text,
                                    Map<String, Object> node,
                                    String path,
                                    List<ReportValidationError> errors) {
        if (node.get("minLength") instanceof Number min
                && text.length() < min.intValue()) {
            errors.add(error(path, "Chuỗi ngắn hơn "
                    + min.intValue() + " ký tự"));
        }
        if (node.get("maxLength") instanceof Number max
                && text.length() > max.intValue()) {
            errors.add(error(path, "Chuỗi dài hơn "
                    + max.intValue() + " ký tự"));
        }
        if (node.get("pattern") instanceof String pattern
                && !Pattern.compile(pattern).matcher(text).find()) {
            errors.add(error(path,
                    "Chuỗi không đúng định dạng cho phép"));
        }
    }

    private static void checkNumber(Number number,
                                    Map<String, Object> node,
                                    String path,
                                    List<ReportValidationError> errors) {
        double value = number.doubleValue();
        if (!Double.isFinite(value)) {
            errors.add(error(path, "Số không hữu hạn"));
            return;
        }
        if (node.get("minimum") instanceof Number min
                && value < min.doubleValue()) {
            errors.add(error(path, "Số nhỏ hơn " + min));
        }
        if (node.get("maximum") instanceof Number max
                && value > max.doubleValue()) {
            errors.add(error(path, "Số lớn hơn " + max));
        }
    }

    private static void checkArray(List<?> items,
                                   Map<String, Object> node,
                                   Map<String, Object> root,
                                   String path, int depth,
                                   List<ReportValidationError> errors) {
        if (node.get("minItems") instanceof Number min
                && items.size() < min.intValue()) {
            errors.add(error(path, "Danh sách cần ít nhất "
                    + min.intValue() + " phần tử"));
        }
        if (node.get("maxItems") instanceof Number max
                && items.size() > max.intValue()) {
            errors.add(error(path, "Danh sách tối đa "
                    + max.intValue() + " phần tử"));
        }
        if (Boolean.TRUE.equals(node.get("uniqueItems"))
                && new HashSet<>(items).size() != items.size()) {
            errors.add(error(path,
                    "Danh sách không được trùng phần tử"));
        }
        Map<String, Object> itemSchema = map(node.get("items"));
        if (!itemSchema.isEmpty()) {
            for (int i = 0; i < items.size(); i++) {
                check(items.get(i), itemSchema, root,
                        path + "[" + i + "]", depth + 1, errors);
            }
        }
    }

    private static void checkObject(Map<?, ?> object,
                                    Map<String, Object> node,
                                    Map<String, Object> root,
                                    String path, int depth,
                                    List<ReportValidationError> errors) {
        Map<String, Object> properties = map(node.get("properties"));
        if (node.get("required") instanceof List<?> required) {
            for (Object key : required) {
                if (!object.containsKey(String.valueOf(key))) {
                    errors.add(error(path + "." + key,
                            "Thiếu trường bắt buộc " + key));
                }
            }
        }
        boolean closed = Boolean.FALSE.equals(
                node.get("additionalProperties"));
        for (Map.Entry<?, ?> entry : object.entrySet()) {
            String key = String.valueOf(entry.getKey());
            Map<String, Object> propertySchema =
                    map(properties.get(key));
            if (propertySchema.isEmpty()
                    && !properties.containsKey(key)) {
                if (closed) {
                    // Message never echoes the authored key
                    // (diagnostics-do-not-echo rule); the path
                    // carries it, as semantic unknown-key
                    // errors do.
                    errors.add(error(path + "." + key,
                            "Trường không thuộc schema"));
                }
                continue;
            }
            // An empty schema ({}) accepts anything (expression
            // value / parameter defaultValue in the canonical
            // schema); check() on it is a no-op by construction.
            check(entry.getValue(), propertySchema, root,
                    path + "." + key, depth + 1, errors);
        }
    }

    private static Map<String, Object> resolveRef(
            String ref, Map<String, Object> root) {
        String prefix = "#/$defs/";
        if (!ref.startsWith(prefix)) {
            return null;
        }
        Map<String, Object> defs = map(root.get("$defs"));
        Map<String, Object> target =
                map(defs.get(ref.substring(prefix.length())));
        return target.isEmpty() ? null : target;
    }

    private static boolean typeMatches(Object value, String type) {
        return switch (type) {
            case "object" -> value instanceof Map;
            case "array" -> value instanceof List;
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "null" -> value == null;
            case "number" -> value instanceof Number number
                    && Double.isFinite(number.doubleValue());
            case "integer" -> value instanceof Number number
                    && Double.isFinite(number.doubleValue())
                    && number.doubleValue()
                            == Math.rint(number.doubleValue());
            default -> false;
        };
    }

    private static boolean valuesEqual(Object left, Object right) {
        if (left instanceof Number a && right instanceof Number b) {
            return a.doubleValue() == b.doubleValue();
        }
        return left == null ? right == null : left.equals(right);
    }

    private static ReportValidationError error(String path,
                                               String message) {
        return new ReportValidationError(CODE, path, message);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map
                ? (Map<String, Object>) value : Map.of();
    }
}
