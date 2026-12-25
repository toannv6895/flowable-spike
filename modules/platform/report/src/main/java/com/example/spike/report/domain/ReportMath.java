package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Runtime helpers referenced by generated Jasper expressions. Generated
 * expressions may only call these allowlisted static methods plus
 * {@code $F{}}/{@code $P{}}/{@code $V{}} references — template authors
 * never inject Java code.
 */
public final class ReportMath {

    private ReportMath() {
    }

    public static BigDecimal add(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return x == null || y == null ? null : x.add(y);
    }

    public static BigDecimal subtract(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return x == null || y == null ? null : x.subtract(y);
    }

    public static BigDecimal multiply(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return x == null || y == null ? null : x.multiply(y);
    }

    /** Division by zero yields null, per the validator contract. */
    public static BigDecimal divide(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return x == null || y == null || y.signum() == 0 ? null
                : x.divide(y, 10, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    public static BigDecimal abs(Object a) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        return x == null ? null : x.abs();
    }

    public static BigDecimal round(Object a, Object scale) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal s = ReportExpressionEvaluator.decimal(scale);
        return x == null ? null : x.setScale(s == null ? 0 : s.intValue(),
                RoundingMode.HALF_UP);
    }

    public static Object coalesce(Object... values) {
        for (Object value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    public static Boolean gt(Object a, Object b) {
        return compare(a, b) != null && compare(a, b) > 0;
    }

    public static Boolean gte(Object a, Object b) {
        return compare(a, b) != null && compare(a, b) >= 0;
    }

    public static Boolean lt(Object a, Object b) {
        return compare(a, b) != null && compare(a, b) < 0;
    }

    public static Boolean lte(Object a, Object b) {
        return compare(a, b) != null && compare(a, b) <= 0;
    }

    public static Boolean eq(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        if (x != null && y != null) {
            return x.compareTo(y) == 0;
        }
        return a == null ? b == null : a.equals(b);
    }

    public static String formatNumber(Object value, String pattern) {
        BigDecimal x = ReportExpressionEvaluator.decimal(value);
        if (x == null) {
            return null;
        }
        DecimalFormat format = new DecimalFormat(
                pattern == null ? "#,##0" : pattern,
                DecimalFormatSymbols.getInstance(Locale.forLanguageTag("vi-VN")));
        return format.format(x);
    }

    private static Integer compare(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return x == null || y == null ? null : x.compareTo(y);
    }
}
