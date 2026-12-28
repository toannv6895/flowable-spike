package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Locale;

/**
 * Runtime helpers for the S15 scalar functions (text/date/math/logic)
 * referenced by generated Jasper expressions, beside {@link ReportMath}.
 * Only these allowlisted static methods are reachable from the AST;
 * template authors never inject Java, SQL or a URL. Null in, null out
 * (except IS_NULL); unparseable or oversized input yields null instead
 * of a wrong value on a printed document.
 */
public final class ReportExpressionFunctions {

    /** CONCAT result cap: a label, not a document dump. */
    static final int MAX_CONCAT_LENGTH = 10_000;
    private static final ZoneId REPORT_ZONE =
            ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Locale VI = Locale.forLanguageTag("vi-VN");

    private ReportExpressionFunctions() {
    }

    /** CONCAT(a, b, ...): null parts read as empty, like a label. */
    public static String concat(Object... values) {
        if (values == null) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            out.append(String.valueOf(value));
            if (out.length() > MAX_CONCAT_LENGTH) {
                return null;
            }
        }
        return out.toString();
    }

    public static String upper(Object value) {
        return value == null ? null
                : String.valueOf(value).toUpperCase(VI);
    }

    public static String lower(Object value) {
        return value == null ? null
                : String.valueOf(value).toLowerCase(VI);
    }

    public static String trim(Object value) {
        return value == null ? null : String.valueOf(value).strip();
    }

    /** Character count (code points), so Vietnamese text counts right. */
    public static Integer length(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.codePointCount(0, text.length());
    }

    public static Integer year(Object value) {
        LocalDate date = toLocalDate(value);
        return date == null ? null : date.getYear();
    }

    public static Integer month(Object value) {
        LocalDate date = toLocalDate(value);
        return date == null ? null : date.getMonthValue();
    }

    public static Integer day(Object value) {
        LocalDate date = toLocalDate(value);
        return date == null ? null : date.getDayOfMonth();
    }

    public static BigDecimal floor(Object value) {
        BigDecimal x = bounded(value);
        return x == null ? null : x.setScale(0, RoundingMode.FLOOR);
    }

    public static BigDecimal ceil(Object value) {
        BigDecimal x = bounded(value);
        return x == null ? null : x.setScale(0, RoundingMode.CEILING);
    }

    /** MOD(a, b): remainder; division by zero yields null. */
    public static BigDecimal mod(Object a, Object b) {
        BigDecimal x = bounded(a);
        BigDecimal y = bounded(b);
        return x == null || y == null || y.signum() == 0 ? null
                : x.remainder(y);
    }

    public static Boolean isNull(Object value) {
        return value == null;
    }

    private static BigDecimal bounded(Object value) {
        BigDecimal x = ReportExpressionEvaluator.decimal(value);
        return x == null || x.precision() > ReportMath.MAX_PRECISION
                || Math.abs(x.scale()) > ReportMath.MAX_ABS_SCALE
                ? null : x;
    }

    private static LocalDate toLocalDate(Object value) {
        if (value == null) {
            return null;
        }
        try {
            if (value instanceof LocalDate date) {
                return date;
            }
            if (value instanceof LocalDateTime dateTime) {
                return dateTime.toLocalDate();
            }
            if (value instanceof OffsetDateTime offset) {
                return offset.atZoneSameInstant(REPORT_ZONE)
                        .toLocalDate();
            }
            if (value instanceof Instant instant) {
                return instant.atZone(REPORT_ZONE).toLocalDate();
            }
            if (value instanceof Date date) {
                return date.toInstant().atZone(REPORT_ZONE)
                        .toLocalDate();
            }
            String text = String.valueOf(value).trim();
            if (text.length() > 64) {
                return null;
            }
            try {
                return LocalDate.parse(text);
            } catch (RuntimeException notDate) {
                return LocalDateTime.parse(text).toLocalDate();
            }
        } catch (RuntimeException unparseable) {
            return null;
        }
    }
}
