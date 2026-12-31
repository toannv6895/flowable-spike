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

    /**
     * printWhen truthiness (QA28-C-4): the designer Fx editor
     * produces CONDITIONAL branches as string literals
     * ("Đạt"/"Chưa đạt", "true"/"false"), and a bare field or
     * number printWhen is not a Boolean either. Jasper casts the
     * printWhen result to Boolean, so every authored printWhen
     * is lowered through this coercion instead of crashing the
     * fill with ClassCastException. Boolean as-is, number != 0,
     * string "true"/"1"/"yes"/"có"/"đạt"/"hiện" true,
     * "false"/"0"/"no"/"không"/"chưa đạt"/"ẩn"/empty false, any
     * other non-empty string true, null false.
     */
    public static Boolean truthy(Object value) {
        if (value == null) {
            return Boolean.FALSE;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0;
        }
        String text = String.valueOf(value).trim()
                .toLowerCase(java.util.Locale.ROOT);
        return switch (text) {
            case "", "false", "0", "no", "không", "khong",
                    "chưa đạt", "chua dat", "ẩn", "an", "hide" ->
                    Boolean.FALSE;
            default -> Boolean.TRUE;
        };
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

    /**
     * Fraction scale a numeric pattern displays, or null when the
     * pattern is not numeric (date/text). Percent patterns display
     * value x 100, so the raw-value scale is frac + 2 (per-mille
     * + 3). Single source for the accounting contract: detail
     * lines round HALF_UP at this scale and a SUM footer adds the
     * rounded lines, never the raw values (Robert ugly round 2:
     * lines 0,02+0,02+0,02 beside a 0,04/0,05 raw total).
     */
    public static Integer patternScale(String pattern) {
        if (pattern == null) {
            return null;
        }
        String p = pattern.trim();
        if (!p.startsWith("#") && !p.startsWith("0")) {
            return null;
        }
        String unquoted = p.replaceAll("'[^']*'", "")
                .replaceAll("\"[^\"]*\"", "");
        int dot = unquoted.indexOf('.');
        int frac = 0;
        if (dot >= 0) {
            for (int i = dot + 1; i < unquoted.length(); i++) {
                char c = unquoted.charAt(i);
                if (c == '#' || c == '0') {
                    frac++;
                } else {
                    break;
                }
            }
        }
        int scale = frac;
        if (unquoted.contains("%")) {
            scale += 2;
        } else if (unquoted.contains("\u2030")) {
            scale += 3;
        }
        return scale;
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

    /**
     * PARITY28-B BREAK_TOKEN: insert zero-width break
     * opportunities inside tokens longer than {@code chars} so
     * the renderer wraps inside the token instead of clipping
     * it. Words at or under the limit are untouched; no
     * character is added to the visible text.
     */
    public static String breakToken(Object value, int chars) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        int limit = Math.max(2, chars);
        StringBuilder out = new StringBuilder(text.length() + 8);
        int run = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                run = 0;
                out.append(c);
                continue;
            }
            if (run >= limit) {
                out.append('\u200b');
                run = 0;
            }
            out.append(c);
            run++;
        }
        return out.toString();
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

    private static final String[] WORD_DIGITS = {"không", "một", "hai",
            "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"};
    private static final String[] WORD_SCALES = {"", "nghìn", "triệu",
            "tỷ", "nghìn tỷ", "triệu tỷ"};

    /**
     * Số tiền viết bằng chữ (tiếng Việt) cho hoá đơn/phiếu thu/chi/
     * giấy báo nợ: AMOUNT_WORDS_VI(tổng) rồi designer thêm đơn vị tiền (đồng/USD...) nếu cần.
     * Oracle mẫu người dùng 2026-12-26: 4.016.200 -> "Bốn triệu
     * không trăm mười sáu nghìn hai trăm"; 27.500.000 -> "Hai mươi
     * bảy triệu năm trăm nghìn". Nhóm 3 chữ số, "lẻ" cho hàng chục
     * trống, "lăm"/"mốt" theo quy ước đọc tiền. Phần thập phân đọc
     * sau "phẩy" từng chữ số. Ngoài 10^18 hoặc không phải số -> null
     * (ô trống) thay vì chữ sai trên chứng từ.
     */
    public static String amountWordsVi(Object value) {
        BigDecimal x = ReportExpressionEvaluator.decimal(value);
        if (x == null) {
            return null;
        }
        x = x.stripTrailingZeros();
        if (x.precision() - x.scale() > 18 || x.scale() > 10) {
            return null;
        }
        if (x.signum() == 0) {
            return "Không";
        }
        StringBuilder out = new StringBuilder();
        if (x.signum() < 0) {
            out.append("Âm ");
            x = x.negate();
        }
        java.math.BigInteger whole = x.toBigInteger();
        String words = whole.signum() == 0 ? "không"
                : readGroups(whole);
        out.append(words);
        BigDecimal fraction = x.subtract(new BigDecimal(whole));
        if (fraction.signum() > 0) {
            String digits = fraction.stripTrailingZeros()
                    .toPlainString().substring(2);
            out.append(" phẩy");
            for (char c : digits.toCharArray()) {
                out.append(' ').append(WORD_DIGITS[c - '0']);
            }
        }
        String text = out.toString();
        return text.startsWith("Âm ") ? text
                : Character.toUpperCase(text.charAt(0))
                        + text.substring(1);
    }

    private static String readGroups(java.math.BigInteger whole) {
        java.util.List<Integer> groups = new java.util.ArrayList<>();
        java.math.BigInteger rest = whole;
        java.math.BigInteger thousand =
                java.math.BigInteger.valueOf(1000);
        while (rest.signum() > 0) {
            groups.add(rest.mod(thousand).intValue());
            rest = rest.divide(thousand);
        }
        StringBuilder out = new StringBuilder();
        for (int i = groups.size() - 1; i >= 0; i--) {
            int group = groups.get(i);
            if (group == 0) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            boolean leading = i == groups.size() - 1;
            out.append(readGroup(group, !leading));
            if (!WORD_SCALES[i].isEmpty()) {
                out.append(' ').append(WORD_SCALES[i]);
            }
        }
        return out.toString();
    }

    private static String readGroup(int group, boolean fullHundreds) {
        int hundreds = group / 100;
        int tens = (group % 100) / 10;
        int ones = group % 10;
        StringBuilder out = new StringBuilder();
        if (hundreds > 0 || fullHundreds) {
            out.append(WORD_DIGITS[hundreds]).append(" trăm");
        }
        if (tens == 0) {
            if (ones > 0) {
                if (out.length() > 0) {
                    out.append(" lẻ ");
                }
                out.append(WORD_DIGITS[ones]);
            }
            return out.toString();
        }
        if (out.length() > 0) {
            out.append(' ');
        }
        if (tens == 1) {
            out.append("mười");
        } else {
            out.append(WORD_DIGITS[tens]).append(" mươi");
        }
        if (ones == 1 && tens > 1) {
            out.append(" mốt");
        } else if (ones == 5) {
            out.append(" lăm");
        } else if (ones > 0) {
            out.append(' ').append(WORD_DIGITS[ones]);
        }
        return out.toString();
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
        // Excel/Bold-style #,##0" đ" quotes literals with double
        // quotes; DecimalFormat only honours single quotes and
        // would print the double quotes (PAIRED28-C1).
        // "[Red]" is a colour directive, not DecimalFormat
        // syntax: the conditional-style clone carries the red,
        // the pattern must not print the token (F-minor C S5).
        String safePattern = pattern == null ? "#,##0"
                : pattern.replace("[Red]", "")
                        .replace('"', '\'');
        DecimalFormat format = new DecimalFormat(
                safePattern,
                DecimalFormatSymbols.getInstance(Locale.forLanguageTag("vi-VN")));
        // HALF_UP everywhere: DecimalFormat defaults to
        // HALF_EVEN, which disagreed with FE/Pageless preview.
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(x);
    }

    public static final Set<String> DATE_PATTERNS = Set.of(
            "dd/MM/yyyy", "dd/MM/yyyy HH:mm", "dd/MM/yyyy HH:mm:ss",
            "yyyy-MM-dd", "HH:mm", "HH:mm:ss", "dd-MM-yyyy",
            "dd-MM-yyyy HH:mm", "yyyy/MM/dd", "MM/dd/yyyy",
            "dd/MM/yy", "dd.MM.yyyy");
    public static final ZoneId DEFAULT_ZONE =
            ZoneId.of("Asia/Ho_Chi_Minh");
    private static final ZoneId REPORT_ZONE = DEFAULT_ZONE;

    /** Report timezone: definition.timezone when valid, else the
     *  product default. One semantics everywhere (robert4):
     *  Instant/offset values convert into this zone, naive
     *  date-times are wall time in this zone, DATE is the
     *  calendar date in this zone. */
    public static ZoneId zoneOf(Object timezone) {
        if (timezone == null) {
            return DEFAULT_ZONE;
        }
        try {
            return ZoneId.of(String.valueOf(timezone).trim());
        } catch (RuntimeException invalid) {
            return DEFAULT_ZONE;
        }
    }

    public static ZoneId zoneOfDefinition(
            java.util.Map<String, Object> definition) {
        return definition == null ? DEFAULT_ZONE
                : zoneOf(definition.get("timezone"));
    }

    /**
     * DATE_TIME element formatting. Only allowlisted patterns reach
     * the formatter (the validator enforces the same list); values
     * may be java.time, java.util.Date or ISO strings from the
     * record store. Unparseable values render blank, never raw.
     */
    public static String formatDateTime(Object value, String pattern) {
        return formatDateTime(value, pattern, null);
    }

    public static String formatDateTime(Object value, String pattern,
            String timezone) {
        ZoneId zone = zoneOf(timezone);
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
                return formatter.format(offset.atZoneSameInstant(zone));
            }
            if (value instanceof Instant instant) {
                return formatter.format(instant.atZone(zone));
            }
            if (value instanceof Date date) {
                return formatter.format(
                        date.toInstant().atZone(zone));
            }
            String text = String.valueOf(value).trim();
            try {
                return formatter.format(OffsetDateTime.parse(text)
                        .atZoneSameInstant(zone));
            } catch (RuntimeException notOffset) {
                // Naive text is wall time in the report zone.
            }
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
        return toUtilDate(value, null);
    }

    public static Date toUtilDate(Object value, String timezone) {
        ZoneId zone = zoneOf(timezone);
        if (value == null) {
            return null;
        }
        try {
            if (value instanceof Date date) {
                return date;
            }
            if (value instanceof LocalDate date) {
                return Date.from(date.atStartOfDay(zone)
                        .toInstant());
            }
            if (value instanceof LocalDateTime dateTime) {
                return Date.from(dateTime.atZone(zone)
                        .toInstant());
            }
            if (value instanceof OffsetDateTime offset) {
                return Date.from(offset.toInstant());
            }
            if (value instanceof Instant instant) {
                return Date.from(instant);
            }
            String text = String.valueOf(value).trim();
            try {
                return Date.from(OffsetDateTime.parse(text)
                        .toInstant());
            } catch (RuntimeException notOffset) {
                // Naive text below is wall time in the report zone.
            }
            for (String pattern : new String[] {
                    "dd/MM/yyyy HH:mm:ss", "dd/MM/yyyy HH:mm",
                    "dd/MM/yyyy", "yyyy-MM-dd HH:mm:ss",
                    "yyyy-MM-dd HH:mm"}) {
                try {
                    return Date.from(LocalDateTime.parse(text,
                            DateTimeFormatter.ofPattern(pattern))
                            .atZone(zone).toInstant());
                } catch (RuntimeException notThisPattern) {
                    // Try the next allowlisted shape.
                }
            }
            try {
                return Date.from(LocalDateTime.parse(text)
                        .atZone(zone).toInstant());
            } catch (RuntimeException notDateTime) {
                return Date.from(LocalDate.parse(text)
                        .atStartOfDay(zone).toInstant());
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
