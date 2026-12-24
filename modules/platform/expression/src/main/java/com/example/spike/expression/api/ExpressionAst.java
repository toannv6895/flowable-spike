package com.example.spike.expression.api;

import java.util.List;

/**
 * AST biểu thức đã parse. Node là record đóng (sealed) để type-checker
 * và evaluator hai phía (Java/TypeScript) cùng phủ hết ca; thêm node
 * mới là thay đổi đặc tả + corpus, không phải tiện tay trong một lát.
 */
public sealed interface ExpressionAst {

    /** Phiên bản hình dạng AST; tăng khi node/operator đổi nghĩa. */
    int astVersion();

    record Literal(int astVersion, ExprType type, String value)
            implements ExpressionAst {
    }

    /** Tham chiếu trường: {@code amount} hoặc một cấp {@code customer.name}. */
    record FieldRef(int astVersion, List<String> path)
            implements ExpressionAst {
    }

    /** Biến ngữ cảnh: {@code $record}, {@code $input}, {@code $currentUser}, {@code $now}. */
    record ContextRef(int astVersion, String name, List<String> path)
            implements ExpressionAst {
    }

    enum UnaryOp { NEGATE, NOT }

    record Unary(int astVersion, UnaryOp op, ExpressionAst operand)
            implements ExpressionAst {
    }

    enum BinaryOp {
        ADD, SUBTRACT, MULTIPLY, DIVIDE, MODULO, CONCAT,
        EQ, NE, LT, LTE, GT, GTE, AND, OR
    }

    record Binary(int astVersion, BinaryOp op, ExpressionAst left,
                  ExpressionAst right) implements ExpressionAst {
    }

    record Conditional(int astVersion, ExpressionAst condition,
                       ExpressionAst whenTrue, ExpressionAst whenFalse)
            implements ExpressionAst {
    }

    record Call(int astVersion, String function, List<ExpressionAst> args)
            implements ExpressionAst {
    }

    /**
     * Tổng hợp trên tập con: {@code sum(lines.amount, qty > 0)}.
     * {@code projection}/{@code filter} đánh giá trong phạm vi một
     * phần tử; null nghĩa là không chiếu/không lọc.
     */
    record Aggregate(int astVersion, String function, String collection,
                     ExpressionAst projection, ExpressionAst filter)
            implements ExpressionAst {
    }
}
