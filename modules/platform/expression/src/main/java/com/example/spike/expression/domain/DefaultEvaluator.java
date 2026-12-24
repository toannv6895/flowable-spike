package com.example.spike.expression.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.Map;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionException;

/**
 * Evaluator phía server, ngữ nghĩa v2 (docs/expression-spec.md):
 * decimal chính xác BigDecimal, null lan truyền + logic Kleene, kiểu
 * chặt, tổng hợp bỏ qua null. Kết quả chỉ là BigDecimal/String/
 * Boolean/LocalDate/Instant/null — decimal đã chuẩn hoá scale.
 *
 * <p>Ngữ cảnh phải vật chất hoá đủ trường (null tường minh): trường
 * vắng mặt là {@code EXPRESSION_UNKNOWN_FIELD}, không tự thành null.
 * Reference một cấp cần giá trị đích đã nạp dạng Map; chuỗi UUID chưa
 * nạp là lỗi rõ. Tập con lấy từ {@code childCollections}; vắng mặt là
 * lỗi, rỗng là danh sách rỗng.</p>
 */
public final class DefaultEvaluator implements Evaluator {

    @Override
    public Object evaluate(ExpressionAst ast, EvalContext context, CostLimits limits) {
        if (ast == null || context == null) {
            throw Values.evalError("Thiếu AST hoặc ngữ cảnh đánh giá");
        }
        CostLimits effective = limits == null ? CostLimits.DEFAULT : limits;
        Run run = new Run(context, effective);
        run.checkShape(ast, 0);
        return run.eval(ast, null);
    }

    private static final class Run {

        private final EvalContext context;
        private final CostLimits limits;
        private int nodes;
        private long aggregateElements;

        Run(EvalContext context, CostLimits limits) {
            this.context = context;
            this.limits = limits;
        }

        /** AST dựng tay cũng phải qua trần nút/sâu như AST từ parser. */
        void checkShape(ExpressionAst node, int depth) {
            nodes++;
            if (nodes > limits.maxNodes() || depth > limits.maxDepth()) {
                throw new ExpressionException(ErrorCodes.COST_LIMIT_EXCEEDED,
                        "Biểu thức vượt trần chi phí", -1);
            }
            switch (node) {
                case ExpressionAst.Unary unary -> checkShape(unary.operand(), depth + 1);
                case ExpressionAst.Binary binary -> {
                    checkShape(binary.left(), depth + 1);
                    checkShape(binary.right(), depth + 1);
                }
                case ExpressionAst.Conditional conditional -> {
                    checkShape(conditional.condition(), depth + 1);
                    checkShape(conditional.whenTrue(), depth + 1);
                    checkShape(conditional.whenFalse(), depth + 1);
                }
                case ExpressionAst.Call call ->
                        call.args().forEach(arg -> checkShape(arg, depth + 1));
                case ExpressionAst.Aggregate aggregate -> {
                    if (aggregate.projection() != null) {
                        checkShape(aggregate.projection(), depth + 1);
                    }
                    if (aggregate.filter() != null) {
                        checkShape(aggregate.filter(), depth + 1);
                    }
                }
                default -> {
                    // Literal/FieldRef/ContextRef: lá.
                }
            }
        }

        /**
         * @param child phần tử tập con đang chiếu/lọc, null ở cấp bản ghi;
         *              tên trần tra trong child trước và duy nhất ở đó,
         *              giá trị ngoài lấy qua $record.
         */
        Object eval(ExpressionAst node, Map<String, Object> child) {
            return switch (node) {
                case ExpressionAst.Literal literal -> literal(literal);
                case ExpressionAst.FieldRef ref -> fieldRef(ref, child);
                case ExpressionAst.ContextRef ref -> contextRef(ref);
                case ExpressionAst.Unary unary -> unary(unary, child);
                case ExpressionAst.Binary binary -> binary(binary, child);
                case ExpressionAst.Conditional conditional ->
                        conditional(conditional, child);
                case ExpressionAst.Call call -> call(call, child);
                case ExpressionAst.Aggregate aggregate -> aggregate(aggregate, child);
            };
        }

        private Object literal(ExpressionAst.Literal literal) {
            return switch (literal.type()) {
                case DECIMAL -> {
                    try {
                        yield Values.normalize(new BigDecimal(literal.value()));
                    } catch (RuntimeException e) {
                        throw Values.evalError("Số không hợp lệ: " + literal.value());
                    }
                }
                case STRING -> literal.value();
                case BOOLEAN -> Boolean.valueOf(literal.value());
                case NULL -> null;
                default -> throw Values.evalError(
                        "Literal không được hỗ trợ: " + literal.type());
            };
        }

        private Object fieldRef(ExpressionAst.FieldRef ref,
                                Map<String, Object> child) {
            List<String> path = ref.path();
            if (path.isEmpty() || path.size() > 2) {
                throw new ExpressionException(ErrorCodes.REFERENCE_TOO_DEEP,
                        "Tham chiếu sâu hơn một cấp: " + String.join(".", path), -1);
            }
            if (child != null) {
                if (path.size() == 2) {
                    throw new ExpressionException(ErrorCodes.REFERENCE_TOO_DEEP,
                            "Trong tổng hợp chỉ tham chiếu trường phần tử: "
                                    + String.join(".", path), -1);
                }
                return lookup(child, path.get(0), path.get(0));
            }
            return recordField(context.record(), path);
        }

        private Object recordField(Map<String, Object> record, List<String> path) {
            Object head = lookup(record, path.get(0), path.get(0));
            if (path.size() == 1) {
                if (head instanceof List) {
                    throw Values.evalError("Tập con " + path.get(0)
                            + " chỉ dùng trong hàm tổng hợp");
                }
                if (head instanceof Map) {
                    throw Values.evalError("Reference " + path.get(0)
                            + " phải chỉ định trường đích");
                }
                return Values.coerce(head, "trường " + path.get(0));
            }
            if (head == null) {
                return null;
            }
            if (!(head instanceof Map<?, ?> target)) {
                throw Values.evalError("Trường " + path.get(0)
                        + " chưa được nạp bản ghi đích để đọc "
                        + String.join(".", path));
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> targetMap = (Map<String, Object>) target;
            return lookup(targetMap, path.get(1), String.join(".", path));
        }

        private Object lookup(Map<String, Object> map, String field, String label) {
            if (!map.containsKey(field)) {
                throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                        "Trường không tồn tại: " + label, -1);
            }
            return Values.coerce(map.get(field), "trường " + label);
        }

        private Object contextRef(ExpressionAst.ContextRef ref) {
            List<String> path = ref.path();
            return switch (ref.name()) {
                case "$record" -> contextRecord(context.record(), ref, path);
                case "$input" -> contextRecord(context.input(), ref, path);
                case "$currentUser" -> {
                    if (path.isEmpty()
                            || (path.size() == 1 && path.get(0).equals("id"))) {
                        yield context.currentUserId();
                    }
                    throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                            "$currentUser chỉ có trường id", -1);
                }
                case "$now" -> {
                    if (!path.isEmpty()) {
                        throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                                "$now không có trường con", -1);
                    }
                    yield context.now();
                }
                case "$balanceBefore", "$balanceAfter", "$delta" -> {
                    if (!path.isEmpty()) {
                        throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                                ref.name() + " không có trường con", -1);
                    }
                    String key = ref.name().substring(1);
                    if (!context.variables().containsKey(key)) {
                        throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                                "Biến ngữ cảnh không tồn tại: " + ref.name(),
                                -1);
                    }
                    yield Values.coerce(context.variables().get(key),
                            ref.name());
                }
                case "$target", "$source", "$item" -> {
                    Object holder = context.variables()
                            .get(ref.name().substring(1));
                    if (!(holder instanceof Map<?, ?>)) {
                        throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                                "Biến ngữ cảnh không tồn tại: " + ref.name(),
                                -1);
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> map = (Map<String, Object>) holder;
                    yield contextRecord(map, ref, path);
                }
                default -> throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                        "Biến ngữ cảnh không tồn tại: " + ref.name(), -1);
            };
        }

        private Object contextRecord(Map<String, Object> record,
                                     ExpressionAst.ContextRef ref,
                                     List<String> path) {
            if (path.isEmpty()) {
                throw Values.evalError(ref.name() + " phải chỉ định trường");
            }
            if (path.size() > 2) {
                throw new ExpressionException(ErrorCodes.REFERENCE_TOO_DEEP,
                        "Tham chiếu sâu hơn một cấp: " + ref.name() + "."
                                + String.join(".", path), -1);
            }
            return recordField(record, path);
        }

        private Object unary(ExpressionAst.Unary unary, Map<String, Object> child) {
            Object operand = eval(unary.operand(), child);
            if (operand == null) {
                return null;
            }
            return switch (unary.op()) {
                case NEGATE -> Values.normalize(
                        Values.requireDecimal(operand, "Toán tử -").negate());
                case NOT -> !Values.requireBoolean(operand, "Toán tử !");
            };
        }

        private Object binary(ExpressionAst.Binary binary,
                              Map<String, Object> child) {
            // Kleene rút gọn: false && x = false, true || x = true mà
            // không tính x (type-checker vẫn bắt lỗi tĩnh trong x).
            if (binary.op() == ExpressionAst.BinaryOp.AND
                    || binary.op() == ExpressionAst.BinaryOp.OR) {
                return logic(binary, child);
            }
            Object left = eval(binary.left(), child);
            Object right = eval(binary.right(), child);
            return switch (binary.op()) {
                case ADD -> add(left, right);
                case CONCAT -> concat(left, right);
                case SUBTRACT, MULTIPLY, DIVIDE, MODULO ->
                        arithmetic(binary.op(), left, right);
                case EQ -> Values.valuesEqual(left, right);
                case NE -> !Values.valuesEqual(left, right);
                case LT, LTE, GT, GTE -> ordered(binary.op(), left, right);
                case AND, OR -> throw new IllegalStateException("đã xử lý ở logic()");
            };
        }

        private Object logic(ExpressionAst.Binary binary,
                             Map<String, Object> child) {
            boolean and = binary.op() == ExpressionAst.BinaryOp.AND;
            Object left = eval(binary.left(), child);
            if (left != null) {
                boolean leftBool = Values.requireBoolean(left,
                        and ? "Logic &&" : "Logic ||");
                if (and && !leftBool) {
                    return Boolean.FALSE;
                }
                if (!and && leftBool) {
                    return Boolean.TRUE;
                }
            }
            Object right = eval(binary.right(), child);
            if (right != null) {
                boolean rightBool = Values.requireBoolean(right,
                        and ? "Logic &&" : "Logic ||");
                if (and && !rightBool) {
                    return Boolean.FALSE;
                }
                if (!and && rightBool) {
                    return Boolean.TRUE;
                }
                if (left != null) {
                    return rightBool;
                }
            }
            return null;
        }

        private Object add(Object left, Object right) {
            if (left instanceof String || right instanceof String) {
                return concat(left, right);
            }
            return arithmetic(ExpressionAst.BinaryOp.ADD, left, right);
        }

        private Object concat(Object left, Object right) {
            if (left == null || right == null) {
                // null + chuỗi = null; null + số cũng null qua arithmetic,
                // nhưng một phía chuỗi một phía số là lỗi kể cả khi phía
                // còn lại null thì không còn bằng chứng kiểu: giữ null.
                if (left == null && right == null) {
                    return null;
                }
                Object other = left == null ? right : left;
                if (other instanceof String || other instanceof BigDecimal) {
                    return null;
                }
                throw Values.evalError("Phép +: cần số hoặc chuỗi, nhận "
                        + Values.typeName(other));
            }
            return Values.requireString(left, "Phép +")
                    + Values.requireString(right, "Phép +");
        }

        private Object arithmetic(ExpressionAst.BinaryOp op,
                                  Object left, Object right) {
            if (left == null || right == null) {
                Object other = left == null ? right : left;
                if (other != null && !(other instanceof BigDecimal)) {
                    throw Values.evalError("Phép " + symbol(op)
                            + ": cần số, nhận " + Values.typeName(other));
                }
                return null;
            }
            BigDecimal a = Values.requireDecimal(left, "Phép " + symbol(op));
            BigDecimal b = Values.requireDecimal(right, "Phép " + symbol(op));
            return switch (op) {
                case ADD -> Values.normalize(a.add(b));
                case SUBTRACT -> Values.normalize(a.subtract(b));
                case MULTIPLY -> Values.normalize(a.multiply(b));
                case DIVIDE -> b.signum() == 0 ? null : Values.divide(a, b);
                case MODULO -> b.signum() == 0 ? null
                        : Values.normalize(a.remainder(b));
                default -> throw new IllegalStateException("không phải số học: " + op);
            };
        }

        private String symbol(ExpressionAst.BinaryOp op) {
            return switch (op) {
                case ADD, CONCAT -> "+";
                case SUBTRACT -> "-";
                case MULTIPLY -> "*";
                case DIVIDE -> "/";
                case MODULO -> "%";
                default -> op.name();
            };
        }

        private Object ordered(ExpressionAst.BinaryOp op,
                               Object left, Object right) {
            if (left == null || right == null) {
                return null;
            }
            int cmp = Values.compareOrdered(left, right, "Phép so sánh");
            return switch (op) {
                case LT -> cmp < 0;
                case LTE -> cmp <= 0;
                case GT -> cmp > 0;
                case GTE -> cmp >= 0;
                default -> throw new IllegalStateException("không phải thứ tự: " + op);
            };
        }

        private Object conditional(ExpressionAst.Conditional conditional,
                                   Map<String, Object> child) {
            Object condition = eval(conditional.condition(), child);
            if (condition == null) {
                return null;
            }
            boolean branch = Values.requireBoolean(condition, "Điều kiện ?:");
            return eval(branch ? conditional.whenTrue()
                    : conditional.whenFalse(), child);
        }

        private Object aggregate(ExpressionAst.Aggregate aggregate,
                                 Map<String, Object> child) {
            if (child != null) {
                throw Values.evalError("Không lồng hàm tổng hợp trong tổng hợp");
            }
            String name = aggregate.collection();
            List<Map<String, Object>> elements =
                    context.childCollections().get(name);
            if (elements == null) {
                throw new ExpressionException(ErrorCodes.UNKNOWN_FIELD,
                        "Tập con không tồn tại: " + name, -1);
            }
            aggregateElements += elements.size();
            if (aggregateElements > limits.maxAggregateElements()) {
                throw new ExpressionException(ErrorCodes.COST_LIMIT_EXCEEDED,
                        "Tổng hợp vượt trần " + limits.maxAggregateElements()
                                + " phần tử", -1);
            }
            String function = aggregate.function();
            if (aggregate.projection() == null && !function.equals("count")) {
                throw Values.typeError("Hàm " + function
                        + " trên tập con cần biểu thức chiếu");
            }
            if (!FunctionCatalog.isAggregate(function)) {
                throw new ExpressionException(ErrorCodes.UNKNOWN_FUNCTION,
                        "Hàm không được phép: " + function, -1);
            }
            BigDecimal sum = BigDecimal.ZERO;
            long counted = 0;
            Object extreme = null;
            for (Map<String, Object> element : elements) {
                if (aggregate.filter() != null) {
                    Object keep = eval(aggregate.filter(), element);
                    if (keep == null) {
                        continue;
                    }
                    if (!Values.requireBoolean(keep, "Điều kiện lọc tổng hợp")) {
                        continue;
                    }
                }
                if (aggregate.projection() == null) {
                    counted++;
                    continue;
                }
                Object value = eval(aggregate.projection(), element);
                if (value == null) {
                    continue;
                }
                counted++;
                switch (function) {
                    case "count" -> {
                        // Chỉ đếm phần tử chiếu ra khác null.
                    }
                    case "sum", "avg" -> sum = sum.add(Values.requireDecimal(
                            value, "Hàm " + function));
                    case "min", "max" -> {
                        if (!(value instanceof BigDecimal)
                                && !(value instanceof LocalDate)
                                && !(value instanceof Instant)) {
                            throw Values.evalError("Hàm " + function
                                    + ": cần số/ngày/thời điểm, nhận "
                                    + Values.typeName(value));
                        }
                        if (extreme == null) {
                            extreme = value;
                        } else {
                            int cmp = Values.compareOrdered(value, extreme,
                                    "Hàm " + function);
                            if (function.equals("min") ? cmp < 0 : cmp > 0) {
                                extreme = value;
                            }
                        }
                    }
                    default -> throw new IllegalStateException(function);
                }
            }
            return switch (function) {
                case "count" -> BigDecimal.valueOf(counted);
                case "sum" -> Values.normalize(sum);
                case "avg" -> counted == 0 ? null
                        : Values.divide(sum, BigDecimal.valueOf(counted));
                case "min", "max" -> extreme instanceof BigDecimal decimal
                        ? Values.normalize(decimal) : extreme;
                default -> throw new IllegalStateException(function);
            };
        }

        private Object call(ExpressionAst.Call call, Map<String, Object> child) {
            String name = call.function();
            List<ExpressionAst> argNodes = call.args();
            FunctionCatalog.requireScalar(name, argNodes.size());
            // coalesce lười: dừng ở giá trị khác null đầu tiên.
            if (name.equals("coalesce")) {
                for (ExpressionAst arg : argNodes) {
                    Object value = eval(arg, child);
                    if (value != null) {
                        return value;
                    }
                }
                return null;
            }
            List<Object> args = argNodes.stream()
                    .map(arg -> eval(arg, child)).toList();
            if (name.equals("min") || name.equals("max")) {
                return scalarExtreme(name, args);
            }
            // Hàm còn lại: null lan truyền.
            if (args.stream().anyMatch(arg -> arg == null)) {
                return null;
            }
            return switch (name) {
                case "len" -> {
                    String text = Values.nfc(
                            Values.requireString(args.get(0), "Hàm len"));
                    yield BigDecimal.valueOf(
                            text.codePointCount(0, text.length()));
                }
                case "upper" -> Values.requireString(args.get(0), "Hàm upper")
                        .toUpperCase(Locale.ROOT);
                case "lower" -> Values.requireString(args.get(0), "Hàm lower")
                        .toLowerCase(Locale.ROOT);
                case "trim" -> Values.requireString(args.get(0), "Hàm trim").strip();
                case "contains" -> Values.nfc(
                        Values.requireString(args.get(0), "Hàm contains"))
                        .contains(Values.nfc(
                                Values.requireString(args.get(1), "Hàm contains")));
                case "startsWith" -> Values.nfc(
                        Values.requireString(args.get(0), "Hàm startsWith"))
                        .startsWith(Values.nfc(
                                Values.requireString(args.get(1), "Hàm startsWith")));
                case "endsWith" -> Values.nfc(
                        Values.requireString(args.get(0), "Hàm endsWith"))
                        .endsWith(Values.nfc(
                                Values.requireString(args.get(1), "Hàm endsWith")));
                case "round" -> Values.normalize(Values.requireDecimal(
                        args.get(0), "Hàm round").setScale(
                        Values.requireInt(Values.requireDecimal(args.get(1),
                                "Hàm round"), -10, 30, "Hàm round"),
                        RoundingMode.HALF_UP));
                case "abs" -> Values.normalize(
                        Values.requireDecimal(args.get(0), "Hàm abs").abs());
                case "date" -> parseDate(
                        Values.requireString(args.get(0), "Hàm date"));
                case "daysBetween" -> BigDecimal.valueOf(ChronoUnit.DAYS.between(
                        Values.requireDate(args.get(0), "Hàm daysBetween"),
                        Values.requireDate(args.get(1), "Hàm daysBetween")));
                case "workingDays" -> workingDays(args);
                case "addDays" -> addDays(args);
                case "year" -> BigDecimal.valueOf(
                        Values.requireDate(args.get(0), "Hàm year").getYear());
                case "month" -> BigDecimal.valueOf(
                        Values.requireDate(args.get(0), "Hàm month").getMonthValue());
                case "day" -> BigDecimal.valueOf(
                        Values.requireDate(args.get(0), "Hàm day").getDayOfMonth());
                case "hourIn" -> BigDecimal.valueOf(Values.requireInstant(
                        args.get(0), "Hàm hourIn")
                        .atZone(zone(args.get(1), "Hàm hourIn")).getHour());
                case "dateOf" -> Values.requireInstant(args.get(0), "Hàm dateOf")
                        .atZone(zone(args.get(1), "Hàm dateOf")).toLocalDate();
                default -> throw new ExpressionException(
                        ErrorCodes.UNKNOWN_FUNCTION,
                        "Hàm không được phép: " + name, -1);
            };
        }

        private Object scalarExtreme(String name, List<Object> args) {
            Object extreme = null;
            for (Object value : args) {
                if (value == null) {
                    continue;
                }
                if (!(value instanceof BigDecimal)
                        && !(value instanceof LocalDate)
                        && !(value instanceof Instant)) {
                    throw Values.evalError("Hàm " + name
                            + ": cần số/ngày/thời điểm, nhận "
                            + Values.typeName(value));
                }
                if (extreme == null) {
                    extreme = value;
                } else {
                    int cmp = Values.compareOrdered(value, extreme, "Hàm " + name);
                    if (name.equals("min") ? cmp < 0 : cmp > 0) {
                        extreme = value;
                    }
                }
            }
            return extreme instanceof BigDecimal decimal
                    ? Values.normalize(decimal) : extreme;
        }

        private LocalDate parseDate(String text) {
            try {
                return LocalDate.parse(text);
            } catch (DateTimeParseException e) {
                throw Values.evalError("Ngày không hợp lệ (cần YYYY-MM-DD): " + text);
            }
        }

        /**
         * Số ngày làm việc (thứ Hai–thứ Sáu) trong khoảng đóng
         * [from, to]; tham số thứ ba tuỳ chọn là danh sách ngày lễ
         * cấu hình ở định nghĩa, dạng chuỗi ISO cách nhau dấu phẩy
         * (vd {@code '2027-01-01,2027-04-30'}), ngày lễ rơi cuối
         * tuần không trừ hai lần. {@code to < from} cho số âm đối
         * xứng để guard/computed phía trên chặn khoảng ngược.
         * Trần 3660 ngày giữ chi phí đánh giá bị chặn.
         */
        private BigDecimal workingDays(List<Object> args) {
            LocalDate from = Values.requireDate(args.get(0),
                    "Hàm workingDays");
            LocalDate to = Values.requireDate(args.get(1),
                    "Hàm workingDays");
            Set<LocalDate> holidays = new HashSet<>();
            if (args.size() > 2) {
                String text = Values.requireString(args.get(2),
                        "Hàm workingDays");
                for (String part : text.split(",")) {
                    String item = part.trim();
                    if (!item.isEmpty()) {
                        holidays.add(parseDate(item));
                    }
                }
            }
            long span = ChronoUnit.DAYS.between(from, to);
            if (Math.abs(span) > 3660) {
                throw Values.evalError(
                        "Hàm workingDays: khoảng ngày vượt 3660 ngày");
            }
            if (span < 0) {
                return workingDays(List.of(to, from,
                        args.size() > 2 ? args.get(2) : ""))
                        .negate();
            }
            long count = 0;
            for (LocalDate day = from; !day.isAfter(to);
                    day = day.plusDays(1)) {
                int dow = day.getDayOfWeek().getValue();
                if (dow <= 5 && !holidays.contains(day)) {
                    count++;
                }
            }
            return BigDecimal.valueOf(count);
        }

        private LocalDate addDays(List<Object> args) {
            LocalDate date = Values.requireDate(args.get(0), "Hàm addDays");
            int days = Values.requireInt(
                    Values.requireDecimal(args.get(1), "Hàm addDays"),
                    -365_000, 365_000, "Hàm addDays");
            try {
                return date.plusDays(days);
            } catch (DateTimeException e) {
                throw Values.evalError("Ngày kết quả ngoài khoảng hỗ trợ");
            }
        }

        private ZoneId zone(Object arg, String where) {
            String name = Values.requireString(arg, where);
            try {
                return ZoneId.of(name);
            } catch (DateTimeException e) {
                throw Values.evalError("Múi giờ không hợp lệ: " + name);
            }
        }
    }
}
