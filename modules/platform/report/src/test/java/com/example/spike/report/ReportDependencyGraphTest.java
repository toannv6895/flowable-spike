package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDependencyGraph;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportExpressionEvaluator;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 gate for the aggregate-expression DAG: cycles, topological order,
 * minimal projection, rename/delete impact, taint from sensitive/masked
 * data through calculated/aggregate/subtotal/percentage/chart/crosstab,
 * aggregate placement semantics and expression bombs.
 */
class ReportDependencyGraphTest {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    // ---------------------------------------------------------------
    // Definition builders
    // ---------------------------------------------------------------

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> sensitiveField(String key,
                                                      String type) {
        return Map.of("key", key, "label", key, "type", type,
                "sensitive", true);
    }

    private static Map<String, Object> ref(String kind, String ref) {
        return Map.of("kind", kind, "ref", ref);
    }

    private static Map<String, Object> literal(Object value) {
        Map<String, Object> expr = new LinkedHashMap<>();
        expr.put("kind", "LITERAL");
        expr.put("value", value);
        return expr;
    }

    private static Map<String, Object> binary(String op,
                                              Map<String, Object> a,
                                              Map<String, Object> b) {
        return Map.of("kind", "BINARY", "operator", op,
                "args", List.of(a, b));
    }

    private static Map<String, Object> fn(String function,
                                          Map<String, Object> arg) {
        return Map.of("kind", "FUNCTION", "function", function,
                "args", List.of(arg));
    }

    private static Map<String, Object> variable(String key,
                                                String calculation,
                                                Map<String, Object> expr) {
        return Map.of("key", key, "calculation", calculation,
                "resetScope", "REPORT", "evaluationTime", "REPORT",
                "expression", expr);
    }

    private static Map<String, Object> element(String key, String type,
                                               double x, double w,
                                               Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(0));
        element.put("width", mm(w));
        element.put("height", mm(8));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> band(String key, String type,
                                            List<Map<String, Object>> elements) {
        return Map.of("key", key, "type", type, "height", mm(8),
                "elements", elements);
    }

    /** Invoice-like definition: table + grand total in summary. */
    private static Map<String, Object> base() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "dag-test");
        def.put("name", "Kiểm tra DAG");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("parameters", List.of(
                Map.of("key", "fromDate", "label", "Từ ngày",
                        "type", "DATE", "required", false),
                Map.of("key", "unusedParam", "label", "Thừa",
                        "type", "STRING", "required", false)));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10000,
                "sort", List.of(Map.of("field", "customer",
                        "direction", "ASC")),
                "fields", List.of(field("customer", "STRING"),
                        field("price", "MONEY"), field("qty", "NUMBER"),
                        field("amount", "MONEY"), field("salary", "MONEY"),
                        field("unusedField", "STRING"))));
        def.put("variables", List.of(variable("grandTotal", "SUM",
                ref("FIELD", "amount"))));
        Map<String, Object> table = element("lines", "TABLE", 0, 186,
                Map.of("table", Map.of("repeatHeader", true, "columns",
                        List.of(
                                Map.of("key", "customer", "label", "Khách",
                                        "width", mm(86), "expression",
                                        ref("FIELD", "customer")),
                                Map.of("key", "amount", "label", "Tiền",
                                        "width", mm(100), "format", "#,##0",
                                        "expression", ref("FIELD", "amount"),
                                        "footerExpression",
                                        ref("VARIABLE", "grandTotal"))))));
        def.put("bands", List.of(band("detail", "DETAIL", List.of(table)),
                band("summary", "SUMMARY", List.of(element("gt", "FIELD",
                        86, 100, Map.of("expression",
                                ref("VARIABLE", "grandTotal"),
                                "format", "#,##0"))))));
        return def;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(ReportValidationError::code).toList();
    }

    // ---------------------------------------------------------------
    // DAG: cycle, order, projection, impact
    // ---------------------------------------------------------------

    @Test
    void indirectAndSelfCyclesRejectedWithPath() {
        Map<String, Object> def = base();
        def.put("variables", List.of(
                variable("a", "NONE", ref("VARIABLE", "b")),
                variable("b", "NONE", ref("VARIABLE", "a")),
                variable("grandTotal", "SUM", ref("FIELD", "amount"))));
        assertTrue(codes(def).contains("REPORT_DEPENDENCY_CYCLE"),
                codes(def).toString());
        ReportDependencyGraph graph = ReportDependencyGraph.build(def);
        assertEquals(graph.cycle().get(0),
                graph.cycle().get(graph.cycle().size() - 1));
        assertTrue(graph.cycle().contains("calculated:a"));

        def.put("variables", List.of(
                variable("a", "NONE",
                        binary("ADD", ref("VARIABLE", "a"), literal(1))),
                variable("grandTotal", "SUM", ref("FIELD", "amount"))));
        assertTrue(codes(def).contains("REPORT_DEPENDENCY_CYCLE"));
    }

    @Test
    void forwardReferenceAllowedAndOrderedTopologically() {
        Map<String, Object> def = base();
        // pct declared before the aggregate it reads.
        def.put("variables", List.of(
                Map.of("key", "pct", "calculation", "NONE",
                        "resetScope", "REPORT", "evaluationTime", "REPORT",
                        "expression", binary("DIVIDE",
                                ref("VARIABLE", "salaryTotal"),
                                ref("VARIABLE", "grandTotal"))),
                variable("grandTotal", "SUM", ref("FIELD", "amount")),
                variable("salaryTotal", "SUM", ref("FIELD", "salary"))));
        def.put("bands", List.of(
                band("detail", "DETAIL", List.of(element("d", "FIELD", 0,
                        100, Map.of("expression", ref("FIELD", "customer"))))),
                band("summary", "SUMMARY", List.of(element("p", "FIELD", 0,
                        100, Map.of("expression", ref("VARIABLE", "pct")))))));
        assertEquals(List.of(), validator.validate(def));
        List<String> order = ReportDependencyGraph.build(def)
                .variableEvaluationOrder();
        assertTrue(order.indexOf("grandTotal") < order.indexOf("pct"),
                order.toString());
        assertTrue(order.indexOf("salaryTotal") < order.indexOf("pct"));
    }

    @Test
    void minimalProjectionExcludesUnusedFieldParamVariable() {
        Map<String, Object> def = base();
        def.put("variables", List.of(
                variable("grandTotal", "SUM", ref("FIELD", "amount")),
                variable("unusedTotal", "SUM", ref("FIELD", "salary"))));
        ReportDependencyGraph graph = ReportDependencyGraph.build(def);
        // customer via sort + column, amount via column/variable.
        assertEquals(Set.of("customer", "amount"), graph.requiredFields());
        assertEquals(Set.of(), graph.requiredParameters());
        assertEquals(Set.of("grandTotal"), graph.requiredVariables());
    }

    @Test
    void renameAndDeleteImpactListsDependents() {
        ReportDependencyGraph graph = ReportDependencyGraph.build(base());
        List<String> impact = graph.impactOf("field:amount");
        assertTrue(impact.contains("variable:grandTotal"), impact.toString());
        assertTrue(impact.contains("column:lines.amount"));
        assertTrue(impact.contains("subtotal:lines.amount"));
        assertTrue(impact.contains("element:gt"));
        assertTrue(impact.contains("band:summary"));
        assertFalse(graph.deleteBlockers("field:amount").isEmpty());
        assertTrue(graph.deleteBlockers("field:unusedField").isEmpty());
        assertTrue(graph.validateRename("field:amount", "salary").stream()
                .map(ReportValidationError::code).toList()
                .contains("REPORT_KEY_DUPLICATE"));
        assertTrue(graph.validateRename("field:amount", "9bad").stream()
                .map(ReportValidationError::code).toList()
                .contains("REPORT_KEY"));
        assertEquals(List.of(), graph.validateRename("field:amount",
                "totalAmount"));
    }

    // ---------------------------------------------------------------
    // Aggregate semantics
    // ---------------------------------------------------------------

    @Test
    void aggregateOverRowExpressionIsValid() {
        Map<String, Object> def = base();
        // SUM(price * qty): row expression folded by the variable.
        def.put("variables", List.of(variable("grandTotal", "SUM",
                binary("MULTIPLY", ref("FIELD", "price"),
                        ref("FIELD", "qty")))));
        assertEquals(List.of(), validator.validate(def));
        var analysis = ReportDependencyGraph.build(def)
                .analysis("variable:grandTotal");
        assertFalse(analysis.containsAggregate());
        assertEquals(Set.of("price", "qty"), analysis.fieldRefs());
    }

    @Test
    void expressionOverAggregatesInFooterIsValid() {
        Map<String, Object> def = base();
        // DIVIDE(SUM(amount), SUM(qty)): weighted average in the footer.
        Map<String, Object> table = element("lines", "TABLE", 0, 186,
                Map.of("table", Map.of("repeatHeader", true, "columns",
                        List.of(Map.of("key", "amount", "label", "Tiền",
                                "width", mm(186), "expression",
                                ref("FIELD", "amount"), "footerExpression",
                                binary("DIVIDE", fn("SUM",
                                                ref("FIELD", "amount")),
                                        fn("SUM", ref("FIELD", "qty"))))))));
        def.put("bands", List.of(band("detail", "DETAIL", List.of(table))));
        assertEquals(List.of(), validator.validate(def));
    }

    @Test
    void aggregateOfAggregateAndDoubleAggregateRejected() {
        Map<String, Object> def = base();
        Map<String, Object> table = element("lines", "TABLE", 0, 186,
                Map.of("table", Map.of("repeatHeader", true, "columns",
                        List.of(Map.of("key", "amount", "label", "Tiền",
                                "width", mm(186), "expression",
                                ref("FIELD", "amount"), "footerExpression",
                                fn("SUM", ref("VARIABLE", "grandTotal")))))));
        def.put("bands", List.of(band("detail", "DETAIL", List.of(table))));
        assertTrue(codes(def)
                .contains("REPORT_EXPRESSION_AGGREGATE_OF_AGGREGATE"),
                codes(def).toString());

        def = base();
        def.put("variables", List.of(variable("grandTotal", "SUM",
                fn("SUM", ref("FIELD", "amount")))));
        assertTrue(codes(def).contains("REPORT_VARIABLE_DOUBLE_AGGREGATE"),
                codes(def).toString());

        def = base();
        def.put("variables", List.of(variable("grandTotal", "NONE",
                fn("SUM", ref("FIELD", "amount")))));
        assertTrue(codes(def)
                .contains("REPORT_VARIABLE_AGGREGATE_EXPRESSION"),
                codes(def).toString());
    }

    @Test
    void typeErrorsArePositioned() {
        Map<String, Object> def = base();
        def.put("variables", List.of(variable("grandTotal", "AVERAGE",
                ref("FIELD", "customer"))));
        List<ReportValidationError> errors = validator.validate(def);
        assertTrue(errors.stream().anyMatch(e ->
                        e.code().equals("REPORT_EXPRESSION_TYPE")
                                && e.path().contains("grandTotal")),
                errors.toString());

        def = base();
        def.put("variables", List.of(variable("grandTotal", "SUM",
                binary("ADD", ref("FIELD", "customer"), literal(1)))));
        assertTrue(codes(def).contains("REPORT_EXPRESSION_TYPE"));
    }

    @Test
    void variableScopeEnumsAndPhaseConsistency() {
        Map<String, Object> def = base();
        def.put("variables", List.of(Map.of("key", "grandTotal",
                "calculation", "MEDIAN", "resetScope", "COLUMN",
                "incrementScope", "RECORD", "evaluationTime", "BAND",
                "expression", ref("FIELD", "amount"))));
        List<String> found = codes(def);
        assertTrue(found.contains("REPORT_VARIABLE_CALCULATION"), found.toString());
        assertTrue(found.contains("REPORT_VARIABLE_RESET"));
        assertTrue(found.contains("REPORT_VARIABLE_INCREMENT"));
        assertTrue(found.contains("REPORT_VARIABLE_EVALUATION"));

        // GROUP evaluation without any group.
        def = base();
        def.put("variables", List.of(Map.of("key", "grandTotal",
                "calculation", "SUM", "resetScope", "REPORT",
                "evaluationTime", "GROUP",
                "expression", ref("FIELD", "amount"))));
        assertTrue(codes(def).contains("REPORT_VARIABLE_EVALUATION"));

        // Calculated mixing row field + aggregate read late.
        def = base();
        def.put("variables", List.of(
                variable("grandTotal", "SUM", ref("FIELD", "amount")),
                Map.of("key", "share", "calculation", "NONE",
                        "resetScope", "REPORT", "evaluationTime", "REPORT",
                        "expression", binary("DIVIDE", ref("FIELD", "amount"),
                                ref("VARIABLE", "grandTotal")))));
        assertTrue(codes(def).contains("REPORT_PHASE_MIXED"),
                codes(def).toString());
    }

    // ---------------------------------------------------------------
    // Taint: sensitive at design time, masked at runtime
    // ---------------------------------------------------------------

    @Test
    void sensitiveFieldCannotFeedAggregateChartCrosstabGroup() {
        Map<String, Object> def = base();
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("fields", List.of(field("customer", "STRING"),
                field("amount", "MONEY"), sensitiveField("salary", "MONEY")));
        def.put("dataset", dataset);
        def.put("variables", List.of(
                variable("grandTotal", "SUM", ref("FIELD", "amount")),
                // calculated laundering: salary -> bonus -> aggregate
                variable("bonus", "NONE",
                        binary("MULTIPLY", ref("FIELD", "salary"),
                                literal(2))),
                variable("bonusTotal", "SUM", ref("VARIABLE", "bonus"))));
        assertTrue(codes(def).contains("REPORT_TAINT_AGGREGATE"),
                codes(def).toString());

        // Chart over sensitive value.
        def.put("variables", List.of(variable("grandTotal", "SUM",
                ref("FIELD", "amount"))));
        def.put("bands", List.of(
                band("detail", "DETAIL", List.of(element("d", "FIELD", 0,
                        100, Map.of("expression", ref("FIELD", "customer"))))),
                band("summary", "SUMMARY", List.of(element("c", "CHART", 0,
                        186, Map.of("chart", Map.of("chartType", "BAR",
                                "categoryExpression",
                                ref("FIELD", "customer"),
                                "valueExpression",
                                ref("FIELD", "salary"))))))));
        assertTrue(codes(def).contains("REPORT_TAINT_AGGREGATE"),
                codes(def).toString());

        // Crosstab measure sensitive + group by sensitive.
        def.put("bands", List.of(
                band("detail", "DETAIL", List.of(element("d", "FIELD", 0,
                        100, Map.of("expression", ref("FIELD", "customer"))))),
                band("summary", "SUMMARY", List.of(element("x", "CROSSTAB",
                        0, 186, Map.of("crosstab", Map.of(
                                "rowField", "customer",
                                "columnField", "customer",
                                "measureField", "salary",
                                "aggregation", "SUM")))))));
        assertTrue(codes(def).contains("REPORT_TAINT_AGGREGATE"),
                codes(def).toString());
    }

    @Test
    void maskedSubtotalAverageAndPercentagePrintMaskNotValue()
            throws Exception {
        Map<String, Object> def = base();
        def.put("variables", List.of(
                variable("grandTotal", "SUM", ref("FIELD", "amount")),
                variable("salaryTotal", "SUM", ref("FIELD", "salary")),
                Map.of("key", "pct", "calculation", "NONE",
                        "resetScope", "REPORT", "evaluationTime", "REPORT",
                        "expression", binary("DIVIDE",
                                ref("VARIABLE", "salaryTotal"),
                                ref("VARIABLE", "grandTotal")))));
        Map<String, Object> table = element("lines", "TABLE", 0, 186,
                Map.of("table", Map.of("repeatHeader", true, "columns",
                        List.of(
                                Map.of("key", "amount", "label", "Tiền",
                                        "width", mm(93), "format", "#,##0",
                                        "expression", ref("FIELD", "amount"),
                                        "footerExpression",
                                        ref("VARIABLE", "grandTotal")),
                                Map.of("key", "salary", "label", "Lương",
                                        "width", mm(93), "format", "#,##0",
                                        "expression", ref("FIELD", "salary"),
                                        "footerExpression",
                                        fn("AVERAGE",
                                                ref("FIELD", "salary")))))));
        def.put("bands", List.of(band("detail", "DETAIL", List.of(table)),
                band("summary", "SUMMARY", List.of(element("p", "FIELD", 0,
                        100, Map.of("expression", ref("VARIABLE", "pct")))))));
        assertEquals(List.of(), validator.validate(def));

        List<Map<String, Object>> rows = List.of(
                Map.of("customer", "A", "amount", new BigDecimal("1000"),
                        "salary", new BigDecimal("300")),
                Map.of("customer", "B", "amount", new BigDecimal("2000"),
                        "salary", new BigDecimal("500")));
        JasperPrint print = new JasperReportRenderer().fill(def, rows, Map.of(),
                Set.of("salary"));
        List<String> texts = texts(print);
        assertTrue(texts.contains("***"), texts.toString());
        // Masked salary detail/average/percentage never leak; visible
        // grand total still prints.
        assertFalse(texts.stream().anyMatch(t -> t.contains("300")),
                texts.toString());
        assertFalse(texts.stream().anyMatch(t -> t.contains("500")));
        assertFalse(texts.stream().anyMatch(t -> t.contains("400")));
        assertFalse(texts.stream().anyMatch(t -> t.contains("0.26")));
        assertTrue(texts.stream().anyMatch(t -> t.contains("3.000")
                || t.contains("3,000")), texts.toString());
    }

    @Test
    void maskedGroupChartAndPrintWhenRefuseRender() {
        // Group by masked field.
        Map<String, Object> def = base();
        def.put("groups", List.of(Map.of("key", "byCustomer",
                "field", "customer")));
        Map<String, Object> gh = new LinkedHashMap<>(band("gh",
                "GROUP_HEADER", List.of(element("g", "FIELD", 0, 100,
                        Map.of("expression", ref("FIELD", "customer"))))));
        gh.put("groupKey", "byCustomer");
        def.put("bands", List.of(gh,
                band("detail", "DETAIL", List.of(element("d", "FIELD", 0,
                        100, Map.of("expression", ref("FIELD", "amount")))))));
        Map<String, Object> groupDef = def;
        JasperDesignCompiler.MaskedDependency refused = assertThrows(
                JasperDesignCompiler.MaskedDependency.class,
                () -> new JasperDesignCompiler().compile(groupDef,
                        Set.of("customer")));
        assertTrue(refused.nodeIds().contains("group:byCustomer"));

        // Chart over masked value refuses instead of blank chart.
        def = base();
        def.put("bands", List.of(
                band("detail", "DETAIL", List.of(element("d", "FIELD", 0,
                        100, Map.of("expression", ref("FIELD", "customer"))))),
                band("summary", "SUMMARY", List.of(element("c", "CHART", 0,
                        186, Map.of("chart", Map.of("chartType", "BAR",
                                "categoryExpression",
                                ref("FIELD", "customer"),
                                "valueExpression",
                                ref("FIELD", "salary"))))))));
        Map<String, Object> chartDef = def;
        assertThrows(JasperDesignCompiler.MaskedDependency.class,
                () -> new JasperDesignCompiler().compile(chartDef,
                        Set.of("salary")));

        // printWhen over masked field leaks through visibility.
        def = base();
        Map<String, Object> el = element("d", "FIELD", 0, 100,
                Map.of("expression", ref("FIELD", "amount"),
                        "printWhen", binary("GT", ref("FIELD", "salary"),
                                literal(0))));
        def.put("bands", List.of(band("detail", "DETAIL", List.of(el))));
        Map<String, Object> printWhenDef = def;
        assertThrows(JasperDesignCompiler.MaskedDependency.class,
                () -> new JasperDesignCompiler().compile(printWhenDef,
                        Set.of("salary")));
    }

    // ---------------------------------------------------------------
    // Expression bombs and tenant smuggling
    // ---------------------------------------------------------------

    @Test
    void expressionBombDepthNodesAndCostRejected() {
        Map<String, Object> deep = ref("FIELD", "amount");
        for (int i = 0; i < 40; i++) {
            deep = fn("ABS", deep);
        }
        Map<String, Object> def = base();
        def.put("variables", List.of(variable("grandTotal", "SUM", deep)));
        assertTrue(codes(def).contains("REPORT_EXPRESSION_DEPTH"),
                codes(def).toString());

        // Wide tree: 255 nodes in one expression.
        Map<String, Object> wide = literal(1);
        for (int i = 0; i < 7; i++) {
            wide = binary("ADD", wide, wide);
        }
        def = base();
        def.put("variables", List.of(variable("grandTotal", "SUM", wide)));
        List<String> found = codes(def);
        assertTrue(found.contains("REPORT_EXPRESSION_BUDGET")
                || found.contains("REPORT_EXPRESSION_COST"),
                found.toString());
    }

    @Test
    void smuggledScriptSqlUrlKeysAndKindsRejected() {
        for (String key : List.of("script", "sql", "url", "className",
                "jrxml")) {
            Map<String, Object> expr = new LinkedHashMap<>(
                    ref("FIELD", "amount"));
            expr.put(key, "evil");
            Map<String, Object> def = base();
            def.put("variables", List.of(variable("grandTotal", "SUM",
                    expr)));
            assertTrue(codes(def).contains("REPORT_EXPRESSION_KEY"),
                    key + " " + codes(def));
        }
        Map<String, Object> def = base();
        def.put("variables", List.of(variable("grandTotal", "SUM",
                Map.of("kind", "SCRIPT", "ref", "amount"))));
        assertTrue(codes(def).contains("REPORT_EXPRESSION_KIND"));

        // Reference to a field outside this report's dataset (another
        // tenant's catalog field) never resolves.
        def = base();
        def.put("variables", List.of(variable("grandTotal", "SUM",
                ref("FIELD", "otherTenantSecret"))));
        assertTrue(codes(def).contains("REPORT_EXPRESSION_REF"));
    }

    // ---------------------------------------------------------------
    // Evaluator: missing vs null vs masked
    // ---------------------------------------------------------------

    @Test
    void evaluatorDistinguishesMissingNullMasked() {
        ReportExpressionEvaluator evaluator = new ReportExpressionEvaluator();
        var ctx = ReportExpressionEvaluator.Context
                .of(Map.of("amount", new BigDecimal("10")))
                .withMasked(Set.of("salary"), Set.of());
        assertEquals(ReportExpressionEvaluator.ValueState.MISSING,
                evaluator.evaluateTyped(ref("FIELD", "note"), ctx).state());
        assertEquals(ReportExpressionEvaluator.ValueState.MASKED,
                evaluator.evaluateTyped(ref("FIELD", "salary"), ctx).state());
        assertEquals(ReportExpressionEvaluator.ValueState.NULL,
                evaluator.evaluateTyped(binary("DIVIDE",
                        ref("FIELD", "amount"), literal(0)), ctx).state());
        // Masked propagates through arithmetic and COALESCE.
        assertEquals(ReportExpressionEvaluator.ValueState.MASKED,
                evaluator.evaluateTyped(binary("ADD",
                        ref("FIELD", "salary"), literal(1)), ctx).state());
        assertEquals(ReportExpressionEvaluator.ValueState.MASKED,
                evaluator.evaluateTyped(Map.of("kind", "FUNCTION",
                        "function", "COALESCE", "args",
                        List.of(ref("FIELD", "salary"), literal(0))),
                        ctx).state());
        // Plain evaluate refuses masked/missing instead of blank cell.
        assertThrows(IllegalStateException.class,
                () -> evaluator.evaluate(ref("FIELD", "salary"), ctx));
        assertThrows(IllegalStateException.class,
                () -> evaluator.evaluate(ref("FIELD", "note"), ctx));
    }

    private static List<String> texts(JasperPrint print) {
        List<String> out = new ArrayList<>();
        for (JRPrintPage page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out;
    }

    private static void collect(List<JRPrintElement> elements,
                                List<String> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text.getFullText());
            }
            if (element instanceof net.sf.jasperreports.engine
                    .JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }
}
