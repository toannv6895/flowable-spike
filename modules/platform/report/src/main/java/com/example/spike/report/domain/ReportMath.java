package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;
import java.util.Set;

/**
 * Runtime helpers referenced by generated Jasper expressions. Generated
 * expressions may only call these allowlisted static methods plus
 * {@code $F{}}/{@code $P{}}/{@code $V{}} references — template authors
 * never inject Java code.
 */
public final class ReportMath {

    /** ROUND scale clamp: money/percent need at most a few digits. */
    static final int MIN_ROUND_SCALE = -6;
    static final int MAX_ROUND_SCALE = 10;
    /** Operands/results beyond this precision are refused (null). */
    static final int MAX_PRECISION = 100;
    static final int MAX_ABS_SCALE = 100;

    private ReportMath() {
    }

    private static boolean bounded(BigDecimal value) {
        return value != null && value.precision() <= MAX_PRECISION
                && Math.abs(value.scale()) <= MAX_ABS_SCALE;
    }

    private static BigDecimal boundedResult(BigDecimal value) {
        return bounded(value) ? value : null;
    }

    public static BigDecimal add(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return !bounded(x) || !bounded(y) ? null
                : boundedResult(x.add(y));
    }

    public static BigDecimal subtract(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return !bounded(x) || !bounded(y) ? null
                : boundedResult(x.subtract(y));
    }

    public static BigDecimal multiply(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return !bounded(x) || !bounded(y) ? null
                : boundedResult(x.multiply(y));
    }

    /** Division by zero yields null, per the validator contract. */
    public static BigDecimal divide(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return !bounded(x) || !bounded(y) || y.signum() == 0 ? null
                : boundedResult(x.divide(y, 10, RoundingMode.HALF_UP)
                        .stripTrailingZeros());
    }

    public static BigDecimal abs(Object a) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        return x == null ? null : x.abs();
    }

    public static BigDecimal round(Object a, Object scale) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal s = ReportExpressionEvaluator.decimal(scale);
        if (!bounded(x)) {
            return null;
        }
        // Unclamped scale is a CPU/memory bomb: setScale(100_000_000)
        // materialises a hundred million digits (QA 2026-12-25: 80s).
        int wanted = s == null ? 0 : s.intValue();
        int clamped = Math.max(MIN_ROUND_SCALE,
                Math.min(MAX_ROUND_SCALE, wanted));
        return x.setScale(clamped, RoundingMode.HALF_UP);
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
        if (!bounded(x)) {
            // DecimalFormat expands 1E+1000000 into a million digits;
            // engineering notation stays short, absurd precision is
            // refused instead of printed.
            return x.precision() <= MAX_PRECISION
                    ? x.stripTrailingZeros().toEngineeringString()
                    : null;
        }
        DecimalFormat format = new DecimalFormat(
                pattern == null ? "#,##0" : pattern,
                DecimalFormatSymbols.getInstance(Locale.forLanguageTag("vi-VN")));
        return format.format(x);
    }

    private static final Set<String> DATE_PATTERNS = Set.of(
            "dd/MM/yyyy", "dd/MM/yyyy HH:mm", "dd/MM/yyyy HH:mm:ss",
            "yyyy-MM-dd", "HH:mm");
    private static final ZoneId REPORT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /**
     * DATE_TIME element formatting. Only allowlisted patterns reach
     * the formatter (the validator enforces the same list); values
     * may be java.time, java.util.Date or ISO strings from the
     * record store. Unparseable values render blank, never raw.
     */
    public static String formatDateTime(Object value, String pattern) {
        if (value == null) {
            return null;
        }
        String safePattern = DATE_PATTERNS.contains(pattern)
                ? pattern : "dd/MM/yyyy HH:mm";
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern(
                safePattern, Locale.forLanguageTag("vi-VN"));
        try {
            if (value instanceof LocalDateTime dateTime) {
                return formatter.format(dateTime);
            }
            if (value instanceof LocalDate date) {
                return formatter.format(date.atStartOfDay());
            }
            if (value instanceof OffsetDateTime offset) {
                return formatter.format(offset.atZoneSameInstant(REPORT_ZONE));
            }
            if (value instanceof Instant instant) {
                return formatter.format(instant.atZone(REPORT_ZONE));
            }
            if (value instanceof Date date) {
                return formatter.format(
                        date.toInstant().atZone(REPORT_ZONE));
            }
            String text = String.valueOf(value).trim();
            try {
                return formatter.format(LocalDateTime.parse(text));
            } catch (RuntimeException notDateTime) {
                return formatter.format(LocalDate.parse(text).atStartOfDay());
            }
        } catch (RuntimeException unparseable) {
            return null;
        }
    }

    /** CHECKBOX element: checked box only for a true boolean value. */
    public static String checkboxText(Object value, String label) {
        boolean checked = Boolean.TRUE.equals(value)
                || "true".equalsIgnoreCase(String.valueOf(value));
        String box = checked ? "\u2611" : "\u2610";
        return label == null || label.isEmpty() ? box : box + " " + label;
    }

    private static Integer compare(Object a, Object b) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        BigDecimal y = ReportExpressionEvaluator.decimal(b);
        return x == null || y == null ? null : x.compareTo(y);
    }
}
