package com.example.spike.form.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.ExpressionParser;
import tools.jackson.databind.JsonNode;

/**
 * Dispatch biểu thức Page/Form theo {@code expressionSemanticsVersion}
 * của định nghĩa (Robert 30/12/2026): định nghĩa mới mặc định v2 ở
 * designer nhưng backend trước đây luôn đọc v1, nên hàm chỉ-v2 bị từ
 * chối lúc deploy và computed bị tính lại theo ngữ nghĩa v1 lặng lẽ.
 * v1 giữ nguyên {@link SafeExpressionEvaluator}; v2 dùng engine
 * expression dùng chung (decimal chính xác, null lan truyền, kiểu
 * chặt) với biến trần đọc từ ngữ cảnh form như phía frontend.
 */
final class FormExpressions {

    static final String VERSION_FIELD = "expressionSemanticsVersion";

    private static final SafeExpressionEvaluator V1 =
            new SafeExpressionEvaluator();
    private static volatile ExpressionParser parser;
    private static volatile Evaluator evaluator;

    private FormExpressions() {
    }

    /** 2 khi định nghĩa khai v2; mọi giá trị khác là v1 (định nghĩa cũ). */
    static int semanticsVersion(JsonNode definition) {
        JsonNode version = definition == null
                ? null : definition.get(VERSION_FIELD);
        return version != null && version.isIntegralNumber()
                && version.asInt() == 2 ? 2 : 1;
    }

    /** Lỗi cú pháp theo đúng phiên bản ngữ nghĩa; null khi hợp lệ. */
    static String validationError(String expression, int version) {
        if (version != 2) {
            return V1.validationError(expression);
        }
        try {
            parser().parse(expression);
            return null;
        } catch (ExpressionException e) {
            return e.getMessage();
        }
    }

    static boolean isValid(String expression, int version) {
        return validationError(expression, version) == null;
    }

    /**
     * Đánh giá theo phiên bản. Lỗi v2 được bọc lại thành
     * {@link SafeExpressionEvaluator.ExpressionException} để caller giữ
     * nguyên đường xử lý lỗi hiện có.
     */
    static Object evaluate(String expression, Map<String, Object> context,
                           String actor, int version) {
        if (version != 2) {
            return V1.evaluate(expression, context, actor);
        }
        Map<String, Object> record = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> children =
                new LinkedHashMap<>();
        if (context != null) {
            context.forEach((key, value) -> {
                record.put(key, v2Value(value));
                List<Map<String, Object>> rows = childRows(value);
                if (rows != null) {
                    children.put(key, rows);
                }
            });
        }
        EvalContext evalContext = new EvalContext(record, record, actor,
                Instant.now(), ZoneId.of("Asia/Ho_Chi_Minh"), children);
        try {
            return evaluator().evaluate(parser().parse(expression),
                    evalContext);
        } catch (ExpressionException e) {
            throw new SafeExpressionEvaluator.ExpressionException(
                    e.getMessage());
        }
    }

    /** Double từ JSON thành BigDecimal qua chuỗi, không qua float nhị phân. */
    private static Object v2Value(Object value) {
        if (value instanceof Double d) {
            return Double.isFinite(d) ? new BigDecimal(String.valueOf(d)) : null;
        }
        if (value instanceof Float f) {
            return Float.isFinite(f) ? new BigDecimal(String.valueOf(f)) : null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), v2Value(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            list.forEach(item -> out.add(v2Value(item)));
            return out;
        }
        return value;
    }

    /** Dòng con cho aggregate v2: list of map, giá trị đã chuẩn hoá v2. */
    private static List<Map<String, Object>> childRows(Object value) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                return null;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            map.forEach((k, v) -> row.put(String.valueOf(k), v2Value(v)));
            rows.add(row);
        }
        return rows;
    }

    private static ExpressionParser parser() {
        ExpressionParser local = parser;
        if (local == null) {
            synchronized (FormExpressions.class) {
                local = parser;
                if (local == null) {
                    local = ExpressionParser.create();
                    parser = local;
                }
            }
        }
        return local;
    }

    private static Evaluator evaluator() {
        Evaluator local = evaluator;
        if (local == null) {
            synchronized (FormExpressions.class) {
                local = evaluator;
                if (local == null) {
                    local = Evaluator.create();
                    evaluator = local;
                }
            }
        }
        return local;
    }
}
