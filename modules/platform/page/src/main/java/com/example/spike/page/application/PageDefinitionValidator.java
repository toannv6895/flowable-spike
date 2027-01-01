package com.example.spike.page.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.form.api.FormValidationService;
import com.example.spike.form.api.GridFormulaJson;
import com.example.spike.form.api.DatasourceTypes;
import com.example.spike.page.domain.PageComponentTypes;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.domain.ProblemIds;
import com.example.spike.page.api.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Validates a raw page definition document: {@code key}/{@code name}
 * required, {@code components} a non-empty array of id/type components with
 * unique ids, datatable components carrying a valid datasource
 * ({@code {type:"masterData", collectionKey}} |
 * {@code {type:"serviceRegistry", serviceKey, operationKey, parameters?}} |
 * {@code {type:"slaDefinitions"}} | {@code {type:"static", options}};
 * legacy {@code kind} accepted as type), and optional datatable
 * {@code columns:[{field, label}]}. Works on JsonNode so wrong-typed input
 * yields validation problems instead of HTTP 500.
 */
@Component
public class PageDefinitionValidator {

    // Validation/event contract fields are the unified Form schema, so the
    // same contract validator (and condition-tree checker) runs here,
    // behind the form validation contract (step 4).
    private final FormValidationService formValidator;
    private final GridFormulaEngine gridFormula =
            GridFormulaEngine.create();

    public PageDefinitionValidator(FormValidationService formValidator) {
        this.formValidator = formValidator;
    }

    public List<ValidationProblem> validate(JsonNode content) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (content == null || !content.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DEFINITION,
                    "Page definition content must be a JSON object"));
            return problems;
        }
        String key = text(content, PageFields.KEY);
        if (isBlank(key)) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_KEY,
                    "Page definition key is required and must be a non-blank string"));
        } else if (key.length() > FormValidationService.MAX_KEY_LENGTH) {
            problems.add(ValidationProblem.of(ProblemIds.KEY_TOO_LONG,
                    "Page definition key must be at most "
                            + FormValidationService.MAX_KEY_LENGTH
                            + " characters"));
        } else if (!key.matches(FormValidationService.KEY_GRAMMAR)) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_KEY,
                    "Page definition key must match [A-Za-z0-9][A-Za-z0-9_-]*"));
        }
        if (!isLocalizedText(content.get(PageFields.NAME))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_NAME,
                    "Page definition name is required and must be a non-blank string "
                            + "or a LocalizedText object {vi, en}"));
        } else if (formValidator.localizedTextTooLong(
                content.get(PageFields.NAME),
                FormValidationService.MAX_NAME_LENGTH)) {
            problems.add(ValidationProblem.of(ProblemIds.NAME_TOO_LONG,
                    "Page definition name must be at most "
                            + FormValidationService.MAX_NAME_LENGTH
                            + " characters per locale"));
        }
        JsonNode components = content.get(PageFields.COMPONENTS);
        if (components == null || !components.isArray() || components.isEmpty()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                    "components is required and must be a non-empty array"));
        } else {
            validateComponents(components, problems, new HashSet<>(), 0,
                    FormValidationService.semanticsVersion(content));
            // Same condition reference graph as forms: a dangling/cyclic
            // visibleWhen on a page silently hides the block at runtime.
            List<com.example.spike.form.api.ValidationProblem> graph =
                    formValidator.validateConditionGraph(content, components);
            graph.forEach(problem -> problems.add(
                    ValidationProblem.from(problem)));
            // Cấp định nghĩa dùng chung Form: trần component, computed
            // graph, outcomes, condition cấp trên, variable bắt buộc/trùng.
            // Chỉ trên bản unified (modelType page/schemaVersion 2): bản
            // legacy thô được converter đổi hình trước (text không variable
            // thành label) rồi PageDefinitionService validate lại bản đã
            // convert, nơi kiểm tra này chạy đầy đủ.
            boolean unified = "page".equals(text(content, "modelType"))
                    || (content.get("schemaVersion") != null
                            && content.get("schemaVersion").isIntegralNumber()
                            && content.get("schemaVersion").asInt() == 2);
            if (unified) {
                formValidator.sharedDefinitionProblems(content)
                        .forEach(problem -> problems.add(
                                ValidationProblem.from(problem)));
            }
        }
        // PageSchema-level options/columns (the flat frontend shape) are
        // validated wherever they appear, top level or on a datatable.
        validatePageOptions(content, problems);
        validateColumns(content.get(PageFields.COLUMNS), problems);
        gridFormula.validateComputedColumns(GridFormulaJson.columns(content))
                .forEach(message -> problems.add(ValidationProblem.of(
                        ProblemIds.INVALID_COLUMNS, message)));
        JsonNode favorite = content.get(PageFields.FAVORITE);
        if (favorite != null && !favorite.isNull() && !favorite.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_PAGE_OPTION,
                    "favorite must be a boolean"));
        }
        String scopeType = text(content, PageFields.SCOPE_TYPE);
        if (scopeType != null && !Set.of("none", "case", "process").contains(scopeType)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_PAGE_OPTION,
                    "scopeType must be one of none, case, process"));
        }
        return withTopLevelPaths(problems);
    }

    /** Path cấp định nghĩa cho problem chưa gắn element nào. */
    private static List<ValidationProblem> withTopLevelPaths(
            List<ValidationProblem> problems) {
        for (int i = 0; i < problems.size(); i++) {
            ValidationProblem problem = problems.get(i);
            if (problem.path() != null) {
                continue;
            }
            String path = switch (problem.problemId()) {
                case ProblemIds.MISSING_KEY, ProblemIds.KEY_TOO_LONG,
                        ProblemIds.KEY_MISMATCH -> "key";
                case ProblemIds.MISSING_NAME, ProblemIds.NAME_TOO_LONG -> "name";
                case ProblemIds.INVALID_COLUMNS -> "columns";
                case ProblemIds.INVALID_PAGE_OPTION -> "options";
                default -> "components";
            };
            problems.set(i, problem.atPath(path));
        }
        return problems;
    }

    private void validateComponents(JsonNode components,
                                    List<ValidationProblem> problems,
                                    Set<String> componentIds, int depth,
                                    int semanticsVersion) {
        if (depth > 5) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                    "components are nested too deeply"));
            return;
        }
        for (int index = 0; index < components.size(); index++) {
            JsonNode component = components.get(index);
            int before = problems.size();
            try {
            if (component == null || !component.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Each component must be a JSON object"));
                continue;
            }
            String id = text(component, PageFields.ID);
            if (isBlank(id)) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_COMPONENT_ID,
                        "Component id is required"));
            } else if (!componentIds.add(id)) {
                problems.add(ValidationProblem.of(ProblemIds.DUPLICATE_COMPONENT_ID,
                        "Duplicate component id " + id));
            }
            String type = text(component, PageFields.TYPE);
            if (isBlank(type)) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_COMPONENT_TYPE,
                        "Component type is required"));
                continue;
            }
            if (!PageComponentTypes.VALUES.contains(type)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_TYPE,
                        "Component type " + type + " is not supported"));
                continue;
            }
            formValidator.layoutProblems(component).forEach(problem ->
                    problems.add(ValidationProblem.from(problem)));
            for (String field : List.of(PageFields.LABEL, "text")) {
                formValidator.bindingProblems(component.get(field), field,
                        semanticsVersion)
                        .forEach(message -> problems.add(
                                ValidationProblem.of(
                                        ProblemIds.INVALID_COMPONENT, message)));
            }
            formValidator.stylingProblems(component, type).forEach(message ->
                    problems.add(ValidationProblem.of(
                            ProblemIds.INVALID_COMPONENT, message)));
            formValidator.contractProblems(component, semanticsVersion)
                    .forEach(problem ->
                    problems.add(ValidationProblem.from(problem)));
            // DOC-06 attachment/gallery config, same contract as forms.
            formValidator.attachmentProblems(component, type)
                    .forEach(problem -> problems.add(ValidationProblem.from(problem)));
            // P0 slice B element config, same contract as forms.
            formValidator.p0GridProblems(component, type)
                    .forEach(problem -> problems.add(ValidationProblem.from(problem)));
            // Security checks same as forms (URL scheme/script literal/
            // linkTemplate): Page previously accepted javascript: hrefs
            // and free-form scripts that Form rejects (Robert 30/12/2026).
            formValidator.securityProblems(component, type)
                    .forEach(problem -> problems.add(ValidationProblem.from(problem)));
            // Nhóm trước đây chỉ Form kiểm (choice/slider/container/
            // display/datasource/element/P1/base-props/condition tree):
            // cùng JSON component phải cùng verdict Page/Form.
            formValidator.sharedComponentProblems(component, type,
                            semanticsVersion)
                    .forEach(problem -> problems.add(ValidationProblem.from(problem)));
            validateBlockOptions(component, type, problems);
            validateBindings(component, problems);
            JsonNode datasource = component.get(PageFields.PAGE_DATASOURCE);
            if (datasource == null || datasource.isNull()) {
                datasource = component.get(PageFields.DATASOURCE);
            }
            // A datatable carrying a recordBinding renders the record
            // surface instead of page data, so it needs no datasource.
            boolean requiresDatasource = (PageComponentTypes.DATATABLE.equals(type)
                    || PageComponentTypes.KPI.equals(type))
                    && component.get("recordBinding") == null;
            if (requiresDatasource
                    && (datasource == null || datasource.isNull())) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_DATASOURCE,
                        "Component " + id + " requires a datasource"));
            } else if (datasource != null && !datasource.isNull()) {
                // Datasource trên mọi type đều được kiểm (trước đây select
                // mang datasource bị Page bỏ qua hoàn toàn).
                validateDatasource(datasource, problems);
            }
            validateColumns(component.get(PageFields.COLUMNS), problems);
            // Grid formula DAG/cycle/banned-function gate at publish.
            GridFormulaJson.validateComponent(gridFormula, component)
                    .forEach(message -> problems.add(ValidationProblem.of(
                            ProblemIds.INVALID_COLUMNS, message)));
            validatePageOptions(component, problems);
            validateDatatableOptions(component, problems);
            // Containers: children share the id space.
            for (String childField : new String[] {
                    PageFields.COMPONENTS, "detailComponents"}) {
                JsonNode children = component.get(childField);
                if (children != null && children.isArray()) {
                    validateComponents(children, problems, componentIds, depth + 1,
                        semanticsVersion);
                }
            }
            for (String sectionField : new String[] {"tabs", "steps", "sections"}) {
                JsonNode sections = component.get(sectionField);
                if (sections != null && sections.isArray()) {
                    for (JsonNode section : sections) {
                        JsonNode children = section == null ? null
                                : section.get(PageFields.COMPONENTS);
                        if (children != null && children.isArray()) {
                            validateComponents(children, problems,
                                    componentIds, depth + 1, semanticsVersion);
                        }
                    }
                }
            }
            } finally {
                // Structured path cho mọi problem của component này, kể cả
                // cây con (path tương đối) và problem delegate từ Form.
                for (int j = before; j < problems.size(); j++) {
                    problems.set(j, problems.get(j)
                            .prefixedPath("components[" + index + "]"));
                }
            }
        }
    }

    /**
     * Binding syntax in parameters/href: only {{path}} with a safe dotted
     * path rooted at $temp/$currentUser/$route or a plain variable; no
     * calls, operators or script. Values are resolved client-side and
     * re-validated server-side as plain equality parameters.
     */
    private void validateBindings(JsonNode component,
                                  List<ValidationProblem> problems) {
        JsonNode parameters = component.get(PageFields.PARAMETERS);
        if (parameters != null && !parameters.isNull()) {
            if (!parameters.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        "parameters must be a JSON object"));
            } else {
                parameters.properties().forEach(entry -> {
                    if (!entry.getKey().matches("[A-Za-z_][A-Za-z0-9_.]*")) {
                        problems.add(ValidationProblem.of(
                                ProblemIds.INVALID_DATASOURCE,
                                "Invalid parameter name " + entry.getKey()));
                    }
                    validateBindingValue(entry.getValue(), problems);
                });
            }
        }
        JsonNode pageDatasource = component.get(PageFields.PAGE_DATASOURCE);
        if (pageDatasource != null && pageDatasource.isObject()) {
            JsonNode dsParameters = pageDatasource.get(PageFields.PARAMETERS);
            if (dsParameters != null && dsParameters.isObject()) {
                dsParameters.properties().forEach(entry ->
                        validateBindingValue(entry.getValue(), problems));
            }
        }
        JsonNode href = component.get("href");
        if (href != null && href.isString()) {
            validateBindingText(href.asString(), problems);
        }
    }

    private void validateBindingValue(JsonNode value,
                                      List<ValidationProblem> problems) {
        if (value != null && value.isString()) {
            validateBindingText(value.asString(), problems);
        } else if (value != null && !value.isNull() && !value.isNumber()
                && !value.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "parameter values must be scalar"));
        }
    }

    private void validateBindingText(String text,
                                     List<ValidationProblem> problems) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\\{\\{\\s*([^{}]+?)\\s*\\}\\}").matcher(text);
        while (matcher.find()) {
            String path = matcher.group(1).trim();
            boolean responsePath = path.matches(
                    "\\$response\\.(id|instanceId|caseInstanceId|processInstanceId)");
            if (!responsePath && !path.matches(
                    "\\$?(temp|currentUser|route)(\\.[A-Za-z_][A-Za-z0-9_]*)*"
                            + "|[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        "Invalid binding expression {{" + path + "}}"));
            }
        }
    }


    private void validateBlockOptions(JsonNode component, String type,
                                      List<ValidationProblem> problems) {
        if (PageComponentTypes.CHART.equals(type)) {
            String chartType = text(component, PageFields.CHART_TYPE);
            if (chartType != null && !Set.of("bar", "line", "pie").contains(chartType)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_BLOCK_OPTION,
                        "chartType must be one of bar, line, pie"));
            }
        }
        if (PageComponentTypes.KPI.equals(type)) {
            String aggregate = text(component, PageFields.AGGREGATE);
            if (aggregate != null && !Set.of("count", "sum", "avg").contains(aggregate)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_BLOCK_OPTION,
                        "aggregate must be one of count, sum, avg"));
            }
            if (aggregate != null && !"count".equals(aggregate)
                    && isBlank(text(component, PageFields.VALUE_FIELD))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_BLOCK_OPTION,
                        "KPI sum/avg requires valueField"));
            }
        }
    }

    /**
     * {@code exportCsv} boolean; {@code pollingSeconds} 0 (off) or at
     * least 5s — the same floor the form component contract enforces
     * (matrix adv-12), so a page-level datatable cannot hammer either.
     */
    private void validatePageOptions(JsonNode node, List<ValidationProblem> problems) {
        JsonNode exportCsv = node.get(PageFields.EXPORT_CSV);
        if (exportCsv != null && !exportCsv.isNull() && !exportCsv.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_PAGE_OPTION,
                    "exportCsv must be a boolean"));
        }
        JsonNode pollingSeconds = node.get(PageFields.POLLING_SECONDS);
        if (pollingSeconds != null && !pollingSeconds.isNull()
                && (!pollingSeconds.isNumber()
                        || pollingSeconds.asDouble() < 0
                        || (pollingSeconds.asDouble() > 0
                                && pollingSeconds.asDouble() < 5))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_PAGE_OPTION,
                    "pollingSeconds must be 0 (off) or at least 5"));
        }
    }

    /** LocalizedText: a non-blank string or an object with a non-blank vi/en. */
    private boolean isLocalizedText(JsonNode value) {
        if (value == null || value.isNull()) {
            return false;
        }
        if (value.isString()) {
            return !value.asString().isBlank();
        }
        if (value.isObject()) {
            return !isBlank(text(value, "vi")) || !isBlank(text(value, "en"));
        }
        return false;
    }

    private void validateDatasource(JsonNode datasource, List<ValidationProblem> problems) {
        if (!datasource.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "datasource must be a JSON object"));
            return;
        }
        String type = text(datasource, PageFields.TYPE);
        if (isBlank(type)) {
            type = text(datasource, PageFields.KIND);
        }
        if (isBlank(type) || !DatasourceTypes.PAGE_VALUES.contains(type)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "datasource type must be one of masterData, serviceRegistry, "
                            + "slaDefinitions, static, dataObject, query, tasks, cases, "
                            + "processes, queryModel, dictionary, record"));
            return;
        }
        switch (type) {
            case DatasourceTypes.MASTER_DATA -> {
                if (isBlank(text(datasource, PageFields.COLLECTION_KEY))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "masterData datasource requires collectionKey"));
                }
            }
            case DatasourceTypes.SERVICE_REGISTRY -> {
                if (isBlank(text(datasource, PageFields.SERVICE_KEY))
                        || isBlank(text(datasource, PageFields.OPERATION_KEY))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "serviceRegistry datasource requires serviceKey and operationKey"));
                }
                JsonNode parameters = datasource.get(PageFields.PARAMETERS);
                if (parameters != null && !parameters.isNull() && !parameters.isObject()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "serviceRegistry parameters must be a JSON object"));
                }
            }
            case DatasourceTypes.STATIC -> {
                JsonNode options = datasource.get(PageFields.OPTIONS);
                if (options == null || !options.isArray() || options.isEmpty()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "static datasource requires a non-empty options array"));
                }
            }
            case DatasourceTypes.DICTIONARY -> {
                if (isBlank(text(datasource, "dictionaryKey"))
                        || isBlank(text(datasource, "typeName"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "dictionary datasource requires dictionaryKey and typeName"));
                }
            }
            case DatasourceTypes.RECORD -> {
                if (isBlank(text(datasource, "typeKey"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "record datasource requires a typeKey"));
                }
            }
            case DatasourceTypes.REGISTRY -> {
                if (isBlank(text(datasource, "sourceId"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "registry datasource requires a sourceId"));
                }
            }
            case DatasourceTypes.DATA_OBJECT -> {
                if (isBlank(text(datasource, PageFields.DEFINITION_KEY))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "dataObject datasource requires definitionKey"));
                }
            }
            case DatasourceTypes.QUERY -> {
                JsonNode query = datasource.get(PageFields.QUERY);
                if (query == null || !query.isObject()
                        || isBlank(text(query, "source"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "query datasource requires query.source"));
                }
            }
            case DatasourceTypes.QUERY_MODEL -> {
                if (isBlank(text(datasource, "queryKey"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "queryModel datasource requires queryKey"));
                }
            }
            default -> {
                // slaDefinitions/tasks/cases/processes need no extra fields
            }
        }
    }

    /**
     * Columns: each entry needs a {@code field} (backend shape) or
     * {@code name} (frontend PageColumn shape); optional {@code cellType}
     * badge|link, and a link column needs a non-blank {@code linkTemplate}
     * string (e.g. {@code /cases/{id}}). A linkTemplate without
     * cellType:"link" must still be a string when present.
     */
    private void validateColumns(JsonNode columns, List<ValidationProblem> problems) {
        if (columns == null || columns.isNull()) {
            return;
        }
        if (!columns.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "columns must be an array of {field, label}"));
            return;
        }
        if (columns.size() > 500) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "columns must contain at most 500 columns"));
        }
        java.util.Set<String> columnNames = new HashSet<>();
        for (JsonNode column : columns) {
            if (column == null || !column.isObject()
                    || (isBlank(text(column, PageFields.FIELD))
                            && isBlank(text(column, PageFields.NAME)))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Each column requires a field"));
                continue;
            }
            String columnName = text(column, PageFields.FIELD);
            if (isBlank(columnName)) {
                columnName = text(column, PageFields.NAME);
            }
            if (!columnNames.add(columnName)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Duplicate column field: " + columnName));
            }
            JsonNode cellType = column.get(PageFields.CELL_TYPE);
            String cellTypeValue = cellType != null && cellType.isString()
                    ? cellType.asString() : null;
            Set<String> cellTypes = Set.of("text", "badge", "link", "userId",
                    "localDate", "number", "currency", "boolean", "custom");
            if (cellType != null && !cellType.isNull()
                    && !cellTypes.contains(cellTypeValue)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Column cellType must be one of " + cellTypes));
            }
            JsonNode linkTemplate = column.get(PageFields.LINK_TEMPLATE);
            if ("link".equals(cellTypeValue) && isBlank(text(column, PageFields.LINK_TEMPLATE))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Link column requires a non-blank linkTemplate"));
            } else if (linkTemplate != null && !linkTemplate.isNull() && !linkTemplate.isString()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Column linkTemplate must be a string"));
            }
            String align = text(column, "align");
            if (align != null && !Set.of("left", "center", "right").contains(align)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Column align must be left, center or right"));
            }
            for (String sizeField : new String[] {"width", "minWidth", "maxWidth"}) {
                JsonNode size = column.get(sizeField);
                if (size != null && !size.isNull()
                        && (!size.isNumber() || size.asDouble() < 24
                                || size.asDouble() > 2000)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                            "Column " + sizeField + " must be 24..2000"));
                }
            }
            String template = text(column, "template");
            if ("custom".equals(cellTypeValue) && isBlank(template)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Custom cell requires a template"));
            }
            if (template != null && (template.contains("<")
                    || template.length() > 500)) {
                // Custom cells are plain-text templates, never raw HTML.
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Custom cell template must be plain text {{ $item.field }}"));
            }
            JsonNode badgeColors = column.get("badgeColors");
            if (badgeColors != null && !badgeColors.isNull()
                    && !badgeColors.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "badgeColors must be an object value -> color"));
            }
        }
    }

    /** Datatable depth options: group/selectable/expandable/rules. */
    private void validateDatatableOptions(JsonNode component,
                                          List<ValidationProblem> problems) {
        String groupBy = text(component, "groupBy");
        if (groupBy != null && !groupBy.matches("[A-Za-z_][A-Za-z0-9_.]*")) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "groupBy must be a field name"));
        }
        String selectable = text(component, "selectable");
        if (selectable != null
                && !Set.of("none", "single", "multiple").contains(selectable)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "selectable must be none, single or multiple"));
        }
        JsonNode pageSize = component.get("pageSize");
        if (pageSize != null && !pageSize.isNull()
                && (!pageSize.isIntegralNumber() || pageSize.asInt() < 1
                        || pageSize.asInt() > 200)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "pageSize must be 1..200"));
        }
        String rowClickScope = text(component, "rowClickScopeType");
        if (rowClickScope != null
                && !Set.of("case", "process", "task").contains(rowClickScope)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "rowClickScopeType must be case, process or task"));
        }
        String rowClickId = text(component, "rowClickIdField");
        if (rowClickId != null
                && !rowClickId.matches("[A-Za-z_][A-Za-z0-9_.]*")) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "rowClickIdField must be a field name"));
        }
        JsonNode rules = component.get("conditionalRules");
        if (rules != null && !rules.isNull()) {
            if (!rules.isArray() || rules.size() > 50) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "conditionalRules must be an array of at most 50"));
            } else {
                Set<String> operators = Set.of("eq", "neq", "contains",
                        "gt", "lt", "empty", "notEmpty");
                for (JsonNode rule : rules) {
                    String field = rule == null ? null : text(rule, "field");
                    String operator = rule == null ? null : text(rule, "operator");
                    if (field == null
                            || !field.matches("[A-Za-z_][A-Za-z0-9_.]*")
                            || operator == null || !operators.contains(operator)) {
                        problems.add(ValidationProblem.of(
                                ProblemIds.INVALID_COLUMNS,
                                "Conditional rule requires field + valid operator"));
                    }
                    for (String styleField : new String[] {
                            "color", "background", "badgeColor"}) {
                        String style = rule == null ? null : text(rule, styleField);
                        if (style != null && !style.matches(
                                "[A-Za-z0-9#(),. %]{1,40}")) {
                            problems.add(ValidationProblem.of(
                                    ProblemIds.INVALID_COLUMNS,
                                    "Conditional rule style is invalid"));
                        }
                    }
                }
            }
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
