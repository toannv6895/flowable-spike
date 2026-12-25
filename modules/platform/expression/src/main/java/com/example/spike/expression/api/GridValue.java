package com.example.spike.expression.api;

import java.math.BigDecimal;

/**
 * Giá trị ô của grid formula: kiểu đóng, lỗi là giá trị có type lan
 * truyền (không ném exception giữa chừng, không biến thành 0/rỗng).
 * {@code Null} khác chuỗi rỗng, khác 0, khác false — không coercion
 * ngầm text sang số. Tiền là amount + currency + scale tường minh;
 * số thập phân luôn {@link BigDecimal} phía server, không float.
 */
public sealed interface GridValue {

    record Num(BigDecimal value) implements GridValue {
    }

    record Money(BigDecimal amount, String currency, int scale)
            implements GridValue {
    }

    record Str(String value) implements GridValue {
    }

    record Bool(boolean value) implements GridValue {
    }

    record Null() implements GridValue {
    }

    /** Lỗi có type, vd {@code #DIV/0!}, {@code #REF!}, {@code #VALUE!}. */
    record Err(String code, String message) implements GridValue {
    }

    GridValue NULL = new Null();

    static GridValue num(BigDecimal value) {
        return value == null ? NULL : new Num(value);
    }

    static GridValue err(String code, String message) {
        return new Err(code, message);
    }

    default boolean isError() {
        return this instanceof Err;
    }

    default boolean isNull() {
        return this instanceof Null;
    }
}
