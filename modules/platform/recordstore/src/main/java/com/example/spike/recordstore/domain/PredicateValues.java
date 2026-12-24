package com.example.spike.recordstore.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import com.example.spike.recordmodel.api.FieldDef;

/**
 * Ép kiểu giá trị predicate theo kiểu lưu trữ của trường — một
 * nguồn duy nhất cho validator publish, biên dịch SQL (bind param)
 * và evaluator Java, để ba đường không lệch ngữ nghĩa. Số thập
 * phân giữ dạng chuỗi/BigDecimal, không float (như QueryCompiler).
 * Ép không được trả {@code null} = không khớp (fail-closed), trừ
 * validator dùng {@link #coercible} để chặn ngay khi publish.
 */
final class PredicateValues {

    private PredicateValues() {
    }

    static boolean coercible(FieldDef field, Object value) {
        return coerce(field, value) != null;
    }

    /** Giá trị bind/so sánh đã ép kiểu, {@code null} nếu không ép được. */
    static Object coerce(FieldDef field, Object value) {
        if (value == null) {
            return null;
        }
        return switch (FieldTypes.storageKind(field)) {
            case NUMERIC -> numeric(value);
            case BOOLEAN -> bool(value);
            case DATE -> date(value);
            case TIMESTAMP -> timestamp(value);
            case TEXT, OTHER -> text(value);
        };
    }

    private static Object numeric(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Double || value instanceof Float) {
            return null;
        }
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.longValue());
        }
        if (value instanceof String text) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static Object bool(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text
                && (text.equalsIgnoreCase("true")
                        || text.equalsIgnoreCase("false"))) {
            return Boolean.valueOf(text);
        }
        return null;
    }

    /** Ngày ở mốc nửa đêm UTC, khớp slot prom_ts và safe_date. */
    private static Object date(Object value) {
        try {
            LocalDate date = value instanceof LocalDate local ? local
                    : LocalDate.parse(value.toString().trim());
            return date.atStartOfDay(ZoneOffset.UTC).toOffsetDateTime();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Object timestamp(Object value) {
        try {
            if (value instanceof OffsetDateTime odt) {
                return odt;
            }
            if (value instanceof Instant instant) {
                return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
            }
            String text = value.toString().trim();
            try {
                return OffsetDateTime.parse(text);
            } catch (RuntimeException ignored) {
                return OffsetDateTime.ofInstant(
                        Instant.parse(text), ZoneOffset.UTC);
            }
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Object text(Object value) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof java.util.UUID uuid) {
            return uuid.toString();
        }
        return null;
    }

    /** So sánh hai giá trị đã ép cùng kiểu; null nếu không so được. */
    static Integer compare(Object left, Object right) {
        if (left == null || right == null) {
            return null;
        }
        if (left instanceof BigDecimal a && right instanceof BigDecimal b) {
            return a.compareTo(b);
        }
        if (left instanceof OffsetDateTime a
                && right instanceof OffsetDateTime b) {
            return a.compareTo(b);
        }
        if (left instanceof String a && right instanceof String b) {
            return a.compareTo(b);
        }
        if (left instanceof Boolean a && right instanceof Boolean b) {
            return a.equals(b) ? 0 : null;
        }
        return null;
    }
}
