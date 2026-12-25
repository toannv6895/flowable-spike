package com.example.spike.expression.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.example.spike.expression.api.GridCellDef;
import com.example.spike.expression.api.GridColumnDef;
import com.example.spike.expression.api.GridFormulaDef;
import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.expression.api.GridFormulaException;
import com.example.spike.expression.api.GridRowDef;
import com.example.spike.expression.api.GridValue;

/**
 * Lõi grid formula tự xây hẹp (research 2026-12-25): không adopt
 * spreadsheet engine thương mại (EULA builder/HyperFormula
 * proprietary), không A1. Semantics đóng băng: NULL≠blank≠""≠0,
 * lỗi typed lan truyền, IF/IFERROR lazy, BigDecimal + money
 * amount/currency/scale, DAG chống cycle lúc publish, aggregate
 * scope = tập đã filter+quyền caller truyền.
 */
public final class GridEngine implements GridFormulaEngine {

    private static final int DIVISION_SCALE = 10;

    // ---------- validate ----------

    @Override
    public List<String> validateComputedColumns(
            List<GridColumnDef> columns) {
        List<String> problems = new ArrayList<>();
        Map<String, GridColumnDef> computed = new LinkedHashMap<>();
        Map<String, GridAst> asts = new LinkedHashMap<>();
        for (GridColumnDef column : nullSafe(columns)) {
            if (!column.isComputed()) {
                continue;
            }
            if (computed.putIfAbsent(column.code(), column) != null) {
                problems.add("Cột computed trùng mã: " + column.code());
                continue;
            }
            try {
                GridAst ast = GridFormulaParser.parse(
                        column.formula().source());
                asts.put(column.code(), ast);
                checkScope(column, ast, problems);
            } catch (GridFormulaException e) {
                problems.add("Cột " + column.code() + ": " + e.getMessage());
            }
        }
        // Thứ tự pha: ROW -> AGGREGATE -> WINDOW; phụ thuộc ngược pha
        // là lỗi định nghĩa, không tính lặng theo thứ tự khai.
        for (Map.Entry<String, GridAst> entry : asts.entrySet()) {
            GridColumnDef column = computed.get(entry.getKey());
            for (String dep : fieldDeps(entry.getValue())) {
                GridColumnDef target = computed.get(dep);
                if (target != null
                        && phase(target) > phase(column)) {
                    problems.add("Cột " + column.code()
                            + " phụ thuộc cột pha sau " + dep);
                }
            }
        }
        String cycle = findCycle(asts.keySet(),
                code -> fieldDeps(asts.get(code)).stream()
                        .filter(asts::containsKey).toList());
        if (cycle != null) {
            problems.add("Công thức cột tạo vòng: " + cycle);
        }
        return problems;
    }

    private void checkScope(GridColumnDef column, GridAst ast,
                            List<String> problems) {
        boolean hasAggregate = containsAggregate(ast);
        boolean hasThisRow = containsThisRow(ast);
        boolean hasBareColumn = containsBareColumn(ast);
        switch (column.formula().scope()) {
            case ROW, COLUMN -> {
                if (hasAggregate || hasBareColumn) {
                    problems.add("Cột " + column.code()
                            + ": scope row không dùng [field]/aggregate,"
                            + " dùng [@field]");
                }
            }
            case AGGREGATE -> {
                if (hasThisRow) {
                    problems.add("Cột " + column.code()
                            + ": scope aggregate không dùng [@field]");
                }
                if (!hasAggregate) {
                    problems.add("Cột " + column.code()
                            + ": scope aggregate cần SUM/COUNT/AVG/MIN/MAX([field])");
                }
            }
            case WINDOW -> {
                if (hasAggregate || hasBareColumn) {
                    problems.add("Cột " + column.code()
                            + ": scope window dùng [@field], không aggregate");
                }
            }
            case CONTROL -> problems.add("Cột " + column.code()
                    + ": scope control chỉ cho RowDef");
        }
    }

    private static int phase(GridColumnDef column) {
        return switch (column.formula().scope()) {
            case ROW, COLUMN -> 0;
            case AGGREGATE -> 1;
            case WINDOW -> 2;
            case CONTROL -> 3;
        };
    }

    @Override
    public List<String> validateReport(List<GridRowDef> rows,
                                       List<GridColumnDef> columns,
                                       List<GridCellDef> cells) {
        List<String> problems = new ArrayList<>();
        Set<String> rowCodes = new LinkedHashSet<>();
        for (GridRowDef row : nullSafe(rows)) {
            if (!rowCodes.add(row.code())) {
                problems.add("RowDef trùng mã: " + row.code());
            }
            if (row.kind() == GridRowDef.Kind.SOURCE
                    && (row.selector() == null
                            || row.selector().accounts().isEmpty())) {
                problems.add("RowDef " + row.code()
                        + ": source cần selector.accounts");
            }
            if ((row.kind() == GridRowDef.Kind.FORMULA
                    || row.kind() == GridRowDef.Kind.TOTAL
                    || row.kind() == GridRowDef.Kind.CONTROL)
                    && (row.formula() == null
                            || row.formula().source() == null
                            || row.formula().source().isBlank())) {
                problems.add("RowDef " + row.code() + ": thiếu formula");
            }
        }
        Set<String> colCodes = new LinkedHashSet<>();
        for (GridColumnDef column : nullSafe(columns)) {
            if (!colCodes.add(column.code())) {
                problems.add("ColumnDef trùng mã: " + column.code());
            }
            if (column.periodOffset() < -1 || column.periodOffset() > 0) {
                problems.add("ColumnDef " + column.code()
                        + ": periodOffset chỉ -1 hoặc 0 ở lát này");
            }
            if (column.dateScope() != null && !Set.of("beforePeriod",
                    "inPeriod", "endPeriod").contains(column.dateScope())) {
                problems.add("ColumnDef " + column.code()
                        + ": dateScope không hợp lệ " + column.dateScope());
            }
        }
        Map<String, GridAst> cellAsts = new HashMap<>();
        for (GridRowDef row : nullSafe(rows)) {
            if (row.formula() == null || row.formula().source() == null) {
                continue;
            }
            try {
                GridAst ast = GridFormulaParser.parse(row.formula().source());
                checkCodeRefs(ast, rowCodes, colCodes,
                        "RowDef " + row.code(), problems);
                for (String col : colCodes) {
                    cellAsts.put(row.code() + "|" + col, ast);
                }
            } catch (GridFormulaException e) {
                problems.add("RowDef " + row.code() + ": " + e.getMessage());
            }
        }
        for (GridCellDef cell : nullSafe(cells)) {
            if (!rowCodes.contains(cell.rowCode())
                    || !colCodes.contains(cell.columnCode())) {
                problems.add("CellDef trỏ mã không tồn tại: "
                        + cell.rowCode() + "/" + cell.columnCode());
                continue;
            }
            if (cell.formula() != null
                    && cell.formula().source() != null) {
                try {
                    GridAst ast = GridFormulaParser.parse(
                            cell.formula().source());
                    checkCodeRefs(ast, rowCodes, colCodes,
                            "CellDef " + cell.rowCode() + "/"
                                    + cell.columnCode(), problems);
                    cellAsts.put(cell.rowCode() + "|" + cell.columnCode(),
                            ast);
                } catch (GridFormulaException e) {
                    problems.add("CellDef " + cell.rowCode() + "/"
                            + cell.columnCode() + ": " + e.getMessage());
                }
            }
        }
        String cycle = findCycle(cellAsts.keySet(), node -> {
            String[] parts = node.split("\\|", 2);
            List<String> deps = new ArrayList<>();
            for (GridAst.CodeRef ref : codeRefs(cellAsts.get(node))) {
                switch (ref.kind()) {
                    case "row" -> deps.add(ref.first() + "|" + parts[1]);
                    case "col" -> deps.add(parts[0] + "|" + ref.first());
                    case "cell" -> deps.add(ref.first() + "|" + ref.second());
                    default -> {
                    }
                }
            }
            return deps.stream().filter(cellAsts::containsKey).toList();
        });
        if (cycle != null) {
            problems.add("Công thức báo cáo tạo vòng: " + cycle);
        }
        return problems;
    }

    private void checkCodeRefs(GridAst ast, Set<String> rowCodes,
                               Set<String> colCodes, String where,
                               List<String> problems) {
        for (GridAst.CodeRef ref : codeRefs(ast)) {
            switch (ref.kind()) {
                case "row" -> {
                    if (!rowCodes.contains(ref.first())) {
                        problems.add(where + ": row(" + ref.first()
                                + ") không tồn tại");
                    }
                }
                case "col" -> {
                    if (!colCodes.contains(ref.first())) {
                        problems.add(where + ": col(" + ref.first()
                                + ") không tồn tại");
                    }
                }
                case "cell" -> {
                    if (!rowCodes.contains(ref.first())
                            || !colCodes.contains(ref.second())) {
                        problems.add(where + ": cell(" + ref.first() + ","
                                + ref.second() + ") không tồn tại");
                    }
                }
                default -> {
                }
            }
        }
        if (containsAggregate(ast) || containsThisRow(ast)
                || containsBareColumn(ast)) {
            problems.add(where
                    + ": công thức báo cáo dùng row()/col()/cell(),"
                    + " không [@field]/[field]");
        }
    }

    // ---------- computed columns ----------

    @Override
    public List<Map<String, Object>> applyRowComputed(
            List<Map<String, Object>> rows, List<GridColumnDef> columns,
            Map<String, GridValue> params) {
        List<GridColumnDef> ordered = topoComputed(columns, 0);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : nullSafe(rows)) {
            Map<String, Object> copy = new LinkedHashMap<>(
                    row == null ? Map.of() : row);
            for (GridColumnDef column : ordered) {
                GridValue value = eval(parse(column), new Ctx(copy,
                        List.of(), params, null, null, null));
                copy.put(column.code(), wrapMoney(column, value));
            }
            out.add(copy);
        }
        return out;
    }

    @Override
    public ComputedResult applyAggregateAndWindow(
            List<Map<String, Object>> filteredSortedRows,
            List<GridColumnDef> columns, Map<String, GridValue> params) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : nullSafe(filteredSortedRows)) {
            rows.add(new LinkedHashMap<>(row == null ? Map.of() : row));
        }
        Map<String, GridValue> summary = new LinkedHashMap<>();
        for (GridColumnDef column : topoComputed(columns, 1)) {
            GridValue value = wrapMoney(column, eval(parse(column),
                    new Ctx(null, rows, params, null, null, null)));
            summary.put(column.code(), value);
            for (Map<String, Object> row : rows) {
                row.put(column.code(), value);
            }
        }
        for (GridColumnDef column : topoComputed(columns, 2)) {
            GridValue running = params == null ? null
                    : params.get("openingBalance");
            if (running == null) {
                running = new GridValue.Num(BigDecimal.ZERO);
            }
            GridAst ast = parse(column);
            for (Map<String, Object> row : rows) {
                GridValue delta = eval(ast, new Ctx(row, List.of(),
                        params, null, null, null));
                running = running.isError() || running.isNull()
                        ? running : addValues(running, delta);
                row.put(column.code(), wrapMoney(column, running));
            }
            summary.put(column.code(), wrapMoney(column, running));
        }
        return new ComputedResult(rows, summary);
    }

    private List<GridColumnDef> topoComputed(List<GridColumnDef> columns,
                                             int phase) {
        Map<String, GridColumnDef> byCode = new LinkedHashMap<>();
        for (GridColumnDef column : nullSafe(columns)) {
            if (column.isComputed() && phase(column) == phase) {
                byCode.put(column.code(), column);
            }
        }
        List<GridColumnDef> ordered = new ArrayList<>();
        Set<String> done = new HashSet<>();
        Set<String> visiting = new HashSet<>();
        for (String code : byCode.keySet()) {
            visitComputed(code, byCode, done, visiting, ordered);
        }
        return ordered;
    }

    private void visitComputed(String code,
                               Map<String, GridColumnDef> byCode,
                               Set<String> done, Set<String> visiting,
                               List<GridColumnDef> ordered) {
        if (done.contains(code) || !byCode.containsKey(code)) {
            return;
        }
        if (!visiting.add(code)) {
            throw new GridFormulaException("CYCLE",
                    "Công thức cột tạo vòng tại " + code);
        }
        for (String dep : fieldDeps(parse(byCode.get(code)))) {
            visitComputed(dep, byCode, done, visiting, ordered);
        }
        visiting.remove(code);
        done.add(code);
        ordered.add(byCode.get(code));
    }

    private GridAst parse(GridColumnDef column) {
        return GridFormulaParser.parse(column.formula().source());
    }

    private GridValue wrapMoney(GridColumnDef column, GridValue value) {
        GridFormulaDef def = column.formula();
        if (def == null || def.currency() == null || value.isError()
                || value.isNull()) {
            return value;
        }
        int scale = def.scale() == null ? 0 : def.scale();
        if (value instanceof GridValue.Num num) {
            return new GridValue.Money(
                    num.value().setScale(scale, RoundingMode.HALF_UP),
                    def.currency(), scale);
        }
        if (value instanceof GridValue.Money money
                && money.currency().equals(def.currency())) {
            return new GridValue.Money(
                    money.amount().setScale(scale, RoundingMode.HALF_UP),
                    def.currency(), scale);
        }
        return GridValue.err("#VALUE!",
                "Kết quả không khớp currency " + def.currency());
    }

    // ---------- report RowDef x ColumnDef ----------

    @Override
    public ReportResult evaluateReport(List<GridRowDef> rows,
                                       List<GridColumnDef> columns,
                                       List<GridCellDef> cells,
                                       List<Map<String, Object>> journalLines,
                                       Map<String, GridValue> params) {
        Map<String, GridRowDef> rowByCode = new LinkedHashMap<>();
        nullSafe(rows).forEach(r -> rowByCode.put(r.code(), r));
        Map<String, GridColumnDef> colByCode = new LinkedHashMap<>();
        nullSafe(columns).forEach(c -> colByCode.put(c.code(), c));
        Map<String, GridCellDef> cellByKey = new HashMap<>();
        nullSafe(cells).forEach(c -> cellByKey.put(
                c.rowCode() + "|" + c.columnCode(), c));
        Map<String, GridValue> memo = new HashMap<>();
        Set<String> visiting = new HashSet<>();

        java.util.function.BiFunction<String, String, GridValue> resolve =
                new java.util.function.BiFunction<>() {
                    @Override
                    public GridValue apply(String rowCode, String colCode) {
                        String key = rowCode + "|" + colCode;
                        if (memo.containsKey(key)) {
                            return memo.get(key);
                        }
                        GridRowDef row = rowByCode.get(rowCode);
                        GridColumnDef column = colByCode.get(colCode);
                        if (row == null || column == null) {
                            return GridValue.err("#REF!",
                                    "Mã không tồn tại: " + key);
                        }
                        if (!visiting.add(key)) {
                            return GridValue.err("#CYCLE!",
                                    "Vòng công thức tại " + key);
                        }
                        GridValue value;
                        GridCellDef cell = cellByKey.get(key);
                        if (cell != null && cell.value() != null) {
                            value = cell.value();
                        } else if (cell != null && cell.formula() != null
                                && cell.formula().source() != null) {
                            value = evalReportFormula(
                                    cell.formula().source(), rowCode,
                                    colCode, this, params);
                        } else if (row.kind() == GridRowDef.Kind.HEADING) {
                            value = GridValue.NULL;
                        } else if (row.kind() == GridRowDef.Kind.SOURCE) {
                            value = sourceCell(row, column, journalLines,
                                    params);
                        } else if (row.formula() != null
                                && row.formula().source() != null) {
                            value = evalReportFormula(
                                    row.formula().source(), rowCode,
                                    colCode, this, params);
                        } else {
                            value = GridValue.NULL;
                        }
                        visiting.remove(key);
                        memo.put(key, value);
                        return value;
                    }
                };

        Map<String, Map<String, GridValue>> matrix = new LinkedHashMap<>();
        List<ControlCheck> controls = new ArrayList<>();
        for (GridRowDef row : nullSafe(rows)) {
            Map<String, GridValue> line = new LinkedHashMap<>();
            for (GridColumnDef column : nullSafe(columns)) {
                GridValue value = resolve.apply(row.code(), column.code());
                line.put(column.code(), value);
                if (row.kind() == GridRowDef.Kind.CONTROL) {
                    boolean passed = value instanceof GridValue.Num num
                            && num.value().signum() == 0
                            || value instanceof GridValue.Bool bool
                                    && bool.value();
                    controls.add(new ControlCheck(row.code(),
                            column.code(), value, passed));
                }
            }
            matrix.put(row.code(), line);
        }
        Set<String> unmapped = new TreeSet<>();
        for (Map<String, Object> line : nullSafe(journalLines)) {
            String account = text(line.get("accountCode"));
            if (account == null) {
                continue;
            }
            boolean mapped = nullSafe(rows).stream()
                    .filter(r -> r.kind() == GridRowDef.Kind.SOURCE
                            && r.selector() != null)
                    .anyMatch(r -> accountMatches(
                            r.selector().accounts(), account));
            if (!mapped) {
                unmapped.add(account);
            }
        }
        return new ReportResult(matrix, controls, List.copyOf(unmapped));
    }

    private GridValue evalReportFormula(
            String source, String rowCode, String colCode,
            java.util.function.BiFunction<String, String, GridValue> resolve,
            Map<String, GridValue> params) {
        try {
            return eval(GridFormulaParser.parse(source),
                    new Ctx(null, List.of(), params, resolve, rowCode,
                            colCode));
        } catch (GridFormulaException e) {
            return GridValue.err("#VALUE!", e.getMessage());
        }
    }

    private GridValue sourceCell(GridRowDef row, GridColumnDef column,
                                 List<Map<String, Object>> journalLines,
                                 Map<String, GridValue> params) {
        String periodStart = paramText(params, "periodStart");
        String periodEnd = paramText(params, "periodEnd");
        if (periodStart == null || periodEnd == null) {
            return GridValue.err("#REF!",
                    "Thiếu param periodStart/periodEnd");
        }
        String scope = column.dateScope() == null ? "endPeriod"
                : column.dateScope();
        String measure = column.measure() != null ? column.measure()
                : row.selector().measure() != null
                        ? row.selector().measure() : "balance";
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> line : nullSafe(journalLines)) {
            String account = text(line.get("accountCode"));
            if (account == null || !accountMatches(
                    row.selector().accounts(), account)) {
                continue;
            }
            boolean dimensionOk = true;
            for (Map.Entry<String, String> filter
                    : row.selector().dimensionFilter().entrySet()) {
                if (!filter.getValue().equals(
                        text(line.get(filter.getKey())))) {
                    dimensionOk = false;
                }
            }
            if (!dimensionOk) {
                continue;
            }
            String date = dateText(line.get("effectiveDate"));
            if (date == null) {
                return GridValue.err("#VALUE!",
                        "Journal line thiếu effectiveDate hợp lệ");
            }
            boolean include = switch (scope) {
                case "beforePeriod" -> date.compareTo(periodStart) < 0;
                case "inPeriod" -> date.compareTo(periodStart) >= 0
                        && date.compareTo(periodEnd) <= 0;
                default -> column.periodOffset() == -1
                        ? date.compareTo(periodStart) < 0
                        : date.compareTo(periodEnd) <= 0;
            };
            if (!include) {
                continue;
            }
            GridValue debit = toValue(line.get("debit"));
            GridValue credit = toValue(line.get("credit"));
            if (debit.isError()) {
                return debit;
            }
            if (credit.isError()) {
                return credit;
            }
            BigDecimal d = decimalOrZero(debit);
            BigDecimal c = decimalOrZero(credit);
            total = total.add(switch (measure) {
                case "debit" -> d;
                case "credit" -> c;
                default -> d.subtract(c);
            });
        }
        int sign = row.selector().sign() * column.sign();
        return new GridValue.Num(sign < 0 ? total.negate() : total);
    }

    private static boolean accountMatches(List<String> patterns,
                                          String account) {
        for (String pattern : patterns) {
            if (pattern.endsWith("*")) {
                if (account.startsWith(
                        pattern.substring(0, pattern.length() - 1))) {
                    return true;
                }
            } else if (pattern.equals(account)) {
                return true;
            }
        }
        return false;
    }

    // ---------- ledger S03b ----------

    @Override
    public LedgerResult evaluateLedger(
            List<Map<String, Object>> journalLines, String accountCode,
            String periodStart, String periodEnd) {
        Map<String, List<Map<String, Object>>> byJournal = new HashMap<>();
        for (Map<String, Object> line : nullSafe(journalLines)) {
            String journalId = text(line.get("journalId"));
            if (journalId != null) {
                byJournal.computeIfAbsent(journalId,
                        k -> new ArrayList<>()).add(line);
            }
        }
        BigDecimal opening = BigDecimal.ZERO;
        List<Map<String, Object>> inPeriod = new ArrayList<>();
        for (Map<String, Object> line : nullSafe(journalLines)) {
            if (!accountCode.equals(text(line.get("accountCode")))) {
                continue;
            }
            String date = dateText(line.get("effectiveDate"));
            if (date == null) {
                continue;
            }
            BigDecimal net = decimalOrZero(toValue(line.get("debit")))
                    .subtract(decimalOrZero(toValue(line.get("credit"))));
            if (date.compareTo(periodStart) < 0) {
                opening = opening.add(net);
            } else if (date.compareTo(periodEnd) <= 0) {
                inPeriod.add(line);
            }
        }
        inPeriod.sort(Comparator
                .comparing((Map<String, Object> l) ->
                        dateText(l.get("effectiveDate")))
                .thenComparingLong(l -> seqOf(l)));
        BigDecimal running = opening;
        BigDecimal totalDebit = BigDecimal.ZERO;
        BigDecimal totalCredit = BigDecimal.ZERO;
        List<LedgerLine> lines = new ArrayList<>();
        for (Map<String, Object> line : inPeriod) {
            BigDecimal debit = decimalOrZero(toValue(line.get("debit")));
            BigDecimal credit = decimalOrZero(toValue(line.get("credit")));
            totalDebit = totalDebit.add(debit);
            totalCredit = totalCredit.add(credit);
            running = running.add(debit).subtract(credit);
            String journalId = text(line.get("journalId"));
            Set<String> counterparts = new LinkedHashSet<>();
            for (Map<String, Object> other
                    : byJournal.getOrDefault(journalId, List.of())) {
                String otherAccount = text(other.get("accountCode"));
                if (otherAccount != null
                        && !otherAccount.equals(accountCode)) {
                    counterparts.add(otherAccount);
                }
            }
            lines.add(new LedgerLine(journalId,
                    dateText(line.get("effectiveDate")), seqOf(line),
                    counterparts.isEmpty() ? null
                            : String.join(",", counterparts),
                    new GridValue.Num(debit), new GridValue.Num(credit),
                    new GridValue.Num(running)));
        }
        return new LedgerResult(new GridValue.Num(opening), lines,
                new GridValue.Num(totalDebit),
                new GridValue.Num(totalCredit),
                new GridValue.Num(opening.add(totalDebit)
                        .subtract(totalCredit)));
    }

    private static long seqOf(Map<String, Object> line) {
        Object seq = line.get("seq");
        return seq instanceof Number number ? number.longValue() : 0L;
    }

    // ---------- evaluator ----------

    private record Ctx(Map<String, Object> row,
                       List<Map<String, Object>> scope,
                       Map<String, GridValue> params,
                       java.util.function.BiFunction<String, String,
                               GridValue> cells,
                       String rowCode, String colCode) {
    }

    private GridValue eval(GridAst ast, Ctx ctx) {
        return switch (ast) {
            case GridAst.Literal literal -> literal.value();
            case GridAst.FieldRef ref -> fieldValue(ref, ctx);
            case GridAst.CodeRef ref -> codeValue(ref, ctx);
            case GridAst.Unary unary -> unaryValue(unary, ctx);
            case GridAst.Binary binary -> binaryValue(binary, ctx);
            case GridAst.Call call -> callValue(call, ctx);
        };
    }

    private GridValue fieldValue(GridAst.FieldRef ref, Ctx ctx) {
        if (!ref.thisRow()) {
            return GridValue.err("#VALUE!",
                    "[field] chỉ dùng trong aggregate SUM([field])");
        }
        if (ctx.row() == null) {
            return GridValue.err("#REF!", "Không có dòng hiện tại");
        }
        // Dòng grid thưa field (journal chỉ có debit hoặc credit):
        // field vắng mặt là blank = Null, khác "" và khác 0. Gõ sai
        // tên field cho Null lặng — validate schema khi biết schema
        // là carry-over, không đổi thành #REF! phá dòng thưa.
        if (!hasPath(ctx.row(), ref.field())) {
            return GridValue.NULL;
        }
        return toValue(path(ctx.row(), ref.field()));
    }

    private GridValue codeValue(GridAst.CodeRef ref, Ctx ctx) {
        return switch (ref.kind()) {
            case "param" -> ctx.params() != null
                    && ctx.params().containsKey(ref.first())
                            ? ctx.params().get(ref.first())
                            : GridValue.err("#REF!",
                                    "Param không tồn tại: " + ref.first());
            case "row" -> ctx.cells() == null
                    ? GridValue.err("#REF!", "row() ngoài báo cáo")
                    : ctx.cells().apply(ref.first(), ctx.colCode());
            case "col" -> ctx.cells() == null
                    ? GridValue.err("#REF!", "col() ngoài báo cáo")
                    : ctx.cells().apply(ctx.rowCode(), ref.first());
            case "cell" -> ctx.cells() == null
                    ? GridValue.err("#REF!", "cell() ngoài báo cáo")
                    : ctx.cells().apply(ref.first(), ref.second());
            default -> GridValue.err("#REF!", "Tham chiếu lạ");
        };
    }

    private GridValue unaryValue(GridAst.Unary unary, Ctx ctx) {
        GridValue value = eval(unary.operand(), ctx);
        if (value.isError() || value.isNull()) {
            return value;
        }
        if (unary.op().equals("NOT")) {
            return value instanceof GridValue.Bool bool
                    ? new GridValue.Bool(!bool.value())
                    : GridValue.err("#VALUE!", "NOT cần boolean");
        }
        if (value instanceof GridValue.Num num) {
            return new GridValue.Num(num.value().negate());
        }
        if (value instanceof GridValue.Money money) {
            return new GridValue.Money(money.amount().negate(),
                    money.currency(), money.scale());
        }
        return GridValue.err("#VALUE!", "Dấu trừ cần số");
    }

    private GridValue binaryValue(GridAst.Binary binary, Ctx ctx) {
        String op = binary.op();
        if (op.equals("AND") || op.equals("OR")) {
            GridValue left = eval(binary.left(), ctx);
            if (left instanceof GridValue.Bool bool
                    && (op.equals("OR") == bool.value())) {
                return bool;
            }
            GridValue right = eval(binary.right(), ctx);
            if (left.isError()) {
                return left;
            }
            if (right.isError()) {
                return right;
            }
            if (left.isNull() || right.isNull()) {
                GridValue other = left.isNull() ? right : left;
                if (other instanceof GridValue.Bool bool
                        && (op.equals("OR") == bool.value())) {
                    return bool;
                }
                return GridValue.NULL;
            }
            if (left instanceof GridValue.Bool l
                    && right instanceof GridValue.Bool r) {
                return new GridValue.Bool(op.equals("AND")
                        ? l.value() && r.value()
                        : l.value() || r.value());
            }
            return GridValue.err("#VALUE!", op + " cần boolean");
        }
        GridValue left = eval(binary.left(), ctx);
        if (left.isError()) {
            return left;
        }
        GridValue right = eval(binary.right(), ctx);
        if (right.isError()) {
            return right;
        }
        return switch (op) {
            case "+", "-", "*", "/", "%" -> arithmetic(op, left, right);
            case "&" -> concat(left, right);
            default -> compare(op, left, right);
        };
    }

    private GridValue arithmetic(String op, GridValue left,
                                 GridValue right) {
        if (left.isNull() || right.isNull()) {
            return GridValue.NULL;
        }
        if (op.equals("+")) {
            return addValues(left, right);
        }
        if (op.equals("-")) {
            return addValues(left, negate(right));
        }
        if (left instanceof GridValue.Num l
                && right instanceof GridValue.Num r) {
            return switch (op) {
                case "*" -> new GridValue.Num(l.value().multiply(r.value()));
                case "/" -> r.value().signum() == 0
                        ? GridValue.err("#DIV/0!", "Chia cho 0")
                        : new GridValue.Num(divide(l.value(), r.value()));
                default -> r.value().signum() == 0
                        ? GridValue.err("#DIV/0!", "Chia dư cho 0")
                        : new GridValue.Num(l.value().remainder(r.value()));
            };
        }
        if (left instanceof GridValue.Money money
                && right instanceof GridValue.Num num && op.equals("*")) {
            return new GridValue.Money(money.amount().multiply(num.value()),
                    money.currency(), money.scale());
        }
        if (left instanceof GridValue.Num num
                && right instanceof GridValue.Money money && op.equals("*")) {
            return new GridValue.Money(money.amount().multiply(num.value()),
                    money.currency(), money.scale());
        }
        if (left instanceof GridValue.Money money
                && right instanceof GridValue.Num num && op.equals("/")) {
            return num.value().signum() == 0
                    ? GridValue.err("#DIV/0!", "Chia cho 0")
                    : new GridValue.Money(divide(money.amount(), num.value()),
                            money.currency(), money.scale());
        }
        if (left instanceof GridValue.Money l
                && right instanceof GridValue.Money r && op.equals("/")) {
            if (!l.currency().equals(r.currency())) {
                return GridValue.err("#VALUE!", "Khác currency");
            }
            return r.amount().signum() == 0
                    ? GridValue.err("#DIV/0!", "Chia cho 0")
                    : new GridValue.Num(divide(l.amount(), r.amount()));
        }
        return GridValue.err("#VALUE!",
                "Toán tử " + op + " không áp dụng cho kiểu này"
                        + " (không coercion text sang số)");
    }

    private GridValue addValues(GridValue left, GridValue right) {
        if (left.isError()) {
            return left;
        }
        if (right.isError()) {
            return right;
        }
        if (left.isNull() || right.isNull()) {
            return GridValue.NULL;
        }
        if (left instanceof GridValue.Num l
                && right instanceof GridValue.Num r) {
            return new GridValue.Num(l.value().add(r.value()));
        }
        if (left instanceof GridValue.Money l
                && right instanceof GridValue.Money r) {
            return l.currency().equals(r.currency())
                    ? new GridValue.Money(l.amount().add(r.amount()),
                            l.currency(), Math.max(l.scale(), r.scale()))
                    : GridValue.err("#VALUE!", "Khác currency");
        }
        return GridValue.err("#VALUE!",
                "Cộng không áp dụng cho kiểu này");
    }

    private GridValue negate(GridValue value) {
        if (value instanceof GridValue.Num num) {
            return new GridValue.Num(num.value().negate());
        }
        if (value instanceof GridValue.Money money) {
            return new GridValue.Money(money.amount().negate(),
                    money.currency(), money.scale());
        }
        return value;
    }

    private GridValue concat(GridValue left, GridValue right) {
        if (left.isNull() || right.isNull()) {
            return GridValue.NULL;
        }
        return new GridValue.Str(stringify(left) + stringify(right));
    }

    private String stringify(GridValue value) {
        return switch (value) {
            case GridValue.Num num -> num.value().stripTrailingZeros()
                    .toPlainString();
            case GridValue.Money money -> money.amount()
                    .stripTrailingZeros().toPlainString();
            case GridValue.Str str -> str.value();
            case GridValue.Bool bool -> bool.value() ? "TRUE" : "FALSE";
            case GridValue.Null ignored -> "";
            case GridValue.Err err -> err.code();
        };
    }

    private GridValue compare(String op, GridValue left, GridValue right) {
        if (left.isNull() || right.isNull()) {
            return GridValue.NULL;
        }
        Integer cmp = null;
        if (left instanceof GridValue.Num l
                && right instanceof GridValue.Num r) {
            cmp = l.value().compareTo(r.value());
        } else if (left instanceof GridValue.Money l
                && right instanceof GridValue.Money r) {
            if (!l.currency().equals(r.currency())) {
                return GridValue.err("#VALUE!", "Khác currency");
            }
            cmp = l.amount().compareTo(r.amount());
        } else if (left instanceof GridValue.Str l
                && right instanceof GridValue.Str r) {
            cmp = l.value().compareTo(r.value());
        } else if (left instanceof GridValue.Bool l
                && right instanceof GridValue.Bool r) {
            cmp = Boolean.compare(l.value(), r.value());
        }
        if (cmp == null) {
            return switch (op) {
                case "=" -> new GridValue.Bool(false);
                case "<>" -> new GridValue.Bool(true);
                default -> GridValue.err("#VALUE!",
                        "So sánh thứ tự giữa hai kiểu khác nhau");
            };
        }
        boolean result = switch (op) {
            case "=" -> cmp == 0;
            case "<>" -> cmp != 0;
            case "<" -> cmp < 0;
            case "<=" -> cmp <= 0;
            case ">" -> cmp > 0;
            default -> cmp >= 0;
        };
        return new GridValue.Bool(result);
    }

    private GridValue callValue(GridAst.Call call, Ctx ctx) {
        String fn = call.function();
        if (GridFormulaParser.AGGREGATES.contains(fn)) {
            return aggregate(fn,
                    ((GridAst.FieldRef) call.args().get(0)).field(), ctx);
        }
        switch (fn) {
            case "IF" -> {
                GridValue cond = eval(call.args().get(0), ctx);
                if (cond.isError() || cond.isNull()) {
                    return cond;
                }
                if (!(cond instanceof GridValue.Bool bool)) {
                    return GridValue.err("#VALUE!", "IF cần boolean");
                }
                return eval(call.args().get(bool.value() ? 1 : 2), ctx);
            }
            case "IFERROR" -> {
                GridValue value = eval(call.args().get(0), ctx);
                return value.isError()
                        ? eval(call.args().get(1), ctx) : value;
            }
            case "COALESCE" -> {
                for (GridAst arg : call.args()) {
                    GridValue value = eval(arg, ctx);
                    if (value.isError()) {
                        return value;
                    }
                    if (!value.isNull()) {
                        return value;
                    }
                }
                return GridValue.NULL;
            }
            case "ISNULL" -> {
                GridValue value = eval(call.args().get(0), ctx);
                return value.isError() ? value
                        : new GridValue.Bool(value.isNull());
            }
            default -> {
                List<GridValue> args = new ArrayList<>();
                for (GridAst arg : call.args()) {
                    GridValue value = eval(arg, ctx);
                    if (value.isError()) {
                        return value;
                    }
                    args.add(value);
                }
                return scalar(fn, args);
            }
        }
    }

    private GridValue scalar(String fn, List<GridValue> args) {
        if (args.stream().anyMatch(GridValue::isNull)
                && !fn.equals("CONCAT")) {
            return GridValue.NULL;
        }
        return switch (fn) {
            case "ABS" -> args.get(0) instanceof GridValue.Num num
                    ? new GridValue.Num(num.value().abs())
                    : args.get(0) instanceof GridValue.Money money
                            ? new GridValue.Money(money.amount().abs(),
                                    money.currency(), money.scale())
                            : GridValue.err("#VALUE!", "ABS cần số");
            case "ROUND" -> round(args.get(0), args.get(1));
            case "LEN" -> args.get(0) instanceof GridValue.Str str
                    ? new GridValue.Num(
                            BigDecimal.valueOf(str.value().length()))
                    : GridValue.err("#VALUE!", "LEN cần chuỗi");
            case "UPPER" -> args.get(0) instanceof GridValue.Str str
                    ? new GridValue.Str(str.value().toUpperCase())
                    : GridValue.err("#VALUE!", "UPPER cần chuỗi");
            case "LOWER" -> args.get(0) instanceof GridValue.Str str
                    ? new GridValue.Str(str.value().toLowerCase())
                    : GridValue.err("#VALUE!", "LOWER cần chuỗi");
            case "TRIM" -> args.get(0) instanceof GridValue.Str str
                    ? new GridValue.Str(str.value().trim())
                    : GridValue.err("#VALUE!", "TRIM cần chuỗi");
            case "CONCAT" -> {
                if (args.stream().anyMatch(GridValue::isNull)) {
                    yield GridValue.NULL;
                }
                StringBuilder out = new StringBuilder();
                args.forEach(a -> out.append(stringify(a)));
                yield new GridValue.Str(out.toString());
            }
            default -> GridValue.err("#NAME?", "Hàm lạ " + fn);
        };
    }

    private GridValue round(GridValue value, GridValue digits) {
        if (!(digits instanceof GridValue.Num d)) {
            return GridValue.err("#VALUE!", "ROUND cần số chữ số");
        }
        int scale = d.value().intValue();
        if (scale < -10 || scale > 30) {
            return GridValue.err("#VALUE!", "ROUND scale ngoài -10..30");
        }
        if (value instanceof GridValue.Num num) {
            return new GridValue.Num(
                    num.value().setScale(scale, RoundingMode.HALF_UP));
        }
        if (value instanceof GridValue.Money money) {
            return new GridValue.Money(
                    money.amount().setScale(scale, RoundingMode.HALF_UP),
                    money.currency(), scale);
        }
        return GridValue.err("#VALUE!", "ROUND cần số");
    }

    private GridValue aggregate(String fn, String field, Ctx ctx) {
        List<GridValue> values = new ArrayList<>();
        for (Map<String, Object> row : ctx.scope()) {
            if (!hasPath(row, field)) {
                continue;
            }
            GridValue value = toValue(path(row, field));
            if (value.isError()) {
                return value;
            }
            if (!value.isNull()) {
                values.add(value);
            }
        }
        if (fn.equals("COUNT")) {
            return new GridValue.Num(BigDecimal.valueOf(values.size()));
        }
        if (values.isEmpty()) {
            return fn.equals("SUM")
                    ? new GridValue.Num(BigDecimal.ZERO) : GridValue.NULL;
        }
        GridValue total = values.get(0);
        if (!(total instanceof GridValue.Num)
                && !(total instanceof GridValue.Money)) {
            return GridValue.err("#VALUE!",
                    fn + " cần cột số, nhận kiểu khác");
        }
        for (int i = 1; i < values.size(); i++) {
            GridValue value = values.get(i);
            total = switch (fn) {
                case "SUM", "AVG" -> addValues(total, value);
                case "MIN" -> compare("<", value, total)
                        instanceof GridValue.Bool b && b.value()
                                ? value : total;
                default -> compare(">", value, total)
                        instanceof GridValue.Bool b && b.value()
                                ? value : total;
            };
            if (total.isError()) {
                return total;
            }
        }
        if (fn.equals("AVG")) {
            BigDecimal count = BigDecimal.valueOf(values.size());
            if (total instanceof GridValue.Num num) {
                return new GridValue.Num(divide(num.value(), count));
            }
            GridValue.Money money = (GridValue.Money) total;
            return new GridValue.Money(divide(money.amount(), count),
                    money.currency(), money.scale());
        }
        return total;
    }

    // ---------- helpers ----------

    private static BigDecimal divide(BigDecimal left, BigDecimal right) {
        BigDecimal result = left.divide(right, DIVISION_SCALE,
                RoundingMode.HALF_UP);
        return result.signum() == 0 ? BigDecimal.ZERO
                : result.stripTrailingZeros();
    }

    static GridValue toValue(Object raw) {
        return switch (raw) {
            case null -> GridValue.NULL;
            case GridValue value -> value;
            case BigDecimal decimal -> new GridValue.Num(decimal);
            case Byte b -> new GridValue.Num(BigDecimal.valueOf(b));
            case Short s -> new GridValue.Num(BigDecimal.valueOf(s));
            case Integer i -> new GridValue.Num(BigDecimal.valueOf(i));
            case Long l -> new GridValue.Num(BigDecimal.valueOf(l));
            case Boolean bool -> new GridValue.Bool(bool);
            case String str -> new GridValue.Str(str);
            case Float ignored -> GridValue.err("#VALUE!",
                    "Float không được dùng cho decimal chính xác");
            case Double ignored -> GridValue.err("#VALUE!",
                    "Double không được dùng cho decimal chính xác");
            default -> GridValue.err("#VALUE!",
                    "Kiểu giá trị không hỗ trợ: "
                            + raw.getClass().getSimpleName());
        };
    }

    private static BigDecimal decimalOrZero(GridValue value) {
        return value instanceof GridValue.Num num ? num.value()
                : BigDecimal.ZERO;
    }

    private static String text(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    private static String dateText(Object raw) {
        String value = text(raw);
        if (value == null || value.length() < 10) {
            return null;
        }
        String date = value.substring(0, 10);
        try {
            LocalDate.parse(date);
            return date;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String paramText(Map<String, GridValue> params,
                                    String code) {
        GridValue value = params == null ? null : params.get(code);
        return value instanceof GridValue.Str str ? str.value() : null;
    }

    private static boolean hasPath(Map<String, Object> row, String field) {
        Object current = row;
        for (String segment : field.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)
                    || !map.containsKey(segment)) {
                return false;
            }
            current = map.get(segment);
        }
        return true;
    }

    private static Object path(Map<String, Object> row, String field) {
        Object current = row;
        for (String segment : field.split("\\.")) {
            current = ((Map<?, ?>) current).get(segment);
        }
        return current;
    }

    private static <T> List<T> nullSafe(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static List<String> fieldDeps(GridAst ast) {
        List<String> deps = new ArrayList<>();
        collect(ast, deps, null);
        return deps;
    }

    private static List<GridAst.CodeRef> codeRefs(GridAst ast) {
        List<GridAst.CodeRef> refs = new ArrayList<>();
        collect(ast, null, refs);
        return refs;
    }

    private static void collect(GridAst ast, List<String> fields,
                                List<GridAst.CodeRef> codes) {
        if (ast == null) {
            return;
        }
        switch (ast) {
            case GridAst.FieldRef ref -> {
                if (fields != null) {
                    fields.add(ref.field());
                }
            }
            case GridAst.CodeRef ref -> {
                if (codes != null) {
                    codes.add(ref);
                }
            }
            case GridAst.Unary unary -> collect(unary.operand(), fields,
                    codes);
            case GridAst.Binary binary -> {
                collect(binary.left(), fields, codes);
                collect(binary.right(), fields, codes);
            }
            case GridAst.Call call -> call.args().forEach(
                    arg -> collect(arg, fields, codes));
            case GridAst.Literal ignored -> {
            }
        }
    }

    private static boolean containsAggregate(GridAst ast) {
        if (ast instanceof GridAst.Call call) {
            return GridFormulaParser.AGGREGATES.contains(call.function())
                    || call.args().stream()
                            .anyMatch(GridEngine::containsAggregate);
        }
        if (ast instanceof GridAst.Binary binary) {
            return containsAggregate(binary.left())
                    || containsAggregate(binary.right());
        }
        if (ast instanceof GridAst.Unary unary) {
            return containsAggregate(unary.operand());
        }
        return false;
    }

    private static boolean containsThisRow(GridAst ast) {
        return fieldRefKind(ast, true);
    }

    private static boolean containsBareColumn(GridAst ast) {
        // [field] ngoài aggregate: parser chỉ cho [field] trong
        // aggregate hoặc đứng một mình; đứng một mình là bare.
        if (ast instanceof GridAst.FieldRef ref) {
            return !ref.thisRow();
        }
        if (ast instanceof GridAst.Call call) {
            if (GridFormulaParser.AGGREGATES.contains(call.function())) {
                return false;
            }
            return call.args().stream()
                    .anyMatch(GridEngine::containsBareColumn);
        }
        if (ast instanceof GridAst.Binary binary) {
            return containsBareColumn(binary.left())
                    || containsBareColumn(binary.right());
        }
        if (ast instanceof GridAst.Unary unary) {
            return containsBareColumn(unary.operand());
        }
        return false;
    }

    private static boolean fieldRefKind(GridAst ast, boolean thisRow) {
        if (ast instanceof GridAst.FieldRef ref) {
            return ref.thisRow() == thisRow;
        }
        if (ast instanceof GridAst.Call call) {
            return call.args().stream()
                    .anyMatch(arg -> fieldRefKind(arg, thisRow));
        }
        if (ast instanceof GridAst.Binary binary) {
            return fieldRefKind(binary.left(), thisRow)
                    || fieldRefKind(binary.right(), thisRow);
        }
        if (ast instanceof GridAst.Unary unary) {
            return fieldRefKind(unary.operand(), thisRow);
        }
        return false;
    }

    private static String findCycle(Set<String> nodes,
                                    java.util.function.Function<String,
                                            List<String>> deps) {
        Set<String> done = new HashSet<>();
        List<String> stack = new ArrayList<>();
        for (String node : nodes) {
            String cycle = dfsCycle(node, deps, done, stack);
            if (cycle != null) {
                return cycle;
            }
        }
        return null;
    }

    private static String dfsCycle(String node,
                                   java.util.function.Function<String,
                                           List<String>> deps,
                                   Set<String> done, List<String> stack) {
        if (done.contains(node)) {
            return null;
        }
        int at = stack.indexOf(node);
        if (at >= 0) {
            List<String> cycle = new ArrayList<>(stack.subList(at,
                    stack.size()));
            cycle.add(node);
            return String.join(" -> ", cycle);
        }
        stack.add(node);
        for (String dep : deps.apply(node)) {
            String cycle = dfsCycle(dep, deps, done, stack);
            if (cycle != null) {
                return cycle;
            }
        }
        stack.remove(stack.size() - 1);
        done.add(node);
        return null;
    }
}
