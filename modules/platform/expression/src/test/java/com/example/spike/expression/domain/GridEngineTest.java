package com.example.spike.expression.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.GridCellDef;
import com.example.spike.expression.api.GridColumnDef;
import com.example.spike.expression.api.GridFormulaDef;
import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.expression.api.GridRowDef;
import com.example.spike.expression.api.GridValue;

class GridEngineTest {

    private final GridEngine engine = new GridEngine();

    private static GridColumnDef col(String code,
                                     GridFormulaDef.Scope scope,
                                     String source) {
        return GridColumnDef.computed(code,
                GridFormulaDef.of(code, scope, source));
    }

    private static BigDecimal num(Object value) {
        return ((GridValue.Num) value).value();
    }

    @Test
    void rowComputedDagOrderAndMoney() {
        List<GridColumnDef> columns = List.of(
                col("total", GridFormulaDef.Scope.ROW,
                        "[@amount] + [@tax]"),
                col("amount", GridFormulaDef.Scope.ROW,
                        "[@qty] * [@price]"),
                new GridColumnDef("tax", GridColumnDef.Kind.FORMULA, "tax",
                        new GridFormulaDef("tax",
                                GridFormulaDef.Scope.ROW,
                                "ROUND([@amount] * 0.1, 0)", 1, "money",
                                "propagate", "error", "VND", 0),
                        null, null, 0, null, null, 1));
        assertEquals(List.of(), engine.validateComputedColumns(columns));
        List<Map<String, Object>> rows = engine.applyRowComputed(
                List.of(Map.of("qty", new BigDecimal("3"),
                        "price", new BigDecimal("10000"))),
                columns, Map.of());
        assertEquals(0, new BigDecimal("30000").compareTo(
                num(rows.get(0).get("amount"))));
        GridValue.Money tax = (GridValue.Money) rows.get(0).get("tax");
        assertEquals("VND", tax.currency());
        assertEquals(0, new BigDecimal("3000").compareTo(tax.amount()));
        // total = amount + tax(money) -> lỗi typed, không coercion lặng
        assertTrue(rows.get(0).get("total") instanceof GridValue.Err);
    }

    @Test
    void cycleAndBannedFunctionRejectedAtPublish() {
        List<String> problems = engine.validateComputedColumns(List.of(
                col("a", GridFormulaDef.Scope.ROW, "[@b] + 1"),
                col("b", GridFormulaDef.Scope.ROW, "[@a] + 1"),
                col("c", GridFormulaDef.Scope.ROW, "INDIRECT([@a])"),
                col("d", GridFormulaDef.Scope.ROW, "TODAY()")));
        assertTrue(problems.stream().anyMatch(p -> p.contains("vòng")),
                problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("cấm")),
                problems.toString());
    }

    @Test
    void nullBlankZeroAndTypedErrorSemantics() {
        List<GridColumnDef> columns = List.of(
                col("div", GridFormulaDef.Scope.ROW,
                        "[@qty] / [@divisor]"),
                col("safe", GridFormulaDef.Scope.ROW,
                        "IFERROR([@qty] / [@divisor], -1)"),
                col("lazy", GridFormulaDef.Scope.ROW,
                        "IF([@divisor] = 0, 0, [@qty] / [@divisor])"),
                col("textMath", GridFormulaDef.Scope.ROW, "[@label] + 1"),
                col("nullMath", GridFormulaDef.Scope.ROW,
                        "[@missing] + 1"));
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("qty", new BigDecimal("10"));
        row.put("divisor", BigDecimal.ZERO);
        row.put("label", "");
        row.put("missing", null);
        Map<String, Object> out = engine.applyRowComputed(
                List.of(row), columns, Map.of()).get(0);
        assertEquals("#DIV/0!", ((GridValue.Err) out.get("div")).code());
        assertEquals(0, BigDecimal.valueOf(-1).compareTo(num(out.get("safe"))));
        assertEquals(0, BigDecimal.ZERO.compareTo(num(out.get("lazy"))));
        assertEquals("#VALUE!",
                ((GridValue.Err) out.get("textMath")).code());
        assertTrue(out.get("nullMath") instanceof GridValue.Null);
    }

    @Test
    void aggregateScopeAndWindowRunningBalance() {
        List<GridColumnDef> columns = List.of(
                col("share", GridFormulaDef.Scope.AGGREGATE,
                        "SUM([amount])"),
                col("balance", GridFormulaDef.Scope.WINDOW,
                        "COALESCE([@debit], 0) - COALESCE([@credit], 0)"));
        List<Map<String, Object>> rows = List.of(
                Map.of("amount", new BigDecimal("100"),
                        "debit", new BigDecimal("100")),
                Map.of("amount", new BigDecimal("50"),
                        "credit", new BigDecimal("30")));
        GridFormulaEngine.ComputedResult result =
                engine.applyAggregateAndWindow(rows, columns,
                        Map.of("openingBalance",
                                new GridValue.Num(new BigDecimal("1000"))));
        assertEquals(0, new BigDecimal("150").compareTo(
                num(result.summary().get("share"))));
        assertEquals(0, new BigDecimal("1100").compareTo(
                num(result.rows().get(0).get("balance"))));
        assertEquals(0, new BigDecimal("1070").compareTo(
                num(result.rows().get(1).get("balance"))));
    }

    private static Map<String, Object> journal(String id, String account,
                                               String debit, String credit,
                                               String date, long seq) {
        Map<String, Object> line = new java.util.LinkedHashMap<>();
        line.put("journalId", id);
        line.put("accountCode", account);
        line.put("debit", debit == null ? null : new BigDecimal(debit));
        line.put("credit", credit == null ? null : new BigDecimal(credit));
        line.put("effectiveDate", date);
        line.put("seq", seq);
        return line;
    }

    @Test
    void ledgerS03bOracle() {
        List<Map<String, Object>> lines = List.of(
                journal("j0", "111", "500", null, "2026-12-31", 1),
                journal("j0", "411", null, "500", "2026-12-31", 2),
                journal("j1", "111", "200", null, "2027-01-05", 1),
                journal("j1", "511", null, "200", "2027-01-05", 2),
                journal("j2", "642", "80", null, "2027-01-06", 1),
                journal("j2", "111", null, "80", "2027-01-06", 2));
        GridFormulaEngine.LedgerResult result = engine.evaluateLedger(
                lines, "111", "2027-01-01", "2027-01-31");
        assertEquals(0, new BigDecimal("500").compareTo(
                num(result.openingBalance())));
        assertEquals(2, result.lines().size());
        assertEquals("511", result.lines().get(0).counterpartAccountCode());
        assertEquals("642", result.lines().get(1).counterpartAccountCode());
        assertEquals(0, new BigDecimal("700").compareTo(
                num(result.lines().get(0).runningBalance())));
        assertEquals(0, new BigDecimal("620").compareTo(
                num(result.lines().get(1).runningBalance())));
        assertEquals(0, new BigDecimal("620").compareTo(
                num(result.closingBalance())));
    }

    @Test
    void balanceSheetB01OracleWithControlAndUnmapped() {
        List<Map<String, Object>> lines = List.of(
                journal("j0", "111", "500", null, "2026-12-31", 1),
                journal("j0", "411", null, "500", "2026-12-31", 2),
                journal("j1", "112", "200", null, "2027-01-05", 1),
                journal("j1", "411", null, "200", "2027-01-05", 2),
                journal("j2", "999", "7", null, "2027-01-07", 1));
        List<GridRowDef> rows = List.of(
                source("110", List.of("11*"), 1),
                source("120", List.of("12*"), 1),
                formula("100", "row(110) + row(120)"),
                formula("270", "row(100)"),
                source("410", List.of("411"), -1),
                formula("440", "row(410)"),
                new GridRowDef("CTRL", null, GridRowDef.Kind.CONTROL,
                        null, GridFormulaDef.of("CTRL",
                                GridFormulaDef.Scope.CONTROL,
                                "row(270) - row(440)"), null));
        List<GridColumnDef> columns = List.of(
                reportCol("endPeriod", "endPeriod", 0),
                reportCol("beginPeriod", "endPeriod", -1));
        assertEquals(List.of(),
                engine.validateReport(rows, columns, List.of()));
        GridFormulaEngine.ReportResult result = engine.evaluateReport(
                rows, columns, List.of(), lines,
                Map.of("periodStart", new GridValue.Str("2027-01-01"),
                        "periodEnd", new GridValue.Str("2027-01-31")));
        assertEquals(0, new BigDecimal("700").compareTo(
                num(result.cells().get("100").get("endPeriod"))));
        assertEquals(0, new BigDecimal("500").compareTo(
                num(result.cells().get("100").get("beginPeriod"))));
        assertEquals(2, result.controls().size());
        assertTrue(result.controls().stream()
                .allMatch(GridFormulaEngine.ControlCheck::passed));
        assertEquals(List.of("999"), result.unmappedAccounts());
    }

    @Test
    void reportCycleRejected() {
        List<GridRowDef> rows = List.of(
                formula("100", "row(200) + 1"),
                formula("200", "row(100) + 1"));
        List<String> problems = engine.validateReport(rows,
                List.of(reportCol("endPeriod", "endPeriod", 0)),
                List.of(new GridCellDef("100", "endPeriod", null,
                        new GridValue.Num(BigDecimal.ONE))));
        assertTrue(problems.stream().anyMatch(p -> p.contains("vòng")),
                problems.toString());
        assertFalse(problems.isEmpty());
    }

    private static GridRowDef source(String code, List<String> accounts,
                                     int sign) {
        return new GridRowDef(code, null, GridRowDef.Kind.SOURCE,
                new GridRowDef.Selector("ledgerBalance", accounts,
                        Map.of(), sign, "balance"), null, null);
    }

    private static GridRowDef formula(String code, String source) {
        return new GridRowDef(code, null, GridRowDef.Kind.FORMULA, null,
                GridFormulaDef.of(code, GridFormulaDef.Scope.COLUMN,
                        source), null);
    }

    private static GridColumnDef reportCol(String code, String dateScope,
                                           int offset) {
        return new GridColumnDef(code, GridColumnDef.Kind.DATA, code, null,
                "balance", dateScope, offset, null, null, 1);
    }
}
