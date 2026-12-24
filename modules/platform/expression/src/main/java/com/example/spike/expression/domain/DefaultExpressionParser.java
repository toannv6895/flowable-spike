package com.example.spike.expression.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.ExpressionParser;

/**
 * Parser đệ quy xuống cho bề mặt cú pháp đặc tả v2. Ưu tiên toán tử:
 * {@code ?:} (kết hợp phải) &lt; {@code ||} &lt; {@code &&} &lt;
 * {@code == !=} &lt; {@code < <= > >=} &lt; {@code + -} &lt;
 * {@code * / %} &lt; đơn {@code - !} &lt; nguyên tử.
 *
 * <p>Dạng tổng hợp nhận diện tại parse: {@code sum(lines.amount[, lọc])},
 * {@code sum(lines, chiếu[, lọc])}, {@code count(lines[, lọc])},
 * {@code count(lines.amount[, lọc])}; {@code min/max} chỉ là tổng hợp
 * khi tham số đầu là đường hai đoạn ({@code min(lines.amount[, lọc])}),
 * còn lại là hàm vô hướng nhiều tham số. Parser chỉ dựng AST và ép
 * trần chi phí (dài/sâu/nút); hàm/trường lạ do type-checker và
 * evaluator từ chối với error code riêng.</p>
 */
public final class DefaultExpressionParser implements ExpressionParser {

    private static final int V = ExpressionVersions.AST_VERSION;

    private static final Set<String> FORBIDDEN_SEGMENTS =
            Set.of("constructor", "__proto__", "prototype");

    private static final Set<String> RESERVED = Set.of(
            "this", "new", "function", "return", "var", "let", "const",
            "typeof", "instanceof", "in", "of", "delete", "void",
            "yield", "await", "class");

    @Override
    public ExpressionAst parse(String source, CostLimits limits) {
        if (source == null || source.isBlank()) {
            throw new ExpressionException(ErrorCodes.PARSE_ERROR,
                    "Biểu thức trống", 0);
        }
        CostLimits effective = limits == null ? CostLimits.DEFAULT : limits;
        if (source.length() > effective.maxLength()) {
            throw new ExpressionException(ErrorCodes.COST_LIMIT_EXCEEDED,
                    "Biểu thức dài quá " + effective.maxLength() + " ký tự", -1);
        }
        return new Descent(Lexer.tokenize(source), effective).parseAll();
    }

    private static final class Descent {

        private final List<Lexer.Token> tokens;
        private final CostLimits limits;
        private int pos;
        private int nodes;

        Descent(List<Lexer.Token> tokens, CostLimits limits) {
            this.tokens = tokens;
            this.limits = limits;
        }

        ExpressionAst parseAll() {
            ExpressionAst ast = conditional(0);
            Lexer.Token tail = peek();
            if (tail.kind() != Lexer.Kind.END) {
                throw parseError("Thừa nội dung sau biểu thức: " + tail.text(),
                        tail.position());
            }
            return ast;
        }

        private Lexer.Token peek() {
            return tokens.get(pos);
        }

        private Lexer.Token next() {
            return tokens.get(pos++);
        }

        private boolean atOp(String op) {
            Lexer.Token token = peek();
            return token.kind() == Lexer.Kind.OP && token.text().equals(op);
        }

        private boolean eatOp(String op) {
            if (atOp(op)) {
                pos++;
                return true;
            }
            return false;
        }

        private void expectOp(String op) {
            if (!eatOp(op)) {
                Lexer.Token token = peek();
                throw parseError("Cần '" + op + "' tại vị trí " + token.position(),
                        token.position());
            }
        }

        private ExpressionException parseError(String message, int position) {
            return new ExpressionException(ErrorCodes.PARSE_ERROR, message, position);
        }

        private void countNode(int depth, int position) {
            nodes++;
            if (nodes > limits.maxNodes()) {
                throw new ExpressionException(ErrorCodes.COST_LIMIT_EXCEEDED,
                        "Biểu thức quá " + limits.maxNodes() + " nút", position);
            }
            if (depth > limits.maxDepth()) {
                throw new ExpressionException(ErrorCodes.COST_LIMIT_EXCEEDED,
                        "Biểu thức lồng sâu quá " + limits.maxDepth() + " cấp",
                        position);
            }
        }

        private ExpressionAst conditional(int depth) {
            ExpressionAst condition = or(depth);
            if (eatOp("?")) {
                countNode(depth, peek().position());
                ExpressionAst whenTrue = conditional(depth + 1);
                expectOp(":");
                ExpressionAst whenFalse = conditional(depth + 1);
                return new ExpressionAst.Conditional(V, condition, whenTrue, whenFalse);
            }
            return condition;
        }

        private ExpressionAst or(int depth) {
            ExpressionAst left = and(depth);
            while (atOp("||")) {
                next();
                countNode(depth, peek().position());
                left = new ExpressionAst.Binary(V, ExpressionAst.BinaryOp.OR,
                        left, and(depth + 1));
            }
            return left;
        }

        private ExpressionAst and(int depth) {
            ExpressionAst left = equality(depth);
            while (atOp("&&")) {
                next();
                countNode(depth, peek().position());
                left = new ExpressionAst.Binary(V, ExpressionAst.BinaryOp.AND,
                        left, equality(depth + 1));
            }
            return left;
        }

        private ExpressionAst equality(int depth) {
            ExpressionAst left = relational(depth);
            while (atOp("==") || atOp("!=")) {
                String op = next().text();
                countNode(depth, peek().position());
                left = new ExpressionAst.Binary(V,
                        op.equals("==") ? ExpressionAst.BinaryOp.EQ
                                : ExpressionAst.BinaryOp.NE,
                        left, relational(depth + 1));
            }
            return left;
        }

        private ExpressionAst relational(int depth) {
            ExpressionAst left = additive(depth);
            while (atOp("<") || atOp("<=") || atOp(">") || atOp(">=")) {
                String op = next().text();
                countNode(depth, peek().position());
                ExpressionAst.BinaryOp binaryOp = switch (op) {
                    case "<" -> ExpressionAst.BinaryOp.LT;
                    case "<=" -> ExpressionAst.BinaryOp.LTE;
                    case ">" -> ExpressionAst.BinaryOp.GT;
                    default -> ExpressionAst.BinaryOp.GTE;
                };
                left = new ExpressionAst.Binary(V, binaryOp,
                        left, additive(depth + 1));
            }
            return left;
        }

        private ExpressionAst additive(int depth) {
            ExpressionAst left = multiplicative(depth);
            while (atOp("+") || atOp("-")) {
                String op = next().text();
                countNode(depth, peek().position());
                left = new ExpressionAst.Binary(V,
                        op.equals("+") ? ExpressionAst.BinaryOp.ADD
                                : ExpressionAst.BinaryOp.SUBTRACT,
                        left, multiplicative(depth + 1));
            }
            return left;
        }

        private ExpressionAst multiplicative(int depth) {
            ExpressionAst left = unary(depth);
            while (atOp("*") || atOp("/") || atOp("%")) {
                String op = next().text();
                countNode(depth, peek().position());
                ExpressionAst.BinaryOp binaryOp = switch (op) {
                    case "*" -> ExpressionAst.BinaryOp.MULTIPLY;
                    case "/" -> ExpressionAst.BinaryOp.DIVIDE;
                    default -> ExpressionAst.BinaryOp.MODULO;
                };
                left = new ExpressionAst.Binary(V, binaryOp,
                        left, unary(depth + 1));
            }
            return left;
        }

        private ExpressionAst unary(int depth) {
            if (atOp("-") || atOp("!")) {
                Lexer.Token op = next();
                countNode(depth, op.position());
                return new ExpressionAst.Unary(V,
                        op.text().equals("-") ? ExpressionAst.UnaryOp.NEGATE
                                : ExpressionAst.UnaryOp.NOT,
                        unary(depth + 1));
            }
            return primary(depth);
        }

        private ExpressionAst primary(int depth) {
            Lexer.Token token = next();
            countNode(depth, token.position());
            switch (token.kind()) {
                case NUMBER:
                    return new ExpressionAst.Literal(V, ExprType.DECIMAL, token.text());
                case STRING:
                    return new ExpressionAst.Literal(V, ExprType.STRING, token.text());
                case OP:
                    if (token.text().equals("(")) {
                        ExpressionAst inner = conditional(depth + 1);
                        expectOp(")");
                        return inner;
                    }
                    throw parseError("Toán tử không mong đợi: " + token.text(),
                            token.position());
                case IDENT:
                    return identPrimary(token, depth);
                default:
                    throw parseError("Biểu thức kết thúc bất ngờ", token.position());
            }
        }

        private ExpressionAst identPrimary(Lexer.Token token, int depth) {
            String name = token.text();
            switch (name) {
                case "true", "false":
                    return new ExpressionAst.Literal(V, ExprType.BOOLEAN, name);
                case "null":
                    return new ExpressionAst.Literal(V, ExprType.NULL, null);
                default:
                    break;
            }
            if (RESERVED.contains(name) || FORBIDDEN_SEGMENTS.contains(name)) {
                throw parseError("Tên không được phép: " + name, token.position());
            }
            if (atOp("(")) {
                return call(token, depth);
            }
            List<String> path = new ArrayList<>();
            path.add(name);
            while (eatOp(".")) {
                Lexer.Token segment = next();
                if (segment.kind() != Lexer.Kind.IDENT
                        || FORBIDDEN_SEGMENTS.contains(segment.text())
                        || RESERVED.contains(segment.text())) {
                    throw parseError("Tên trường không hợp lệ sau dấu chấm",
                            segment.position());
                }
                path.add(segment.text());
            }
            if (name.startsWith("$")) {
                return new ExpressionAst.ContextRef(V, name,
                        List.copyOf(path.subList(1, path.size())));
            }
            return new ExpressionAst.FieldRef(V, List.copyOf(path));
        }

        private ExpressionAst call(Lexer.Token nameToken, int depth) {
            String name = nameToken.text();
            if (name.startsWith("$")) {
                throw parseError("Không gọi hàm trên biến ngữ cảnh: " + name,
                        nameToken.position());
            }
            expectOp("(");
            List<ExpressionAst> args = new ArrayList<>();
            if (!atOp(")")) {
                args.add(conditional(depth + 1));
                while (eatOp(",")) {
                    args.add(conditional(depth + 1));
                }
            }
            expectOp(")");
            if (FunctionCatalog.isAggregate(name)) {
                ExpressionAst aggregate = aggregateForm(name, args, nameToken);
                if (aggregate != null) {
                    return aggregate;
                }
            }
            return new ExpressionAst.Call(V, name, List.copyOf(args));
        }

        /**
         * Dựng node Aggregate khi dạng gọi khớp; trả null để min/max
         * rơi về hàm vô hướng. sum/count/avg sai dạng vẫn dựng Call để
         * type-checker/evaluator báo lỗi kiểu/arity tường minh.
         */
        private ExpressionAst aggregateForm(String name, List<ExpressionAst> args,
                                            Lexer.Token nameToken) {
            if (args.isEmpty()
                    || !(args.get(0) instanceof ExpressionAst.FieldRef first)) {
                return null;
            }
            List<String> path = first.path();
            if (path.size() > 2) {
                throw new ExpressionException(ErrorCodes.REFERENCE_TOO_DEEP,
                        "Tham chiếu sâu hơn một cấp: " + String.join(".", path),
                        nameToken.position());
            }
            boolean twoSegment = path.size() == 2;
            if ((name.equals("min") || name.equals("max")) && !twoSegment) {
                return null;
            }
            String collection = path.get(0);
            ExpressionAst projection;
            ExpressionAst filter = null;
            if (twoSegment) {
                projection = new ExpressionAst.FieldRef(V, List.of(path.get(1)));
                if (args.size() == 2) {
                    filter = args.get(1);
                } else if (args.size() > 2) {
                    throw parseError("Hàm " + name + " dạng "
                            + collection + "." + path.get(1)
                            + " nhận tối đa một điều kiện lọc",
                            nameToken.position());
                }
            } else if (name.equals("count")) {
                projection = null;
                if (args.size() == 2) {
                    filter = args.get(1);
                } else if (args.size() > 2) {
                    throw parseError("Hàm count nhận tối đa một điều kiện lọc",
                            nameToken.position());
                }
            } else if (args.size() == 1) {
                // sum(lines) thiếu chiếu: giữ node để checker/evaluator
                // báo lỗi kiểu tường minh thay vì lỗi cú pháp.
                projection = null;
            } else {
                if (args.size() > 3) {
                    throw parseError("Hàm " + name + " trên tập con cần biểu thức "
                            + "chiếu và tối đa một điều kiện lọc",
                            nameToken.position());
                }
                projection = args.get(1);
                filter = args.size() == 3 ? args.get(2) : null;
            }
            return new ExpressionAst.Aggregate(V, name, collection, projection, filter);
        }
    }
}
