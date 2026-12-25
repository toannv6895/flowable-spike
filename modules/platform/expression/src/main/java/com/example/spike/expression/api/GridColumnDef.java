package com.example.spike.expression.api;

/**
 * Định nghĩa cột của bảng/báo cáo. Cột thường khai qua field element
 * hiện có ({@code name}/{@code field} + {@code computed}); cột báo cáo
 * RowDef×ColumnDef dùng thêm {@code dateScope}/{@code periodOffset}/
 * {@code measure}/{@code sign}.
 *
 * @param kind        data | formula | aggregate | window | attribute
 * @param dateScope   beforePeriod | inPeriod | endPeriod (báo cáo sổ)
 * @param periodOffset 0 = kỳ hiện tại, -1 = cuối kỳ trước (đầu kỳ)
 * @param measure     balance | debit | credit | net
 * @param sign        +1/-1 tường minh (hao mòn, dự phòng âm)
 */
public record GridColumnDef(String code, Kind kind, String field,
                            GridFormulaDef formula, String measure,
                            String dateScope, int periodOffset,
                            String orderBy, String format, int sign) {

    public enum Kind { DATA, FORMULA, AGGREGATE, WINDOW, ATTRIBUTE }

    public GridColumnDef {
        sign = sign == 0 ? 1 : sign;
    }

    public static GridColumnDef computed(String code, GridFormulaDef formula) {
        Kind kind = formula.scope() == GridFormulaDef.Scope.AGGREGATE
                ? Kind.AGGREGATE
                : formula.scope() == GridFormulaDef.Scope.WINDOW
                        ? Kind.WINDOW : Kind.FORMULA;
        return new GridColumnDef(code, kind, code, formula, null, null, 0,
                null, null, 1);
    }

    public boolean isComputed() {
        return formula != null && formula.source() != null
                && !formula.source().isBlank();
    }
}
