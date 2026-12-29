package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Aggregate semantics shared by every non-Jasper compute path
 * (final totals, Pageless footer totals) so they agree with the
 * Jasper variable calculation the PDF/XLSX print path adopts
 * (CalculationEnum DISTINCT_COUNT / STANDARD_DEVIATION /
 * VARIANCE, already a dependency — no new library).
 *
 * <p>Oracle (hand-computed, locked by tests): null values are
 * skipped; COUNT counts non-null values of any type;
 * DISTINCT_COUNT counts distinct non-null values (numeric
 * equality by value, so 1.0 and 1.00 are one; text "1" is not
 * the number 1); SUM/COUNT/DISTINCT_COUNT of nothing are 0;
 * AVERAGE/MIN/MAX/VARIANCE/STDDEV of nothing are null (no
 * observation is not zero). VARIANCE and STDDEV are the
 * population forms Jasper computes (divide by n, not n-1):
 * [2,4,4,4,5,5,7,9] has variance 4 and stddev 2; a single
 * observation has variance and stddev 0. Non-numeric values are
 * skipped by the numeric aggregates, never coerced from text.
 *
 * <p>Masking is the caller's gate: a masked/sensitive argument
 * must refuse or null before values reach here, because even a
 * distinct count over masked values is an inference oracle.
 */
public final class ReportAggregateMath {

    public static final Set<String> AGGREGATES = Set.of(
            "SUM", "COUNT", "AVERAGE", "MIN", "MAX",
            "DISTINCT_COUNT", "STDDEV", "VARIANCE");

    private ReportAggregateMath() {
    }

    public static boolean isAggregate(String function) {
        return function != null && AGGREGATES.contains(function);
    }

    /** Aggregates whose empty result prints as 0, not blank. */
    public static boolean zeroWhenEmpty(String function) {
        return "SUM".equals(function) || "COUNT".equals(function)
                || "DISTINCT_COUNT".equals(function);
    }

    /**
     * Folds row values (nulls allowed) into the aggregate result,
     * or null when the aggregate has no observation. Unknown
     * functions fail closed.
     */
    public static BigDecimal compute(String function,
                                     List<?> values) {
        if (!isAggregate(function)) {
            throw new IllegalArgumentException(
                    "Hàm tổng hợp không hỗ trợ: " + function);
        }
        List<Object> present = new ArrayList<>();
        if (values != null) {
            for (Object value : values) {
                if (value != null) {
                    present.add(value);
                }
            }
        }
        if ("COUNT".equals(function)) {
            return BigDecimal.valueOf(present.size());
        }
        if ("DISTINCT_COUNT".equals(function)) {
            Set<String> distinct = new LinkedHashSet<>();
            present.forEach(value -> distinct.add(canonical(value)));
            return BigDecimal.valueOf(distinct.size());
        }
        List<BigDecimal> numbers = new ArrayList<>();
        for (Object value : present) {
            if (value instanceof Number number) {
                numbers.add(new BigDecimal(number.toString()));
            }
        }
        if (numbers.isEmpty()) {
            return "SUM".equals(function) ? BigDecimal.ZERO : null;
        }
        BigDecimal sum = numbers.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return switch (function) {
            case "SUM" -> sum;
            case "AVERAGE" -> sum.divide(
                    BigDecimal.valueOf(numbers.size()),
                    MathContext.DECIMAL64);
            case "MIN" -> numbers.stream()
                    .min(BigDecimal::compareTo).orElse(null);
            case "MAX" -> numbers.stream()
                    .max(BigDecimal::compareTo).orElse(null);
            case "VARIANCE" -> variance(numbers, sum);
            case "STDDEV" -> variance(numbers, sum)
                    .sqrt(MathContext.DECIMAL64);
            default -> throw new IllegalArgumentException(
                    "Hàm tổng hợp không hỗ trợ: " + function);
        };
    }

    /** Population variance, two-pass for numeric stability. */
    private static BigDecimal variance(List<BigDecimal> numbers,
                                       BigDecimal sum) {
        BigDecimal mean = sum.divide(
                BigDecimal.valueOf(numbers.size()),
                MathContext.DECIMAL64);
        BigDecimal squared = BigDecimal.ZERO;
        for (BigDecimal number : numbers) {
            BigDecimal delta = number.subtract(mean);
            squared = squared.add(delta.multiply(delta));
        }
        return squared.divide(
                BigDecimal.valueOf(numbers.size()),
                MathContext.DECIMAL64);
    }

    /** Distinct key: numeric by value, other types by class+text. */
    public static String canonical(Object value) {
        if (value instanceof Number number) {
            BigDecimal decimal = new BigDecimal(number.toString());
            return "N:" + (decimal.signum() == 0 ? "0"
                    : decimal.stripTrailingZeros().toPlainString());
        }
        return value.getClass().getName() + ":" + value;
    }
}
