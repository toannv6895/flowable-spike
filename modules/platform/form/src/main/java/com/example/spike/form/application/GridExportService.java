package com.example.spike.form.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.form.domain.GridTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;

/**
 * Export the exact grid view (filter/filterTree/keyword/sort/group/
 * visible columns in view order) as CSV or XLSX.
 *
 * <p>Adopt, not build: XLSX via Apache POI SXSSF streaming workbook
 * (already a platform dependency, Apache-2.0) with inline strings so
 * the shared-strings table cannot grow unbounded; CSV is RFC 4180
 * quoting written directly (no library needed for one writer).
 * Formula injection (OWASP CSV injection): any string cell whose
 * first non-space character is one of {@code = + - @ | %} or that
 * starts with tab/CR is prefixed with a single quote in both
 * formats; XLSX string cells are never written as formulas.
 * Grouped views export group header rows with measure totals
 * between the detail rows of each group. Hard row cap: exceeding
 * it is an error, never a silently truncated file.
 */
@Service
public class GridExportService {

    public record ExportResult(byte[] bytes, String contentType, String filename,
                               int rowCount) {
    }

    record Column(String field, String label) {
    }

    private final FormQueryTableService queryTableService;

    public GridExportService(FormQueryTableService queryTableService) {
        this.queryTableService = queryTableService;
    }

    public ExportResult export(String userId, String tenantId, Set<String> groups,
                               JsonNode body) {
        return export(userId, tenantId, groups, body,
                GridTypes.MAX_EXPORT_ROWS);
    }

    public ExportResult export(String userId, String tenantId, Set<String> groups,
                               JsonNode body, int maxRows) {
        String format = GridRowValues.text(body, GridTypes.FORMAT);
        if (format == null) {
            format = GridTypes.FORMAT_CSV;
        }
        if (!GridTypes.FORMAT_CSV.equals(format)
                && !GridTypes.FORMAT_XLSX.equals(format)) {
            throw GridRowValues.invalid("export format must be csv or xlsx");
        }
        Set<String> masked = queryTableService.effectiveMasked(userId,
                tenantId, groups, body,
                GridRowValues.text(body, "definitionKey"));
        List<Column> columns = parseColumns(body.get(GridTypes.COLUMNS), masked);
        List<String> groupBy = GridRowValues.parseFieldList(
                body.get(GridTypes.GROUP_BY), "groupBy", GridTypes.MAX_GROUP_FIELDS);
        groupBy.forEach(f -> GridRowValues.requireNotMasked(f, masked, "groupBy"));
        List<GridAggregates.Measure> measures = GridAggregates.parseMeasures(
                body.get(GridTypes.AGGREGATES), masked);

        List<ObjectNode> pushed = queryTableService.exportRows(userId,
                tenantId, groups, body, maxRows);
        List<ObjectNode> rows;
        String definitionKey = GridRowValues.text(body, "definitionKey");
        if (pushed != null) {
            rows = pushed;
        } else {
            var view = queryTableService.filteredView(userId, tenantId,
                    groups, body);
            rows = view.rows();
            definitionKey = view.definitionKey();
        }
        if (rows.size() > maxRows) {
            throw GridRowValues.tooLarge("export exceeds "
                    + maxRows + " rows; narrow the filter");
        }
        if (columns.isEmpty()) {
            columns = inferColumns(rows, masked);
        }
        List<List<String>> table = buildTable(rows, columns, groupBy, measures,
                FormQueryTableService.parseMinCellSize(body));
        String baseName = safeFileName(definitionKey);
        if (GridTypes.FORMAT_CSV.equals(format)) {
            return new ExportResult(toCsv(table).getBytes(StandardCharsets.UTF_8),
                    "text/csv;charset=UTF-8", baseName + "-export.csv", rows.size());
        }
        return new ExportResult(toXlsx(table, columns),
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                baseName + "-export.xlsx", rows.size());
    }

    private List<Column> parseColumns(JsonNode node, Set<String> masked) {
        List<Column> columns = new ArrayList<>();
        if (node == null || node.isNull()) {
            return columns;
        }
        if (!node.isArray() || node.size() > GridTypes.MAX_EXPORT_COLUMNS) {
            throw GridRowValues.invalid("columns must be an array of at most "
                    + GridTypes.MAX_EXPORT_COLUMNS + " {field, label?}");
        }
        for (JsonNode entry : node) {
            String field;
            String label;
            if (entry != null && entry.isString()) {
                field = entry.asString();
                label = field;
            } else if (entry != null && entry.isObject()) {
                field = GridRowValues.text(entry, GridTypes.FIELD);
                label = GridRowValues.text(entry, "label");
                if (label == null || label.isBlank()) {
                    label = field;
                }
            } else {
                throw GridRowValues.invalid("columns entries must be field names "
                        + "or {field, label} objects");
            }
            GridRowValues.requireField(field, "column field");
            GridRowValues.requireNotMasked(field, masked, "export column");
            columns.add(new Column(field, label));
        }
        return columns;
    }

    private List<Column> inferColumns(List<ObjectNode> rows, Set<String> masked) {
        List<Column> columns = new ArrayList<>();
        if (rows.isEmpty()) {
            return columns;
        }
        rows.get(0).propertyNames().forEach(name -> {
            if (!masked.contains(name)
                    && columns.size() < GridTypes.MAX_EXPORT_COLUMNS) {
                columns.add(new Column(name, name));
            }
        });
        return columns;
    }

    /**
     * Header + detail rows; with groupBy, a group header row
     * (key values + count + measure totals) precedes each group's
     * detail rows in view order.
     */
    private List<List<String>> buildTable(List<ObjectNode> rows, List<Column> columns,
                                          List<String> groupBy,
                                          List<GridAggregates.Measure> measures,
                                          int minCellSize) {
        List<List<String>> table = new ArrayList<>();
        List<String> header = new ArrayList<>();
        columns.forEach(c -> header.add(c.label()));
        table.add(header);
        if (groupBy.isEmpty()) {
            rows.forEach(row -> table.add(detailRow(row, columns)));
            return table;
        }
        // Reuse the grouping buckets, preserving first-seen order.
        var groupsNode = GridAggregates.groups(rows, groupBy, measures, minCellSize);
        // Detail rows per group key, same key semantics as groups().
        java.util.Map<List<String>, List<ObjectNode>> buckets =
                new java.util.LinkedHashMap<>();
        for (ObjectNode row : rows) {
            List<String> key = new ArrayList<>();
            for (String field : groupBy) {
                key.add(GridRowValues.bucketText(GridRowValues.path(row, field)));
            }
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }
        int groupIndex = 0;
        for (var entry : buckets.entrySet()) {
            JsonNode group = groupsNode.get(groupIndex++);
            List<String> groupRow = new ArrayList<>();
            StringBuilder label = new StringBuilder();
            for (int i = 0; i < groupBy.size(); i++) {
                if (i > 0) {
                    label.append(" / ");
                }
                label.append(groupBy.get(i)).append(": ")
                        .append(entry.getKey().get(i) == null
                                ? "(trống)" : entry.getKey().get(i));
            }
            label.append(" (").append(entry.getValue().size()).append(")");
            groupRow.add(label.toString());
            for (int i = 1; i < columns.size(); i++) {
                groupRow.add("");
            }
            JsonNode measureValues = group.get("measures");
            if (measureValues != null && !measures.isEmpty()) {
                StringBuilder totals = new StringBuilder();
                measures.forEach(m -> {
                    JsonNode value = measureValues.get(m.alias());
                    if (totals.length() > 0) {
                        totals.append("; ");
                    }
                    totals.append(m.alias()).append("=")
                            .append(value == null || value.isNull()
                                    ? "" : value.asString());
                });
                if (groupRow.size() > 1) {
                    groupRow.set(1, totals.toString());
                } else {
                    groupRow.add(totals.toString());
                }
            }
            table.add(groupRow);
            entry.getValue().forEach(row -> table.add(detailRow(row, columns)));
        }
        return table;
    }

    private List<String> detailRow(ObjectNode row, List<Column> columns) {
        List<String> cells = new ArrayList<>();
        for (Column column : columns) {
            JsonNode value = GridRowValues.path(row, column.field());
            cells.add(cellText(value));
        }
        return cells;
    }

    static String cellText(JsonNode value) {
        if (value == null || value.isNull()) {
            return "";
        }
        if (value.isString()) {
            return value.asString();
        }
        if (value.isBoolean()) {
            return Boolean.toString(value.asBoolean());
        }
        if (value.isNumber()) {
            return value.decimalValue().stripTrailingZeros().toPlainString();
        }
        return value.toString();
    }

    /** OWASP formula-injection guard for spreadsheet string cells. */
    static String sanitize(String cell) {
        if (cell == null || cell.isEmpty()) {
            return cell == null ? "" : cell;
        }
        char first = cell.charAt(0);
        if (first == '\t' || first == '\r') {
            return "'" + cell;
        }
        String trimmed = cell.stripLeading();
        if (!trimmed.isEmpty() && "=+-@|%".indexOf(trimmed.charAt(0)) >= 0) {
            // Plain negative/positive numbers are data, not formulas.
            try {
                new BigDecimal(trimmed);
                return cell;
            } catch (NumberFormatException notNumeric) {
                return "'" + cell;
            }
        }
        return cell;
    }

    private String toCsv(List<List<String>> table) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        for (List<String> row : table) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) {
                    csv.append(',');
                }
                String cell = sanitize(row.get(i));
                if (cell.contains(",") || cell.contains("\"")
                        || cell.contains("\n") || cell.contains("\r")) {
                    csv.append('"').append(cell.replace("\"", "\"\"")).append('"');
                } else {
                    csv.append(cell);
                }
            }
            csv.append("\r\n");
        }
        return csv.toString();
    }

    private byte[] toXlsx(List<List<String>> table, List<Column> columns) {
        // SXSSF streaming window; inline strings (useSharedStrings
        // false) keep memory bounded on high-cardinality text.
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(null, 100, true, false);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Grid");
            sheet.createFreezePane(0, 1);
            for (int r = 0; r < table.size(); r++) {
                Row row = sheet.createRow(r);
                List<String> cells = table.get(r);
                for (int c = 0; c < cells.size(); c++) {
                    Cell cell = row.createCell(c);
                    String text = cells.get(c);
                    if (r > 0) {
                        BigDecimal number = parseNumber(text);
                        if (number != null) {
                            cell.setCellValue(number.doubleValue());
                            continue;
                        }
                        if ("true".equals(text) || "false".equals(text)) {
                            cell.setCellValue(Boolean.parseBoolean(text));
                            continue;
                        }
                    }
                    cell.setCellValue(sanitize(text));
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("xlsx export failed", e);
        }
    }

    private BigDecimal parseNumber(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String safeFileName(String definitionKey) {
        String base = definitionKey == null || definitionKey.isBlank()
                ? "grid" : definitionKey;
        return base.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
