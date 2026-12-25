package com.example.spike.expression.application;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.example.spike.expression.api.GridCellDef;
import com.example.spike.expression.api.GridColumnDef;
import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.expression.api.GridRowDef;
import com.example.spike.expression.api.GridValue;
import com.example.spike.expression.domain.GridEngine;

/** Bean grid formula duy nhất; không trạng thái, dùng chung đa luồng. */
@Service
public class DefaultGridFormulaEngine implements GridFormulaEngine {

    private final GridEngine engine = new GridEngine();

    @Override
    public List<String> validateComputedColumns(
            List<GridColumnDef> columns) {
        return engine.validateComputedColumns(columns);
    }

    @Override
    public List<String> validateReport(List<GridRowDef> rows,
                                       List<GridColumnDef> columns,
                                       List<GridCellDef> cells) {
        return engine.validateReport(rows, columns, cells);
    }

    @Override
    public List<Map<String, Object>> applyRowComputed(
            List<Map<String, Object>> rows, List<GridColumnDef> columns,
            Map<String, GridValue> params) {
        return engine.applyRowComputed(rows, columns, params);
    }

    @Override
    public ComputedResult applyAggregateAndWindow(
            List<Map<String, Object>> filteredSortedRows,
            List<GridColumnDef> columns, Map<String, GridValue> params) {
        return engine.applyAggregateAndWindow(filteredSortedRows, columns,
                params);
    }

    @Override
    public ReportResult evaluateReport(List<GridRowDef> rows,
                                       List<GridColumnDef> columns,
                                       List<GridCellDef> cells,
                                       List<Map<String, Object>> journalLines,
                                       Map<String, GridValue> params) {
        return engine.evaluateReport(rows, columns, cells, journalLines,
                params);
    }

    @Override
    public LedgerResult evaluateLedger(
            List<Map<String, Object>> journalLines, String accountCode,
            String periodStart, String periodEnd) {
        return engine.evaluateLedger(journalLines, accountCode, periodStart,
                periodEnd);
    }
}
