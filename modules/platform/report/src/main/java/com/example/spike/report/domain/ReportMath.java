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

    /**
     * Display ellipsis for a text cell declared wrapMode=ELLIPSIS:
     * one line, truncated with a visible marker instead of a silent
     * cut. Null stays null (blank cell); newlines collapse to a
     * space because the mode is single-line by contract.
     */
    public static String ellipsis(Object value, int maxChars) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).replaceAll("\\s+", " ")
                .trim();
        int limit = Math.max(2, maxChars);
        if (text.codePointCount(0, text.length()) <= limit) {
            return text;
        }
        int end = text.offsetByCodePoints(0, limit - 1);
        return text.substring(0, end).stripTrailing() + "\u2026";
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

    /**
     * Date value for a text field with a date pattern: Jasper
     * only applies the pattern (and the XLSX exporter only
     * writes a real date cell) for java.util.Date, while
     * dataset DATE/DATETIME values arrive as java.time types
     * and would print ISO text ignoring the pattern. Converts
     * java.time, Date and ISO / dd/MM/yyyy strings; anything
     * else renders blank, never raw.
     */
    public static Date toUtilDate(Object value) {
        if (value == null) {
            return null;
        }
        try {
            if (value instanceof Date date) {
                return date;
            }
            if (value instanceof LocalDate date) {
                return Date.from(date.atStartOfDay(REPORT_ZONE)
                        .toInstant());
            }
            if (value instanceof LocalDateTime dateTime) {
                return Date.from(dateTime.atZone(REPORT_ZONE)
                        .toInstant());
            }
            if (value instanceof OffsetDateTime offset) {
                return Date.from(offset.toInstant());
            }
            if (value instanceof Instant instant) {
                return Date.from(instant);
            }
            String text = String.valueOf(value).trim();
            for (String pattern : new String[] {
                    "dd/MM/yyyy HH:mm:ss", "dd/MM/yyyy HH:mm",
                    "dd/MM/yyyy", "yyyy-MM-dd HH:mm:ss",
                    "yyyy-MM-dd HH:mm"}) {
                try {
                    return Date.from(LocalDateTime.parse(text,
                            DateTimeFormatter.ofPattern(pattern))
                            .atZone(REPORT_ZONE).toInstant());
                } catch (RuntimeException notThisPattern) {
                    // Try the next allowlisted shape.
                }
            }
            try {
                return Date.from(LocalDateTime.parse(text)
                        .atZone(REPORT_ZONE).toInstant());
            } catch (RuntimeException notDateTime) {
                return Date.from(LocalDate.parse(text)
                        .atStartOfDay(REPORT_ZONE).toInstant());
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

    private static final String[] DIGITS_VI = {"không", "một", "hai",
            "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"};
    private static final String[] SCALES_VI = {"", " nghìn", " triệu",
            " tỷ", " nghìn tỷ"};

    /**
     * Vietnamese amount in words for hoá đơn/phiếu thu/phiếu chi
     * ("Số tiền viết bằng chữ"): 4016200 -> "Bốn triệu không trăm
     * mười sáu nghìn hai trăm". Null outside |value| < 10^15 or for
     * non-numeric input; fraction digits are read after "phẩy".
     */
    public static String amountWordsVi(Object a) {
        BigDecimal x = ReportExpressionEvaluator.decimal(a);
        if (x == null || !bounded(x)
                || x.abs().compareTo(new BigDecimal("1000000000000000")) >= 0) {
            return null;
        }
        boolean negative = x.signum() < 0;
        BigDecimal abs = x.abs();
        long whole = abs.longValue();
        String fraction = abs.subtract(BigDecimal.valueOf(whole))
                .movePointRight(2).setScale(0, RoundingMode.HALF_UP)
                .toPlainString();
        if (fraction.equals("100")) {
            whole += 1;
            fraction = "0";
        }
        String words = whole == 0 ? DIGITS_VI[0] : readGroupsVi(whole);
        if (!fraction.equals("0")) {
            StringBuilder digits = new StringBuilder();
            String frac = fraction.length() == 1
                    ? "0" + fraction : fraction;
            frac = frac.replaceAll("0+$", "");
            for (char ch : frac.toCharArray()) {
                digits.append(' ').append(DIGITS_VI[ch - '0']);
            }
            words += " phẩy" + digits;
        }
        words = Character.toUpperCase(words.charAt(0))
                + words.substring(1);
        return negative ? "Âm " + words.toLowerCase(java.util.Locale.ROOT)
                : words;
    }

    private static String readGroupsVi(long whole) {
        java.util.List<Integer> groups = new java.util.ArrayList<>();
        long rest = whole;
        while (rest > 0) {
            groups.add((int) (rest % 1000));
            rest /= 1000;
        }
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (int scale = 0; scale < groups.size(); scale++) {
            int group = groups.get(scale);
            if (group == 0) {
                continue;
            }
            boolean higherNonZero = false;
            for (int i = scale + 1; i < groups.size(); i++) {
                higherNonZero |= groups.get(i) != 0;
            }
            parts.add(0, readGroupVi(group, higherNonZero)
                    + SCALES_VI[scale]);
        }
        return String.join(" ", parts);
    }

    private static String readGroupVi(int group, boolean full) {
        int hundreds = group / 100;
        int tens = (group % 100) / 10;
        int ones = group % 10;
        StringBuilder out = new StringBuilder();
        if (hundreds > 0 || full) {
            out.append(DIGITS_VI[hundreds]).append(" trăm");
            if (tens == 0 && ones > 0) {
                out.append(" linh");
            }
        }
        if (tens > 1) {
            out.append(out.length() > 0 ? " " : "")
                    .append(DIGITS_VI[tens]).append(" mươi");
            if (ones == 1) {
                out.append(" mốt");
            } else if (ones == 5) {
                out.append(" lăm");
            } else if (ones > 0) {
                out.append(' ').append(DIGITS_VI[ones]);
            }
        } else if (tens == 1) {
            out.append(out.length() > 0 ? " " : "").append("mười");
            if (ones == 5) {
                out.append(" lăm");
            } else if (ones > 0) {
                out.append(' ').append(DIGITS_VI[ones]);
            }
        } else if (ones > 0 && hundreds == 0 && !full) {
            out.append(DIGITS_VI[ones]);
        } else if (ones > 0) {
            out.append(' ').append(DIGITS_VI[ones]);
        }
        return out.toString().trim();
    }
}
