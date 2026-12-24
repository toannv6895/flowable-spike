package com.example.spike.expression.domain;

import java.util.Map;
import java.util.Set;

import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.ExpressionException;

/**
 * Danh mục hàm đóng của đặc tả: một nguồn sự thật cho parser (nhận
 * dạng tổng hợp), type-checker (arity/kiểu) và evaluator. Thêm hàm là
 * thay đổi đặc tả + corpus hai phía, không phải tiện tay một lát.
 */
final class FunctionCatalog {

    /** Hàm tổng hợp trên tập con; min/max cũng có dạng vô hướng. */
    static final Set<String> AGGREGATES = Set.of("sum", "count", "avg", "min", "max");

    /** Arity [min, max] của hàm vô hướng; max -1 = không trần. */
    private static final Map<String, int[]> SCALAR_ARITY = Map.ofEntries(
            Map.entry("len", new int[] {1, 1}),
            Map.entry("upper", new int[] {1, 1}),
            Map.entry("lower", new int[] {1, 1}),
            Map.entry("trim", new int[] {1, 1}),
            Map.entry("contains", new int[] {2, 2}),
            Map.entry("startsWith", new int[] {2, 2}),
            Map.entry("endsWith", new int[] {2, 2}),
            Map.entry("round", new int[] {2, 2}),
            Map.entry("abs", new int[] {1, 1}),
            Map.entry("min", new int[] {1, -1}),
            Map.entry("max", new int[] {1, -1}),
            Map.entry("coalesce", new int[] {1, -1}),
            Map.entry("date", new int[] {1, 1}),
            Map.entry("daysBetween", new int[] {2, 2}),
            Map.entry("workingDays", new int[] {2, 3}),
            Map.entry("addDays", new int[] {2, 2}),
            Map.entry("year", new int[] {1, 1}),
            Map.entry("month", new int[] {1, 1}),
            Map.entry("day", new int[] {1, 1}),
            Map.entry("hourIn", new int[] {2, 2}),
            Map.entry("dateOf", new int[] {2, 2}));

    private FunctionCatalog() {
    }

    static boolean isAggregate(String name) {
        return AGGREGATES.contains(name);
    }

    static boolean isScalar(String name) {
        return SCALAR_ARITY.containsKey(name);
    }

    /** Hàm lạ là lỗi rõ; sum/count/avg không có dạng vô hướng. */
    static void requireScalar(String name, int argCount) {
        int[] arity = SCALAR_ARITY.get(name);
        if (arity == null) {
            throw new ExpressionException(ErrorCodes.UNKNOWN_FUNCTION,
                    "Hàm không được phép: " + name, -1);
        }
        if (argCount < arity[0] || (arity[1] >= 0 && argCount > arity[1])) {
            throw Values.typeError("Hàm " + name + " nhận "
                    + (arity[1] == arity[0]
                            ? String.valueOf(arity[0])
                            : "ít nhất " + arity[0])
                    + " tham số, nhận " + argCount);
        }
    }
}
