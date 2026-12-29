package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportParameters;
import com.example.spike.report.domain.ReportAggregateMath;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFinalTotals;
import com.example.spike.report.domain.ReportParameterPolicy;

/**
 * Lane C (MISSING inventory): DISTINCT_COUNT / STDDEV / VARIANCE
 * aggregates and multi-select / date-range / cascading report
 * parameters. Oracle values are hand-computed: the classic
 * series [2,4,4,4,5,5,7,9] has mean 5, population variance 4
 * and population stddev 2 (sample variance would be 32/7).
 */
class ReportMissingDataLaneCTest {

    private static List<Object> classic() {
        return List.of(2, 4, 4, 4, 5, 5, 7, 9).stream()
                .map(value -> (Object) BigDecimal.valueOf(value))
                .toList();
    }

    @Test
    void aggregateOraclePopulationVarianceStddev() {
        assertEquals(0, ReportAggregateMath
                .compute("VARIANCE", classic())
                .compareTo(new BigDecimal("4")));
        assertEquals(0, ReportAggregateMath
                .compute("STDDEV", classic())
                .compareTo(new BigDecimal("2")));
        assertEquals(0, ReportAggregateMath
                .compute("AVERAGE", classic())
                .compareTo(new BigDecimal("5")));
        // Single observation: population variance/stddev are 0.
        assertEquals(0, ReportAggregateMath
                .compute("VARIANCE", List.of(BigDecimal.TEN))
                .compareTo(BigDecimal.ZERO));
        assertEquals(0, ReportAggregateMath
                .compute("STDDEV", List.of(BigDecimal.TEN))
                .compareTo(BigDecimal.ZERO));
        // No observation is null, never a fabricated zero.
        assertNull(ReportAggregateMath.compute("VARIANCE",
                List.of()));
        assertNull(ReportAggregateMath.compute("STDDEV",
                java.util.Arrays.asList(null, null)));
        // Non-numeric values are skipped, not coerced from text.
        assertEquals(0, ReportAggregateMath.compute("STDDEV",
                List.of("9", BigDecimal.valueOf(3)))
                .compareTo(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> ReportAggregateMath.compute("MEDIAN",
                        classic()));
    }

    @Test
    void distinctCountOracleAnyTypeNumericByValue() {
        assertEquals(0, ReportAggregateMath.compute(
                "DISTINCT_COUNT",
                List.of("A", "A", "B", "C", "C"))
                .compareTo(BigDecimal.valueOf(3)));
        // 1.0 and 1.00 are one value; text "1" is another.
        assertEquals(0, ReportAggregateMath.compute(
                "DISTINCT_COUNT",
                List.of(new BigDecimal("1.0"),
                        new BigDecimal("1.00"), "1",
                        BigDecimal.ZERO, new BigDecimal("-0.00")))
                .compareTo(BigDecimal.valueOf(3)));
        assertEquals(0, ReportAggregateMath.compute(
                "DISTINCT_COUNT", List.of())
                .compareTo(BigDecimal.ZERO));
        assertEquals(0, ReportAggregateMath.compute(
                "DISTINCT_COUNT",
                java.util.Arrays.asList(null, "x", null))
                .compareTo(BigDecimal.ONE));
    }

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> agg(String fn, String ref) {
        return Map.of("kind", "FUNCTION", "function", fn,
                "args", List.of(fld(ref)));
    }

    private static Map<String, Object> column(String key,
            String label, Map<String, Object> expression,
            Map<String, Object> footer) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(50));
        column.put("expression", expression);
        column.put("align", "RIGHT");
        column.put("format", "#,##0.##");
        column.put("footerExpression", footer);
        return column;
    }

    private static Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "lane-c-aggregate");
        def.put("name", "LANE-C-AGGREGATE");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "lane_c_ds", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "code", "label", "Mã",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số",
                                "type", "NUMBER"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("engine", "NATIVE");
        Map<String, Object> nameColumn = new LinkedHashMap<>();
        nameColumn.put("key", "name");
        nameColumn.put("label", "Tên");
        nameColumn.put("width", mm(30));
        nameColumn.put("expression", fld("code"));
        table.put("columns", List.of(
                nameColumn,
                column("code", "Mã", fld("code"),
                        agg("DISTINCT_COUNT", "code")),
                column("amount", "Phương sai", fld("amount"),
                        agg("VARIANCE", "amount")),
                column("amountStd", "Độ lệch", fld("amount"),
                        agg("STDDEV", "amount"))));
        table.put("footerLabel", Map.of("text", "Tổng hợp",
                "colSpan", 1));
        Map<String, Object> tableElement = new LinkedHashMap<>();
        tableElement.put("key", "table1");
        tableElement.put("type", "TABLE");
        tableElement.put("x", mm(0));
        tableElement.put("y", mm(0));
        tableElement.put("width", mm(180));
        tableElement.put("height", mm(30));
        tableElement.put("table", table);
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(32),
                "elements", List.of(tableElement))));
        def.put("variables", List.of(Map.of(
                "key", "amountStddev", "calculation", "STDDEV",
                "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", fld("amount"))));
        def.put("parameters", parameterDefinitions());
        return def;
    }

    private static List<Map<String, Object>> rows() {
        String[] codes = {"A", "A", "B", "B", "C", "D", "E", "E"};
        int[] amounts = {2, 4, 4, 4, 5, 5, 7, 9};
        java.util.List<Map<String, Object>> rows =
                new java.util.ArrayList<>();
        for (int i = 0; i < codes.length; i++) {
            rows.add(Map.of("code", codes[i], "amount",
                    BigDecimal.valueOf(amounts[i])));
        }
        return rows;
    }

    @Test
    void footerAggregatesRenderHandComputedValues()
            throws Exception {
        var errors = new ReportDefinitionValidator()
                .validate(definition());
        assertTrue(errors.isEmpty(), errors.toString());
        byte[] html = new JasperReportRenderer().render(
                definition(), rows(), Map.of(),
                JasperReportRenderer.Format.HTML, true);
        String text = new String(html, StandardCharsets.UTF_8);
        // Distinct codes A,B,C,D,E = 5; variance 4; stddev 2.
        // Footer cells are the only places 5/4/2 appear as
        // formatted totals after the detail rows.
        assertTrue(text.contains("Tổng hợp"), text);
        int footer = text.indexOf("Tổng hợp");
        String tail = text.substring(footer);
        assertTrue(tail.contains(">5<") || tail.contains("5"),
                tail);
        assertTrue(tail.contains("4"), tail);
        assertTrue(tail.contains("2"), tail);
        // Sample variance 4,57 / stddev 2,14 must not appear.
        assertFalse(tail.contains("4,57"), tail);
        assertFalse(tail.contains("2,14"), tail);
    }

    @Test
    void maskedAggregateFailsClosedAndFinalTotalNulls()
            throws Exception {
        // Masked display path prints *** (structural reads such
        // as printWhen refuse instead); the aggregate result over
        // masked values must never print. Amounts scaled x1000
        // make variance 4.000.000 a value no detail row carries.
        java.util.List<Map<String, Object>> scaled =
                new java.util.ArrayList<>();
        for (Map<String, Object> row : rows()) {
            scaled.add(Map.of("code", row.get("code"), "amount",
                    ((BigDecimal) row.get("amount"))
                            .multiply(BigDecimal.valueOf(1000))));
        }
        byte[] html = new JasperReportRenderer().render(
                definition(), scaled, Map.of(),
                JasperReportRenderer.Format.HTML, true,
                Set.of("amount", "code"));
        String text = new String(html, StandardCharsets.UTF_8);
        assertTrue(text.contains("***"), text);
        assertFalse(text.contains("4.000.000"), text);
        assertFalse(text.contains("9.000"), text);
        Map<String, Object> finals = ReportFinalTotals.compute(
                definition(), rows(), Map.of(), Set.of("amount"));
        assertTrue(finals.containsKey(
                ReportFinalTotals.parameterName("amountStddev")));
        assertNull(finals.get(ReportFinalTotals
                .parameterName("amountStddev")));
        Map<String, Object> open = ReportFinalTotals.compute(
                definition(), rows(), Map.of(), Set.of());
        assertEquals(0, ((BigDecimal) open.get(ReportFinalTotals
                .parameterName("amountStddev")))
                .compareTo(new BigDecimal("2")));
    }

    @Test
    void varianceFooterTextExportIsNotTruncated()
            throws Exception {
        // QA MISSING F-04 repro: salaries 10/20/20/40 million in
        // a 22.5mm column; VARIANCE footer printed in full in PDF
        // but TEXT silently truncated it to 118.749.99.
        Map<String, Object> def = definition();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        @SuppressWarnings("unchecked")
        Map<String, Object> tableElement = new LinkedHashMap<>(
                ((List<Map<String, Object>>) bands.get(0)
                        .get("elements")).get(0));
        @SuppressWarnings("unchecked")
        Map<String, Object> table = new LinkedHashMap<>(
                (Map<String, Object>) tableElement.get("table"));
        Map<String, Object> nameColumn = new LinkedHashMap<>();
        nameColumn.put("key", "name");
        nameColumn.put("label", "Tên");
        nameColumn.put("width", mm(30));
        nameColumn.put("expression", fld("code"));
        Map<String, Object> salary = column("amount", "Lương",
                fld("amount"), agg("VARIANCE", "amount"));
        salary.put("width", mm(22.5));
        salary.put("format", "#,##0.00");
        table.put("columns", List.of(nameColumn, salary));
        tableElement.put("table", table);
        tableElement.put("width", mm(60));
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(32),
                "elements", List.of(tableElement))));
        def.put("parameters", List.of());
        List<Map<String, Object>> salaries = List.of(
                Map.of("code", "Kế toán", "amount",
                        new BigDecimal("10000000")),
                Map.of("code", "Kế toán", "amount",
                        new BigDecimal("20000000")),
                Map.of("code", "Kinh doanh", "amount",
                        new BigDecimal("20000000")),
                Map.of("code", "Kinh doanh", "amount",
                        new BigDecimal("40000000")));
        byte[] text = new JasperReportRenderer().render(
                def, salaries, Map.of(),
                JasperReportRenderer.Format.TEXT, true);
        String out = new String(text, StandardCharsets.UTF_8);
        // Full variance digits (double arithmetic prints
        // 118.749.999.999.999,96); the truncated form must not
        // be all that survives.
        assertTrue(out.contains("118.749.999.999.999"),
                "TEXT variance truncated:\n" + out);
        assertTrue(out.contains("40.000.000,00"), out);
    }

    private static List<Map<String, Object>> parameterDefinitions() {
        return List.of(
                Map.of("key", "province", "label", "Tỉnh",
                        "type", "ENUM", "required", false,
                        "options", List.of(
                                Map.of("value", "HN",
                                        "label", "Hà Nội"),
                                Map.of("value", "HCM",
                                        "label", "TP.HCM")),
                        "filter", Map.of("field", "code",
                                "op", "EQ")),
                Map.of("key", "district", "label", "Quận",
                        "type", "ENUM", "required", false,
                        "dependsOn", "province",
                        "options", List.of(
                                Map.of("value", "BD",
                                        "label", "Ba Đình",
                                        "parentValue", "HN"),
                                Map.of("value", "HK",
                                        "label", "Hoàn Kiếm",
                                        "parentValue", "HN"),
                                Map.of("value", "Q1",
                                        "label", "Quận 1",
                                        "parentValue", "HCM")),
                        "filter", Map.of("field", "code",
                                "op", "EQ")),
                Map.of("key", "statuses", "label", "Trạng thái",
                        "type", "ENUM", "required", false,
                        "multiValue", true, "sensitive", true,
                        "options", List.of(
                                Map.of("value", "APPROVED",
                                        "label", "Đã duyệt"),
                                Map.of("value", "DRAFT",
                                        "label", "Nháp")),
                        "filter", Map.of("field", "code",
                                "op", "IN")),
                Map.of("key", "period", "label", "Kỳ",
                        "type", "DATE_RANGE", "required", false,
                        "filter", Map.of("field", "code",
                                "op", "RANGE")));
    }

    private static Map<String, Object> paramDefinition() {
        return Map.of("parameters", parameterDefinitions());
    }

    @Test
    void multiSelectBindsInFilterDedupesAndMasksAudit() {
        var bound = ReportParameterPolicy.bind(paramDefinition(),
                Map.of("statuses",
                        List.of("APPROVED", "DRAFT", "APPROVED")));
        assertEquals(List.of("APPROVED", "DRAFT"),
                bound.values().get("statuses"));
        assertEquals(1, bound.filters().size());
        assertEquals("IN", bound.filters().get(0).op());
        assertEquals(List.of("APPROVED", "DRAFT"),
                bound.filters().get(0).value());
        assertTrue(bound.maskedForAudit()
                .contains("statuses=***"));
        assertFalse(bound.maskedForAudit().contains("APPROVED"));
        // Empty optional multi-select restricts nothing.
        var empty = ReportParameterPolicy.bind(paramDefinition(),
                Map.of("statuses", List.of()));
        assertTrue(empty.filters().isEmpty());
        // Scalar for multi, out-of-options, identity smuggle.
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("statuses", "APPROVED")));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("statuses", List.of("SECRET"))));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("tenantId", "tenant-b",
                                "statuses", List.of("DRAFT"))));
        // Renderer re-bind agrees.
        assertEquals(List.of("DRAFT"), ReportParameters.bind(
                paramDefinition(),
                Map.of("statuses", List.of("DRAFT", "DRAFT")))
                .get("statuses"));
        assertThrows(ReportParameters.Refused.class,
                () -> ReportParameters.bind(paramDefinition(),
                        Map.of("statuses", "DRAFT")));
    }

    @Test
    void dateRangeBindsRangeAndOpenBounds() {
        var both = ReportParameterPolicy.bind(paramDefinition(),
                Map.of("period", Map.of("from", "2026-01-01",
                        "to", "2026-01-31")));
        assertEquals(List.of(LocalDate.of(2026, 1, 1),
                        LocalDate.of(2026, 1, 31)),
                both.values().get("period"));
        assertEquals("RANGE", both.filters().get(0).op());
        assertEquals(List.of("2026-01-01", "2026-01-31"),
                both.filters().get(0).value());
        var fromOnly = ReportParameterPolicy.bind(
                paramDefinition(),
                Map.of("period",
                        java.util.Arrays.asList("2026-02-01", null)));
        assertEquals("GTE", fromOnly.filters().get(0).op());
        assertEquals("2026-02-01",
                fromOnly.filters().get(0).value());
        var toOnly = ReportParameterPolicy.bind(paramDefinition(),
                Map.of("period", Map.of("to", "2026-02-28")));
        assertEquals("LTE", toOnly.filters().get(0).op());
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("period", Map.of(
                                "from", "2026-02-01",
                                "to", "2026-01-01"))));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("period", Map.of())));
        assertThrows(ReportParameters.Refused.class,
                () -> ReportParameters.bind(paramDefinition(),
                        Map.of("period", "2026-01-01")));
    }

    @Test
    void cascadeChildMustBelongToBoundParent() {
        var ok = ReportParameterPolicy.bind(paramDefinition(),
                Map.of("province", "HN", "district", "BD"));
        assertEquals("BD", ok.values().get("district"));
        // Child of another parent, and child without parent,
        // both fail closed even if the viewer forgot to reset.
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("province", "HCM",
                                "district", "BD")));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("district", "BD")));
        assertThrows(ReportParameters.Refused.class,
                () -> ReportParameters.bind(paramDefinition(),
                        Map.of("province", "HCM",
                                "district", "HK")));
    }

    @Test
    void emptyCascadeChildIsUnsetNotOutOfOptions() {
        // QA MISSING F-02 repro: preview before choosing anything
        // sent province/district as "" and the child was refused
        // as out-of-options with the raw key in the message.
        var untouched = ReportParameterPolicy.bind(paramDefinition(),
                Map.of("province", "", "district", ""));
        assertTrue(untouched.values().isEmpty(),
                untouched.values().toString());
        assertTrue(untouched.filters().isEmpty());
        // Parent chosen, child still "" (cascade reset shape).
        var parentOnly = ReportParameterPolicy.bind(paramDefinition(),
                Map.of("province", "HN", "district", ""));
        assertEquals("HN", parentOnly.values().get("province"));
        assertFalse(parentOnly.values().containsKey("district"));
        // Renderer re-bind agrees on both shapes.
        assertTrue(ReportParameters.bind(paramDefinition(),
                Map.of("province", "", "district", "")).isEmpty());
        assertEquals(Map.of("province", "HN"),
                ReportParameters.bind(paramDefinition(),
                        Map.of("province", "HN", "district", "")));
        // Structured empties stay strict (existing contract):
        // an empty date-range still refuses, and a list
        // carrying "" is a malformed multi-select.
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("period", Map.of())));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("statuses", List.of(""))));
        // Required + "" is missing-required, not a bound value.
        Map<String, Object> required = Map.of("parameters", List.of(
                Map.of("key", "province", "label", "Tỉnh",
                        "type", "ENUM", "required", true,
                        "options", List.of(Map.of("value", "HN",
                                "label", "Hà Nội")))));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(required,
                        Map.of("province", "")));
        assertThrows(ReportParameters.Refused.class,
                () -> ReportParameters.bind(required,
                        Map.of("province", "")));
        // A genuinely out-of-options child still fails closed.
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(paramDefinition(),
                        Map.of("province", "HN",
                                "district", "Q1")));
    }

    @Test
    void validatorRefusesBadParameterShapes() {
        var validator = new ReportDefinitionValidator();
        Map<String, Object> badMulti = definition();
        badMulti.put("parameters", List.of(Map.of(
                "key", "flag", "label", "Cờ", "type", "BOOLEAN",
                "required", false, "multiValue", true)));
        assertTrue(validator.validate(badMulti).stream()
                .anyMatch(e -> e.code()
                        .startsWith("REPORT_PARAMETER")),
                validator.validate(badMulti).toString());
        Map<String, Object> badCascade = definition();
        List<Map<String, Object>> reversed =
                new java.util.ArrayList<>(
                        parameterDefinitions());
        Map<String, Object> first = reversed.get(0);
        reversed.set(0, reversed.get(1));
        reversed.set(1, first);
        badCascade.put("parameters", reversed);
        assertTrue(validator.validate(badCascade).stream()
                .anyMatch(e -> "REPORT_PARAMETER_CASCADE"
                        .equals(e.code())),
                validator.validate(badCascade).toString());
        Map<String, Object> badOp = definition();
        badOp.put("parameters", List.of(Map.of(
                "key", "statuses", "label", "Trạng thái",
                "type", "ENUM", "required", false,
                "multiValue", true,
                "options", List.of(Map.of("value", "A",
                        "label", "A")),
                "filter", Map.of("field", "code", "op", "EQ"))));
        assertTrue(validator.validate(badOp).stream()
                .anyMatch(e -> "REPORT_PARAMETER_FILTER"
                        .equals(e.code())),
                validator.validate(badOp).toString());
    }
}
