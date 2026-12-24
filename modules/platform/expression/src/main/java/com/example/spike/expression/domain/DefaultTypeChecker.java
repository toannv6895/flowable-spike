package com.example.spike.expression.domain;

import java.time.ZoneId;
import java.util.List;

import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.SchemaView;
import com.example.spike.expression.api.TypeChecker;

/**
 * Type-check theo {@link SchemaView}. Mọi kiểu đều nullable (null lan
 * truyền lúc chạy) nên checker kiểm họ kiểu, không kiểm nullability:
 * {@code null} hợp với mọi vị trí, {@code UNKNOWN} (trường legacy
 * không kiểu) được dung thứ và cho kết quả UNKNOWN/BOOLEAN tuỳ toán
 * tử — evaluator vẫn nghiêm ngặt lúc chạy.
 *
 * <p>Trong chiếu/lọc của tổng hợp, tên trần là trường của phần tử tập
 * con; giá trị ngoài lấy qua {@code $record.<trường>}. Không lồng
 * tổng hợp trong tổng hợp.</p>
 */
public final class DefaultTypeChecker implements TypeChecker {

    @Override
    public ExprType check(ExpressionAst ast, SchemaView schema) {
        if (ast == null || schema == null) {
            throw Values.typeError("Thiếu AST hoặc schema để kiểm kiểu");
        }
        return new Checker(schema, null).typeOf(ast);
    }

    /** {@code collection} khác null khi đang trong chiếu/lọc tổng hợp. */
    private record Checker(SchemaView schema, String collection) {

        ExprType typeOf(ExpressionAst node) {
            return switch (node) {
                case ExpressionAst.Literal literal -> literal.type();
                case ExpressionAst.FieldRef ref -> fieldRef(ref);
                case ExpressionAst.ContextRef ref -> contextRef(ref);
                case ExpressionAst.Unary unary -> unary(unary);
                case ExpressionAst.Binary binary -> binary(binary);
                case ExpressionAst.Conditional conditional -> conditional(conditional);
                case ExpressionAst.Call call -> call(call);
                case ExpressionAst.Aggregate aggregate -> aggregate(aggregate);
            };
        }

        private ExpressionException error(String code, String message) {
            return new ExpressionException(code, message, -1);
        }

        private ExprType fieldRef(ExpressionAst.FieldRef ref) {
            List<String> path = ref.path();
            if (path.isEmpty() || path.size() > 2) {
                throw error(ErrorCodes.REFERENCE_TOO_DEEP,
                        "Tham chiếu sâu hơn một cấp: " + String.join(".", path));
            }
            if (collection != null) {
                if (path.size() == 2) {
                    throw error(ErrorCodes.REFERENCE_TOO_DEEP,
                            "Trong tổng hợp chỉ tham chiếu trường phần tử, "
                                    + "không qua reference: " + String.join(".", path));
                }
                return schema.childFieldType(collection, path.get(0))
                        .orElseThrow(() -> error(ErrorCodes.UNKNOWN_FIELD,
                                "Trường không tồn tại trong tập con "
                                        + collection + ": " + path.get(0)));
            }
            return recordField(path);
        }

        private ExprType recordField(List<String> path) {
            String head = path.get(0);
            ExprType headType = schema.fieldType(head)
                    .orElseThrow(() -> error(ErrorCodes.UNKNOWN_FIELD,
                            "Trường không tồn tại: " + head));
            if (path.size() == 1) {
                if (headType == ExprType.CHILD_COLLECTION) {
                    throw Values.typeError("Tập con " + head
                            + " chỉ dùng trong hàm tổng hợp");
                }
                if (headType == ExprType.REFERENCE) {
                    throw Values.typeError("Reference " + head
                            + " phải chỉ định trường đích, ví dụ " + head + ".name");
                }
                return headType;
            }
            if (headType == ExprType.CHILD_COLLECTION) {
                throw Values.typeError("Trường tập con " + String.join(".", path)
                        + " chỉ dùng trong hàm tổng hợp");
            }
            if (headType != ExprType.REFERENCE && headType != ExprType.UNKNOWN) {
                throw Values.typeError("Trường " + head
                        + " không phải reference, không truy cập "
                        + String.join(".", path) + " được");
            }
            return schema.referenceFieldType(head, path.get(1))
                    .orElseThrow(() -> error(ErrorCodes.UNKNOWN_FIELD,
                            "Trường không tồn tại: " + String.join(".", path)));
        }

        private ExprType contextRef(ExpressionAst.ContextRef ref) {
            List<String> path = ref.path();
            return switch (ref.name()) {
                case "$record", "$input" -> {
                    if (path.isEmpty()) {
                        throw Values.typeError(ref.name()
                                + " phải chỉ định trường, ví dụ " + ref.name() + ".amount");
                    }
                    if (path.size() > 2) {
                        throw error(ErrorCodes.REFERENCE_TOO_DEEP,
                                "Tham chiếu sâu hơn một cấp: " + ref.name()
                                        + "." + String.join(".", path));
                    }
                    yield recordField(path);
                }
                case "$currentUser" -> {
                    if (path.isEmpty()
                            || (path.size() == 1 && path.get(0).equals("id"))) {
                        yield ExprType.STRING;
                    }
                    throw error(ErrorCodes.UNKNOWN_FIELD,
                            "$currentUser chỉ có trường id");
                }
                case "$now" -> {
                    if (!path.isEmpty()) {
                        throw error(ErrorCodes.UNKNOWN_FIELD,
                                "$now không có trường con");
                    }
                    yield ExprType.DATETIME;
                }
                case "$balanceBefore", "$balanceAfter", "$delta" -> {
                    if (!path.isEmpty()) {
                        throw error(ErrorCodes.UNKNOWN_FIELD,
                                ref.name() + " không có trường con");
                    }
                    yield ExprType.DECIMAL;
                }
                case "$target", "$source", "$item" -> {
                    // Schema đang kiểm là loại của đích/nguồn/phần tử
                    // trong ngữ cảnh đó (validator GĐ3 truyền đúng
                    // schema), nên tra trường như $record.
                    if (path.isEmpty()) {
                        throw Values.typeError(ref.name()
                                + " phải chỉ định trường, ví dụ "
                                + ref.name() + ".amount");
                    }
                    if (path.size() > 2) {
                        throw error(ErrorCodes.REFERENCE_TOO_DEEP,
                                "Tham chiếu sâu hơn một cấp: " + ref.name()
                                        + "." + String.join(".", path));
                    }
                    yield recordField(path);
                }
                default -> throw error(ErrorCodes.UNKNOWN_FIELD,
                        "Biến ngữ cảnh không tồn tại: " + ref.name());
            };
        }

        private ExprType unary(ExpressionAst.Unary unary) {
            ExprType operand = typeOf(unary.operand());
            return switch (unary.op()) {
                case NEGATE -> {
                    require(operand, "Toán tử -", ExprType.DECIMAL);
                    yield operand == ExprType.NULL ? ExprType.NULL : ExprType.DECIMAL;
                }
                case NOT -> {
                    require(operand, "Toán tử !", ExprType.BOOLEAN);
                    yield ExprType.BOOLEAN;
                }
            };
        }

        private ExprType binary(ExpressionAst.Binary binary) {
            ExprType left = typeOf(binary.left());
            ExprType right = typeOf(binary.right());
            return switch (binary.op()) {
                case ADD -> {
                    if (isStringLike(left) && isStringLike(right)
                            && left != ExprType.ENUM && right != ExprType.ENUM) {
                        yield ExprType.STRING;
                    }
                    if (left == ExprType.NULL && isStringLike(right)
                            && right != ExprType.ENUM) {
                        yield ExprType.STRING;
                    }
                    if (right == ExprType.NULL && isStringLike(left)
                            && left != ExprType.ENUM) {
                        yield ExprType.STRING;
                    }
                    require(left, "Phép +", ExprType.DECIMAL);
                    require(right, "Phép +", ExprType.DECIMAL);
                    yield numericResult(left, right);
                }
                case CONCAT -> {
                    require(left, "Nối chuỗi", ExprType.STRING);
                    require(right, "Nối chuỗi", ExprType.STRING);
                    yield ExprType.STRING;
                }
                case SUBTRACT, MULTIPLY, DIVIDE, MODULO -> {
                    String where = "Phép " + symbol(binary.op());
                    require(left, where, ExprType.DECIMAL);
                    require(right, where, ExprType.DECIMAL);
                    yield numericResult(left, right);
                }
                case EQ, NE -> ExprType.BOOLEAN;
                case LT, LTE, GT, GTE -> {
                    requireOrdered(left, right, symbol(binary.op()));
                    yield ExprType.BOOLEAN;
                }
                case AND, OR -> {
                    require(left, "Logic " + symbol(binary.op()), ExprType.BOOLEAN);
                    require(right, "Logic " + symbol(binary.op()), ExprType.BOOLEAN);
                    yield ExprType.BOOLEAN;
                }
            };
        }

        private String symbol(ExpressionAst.BinaryOp op) {
            return switch (op) {
                case ADD, CONCAT -> "+";
                case SUBTRACT -> "-";
                case MULTIPLY -> "*";
                case DIVIDE -> "/";
                case MODULO -> "%";
                case EQ -> "==";
                case NE -> "!=";
                case LT -> "<";
                case LTE -> "<=";
                case GT -> ">";
                case GTE -> ">=";
                case AND -> "&&";
                case OR -> "||";
            };
        }

        private ExprType numericResult(ExprType left, ExprType right) {
            if (left == ExprType.UNKNOWN || right == ExprType.UNKNOWN) {
                return ExprType.UNKNOWN;
            }
            return ExprType.DECIMAL;
        }

        private boolean isStringLike(ExprType type) {
            return type == ExprType.STRING || type == ExprType.ENUM;
        }

        /** NULL và UNKNOWN hợp mọi vị trí; còn lại phải đúng họ kiểu. */
        private void require(ExprType actual, String where, ExprType... allowed) {
            if (actual == ExprType.NULL || actual == ExprType.UNKNOWN) {
                return;
            }
            for (ExprType candidate : allowed) {
                if (actual == candidate) {
                    return;
                }
            }
            throw Values.typeError(where + ": kiểu không hợp lệ " + actual);
        }

        private void requireOrdered(ExprType left, ExprType right, String where) {
            if (left == ExprType.NULL || right == ExprType.NULL
                    || left == ExprType.UNKNOWN || right == ExprType.UNKNOWN) {
                return;
            }
            boolean orderable = left == right && (left == ExprType.DECIMAL
                    || left == ExprType.STRING || left == ExprType.DATE
                    || left == ExprType.DATETIME);
            if (!orderable) {
                throw Values.typeError("Phép " + where
                        + ": không so sánh thứ tự được " + left + " với " + right);
            }
        }

        private ExprType conditional(ExpressionAst.Conditional conditional) {
            require(typeOf(conditional.condition()), "Điều kiện ?:", ExprType.BOOLEAN);
            return unify(typeOf(conditional.whenTrue()),
                    typeOf(conditional.whenFalse()), "Hai nhánh ?:");
        }

        /** Hợp nhất kiểu hai nhánh/coalesce: null nhường, enum+chuỗi thành chuỗi. */
        private ExprType unify(ExprType left, ExprType right, String where) {
            if (left == right) {
                return left;
            }
            if (left == ExprType.NULL) {
                return right;
            }
            if (right == ExprType.NULL) {
                return left;
            }
            if (left == ExprType.UNKNOWN || right == ExprType.UNKNOWN) {
                return ExprType.UNKNOWN;
            }
            if (isStringLike(left) && isStringLike(right)) {
                return ExprType.STRING;
            }
            throw Values.typeError(where + " khác kiểu: " + left + " và " + right);
        }

        private ExprType aggregate(ExpressionAst.Aggregate aggregate) {
            if (collection != null) {
                throw Values.typeError("Không lồng hàm tổng hợp trong tổng hợp");
            }
            String name = aggregate.collection();
            ExprType collectionType = schema.fieldType(name)
                    .orElseThrow(() -> error(ErrorCodes.UNKNOWN_FIELD,
                            "Trường không tồn tại: " + name));
            if (collectionType != ExprType.CHILD_COLLECTION
                    && collectionType != ExprType.UNKNOWN) {
                throw Values.typeError("Hàm " + aggregate.function()
                        + " cần tập con, " + name + " là " + collectionType);
            }
            Checker inner = new Checker(schema, name);
            ExprType projectionType = aggregate.projection() == null
                    ? null : inner.typeOf(aggregate.projection());
            if (aggregate.filter() != null) {
                inner.require(inner.typeOf(aggregate.filter()),
                        "Điều kiện lọc tổng hợp", ExprType.BOOLEAN);
            }
            return switch (aggregate.function()) {
                case "count" -> ExprType.DECIMAL;
                case "sum", "avg" -> {
                    if (projectionType == null) {
                        throw Values.typeError("Hàm " + aggregate.function()
                                + " trên tập con cần biểu thức chiếu");
                    }
                    require(projectionType, "Hàm " + aggregate.function(),
                            ExprType.DECIMAL);
                    yield ExprType.DECIMAL;
                }
                case "min", "max" -> {
                    if (projectionType == null) {
                        throw Values.typeError("Hàm " + aggregate.function()
                                + " trên tập con cần trường chiếu");
                    }
                    require(projectionType, "Hàm " + aggregate.function(),
                            ExprType.DECIMAL, ExprType.DATE, ExprType.DATETIME);
                    yield projectionType == ExprType.NULL
                            ? ExprType.NULL : projectionType;
                }
                default -> throw error(ErrorCodes.UNKNOWN_FUNCTION,
                        "Hàm không được phép: " + aggregate.function());
            };
        }

        private ExprType call(ExpressionAst.Call call) {
            String name = call.function();
            List<ExpressionAst> args = call.args();
            FunctionCatalog.requireScalar(name, args.size());
            List<ExprType> types = args.stream().map(this::typeOf).toList();
            return switch (name) {
                case "len" -> {
                    require(types.get(0), "Hàm len", ExprType.STRING, ExprType.ENUM);
                    yield ExprType.DECIMAL;
                }
                case "upper", "lower", "trim" -> {
                    require(types.get(0), "Hàm " + name,
                            ExprType.STRING, ExprType.ENUM);
                    yield ExprType.STRING;
                }
                case "contains", "startsWith", "endsWith" -> {
                    require(types.get(0), "Hàm " + name,
                            ExprType.STRING, ExprType.ENUM);
                    require(types.get(1), "Hàm " + name,
                            ExprType.STRING, ExprType.ENUM);
                    yield ExprType.BOOLEAN;
                }
                case "round" -> {
                    require(types.get(0), "Hàm round", ExprType.DECIMAL);
                    require(types.get(1), "Hàm round", ExprType.DECIMAL);
                    yield ExprType.DECIMAL;
                }
                case "abs" -> {
                    require(types.get(0), "Hàm abs", ExprType.DECIMAL);
                    yield ExprType.DECIMAL;
                }
                case "min", "max" -> {
                    ExprType result = types.get(0);
                    for (ExprType type : types) {
                        require(type, "Hàm " + name, ExprType.DECIMAL,
                                ExprType.DATE, ExprType.DATETIME);
                        result = unify(result, type, "Hàm " + name);
                    }
                    yield result;
                }
                case "coalesce" -> {
                    ExprType result = ExprType.NULL;
                    for (ExprType type : types) {
                        result = unify(result, type, "Hàm coalesce");
                    }
                    yield result;
                }
                case "date" -> {
                    require(types.get(0), "Hàm date", ExprType.STRING);
                    yield ExprType.DATE;
                }
                case "daysBetween" -> {
                    require(types.get(0), "Hàm daysBetween", ExprType.DATE);
                    require(types.get(1), "Hàm daysBetween", ExprType.DATE);
                    yield ExprType.DECIMAL;
                }
                case "workingDays" -> {
                    require(types.get(0), "Hàm workingDays", ExprType.DATE);
                    require(types.get(1), "Hàm workingDays", ExprType.DATE);
                    if (types.size() > 2) {
                        require(types.get(2), "Hàm workingDays",
                                ExprType.STRING);
                    }
                    yield ExprType.DECIMAL;
                }
                case "addDays" -> {
                    require(types.get(0), "Hàm addDays", ExprType.DATE);
                    require(types.get(1), "Hàm addDays", ExprType.DECIMAL);
                    yield ExprType.DATE;
                }
                case "year", "month", "day" -> {
                    require(types.get(0), "Hàm " + name, ExprType.DATE);
                    yield ExprType.DECIMAL;
                }
                case "hourIn" -> {
                    require(types.get(0), "Hàm hourIn", ExprType.DATETIME);
                    require(types.get(1), "Hàm hourIn", ExprType.STRING);
                    requireZoneLiteral(args.get(1));
                    yield ExprType.DECIMAL;
                }
                case "dateOf" -> {
                    require(types.get(0), "Hàm dateOf", ExprType.DATETIME);
                    require(types.get(1), "Hàm dateOf", ExprType.STRING);
                    requireZoneLiteral(args.get(1));
                    yield ExprType.DATE;
                }
                default -> throw error(ErrorCodes.UNKNOWN_FUNCTION,
                        "Hàm không được phép: " + name);
            };
        }

        private void requireZoneLiteral(ExpressionAst arg) {
            if (arg instanceof ExpressionAst.Literal literal
                    && literal.type() == ExprType.STRING) {
                try {
                    ZoneId.of(literal.value());
                } catch (RuntimeException e) {
                    throw Values.typeError(
                            "Múi giờ không hợp lệ: " + literal.value());
                }
            }
        }
    }
}
