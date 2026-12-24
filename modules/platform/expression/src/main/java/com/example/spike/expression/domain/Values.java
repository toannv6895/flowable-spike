package com.example.spike.expression.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Map;

import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.ExpressionException;

/**
 * Quy tắc giá trị dùng chung của evaluator: chuẩn hoá decimal, ép kiểu
 * đầu vào nghiêm ngặt (không float, không chuỗi-số ngầm), so sánh
 * chuỗi theo code point sau NFC. Một chỗ duy nhất định nghĩa các quy
 * tắc này để type-checker/evaluator/hash không trôi nhau.
 */
final class Values {

    /** Chia/avg làm tròn HALF_UP tới 10 chữ số thập phân rồi rút gọn. */
    static final int DIVISION_SCALE = 10;

    private Values() {
    }

    static ExpressionException error(String code, String message) {
        return new ExpressionException(code, message, -1);
    }

    static ExpressionException typeError(String message) {
        return error(ErrorCodes.TYPE_ERROR, message);
    }

    static ExpressionException evalError(String message) {
        return error(ErrorCodes.EVAL_ERROR, message);
    }

    /** Rút gọn scale; 0 luôn là {@link BigDecimal#ZERO} (không -0, không 0E-10). */
    static BigDecimal normalize(BigDecimal value) {
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return value.stripTrailingZeros();
    }

    static BigDecimal divide(BigDecimal left, BigDecimal right) {
        return normalize(left.divide(right, DIVISION_SCALE, RoundingMode.HALF_UP));
    }

    static String typeName(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof BigDecimal) {
            return "số";
        }
        if (value instanceof String) {
            return "chuỗi";
        }
        if (value instanceof Boolean) {
            return "đúng/sai";
        }
        if (value instanceof LocalDate) {
            return "ngày";
        }
        if (value instanceof Instant) {
            return "thời điểm";
        }
        if (value instanceof Map) {
            return "bản ghi liên kết";
        }
        return value.getClass().getSimpleName();
    }

    /**
     * Ép một giá trị ngữ cảnh về miền giá trị biểu thức. Số nguyên
     * (Integer/Long/...) thành BigDecimal; float/double bị từ chối vì
     * đã mất chính xác trước khi tới đây; chuỗi giữ nguyên chuỗi kể cả
     * khi trông như số (kiểu chặt: {@code '1' == 1} là false, module
     * sở hữu schema phải chuyển decimal dạng chuỗi thành BigDecimal
     * theo FieldDef trước khi dựng EvalContext).
     */
    static Object coerce(Object value, String where) {
        if (value == null || value instanceof BigDecimal
                || value instanceof String || value instanceof Boolean
                || value instanceof LocalDate || value instanceof Instant
                || value instanceof Map) {
            return value;
        }
        if (value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        if (value instanceof ZonedDateTime zoned) {
            return zoned.toInstant();
        }
        throw evalError("Giá trị " + where + " có kiểu không được hỗ trợ: "
                + typeName(value) + " (decimal phải là BigDecimal, không float)");
    }

    static BigDecimal requireDecimal(Object value, String where) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        throw evalError(where + ": cần số, nhận " + typeName(value));
    }

    static String requireString(Object value, String where) {
        if (value instanceof String string) {
            return string;
        }
        throw evalError(where + ": cần chuỗi, nhận " + typeName(value));
    }

    static Boolean requireBoolean(Object value, String where) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        throw evalError(where + ": cần đúng/sai, nhận " + typeName(value));
    }

    static LocalDate requireDate(Object value, String where) {
        if (value instanceof LocalDate date) {
            return date;
        }
        throw evalError(where + ": cần ngày, nhận " + typeName(value));
    }

    static Instant requireInstant(Object value, String where) {
        if (value instanceof Instant instant) {
            return instant;
        }
        throw evalError(where + ": cần thời điểm, nhận " + typeName(value));
    }

    static String nfc(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC);
    }

    /**
     * So sánh chuỗi theo code point (không collation, không thứ tự
     * UTF-16 code unit) trên dạng NFC. Thứ tự sắp xếp tiếng Việt
     * người dùng thấy là quyết định riêng chờ chốt (cổng E2); so sánh
     * trong biểu thức cố định code point để hai phía khớp nhau.
     */
    static int compareStrings(String left, String right) {
        int[] a = nfc(left).codePoints().toArray();
        int[] b = nfc(right).codePoints().toArray();
        int common = Math.min(a.length, b.length);
        for (int i = 0; i < common; i++) {
            if (a[i] != b[i]) {
                return Integer.compare(a[i], b[i]);
            }
        }
        return Integer.compare(a.length, b.length);
    }

    static boolean stringsEqual(String left, String right) {
        return nfc(left).equals(nfc(right));
    }

    /** Bằng nhau kiểu chặt: khác kiểu là false, không ép ngầm. */
    static boolean valuesEqual(Object left, Object right) {
        if (left == null || right == null) {
            return left == null && right == null;
        }
        if (left instanceof BigDecimal a && right instanceof BigDecimal b) {
            return a.compareTo(b) == 0;
        }
        if (left instanceof String a && right instanceof String b) {
            return stringsEqual(a, b);
        }
        if (left.getClass() != right.getClass()) {
            return false;
        }
        return left.equals(right);
    }

    /**
     * So sánh thứ tự cho số/chuỗi/ngày/thời điểm cùng kiểu; cặp khác
     * không có thứ tự và là lỗi, không trả false im lặng.
     */
    static int compareOrdered(Object left, Object right, String where) {
        if (left instanceof BigDecimal a && right instanceof BigDecimal b) {
            return a.compareTo(b);
        }
        if (left instanceof String a && right instanceof String b) {
            return compareStrings(a, b);
        }
        if (left instanceof LocalDate a && right instanceof LocalDate b) {
            return a.compareTo(b);
        }
        if (left instanceof Instant a && right instanceof Instant b) {
            return a.compareTo(b);
        }
        throw evalError(where + ": không so sánh thứ tự được "
                + typeName(left) + " với " + typeName(right));
    }

    /** Số nguyên trong khoảng cho round/addDays; thập phân là lỗi. */
    static int requireInt(BigDecimal value, int min, int max, String where) {
        BigDecimal stripped = normalize(value);
        if (stripped.scale() > 0) {
            throw evalError(where + ": cần số nguyên, nhận " + stripped.toPlainString());
        }
        final long asLong;
        try {
            asLong = stripped.longValueExact();
        } catch (ArithmeticException e) {
            throw evalError(where + ": số nguyên ngoài khoảng cho phép");
        }
        if (asLong < min || asLong > max) {
            throw evalError(where + ": cần số nguyên từ " + min + " tới " + max);
        }
        return (int) asLong;
    }
}
