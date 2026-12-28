package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportSchemaShapeValidator;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S15 patch-request (Dev B): twelve text/date/number helper
 * functions join the validator allowlist with arity + static
 * result types, and the canonical schema enum.
 */
class ReportFunctionCatalogS15PatchTest {

    private static final List<String> NEW_FUNCTIONS = List.of(
            "CONCAT", "UPPER", "LOWER", "TRIM", "LENGTH",
            "YEAR", "MONTH", "DAY", "FLOOR", "CEIL", "MOD",
            "IS_NULL");

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> fn(String function,
                                          Object... args) {
        Map<String, Object> expr = new LinkedHashMap<>();
        expr.put("kind", "FUNCTION");
        expr.put("function", function);
        expr.put("args", List.of(args));
        return expr;
    }

    private static Map<String, Object> field(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> definition(
            Map<String, Object> columnExpression) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "s15_functions");
        def.put("name", "Hàm S15");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "sales_invoice",
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"),
                        Map.of("key", "issued", "label", "Ngày",
                                "type", "DATE"))));
        def.put("bands", List.of(Map.of(
                "key", "detail", "type", "DETAIL",
                "height", mm(60),
                "elements", List.of(Map.of(
                        "key", "t1", "type", "TABLE",
                        "x", mm(0), "y", mm(0), "width", mm(100),
                        "height", mm(40),
                        "table", Map.of(
                                "engine", "NATIVE",
                                "repeatHeader", true,
                                "columns", List.of(Map.of(
                                        "key", "c1",
                                        "label", "Cột",
                                        "width", mm(40),
                                        "expression",
                                        columnExpression))))))));
        return def;
    }

    private static List<String> codes(
            List<ReportValidationError> errors) {
        return errors.stream()
                .map(ReportValidationError::code).toList();
    }

    @Test
    void validatorAllowlistAndSchemaEnumCarryNewFunctions() {
        assertTrue(ReportDefinitionValidator.FUNCTIONS
                .containsAll(NEW_FUNCTIONS));
        @SuppressWarnings("unchecked")
        Map<String, Object> expression = (Map<String, Object>)
                ((Map<String, Object>) ReportSchemaShapeValidator
                        .canonicalSchema().get("$defs"))
                        .get("expression");
        @SuppressWarnings("unchecked")
        List<Object> allowed = (List<Object>)
                ((Map<String, Object>) ((Map<String, Object>)
                        expression.get("properties"))
                        .get("function")).get("enum");
        assertTrue(allowed.containsAll(NEW_FUNCTIONS),
                "schema enum: " + allowed);
        assertEquals(Set.copyOf(allowed),
                ReportDefinitionValidator.FUNCTIONS,
                "schema enum and validator allowlist agree");
    }

    @Test
    void newFunctionsValidateWithCorrectArity() {
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();
        Map<String, Map<String, Object>> valid = Map.ofEntries(
                Map.entry("CONCAT", fn("CONCAT",
                        field("customer"),
                        Map.of("kind", "LITERAL",
                                "value", " - "),
                        field("customer"))),
                Map.entry("UPPER", fn("UPPER", field("customer"))),
                Map.entry("LOWER", fn("LOWER", field("customer"))),
                Map.entry("TRIM", fn("TRIM", field("customer"))),
                Map.entry("LENGTH", fn("LENGTH",
                        field("customer"))),
                Map.entry("YEAR", fn("YEAR", field("issued"))),
                Map.entry("MONTH", fn("MONTH", field("issued"))),
                Map.entry("DAY", fn("DAY", field("issued"))),
                Map.entry("FLOOR", fn("FLOOR", field("amount"))),
                Map.entry("CEIL", fn("CEIL", field("amount"))),
                Map.entry("MOD", fn("MOD", field("amount"),
                        Map.of("kind", "LITERAL", "value", 3))),
                Map.entry("IS_NULL", fn("IS_NULL",
                        field("customer"))));
        for (Map.Entry<String, Map<String, Object>> entry
                : valid.entrySet()) {
            List<String> errors = codes(validator.validate(
                    definition(entry.getValue())));
            assertTrue(errors.stream().noneMatch(code -> code
                            .startsWith("REPORT_EXPRESSION")
                            || code.equals("REPORT_SCHEMA_SHAPE")),
                    entry.getKey() + " must validate: " + errors);
        }
    }

    @Test
    void wrongArityIsRejected() {
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();
        for (Map<String, Object> expr : List.of(
                fn("CONCAT", field("customer")),
                fn("MOD", field("amount")),
                fn("UPPER", field("customer"),
                        field("customer")),
                fn("IS_NULL"))) {
            assertTrue(codes(validator.validate(
                            definition(expr)))
                            .contains("REPORT_EXPRESSION_ARITY"),
                    expr.get("function") + " arity must fail");
        }
    }
}
