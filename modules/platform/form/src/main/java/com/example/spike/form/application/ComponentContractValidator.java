package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ValidationActionTypes;
import tools.jackson.databind.JsonNode;

/**
 * Deploy-time validation of the validation / event-action contract fields a
 * component may carry, shared verbatim by the Form and Page definition
 * validators (Page components are the unified Form schema): {@code
 * validations[]}, {@code defaultValue} ({{expr}} templates), {@code
 * computed}, {@code confirm}, {@code permissionGroups}, {@code
 * responseMapping}, {@code actions[]}, {@code onChange[]},
 * {@code onBlur[]}/{@code onFocus[]}/{@code onClick[]},
 * {@code valueSource}, {@code recordBinding} (including its rich
 * presentation fields), record {@code events} and {@code excelMode}.
 * Absent fields
 * are always fine, so definitions deployed before this contract keep
 * validating. Problems are returned as (problemId, description) pairs the
 * caller maps onto its own ValidationProblem type.
 *
 * <p>The {@code custom} rule condition is checked through the supplied
 * condition checker (the form condition-tree validator) when it is an
 * object, or as a safe expression when it is a string.
 */
public class ComponentContractValidator {

    /** One contract problem; problemId values come from form ProblemIds. */
    public record ContractProblem(String problemId, String description) {
    }

    private final SafeExpressionEvaluator expressions;
    private final Function<JsonNode, List<ContractProblem>> conditionChecker;

    public ComponentContractValidator(SafeExpressionEvaluator expressions,
                                      Function<JsonNode, List<ContractProblem>> conditionChecker) {
        this.expressions = expressions;
        this.conditionChecker = conditionChecker;
    }

    /** Minimum polling interval in seconds (0 = polling off). */
    static final int MIN_POLLING_SECONDS = 5;

    /** Validates every contract field present on one component. */
    public List<ContractProblem> validateComponent(JsonNode component) {
        List<ContractProblem> problems = new ArrayList<>();
        validateValidationRules(component, problems);
        validateComputedAndDefault(component, problems);
        validatePollingAndScope(component, problems);
        validateConfirm(component, problems);
        validatePermissionGroups(component, problems);
        validateResponseMapping(component.get(FormFields.RESPONSE_MAPPING),
                "Component responseMapping", problems);
        validateActionList(component, FormFields.ACTIONS, false, problems);
        validateActionList(component, FormFields.ON_CHANGE, true, problems);
        validateActionList(component, ON_BLUR, true, problems);
        validateActionList(component, ON_FOCUS, true, problems);
        validateActionList(component, ON_CLICK, true, problems);
        validateValueSource(component, problems);
        validateRecordBinding(component, problems);
        validateRecordEvents(component, problems);
        validateExcelMode(component, problems);
        validateKanbanCalendar(component, problems);
        return problems;
    }

    /**
     * Validates one FormAction (also used for the legacy singular {@code
     * action} field, which now accepts the expanded kind set).
     *
     * @param inOnChange reload actions are only meaningful (and only
     *        allowed) inside {@code onChange[]}
     */
    public List<ContractProblem> validateAction(JsonNode action, boolean inOnChange,
                                                String label) {
        List<ContractProblem> problems = new ArrayList<>();
        if (action == null || !action.isObject()) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    label + " must be an object {kind, ...}"));
            return problems;
        }
        String kind = text(action, FormFields.KIND);
        if (isBlank(kind) || !ValidationActionTypes.ACTION_KINDS.contains(kind)) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    label + " kind must be one of script, service, event, assign, "
                            + "createInstance, navigation, reload, openForm, "
                            + "exportReport, action, "
                            + "work-action"));
            return problems;
        }
        switch (kind) {
            case ValidationActionTypes.ACTION_SCRIPT -> validateScriptAction(action, label, problems);
            case ValidationActionTypes.ACTION_ASSIGN -> {
                String target = text(action, FormFields.TARGET_VARIABLE);
                if (!SafeExpressionEvaluator.isValidTarget(target)) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " assign requires targetVariable "
                                    + "(a variable or $temp.<variable>)"));
                }
                validateExpressionField(action, FormFields.EXPRESSION, label, true, problems);
            }
            case ValidationActionTypes.ACTION_SERVICE -> {
                if (isBlank(text(action, FormFields.SERVICE_KEY))
                        || isBlank(text(action, FormFields.OPERATION_KEY))) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " service requires serviceKey and operationKey"));
                }
            }
            case ValidationActionTypes.ACTION_EVENT -> {
                if (isBlank(text(action, FormFields.CHANNEL_KEY))) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " event requires channelKey"));
                }
            }
            case ValidationActionTypes.ACTION_CREATE_INSTANCE -> {
                if (isBlank(text(action, FormFields.DEFINITION_KEY))) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " createInstance requires definitionKey"));
                }
                JsonNode instanceKind = action.get(FormFields.INSTANCE_KIND);
                if (instanceKind != null && !instanceKind.isNull()
                        && (!instanceKind.isString() || !ComponentTypes.INSTANCE_KINDS
                                .contains(instanceKind.asString()))) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " createInstance instanceKind must be one of process, case"));
                }
                validateNavigationUrl(action, label, false, problems);
            }
            case ValidationActionTypes.ACTION_ACTION,
                    ValidationActionTypes.ACTION_WORK_ACTION -> {
                if (actionKeyOf(action) == null) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " action requires actionKey (or "
                                    + "actiondefinitionkey:{key})"));
                }
            }
            case ValidationActionTypes.ACTION_NAVIGATION ->
                    validateNavigationUrl(action, label, true, problems);
            case ValidationActionTypes.ACTION_RELOAD -> {
                if (!inOnChange) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " reload is only allowed inside onChange"));
                }
                if (isBlank(text(action, FormFields.TARGET_COMPONENT_ID))) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " reload requires targetComponentId"));
                }
            }
            case ValidationActionTypes.ACTION_OPEN_FORM -> {
                if (isBlank(text(action, "formKey"))) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " openForm requires formKey"));
                }
                String presentation = text(action, "presentation");
                if (presentation != null && !presentation.isBlank()
                        && !"modal".equals(presentation)
                        && !"drawer".equals(presentation)) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " openForm presentation must be modal or drawer"));
                }
            }
            case ValidationActionTypes.ACTION_EXPORT_REPORT -> {
                if (isBlank(text(action, "reportKey"))) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " exportReport requires reportKey"));
                }
                String format = text(action, "exportFormat");
                if (format != null && !format.isBlank()
                        && !java.util.Set.of("PDF", "XLSX", "DOCX", "HTML", "CSV")
                                .contains(format)) {
                    problems.add(problem(ProblemIds.INVALID_ACTION,
                            label + " exportReport exportFormat must be PDF, XLSX, DOCX, HTML or CSV"));
                }
            }
            default -> {
                // unreachable: kind checked above
            }
        }
        // Optional shared fields are shape-checked wherever they appear.
        if (!ValidationActionTypes.ACTION_ASSIGN.equals(kind)
                && !ValidationActionTypes.ACTION_SCRIPT.equals(kind)) {
            validateExpressionField(action, FormFields.EXPRESSION, label, false, problems);
        }
        for (String field : List.of("actionKey",
                FormFields.TARGET_VARIABLE,
                FormFields.TARGET_COMPONENT_ID, FormFields.DEFINITION_KEY,
                FormFields.SERVICE_KEY, FormFields.OPERATION_KEY,
                FormFields.CHANNEL_KEY, FormFields.EVENT_KEY,
                "formKey", "reportKey")) {
            JsonNode value = action.get(field);
            if (value != null && !value.isNull()
                    && (!value.isString() || value.asString().isBlank())) {
                problems.add(problem(ProblemIds.INVALID_ACTION,
                        label + " " + field + " must be a non-blank string"));
            }
        }
        JsonNode parameters = action.get(FormFields.PARAMETERS);
        if (parameters != null && !parameters.isNull() && !parameters.isObject()) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    label + " parameters must be an object"));
        }
        validateResponseMapping(action.get(FormFields.RESPONSE_MAPPING),
                label + " responseMapping", problems);
        return problems;
    }

    /** Script action: assignment list in {@code script} (or {@code expression}). */
    private void validateScriptAction(JsonNode action, String label,
                                      List<ContractProblem> problems) {
        String script = text(action, FormFields.SCRIPT);
        if (isBlank(script)) {
            script = text(action, FormFields.EXPRESSION);
        }
        if (isBlank(script)) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    label + " script requires a non-blank script"));
            return;
        }
        String error = expressions.assignmentsValidationError(script);
        if (error != null) {
            problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                    label + " script must be safe assignments "
                            + "(target = expression, separated by ';'): " + error));
        }
    }


    /**
     * Action model key of an action/work-action FormAction or
     * work-action component: {@code actionKey}, observed
     * {@code actiondefinitionkey:{id,key}}, or {@code definitionKey}.
     */
    public static String actionKeyOf(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode direct = node.get("actionKey");
        if (direct != null && direct.isString()
                && !direct.asText().isBlank()) {
            return direct.asText().trim();
        }
        JsonNode reference = node.get("actiondefinitionkey");
        if (reference != null && reference.isObject()) {
            JsonNode key = reference.get("key");
            if (key != null && key.isString()
                    && !key.asText().isBlank()) {
                return key.asText().trim();
            }
        }
        if (reference != null && reference.isString()
                && !reference.asText().isBlank()) {
            return reference.asText().trim();
        }
        JsonNode definitionKey = node.get(FormFields.DEFINITION_KEY);
        return definitionKey != null && definitionKey.isString()
                && !definitionKey.asText().isBlank()
                ? definitionKey.asText().trim() : null;
    }

    private void validateActionList(JsonNode component, String field, boolean inOnChange,
                                    List<ContractProblem> problems) {
        JsonNode actions = component.get(field);
        if (actions == null || actions.isNull()) {
            return;
        }
        if (!actions.isArray()) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    "Component " + field + " must be an array of actions"));
            return;
        }
        if (actions.size() > ValidationActionTypes.MAX_ACTIONS) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    "Component " + field + " must contain at most "
                            + ValidationActionTypes.MAX_ACTIONS + " actions"));
        }
        for (int i = 0; i < actions.size(); i++) {
            problems.addAll(validateAction(actions.get(i), inOnChange,
                    field + "[" + i + "]"));
        }
    }

    // --- valueSource / recordBinding (field-first define) ------------------

    private static final java.util.Set<String> VALUE_SOURCE_KINDS =
            java.util.Set.of("static", "variable", "record", "recordField",
                    "expression", "system", "custom");
    /** Nguồn hệ thống khai ngay trên field (không trang nguồn riêng). */
    private static final java.util.Set<String> SYSTEM_SOURCES =
            java.util.Set.of("currentUser", "currentCase", "currentTask",
                    "orgUnit", "process", "document");
    /** Nguồn custom khai ngay trên field. */
    private static final java.util.Set<String> CUSTOM_SOURCE_TYPES =
            java.util.Set.of("recordType", "dataObject", "dataDictionary",
                    "masterData", "service");
    private static final java.util.Set<String> RECORD_BINDING_VIEWS =
            java.util.Set.of("list", "detail", "action", "excelExport",
                    "excelImport", "report", "print", "balances", "history",
                    "kanban", "timeline");
    private static final java.util.Set<String> RECORD_BINDING_ID_VIEWS =
            java.util.Set.of("detail", "action", "print", "balances",
                    "history", "timeline");
    private static final Pattern IDENTIFIER =
            Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");

    // Field names of the field-first contract (kept private so the
    // form api surface grows only by ComponentTypes.RECORD).
    private static final String ON_BLUR = "onBlur";
    private static final String ON_FOCUS = "onFocus";
    private static final String ON_CLICK = "onClick";
    private static final String VALUE_SOURCE = "valueSource";
    private static final String RECORD_BINDING = "recordBinding";
    private static final String VIEW = "view";
    private static final String TYPE_KEY = "typeKey";
    private static final String RECORD_ID_VARIABLE = "recordIdVariable";
    private static final String RECORD_ID = "recordId";
    private static final String ACTION_KEY = "actionKey";
    private static final String REPORT_KEY = "reportKey";
    private static final String PRINT_TEMPLATE_KEY = "printTemplateKey";

    /** Element mang recordBinding render mặt bản ghi thay nguồn cũ. */
    static boolean hasRecordBinding(JsonNode component) {
        JsonNode binding = component == null ? null
                : component.get(RECORD_BINDING);
        return binding != null && binding.isObject();
    }

    // Rich recordBinding / events / excelMode contract (define plan
    // §3.2/§4.2): unknown keys inside recordBinding/valueSource/events
    // are rejected so a typo cannot become dead configuration.
    private static final java.util.Set<String> VALUE_SOURCE_KEYS =
            java.util.Set.of("kind", "value", "variable", "expression",
                    "typeKey", "recordIdVariable", "recordId", "field",
                    "source", "sourceType", "sourceKey", "refreshOn");
    private static final java.util.Set<String> RECORD_BINDING_KEYS =
            java.util.Set.of("view", "typeKey", "recordIdVariable",
                    "recordId", "field", "columns", "searchFields",
                    "selectionVariable", "pageSize", "showTotal",
                    "selectable", "fields", "mode", "limit", "inputs",
                    "actionKey", "reportKey", "printTemplateKey",
                    "statusOrder", "statusLabels", "titleField",
                    "cardFields", "sumField", "sources", "filter");
    private static final java.util.Set<String> RECORD_EVENT_KEYS =
            java.util.Set.of("onRowSelect", "onActionDone",
                    "onRecordSaved");
    private static final java.util.Set<String> REFRESH_TRIGGERS =
            java.util.Set.of("rowSelect", "actionDone", "recordSaved");
    private static final java.util.Set<String> EXCEL_MODES =
            java.util.Set.of("export", "import", "both");
    private static final java.util.Set<String> SELECTABLE_MODES =
            java.util.Set.of("none", "single", "multiple");
    private static final java.util.Set<String> DETAIL_MODES =
            java.util.Set.of("view", "edit", "create");
    private static final java.util.Set<String> CELL_TYPES =
            java.util.Set.of("text", "badge", "link", "userId",
                    "localDate", "number", "currency", "boolean",
                    "custom");
    private static final String EVENTS = "events";
    private static final String EXCEL_MODE = "excelMode";
    private static final int MAX_PAGE_SIZE = 200;
    private static final int MAX_HISTORY_LIMIT = 500;
    private static final int MAX_BINDING_COLUMNS = 50;
    private static final int MAX_BINDING_FIELDS = 100;
    private static final int MAX_BINDING_INPUTS = 20;
    private static final int MAX_SEARCH_FIELDS = 20;

    private void rejectUnknownKeys(JsonNode node,
                                   java.util.Set<String> allowed,
                                   String label,
                                   List<ContractProblem> problems) {
        node.properties().forEach(entry -> {
            if (!allowed.contains(entry.getKey())) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " has unknown field "
                                + entry.getKey()));
            }
        });
    }

    /** refreshOn: móc làm mới giá trị từ bản ghi khi sự kiện nối xảy ra. */
    private void validateRefreshOn(JsonNode source,
                                   List<ContractProblem> problems) {
        JsonNode refreshOn = source.get("refreshOn");
        if (refreshOn == null || refreshOn.isNull()) {
            return;
        }
        if (!refreshOn.isArray()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component valueSource refreshOn must be an array"));
            return;
        }
        for (JsonNode trigger : refreshOn) {
            if (!trigger.isString()
                    || !REFRESH_TRIGGERS.contains(trigger.asString())) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component valueSource refreshOn must contain "
                                + "only rowSelect, actionDone, "
                                + "recordSaved"));
                return;
            }
        }
    }

    /**
     * Nguồn cập nhật giá trị của field: static (đồng bộ defaultValue),
     * variable/expression (đồng bộ computed), record/recordField nạp
     * qua API bản ghi lúc runtime. Chỉ kiểm hình dạng + biểu thức an
     * toàn; quyền đọc bản ghi do API bản ghi ép lúc chạy.
     */
    private void validateValueSource(JsonNode component,
                                     List<ContractProblem> problems) {
        JsonNode source = component.get(VALUE_SOURCE);
        if (source == null || source.isNull()) {
            return;
        }
        if (!source.isObject()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component valueSource must be an object {kind, ...}"));
            return;
        }
        rejectUnknownKeys(source, VALUE_SOURCE_KEYS, "valueSource",
                problems);
        validateRefreshOn(source, problems);
        String kind = text(source, FormFields.KIND);
        if (isBlank(kind) || !VALUE_SOURCE_KINDS.contains(kind)) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component valueSource kind must be one of static, "
                            + "variable, record, recordField, expression, "
                            + "system, custom"));
            return;
        }
        switch (kind) {
            case "variable" -> {
                String variable = text(source, FormFields.VARIABLE);
                if (isBlank(variable)
                        || !IDENTIFIER.matcher(variable.trim()).matches()) {
                    problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component valueSource variable requires a "
                                    + "variable name"));
                }
            }
            case "expression" -> validateExpressionField(
                    source, FormFields.EXPRESSION, "valueSource", true,
                    problems);
            case "record", "recordField" -> {
                if (isBlank(text(source, TYPE_KEY))) {
                    problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component valueSource " + kind
                                    + " requires typeKey"));
                }
                validateRecordIdSource(source, "valueSource", problems);
                if ("recordField".equals(kind)) {
                    String field = text(source, FormFields.FIELD);
                    if (isBlank(field)
                            || !IDENTIFIER.matcher(field.trim()).matches()) {
                        problems.add(problem(
                                ProblemIds.INVALID_COMPONENT_PROPS,
                                "Component valueSource recordField "
                                        + "requires a field name"));
                    }
                }
            }
            case "system" -> {
                String systemSource = text(source, "source");
                if (isBlank(systemSource)
                        || !SYSTEM_SOURCES.contains(systemSource)) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component valueSource system requires a "
                                    + "known system source"));
                }
                String field = text(source, FormFields.FIELD);
                if (!isBlank(field)
                        && !IDENTIFIER.matcher(field.trim()).matches()) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component valueSource system field must "
                                    + "be a field name"));
                }
            }
            case "custom" -> {
                String sourceType = text(source, "sourceType");
                if (isBlank(sourceType)
                        || !CUSTOM_SOURCE_TYPES.contains(sourceType)) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component valueSource custom requires a "
                                    + "known source type"));
                }
                if (isBlank(text(source, "sourceKey"))) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component valueSource custom requires "
                                    + "sourceKey"));
                }
            }
            default -> {
                // static carries its value in defaultValue (validated there)
            }
        }
    }

    /**
     * Binding bản ghi trên element bảng/chi tiết/nút/link/record: chỉ
     * tham chiếu model Design (loại bản ghi/hành động/báo cáo/mẫu in),
     * không sao chép định nghĩa. Element {@code record} bắt buộc có
     * binding; element khác có binding thì kiểm cùng contract.
     */
    private void validateRecordBinding(JsonNode component,
                                       List<ContractProblem> problems) {
        JsonNode binding = component.get(RECORD_BINDING);
        boolean recordElement = ComponentTypes.RECORD.equals(
                text(component, FormFields.TYPE));
        if (binding == null || binding.isNull()) {
            if (recordElement) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Record component requires a recordBinding"));
            }
            return;
        }
        if (!binding.isObject()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding must be an object {view, ...}"));
            return;
        }
        rejectUnknownKeys(binding, RECORD_BINDING_KEYS, "recordBinding",
                problems);
        validateRichBinding(binding, problems);
        String view = text(binding, VIEW);
        if (isBlank(view) || !RECORD_BINDING_VIEWS.contains(view)) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding view must be one of list, "
                            + "detail, action, excelExport, excelImport, "
                            + "report, print, balances, history, "
                            + "kanban, timeline"));
            return;
        }
        if ("report".equals(view)) {
            if (isBlank(text(binding, REPORT_KEY))) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component recordBinding report requires reportKey"));
            }
        } else if (isBlank(text(binding, TYPE_KEY))) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding " + view + " requires typeKey"));
        }
        if (RECORD_BINDING_ID_VIEWS.contains(view)) {
            validateRecordIdSource(binding, "recordBinding", problems);
        }
        if ("timeline".equals(view)) {
            JsonNode filter = binding.get("filter");
        if (filter != null && !filter.isNull()) {
            if (!filter.isObject()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component recordBinding filter must be an "
                                + "object {field, valueVariable}"));
            } else {
                rejectUnknownKeys(filter,
                        java.util.Set.of("field", "valueVariable",
                                "value"),
                        "recordBinding filter", problems);
                if (isBlank(text(filter, "field"))
                        || (isBlank(text(filter, "valueVariable"))
                                && !filter.hasNonNull("value"))) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component recordBinding filter requires "
                                    + "field and valueVariable/value"));
                }
            }
        }
        JsonNode sources = binding.get("sources");
            if (sources == null || !sources.isArray()
                    || sources.isEmpty()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component recordBinding timeline requires "
                                + "sources [{typeKey, referenceField}]"));
            }
        }
        for (String field : List.of(ACTION_KEY,
                REPORT_KEY, PRINT_TEMPLATE_KEY)) {
            JsonNode value = binding.get(field);
            if (value != null && !value.isNull()
                    && (!value.isString() || value.asString().isBlank())) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component recordBinding " + field
                                + " must be a non-blank string"));
            }
        }
    }

    /**
     * Field giàu trình bày trong recordBinding (cột/tìm kiếm/chọn
     * dòng/trường chi tiết/limit/inputs/field số dư): chỉ kiểm hình
     * dạng + trần; tham chiếu trường thật do bước publish kiểm với
     * định nghĩa loại bản ghi, quyền trường do cổng dữ liệu ép lúc
     * chạy (cột trường ẩn không bao giờ hiện dữ liệu).
     */
    private void validateRichBinding(JsonNode binding,
                                     List<ContractProblem> problems) {
        validateIdentifierField(binding, "selectionVariable", problems);
        validateIdentifierField(binding, "field", problems);
        validateEnumField(binding, "selectable", SELECTABLE_MODES,
                problems);
        validateEnumField(binding, "mode", DETAIL_MODES, problems);
        JsonNode showTotal = binding.get("showTotal");
        if (showTotal != null && !showTotal.isNull()
                && !showTotal.isBoolean()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding showTotal must be a "
                            + "boolean"));
        }
        validateBoundedInt(binding, "pageSize", MAX_PAGE_SIZE, problems);
        validateBoundedInt(binding, "limit", MAX_HISTORY_LIMIT,
                problems);
        validateIdentifierArray(binding, "searchFields",
                MAX_SEARCH_FIELDS, problems);
        validateNamedArray(binding, "columns", MAX_BINDING_COLUMNS,
                true, problems);
        validateNamedArray(binding, "fields", MAX_BINDING_FIELDS,
                false, problems);
        validateBindingInputs(binding, problems);
        validateIdentifierField(binding, "titleField", problems);
        validateIdentifierField(binding, "sumField", problems);
        validateIdentifierArray(binding, "cardFields",
                MAX_SEARCH_FIELDS, problems);
        validateIdentifierArray(binding, "statusOrder",
                MAX_SEARCH_FIELDS, problems);
        validateStatusLabels(binding, problems);
        validateTimelineSources(binding, problems);
    }

    /** Nhãn cột kanban: object trạng thái -> LocalizedText. */
    private void validateStatusLabels(JsonNode binding,
                                      List<ContractProblem> problems) {
        JsonNode labels = binding.get("statusLabels");
        if (labels == null || labels.isNull()) {
            return;
        }
        if (!labels.isObject() || labels.size() > MAX_SEARCH_FIELDS) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding statusLabels must be an "
                            + "object of at most " + MAX_SEARCH_FIELDS
                            + " status labels"));
            return;
        }
        labels.properties().forEach(entry -> {
            if (!isLocalizedTextShape(entry.getValue())) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component recordBinding statusLabels."
                                + entry.getKey()
                                + " must be a string or a LocalizedText "
                                + "object {vi, en}"));
            }
        });
    }

    /** Nguồn timeline: mỗi nguồn cần typeKey + referenceField trỏ
     *  tới bản ghi neo; titleField/dateField là tên trường. */
    private void validateTimelineSources(JsonNode binding,
                                         List<ContractProblem> problems) {
        JsonNode sources = binding.get("sources");
        if (sources == null || sources.isNull()) {
            return;
        }
        if (!sources.isArray() || sources.size() > MAX_SEARCH_FIELDS) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding sources must be an array "
                            + "of at most " + MAX_SEARCH_FIELDS
                            + " timeline sources"));
            return;
        }
        java.util.Set<String> sourceKeys = java.util.Set.of("typeKey",
                "referenceField", "titleField", "dateField", "label");
        for (int i = 0; i < sources.size(); i++) {
            JsonNode source = sources.get(i);
            String label = "recordBinding sources[" + i + "]";
            if (!source.isObject()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " must be an object "
                                + "{typeKey, referenceField, ...}"));
                continue;
            }
            rejectUnknownKeys(source, sourceKeys, label, problems);
            if (isBlank(text(source, TYPE_KEY))) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " requires typeKey"));
            }
            for (String field : List.of("referenceField", "titleField",
                    "dateField")) {
                JsonNode value = source.get(field);
                boolean required = "referenceField".equals(field);
                if (value == null || value.isNull()) {
                    if (required) {
                        problems.add(problem(
                                ProblemIds.INVALID_COMPONENT_PROPS,
                                "Component " + label + " requires "
                                        + field));
                    }
                } else if (!value.isString() || !IDENTIFIER.matcher(
                        value.asString().trim()).matches()) {
                    problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component " + label + " " + field
                                    + " must be a field name"));
                }
            }
            JsonNode sourceLabel = source.get("label");
            if (sourceLabel != null && !sourceLabel.isNull()
                    && !isLocalizedTextShape(sourceLabel)) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " label must be a string "
                                + "or a LocalizedText object {vi, en}"));
            }
        }
    }

    private void validateIdentifierField(JsonNode binding, String field,
                                         List<ContractProblem> problems) {
        JsonNode value = binding.get(field);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isString()
                || !IDENTIFIER.matcher(value.asString().trim()).matches()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding " + field
                            + " must be a variable/field name"));
        }
    }

    private void validateEnumField(JsonNode binding, String field,
                                   java.util.Set<String> allowed,
                                   List<ContractProblem> problems) {
        JsonNode value = binding.get(field);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isString() || !allowed.contains(value.asString())) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding " + field + " must be one "
                            + "of " + String.join(", ", allowed)));
        }
    }

    private void validateBoundedInt(JsonNode binding, String field,
                                    int max,
                                    List<ContractProblem> problems) {
        JsonNode value = binding.get(field);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isIntegralNumber() || value.asInt() < 1
                || value.asInt() > max) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding " + field
                            + " must be an integer between 1 and " + max));
        }
    }

    private void validateIdentifierArray(JsonNode binding, String field,
                                         int max,
                                         List<ContractProblem> problems) {
        JsonNode value = binding.get(field);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isArray() || value.size() > max) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding " + field
                            + " must be an array of at most " + max
                            + " field names"));
            return;
        }
        for (JsonNode item : value) {
            if (!item.isString()
                    || !IDENTIFIER.matcher(item.asString().trim())
                            .matches()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component recordBinding " + field
                                + " must contain only field names"));
                return;
            }
        }
    }

    /**
     * columns[] (PageColumn) / fields[] của chi tiết: mảng object có
     * name là tên trường; cột kiểm thêm cellType + cờ boolean, trường
     * chi tiết kiểm readOnly.
     */
    private void validateNamedArray(JsonNode binding, String field,
                                    int max, boolean columns,
                                    List<ContractProblem> problems) {
        JsonNode value = binding.get(field);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isArray() || value.size() > max) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding " + field
                            + " must be an array of at most " + max
                            + " entries"));
            return;
        }
        for (int i = 0; i < value.size(); i++) {
            JsonNode entry = value.get(i);
            String label = "recordBinding " + field + "[" + i + "]";
            if (!entry.isObject()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " must be an object "
                                + "{name, ...}"));
                continue;
            }
            String name = text(entry, "name");
            if (isBlank(name)
                    || !IDENTIFIER.matcher(name.trim()).matches()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " requires a field name"));
            }
            JsonNode entryLabel = entry.get("label");
            if (entryLabel != null && !entryLabel.isNull()
                    && !isLocalizedTextShape(entryLabel)) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " label must be a string "
                                + "or a LocalizedText object {vi, en}"));
            }
            if (columns) {
                JsonNode cellType = entry.get("cellType");
                if (cellType != null && !cellType.isNull()
                        && (!cellType.isString() || !CELL_TYPES.contains(
                                cellType.asString()))) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component " + label + " cellType is not a "
                                    + "known cell type"));
                }
                for (String flag : List.of("sortable", "filterable",
                        "hidden")) {
                    JsonNode flagValue = entry.get(flag);
                    if (flagValue != null && !flagValue.isNull()
                            && !flagValue.isBoolean()) {
                        problems.add(problem(
                                ProblemIds.INVALID_COMPONENT_PROPS,
                                "Component " + label + " " + flag
                                        + " must be a boolean"));
                    }
                }
            } else {
                JsonNode readOnly = entry.get("readOnly");
                if (readOnly != null && !readOnly.isNull()
                        && !readOnly.isBoolean()) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component " + label + " readOnly must be a "
                                    + "boolean"));
                }
            }
        }
    }

    /** inputs[] của nút hành động: tên + bắt buộc + regex/validation. */
    private void validateBindingInputs(JsonNode binding,
                                       List<ContractProblem> problems) {
        JsonNode inputs = binding.get("inputs");
        if (inputs == null || inputs.isNull()) {
            return;
        }
        if (!inputs.isArray() || inputs.size() > MAX_BINDING_INPUTS) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component recordBinding inputs must be an array of "
                            + "at most " + MAX_BINDING_INPUTS + " entries"));
            return;
        }
        for (int i = 0; i < inputs.size(); i++) {
            JsonNode input = inputs.get(i);
            String label = "recordBinding inputs[" + i + "]";
            if (!input.isObject()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " must be an object "
                                + "{name, ...}"));
                continue;
            }
            String name = text(input, "name");
            if (isBlank(name)
                    || !IDENTIFIER.matcher(name.trim()).matches()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " requires an input name"));
            }
            JsonNode required = input.get("required");
            if (required != null && !required.isNull()
                    && !required.isBoolean()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " required must be a "
                                + "boolean"));
            }
            JsonNode inputLabel = input.get("label");
            if (inputLabel != null && !inputLabel.isNull()
                    && !isLocalizedTextShape(inputLabel)) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + label + " label must be a string "
                                + "or a LocalizedText object {vi, en}"));
            }
            // validations của input dùng chung luật với field thật:
            // bọc tạm thành component để tái dùng bộ kiểm regex/min/max.
            JsonNode validations = input.get(FormFields.VALIDATIONS);
            if (validations != null && !validations.isNull()) {
                tools.jackson.databind.node.ObjectNode holder =
                        new tools.jackson.databind.ObjectMapper()
                                .createObjectNode();
                holder.set(FormFields.VALIDATIONS, validations);
                validateValidationRules(holder, problems);
            }
        }
    }

    /**
     * events nối element bản ghi: onRowSelect (bảng chọn dòng),
     * onActionDone (nút hành động xong), onRecordSaved (chi tiết lưu
     * xong). Mỗi móc là chuỗi FormAction như onChange nên reload
     * element đích được phép.
     */
    private void validateRecordEvents(JsonNode component,
                                      List<ContractProblem> problems) {
        JsonNode events = component.get(EVENTS);
        if (events == null || events.isNull()) {
            return;
        }
        if (!events.isObject()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component events must be an object "
                            + "{onRowSelect, onActionDone, onRecordSaved}"));
            return;
        }
        rejectUnknownKeys(events, RECORD_EVENT_KEYS, "events", problems);
        for (String hook : RECORD_EVENT_KEYS) {
            JsonNode actions = events.get(hook);
            if (actions == null || actions.isNull()) {
                continue;
            }
            if (!actions.isArray()
                    || actions.size() > ValidationActionTypes.MAX_ACTIONS) {
                problems.add(problem(ProblemIds.INVALID_ACTION,
                        "Component events." + hook
                                + " must be an array of at most "
                                + ValidationActionTypes.MAX_ACTIONS
                                + " actions"));
                continue;
            }
            for (int i = 0; i < actions.size(); i++) {
                problems.addAll(validateAction(actions.get(i), true,
                        "events." + hook + "[" + i + "]"));
            }
        }
    }

    /**
     * excelMode trực tiếp trên bảng (hoặc nút mang binding danh
     * sách): export/import/both, bắt buộc có recordBinding để biết
     * loại bản ghi xuất/nhập.
     */
    private void validateExcelMode(JsonNode component,
                                   List<ContractProblem> problems) {
        JsonNode mode = component.get(EXCEL_MODE);
        if (mode == null || mode.isNull()) {
            return;
        }
        if (!mode.isString() || !EXCEL_MODES.contains(mode.asString())) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component excelMode must be one of export, import, "
                            + "both"));
        }
        if (!hasRecordBinding(component)) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component excelMode requires a recordBinding"));
        }
    }

    /** recordId lấy từ biến form hoặc giá trị tĩnh/template {{variable}}. */
    private void validateRecordIdSource(JsonNode node, String label,
                                        List<ContractProblem> problems) {
        String variable = text(node, RECORD_ID_VARIABLE);
        String recordId = text(node, RECORD_ID);
        if (!isBlank(variable)
                && !IDENTIFIER.matcher(variable.trim()).matches()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component " + label
                            + " recordIdVariable must be a variable name"));
        }
        if (isBlank(variable) && isBlank(recordId)) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component " + label + " requires recordIdVariable "
                            + "or recordId"));
        }
    }

    // --- validations[] -------------------------------------------------------

    private void validateValidationRules(JsonNode component,
                                         List<ContractProblem> problems) {
        JsonNode rules = component.get(FormFields.VALIDATIONS);
        if (rules == null || rules.isNull()) {
            return;
        }
        if (!rules.isArray()) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    "Component validations must be an array of rules"));
            return;
        }
        if (rules.size() > ValidationActionTypes.MAX_VALIDATION_RULES) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    "Component validations must contain at most "
                            + ValidationActionTypes.MAX_VALIDATION_RULES + " rules"));
        }
        Double min = null;
        Double max = null;
        Double minLength = null;
        Double maxLength = null;
        for (int i = 0; i < rules.size(); i++) {
            JsonNode rule = rules.get(i);
            String label = "validations[" + i + "]";
            if (rule == null || !rule.isObject()) {
                problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                        label + " must be an object {type, ...}"));
                continue;
            }
            String type = text(rule, FormFields.TYPE);
            if (isBlank(type) || !ValidationActionTypes.RULE_TYPES.contains(type)) {
                problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                        label + " type must be one of pattern, min, max, minLength, "
                                + "maxLength, email, url, custom"));
                continue;
            }
            JsonNode message = rule.get(FormFields.MESSAGE);
            if (message != null && !message.isNull() && !isLocalizedTextShape(message)) {
                problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                        label + " message must be a string or a LocalizedText object {vi, en}"));
            }
            switch (type) {
                case ValidationActionTypes.RULE_PATTERN ->
                        validatePatternRule(rule, label, problems);
                case ValidationActionTypes.RULE_MIN, ValidationActionTypes.RULE_MAX -> {
                    Double value = ruleNumber(rule, label, problems);
                    if (ValidationActionTypes.RULE_MIN.equals(type)) {
                        min = value;
                    } else {
                        max = value;
                    }
                }
                case ValidationActionTypes.RULE_MIN_LENGTH,
                        ValidationActionTypes.RULE_MAX_LENGTH -> {
                    Double value = ruleLength(rule, label, problems);
                    if (ValidationActionTypes.RULE_MIN_LENGTH.equals(type)) {
                        minLength = value;
                    } else {
                        maxLength = value;
                    }
                }
                case ValidationActionTypes.RULE_CUSTOM ->
                        validateCustomRule(rule, label, problems);
                default -> {
                    // email / url carry no extra configuration
                }
            }
        }
        if (min != null && max != null && min > max) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    "Validation min must not exceed max"));
        }
        if (minLength != null && maxLength != null && minLength > maxLength) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    "Validation minLength must not exceed maxLength"));
        }
    }

    private void validatePatternRule(JsonNode rule, String label,
                                     List<ContractProblem> problems) {
        String pattern = text(rule, FormFields.PATTERN);
        if (isBlank(pattern)) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    label + " pattern requires a non-blank pattern string"));
            return;
        }
        String error = patternError(pattern);
        if (error != null) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    label + " " + error));
        }
    }

    /**
     * Regex safety for designer-supplied patterns: length cap, must compile,
     * and no nested quantifier (a quantified group whose body itself
     * contains a quantifier, e.g. {@code (a+)+} / {@code (.*)*}) - the
     * classic catastrophic-backtracking shape. Returns an error or null.
     * Shared with the submission validator's defensive re-check.
     */
    public static String patternError(String pattern) {
        if (pattern.length() > ValidationActionTypes.MAX_PATTERN_LENGTH) {
            return "pattern exceeds " + ValidationActionTypes.MAX_PATTERN_LENGTH
                    + " characters";
        }
        try {
            Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            return "pattern does not compile: " + e.getDescription();
        }
        if (hasNestedQuantifier(pattern)) {
            return "pattern contains a nested quantifier (e.g. (a+)+), "
                    + "which risks catastrophic backtracking";
        }
        return null;
    }

    /**
     * Scans for a group {@code (...)} immediately followed by a quantifier
     * (*, +, {n,m}) whose body contains an unescaped quantifier outside a
     * character class. Escapes and character classes are honoured; group
     * prefixes (?:, ?=, ?!, ?&lt;=, ?&lt;name&gt;) are skipped over.
     */
    static boolean hasNestedQuantifier(String pattern) {
        int length = pattern.length();
        for (int i = 0; i < length; i++) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '[') {
                i = skipCharacterClass(pattern, i);
                continue;
            }
            if (c != '(') {
                continue;
            }
            int close = matchingParen(pattern, i);
            if (close < 0) {
                return false; // unbalanced: compile check already reported it
            }
            if (close + 1 < length && isQuantifierStart(pattern, close + 1)
                    && bodyHasQuantifier(pattern, i + 1, close)) {
                return true;
            }
        }
        return false;
    }

    private static int skipCharacterClass(String pattern, int open) {
        int i = open + 1;
        if (i < pattern.length() && pattern.charAt(i) == '^') {
            i++;
        }
        if (i < pattern.length() && pattern.charAt(i) == ']') {
            i++; // literal ] as first class character
        }
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == ']') {
                return i;
            }
            i++;
        }
        return pattern.length() - 1;
    }

    private static int matchingParen(String pattern, int open) {
        int depth = 0;
        for (int i = open; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '[') {
                i = skipCharacterClass(pattern, i);
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** Quantifier at position i: *, +, or {digits(,digits?)?}. */
    private static boolean isQuantifierStart(String pattern, int i) {
        char c = pattern.charAt(i);
        if (c == '*' || c == '+') {
            return true;
        }
        if (c != '{') {
            return false;
        }
        int j = i + 1;
        boolean digits = false;
        while (j < pattern.length() && Character.isDigit(pattern.charAt(j))) {
            j++;
            digits = true;
        }
        if (!digits) {
            return false;
        }
        if (j < pattern.length() && pattern.charAt(j) == ',') {
            j++;
            while (j < pattern.length() && Character.isDigit(pattern.charAt(j))) {
                j++;
            }
        }
        return j < pattern.length() && pattern.charAt(j) == '}';
    }

    private static boolean bodyHasQuantifier(String pattern, int from, int to) {
        int i = from;
        // Skip a group prefix so its '?' is not read as a quantifier.
        if (i < to && pattern.charAt(i) == '?') {
            i++;
            while (i < to && ":!=<>".indexOf(pattern.charAt(i)) >= 0) {
                i++;
            }
            if (i < to && pattern.charAt(i - 1) == '<') {
                while (i < to && pattern.charAt(i) != '>') {
                    i++;
                }
                i++;
            }
            // Inline flags (?i) / (?i:...) : letters and '-' before ':' or ')'.
            while (i < to && (Character.isLetter(pattern.charAt(i))
                    || pattern.charAt(i) == '-')) {
                i++;
            }
            if (i < to && pattern.charAt(i) == ':') {
                i++;
            }
        }
        for (; i < to; i++) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '[') {
                i = Math.min(skipCharacterClass(pattern, i), to - 1);
                continue;
            }
            if (c == '*' || c == '+' || c == '?'
                    || (c == '{' && isQuantifierStart(pattern, i))) {
                return true;
            }
        }
        return false;
    }

    private Double ruleNumber(JsonNode rule, String label,
                              List<ContractProblem> problems) {
        JsonNode value = rule.get(FormFields.VALUE);
        if (value == null || !value.isNumber()
                || !Double.isFinite(value.asDouble())) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    label + " requires a numeric value"));
            return null;
        }
        return value.asDouble();
    }

    private Double ruleLength(JsonNode rule, String label,
                              List<ContractProblem> problems) {
        JsonNode value = rule.get(FormFields.VALUE);
        if (value == null || !value.isIntegralNumber() || value.asLong() < 0
                || value.asLong() > ValidationActionTypes.MAX_LENGTH_RULE_VALUE) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    label + " requires an integer value between 0 and "
                            + ValidationActionTypes.MAX_LENGTH_RULE_VALUE));
            return null;
        }
        return (double) value.asLong();
    }

    private void validateCustomRule(JsonNode rule, String label,
                                    List<ContractProblem> problems) {
        JsonNode condition = rule.get(FormFields.CONDITION);
        if (condition == null || condition.isNull()) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    label + " custom requires a condition"));
            return;
        }
        if (condition.isString()) {
            // String form: safe expression over the variables plus `value`.
            String error = expressions.validationError(condition.asString());
            if (error != null) {
                problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                        label + " custom condition expression is invalid: " + error));
            }
            return;
        }
        if (!condition.isObject()) {
            problems.add(problem(ProblemIds.INVALID_VALIDATION_RULE,
                    label + " custom condition must be a condition tree or "
                            + "a safe expression string"));
            return;
        }
        problems.addAll(conditionChecker.apply(condition));
    }

    // --- computed / defaultValue ----------------------------------------------

    /**
     * R96: khoa mang bieu thuc ngoai contract (defaultExpression,
     * calculatedExpression, computedExpression, guardExpression...)
     * truoc day bi bo qua khi luu nen SpEL doc nhu
     * {@code T(java.lang.Runtime)...} hay {@code ${7*7}} nam lai
     * trong dinh nghia du khong thuc thi. Moi khoa ket thuc bang
     * "Expression" (tru "expression" cua action/valueSource da
     * validate rieng) phai parse duoc bang safe grammar, dang
     * chuoi hoac object {source}; khong parse duoc la chan luu.
     */
    private void validateForeignExpressionKeys(JsonNode node,
                                               List<ContractProblem> problems) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                String key = entry.getKey();
                JsonNode value = entry.getValue();
                if (key.endsWith("Expression")
                        && !"expression".equals(key)
                        && value != null && !value.isNull()) {
                    String source = value.isString()
                            ? value.asString()
                            : value.isObject()
                                    && value.get("source") != null
                                    && value.get("source").isString()
                                            ? value.get("source")
                                                    .asString()
                                            : null;
                    if (source == null || source.isBlank()) {
                        problems.add(problem(
                                ProblemIds.INVALID_EXPRESSION,
                                "Component " + key
                                        + " must be a safe expression"
                                        + " string or {source}"));
                    } else {
                        String error = expressions
                                .validationError(source);
                        if (error != null) {
                            problems.add(problem(
                                    ProblemIds.INVALID_EXPRESSION,
                                    "Component " + key
                                            + " expression is invalid: "
                                            + error));
                        }
                    }
                }
                validateForeignExpressionKeys(value, problems);
            });
        } else if (node.isArray()) {
            node.forEach(child -> validateForeignExpressionKeys(
                    child, problems));
        }
    }

    private void validateComputedAndDefault(JsonNode component,
                                            List<ContractProblem> problems) {
        validateForeignExpressionKeys(component, problems);
        JsonNode computed = component.get(FormFields.COMPUTED);
        if (computed != null && !computed.isNull()) {
            if (!computed.isString() || computed.asString().isBlank()) {
                problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                        "Component computed must be a non-blank expression string"));
            } else {
                String error = expressions.validationError(computed.asString());
                if (error != null) {
                    problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                            "Component computed expression is invalid: " + error));
                }
            }
        }
        JsonNode defaultValue = component.get(FormFields.DEFAULT_VALUE);
        if (defaultValue != null && defaultValue.isString()) {
            // A string containing {{expr}} is a template; every embedded
            // expression must parse in the safe grammar.
            for (String error : templateErrors(defaultValue.asString())) {
                problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                        "Component defaultValue " + error));
            }
        }
        if (defaultValue != null && !defaultValue.isNull()
                && !(defaultValue.isString()
                        && defaultValue.asString().contains("{{"))) {
            validateDefaultType(component, defaultValue, problems);
        }
    }

    /**
     * A literal defaultValue must fit the component type (and the static
     * options, when present): it is applied server-side on submit, so a
     * wrong-typed default would otherwise surface as a submit failure on
     * a field the user never touched. Template defaults are exempt (their
     * value is only known at runtime).
     */
    private void validateDefaultType(JsonNode component, JsonNode defaultValue,
                                     List<ContractProblem> problems) {
        String type = text(component, FormFields.TYPE);
        if (type == null || ComponentTypes.isDisplay(type)
                || ComponentTypes.isContainer(type)) {
            return;
        }
        boolean ok = switch (type) {
            case ComponentTypes.NUMBER, ComponentTypes.SLIDER ->
                    defaultValue.isNumber()
                            || (defaultValue.isString()
                                    && isNumeric(defaultValue.asString()));
            case ComponentTypes.CHECKBOX, ComponentTypes.SWITCH ->
                    defaultValue.isBoolean();
            case ComponentTypes.DATE ->
                    defaultValue.isString() && isValidDate(defaultValue.asString());
            case ComponentTypes.TEXT, ComponentTypes.TEXTAREA, ComponentTypes.HIDDEN,
                    ComponentTypes.RICH_TEXT, ComponentTypes.SIGNATURE,
                    ComponentTypes.PASSWORD, ComponentTypes.PERSON,
                    ComponentTypes.DATA_OBJECT_SELECT,
                    ComponentTypes.SERVICE_MODEL_SELECT ->
                    defaultValue.isString();
            case ComponentTypes.SELECT, ComponentTypes.RADIO ->
                    defaultValue.isString() || defaultValue.isNumber()
                            || defaultValue.isBoolean();
            case ComponentTypes.CHECKBOX_GROUP, ComponentTypes.MULTI_SELECT,
                    ComponentTypes.GROUP_OF_PEOPLE ->
                    defaultValue.isArray() && allScalars(defaultValue);
            case ComponentTypes.USER_PICKER ->
                    defaultValue.isString()
                            || (defaultValue.isArray() && allScalars(defaultValue));
            case ComponentTypes.SUBFORM -> defaultValue.isArray()
                    || defaultValue.isObject();
            default -> true;
        };
        if (!ok) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT,
                    "Component defaultValue does not match type " + type));
            return;
        }
        // Static-option membership, mirroring submit-time enforcement.
        boolean choice = ComponentTypes.SELECT.equals(type)
                || ComponentTypes.RADIO.equals(type)
                || ComponentTypes.CHECKBOX_GROUP.equals(type)
                || ComponentTypes.MULTI_SELECT.equals(type);
        if (!choice) {
            return;
        }
        List<JsonNode> optionValues = staticOptionValues(component);
        if (optionValues == null) {
            return;
        }
        List<JsonNode> defaults = new ArrayList<>();
        if (defaultValue.isArray()) {
            defaultValue.forEach(defaults::add);
        } else {
            defaults.add(defaultValue);
        }
        for (JsonNode entry : defaults) {
            boolean member = optionValues.stream().anyMatch(option ->
                    option.getNodeType() == entry.getNodeType()
                            && option.asString().equals(entry.asString()));
            if (!member) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT,
                        "Component defaultValue is not one of the configured options"));
                return;
            }
        }
    }

    private boolean isNumeric(String value) {
        try {
            new java.math.BigDecimal(value.trim());
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean isValidDate(String value) {
        String text = value.trim();
        try {
            java.time.LocalDate.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try date-time forms below
        }
        try {
            java.time.OffsetDateTime.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try next
        }
        try {
            java.time.LocalDateTime.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try next
        }
        try {
            java.time.Instant.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean allScalars(JsonNode array) {
        for (JsonNode element : array) {
            if (element == null || !(element.isString() || element.isNumber()
                    || element.isBoolean())) {
                return false;
            }
        }
        return true;
    }

    /** Static option values, or null when the component has none. */
    private List<JsonNode> staticOptionValues(JsonNode component) {
        JsonNode options = null;
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        if (datasource != null && datasource.isObject()) {
            String datasourceType = text(datasource, FormFields.TYPE);
            if (datasourceType == null) {
                datasourceType = text(datasource, FormFields.KIND);
            }
            if ("static".equals(datasourceType)) {
                options = datasource.get(FormFields.OPTIONS);
            }
        }
        if (options == null) {
            options = component.get(FormFields.OPTIONS);
        }
        if (options == null || !options.isArray()) {
            return null;
        }
        List<JsonNode> values = new ArrayList<>();
        for (JsonNode option : options) {
            if (option == null || option.isNull()) {
                continue;
            }
            JsonNode value = option.isObject() ? option.get(FormFields.VALUE) : option;
            if (value != null && !value.isNull()) {
                values.add(value);
            }
        }
        return values;
    }

    /**
     * Component-level {@code pollingSeconds} floor (0 = off, otherwise at
     * least {@link #MIN_POLLING_SECONDS}s, so a shared page cannot hammer
     * the data endpoint from every viewer) and component {@code scopeType}
     * (scopeDetail): only none|case|process, never silently coerced.
     * The page validator separately owns the pollingSeconds &gt;= 0 shape
     * check, so only the floor is enforced here to avoid duplicate
     * problems.
     */
    private void validatePollingAndScope(JsonNode component,
                                         List<ContractProblem> problems) {
        JsonNode polling = component.get("pollingSeconds");
        if (polling != null && polling.isNumber()) {
            double seconds = polling.asDouble();
            if (seconds > 0 && seconds < MIN_POLLING_SECONDS) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT,
                        "Component pollingSeconds must be 0 (off) or at least "
                                + MIN_POLLING_SECONDS));
            }
        }
        JsonNode scopeType = component.get("scopeType");
        if (scopeType != null && !scopeType.isNull()
                && (!scopeType.isString()
                        || !java.util.Set.of("none", "case", "process")
                                .contains(scopeType.asString()))) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT,
                    "Component scopeType must be one of none, case, process"));
        }
    }

    /** Errors of every {{expr}} template in a string (empty when valid). */
    List<String> templateErrors(String template) {
        List<String> errors = new ArrayList<>();
        int from = 0;
        while (true) {
            int open = template.indexOf("{{", from);
            if (open < 0) {
                return errors;
            }
            int close = template.indexOf("}}", open + 2);
            if (close < 0) {
                errors.add("template '{{' is not closed with '}}'");
                return errors;
            }
            String inner = template.substring(open + 2, close);
            String error = expressions.validationError(inner);
            if (error != null) {
                errors.add("template expression {{" + inner + "}} is invalid: " + error);
            }
            from = close + 2;
        }
    }

    private void validateExpressionField(JsonNode action, String field, String label,
                                         boolean required,
                                         List<ContractProblem> problems) {
        JsonNode value = action.get(field);
        if (value == null || value.isNull()) {
            if (required) {
                problems.add(problem(ProblemIds.INVALID_ACTION,
                        label + " requires an expression"));
            }
            return;
        }
        if (!value.isString() || value.asString().isBlank()) {
            problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                    label + " expression must be a non-blank string"));
            return;
        }
        String error = expressions.validationError(value.asString());
        if (error != null) {
            problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                    label + " expression is invalid: " + error));
        }
    }

    // --- confirm / permissionGroups / responseMapping --------------------------

    private void validateConfirm(JsonNode component, List<ContractProblem> problems) {
        JsonNode confirm = component.get(FormFields.CONFIRM);
        if (confirm == null || confirm.isNull()) {
            return;
        }
        if (!confirm.isObject()) {
            problems.add(problem(ProblemIds.INVALID_CONFIRM,
                    "Component confirm must be an object {title, message}"));
            return;
        }
        for (String field : List.of(FormFields.TITLE, FormFields.MESSAGE)) {
            JsonNode value = confirm.get(field);
            if (value != null && !value.isNull() && !isLocalizedTextShape(value)) {
                problems.add(problem(ProblemIds.INVALID_CONFIRM,
                        "Component confirm " + field
                                + " must be a string or a LocalizedText object {vi, en}"));
            }
        }
    }

    private void validatePermissionGroups(JsonNode component,
                                          List<ContractProblem> problems) {
        // Quyền trường doanh nghiệp dùng cùng contract mảng nhóm.
        for (String field : List.of("readonlyGroups", "editableGroups",
                "maskGroups", "maskUnlessGroups")) {
            JsonNode extra = component.get(field);
            if (extra != null && !extra.isNull()
                    && (!extra.isArray() || extra.size()
                        > ValidationActionTypes.MAX_PERMISSION_GROUPS
                        || extra.valueStream().anyMatch(g -> !g.isString()
                            || g.asString().isBlank()))) {
                problems.add(problem(ProblemIds.INVALID_PERMISSION_GROUPS,
                        "Component " + field
                                + " must be an array of group names"));
            }
        }
        JsonNode maskKind = component.get("maskKind");
        if (maskKind != null && !maskKind.isNull()
                && (!maskKind.isString() || !java.util.Set.of("salary",
                    "cccd", "phone", "email", "generic")
                    .contains(maskKind.asString()))) {
            problems.add(problem(ProblemIds.INVALID_PERMISSION_GROUPS,
                    "Component maskKind must be salary, cccd, phone,"
                            + " email or generic"));
        }
        JsonNode readonly = component.get("readonly");
        if (readonly != null && !readonly.isNull() && !readonly.isBoolean()) {
            problems.add(problem(ProblemIds.INVALID_PERMISSION_GROUPS,
                    "Component readonly must be a boolean"));
        }
        JsonNode groups = component.get(FormFields.PERMISSION_GROUPS);
        if (groups == null || groups.isNull()) {
            return;
        }
        if (!groups.isArray()
                || groups.size() > ValidationActionTypes.MAX_PERMISSION_GROUPS) {
            problems.add(problem(ProblemIds.INVALID_PERMISSION_GROUPS,
                    "Component permissionGroups must be an array of at most "
                            + ValidationActionTypes.MAX_PERMISSION_GROUPS + " group names"));
            return;
        }
        for (JsonNode group : groups) {
            if (group == null || !group.isString() || group.asString().isBlank()
                    || group.asString().length() > 100
                    || group.asString().chars().anyMatch(c -> c < ' ' || c == 0x7f)) {
                problems.add(problem(ProblemIds.INVALID_PERMISSION_GROUPS,
                        "Component permissionGroups must be non-blank group name strings"));
                return;
            }
        }
    }

    /**
     * responseMapping: variable (bare or $temp.x) -&gt; safe response path
     * such as {@code id} or {@code data.items[0].name}. Path segments are
     * identifiers or [index]; constructor/__proto__/prototype are rejected.
     */
    private void validateResponseMapping(JsonNode mapping, String label,
                                         List<ContractProblem> problems) {
        if (mapping == null || mapping.isNull()) {
            return;
        }
        if (!mapping.isObject()
                || mapping.size() > ValidationActionTypes.MAX_RESPONSE_MAPPING_ENTRIES) {
            problems.add(problem(ProblemIds.INVALID_RESPONSE_MAPPING,
                    label + " must be an object of at most "
                            + ValidationActionTypes.MAX_RESPONSE_MAPPING_ENTRIES
                            + " variable -> response path entries"));
            return;
        }
        mapping.properties().forEach(entry -> {
            if (!SafeExpressionEvaluator.isValidTarget(entry.getKey())) {
                problems.add(problem(ProblemIds.INVALID_RESPONSE_MAPPING,
                        label + " key '" + entry.getKey()
                                + "' must be a variable or $temp.<variable>"));
            }
            JsonNode path = entry.getValue();
            if (path == null || !path.isString() || !isSafeResponsePath(path.asString())) {
                problems.add(problem(ProblemIds.INVALID_RESPONSE_MAPPING,
                        label + " path for '" + entry.getKey()
                                + "' must be a safe response path (e.g. id, data.items[0].name)"));
            }
        });
    }

    /** Safe response path: ident(.ident|[index])* with an optional $root. */
    public static boolean isSafeResponsePath(String path) {
        if (path == null || path.isBlank() || path.length() > 200) {
            return false;
        }
        int i = 0;
        int length = path.length();
        boolean first = true;
        while (i < length) {
            if (path.charAt(i) == '[') {
                if (first) {
                    return false;
                }
                int close = path.indexOf(']', i);
                if (close < 0) {
                    return false;
                }
                String index = path.substring(i + 1, close);
                if (index.isEmpty() || !index.chars().allMatch(Character::isDigit)
                        || index.length() > 6) {
                    return false;
                }
                i = close + 1;
            } else {
                if (!first) {
                    if (path.charAt(i) != '.') {
                        return false;
                    }
                    i++;
                }
                int start = i;
                if (i < length && path.charAt(i) == '$' && first) {
                    i++;
                }
                if (i >= length || !(Character.isLetter(path.charAt(i))
                        || path.charAt(i) == '_')) {
                    return false;
                }
                while (i < length && (Character.isLetterOrDigit(path.charAt(i))
                        || path.charAt(i) == '_')) {
                    i++;
                }
                String segment = path.substring(
                        path.charAt(start) == '$' ? start + 1 : start, i);
                if (ValidationActionTypes.FORBIDDEN_SEGMENTS.contains(segment)) {
                    return false;
                }
            }
            first = false;
        }
        return !first;
    }

    // --- navigation -------------------------------------------------------------

    /**
     * navigationUrl: relative path or http/https URL, optionally carrying
     * {{expr}} bindings (validated as safe expressions, then stripped
     * before the URL safety check).
     */
    private void validateNavigationUrl(JsonNode action, String label, boolean required,
                                       List<ContractProblem> problems) {
        JsonNode node = action.get(FormFields.NAVIGATION_URL);
        if (node == null || node.isNull()) {
            if (required) {
                problems.add(problem(ProblemIds.INVALID_ACTION,
                        label + " navigation requires navigationUrl"));
            }
            return;
        }
        if (!node.isString() || node.asString().isBlank()) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    label + " navigationUrl must be a non-blank string"));
            return;
        }
        String url = node.asString();
        for (String error : templateErrors(url)) {
            problems.add(problem(ProblemIds.INVALID_EXPRESSION,
                    label + " navigationUrl " + error));
        }
        String stripped = url.replaceAll("\\{\\{[^}]*}}", "x");
        if (!isSafeNavigationUrl(stripped)) {
            problems.add(problem(ProblemIds.INVALID_ACTION,
                    label + " navigationUrl must be an http/https URL or a relative path"));
        }
    }

    private boolean isSafeNavigationUrl(String url) {
        if (url.contains("\\") || url.startsWith("//")) {
            return false;
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= ' ' || c == 0x7f) {
                return false;
            }
        }
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return url.length() > lower.indexOf("://") + 3;
        }
        return url.startsWith("/") || url.startsWith("#") || url.startsWith("?")
                || url.startsWith("./") || url.startsWith("../");
    }

    // --- helpers ------------------------------------------------------------------


    // --- kanban / calendar element (P0 workflow desktop) ---------------

    private static final String KANBAN = "kanban";
    private static final String CALENDAR = "calendar";
    private static final java.util.Set<String> KANBAN_KEYS =
            java.util.Set.of("typeKey", "statusOrder", "statusLabels",
                    "titleField", "cardFields", "sumField",
                    "swimlaneField", "wipLimits", "allowMove", "search");
    private static final java.util.Set<String> CALENDAR_KEYS =
            java.util.Set.of("typeKey", "titleField", "startField",
                    "endField", "resourceField", "view", "views",
                    "allowMove", "allowResize", "firstDay",
                    "slotMinutes");
    private static final java.util.Set<String> CALENDAR_VIEWS =
            java.util.Set.of("month", "week", "day", "list", "resource");
    private static final int MAX_BOARD_COLUMNS = 30;
    private static final int MAX_WIP_LIMIT = 10_000;

    /**
     * Element kanban/calendar: config canonical riêng tham chiếu loại
     * bản ghi + trường của nó; chỉ kiểm hình dạng + trần lúc deploy,
     * quyền đọc/ghi bản ghi và transition do API bản ghi ép lúc chạy
     * (kèm lịch sử thay đổi). Config gắn nhầm type bị chối để không
     * thành cấu hình chết; type kanban/calendar bắt buộc có config.
     */
    private void validateKanbanCalendar(JsonNode component,
                                        List<ContractProblem> problems) {
        String type = text(component, FormFields.TYPE);
        validateBoardConfig(component, KANBAN,
                ComponentTypes.KANBAN.equals(type), problems);
        validateBoardConfig(component, CALENDAR,
                ComponentTypes.CALENDAR.equals(type), problems);
    }

    private void validateBoardConfig(JsonNode component, String field,
                                     boolean required,
                                     List<ContractProblem> problems) {
        JsonNode config = component.get(field);
        if (config == null || config.isNull()) {
            if (required) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + field + " requires a " + field
                                + " config {typeKey, ...}"));
            }
            return;
        }
        if (!required) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component " + field + " config is only allowed on "
                            + "a " + field + " component"));
            return;
        }
        if (!config.isObject()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component " + field + " must be an object "
                            + "{typeKey, ...}"));
            return;
        }
        rejectUnknownKeys(config,
                KANBAN.equals(field) ? KANBAN_KEYS : CALENDAR_KEYS,
                field, problems);
        if (isBlank(text(config, TYPE_KEY))) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component " + field + " requires typeKey"));
        }
        for (String name : List.of("titleField", "sumField",
                "swimlaneField", "startField", "endField",
                "resourceField")) {
            validateBoardIdentifier(config, field, name, problems);
        }
        for (String name : List.of("allowMove", "search",
                "allowResize")) {
            JsonNode value = config.get(name);
            if (value != null && !value.isNull() && !value.isBoolean()) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + field + " " + name
                                + " must be a boolean"));
            }
        }
        if (KANBAN.equals(field)) {
            validateBoardStringArray(config, field, "statusOrder",
                    MAX_BOARD_COLUMNS, false, problems);
            validateBoardStringArray(config, field, "cardFields",
                    MAX_SEARCH_FIELDS, true, problems);
            validateWipLimits(config, problems);
            JsonNode labels = config.get("statusLabels");
            if (labels != null && !labels.isNull()) {
                if (!labels.isObject()) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component kanban statusLabels must be an "
                                    + "object {status: label}"));
                } else {
                    labels.properties().forEach(entry -> {
                        if (!isLocalizedTextShape(entry.getValue())) {
                            problems.add(problem(
                                    ProblemIds.INVALID_COMPONENT_PROPS,
                                    "Component kanban statusLabels."
                                            + entry.getKey()
                                            + " must be text"));
                        }
                    });
                }
            }
        } else {
            if (isBlank(text(config, "startField"))) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component calendar requires startField"));
            }
            JsonNode view = config.get(VIEW);
            if (view != null && !view.isNull()
                    && (!view.isString()
                    || !CALENDAR_VIEWS.contains(view.asString()))) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component calendar view must be one of month, "
                                + "week, day, list, resource"));
            }
            JsonNode views = config.get("views");
            if (views != null && !views.isNull()) {
                if (!views.isArray() || views.isEmpty()
                        || views.size() > CALENDAR_VIEWS.size()) {
                    problems.add(problem(
                            ProblemIds.INVALID_COMPONENT_PROPS,
                            "Component calendar views must be a "
                                    + "non-empty array of views"));
                } else {
                    for (JsonNode item : views) {
                        if (!item.isString()
                                || !CALENDAR_VIEWS.contains(
                                item.asString())) {
                            problems.add(problem(
                                    ProblemIds.INVALID_COMPONENT_PROPS,
                                    "Component calendar views must "
                                            + "contain only month, week, "
                                            + "day, list, resource"));
                            break;
                        }
                    }
                }
            }
            JsonNode firstDay = config.get("firstDay");
            if (firstDay != null && !firstDay.isNull()
                    && (!firstDay.isIntegralNumber()
                    || (firstDay.asInt() != 0
                    && firstDay.asInt() != 1))) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component calendar firstDay must be 0 or 1"));
            }
            JsonNode slot = config.get("slotMinutes");
            if (slot != null && !slot.isNull()
                    && (!slot.isIntegralNumber()
                    || !java.util.Set.of(15, 30, 60)
                    .contains(slot.asInt()))) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component calendar slotMinutes must be 15, "
                                + "30 or 60"));
            }
        }
    }

    private void validateBoardIdentifier(JsonNode config, String field,
                                         String name,
                                         List<ContractProblem> problems) {
        JsonNode value = config.get(name);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isString()
                || !IDENTIFIER.matcher(value.asString().trim()).matches()) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component " + field + " " + name
                            + " must be a field name"));
        }
    }

    private void validateBoardStringArray(JsonNode config, String field,
                                          String name, int max,
                                          boolean identifiers,
                                          List<ContractProblem> problems) {
        JsonNode value = config.get(name);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isArray() || value.size() > max) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component " + field + " " + name
                            + " must be an array of at most " + max));
            return;
        }
        for (JsonNode item : value) {
            if (!item.isString() || item.asString().isBlank()
                    || (identifiers && !IDENTIFIER.matcher(
                    item.asString().trim()).matches())) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + field + " " + name
                                + " must contain non-blank "
                                + (identifiers ? "field names"
                                : "strings")));
                return;
            }
        }
    }

    private void validateWipLimits(JsonNode config,
                                   List<ContractProblem> problems) {
        JsonNode limits = config.get("wipLimits");
        if (limits == null || limits.isNull()) {
            return;
        }
        if (!limits.isObject() || limits.size() > MAX_BOARD_COLUMNS) {
            problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component kanban wipLimits must be an object "
                            + "{status: limit}"));
            return;
        }
        limits.properties().forEach(entry -> {
            JsonNode value = entry.getValue();
            if (!value.isIntegralNumber() || value.asInt() < 1
                    || value.asInt() > MAX_WIP_LIMIT) {
                problems.add(problem(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component kanban wipLimits." + entry.getKey()
                                + " must be an integer 1.."
                                + MAX_WIP_LIMIT));
            }
        });
    }

    private ContractProblem problem(String problemId, String description) {
        return new ContractProblem(problemId, description);
    }

    private boolean isLocalizedTextShape(JsonNode value) {
        if (value.isString()) {
            return true;
        }
        if (!value.isObject()) {
            return false;
        }
        for (String locale : List.of("vi", "en")) {
            JsonNode text = value.get(locale);
            if (text != null && !text.isNull() && !text.isString()) {
                return false;
            }
        }
        return true;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
