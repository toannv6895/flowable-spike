package com.example.spike.report;

import com.example.spike.report.api.ReportDatasetContract;
import com.example.spike.report.domain.ReportDatasetGuard;
import com.example.spike.report.domain.ReportExpressionEvaluator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportExpressionAndGuardTest {

    private final ReportExpressionEvaluator evaluator = new ReportExpressionEvaluator();

    private static Map<String, Object> field(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> binary(String op, Map<String, Object> a,
                                              Map<String, Object> b) {
        return Map.of("kind", "BINARY", "operator", op, "args", List.of(a, b));
    }

    @Test
    void moneyArithmeticUsesBigDecimal() {
        Object result = evaluator.evaluate(
                binary("MULTIPLY", field("quantity"), field("unitPrice")),
                ReportExpressionEvaluator.Context.of(
                        Map.of("quantity", 3, "unitPrice", new BigDecimal("150000"))));
        assertEquals(0, new BigDecimal("450000").compareTo((BigDecimal) result));
    }

    @Test
    void divideByZeroReturnsNull() {
        Object result = evaluator.evaluate(
                binary("DIVIDE", field("amount"),
                        Map.of("kind", "LITERAL", "value", 0)),
                ReportExpressionEvaluator.Context.of(Map.of("amount", 10)));
        assertNull(result);
    }

    @Test
    void conditionalAndCoalesce() {
        Map<String, Object> expr = Map.of("kind", "CONDITIONAL", "args", List.of(
                binary("GT", field("amount"), Map.of("kind", "LITERAL", "value", 0)),
                Map.of("kind", "FUNCTION", "function", "COALESCE",
                        "args", List.of(field("note"),
                                Map.of("kind", "LITERAL", "value", "Đã thanh toán"))),
                Map.of("kind", "LITERAL", "value", "Chưa thanh toán")));
        Object result = evaluator.evaluate(expr,
                ReportExpressionEvaluator.Context.of(Map.of("amount", 5)));
        assertEquals("Đã thanh toán", result);
    }

    @Test
    void aggregatePerRowRejected() {
        assertThrows(IllegalStateException.class, () -> evaluator.evaluate(
                Map.of("kind", "FUNCTION", "function", "SUM",
                        "args", List.of(field("amount"))),
                ReportExpressionEvaluator.Context.of(Map.of("amount", 1))));
    }

    @Test
    void guardStripsSensitiveFieldsAndCapsRows() {
        ReportDatasetGuard guard = new ReportDatasetGuard();
        var request = new ReportDatasetContract.ResolveRequest(
                "tenant-a", "invoice", ReportDatasetContract.SourceType.RECORD_TYPE,
                "sales_invoice_line", List.of(), Set.of("itemName", "amount"), 100, 50);
        var dataset = new ReportDatasetContract.ResolvedDataset(
                List.of(Map.of("itemName", "Gạch", "amount", 10, "costPrice", 7)),
                List.of("itemName", "amount", "costPrice"), false);
        var kept = guard.guard(request, dataset);
        assertEquals(List.of("itemName", "amount"), kept.fieldKeys());
        assertFalse(kept.rows().get(0).containsKey("costPrice"));

        var oversized = new ReportDatasetContract.ResolvedDataset(
                java.util.stream.IntStream.range(0, 51)
                        .mapToObj(i -> Map.<String, Object>of("itemName", "x")).toList(),
                List.of("itemName"), false);
        assertThrows(ReportDatasetGuard.RowLimitExceeded.class,
                () -> guard.guard(request, oversized));
    }
}
