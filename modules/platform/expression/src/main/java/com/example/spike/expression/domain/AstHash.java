package com.example.spike.expression.domain;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.example.spike.expression.api.ExpressionAst;

/**
 * Hash AST chuẩn hoá cho {@code ExpressionSource.astHash}: SHA-256 của
 * dạng S-expression canonical (decimal chuẩn hoá scale, chuỗi NFC +
 * escape độ dài). Hai chuỗi nguồn chỉ khác khoảng trắng/scale literal
 * cho cùng hash; khác ngữ nghĩa cho hash khác. Định dạng canonical là
 * một phần hợp đồng: đổi nó là đổi hash mọi định nghĩa đã lưu.
 */
public final class AstHash {

    private AstHash() {
    }

    public static String sha256(ExpressionAst ast) {
        String canonical = canonical(ast);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    static String canonical(ExpressionAst node) {
        StringBuilder out = new StringBuilder();
        write(node, out);
        return out.toString();
    }

    private static void write(ExpressionAst node, StringBuilder out) {
        switch (node) {
            case ExpressionAst.Literal literal -> {
                out.append("(lit ").append(literal.type()).append(' ');
                switch (literal.type()) {
                    case DECIMAL -> out.append(Values.normalize(
                            new BigDecimal(literal.value())).toPlainString());
                    case STRING -> writeString(literal.value(), out);
                    case BOOLEAN -> out.append(literal.value());
                    case NULL -> out.append("null");
                    default -> writeString(String.valueOf(literal.value()), out);
                }
                out.append(')');
            }
            case ExpressionAst.FieldRef ref ->
                    out.append("(field ").append(String.join(".", ref.path()))
                            .append(')');
            case ExpressionAst.ContextRef ref -> out.append("(ctx ")
                    .append(ref.name())
                    .append(ref.path().isEmpty() ? ""
                            : "." + String.join(".", ref.path()))
                    .append(')');
            case ExpressionAst.Unary unary -> {
                out.append("(unary ").append(unary.op()).append(' ');
                write(unary.operand(), out);
                out.append(')');
            }
            case ExpressionAst.Binary binary -> {
                out.append("(binary ").append(binary.op()).append(' ');
                write(binary.left(), out);
                out.append(' ');
                write(binary.right(), out);
                out.append(')');
            }
            case ExpressionAst.Conditional conditional -> {
                out.append("(cond ");
                write(conditional.condition(), out);
                out.append(' ');
                write(conditional.whenTrue(), out);
                out.append(' ');
                write(conditional.whenFalse(), out);
                out.append(')');
            }
            case ExpressionAst.Call call -> {
                out.append("(call ").append(call.function());
                call.args().forEach(arg -> {
                    out.append(' ');
                    write(arg, out);
                });
                out.append(')');
            }
            case ExpressionAst.Aggregate aggregate -> {
                out.append("(agg ").append(aggregate.function()).append(' ')
                        .append(aggregate.collection()).append(' ');
                if (aggregate.projection() == null) {
                    out.append("()");
                } else {
                    write(aggregate.projection(), out);
                }
                out.append(' ');
                if (aggregate.filter() == null) {
                    out.append("()");
                } else {
                    write(aggregate.filter(), out);
                }
                out.append(')');
            }
        }
    }

    private static void writeString(String value, StringBuilder out) {
        String nfc = Values.nfc(value);
        out.append(nfc.length()).append(':').append(nfc);
    }
}
