package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.JasperExpressionCompiler;
import com.example.spike.report.domain.ReportMath;
import com.example.spike.report.domain.ReportExpressionAnalyzer;
import com.example.spike.report.domain.ReportExpressionEvaluator;

/** S14/S15 (2026-12-28): nested + multi-arg expressions in the AST
 * allowlist, amount-words on a grand-total variable, masked taint. */
class ReportExpressionS14S15Test {

    private final ReportExpressionEvaluator evaluator =
            new ReportExpressionEvaluator();
    private final ReportExpressionAnalyzer analyzer =
            new ReportExpressionAnalyzer();
    private final JasperExpressionCompiler compiler =
            new JasperExpressionCompiler();

    private static Map<String, Object> field(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> variable(String ref) {
        return Map.of("kind", "VARIABLE", "ref", ref);
    }

    private static Map<String, Object> literal(Object value) {
        return Map.of("kind", "LITERAL", "value", value);
    }

    @SafeVarargs
    private static Map<String, Object> fn(String name,
            Map<String, Object>... args) {
        return Map.of("kind", "FUNCTION", "function", name,
                "args", List.of(args));
    }

    private static ReportExpressionAnalyzer.Symbols symbols() {
        return ReportExpressionAnalyzer.Symbols.of(
                Map.of("amount", ReportExpressionAnalyzer.ValueType.NUMBER,
                        "name", ReportExpressionAnalyzer.ValueType.STRING,
                        "issued", ReportExpressionAnalyzer.ValueType.DATE),
                Map.of("rate", ReportExpressionAnalyzer.ValueType.NUMBER),
                Map.of("grandTotal",
                        ReportExpressionAnalyzer.ValueType.NUMBER),
                Map.of("grandTotal",
                        ReportExpressionAnalyzer.VariableKind.AGGREGATE));
    }

    private ReportExpressionAnalyzer.Analysis analyze(
            Map<String, Object> expr) {
        return analyzer.analyze(expr, "expression", symbols(),
                new ReportExpressionAnalyzer.Context(false,
                        ReportExpressionAnalyzer.Phase.REPORT));
    }

    @Test
    void nestedExistingFunctionsAnalyzeEvaluateCompile() {
        // AMOUNT_WORDS_VI(ROUND(ABS(amount))) + COALESCE 3 args nested
        // in a conditional: where was this blocked before S15?
        Map<String, Object> words = fn("AMOUNT_WORDS_VI",
                fn("ROUND", fn("ABS", field("amount")), literal(0)));
        assertTrue(analyze(words).valid(), () -> analyze(words).errors().toString());
        assertEquals("Năm nghìn", evaluator.evaluate(words,
                ReportExpressionEvaluator.Context.of(
                        Map.of("amount", new BigDecimal("-5000.4")))));
        assertTrue(compiler.compile(words).contains("amountWordsVi("));

        Map<String, Object> coalesce = fn("COALESCE", field("name"),
                literal(""), literal("—"));
        assertTrue(analyze(coalesce).valid());
        assertEquals("", evaluator.evaluate(coalesce,
                ReportExpressionEvaluator.Context.of(Map.of("name", ""))),
                "COALESCE falls back on null, not empty text");
    }

    @Test
    void textDateMathLogicFunctions() {
        Map<String, Object> label = fn("CONCAT",
                fn("UPPER", fn("TRIM", field("name"))),
                literal(" - "),
                fn("FORMAT_NUMBER", field("amount")));
        assertTrue(analyze(label).valid(), () -> analyze(label).errors().toString());
        assertEquals("GẠCH - 1.250.000", evaluator.evaluate(label,
                ReportExpressionEvaluator.Context.of(Map.of(
                        "name", "  gạch ", "amount", 1250000))));
        assertTrue(compiler.compile(label).contains("concat("));

        assertEquals("gạch", evaluator.evaluate(
                fn("LOWER", literal("GẠCH")),
                ReportExpressionEvaluator.Context.of(Map.of())));
        assertEquals(4, evaluator.evaluate(fn("LENGTH", field("name")),
                ReportExpressionEvaluator.Context.of(
                        Map.of("name", "gạch"))));
        Map<String, Object> issued = Map.of("issued",
                LocalDate.of(2026, 12, 28));
        assertEquals(2026, evaluator.evaluate(fn("YEAR", field("issued")),
                ReportExpressionEvaluator.Context.of(issued)));
        assertEquals(12, evaluator.evaluate(fn("MONTH", field("issued")),
                ReportExpressionEvaluator.Context.of(issued)));
        assertEquals(28, evaluator.evaluate(fn("DAY", field("issued")),
                ReportExpressionEvaluator.Context.of(issued)));
        assertEquals(0, new BigDecimal("2").compareTo((BigDecimal)
                evaluator.evaluate(fn("FLOOR", literal(2.9)),
                        ReportExpressionEvaluator.Context.of(Map.of()))));
        assertEquals(0, new BigDecimal("3").compareTo((BigDecimal)
                evaluator.evaluate(fn("CEIL", literal(2.1)),
                        ReportExpressionEvaluator.Context.of(Map.of()))));
        assertEquals(0, new BigDecimal("1").compareTo((BigDecimal)
                evaluator.evaluate(fn("MOD", literal(7), literal(3)),
                        ReportExpressionEvaluator.Context.of(Map.of()))));
        assertEquals(Boolean.TRUE, evaluator.evaluate(
                fn("IS_NULL", field("name")),
                ReportExpressionEvaluator.Context.of(
                        java.util.Collections.singletonMap("name", null))));
        // Conditional nested inside CONCAT (logic + text).
        Map<String, Object> cond = fn("CONCAT", literal("TT: "),
                Map.of("kind", "CONDITIONAL", "args", List.of(
                        Map.of("kind", "BINARY", "operator", "GT",
                                "args", List.of(field("amount"), literal(0))),
                        literal("còn nợ"), literal("đã trả"))));
        assertTrue(analyze(cond).valid(), () -> analyze(cond).errors().toString());
        assertEquals("TT: còn nợ", evaluator.evaluate(cond,
                ReportExpressionEvaluator.Context.of(Map.of("amount", 5))));
    }

    @Test
    void outsideAllowlistFailsClosedWithPath() {
        for (String bad : List.of("EVAL", "SQL", "EXEC", "URL")) {
            var analysis = analyze(fn(bad, field("amount")));
            assertFalse(analysis.valid(), bad);
            assertTrue(analysis.errors().stream().anyMatch(e ->
                    e.path().equals("expression")), bad);
        }
        assertFalse(analyze(fn("CONCAT", field("name"))).valid(),
                "CONCAT needs >= 2 args");
        assertFalse(analyze(fn("UPPER", field("amount"))).valid(),
                "UPPER on NUMBER");
        assertFalse(analyze(fn("YEAR", field("name"))).valid(),
                "YEAR on STRING");
        assertFalse(analyze(fn("MOD", field("name"), literal(2))).valid(),
                "MOD on STRING");
        // Nested error carries the arg path.
        var nested = analyze(fn("CONCAT", literal("x"),
                fn("UPPER", field("amount"))));
        assertTrue(nested.errors().stream().anyMatch(e ->
                e.path().contains("args[1]")), nested.errors().toString());
        // Aggregate-of-aggregate stays rejected.
        assertFalse(analyze(fn("AMOUNT_WORDS_VI",
                fn("SUM", variable("grandTotal")))).valid());
    }

    @Test
    void amountWordsOnGrandTotalVariable() {
        Map<String, Object> words = fn("CONCAT",
                fn("AMOUNT_WORDS_VI", variable("grandTotal")),
                literal(" đồng"));
        var analysis = analyze(words);
        assertTrue(analysis.valid(), () -> analysis.errors().toString());
        assertTrue(analysis.expressionOnAggregate());
        assertEquals("Bốn triệu không trăm mười sáu nghìn hai trăm đồng",
                evaluator.evaluate(words,
                        new ReportExpressionEvaluator.Context(Map.of(),
                                Map.of(), Map.of("grandTotal",
                                        new BigDecimal("4016200")))));
        String compiled = compiler.compile(words);
        assertTrue(compiled.contains("$V{grandTotal}"), compiled);
        assertTrue(compiled.contains("amountWordsVi("), compiled);
    }

    @Test
    void amountWordsMatchesSharedFixtureWithFrontendPreview()
            throws Exception {
        // One oracle file read by both this test and the FE vitest
        // (messages/amountWordsVi.test.ts): same input, same words.
        String json = java.nio.file.Files.readString(java.nio.file.Path.of(
                "../../../frontend/src/reportdesigner/messages/"
                        + "amountWordsVi.fixture.json"));
        var matcher = java.util.regex.Pattern.compile(
                "\"value\": (-?[0-9.]+),\\s+\"words\": \"([^\"]+)\"")
                .matcher(json);
        int cases = 0;
        while (matcher.find()) {
            cases++;
            assertEquals(matcher.group(2), ReportMath.amountWordsVi(
                    new BigDecimal(matcher.group(1))), matcher.group(1));
        }
        assertTrue(cases >= 25, "fixture cases: " + cases);
        assertEquals(null, ReportMath.amountWordsVi(
                new BigDecimal("1E+18")));
        assertEquals(null, ReportMath.amountWordsVi(
                new BigDecimal("0.12345678901")));
    }

    @Test
    void maskedAmountNeverLeaksThroughWordsOrNewFunctions() {
        var ctx = new ReportExpressionEvaluator.Context(
                Map.of("amount", 4016200, "name", "bí mật"),
                Map.of(), Map.of())
                .withMasked(Set.of("amount", "name"), Set.of());
        for (Map<String, Object> expr : List.of(
                fn("AMOUNT_WORDS_VI", field("amount")),
                fn("CONCAT", fn("UPPER", field("name")), literal("!")),
                fn("IS_NULL", field("amount")),
                fn("LENGTH", field("name")),
                fn("COALESCE", field("amount"), literal(0)),
                Map.of("kind", "CONDITIONAL", "args", List.of(
                        Map.of("kind", "BINARY", "operator", "GT",
                                "args", List.of(field("amount"),
                                        literal(0))),
                        literal("có"), literal("không"))))) {
            assertEquals(ReportExpressionEvaluator.ValueState.MASKED,
                    evaluator.evaluateTyped(expr, ctx).state(),
                    expr.toString());
        }
    }
}
