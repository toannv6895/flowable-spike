package com.example.spike.expression.domain;

import java.util.List;

import com.example.spike.expression.api.GridValue;

/** AST grid formula đóng; thêm node là thay đổi đặc tả + test matrix. */
sealed interface GridAst {

    record Literal(GridValue value) implements GridAst {
    }

    /** {@code [@field]} cùng dòng (thisRow) hoặc {@code [field]} cột. */
    record FieldRef(String field, boolean thisRow) implements GridAst {
    }

    /** row(code) / col(code) / cell(r,c) / param(code). */
    record CodeRef(String kind, String first, String second)
            implements GridAst {
    }

    record Unary(String op, GridAst operand) implements GridAst {
    }

    record Binary(String op, GridAst left, GridAst right)
            implements GridAst {
    }

    record Call(String function, List<GridAst> args) implements GridAst {
    }
}
