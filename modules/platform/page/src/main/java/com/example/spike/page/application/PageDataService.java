package com.example.spike.page.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceRegistry;
import com.example.spike.datasource.api.PageRequest;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.QueryResult;
import com.example.spike.expression.api.GridColumnDef;
import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.expression.api.GridRowDef;
import com.example.spike.expression.api.GridValue;
import com.example.spike.form.api.FormDatasources;
import com.example.spike.form.api.GridFormulaJson;
import com.example.spike.page.api.PageData;
import com.example.spike.page.api.WorkDatasourcePort;
import com.example.spike.form.api.DatasourceTypes;
import com.example.spike.form.api.FormException;
import com.example.spike.masterdata.api.MasterDataService;
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataException;
import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageComponentTypes;
import com.example.spike.page.domain.PageDataQuery;
import com.example.spike.page.domain.PageDefaults;
import com.example.spike.page.api.PageException;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.domain.ProblemIds;
import com.example.spike.query.api.QueryExecution;
import com.example.spike.query.api.QueryException;
import com.example.spike.sla.api.SlaDefinitions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Resolves a page datatable datasource to rows: {@code {items:[rows],
 * total}}. The component is chosen by {@code componentId} when given, else
 * the first datatable component with a datasource. Supported datasources:
 * masterData (collection items), serviceRegistry (raw operation rows),
 * slaDefinitions (tenant SLA definitions) and static options. A missing
 * datasource target is a 404 with problemId {@code datasourceNotFound}.
 *
 * <p>Whichever datasource produced the rows, the amis CRUD query
 * ({@code page/perPage/orderBy/orderDir/keyword}, plus multi-sort
 * {@code sorts=field:asc,field2:desc} which wins over orderBy) is applied
 * to them by {@link PageRowQuery}: keyword filter (on the definition's
 * filterField when it names a row field, else every string value), sort,
 * then pagination, with {@code total} counted after filtering and before
 * pagination. {@link #exportCsv} applies the same filter/sort without
 * pagination (capped at {@link PageDefaults#EXPORT_MAX_ROWS} rows).
 */
@Service
public class PageDataService implements PageData {

    private final PageDefinitionService definitionService;
    private final MasterDataService masterDataService;
    private final SlaDefinitions slaDefinitionService;
    private final FormDatasources formDatasourceService;
    private final PageRowQuery rowQuery;
    private final WorkDatasourcePort workDatasource;
    private final QueryExecution queryExecution;
    private final ObjectProvider<DataSourceRegistry> dataSourceRegistry;
    private final GridFormulaEngine gridFormula;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PageDataService(PageDefinitionService definitionService,
                           MasterDataService masterDataService,
                           SlaDefinitions slaDefinitionService,
                           FormDatasources formDatasourceService,
                           PageRowQuery rowQuery,
                           WorkDatasourcePort workDatasource,
                           QueryExecution queryExecution,
                           ObjectProvider<DataSourceRegistry> dataSourceRegistry,
                           GridFormulaEngine gridFormula) {
        this.definitionService = definitionService;
        this.masterDataService = masterDataService;
        this.slaDefinitionService = slaDefinitionService;
        this.formDatasourceService = formDatasourceService;
        this.rowQuery = rowQuery;
        this.workDatasource = workDatasource;
        this.queryExecution = queryExecution;
        this.dataSourceRegistry = dataSourceRegistry;
        this.gridFormula = gridFormula;
    }

    public Map<String, Object> data(String userId, String tenantId, Set<String> groups,
                                    String pageKey, String componentId, PageDataQuery query) {
        JsonNode definition = definitionService.getRequired(tenantId, pageKey, null);
        JsonNode component = resolveComponent(definition, pageKey, componentId);
        return componentData(userId, tenantId, groups, definition, component, query);
    }

    /** Widget data for customizable dashboards: same datasource/aggregate path. */
    public Map<String, Object> widgetData(String userId, String tenantId, Set<String> groups,
                                          JsonNode component, PageDataQuery query) {
        return componentData(userId, tenantId, groups, component, component, query);
    }

    @Override
    public Query parse(Map<String, String> params) {
        PageDataQuery parsed = PageDataQuery.of(params.get("page"),
                params.get("perPage"), params.get("orderBy"),
                params.get("orderDir"), params.get("keyword"), params,
                params.get("sorts"));
        return new Query(parsed.page(), parsed.perPage(),
                parsed.orderBy(), parsed.orderDir(), parsed.keyword(),
                parsed.params(),
                parsed.sorts().stream()
                        .map(sort -> new Query.Sort(sort.field(),
                                sort.descending()))
                        .toList());
    }

    @Override
    public Map<String, Object> widgetData(String userId,
                                          String tenantId,
                                          Set<String> groups,
                                          JsonNode component,
                                          Query query) {
        return widgetData(userId, tenantId, groups, component,
                new PageDataQuery(query.page(), query.perPage(),
                        query.orderBy(), query.orderDir(),
                        query.keyword(), query.params(),
                        query.sorts().stream()
                                .map(sort -> new PageDataQuery.Sort(
                                        sort.field(), sort.descending()))
                                .toList()));
    }

    private Map<String, Object> componentData(String userId, String tenantId, Set<String> groups,
                                              JsonNode definition, JsonNode component,
                                              PageDataQuery query) {
        requireComponentAccess(component, groups);
        JsonNode datasource = datasourceOf(component);
        ArrayNode rows = resolveRows(userId, tenantId, groups, datasource, query);
        List<JsonNode> rowList = new ArrayList<>();
        rows.forEach(rowList::add);
        rowList = stripDeniedFields(component, groups, rowList);
        rowList = applyParameters(rowList, query,
                forwardedServiceParameterKeys(datasource, query));
        // RowDef x ColumnDef / ledger: datasource rows are journal
        // lines; the matrix/running balance is computed server-side.
        if (GridFormulaJson.hasReport(component)) {
            return reportView(component, rowList, query);
        }
        if (GridFormulaJson.hasLedger(component)) {
            return ledgerView(component, rowList, query);
        }
        // Computed row columns before column filters/keyword/sort so
        // filtering and sorting can target them; aggregate/window
        // after filter+sort (scope = filtered + permission set),
        // before pagination.
        rowList = applyRowComputed(component, rowList, query);
        rowList = applyColumnFilters(rowList, query);
        if ("true".equals(query.params().get("aggregate"))) {
            GridOutcome outcome = applyAggregateWindow(component,
                    rowQuery.filterAndSort(rowList,
                            filterField(definition, component), query),
                    query);
            Map<String, Object> aggregate = aggregateView(component,
                    outcome.rows());
            if (!outcome.summary().isEmpty()) {
                aggregate.put("summary", GridFormulaJson.summaryNode(
                        outcome.summary(), objectMapper));
            }
            return aggregate;
        }
        List<JsonNode> sorted = rowQuery.filterAndSort(rowList,
                filterField(definition, component), query);
        GridOutcome gridOutcome = applyAggregateWindow(component, sorted,
                query);
        sorted = gridOutcome.rows();
        String groupBy = text(component, "groupBy");
        List<Map<String, Object>> groupMeta = null;
        if (groupBy != null && !groupBy.isBlank()
                && groupBy.matches("[A-Za-z_][A-Za-z0-9_.]*")) {
            // Group metadata counts ALL filtered rows server-side; rows
            // are stable-sorted by group so a page never splits ordering,
            // the client renders group headers within the current page.
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (JsonNode row : sorted) {
                counts.merge(cellText(path(row, groupBy)), 1, Integer::sum);
            }
            groupMeta = new ArrayList<>();
            for (Map.Entry<String, Integer> entry : counts.entrySet()) {
                groupMeta.add(Map.of("value", entry.getKey(), "count", entry.getValue()));
            }
            List<JsonNode> grouped = new ArrayList<>(sorted);
            grouped.sort(java.util.Comparator.comparing(
                    row -> cellText(path(row, groupBy)),
                    String.CASE_INSENSITIVE_ORDER));
            sorted = grouped;
        }
        int total = sorted.size();
        long from = (long) (query.page() - 1) * query.perPage();
        List<JsonNode> pageItems = from >= total ? List.of()
                : sorted.subList((int) from,
                        (int) Math.min(from + query.perPage(), total));
        ArrayNode items = objectMapper.createArrayNode();
        pageItems.forEach(items::add);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(PageFields.ITEMS, items);
        view.put(PageFields.TOTAL, total);
        if (groupMeta != null) {
            view.put("groups", groupMeta);
        }
        if (!gridOutcome.summary().isEmpty()) {
            view.put("summary", GridFormulaJson.summaryNode(
                    gridOutcome.summary(), objectMapper));
        }
        return view;
    }

    /**
     * Full CSV export of a datatable: same component/datasource resolution,
     * keyword filter and sort (multi-sort {@code sorts} included) as
     * {@link #data}, but no pagination - every filtered row up to
     * {@link PageDefaults#EXPORT_MAX_ROWS}. Columns come from the component
     * {@code columns:[{field|name, label}]} (header is the label, LocalizedText
     * prefers vi then en, else the field name); without declared columns the
     * union of row keys in first-seen order is used. Cells: dotted field
     * paths resolve into nested objects, scalars render plainly, nested
     * objects/arrays as compact JSON, missing/null as empty. RFC 4180
     * quoting (quote when the cell contains comma/quote/CR/LF, double inner
     * quotes), CRLF line endings, a UTF-8 BOM so Excel renders Vietnamese
     * correctly, and a leading apostrophe guard on string cells starting
     * with {@code =}, {@code +} or {@code @} (spreadsheet formula
     * injection).
     */
    public String exportCsv(String userId, String tenantId, Set<String> groups,
                            String pageKey, String componentId, PageDataQuery query) {
        JsonNode definition = definitionService.getRequired(tenantId, pageKey, null);
        JsonNode component = resolveComponent(definition, pageKey, componentId);
        requireComponentAccess(component, groups);
        JsonNode datasource = datasourceOf(component);
        ArrayNode rows = resolveRows(userId, tenantId, groups, datasource, query);
        List<JsonNode> rowList = new ArrayList<>();
        rows.forEach(rowList::add);
        rowList = stripDeniedFields(component, groups, rowList);
        rowList = applyParameters(rowList, query,
                forwardedServiceParameterKeys(datasource, query));
        rowList = applyRowComputed(component, rowList, query);
        rowList = applyColumnFilters(rowList, query);
        List<JsonNode> sorted = applyAggregateWindow(component,
                rowQuery.filterAndSort(rowList,
                        filterField(definition, component), query),
                query).rows();
        if (sorted.size() > PageDefaults.EXPORT_MAX_ROWS) {
            sorted = sorted.subList(0, PageDefaults.EXPORT_MAX_ROWS);
        }
        List<String[]> columns = exportColumns(component, sorted, groups);
        StringBuilder csv = new StringBuilder("\uFEFF");
        appendCsvRow(csv, columns.stream().map(column -> column[1]).toList());
        for (JsonNode row : sorted) {
            List<String> cells = new ArrayList<>();
            for (String[] column : columns) {
                cells.add(csvCell(path(row, column[0])));
            }
            appendCsvRow(csv, cells);
        }
        return csv.toString();
    }

    /**
     * Robert L11: component-level permissionGroups gate the whole
     * datatable (data, widget and CSV), not only individual
     * columns. Admin passes, as with column groups; a component
     * without groups stays open to the page data gate.
     */
    private void requireComponentAccess(JsonNode component,
                                        Set<String> groups) {
        if (component == null
                || !permissionGroupsDenied(component, groups)) {
            return;
        }
        throw new PageException(ErrorCodes.FORBIDDEN, 403,
                ProblemIds.COMPONENT_PERMISSION_DENIED,
                "Component is restricted to other groups");
    }

    /**
     * Robert L11: hidden columns are hidden for everyone and
     * permissionGroups columns only for members (admin passes
     * permissionGroups, never hidden). Stripped server-side from
     * rows before filter/sort/compute so data and CSV cannot leak
     * them, including via keyword/filter oracles.
     */
    private boolean columnDenied(JsonNode column, Set<String> groups) {
        if (column.path("hidden").asBoolean(false)) {
            return true;
        }
        return permissionGroupsDenied(column, groups);
    }

    private boolean permissionGroupsDenied(JsonNode node,
                                           Set<String> groups) {
        JsonNode permissionGroups = node.get("permissionGroups");
        if (permissionGroups == null || !permissionGroups.isArray()
                || permissionGroups.isEmpty()) {
            return false;
        }
        if (groups != null && groups.contains("admin")) {
            return false;
        }
        for (JsonNode group : permissionGroups) {
            if (group.isString() && groups != null
                    && groups.contains(group.asString())) {
                return false;
            }
        }
        return true;
    }

    private List<JsonNode> stripDeniedFields(JsonNode component,
                                             Set<String> groups,
                                             List<JsonNode> rows) {
        JsonNode declared = component == null ? null
                : component.get(PageFields.COLUMNS);
        if (declared == null || !declared.isArray()) {
            return rows;
        }
        java.util.Set<String> denied = new java.util.LinkedHashSet<>();
        for (JsonNode column : declared) {
            if (column != null && column.isObject()
                    && columnDenied(column, groups)) {
                String field = text(column, PageFields.FIELD);
                if (field == null || field.isBlank()) {
                    field = text(column, PageFields.NAME);
                }
                if (field != null && !field.isBlank()) {
                    denied.add(field.trim());
                }
            }
        }
        if (denied.isEmpty()) {
            return rows;
        }
        List<JsonNode> stripped = new ArrayList<>();
        for (JsonNode row : rows) {
            if (row != null && row.isObject()) {
                ObjectNode copy = ((ObjectNode) row).deepCopy();
                denied.forEach(copy::remove);
                stripped.add(copy);
            } else {
                stripped.add(row);
            }
        }
        return stripped;
    }

    /** [field, header] pairs from declared columns, else union of row keys. */
    private List<String[]> exportColumns(JsonNode component,
                                         List<JsonNode> rows,
                                         Set<String> groups) {
        List<String[]> columns = new ArrayList<>();
        JsonNode declared = component.get(PageFields.COLUMNS);
        if (declared != null && declared.isArray()) {
            for (JsonNode column : declared) {
                if (column == null || !column.isObject()
                        || columnDenied(column, groups)) {
                    continue;
                }
                String field = text(column, PageFields.FIELD);
                if (field == null || field.isBlank()) {
                    field = text(column, PageFields.NAME);
                }
                if (field == null || field.isBlank()) {
                    continue;
                }
                String header = localizedLabel(column.get(PageFields.LABEL));
                columns.add(new String[] {field.trim(),
                        header == null || header.isBlank() ? field.trim() : header});
            }
        }
        if (declared != null && declared.isArray()
                && !declared.isEmpty()) {
            // Declared columns exist but all are denied: never
            // fall back to union-of-row-keys (would re-add them).
            return columns;
        }
        if (!columns.isEmpty()) {
            return columns;
        }
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        for (JsonNode row : rows) {
            if (row != null && row.isObject()) {
                row.properties().forEach(entry -> keys.add(entry.getKey()));
            }
        }
        keys.forEach(key -> columns.add(new String[] {key, key}));
        return columns;
    }

    /** LocalizedText label: plain string, else vi, else en. */
    private String localizedLabel(JsonNode label) {
        if (label == null || label.isNull()) {
            return null;
        }
        if (label.isString()) {
            return label.asString();
        }
        if (label.isObject()) {
            String vi = text(label, "vi");
            return vi != null && !vi.isBlank() ? vi : text(label, "en");
        }
        return null;
    }

    private String csvCell(JsonNode value) {
        if (value == null || value.isNull()) {
            return "";
        }
        if (value.isString()) {
            String text = value.asString();
            String trimmed = text.stripLeading();
            // OWASP CSV injection: =, +, -, @, tab/CR o dau o; so am
            // that (-123.45) la du lieu, khong phai formula.
            boolean formulaStart = trimmed.startsWith("=")
                    || trimmed.startsWith("+") || trimmed.startsWith("@")
                    || trimmed.startsWith("\t") || trimmed.startsWith("\r")
                    || (trimmed.startsWith("-")
                            && !trimmed.matches("-\\d+(\\.\\d+)?"));
            if (formulaStart) {
                return "'" + text;
            }
            return text;
        }
        // Numbers/booleans plainly; nested objects/arrays as compact JSON.
        return value.toString();
    }

    private void appendCsvRow(StringBuilder csv, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                csv.append(',');
            }
            String cell = cells.get(i) == null ? "" : cells.get(i);
            if (cell.contains(",") || cell.contains("\"")
                    || cell.contains("\n") || cell.contains("\r")) {
                csv.append('"').append(cell.replace("\"", "\"\"")).append('"');
            } else {
                csv.append(cell);
            }
        }
        csv.append("\r\n");
    }

    /** Dotted-path lookup for export column fields. */
    private JsonNode path(JsonNode row, String fieldPath) {
        JsonNode current = row;
        for (String segment : fieldPath.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(segment);
        }
        return current;
    }

    /**
     * The keyword filter field declared on the datatable component, else on
     * the page definition (the frontend builder writes it in both places);
     * legacy {@code searchField} and {@code filter:{field}} shapes are read
     * too, mirroring the frontend normalize step.
     */
    private String filterField(JsonNode definition, JsonNode component) {
        String fromComponent = filterFieldOf(component);
        return fromComponent != null ? fromComponent : filterFieldOf(definition);
    }

    private String filterFieldOf(JsonNode node) {
        String filterField = text(node, PageFields.FILTER_FIELD);
        if (filterField == null) {
            filterField = text(node, PageFields.SEARCH_FIELD);
        }
        if (filterField == null && node != null) {
            filterField = text(node.get(PageFields.FILTER), PageFields.FIELD);
        }
        return filterField;
    }

    private JsonNode datasourceOf(JsonNode component) {
        JsonNode datasource = component == null ? null
                : component.get(PageFields.PAGE_DATASOURCE);
        if (datasource == null || datasource.isNull()) {
            datasource = component == null ? null
                    : component.get(PageFields.DATASOURCE);
        }
        return datasource;
    }

    /**
     * Bound parameters arrive as {@code p_<field>=<value>} query params
     * (already resolved from $temp/$currentUser/$route client-side).
     * Server-side they are plain equality filters on row fields — never
     * evaluated, never concatenated into a query. Names/values are
     * length- and charset-checked; blank values are ignored (an unset
     * filter means "all").
     */
    private List<JsonNode> applyParameters(List<JsonNode> rows, PageDataQuery query,
                                           Set<String> forwardedServiceKeys) {
        Map<String, String> filters = new LinkedHashMap<>();
        query.params().forEach((name, value) -> {
            if (name.startsWith("p_") && value != null && !value.isBlank()) {
                String field = name.substring(2);
                // FP-PAGE-SVC-BOUND-PARAM: p_<key> trùng parameter đã
                // forward vào service operation (bound đã resolve hoặc
                // literal cùng giá trị) là bản sao của input, không lọc
                // lại trên row — operation đã lọc, row có thể không còn
                // field đó. p_ lạ/lệch giá trị vẫn lọc fail-closed.
                if (forwardedServiceKeys.contains(field)) {
                    return;
                }
                if (field.matches("[A-Za-z_][A-Za-z0-9_.]*")
                        && field.length() <= 64 && value.length() <= 256) {
                    filters.put(field, value.trim());
                }
            }
        });
        if (filters.isEmpty()) {
            return rows;
        }
        List<JsonNode> filtered = new ArrayList<>();
        for (JsonNode row : rows) {
            boolean match = true;
            for (Map.Entry<String, String> filter : filters.entrySet()) {
                JsonNode cell = path(row, filter.getKey());
                String cellText = cell == null || cell.isNull() ? ""
                        : cell.isString() ? cell.asString() : cell.toString();
                if (!cellText.equalsIgnoreCase(filter.getValue())) {
                    match = false;
                    break;
                }
            }
            if (match) {
                filtered.add(row);
            }
        }
        return filtered;
    }

    private String cellText(JsonNode cell) {
        return cell == null || cell.isNull() ? ""
                : cell.isString() ? cell.asString() : cell.toString();
    }

    /**
     * Per-column runtime filters arrive as {@code f_<field>=<value>}:
     * case-insensitive substring on that row field only. Same charset /
     * length guards as bound parameters; never evaluated.
     */
    private List<JsonNode> applyColumnFilters(List<JsonNode> rows, PageDataQuery query) {
        Map<String, String> filters = new LinkedHashMap<>();
        query.params().forEach((name, value) -> {
            if (name.startsWith("f_") && value != null && !value.isBlank()) {
                String field = name.substring(2);
                if (field.matches("[A-Za-z_][A-Za-z0-9_.]*")
                        && field.length() <= 64 && value.length() <= 256) {
                    filters.put(field, value.trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
        });
        if (filters.isEmpty()) {
            return rows;
        }
        List<JsonNode> filtered = new ArrayList<>();
        for (JsonNode row : rows) {
            boolean match = true;
            for (Map.Entry<String, String> filter : filters.entrySet()) {
                if (!cellText(path(row, filter.getKey()))
                        .toLowerCase(java.util.Locale.ROOT).contains(filter.getValue())) {
                    match = false;
                    break;
                }
            }
            if (match) {
                filtered.add(row);
            }
        }
        return filtered;
    }

    /**
     * Server aggregate for KPI/chart over ALL filtered rows (no 200-row
     * client cap): KPI count/sum/avg of valueField; chart points grouped
     * by labelField summing valueField (or counting rows).
     */
    /** L21: số thật hoặc chuỗi số (trim, không rỗng, hữu hạn). */
    private static Double numericValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            double value = node.asDouble();
            return Double.isFinite(value) ? value : null;
        }
        if (node.isString() && !node.asString().isBlank()) {
            try {
                double value = Double.parseDouble(node.asString().trim());
                return Double.isFinite(value) ? value : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private Map<String, Object> aggregateView(JsonNode component,
                                              List<JsonNode> rows) {
        Map<String, Object> view = new LinkedHashMap<>();
        String aggregate = text(component, PageFields.AGGREGATE);
        String valueField = text(component, PageFields.VALUE_FIELD);
        double sum = 0;
        int numeric = 0;
        Map<String, Double> points = new LinkedHashMap<>();
        String labelField = text(component, PageFields.LABEL_FIELD);
        for (JsonNode row : rows) {
            JsonNode valueNode = valueField == null ? null : path(row, valueField);
            // L21 oracle số khớp client numericValue: số thật hoặc
            // chuỗi số mới tính; null/boolean/chuỗi chữ bỏ qua.
            Double parsed = numericValue(valueNode);
            double value = parsed == null ? 0 : parsed;
            if (parsed != null) {
                sum += value;
                numeric++;
            }
            if (labelField != null) {
                String label = dimensionLabel(row, labelField);
                points.merge(label, valueField == null ? 1.0 : value, Double::sum);
            }
        }
        double result = "sum".equals(aggregate) ? sum
                : "avg".equals(aggregate)
                        ? (numeric == 0 ? 0 : sum / numeric)
                        : rows.size();
        view.put("value", result == Math.rint(result)
                ? (Object) (long) result : result);
        // Time dimensions sort chronologically; categorical by value desc.
        List<Map.Entry<String, Double>> sortedPoints = new ArrayList<>(points.entrySet());
        if (labelField != null && (labelField.endsWith("Day")
                || labelField.endsWith("Month"))) {
            sortedPoints.sort(Map.Entry.comparingByKey());
        } else {
            sortedPoints.sort(Map.Entry.<String, Double>comparingByValue()
                    .reversed());
        }
        List<Map<String, Object>> pointList = new ArrayList<>();
        sortedPoints.forEach(entry -> pointList.add(Map.of(
                "label", entry.getKey(),
                "value", entry.getValue() == Math.rint(entry.getValue())
                        ? (Object) entry.getValue().longValue()
                        : entry.getValue())));
        view.put("points", pointList);
        view.put(PageFields.TOTAL, rows.size());
        return view;
    }

    /**
     * Chart dimension label: plain field, or a derived time bucket
     * (startDay/startMonth/createDay/createMonth/dueDay) from the row's
     * ISO timestamp, for instance-report charts. Blank reads as an
     * em dash so unassigned/empty groups stay visible.
     */
    private String dimensionLabel(JsonNode row, String labelField) {
        String timeField = switch (labelField) {
            case "startDay", "startMonth" -> "startTime";
            case "createDay", "createMonth" -> "createTime";
            case "dueDay" -> "dueDate";
            default -> null;
        };
        JsonNode node = path(row, timeField == null ? labelField : timeField);
        if (node == null || node.isNull()) {
            return "—";
        }
        String text = node.isString() ? node.asString() : node.toString();
        if (text.isBlank()) {
            return "—";
        }
        if (labelField.endsWith("Day") && text.length() >= 10) {
            return text.substring(0, 10);
        }
        if (labelField.endsWith("Month") && text.length() >= 7) {
            return text.substring(0, 7);
        }
        return text;
    }

    private JsonNode resolveComponent(JsonNode definition, String pageKey, String componentId) {
        List<JsonNode> all = new ArrayList<>();
        collectComponents(definition.get(PageFields.COMPONENTS), all);
        if (componentId != null && !componentId.isBlank()) {
            for (JsonNode component : all) {
                if (componentId.equals(text(component, PageFields.ID))) {
                    if (!hasDatasource(component)) {
                        throw noDatasource(pageKey);
                    }
                    return component;
                }
            }
            // Tương thích client cũ gửi id mặc định "table" cho page
            // legacy một bảng: nếu page chỉ có một component datasource
            // thì dùng nó thay vì lỗi đỏ. Nhiều datasource thì vẫn 404.
            List<JsonNode> withDatasource = all.stream()
                    .filter(this::hasDatasource).toList();
            if ("table".equals(componentId) && withDatasource.size() == 1) {
                return withDatasource.get(0);
            }
            throw new PageException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                    ProblemIds.COMPONENT_NOT_FOUND,
                    "Component " + componentId + " not found on page " + pageKey);
        }
        for (JsonNode component : all) {
            if (PageComponentTypes.DATA_VALUES.contains(text(component, PageFields.TYPE))
                    && hasDatasource(component)) {
                return component;
            }
        }
        for (JsonNode component : all) {
            if (hasDatasource(component)) {
                return component;
            }
        }
        throw noDatasource(pageKey);
    }

    private void collectComponents(JsonNode components, List<JsonNode> out) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            out.add(component);
            collectComponents(component.get(PageFields.COMPONENTS), out);
            collectComponents(component.get("detailComponents"), out);
            for (String sectionField : new String[] {"tabs", "steps", "sections"}) {
                JsonNode sections = component.get(sectionField);
                if (sections != null && sections.isArray()) {
                    for (JsonNode section : sections) {
                        collectComponents(section.get(PageFields.COMPONENTS), out);
                    }
                }
            }
        }
    }

    private PageException noDatasource(String pageKey) {
        return new PageException(ErrorCodes.DATASOURCE_INVALID, 404,
                ProblemIds.PAGE_HAS_NO_DATASOURCE,
                "Page " + pageKey + " has no datatable datasource to resolve");
    }

    private boolean hasDatasource(JsonNode component) {
        JsonNode datasource = datasourceOf(component);
        return datasource != null && datasource.isObject();
    }

    private String datasourceType(JsonNode datasource) {
        String type = text(datasource, PageFields.TYPE);
        if (type == null || type.isBlank()) {
            type = text(datasource, PageFields.KIND);
        }
        return type == null ? "" : type;
    }

    private ArrayNode resolveRows(String userId, String tenantId, Set<String> groups,
                                  JsonNode datasource, PageDataQuery query) {
        String type = datasourceType(datasource);
        return switch (type) {
            case DatasourceTypes.SLA_DEFINITIONS -> slaDefinitionRows(tenantId);
            case DatasourceTypes.MASTER_DATA -> masterDataRows(tenantId,
                    text(datasource, PageFields.COLLECTION_KEY),
                    literalParameters(datasource));
            case DatasourceTypes.SERVICE_REGISTRY -> serviceRegistryRows(userId, tenantId, groups,
                    datasource, query);
            case DatasourceTypes.STATIC -> staticRows(datasource.get(PageFields.OPTIONS));
            case DatasourceTypes.DATA_OBJECT -> dataObjectRows(userId, tenantId, groups, datasource);
            case DatasourceTypes.QUERY -> queryRows(userId, tenantId, groups, datasource);
            case DatasourceTypes.QUERY_MODEL -> queryModelRows(userId,
                    tenantId, groups, datasource);
            case DatasourceTypes.REGISTRY -> registryRows(userId, tenantId,
                    groups, datasource);
            case DatasourceTypes.TASKS -> itemsRows(workDatasource.tasks(
                    tenantId, userId, groups));
            case DatasourceTypes.CASES -> itemsRows(workDatasource.caseInstances(tenantId));
            case DatasourceTypes.PROCESSES -> itemsRows(
                    workDatasource.processInstances(tenantId));
            default -> throw new PageException(ErrorCodes.DATASOURCE_INVALID, 400,
                    ProblemIds.INVALID_DATASOURCE, "Unsupported datasource type " + type);
        };
    }

    private ArrayNode slaDefinitionRows(String tenantId) {
        ArrayNode rows = objectMapper.createArrayNode();
        for (SlaDefinitions.DefinitionSummary definition
                : slaDefinitionService.listDefinitions(tenantId)) {
            ObjectNode row = objectMapper.createObjectNode();
            row.put("key", definition.key());
            row.put("name", definition.name());
            row.put("description", definition.description());
            row.put("tenantId", definition.tenantId());
            row.put("version", definition.version());
            row.put("slaType", definition.slaType());
            row.put("businessCalendarType", definition.businessCalendarType());
            row.put("businessCalendarValue", definition.businessCalendarValue());
            row.put("timezone", definition.timezone());
            row.put("completionDueDateValue", definition.completionDueDateValue());
            row.put("completionDueDateTimeUnit", definition.completionDueDateTimeUnit());
            row.put("inProgressStartDueDateValue", definition.inProgressStartDueDateValue());
            row.put("inProgressStartDueDateTimeUnit", definition.inProgressStartDueDateTimeUnit());
            rows.add(row);
        }
        return rows;
    }

    private ArrayNode masterDataRows(String tenantId, String collectionKey,
                                     JsonNode parameters) {
        ArrayNode rows = objectMapper.createArrayNode();
        try {
            // Runtime-9: parameters literal lọc như form datasource;
            // parameters bind {{...}} tới qua p_<field> đã resolve.
            java.util.Set<String> allowed = null;
            if (parameters != null) {
                allowed = new java.util.HashSet<>();
                JsonNode items = objectMapper.valueToTree(formDatasourceService
                        .masterDataItems(tenantId, collectionKey, null, null, parameters)
                        .get(PageFields.ITEMS));
                if (items != null && items.isArray()) {
                    for (JsonNode item : items) {
                        allowed.add(item.path("id").asString(""));
                    }
                }
            }
            for (MasterDataCollection.Item item : masterDataService.items(tenantId, collectionKey)) {
                if (allowed != null && !allowed.contains(item.id())) {
                    continue;
                }
                ObjectNode row = objectMapper.createObjectNode();
                row.put("id", item.id());
                row.put("label", item.label());
                row.put("value", item.value() != null ? item.value() : item.id());
                row.put("sortOrder", item.sortOrder());
                row.put("favorite", item.favorite());
                // FP-PAGE-MD-BOUND-PARAM: flatten attributes lên top-level
                // như form masterDataItems để bound parameter field thường
                // (p_province) khớp attributes.province, nhất quán
                // dataObject/service raw fields; attributes.xxx vẫn giữ.
                // Field chuẩn (id/label/value/...) thắng khi trùng tên.
                if (item.attributes() != null) {
                    item.attributes().forEach((key, attribute) -> {
                        if (!row.has(key)) {
                            row.set(key, objectMapper.valueToTree(attribute));
                        }
                    });
                }
                row.set("attributes", objectMapper.valueToTree(
                        item.attributes() == null ? Map.of() : item.attributes()));
                rows.add(row);
            }
        } catch (MasterDataException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
        return rows;
    }

    private ArrayNode serviceRegistryRows(String userId, String tenantId, Set<String> groups,
                                          JsonNode datasource, PageDataQuery query) {
        try {
            return formDatasourceService.serviceRegistryRows(userId, tenantId, groups,
                    text(datasource, PageFields.SERVICE_KEY),
                    text(datasource, PageFields.OPERATION_KEY),
                    resolvedServiceParameters(datasource, query));
        } catch (FormException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
    }

    /**
     * FP-PAGE-SVC-BOUND-PARAM: parameters của service datatable là input
     * của operation, nhất quán form service (FE resolve rồi gửi giá trị
     * thật). Giá trị template {@code {{...}}} được thay bằng bản đã
     * resolve {@code p_<key>} trước khi gọi operation; chưa resolve
     * (không/rỗng {@code p_}) thì bỏ parameter — template thô không bao
     * giờ tới operation, operation tự quyết mặc định/lỗi required như
     * MD/DO page chưa lọc. Literal (kể cả số/boolean/object và
     * {@code _propagationMode}...) giữ nguyên. Parameters không phải
     * object giữ nguyên để đường form trả lỗi 400 sạch như trước.
     * Giá trị {@code p_} là dữ liệu, không bao giờ được evaluate.
     */
    private JsonNode resolvedServiceParameters(JsonNode datasource, PageDataQuery query) {
        JsonNode parameters = datasource == null ? null
                : datasource.get(PageFields.PARAMETERS);
        if (parameters == null || !parameters.isObject()) {
            return parameters;
        }
        ObjectNode resolved = objectMapper.createObjectNode();
        parameters.properties().forEach(entry -> {
            JsonNode value = entry.getValue();
            if (isBoundTemplate(value)) {
                String bound = boundParameterValue(entry.getKey(), query);
                if (bound != null) {
                    resolved.put(entry.getKey(), bound);
                }
            } else {
                resolved.set(entry.getKey(), value.deepCopy());
            }
        });
        return resolved;
    }

    /**
     * Các key parameter service đã forward vào operation với giá trị
     * trùng {@code p_<key>}: post-filter {@code applyParameters} bỏ qua
     * các key này (lọc trùng gây rỗng khi row không còn field đó).
     * {@code p_} không khai báo trong parameters, hoặc lệch giá trị
     * literal đã forward, không nằm trong tập này nên vẫn fail-closed.
     */
    private Set<String> forwardedServiceParameterKeys(JsonNode datasource,
                                                      PageDataQuery query) {
        if (!DatasourceTypes.SERVICE_REGISTRY.equals(datasourceType(datasource))) {
            return Set.of();
        }
        JsonNode parameters = datasource.get(PageFields.PARAMETERS);
        if (parameters == null || !parameters.isObject()) {
            return Set.of();
        }
        Set<String> keys = new java.util.HashSet<>();
        parameters.properties().forEach(entry -> {
            String sent = query.params().get("p_" + entry.getKey());
            if (sent == null || sent.isBlank()) {
                return;
            }
            JsonNode value = entry.getValue();
            String forwarded = isBoundTemplate(value)
                    ? boundParameterValue(entry.getKey(), query)
                    : value != null && value.isString() ? value.asString()
                    : value != null && (value.isNumber() || value.isBoolean())
                            ? value.toString() : null;
            if (forwarded != null
                    && forwarded.trim().equalsIgnoreCase(sent.trim())) {
                keys.add(entry.getKey());
            }
        });
        return keys;
    }

    private boolean isBoundTemplate(JsonNode value) {
        return value != null && value.isString()
                && value.asString().contains("{{");
    }

    /** Bản đã resolve của bound parameter, null khi chưa resolve/rỗng. */
    private String boundParameterValue(String key, PageDataQuery query) {
        String sent = query.params().get("p_" + key);
        return sent == null || sent.isBlank() ? null : sent.trim();
    }

    private ArrayNode dataObjectRows(String userId, String tenantId, Set<String> groups,
                                     JsonNode datasource) {
        try {
            Map<String, Object> result = formDatasourceService.dataObjectItems(
                    userId, tenantId, groups,
                    text(datasource, PageFields.DEFINITION_KEY),
                    text(datasource, PageFields.LABEL_FIELD),
                    text(datasource, PageFields.VALUE_FIELD),
                    literalParameters(datasource));
            JsonNode items = objectMapper.valueToTree(result.get(PageFields.ITEMS));
            ArrayNode rows = objectMapper.createArrayNode();
            if (items != null && items.isArray()) {
                items.forEach(item -> rows.add(item.deepCopy()));
            }
            return rows;
        } catch (FormException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
    }

    /**
     * Parameters literal của datasource page; giá trị template {{...}}
     * bị loại vì bản đã resolve tới qua p_&lt;field&gt; (applyParameters),
     * lọc theo template thô sẽ trả rỗng oan.
     */
    private JsonNode literalParameters(JsonNode datasource) {
        JsonNode parameters = datasource == null ? null
                : datasource.get(PageFields.PARAMETERS);
        if (parameters == null || !parameters.isObject()) {
            return null;
        }
        tools.jackson.databind.node.ObjectNode literal =
                objectMapper.createObjectNode();
        parameters.properties().forEach(entry -> {
            JsonNode value = entry.getValue();
            if (!(value.isString() && value.asString().contains("{{"))) {
                literal.set(entry.getKey(), value.deepCopy());
            }
        });
        return literal.isEmpty() ? null : literal;
    }

    private ArrayNode queryRows(String userId, String tenantId, Set<String> groups,
                                JsonNode datasource) {
        try {
            Map<String, Object> result = formDatasourceService.queryTable(
                    userId, tenantId, groups, datasource.get(PageFields.QUERY));
            JsonNode items = objectMapper.valueToTree(result.get(PageFields.ITEMS));
            ArrayNode rows = objectMapper.createArrayNode();
            if (items != null && items.isArray()) {
                items.forEach(item -> rows.add(item.deepCopy()));
            }
            return rows;
        } catch (FormException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
    }

    /**
     * Query model datasource (đợt 2 dashboardComponent + page datatable):
     * datasource {type:queryModel, queryKey, parameters:{...}} executes
     * the query model through query execution; its {@code data}
     * rows become the datasource rows. Work-instances endpoint semantics
     * (case + process) unless datasource.workInstances=false.
     */
    private ArrayNode queryModelRows(String userId, String tenantId,
                                     Set<String> groups,
                                     JsonNode datasource) {
        String queryKey = text(datasource, "queryKey");
        if (queryKey == null || queryKey.isBlank()) {
            JsonNode queryModel = datasource.get("queryModel");
            queryKey = queryModel == null ? null
                    : text(queryModel, "key");
        }
        if (queryKey == null || queryKey.isBlank()) {
            throw datasourceError(400,
                    "queryModel datasource needs queryKey");
        }
        ObjectNode body = objectMapper.createObjectNode();
        JsonNode parameters = datasource.get("parameters");
        body.set("parameters", parameters != null && parameters.isObject()
                ? parameters.deepCopy()
                : objectMapper.createObjectNode());
        body.put("page", 0);
        body.put("perPage", 200);
        boolean workInstances = !datasource.has("workInstances")
                || datasource.get("workInstances").asBoolean(true);
        try {
            Map<String, Object> result = queryExecution.execute(
                    tenantId, userId, groups, queryKey, workInstances,
                    body);
            JsonNode data = objectMapper.valueToTree(result.get("data"));
            ArrayNode rows = objectMapper.createArrayNode();
            if (data != null && data.isArray()) {
                data.forEach(row -> rows.add(row.deepCopy()));
            }
            return rows;
        } catch (QueryException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
    }

    private ArrayNode itemsRows(Map<String, Object> view) {
        JsonNode items = objectMapper.valueToTree(view.get(PageFields.ITEMS));
        ArrayNode rows = objectMapper.createArrayNode();
        if (items != null && items.isArray()) {
            items.forEach(item -> rows.add(item.deepCopy()));
        }
        return rows;
    }

    private ArrayNode staticRows(JsonNode options) {
        ArrayNode rows = objectMapper.createArrayNode();
        if (options != null && options.isArray()) {
            options.forEach(option -> rows.add(option.isObject()
                    ? option.deepCopy()
                    : objectMapper.createObjectNode().set("value", option.deepCopy())));
        }
        return rows;
    }

    /**
     * Registry source ({@code {type:"registry", sourceId, fields?}}):
     * rows come through the ADR-0013 contract (permission/masking
     * server-side), paged in until the filtered set is complete or
     * the explicit cap is hit - never a silent cut. Keyword filter,
     * sort and page slicing stay with the page query above.
     */
    private ArrayNode registryRows(String userId, String tenantId,
                                   Set<String> groups, JsonNode datasource) {
        String sourceId = text(datasource, "sourceId");
        if (sourceId == null || sourceId.isBlank()) {
            throw datasourceError(400, "sourceId is required");
        }
        DataSourceRegistry registry = dataSourceRegistry.getIfAvailable();
        if (registry == null) {
            throw datasourceError(404, "data source not found");
        }
        List<String> fields = new ArrayList<>();
        JsonNode declared = datasource.get("fields");
        if (declared != null && declared.isArray()) {
            declared.forEach(node -> {
                if (node.isString() && !node.asString().isBlank()) {
                    fields.add(node.asString());
                }
            });
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        JsonNode literal = literalParameters(datasource);
        if (literal != null) {
            literal.properties().forEach(entry -> parameters.put(entry.getKey(),
                    objectMapper.convertValue(entry.getValue(), Object.class)));
        }
        DataSourceActor actor = new DataSourceActor(tenantId, userId,
                groups == null ? Set.of() : groups);
        ArrayNode rows = objectMapper.createArrayNode();
        try {
            int offset = 0;
            while (true) {
                QueryResult result = registry.query(actor, sourceId,
                        new QueryRequest(fields, null, List.of(),
                                PageRequest.of(offset, 500), null, parameters));
                result.rows().forEach(row -> rows.add(
                        objectMapper.valueToTree(row)));
                offset += result.rows().size();
                if (!result.hasMore() || result.rows().isEmpty()) {
                    break;
                }
                if (offset >= 5000) {
                    throw datasourceError(400,
                            "data source exceeds 5000 rows; narrow the source");
                }
            }
        } catch (DataSourceException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
        return rows;
    }

    private PageException datasourceError(int status, String message) {
        return new PageException(status == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                : ErrorCodes.DATASOURCE_INVALID, status,
                status == 404 ? ProblemIds.DATASOURCE_NOT_FOUND : ProblemIds.INVALID_DATASOURCE,
                message);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private record GridOutcome(List<JsonNode> rows,
                               Map<String, GridValue> summary) {
    }

    private List<JsonNode> applyRowComputed(JsonNode component,
                                            List<JsonNode> rows,
                                            PageDataQuery query) {
        List<GridColumnDef> columns = GridFormulaJson.columns(component);
        if (columns.stream().noneMatch(GridColumnDef::isComputed)) {
            return rows;
        }
        return GridFormulaJson.toRows(gridFormula.applyRowComputed(
                GridFormulaJson.toMaps(rows), columns,
                GridFormulaJson.params(component, query.params())),
                objectMapper);
    }

    private GridOutcome applyAggregateWindow(JsonNode component,
                                             List<JsonNode> rows,
                                             PageDataQuery query) {
        List<GridColumnDef> columns = GridFormulaJson.columns(component);
        if (columns.stream().noneMatch(GridColumnDef::isComputed)) {
            return new GridOutcome(rows, Map.of());
        }
        GridFormulaEngine.ComputedResult result =
                gridFormula.applyAggregateAndWindow(
                        GridFormulaJson.toMaps(rows), columns,
                        GridFormulaJson.params(component, query.params()));
        return new GridOutcome(
                GridFormulaJson.toRows(result.rows(), objectMapper),
                result.summary());
    }

    /** RowDef x ColumnDef matrix over journal-line datasource rows. */
    private Map<String, Object> reportView(JsonNode component,
                                           List<JsonNode> rows,
                                           PageDataQuery query) {
        List<GridRowDef> rowDefs = GridFormulaJson.rowDefs(component);
        List<GridColumnDef> columnDefs =
                GridFormulaJson.columnDefs(component);
        GridFormulaEngine.ReportResult result = gridFormula.evaluateReport(
                rowDefs, columnDefs, GridFormulaJson.cellDefs(component),
                GridFormulaJson.toMaps(rows),
                GridFormulaJson.params(component, query.params()));
        List<JsonNode> items = new ArrayList<>();
        for (GridRowDef rowDef : rowDefs) {
            ObjectNode item = objectMapper.createObjectNode();
            item.put("code", rowDef.code());
            item.put("kind", rowDef.kind().name().toLowerCase());
            if (rowDef.label() != null) {
                item.put("label", rowDef.label());
            }
            if (rowDef.parentCode() != null) {
                item.put("parentCode", rowDef.parentCode());
            }
            Map<String, GridValue> cells =
                    result.cells().getOrDefault(rowDef.code(), Map.of());
            cells.forEach((col, value) -> item.set(col,
                    GridFormulaJson.toNode(value, objectMapper)));
            items.add(item);
        }
        Map<String, Object> view = pagedView(items, query);
        ArrayNode controls = objectMapper.createArrayNode();
        result.controls().forEach(control -> {
            ObjectNode entry = objectMapper.createObjectNode();
            entry.put("rowCode", control.rowCode());
            entry.put("columnCode", control.columnCode());
            entry.set("value", GridFormulaJson.toNode(control.value(),
                    objectMapper));
            entry.put("passed", control.passed());
            controls.add(entry);
        });
        view.put("controls", controls);
        ArrayNode unmapped = objectMapper.createArrayNode();
        result.unmappedAccounts().forEach(unmapped::add);
        view.put("unmappedAccounts", unmapped);
        return view;
    }

    /** Ledger detail (S03b shape) over journal-line datasource rows. */
    private Map<String, Object> ledgerView(JsonNode component,
                                           List<JsonNode> rows,
                                           PageDataQuery query) {
        JsonNode ledger = component.get("ledger");
        Map<String, GridValue> params =
                GridFormulaJson.params(component, query.params());
        String accountCode = firstParam(params, ledger, "accountCode");
        String periodStart = firstParam(params, ledger, "periodStart");
        String periodEnd = firstParam(params, ledger, "periodEnd");
        GridFormulaEngine.LedgerResult result = gridFormula.evaluateLedger(
                GridFormulaJson.toMaps(rows), accountCode, periodStart,
                periodEnd);
        List<JsonNode> items = new ArrayList<>();
        result.lines().forEach(line -> {
            ObjectNode item = objectMapper.createObjectNode();
            item.put("journalId", line.journalId());
            item.put("effectiveDate", line.effectiveDate());
            item.put("seq", line.seq());
            if (line.counterpartAccountCode() != null) {
                item.put("counterpartAccountCode",
                        line.counterpartAccountCode());
            }
            item.set("debit", GridFormulaJson.toNode(line.debit(),
                    objectMapper));
            item.set("credit", GridFormulaJson.toNode(line.credit(),
                    objectMapper));
            item.set("runningBalance", GridFormulaJson.toNode(
                    line.runningBalance(), objectMapper));
            items.add(item);
        });
        Map<String, Object> view = pagedView(items, query);
        Map<String, GridValue> summary = new LinkedHashMap<>();
        summary.put("openingBalance", result.openingBalance());
        summary.put("totalDebit", result.totalDebit());
        summary.put("totalCredit", result.totalCredit());
        summary.put("closingBalance", result.closingBalance());
        view.put("summary",
                GridFormulaJson.summaryNode(summary, objectMapper));
        return view;
    }

    private String firstParam(Map<String, GridValue> params,
                              JsonNode ledger, String key) {
        GridValue value = params.get(key);
        if (value instanceof GridValue.Str str) {
            return str.value();
        }
        JsonNode node = ledger == null ? null : ledger.get(key);
        return node != null && (node.isString() || node.isNumber())
                ? node.asString() : null;
    }

    private Map<String, Object> pagedView(List<JsonNode> items,
                                          PageDataQuery query) {
        int total = items.size();
        long from = (long) (query.page() - 1) * query.perPage();
        List<JsonNode> pageItems = from >= total ? List.of()
                : items.subList((int) from,
                        (int) Math.min(from + query.perPage(), total));
        ArrayNode array = objectMapper.createArrayNode();
        pageItems.forEach(array::add);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(PageFields.ITEMS, array);
        view.put(PageFields.TOTAL, total);
        return view;
    }
}
