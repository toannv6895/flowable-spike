package com.example.spike.page.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.form.domain.DatasourceTypes;
import com.example.spike.page.domain.PageComponentTypes;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.domain.ProblemIds;
import com.example.spike.page.domain.ValidationProblem;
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

    public List<ValidationProblem> validate(JsonNode content) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (content == null || !content.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DEFINITION,
                    "Page definition content must be a JSON object"));
            return problems;
        }
        if (isBlank(text(content, PageFields.KEY))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_KEY,
                    "Page definition key is required and must be a non-blank string"));
        }
        if (!isLocalizedText(content.get(PageFields.NAME))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_NAME,
                    "Page definition name is required and must be a non-blank string "
                            + "or a LocalizedText object {vi, en}"));
        }
        JsonNode components = content.get(PageFields.COMPONENTS);
        if (components == null || !components.isArray() || components.isEmpty()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                    "components is required and must be a non-empty array"));
        } else {
            validateComponents(components, problems);
        }
        // PageSchema-level options/columns (the flat frontend shape) are
        // validated wherever they appear, top level or on a datatable.
        validatePageOptions(content, problems);
        validateColumns(content.get(PageFields.COLUMNS), problems);
        return problems;
    }

    private void validateComponents(JsonNode components, List<ValidationProblem> problems) {
        Set<String> componentIds = new HashSet<>();
        for (JsonNode component : components) {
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
            JsonNode datasource = component.get(PageFields.DATASOURCE);
            if (PageComponentTypes.DATATABLE.equals(type)
                    && (datasource == null || datasource.isNull())) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_DATASOURCE,
                        "Datatable component " + id + " requires a datasource"));
            } else if (datasource != null && !datasource.isNull()) {
                validateDatasource(datasource, problems);
            }
            validateColumns(component.get(PageFields.COLUMNS), problems);
            validatePageOptions(component, problems);
        }
    }

    /** {@code exportCsv} boolean, {@code pollingSeconds} a number >= 0 (0 = off). */
    private void validatePageOptions(JsonNode node, List<ValidationProblem> problems) {
        JsonNode exportCsv = node.get(PageFields.EXPORT_CSV);
        if (exportCsv != null && !exportCsv.isNull() && !exportCsv.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_PAGE_OPTION,
                    "exportCsv must be a boolean"));
        }
        JsonNode pollingSeconds = node.get(PageFields.POLLING_SECONDS);
        if (pollingSeconds != null && !pollingSeconds.isNull()
                && (!pollingSeconds.isNumber() || pollingSeconds.asDouble() < 0)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_PAGE_OPTION,
                    "pollingSeconds must be a number >= 0"));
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
                    "datasource type must be one of masterData, serviceRegistry, slaDefinitions, static"));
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
                if (options == null || !options.isArray()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "static datasource requires an options array"));
                }
            }
            default -> {
                // slaDefinitions needs no extra fields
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
        for (JsonNode column : columns) {
            if (column == null || !column.isObject()
                    || (isBlank(text(column, PageFields.FIELD))
                            && isBlank(text(column, PageFields.NAME)))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Each column requires a field"));
                continue;
            }
            JsonNode cellType = column.get(PageFields.CELL_TYPE);
            String cellTypeValue = cellType != null && cellType.isString()
                    ? cellType.asString() : null;
            if (cellType != null && !cellType.isNull()
                    && !"badge".equals(cellTypeValue) && !"link".equals(cellTypeValue)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Column cellType must be one of badge, link"));
            }
            JsonNode linkTemplate = column.get(PageFields.LINK_TEMPLATE);
            if ("link".equals(cellTypeValue) && isBlank(text(column, PageFields.LINK_TEMPLATE))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Link column requires a non-blank linkTemplate"));
            } else if (linkTemplate != null && !linkTemplate.isNull() && !linkTemplate.isString()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Column linkTemplate must be a string"));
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
