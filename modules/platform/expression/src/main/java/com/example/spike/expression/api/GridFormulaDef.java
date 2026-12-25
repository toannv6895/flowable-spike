package com.example.spike.expression.api;

/**
 * Định nghĩa một công thức grid lưu trong definition của element
 * (cột/dòng/ô), không builder riêng. Tham chiếu structured:
 * {@code [@field]} cùng dòng, {@code [field]} aggregate trên tập đã
 * lọc + quyền, {@code row(code)}/{@code col(code)}/
 * {@code cell(rowCode,colCode)} cho báo cáo RowDef×ColumnDef,
 * {@code param(code)} tham số đóng băng (vd businessDate thay
 * TODAY()). Không A1, cấm INDIRECT/OFFSET/volatile.
 *
 * @param scope          row = tính theo dòng trước filter/sort;
 *                       aggregate = trên tập đã filter+quyền;
 *                       window = luỹ kế theo thứ tự đã sort;
 *                       control = dòng kiểm tra (kết quả phải 0/true)
 * @param semanticsVersion phiên bản ngữ nghĩa đóng băng của định nghĩa
 * @param currency       nếu đặt, kết quả số thành Money(currency, scale)
 * @param scale          số thập phân làm tròn HALF_UP khi currency đặt
 */
public record GridFormulaDef(String code, Scope scope, String source,
                             int semanticsVersion, String resultType,
                             String nullPolicy, String divZeroPolicy,
                             String currency, Integer scale) {

    public enum Scope { ROW, COLUMN, AGGREGATE, WINDOW, CONTROL }

    public static GridFormulaDef of(String code, Scope scope, String source) {
        return new GridFormulaDef(code, scope, source, 1, null,
                "propagate", "error", null, null);
    }
}
