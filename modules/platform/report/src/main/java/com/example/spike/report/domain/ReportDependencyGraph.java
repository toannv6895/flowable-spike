package com.example.spike.report.domain;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportExpressionAnalyzer.Analysis;
import com.example.spike.report.domain.ReportExpressionAnalyzer.Context;
import com.example.spike.report.domain.ReportExpressionAnalyzer.Phase;
import com.example.spike.report.domain.ReportExpressionAnalyzer.Symbols;
import com.example.spike.report.domain.ReportExpressionAnalyzer.ValueType;
import com.example.spike.report.domain.ReportExpressionAnalyzer.VariableKind;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dependency DAG of a report definition, built from stable node ids:
 * {@code field:amount}, {@code param:fromDate}, {@code variable:grandTotal}
 * (folded aggregate), {@code calculated:discount} (per-read calculation),
 * {@code group:byCustomer}, {@code column:lines.amount},
 * {@code subtotal:lines.amount}, {@code chart:revenue},
 * {@code crosstab:matrix1}, {@code element:gt}, {@code band:summary},
 * {@code dataset:main}. An edge {@code A -> B} means B depends on A, so
 * renaming or deleting A impacts B.
 *
 * <p>One graph drives four gates that used to be implicit or missing:
 * cycle detection with the offending path (variables may now reference
 * later declarations; the compiler emits them in topological order),
 * minimal field/parameter projection, rename/delete impact, and taint
 * propagation from sensitive or masked fields through calculated values,
 * aggregates, subtotals, percentages, charts and crosstabs. A masked
 * total must never be inferable from a visible percentage or subtotal,
 * so every derived output of a tainted node is itself tainted.
 *
 * <p>Clean-room note: the model follows the classic banded-report
 * aggregate scope (reset/increment/evaluation) shared by JasperReports
 * and DynamicReports; no code or DSL of either is exposed here, and the
 * canonical schema stays the source of truth behind the Jasper adapter.
 */
public final class ReportDependencyGraph {

    public enum NodeKind {
        FIELD, PARAMETER, CALCULATED, VARIABLE, GROUP, COLUMN, SUBTOTAL,
        CHART, CROSSTAB, ELEMENT, BAND, DATASET
    }

    public record Node(String id, NodeKind kind, String key, String path,
                       Phase phase) {
    }

    /** Total expression cost budget for one report definition. */
    public static final int MAX_TOTAL_COST = 5_000;

    private static final Set<String> CALCULATIONS =
            Set.of("SUM", "COUNT", "AVERAGE", "MIN", "MAX", "NONE");
    private static final Set<String> RESET_SCOPES =
            Set.of("REPORT", "PAGE", "GROUP");
    private static final Set<String> INCREMENT_SCOPES =
            Set.of("REPORT", "PAGE", "GROUP", "NONE");

    private final Map<String, Node> nodes = new LinkedHashMap<>();
    private final Map<String, Set<String>> dependents = new LinkedHashMap<>();
    private final Map<String, Set<String>> dependencies = new LinkedHashMap<>();
    private final Map<String, Analysis> analyses = new LinkedHashMap<>();
    private final List<ReportValidationError> errors = new ArrayList<>();
    private final Set<String> sensitiveSeeds = new LinkedHashSet<>();
    /** Nodes whose taint changes structure, not just a displayed value. */
    private final Set<String> structuralOwners = new LinkedHashSet<>();
    private List<String> topoOrder = List.of();
    /** Dataset fields (key -> sensitive) for dynamic column expansion. */
    private final Map<String, Boolean> datasetFieldSensitive =
            new LinkedHashMap<>();
    private List<String> cycle = List.of();

    private final ReportExpressionAnalyzer analyzer =
            new ReportExpressionAnalyzer();
    private Symbols symbols = Symbols.of(Map.of(), Map.of(), Map.of(),
            Map.of());
    private int totalCost;

    private ReportDependencyGraph() {
    }

    public static ReportDependencyGraph build(Map<String, Object> definition) {
        ReportDependencyGraph graph = new ReportDependencyGraph();
        if (definition != null) {
            graph.buildAll(definition);
        }
        return graph;
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    public Map<String, Node> nodes() {
        return Map.copyOf(nodes);
    }

    public List<ReportValidationError> errors() {
        return List.copyOf(errors);
    }

    public Analysis analysis(String nodeId) {
        return analyses.get(nodeId);
    }

    /** Cycle as a node-id path (first == last), empty when acyclic. */
    public List<String> cycle() {
        return cycle;
    }

    /** All nodes in dependency-first order; empty when cyclic. */
    public List<String> topologicalOrder() {
        return topoOrder;
    }

    /** Variable/calculated keys in the order the compiler must emit them. */
    public List<String> variableEvaluationOrder() {
        List<String> order = new ArrayList<>();
        for (String id : topoOrder) {
            Node node = nodes.get(id);
            if (node != null && (node.kind() == NodeKind.VARIABLE
                    || node.kind() == NodeKind.CALCULATED)
                    && id.startsWith(node.kind() == NodeKind.VARIABLE
                            ? "variable:" : "calculated:")) {
                order.add(node.key());
            }
        }
        return order;
    }

    /** Transitive dependents of a node, in topological order. */
    public List<String> impactOf(String nodeId) {
        Set<String> reached = reachable(nodeId, dependents);
        reached.remove(nodeId);
        List<String> ordered = new ArrayList<>();
        for (String id : topoOrder) {
            if (reached.contains(id)) {
                ordered.add(id);
            }
        }
        for (String id : reached) {
            if (!ordered.contains(id)) {
                ordered.add(id);
            }
        }
        return ordered;
    }

    /**
     * Fields actually needed by bands, groups, sort and filters. Declared
     * but unreferenced fields (and fields only used by an unused variable)
     * are projected out, so the dataset query and the compiled design
     * never carry data the report does not read.
     */
    public Set<String> requiredFields() {
        return requiredOfKind("field:");
    }

    public Set<String> requiredParameters() {
        return requiredOfKind("param:");
    }

    /** Variable/calculated keys reachable from a band (compiler emits these). */
    public Set<String> requiredVariables() {
        Set<String> closure = outputClosure();
        Set<String> out = new LinkedHashSet<>();
        for (String id : closure) {
            if (id.startsWith("variable:") || id.startsWith("calculated:")) {
                out.add(id.substring(id.indexOf(':') + 1));
            }
        }
        return out;
    }

    private Set<String> requiredOfKind(String prefix) {
        Set<String> closure = outputClosure();
        Set<String> out = new LinkedHashSet<>();
        for (String id : closure) {
            if (id.startsWith(prefix)) {
                out.add(id.substring(prefix.length()));
            }
        }
        return out;
    }

    private Set<String> outputClosure() {
        Set<String> closure = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        for (Node node : nodes.values()) {
            if (node.kind() == NodeKind.BAND
                    || node.kind() == NodeKind.DATASET) {
                queue.add(node.id());
            }
        }
        while (!queue.isEmpty()) {
            String id = queue.poll();
            if (closure.add(id)) {
                queue.addAll(dependencies.getOrDefault(id, Set.of()));
            }
        }
        return closure;
    }

    /** Every node tainted by the given seed node ids (seeds included). */
    public Set<String> taintedNodes(Set<String> seedNodeIds) {
        Set<String> tainted = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>(seedNodeIds);
        while (!queue.isEmpty()) {
            String id = queue.poll();
            if (nodes.containsKey(id) && tainted.add(id)) {
                queue.addAll(dependents.getOrDefault(id, Set.of()));
            }
        }
        return tainted;
    }

    public Set<String> taintedByMaskedFields(Set<String> maskedFieldKeys) {
        Set<String> seeds = new LinkedHashSet<>();
        for (String key : maskedFieldKeys == null
                ? Set.<String>of() : maskedFieldKeys) {
            seeds.add("field:" + key);
            seeds.add("calculated:" + key);
        }
        return taintedNodes(seeds);
    }

    /**
     * Structural owners (group, printWhen, chart category, crosstab
     * bucket) tainted by masked fields. Masking a displayed value is
     * safe; masking a grouping or visibility decision would leak
     * cardinality or change semantics silently, so callers refuse.
     */
    public List<String> structuralTaint(Set<String> maskedFieldKeys) {
        Set<String> tainted = taintedByMaskedFields(maskedFieldKeys);
        List<String> out = new ArrayList<>();
        for (String owner : structuralOwners) {
            if (tainted.contains(owner)) {
                out.add(owner);
            }
        }
        return out;
    }

    /** Chart/crosstab nodes tainted by masked fields (refuse, not blank). */
    public List<String> aggregateVisualTaint(Set<String> maskedFieldKeys) {
        Set<String> tainted = taintedByMaskedFields(maskedFieldKeys);
        List<String> out = new ArrayList<>();
        for (String id : tainted) {
            Node node = nodes.get(id);
            if (node != null && (node.kind() == NodeKind.CHART
                    || node.kind() == NodeKind.CROSSTAB)) {
                out.add(id);
            }
        }
        return out;
    }

    /**
     * Rename gate for the designer: the new key must be valid and free,
     * and the caller gets the exact dependents that must be rewritten.
     */
    public List<ReportValidationError> validateRename(String nodeId,
                                                      String newKey) {
        List<ReportValidationError> out = new ArrayList<>();
        Node node = nodes.get(nodeId);
        if (node == null) {
            out.add(new ReportValidationError("REPORT_DAG_NODE", "$",
                    "Không tìm thấy đối tượng: " + nodeId));
            return out;
        }
        if (newKey == null
                || !newKey.matches("^[A-Za-z][A-Za-z0-9_]{0,63}$")) {
            out.add(new ReportValidationError("REPORT_KEY", node.path(),
                    "Khoá mới không hợp lệ"));
            return out;
        }
        String prefix = nodeId.substring(0, nodeId.indexOf(':') + 1);
        if (nodes.containsKey(prefix + newKey)
                && !newKey.equals(node.key())) {
            out.add(new ReportValidationError("REPORT_KEY_DUPLICATE",
                    node.path(), "Khoá đã tồn tại: " + newKey));
        }
        return out;
    }

    /** Delete gate: non-empty impact means the delete must be blocked. */
    public List<String> deleteBlockers(String nodeId) {
        return impactOf(nodeId);
    }

    // ------------------------------------------------------------------
    // Build
    // ------------------------------------------------------------------

    private void buildAll(Map<String, Object> definition) {
        Map<String, Object> dataset = map(definition.get("dataset"));
        Map<String, ValueType> fieldTypes = new LinkedHashMap<>();
        Map<String, ValueType> paramTypes = new LinkedHashMap<>();
        Map<String, ValueType> variableTypes = new LinkedHashMap<>();
        Map<String, VariableKind> variableKinds = new LinkedHashMap<>();

        List<Map<String, Object>> fields = new ArrayList<>(
                dataset == null ? List.of()
                        : list(dataset.get("fields")));
        // Truong dong con (master-detail) cung la truong dataset
        // cua dong phang: bieu thuc/cot/placeholder tham chieu
        // nhu truong dau chung tu, taint nhu nhau.
        Map<String, Object> detail = dataset == null ? null
                : map(dataset.get("detail"));
        if (detail != null) {
            fields.addAll(list(detail.get("fields")));
        }
        // PARITY28-B: own-dataset table fields are real dataset
        // fields for taint/required purposes.
        for (Map<String, Object> table
                : ReportTableSemantics.tables(definition)) {
            if (!ReportTableSemantics.hasOwnDataset(table)) {
                continue;
            }
            Map<String, Object> own = ReportTableSemantics
                    .datasetOf(definition, table);
            fields.addAll(list(own.get("fields")));
            Map<String, Object> ownDetail =
                    map(own.get("detail"));
            if (ownDetail != null) {
                fields.addAll(list(ownDetail.get("fields")));
            }
        }
        for (Map<String, Object> field : fields) {
            String key = str(field.get("key"));
            if (key == null) {
                continue;
            }
            fieldTypes.put(key, ValueType.ofDeclared(str(field.get("type"))));
            datasetFieldSensitive.putIfAbsent(key,
                    Boolean.TRUE.equals(field.get("sensitive")));
            addNode("field:" + key, NodeKind.FIELD, key,
                    "$.dataset.fields." + key, Phase.NOW);
            if (Boolean.TRUE.equals(field.get("sensitive"))) {
                sensitiveSeeds.add("field:" + key);
            }
        }
        for (Map<String, Object> param : list(definition.get("parameters"))) {
            String key = str(param.get("key"));
            if (key == null) {
                continue;
            }
            paramTypes.put(key, ValueType.ofDeclared(str(param.get("type"))));
            addNode("param:" + key, NodeKind.PARAMETER, key,
                    "$.parameters." + key, Phase.NOW);
            if (Boolean.TRUE.equals(param.get("sensitive"))) {
                sensitiveSeeds.add("param:" + key);
            }
        }
        List<Map<String, Object>> variables = list(definition.get("variables"));
        for (Map<String, Object> variable : variables) {
            String key = str(variable.get("key"));
            if (key == null) {
                continue;
            }
            boolean aggregate = !"NONE".equals(calculation(variable));
            variableKinds.put(key, aggregate ? VariableKind.AGGREGATE
                    : VariableKind.CALCULATED);
            variableTypes.put(key,
                    aggregate ? ValueType.NUMBER : ValueType.UNKNOWN);
        }
        symbols = Symbols.of(fieldTypes, paramTypes, variableTypes,
                variableKinds);

        // Calculated dataset fields are modelled for impact analysis but
        // not computed by the resolver/compiler yet: reject explicitly
        // instead of silently ignoring the expression (use a calculated
        // variable or a column expression instead).
        for (Map<String, Object> field : fields) {
            String key = str(field.get("key"));
            if (key != null && field.get("expression") instanceof Map) {
                String id = "calculated:" + key;
                addNode(id, NodeKind.CALCULATED, key,
                        "$.dataset.fields." + key, Phase.NOW);
                analyzeInto(id, map(field.get("expression")),
                        "$.dataset.fields." + key + ".expression",
                        new Context(false, Phase.NOW));
                error("REPORT_CALCULATED_FIELD_UNSUPPORTED",
                        "$.dataset.fields." + key + ".expression",
                        "Trường tính toán trong nguồn dữ liệu chưa được hỗ "
                                + "trợ; hãy dùng biến tính toán hoặc biểu "
                                + "thức cột");
            }
        }

        buildDatasetNode(dataset);
        buildGroups(definition);
        buildVariables(variables, variableTypes);
        buildBands(definition);

        if (totalCost > MAX_TOTAL_COST) {
            error("REPORT_EXPRESSION_COST", "$",
                    "Toàn bộ biểu thức vượt quá ngân sách chi phí tính toán");
        }
        detectCycleAndOrder();
        if (!cycle.isEmpty()) {
            error("REPORT_DEPENDENCY_CYCLE", "$",
                    "Vòng lặp phụ thuộc: " + String.join(" -> ", cycle));
        }
        checkSensitiveTaint();
    }

    private void buildDatasetNode(Map<String, Object> dataset) {
        addNode("dataset:main", NodeKind.DATASET, "main", "$.dataset",
                Phase.NOW);
        if (dataset == null) {
            return;
        }
        for (Map<String, Object> sort : list(dataset.get("sort"))) {
            dependOnField("dataset:main", str(sort.get("field")));
        }
        for (Map<String, Object> filter : list(dataset.get("filters"))) {
            dependOnField("dataset:main", str(filter.get("field")));
            String parameter = str(filter.get("parameter"));
            if (parameter != null) {
                edge("param:" + parameter, "dataset:main");
            }
        }
    }

    private void buildGroups(Map<String, Object> definition) {
        for (Map<String, Object> group : list(definition.get("groups"))) {
            String key = str(group.get("key"));
            if (key == null) {
                continue;
            }
            String id = "group:" + key;
            addNode(id, NodeKind.GROUP, key, "$.groups." + key, Phase.GROUP);
            dependOnField(id, str(group.get("field")));
            structuralOwners.add(id);
        }
    }

    private void buildVariables(List<Map<String, Object>> variables,
                                Map<String, ValueType> variableTypes) {
        // Two passes so a calculated variable can infer its type from a
        // calculated variable declared after it; only the second pass
        // records errors and edges.
        for (int pass = 0; pass < 2; pass++) {
            boolean record = pass == 1;
            for (Map<String, Object> variable : variables) {
                String key = str(variable.get("key"));
                if (key == null) {
                    continue;
                }
                String calculation = calculation(variable);
                boolean aggregate = !"NONE".equals(calculation);
                String id = (aggregate ? "variable:" : "calculated:") + key;
                Phase phase = Phase.ofDeclared(
                        str(variable.get("evaluationTime")));
                if (record) {
                    addNode(id, aggregate ? NodeKind.VARIABLE
                                    : NodeKind.CALCULATED, key,
                            "$.variables." + key,
                            phase == null ? Phase.AUTO : phase);
                    validateVariableScopes(variable, key, calculation,
                            phase);
                }
                Analysis analysis = analyzer.analyze(
                        map(variable.get("expression")),
                        "$.variables." + key + ".expression", symbols,
                        new Context(true,
                                phase == null ? Phase.AUTO : phase,
                                aggregate));
                if (!record) {
                    if (!aggregate) {
                        variableTypes.put(key, analysis.type());
                    }
                    continue;
                }
                recordAnalysis(id, analysis);
                if (aggregate && !"COUNT".equals(calculation)
                        && analysis.type() != ValueType.NUMBER
                        && analysis.type() != ValueType.UNKNOWN
                        && analysis.type() != ValueType.NULL) {
                    error("REPORT_EXPRESSION_TYPE",
                            "$.variables." + key + ".expression",
                            "Phép tổng hợp " + calculation
                                    + " chỉ nhận giá trị số theo dòng");
                }
                if (analysis.containsAggregate()) {
                    error(aggregate
                                    ? "REPORT_VARIABLE_DOUBLE_AGGREGATE"
                                    : "REPORT_VARIABLE_AGGREGATE_EXPRESSION",
                            "$.variables." + key + ".expression",
                            aggregate
                                    ? "Biến đã khai phép tổng hợp "
                                            + calculation
                                            + " nên biểu thức phải là giá "
                                            + "trị theo dòng, không lồng "
                                            + "hàm tổng hợp"
                                    : "Biến tính toán không chứa hàm tổng "
                                            + "hợp; hãy khai calculation và "
                                            + "phạm vi đặt lại");
                }
                if (!aggregate && analysis.expressionOnAggregate()
                        && !analysis.fieldRefs().isEmpty()
                        && phase != null && phase != Phase.NOW
                        && phase != Phase.AUTO) {
                    error("REPORT_PHASE_MIXED",
                            "$.variables." + key + ".expression",
                            "Biến tính toán trộn giá trị theo dòng với giá "
                                    + "trị đã tổng hợp ở thời điểm đọc "
                                    + "muộn; hãy đặt biểu thức ở phần tử "
                                    + "hoặc đọc ngay theo dòng");
                }
                String resetGroup = str(variable.get("resetGroup"));
                if ("GROUP".equals(str(variable.get("resetScope")))
                        && resetGroup != null) {
                    edge("group:" + resetGroup, id);
                }
                String incrementGroup = str(variable.get("incrementGroup"));
                if ("GROUP".equals(str(variable.get("incrementScope")))
                        && incrementGroup != null) {
                    edge("group:" + incrementGroup, id);
                }
            }
            symbols = Symbols.of(symbols.fields(), symbols.parameters(),
                    variableTypes, symbols.variableKinds());
        }
    }

    private void validateVariableScopes(Map<String, Object> variable,
                                        String key, String calculation,
                                        Phase phase) {
        String path = "$.variables." + key;
        if (!CALCULATIONS.contains(calculation)) {
            error("REPORT_VARIABLE_CALCULATION", path + ".calculation",
                    "Phép tổng hợp không thuộc danh sách cho phép: "
                            + calculation);
        }
        if (variable.get("evaluationTime") != null && phase == null) {
            error("REPORT_VARIABLE_EVALUATION", path + ".evaluationTime",
                    "Thời điểm đọc phải là NOW, PAGE, GROUP, REPORT hoặc AUTO");
        }
        String reset = str(variable.get("resetScope"));
        if (reset != null && !RESET_SCOPES.contains(reset)) {
            error("REPORT_VARIABLE_RESET", path + ".resetScope",
                    "Phạm vi đặt lại phải là REPORT, PAGE hoặc GROUP");
        }
        String increment = str(variable.get("incrementScope"));
        if (increment != null && !INCREMENT_SCOPES.contains(increment)) {
            error("REPORT_VARIABLE_INCREMENT", path + ".incrementScope",
                    "Phạm vi tăng phải là REPORT, PAGE, GROUP hoặc NONE");
        }
        if (phase == Phase.GROUP
                && !nodes.keySet().stream()
                        .anyMatch(id -> id.startsWith("group:"))) {
            error("REPORT_VARIABLE_EVALUATION", path + ".evaluationTime",
                    "Đọc theo nhóm cần ít nhất một nhóm đã khai");
        }
    }

    private void buildBands(Map<String, Object> definition) {
        for (Map<String, Object> band : list(definition.get("bands"))) {
            String bandKey = str(band.get("key"));
            if (bandKey == null) {
                continue;
            }
            String bandId = "band:" + bandKey;
            Phase phase = Phase.AUTO.resolve(str(band.get("type")));
            addNode(bandId, NodeKind.BAND, bandKey, "$.bands." + bandKey,
                    phase);
            String groupKey = str(band.get("groupKey"));
            if (groupKey != null) {
                edge("group:" + groupKey, bandId);
            }
            if (band.get("printWhen") instanceof Map) {
                analyzeInto(bandId, map(band.get("printWhen")),
                        "$.bands." + bandKey + ".printWhen",
                        new Context(true, Phase.REPORT));
                structuralOwners.add(bandId);
            }
            for (Map<String, Object> element : list(band.get("elements"))) {
                String elementId = buildElement(element,
                        "$.bands." + bandKey, phase);
                if (elementId != null) {
                    edge(elementId, bandId);
                }
            }
        }
    }

    private String buildElement(Map<String, Object> element, String bandPath,
                                Phase bandPhase) {
        String key = str(element.get("key"));
        if (key == null) {
            return null;
        }
        String type = str(element.get("type"));
        String id = "element:" + key;
        String path = bandPath + ".elements." + key;
        addNode(id, NodeKind.ELEMENT, key, path, bandPhase);
        if (element.get("printWhen") instanceof Map) {
            // I4-07: aggregate printWhen reads the whole
            // dataset; phase REPORT, aggregate scope on.
            analyzeInto(id, map(element.get("printWhen")),
                    path + ".printWhen", new Context(true, Phase.REPORT));
            structuralOwners.add(id);
        }
        if (element.get("conditionalStyle") instanceof Map) {
            Map<String, Object> conditional = map(
                    element.get("conditionalStyle"));
            if (conditional.get("expression") instanceof Map) {
                analyzeInto(id,
                        map(conditional.get("expression")),
                        path + ".conditionalStyle",
                        new Context(false, bandPhase));
                structuralOwners.add(id);
            }
        }
        if (element.get("expression") instanceof Map) {
            analyzeInto(id, map(element.get("expression")),
                    path + ".expression", new Context(false, bandPhase));
        }
        switch (type == null ? "" : type) {
            case "TABLE" -> buildTable(element, id, path);
            case "CHART" -> {
                String chartId = "chart:" + key;
                addNode(chartId, NodeKind.CHART, key, path + ".chart",
                        Phase.REPORT);
                Map<String, Object> chart = map(element.get("chart"));
                if (chart != null) {
                    if (chart.get("categoryExpression") instanceof Map) {
                        analyzeInto(chartId,
                                map(chart.get("categoryExpression")),
                                path + ".chart.categoryExpression",
                                new Context(false, Phase.REPORT));
                        structuralOwners.add(chartId);
                    }
                    if (chart.get("valueExpression") instanceof Map) {
                        analyzeInto(chartId,
                                map(chart.get("valueExpression")),
                                path + ".chart.valueExpression",
                                new Context(false, Phase.REPORT));
                    }
                }
                edge(chartId, id);
            }
            case "CROSSTAB" -> {
                String crosstabId = "crosstab:" + key;
                addNode(crosstabId, NodeKind.CROSSTAB, key,
                        path + ".crosstab", Phase.REPORT);
                Map<String, Object> spec = map(element.get("crosstab"));
                if (spec != null) {
                    dependOnField(crosstabId, str(spec.get("rowField")));
                    dependOnField(crosstabId, str(spec.get("columnField")));
                    dependOnField(crosstabId, str(spec.get("measureField")));
                    structuralOwners.add(crosstabId);
                }
                edge(crosstabId, id);
            }
            case "MATRIX" -> {
                String crosstabId = "crosstab:" + key;
                addNode(crosstabId, NodeKind.CROSSTAB, key,
                        path + ".matrix", Phase.REPORT);
                Map<String, Object> matrix = map(element.get("matrix"));
                if (matrix != null) {
                    dependOnField(crosstabId, str(matrix.get("rowField")));
                    dependOnField(crosstabId, str(matrix.get("colField")));
                    if (matrix.get("valueExpression") instanceof Map) {
                        analyzeInto(crosstabId,
                                map(matrix.get("valueExpression")),
                                path + ".matrix.valueExpression",
                                new Context(false, Phase.REPORT));
                    }
                    structuralOwners.add(crosstabId);
                }
                edge(crosstabId, id);
            }
            case "SPARKLINE" -> {
                Map<String, Object> sparkline = map(element.get("sparkline"));
                if (sparkline != null) {
                    dependOnField(id, str(sparkline.get("valueField")));
                    dependOnField(id, str(sparkline.get("categoryField")));
                    for (String prop : List.of("categoryExpression",
                            "valueExpression")) {
                        if (sparkline.get(prop) instanceof Map) {
                            analyzeInto(id, map(sparkline.get(prop)),
                                    path + ".sparkline." + prop,
                                    new Context(false, Phase.REPORT));
                        }
                    }
                }
            }
            case "MAP" -> {
                Map<String, Object> mapProps = map(element.get("map"));
                if (mapProps != null) {
                    for (String prop : List.of("labelField", "latitudeField",
                            "longitudeField", "regionField", "valueField")) {
                        dependOnField(id, str(mapProps.get(prop)));
                    }
                }
            }
            case "CONTAINER" -> {
                Map<String, Object> container = map(element.get("container"));
                if (container != null) {
                    Object raw = container.get("children") != null
                            ? container.get("children")
                            : container.get("elements");
                    for (Map<String, Object> child : list(raw)) {
                        String childId = buildElement(child, path, bandPhase);
                        if (childId != null) {
                            edge(childId, id);
                        }
                    }
                }
            }
            case "SUBREPORT" -> {
                Map<String, Object> subreport = map(element.get("subreport"));
                if (subreport != null) {
                    for (Map<String, Object> parameter
                            : list(subreport.get("parameters"))) {
                        if (parameter.get("expression") instanceof Map) {
                            analyzeInto(id, map(parameter.get("expression")),
                                    path + ".subreport.parameters",
                                    new Context(false, bandPhase));
                        }
                    }
                }
            }
            case "TEXT" -> {
                // Placeholder {{field}} la phu thuoc du lieu that:
                // requiredFields + taint phai thay, neu khong
                // compiler thieu truong / lo truong bi che.
                String text = str(element.get("text"));
                for (String ref : ReportPlaceholder.fields(text)) {
                    dependOnField(id, ref);
                }
            }
            default -> {
                // Line/shape/page-number carry no data dependency.
            }
        }
        return id;
    }

    private static void collectFieldRefs(Map<String, Object> expr,
            Set<String> out) {
        if (expr == null) {
            return;
        }
        if ("FIELD".equals(str(expr.get("kind")))
                && str(expr.get("ref")) != null
                && !"*".equals(str(expr.get("ref")))) {
            out.add(str(expr.get("ref")));
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            collectFieldRefs(arg, out);
        }
    }

    private void buildTable(Map<String, Object> element, String elementId,
                            String path) {
        Map<String, Object> table = map(element.get("table"));
        if (table == null) {
            return;
        }
        String elementKey = elementId.substring("element:".length());
        Set<String> seenColumns = new HashSet<>();
        // Fields already bound by an explicit column expression are
        // not re-expanded by a dynamic template (mirror of
        // ReportTableLayout); sensitive fields never expand.
        Set<String> explicitFieldKeys = new HashSet<>();
        for (Map<String, Object> column : list(table.get("columns"))) {
            if (!Boolean.TRUE.equals(column.get("dynamic"))) {
                collectFieldRefs(map(column.get("expression")),
                        explicitFieldKeys);
            }
        }
        for (Map<String, Object> column : list(table.get("columns"))) {
            String columnKey = str(column.get("key"));
            if (columnKey == null) {
                continue;
            }
            if (!seenColumns.add(columnKey)) {
                error("REPORT_COLUMN_DUPLICATE",
                        path + ".table.columns." + columnKey,
                        "Khoá cột bị trùng trong bảng: " + columnKey);
                continue;
            }
            String columnId = "column:" + elementKey + "." + columnKey;
            addNode(columnId, NodeKind.COLUMN, columnKey,
                    path + ".table.columns." + columnKey, Phase.NOW);
            if (column.get("expression") instanceof Map) {
                analyzeInto(columnId, map(column.get("expression")),
                        path + ".table.columns." + columnKey + ".expression",
                        new Context(false, Phase.NOW));
            }
            edge(columnId, elementId);
            if (Boolean.TRUE.equals(column.get("dynamic"))) {
                // The template expands at compile time into one leaf
                // per unbound, non-sensitive dataset field. Those
                // fields are real dependencies: without them the
                // minimal projection drops a late field and Jasper
                // validation fails with "Field not found" at render
                // (retest 2026-12-25), and masking taint would not
                // reach the expanded leaf.
                for (Map.Entry<String, Boolean> field
                        : datasetFieldSensitive.entrySet()) {
                    if (!field.getValue()
                            && !explicitFieldKeys.contains(
                                    field.getKey())) {
                        dependOnField(columnId, field.getKey());
                        explicitFieldKeys.add(field.getKey());
                    }
                }
            }
            if (column.get("footerExpression") instanceof Map) {
                String subtotalId = "subtotal:" + elementKey + "."
                        + columnKey;
                addNode(subtotalId, NodeKind.SUBTOTAL, columnKey,
                        path + ".table.columns." + columnKey
                                + ".footerExpression", Phase.REPORT);
                analyzeInto(subtotalId, map(column.get("footerExpression")),
                        path + ".table.columns." + columnKey
                                + ".footerExpression",
                        new Context(true, Phase.REPORT));
                edge(subtotalId, elementId);
            }
            for (Map<String, Object> conditional
                    : ReportTableSemantics
                            .conditionalRulesOf(column)) {
                if (conditional.get("expression") instanceof Map) {
                    // Style-by-value is a visibility decision:
                    // sensitive input must refuse, not leak. A
                    // ROW rule paints every column, so every
                    // column is a structural owner (I4-06).
                    if ("ROW".equals(str(conditional.get("scope")))) {
                        for (Map<String, Object> other
                                : list(table.get("columns"))) {
                            structuralOwners.add("column:"
                                    + elementKey + "."
                                    + str(other.get("key")));
                        }
                    } else {
                        structuralOwners.add(columnId);
                    }
                    analyzeInto(columnId,
                            map(conditional.get("expression")),
                            path + ".table.columns." + columnKey
                                    + ".conditionalStyle",
                            new Context(false, Phase.NOW));
                }
            }
            if (column.get("groupFooterExpression") instanceof Map) {
                String groupSubtotalId = "groupsubtotal:" + elementKey
                        + "." + columnKey;
                addNode(groupSubtotalId, NodeKind.SUBTOTAL, columnKey,
                        path + ".table.columns." + columnKey
                                + ".groupFooterExpression", Phase.GROUP);
                analyzeInto(groupSubtotalId,
                        map(column.get("groupFooterExpression")),
                        path + ".table.columns." + columnKey
                                + ".groupFooterExpression",
                        new Context(true, Phase.GROUP));
                edge(groupSubtotalId, elementId);
            }
        }
        // PARITY28-B carry columns aggregate even without an
        // authored footerExpression (synthesised SUM).
        for (String carryKey : ReportTableSemantics
                .carryColumnKeys(element)) {
            if (!ReportTableSemantics.carryEnabled(element)) {
                break;
            }
            Map<String, Object> column = list(table.get("columns"))
                    .stream()
                    .filter(c -> carryKey.equals(
                            str(c.get("key"))))
                    .findFirst().orElse(null);
            if (column == null
                    || column.get("footerExpression") != null) {
                continue;
            }
            String subtotalId = "subtotal:" + elementKey + "."
                    + carryKey;
            if (nodes.containsKey(subtotalId)) {
                continue;
            }
            addNode(subtotalId, NodeKind.SUBTOTAL, carryKey,
                    path + ".table.carryForward", Phase.REPORT);
            String ref = str(map(column.get("expression"))
                    .get("ref"));
            if (ref != null) {
                dependOnField(subtotalId, ref);
            }
            edge(subtotalId, elementId);
        }
        // Own groups are structural (grouping decision).
        if (ReportTableSemantics.hasOwnGroups(element)) {
            for (Map<String, Object> group : list(
                    map(element.get("table")).get("groups"))) {
                String groupId = "group:" + elementKey + "."
                        + str(group.get("key"));
                addNode(groupId, NodeKind.GROUP,
                        str(group.get("key")),
                        path + ".table.groups", Phase.NOW);
                structuralOwners.add(groupId);
                if (str(group.get("field")) != null) {
                    dependOnField(groupId,
                            str(group.get("field")));
                }
                edge(groupId, elementId);
            }
        }
    }

    /**
     * Design-time taint: a field/parameter declared sensitive may be shown
     * directly (runtime masks it) but must not feed an aggregate, subtotal,
     * chart, crosstab, group or visibility decision, where the derived
     * value would let a reader infer what was masked.
     */
    private void checkSensitiveTaint() {
        if (sensitiveSeeds.isEmpty()) {
            return;
        }
        Set<String> tainted = taintedNodes(sensitiveSeeds);
        for (String id : tainted) {
            Node node = nodes.get(id);
            if (node == null || sensitiveSeeds.contains(id)) {
                continue;
            }
            switch (node.kind()) {
                case VARIABLE, SUBTOTAL -> error("REPORT_TAINT_AGGREGATE",
                        node.path(),
                        "Tổng hợp từ dữ liệu nhạy cảm bị che sẽ lộ giá trị "
                                + "qua tổng hoặc tỷ lệ: " + id);
                case CHART, CROSSTAB -> error("REPORT_TAINT_AGGREGATE",
                        node.path(),
                        "Biểu đồ/bảng chéo từ dữ liệu nhạy cảm bị che sẽ "
                                + "lộ giá trị qua hình dạng và tổng: " + id);
                case GROUP -> error("REPORT_TAINT_GROUP", node.path(),
                        "Không nhóm theo trường nhạy cảm bị che: " + id);
                default -> {
                    if (structuralOwners.contains(id)) {
                        error("REPORT_TAINT_STRUCTURAL", node.path(),
                                "Điều kiện hiện/ẩn hoặc trục phân loại "
                                        + "không dùng dữ liệu nhạy cảm bị "
                                        + "che: " + id);
                    }
                }
            }
        }
    }

    private void detectCycleAndOrder() {
        Map<String, Integer> state = new HashMap<>();
        Deque<String> stack = new ArrayDeque<>();
        for (String id : nodes.keySet()) {
            if (state.getOrDefault(id, 0) == 0
                    && dfs(id, state, stack)) {
                break;
            }
        }
        if (!cycle.isEmpty()) {
            topoOrder = List.of();
            return;
        }
        // Kahn, deterministic by declaration order.
        Map<String, Integer> indegree = new LinkedHashMap<>();
        nodes.keySet().forEach(id -> indegree.put(id,
                dependencies.getOrDefault(id, Set.of()).stream()
                        .filter(nodes::containsKey).toList().size()));
        Deque<String> ready = new ArrayDeque<>();
        indegree.forEach((id, degree) -> {
            if (degree == 0) {
                ready.add(id);
            }
        });
        List<String> order = new ArrayList<>();
        while (!ready.isEmpty()) {
            String id = ready.poll();
            order.add(id);
            for (String dependent : dependents.getOrDefault(id, Set.of())) {
                if (indegree.merge(dependent, -1, Integer::sum) == 0) {
                    ready.add(dependent);
                }
            }
        }
        topoOrder = order.size() == nodes.size() ? List.copyOf(order)
                : List.of();
    }

    private boolean dfs(String id, Map<String, Integer> state,
                        Deque<String> stack) {
        state.put(id, 1);
        stack.addLast(id);
        for (String dependency : dependencies.getOrDefault(id, Set.of())) {
            if (!nodes.containsKey(dependency)) {
                continue;
            }
            int mark = state.getOrDefault(dependency, 0);
            if (mark == 1) {
                List<String> path = new ArrayList<>(stack);
                int from = path.indexOf(dependency);
                cycle = new ArrayList<>(path.subList(from, path.size()));
                cycle.add(dependency);
                return true;
            }
            if (mark == 0 && dfs(dependency, state, stack)) {
                return true;
            }
        }
        stack.removeLast();
        state.put(id, 2);
        return false;
    }

    private Set<String> reachable(String start,
                                  Map<String, Set<String>> adjacency) {
        Set<String> reached = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        if (start != null) {
            queue.add(start);
        }
        while (!queue.isEmpty()) {
            String id = queue.poll();
            if (reached.add(id)) {
                queue.addAll(adjacency.getOrDefault(id, Set.of()));
            }
        }
        return reached;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private void analyzeInto(String ownerId, Map<String, Object> expr,
                             String path, Context context) {
        Analysis analysis = analyzer.analyze(expr, path, symbols, context);
        recordAnalysis(ownerId, analysis);
    }

    private void recordAnalysis(String ownerId, Analysis analysis) {
        analyses.merge(ownerId, analysis, ReportDependencyGraph::merge);
        errors.addAll(analysis.errors());
        totalCost += analysis.cost();
        for (String dependency : analysis.dependencies()) {
            edge(dependency, ownerId);
        }
    }

    private static Analysis merge(Analysis a, Analysis b) {
        Set<String> deps = new LinkedHashSet<>(a.dependencies());
        deps.addAll(b.dependencies());
        Set<String> fields = new LinkedHashSet<>(a.fieldRefs());
        fields.addAll(b.fieldRefs());
        Set<String> params = new LinkedHashSet<>(a.parameterRefs());
        params.addAll(b.parameterRefs());
        Set<String> vars = new LinkedHashSet<>(a.variableRefs());
        vars.addAll(b.variableRefs());
        List<ReportValidationError> errs = new ArrayList<>(a.errors());
        errs.addAll(b.errors());
        return new Analysis(deps, fields, params, vars, b.type(), b.phase(),
                a.containsAggregate() || b.containsAggregate(),
                a.expressionOnAggregate() || b.expressionOnAggregate(),
                a.nodes() + b.nodes(), Math.max(a.depth(), b.depth()),
                a.cost() + b.cost(), errs);
    }

    private void addNode(String id, NodeKind kind, String key, String path,
                         Phase phase) {
        nodes.putIfAbsent(id, new Node(id, kind, key, path, phase));
        dependents.putIfAbsent(id, new LinkedHashSet<>());
        dependencies.putIfAbsent(id, new LinkedHashSet<>());
    }

    private void edge(String dependency, String dependent) {
        if (dependency == null || dependent == null
                || dependency.equals(dependent)
                        && !dependency.startsWith("variable:")
                        && !dependency.startsWith("calculated:")) {
            // Self-reference of a variable is a real cycle; other
            // self-edges are structural noise.
            if (dependency == null || !dependency.equals(dependent)) {
                return;
            }
        }
        dependents.computeIfAbsent(dependency,
                k -> new LinkedHashSet<>()).add(dependent);
        dependencies.computeIfAbsent(dependent,
                k -> new LinkedHashSet<>()).add(dependency);
    }

    private void dependOnField(String ownerId, String fieldKey) {
        if (fieldKey != null) {
            edge("field:" + fieldKey, ownerId);
        }
    }

    private void error(String code, String path, String message) {
        errors.add(new ReportValidationError(code, path, message));
    }

    private static String calculation(Map<String, Object> variable) {
        String calculation = str(variable.get("calculation"));
        return calculation == null ? "NONE" : calculation;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map) {
                out.add((Map<String, Object>) item);
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }
}
