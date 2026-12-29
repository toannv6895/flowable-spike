package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportDefinitionValidatorTest {

    private final ReportDefinitionValidator validator = new ReportDefinitionValidator();

    @SuppressWarnings("unchecked")
    private static Map<String, Object> invoice() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "invoice");
        def.put("name", "Hoá đơn bán hàng");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of(
                        "top", mm(12), "right", mm(12), "bottom", mm(12), "left", mm(12))));
        def.put("parameters", List.of(Map.of(
                "key", "invoiceId", "label", "Hoá đơn", "type", "RECORD_REF", "required", true)));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "sales_invoice_line", "maxRows", 10000,
                "fields", List.of(
                        field("itemName", "STRING"), field("quantity", "NUMBER"),
                        field("amount", "MONEY"))));
        def.put("variables", List.of(Map.of(
                "key", "grandTotal", "calculation", "SUM", "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", Map.of("kind", "FIELD", "ref", "amount"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(18), "elements", List.of(
                        element("titleText", "TEXT", 0, 186))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(8), "elements", List.of(
                        tableElement())),
                Map.of("key", "pageFooter", "type", "PAGE_FOOTER", "height", mm(8),
                        "elements", List.of(element("pageNumber", "PAGE_NUMBER", 150, 36)))));
        return def;
    }

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> element(String key, String type, double x, double w) {
        return Map.of("key", key, "type", type, "x", mm(x), "y", mm(0),
                "width", mm(w), "height", mm(8));
    }

    private static Map<String, Object> tableElement() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "lines");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(8));
        table.put("table", Map.of("repeatHeader", true, "columns", List.of(
                Map.of("key", "itemName", "label", "Tên hàng", "width", mm(110),
                        "expression", Map.of("kind", "FIELD", "ref", "itemName")),
                Map.of("key", "amount", "label", "Thành tiền", "width", mm(76),
                        "format", "#,##0",
                        "expression", Map.of("kind", "FIELD", "ref", "amount"),
                        "footerExpression", Map.of("kind", "VARIABLE", "ref", "grandTotal")))));
        return table;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream().map(ReportValidationError::code).toList();
    }

    @Test
    void validInvoicePasses() {
        assertEquals(List.of(), validator.validate(invoice()));
    }

    @Test
    void danglingFieldRefFails() {
        Map<String, Object> def = invoice();
        def.put("variables", List.of(Map.of(
                "key", "grandTotal", "calculation", "SUM", "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", Map.of("kind", "FIELD", "ref", "khongTonTai"))));
        assertTrue(codes(def).contains("REPORT_EXPRESSION_REF"));
    }

    @Test
    void aggregateOutsideScopeFails() {
        Map<String, Object> def = invoice();
        def.put("bands", List.of(Map.of("key", "detail", "type", "DETAIL", "height", mm(8),
                "elements", List.of(Map.of(
                        "key", "bad", "type", "FIELD", "x", mm(0), "y", mm(0),
                        "width", mm(50), "height", mm(8),
                        "expression", Map.of("kind", "FUNCTION", "function", "SUM",
                                "args", List.of(Map.of("kind", "FIELD", "ref", "amount"))))))));
        assertTrue(codes(def).contains("REPORT_EXPRESSION_AGGREGATE_SCOPE"));
    }

    @Test
    void elementOverflowAndMissingDetailFail() {
        Map<String, Object> def = invoice();
        def.put("bands", List.of(Map.of("key", "title", "type", "TITLE", "height", mm(18),
                "elements", List.of(element("wide", "TEXT", 100, 120)))));
        List<String> result = codes(def);
        assertTrue(result.contains("REPORT_ELEMENT_OVERFLOW"));
        assertTrue(result.contains("REPORT_BAND_DETAIL"));
    }

    @Test
    void groupSortPrefixEnforced() {
        Map<String, Object> def = invoice();
        def.put("groups", List.of(Map.of("key", "byItem", "field", "itemName")));
        def.put("bands", List.of(
                Map.of("key", "gh", "type", "GROUP_HEADER", "groupKey", "byItem",
                        "height", mm(8), "elements", List.of()),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(8),
                        "elements", List.of())));
        assertTrue(codes(def).contains("REPORT_GROUP_SORT"));
    }

    @Test
    void mistypedParameterDefaultFailsAtSave() {
        // R7QA2-01: NUMBER default "abc-sai" must refuse at
        // validate/save, not only at render bind.
        Map<String, Object> def = invoice();
        def.put("parameters", List.of(Map.of(
                "key", "rate", "label", "Ty le", "type", "NUMBER",
                "required", false, "defaultValue", "abc-sai")));
        assertTrue(codes(def).contains("REPORT_PARAMETER_DEFAULT"));
        def.put("parameters", List.of(Map.of(
                "key", "rate", "label", "Ty le", "type", "NUMBER",
                "required", false, "defaultValue", "12.5")));
        assertTrue(!codes(def).contains("REPORT_PARAMETER_DEFAULT"));
        def.put("parameters", List.of(Map.of(
                "key", "from", "label", "Tu ngay", "type", "DATE",
                "required", false, "defaultValue", "2026-02-31")));
        assertTrue(codes(def).contains("REPORT_PARAMETER_DEFAULT"));
    }

    @Test
    void urlSourceKeyRejected() {
        Map<String, Object> def = invoice();
        Map<String, Object> dataset = new LinkedHashMap<>((Map<String, Object>) def.get("dataset"));
        dataset.put("sourceKey", "https://example.invalid/data");
        def.put("dataset", dataset);
        assertTrue(codes(def).contains("REPORT_DATASET_SOURCE_KEY"));
    }
}
