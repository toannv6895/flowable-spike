package com.example.spike.expression.api;

import java.util.List;
import java.util.Map;

/**
 * Engine grid formula server-authoritative. Hai tầng DAG: cột/dòng
 * theo schema chống cycle lúc publish; instance dòng/ô tính theo
 * thứ tự topo lúc chạy. Aggregate scope là tập đã filter + quyền do
 * caller truyền vào (không phải trang hiện tại); caller phải lọc
 * quyền/ABAC dependency trước khi aggregate.
 *
 * <p>Dòng dữ liệu là map field → BigDecimal/String/Boolean/null
 * (decimal dạng chuỗi cũng nhận, chuyển BigDecimal; float/double bị
 * từ chối thành lỗi #VALUE! để không mất chính xác lặng lẽ).</p>
 */
public interface GridFormulaEngine {

    /** Engine mặc định qua ServiceLoader (validator không DI vẫn dùng được). */
    static GridFormulaEngine create() {
        return java.util.ServiceLoader.load(GridFormulaEngine.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "GridFormulaEngine provider missing"));
    }

    /** Vấn đề định nghĩa cột computed (parse/hàm cấm/cycle); rỗng = sạch. */
    List<String> validateComputedColumns(List<GridColumnDef> columns);

    /** Vấn đề định nghĩa RowDef×ColumnDef×CellDef; rỗng = sạch. */
    List<String> validateReport(List<GridRowDef> rows,
                                List<GridColumnDef> columns,
                                List<GridCellDef> cells);

    /**
     * Tính cột scope ROW cho từng dòng. Caller gọi trước
     * filter/sort/paginate để lọc/sắp xếp được trên cột computed.
     * Trả bản sao dòng đã gắn giá trị computed (GridValue).
     */
    List<Map<String, Object>> applyRowComputed(
            List<Map<String, Object>> rows, List<GridColumnDef> columns,
            Map<String, GridValue> params);

    /**
     * Tính cột AGGREGATE (hằng trên tập đã lọc) và WINDOW (luỹ kế
     * theo thứ tự hiện tại, cộng param {@code openingBalance} nếu có)
     * sau filter/sort, trước paginate.
     */
    ComputedResult applyAggregateAndWindow(
            List<Map<String, Object>> filteredSortedRows,
            List<GridColumnDef> columns, Map<String, GridValue> params);

    /**
     * Báo cáo RowDef×ColumnDef trên journal line
     * (accountCode/debit/credit/effectiveDate/seq/journalId).
     * Params: periodStart, periodEnd (ISO date). Kết quả gồm ma trận
     * ô, dòng control pass/fail và tài khoản chưa map selector nào.
     */
    ReportResult evaluateReport(List<GridRowDef> rows,
                                List<GridColumnDef> columns,
                                List<GridCellDef> cells,
                                List<Map<String, Object>> journalLines,
                                Map<String, GridValue> params);

    /**
     * Sổ chi tiết một tài khoản (oracle S03b-DN): số dư đầu kỳ
     * (trước periodStart), dòng trong kỳ theo effectiveDate+seq kèm
     * tài khoản đối ứng suy từ chân còn lại của cùng journal và
     * running balance, tổng phát sinh, cuối kỳ = đầu + Nợ − Có.
     */
    LedgerResult evaluateLedger(List<Map<String, Object>> journalLines,
                                String accountCode, String periodStart,
                                String periodEnd);

    record ComputedResult(List<Map<String, Object>> rows,
                          Map<String, GridValue> summary) {
    }

    record ControlCheck(String rowCode, String columnCode,
                        GridValue value, boolean passed) {
    }

    record ReportResult(Map<String, Map<String, GridValue>> cells,
                        List<ControlCheck> controls,
                        List<String> unmappedAccounts) {
    }

    record LedgerLine(String journalId, String effectiveDate, long seq,
                      String counterpartAccountCode,
                      GridValue debit, GridValue credit,
                      GridValue runningBalance) {
    }

    record LedgerResult(GridValue openingBalance, List<LedgerLine> lines,
                        GridValue totalDebit, GridValue totalCredit,
                        GridValue closingBalance) {
    }
}
