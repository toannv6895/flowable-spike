package com.example.spike.form.application;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Element P1 cụm A workflow/data (savedView/activityTimeline/
 * approvalChecklist/importWizard/auditDiff/notificationCenter):
 * kiểm cấu hình lúc deploy và giá trị lúc nộp, tách một trách nhiệm
 * một lớp như FormElementValidator (P0). Schema riêng là nguồn sự
 * thật; khóa lạ trong config bị từ chối (fail-closed), display type
 * không vào payload (FormSubmissionValidator bỏ qua), input type
 * nộp giá trị typed và được chuẩn hoá tại đây.
 */
final class FormP1WorkflowValidator {

    static final Set<String> WORKFLOW_TYPES = Set.of(
            ComponentTypes.SAVED_VIEW, ComponentTypes.ACTIVITY_TIMELINE,
            ComponentTypes.APPROVAL_CHECKLIST, ComponentTypes.IMPORT_WIZARD,
            ComponentTypes.AUDIT_DIFF, ComponentTypes.NOTIFICATION_CENTER);

    static final Set<String> INPUT_TYPES = Set.of(
            ComponentTypes.SAVED_VIEW, ComponentTypes.APPROVAL_CHECKLIST,
            ComponentTypes.IMPORT_WIZARD);

    /** Trường config theo type; config đặt sai type bị từ chối. */
    private static final Map<String, String> CONFIG_FIELD = Map.of(
            ComponentTypes.SAVED_VIEW, "savedView",
            ComponentTypes.ACTIVITY_TIMELINE, "activityTimeline",
            ComponentTypes.APPROVAL_CHECKLIST, "approvalChecklist",
            ComponentTypes.IMPORT_WIZARD, "importWizard",
            ComponentTypes.AUDIT_DIFF, "auditDiff",
            ComponentTypes.NOTIFICATION_CENTER, "notificationCenter");

    private static final Set<String> OPERATORS = Set.of(
            "eq", "ne", "contains", "gt", "gte", "lt", "lte",
            "empty", "notEmpty");
    private static final Set<String> LEVELS = Set.of(
            "info", "success", "warning", "danger");
    private static final Set<String> AUDIT_MODES = Set.of(
            "audit-diff", "version-compare", "permission-preview",
            "data-quality", "duplicate");
    private static final Pattern IDENTIFIER = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FormP1WorkflowValidator() {
    }

    static boolean isWorkflow(String type) {
        return type != null && WORKFLOW_TYPES.contains(type);
    }

    static boolean isInput(String type) {
        return type != null && INPUT_TYPES.contains(type);
    }

    // ------------------------------------------------------ definition

    static void validateDefinition(JsonNode component, String type,
                                   List<ValidationProblem> problems) {
        for (Map.Entry<String, String> entry : CONFIG_FIELD.entrySet()) {
            if (!entry.getKey().equals(type)
                    && component.hasNonNull(entry.getValue())) {
                invalid(problems, entry.getValue()
                        + " config is only allowed on " + entry.getKey());
            }
        }
        if (!isWorkflow(type)) {
            return;
        }
        JsonNode cfg = component.get(CONFIG_FIELD.get(type));
        if (cfg == null || cfg.isNull()) {
            invalid(problems, type + " requires a " + CONFIG_FIELD.get(type)
                    + " config object");
            return;
        }
        if (!cfg.isObject()) {
            invalid(problems, type + " config must be an object");
            return;
        }
        switch (type) {
            case ComponentTypes.SAVED_VIEW -> validateSavedView(cfg, problems);
            case ComponentTypes.ACTIVITY_TIMELINE ->
                    validateTimeline(cfg, problems);
            case ComponentTypes.APPROVAL_CHECKLIST ->
                    validateApproval(cfg, problems);
            case ComponentTypes.IMPORT_WIZARD ->
                    validateImport(cfg, problems);
            case ComponentTypes.AUDIT_DIFF -> validateAudit(cfg, problems);
            case ComponentTypes.NOTIFICATION_CENTER ->
                    validateNotifications(cfg, problems);
            default -> {
            }
        }
    }

    private static void invalid(List<ValidationProblem> problems,
                                String message) {
        problems.add(ValidationProblem.of(
                ProblemIds.INVALID_COMPONENT_PROPS, message));
    }

    private static void unknownKeys(JsonNode node, Set<String> allowed,
                                    String where,
                                    List<ValidationProblem> problems) {
        if (node == null || !node.isObject()) {
            return;
        }
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            if (!allowed.contains(entry.getKey())) {
                invalid(problems, where + " has unknown key: "
                        + entry.getKey());
            }
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private static boolean localized(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return false;
        }
        if (value.isString()) {
            return !value.asString().isBlank();
        }
        if (!value.isObject()) {
            return false;
        }
        for (Map.Entry<String, JsonNode> entry : value.properties()) {
            if (!Set.of("vi", "en").contains(entry.getKey())
                    || !entry.getValue().isString()) {
                return false;
            }
        }
        String vi = text(value, "vi");
        String en = text(value, "en");
        return (vi != null && !vi.isBlank()) || (en != null && !en.isBlank());
    }

    private static boolean boolField(JsonNode cfg, String field, String type,
                                     List<ValidationProblem> problems) {
        JsonNode value = cfg.get(field);
        if (value != null && !value.isNull() && !value.isBoolean()) {
            invalid(problems, type + " " + field + " must be a boolean");
            return false;
        }
        return true;
    }

    /** Trường tuỳ chọn phải đúng kiểu khi có mặt (fail-closed). */
    private static void stringField(JsonNode cfg, String field, String type,
                                    List<ValidationProblem> problems) {
        JsonNode value = cfg == null ? null : cfg.get(field);
        if (value != null && !value.isNull() && !value.isString()) {
            invalid(problems, type + " " + field + " must be a string");
        }
    }

    private static void localizedField(JsonNode cfg, String field,
                                       String type,
                                       List<ValidationProblem> problems) {
        JsonNode value = cfg == null ? null : cfg.get(field);
        if (value != null && !value.isNull() && !localized(cfg, field)) {
            invalid(problems, type + " " + field
                    + " must be a localized text");
        }
    }

    private static void enumField(JsonNode cfg, String field,
                                  Set<String> allowed, String type,
                                  List<ValidationProblem> problems) {
        JsonNode value = cfg == null ? null : cfg.get(field);
        if (value != null && !value.isNull()
                && (!value.isString() || !allowed.contains(value.asString()))) {
            invalid(problems, type + " " + field + " is not supported");
        }
    }

    private static void intRange(JsonNode cfg, String field, int min, int max,
                                 String type,
                                 List<ValidationProblem> problems) {
        JsonNode value = cfg.get(field);
        if (value != null && !value.isNull()
                && (!value.isIntegralNumber() || value.asInt() < min
                || value.asInt() > max)) {
            invalid(problems, type + " " + field + " must be between "
                    + min + " and " + max);
        }
    }

    /** Mảng mục có id duy nhất + nhãn; trả tập id hợp lệ. */
    private static Set<String> itemIds(JsonNode items, String where,
                                       int max, String labelField,
                                       List<ValidationProblem> problems) {
        Set<String> ids = new HashSet<>();
        if (items == null || items.isNull()) {
            return ids;
        }
        if (!items.isArray() || items.size() > max) {
            invalid(problems, where + " must be an array of at most "
                    + max + " items");
            return ids;
        }
        for (JsonNode item : items) {
            if (item == null || !item.isObject()) {
                invalid(problems, where + " items must be objects");
                return ids;
            }
            String id = text(item, "id");
            if (id == null || id.isBlank() || id.length() > 128
                    || !ids.add(id)) {
                invalid(problems, where
                        + " items require a unique non-blank id");
                return ids;
            }
            if (labelField != null && !localized(item, labelField)) {
                invalid(problems, where + " items require a " + labelField);
                return ids;
            }
        }
        return ids;
    }

    private static Set<String> savedViewFields(JsonNode cfg,
                                               List<ValidationProblem> problems) {
        Set<String> names = new HashSet<>();
        JsonNode fields = cfg.get("fields");
        if (fields == null || fields.isNull()) {
            return names;
        }
        if (!fields.isArray() || fields.size() > 50) {
            invalid(problems, "savedView fields must be an array of at most 50");
            return names;
        }
        for (JsonNode field : fields) {
            if (field == null || !field.isObject()) {
                invalid(problems, "savedView fields must be objects");
                return names;
            }
            unknownKeys(field, Set.of("name", "label", "operators"),
                    "savedView field", problems);
            String name = text(field, "name");
            if (name == null || !IDENTIFIER.matcher(name).matches()
                    || !names.add(name) || !localized(field, "label")) {
                invalid(problems,
                        "savedView fields require a unique identifier name and a label");
                return names;
            }
            JsonNode operators = field.get("operators");
            if (operators != null && !operators.isNull()) {
                if (!operators.isArray()) {
                    invalid(problems, "savedView operators must be an array");
                } else {
                    for (JsonNode operator : operators) {
                        if (!operator.isString()
                                || !OPERATORS.contains(operator.asString())) {
                            invalid(problems,
                                    "savedView operator is not supported");
                            break;
                        }
                    }
                }
            }
        }
        return names;
    }

    /** Toán tử cho phép theo từng trường (rỗng = mọi toán tử). */
    private static Map<String, Set<String>> fieldOperators(JsonNode cfg) {
        Map<String, Set<String>> out = new java.util.HashMap<>();
        JsonNode fields = cfg == null ? null : cfg.get("fields");
        if (fields == null || !fields.isArray()) {
            return out;
        }
        for (JsonNode field : fields) {
            String name = text(field, "name");
            JsonNode operators = field == null ? null
                    : field.get("operators");
            if (name == null || operators == null || !operators.isArray()
                    || operators.isEmpty()) {
                continue;
            }
            Set<String> allowed = new HashSet<>();
            for (JsonNode operator : operators) {
                if (operator.isString()) {
                    allowed.add(operator.asString());
                }
            }
            if (!allowed.isEmpty()) {
                out.put(name, allowed);
            }
        }
        return out;
    }

    private static boolean validFilter(JsonNode filter, Set<String> fields,
                                       Map<String, Set<String>> operators) {
        if (filter == null || !filter.isObject()) {
            return false;
        }
        String field = text(filter, "field");
        String operator = text(filter, "operator");
        if (field == null || !IDENTIFIER.matcher(field).matches()
                || operator == null || !OPERATORS.contains(operator)) {
            return false;
        }
        if (!fields.isEmpty() && !fields.contains(field)) {
            return false;
        }
        Set<String> allowed = operators.get(field);
        if (allowed != null && !allowed.contains(operator)) {
            return false;
        }
        boolean needsValue = !"empty".equals(operator)
                && !"notEmpty".equals(operator);
        String value = text(filter, "value");
        return !needsValue || (value != null && !value.isBlank()
                && value.length() <= 512);
    }

    private static void validateSavedView(JsonNode cfg,
                                          List<ValidationProblem> problems) {
        unknownKeys(cfg, Set.of("views", "fields", "allowSave", "maxFilters"),
                "savedView config", problems);
        boolField(cfg, "allowSave", "savedView", problems);
        intRange(cfg, "maxFilters", 1, 50, "savedView", problems);
        Set<String> fields = savedViewFields(cfg, problems);
        JsonNode views = cfg.get("views");
        itemIds(views, "savedView views", 50, "label", problems);
        if (views != null && views.isArray()) {
            for (JsonNode view : views) {
                unknownKeys(view, Set.of("id", "label", "filters"),
                        "savedView view", problems);
                JsonNode filters = view.get("filters");
                if (filters == null || !filters.isArray()
                        || filters.size() > 50) {
                    invalid(problems,
                            "savedView view filters must be an array of at most 50");
                    continue;
                }
                for (JsonNode filter : filters) {
                    unknownKeys(filter, Set.of("field", "operator", "value"),
                            "savedView filter", problems);
                    if (!validFilter(filter, fields, fieldOperators(cfg))) {
                        invalid(problems, "savedView filter is invalid");
                        break;
                    }
                }
            }
        }
    }

    private static void validateTimeline(JsonNode cfg,
                                         List<ValidationProblem> problems) {
        unknownKeys(cfg, Set.of("events", "maxItems", "showActor"),
                "activityTimeline config", problems);
        boolField(cfg, "showActor", "activityTimeline", problems);
        intRange(cfg, "maxItems", 1, 100, "activityTimeline", problems);
        JsonNode events = cfg.get("events");
        itemIds(events, "activityTimeline events", 200, "title", problems);
        if (events != null && events.isArray()) {
            for (JsonNode event : events) {
                unknownKeys(event, Set.of("id", "title", "description",
                        "actor", "at", "kind"), "activityTimeline event",
                        problems);
                enumField(event, "kind", LEVELS, "activityTimeline event",
                        problems);
                localizedField(event, "description",
                        "activityTimeline event", problems);
                stringField(event, "actor", "activityTimeline event",
                        problems);
                stringField(event, "at", "activityTimeline event",
                        problems);
            }
        }
    }

    private static void validateApproval(JsonNode cfg,
                                         List<ValidationProblem> problems) {
        unknownKeys(cfg, Set.of("steps", "requireNote"),
                "approvalChecklist config", problems);
        boolField(cfg, "requireNote", "approvalChecklist", problems);
        JsonNode steps = cfg.get("steps");
        if (steps == null || !steps.isArray() || steps.isEmpty()) {
            invalid(problems,
                    "approvalChecklist requires a non-empty steps array");
            return;
        }
        itemIds(steps, "approvalChecklist steps", 100, "label", problems);
        for (JsonNode step : steps) {
            unknownKeys(step, Set.of("id", "label", "description",
                    "required", "assignee"), "approvalChecklist step",
                    problems);
            boolField(step, "required", "approvalChecklist step", problems);
            localizedField(step, "description", "approvalChecklist step",
                    problems);
            stringField(step, "assignee", "approvalChecklist step",
                    problems);
        }
    }

    private static Set<String> importFields(JsonNode cfg,
                                            List<ValidationProblem> problems,
                                            boolean report) {
        Set<String> names = new HashSet<>();
        JsonNode fields = cfg.get("fields");
        if (fields == null || !fields.isArray() || fields.isEmpty()
                || fields.size() > 100) {
            if (report) {
                invalid(problems,
                        "importWizard requires a non-empty fields array");
            }
            return names;
        }
        for (JsonNode field : fields) {
            if (field == null || !field.isObject()) {
                if (report) {
                    invalid(problems, "importWizard fields must be objects");
                }
                return names;
            }
            if (report) {
                unknownKeys(field, Set.of("name", "label", "required"),
                        "importWizard field", problems);
            }
            if (report) {
                boolField(field, "required", "importWizard field",
                        problems);
            }
            String name = text(field, "name");
            if (name == null || !IDENTIFIER.matcher(name).matches()
                    || !names.add(name) || !localized(field, "label")) {
                if (report) {
                    invalid(problems, "importWizard fields require a unique "
                            + "identifier name and a label");
                }
                return names;
            }
        }
        return names;
    }

    private static void validateImport(JsonNode cfg,
                                       List<ValidationProblem> problems) {
        unknownKeys(cfg, Set.of("fields", "maxRows", "allowErrors",
                "showJobCenter"), "importWizard config", problems);
        boolField(cfg, "allowErrors", "importWizard", problems);
        boolField(cfg, "showJobCenter", "importWizard", problems);
        intRange(cfg, "maxRows", 1, 10000, "importWizard", problems);
        importFields(cfg, problems, true);
    }

    private static void validateAudit(JsonNode cfg,
                                      List<ValidationProblem> problems) {
        unknownKeys(cfg, Set.of("mode", "entries", "showUnchanged"),
                "auditDiff config", problems);
        boolField(cfg, "showUnchanged", "auditDiff", problems);
        enumField(cfg, "mode", AUDIT_MODES, "auditDiff", problems);
        JsonNode entries = cfg.get("entries");
        itemIds(entries, "auditDiff entries", 500, "label", problems);
        if (entries != null && entries.isArray()) {
            for (JsonNode entry : entries) {
                unknownKeys(entry, Set.of("id", "label", "before", "after",
                        "detail", "level", "score"), "auditDiff entry",
                        problems);
                enumField(entry, "level", LEVELS, "auditDiff entry",
                        problems);
                stringField(entry, "before", "auditDiff entry", problems);
                stringField(entry, "after", "auditDiff entry", problems);
                localizedField(entry, "detail", "auditDiff entry",
                        problems);
                JsonNode score = entry.get("score");
                if (score != null && !score.isNull()
                        && (!score.isNumber() || score.asDouble() < 0
                        || score.asDouble() > 100)) {
                    invalid(problems, "auditDiff score must be between 0 and 100");
                }
            }
        }
    }

    private static void validateNotifications(JsonNode cfg,
                                              List<ValidationProblem> problems) {
        unknownKeys(cfg, Set.of("items", "maxItems", "allowMarkAll"),
                "notificationCenter config", problems);
        boolField(cfg, "allowMarkAll", "notificationCenter", problems);
        intRange(cfg, "maxItems", 1, 100, "notificationCenter", problems);
        JsonNode items = cfg.get("items");
        itemIds(items, "notificationCenter items", 200, "title", problems);
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                unknownKeys(item, Set.of("id", "title", "body", "at",
                        "level", "read"), "notificationCenter item", problems);
                enumField(item, "level", LEVELS, "notificationCenter item",
                        problems);
                localizedField(item, "body", "notificationCenter item",
                        problems);
                stringField(item, "at", "notificationCenter item",
                        problems);
                boolField(item, "read", "notificationCenter item", problems);
            }
        }
    }

    // ------------------------------------------------------ submission

    /** Giá trị đã chuẩn hoá, hoặc null kèm problem invalidType. */
    static JsonNode checkValue(JsonNode component, String type, JsonNode value,
                               String path, List<ValidationProblem> problems) {
        return checkValue(component, type, value, path, problems,
                null, Set.of(), null);
    }

    /**
     * Như trên, kèm actor/groups đã xác thực và giá trị đã lưu cùng
     * scope: approvalChecklist ép assignee + đóng dấu người tích,
     * importWizard tính lại kết quả từ rows nộp lên (không tin counts
     * client khai). Dữ liệu form tự khai không phải sự thật quy trình
     * khi không có actor/bản đã lưu để đối chiếu (own-decision).
     */
    static JsonNode checkValue(JsonNode component, String type, JsonNode value,
                               String path, List<ValidationProblem> problems,
                               String actor, Set<String> groups,
                               JsonNode previousValue) {
        JsonNode result = switch (type) {
            case ComponentTypes.SAVED_VIEW -> checkSavedView(component, value);
            case ComponentTypes.APPROVAL_CHECKLIST ->
                    checkApproval(component, value, actor,
                            groups == null ? Set.of() : groups,
                            previousValue);
            case ComponentTypes.IMPORT_WIZARD ->
                    checkImport(component, value);
            default -> null;
        };
        if (result == null) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE,
                    path, "Variable " + path
                            + " has an invalid value for type " + type));
        }
        return result;
    }

    private static JsonNode configOf(JsonNode component, String type) {
        JsonNode cfg = component.get(CONFIG_FIELD.get(type));
        return cfg != null && cfg.isObject() ? cfg : null;
    }

    private static JsonNode checkSavedView(JsonNode component, JsonNode value) {
        JsonNode cfg = configOf(component, ComponentTypes.SAVED_VIEW);
        if (cfg == null || value == null || !value.isObject()) {
            return null;
        }
        for (Map.Entry<String, JsonNode> entry : value.properties()) {
            if (!Set.of("viewId", "filters").contains(entry.getKey())) {
                return null;
            }
        }
        JsonNode filters = value.get("filters");
        int max = cfg.path("maxFilters").isIntegralNumber()
                ? Math.min(cfg.path("maxFilters").asInt(), 50) : 20;
        if (filters == null || !filters.isArray() || filters.size() > max) {
            return null;
        }
        Set<String> fields = savedViewFields(cfg, new java.util.ArrayList<>());
        ArrayNode outFilters = MAPPER.createArrayNode();
        for (JsonNode filter : filters) {
            if (!validFilter(filter, fields, fieldOperators(cfg))) {
                return null;
            }
            for (Map.Entry<String, JsonNode> entry : filter.properties()) {
                if (!Set.of("field", "operator", "value")
                        .contains(entry.getKey())) {
                    return null;
                }
            }
            ObjectNode out = MAPPER.createObjectNode();
            out.put("field", text(filter, "field"));
            out.put("operator", text(filter, "operator"));
            String filterValue = text(filter, "value");
            if (filterValue != null && !filterValue.isBlank()
                    && !"empty".equals(text(filter, "operator"))
                    && !"notEmpty".equals(text(filter, "operator"))) {
                out.put("value", filterValue.trim());
            }
            outFilters.add(out);
        }
        ObjectNode out = MAPPER.createObjectNode();
        if (value.hasNonNull("viewId")) {
            String viewId = text(value, "viewId");
            if (viewId == null || viewId.isBlank() || viewId.length() > 128) {
                return null;
            }
            JsonNode views = cfg.get("views");
            boolean known = false;
            if (views != null && views.isArray()) {
                for (JsonNode view : views) {
                    if (viewId.equals(text(view, "id"))) {
                        known = true;
                    }
                }
            }
            // Góc nhìn người dùng tự lưu (allowSave) có id ngoài config;
            // ngoài trường hợp đó id lạ bị từ chối kể cả khi chưa khai
            // góc nhìn nào trong config.
            if (!known && !cfg.path("allowSave").asBoolean(false)) {
                return null;
            }
            out.put("viewId", viewId.trim());
        }
        out.set("filters", outFilters);
        return out;
    }

    private static JsonNode checkApproval(JsonNode component, JsonNode value,
                                          String actor, Set<String> groups,
                                          JsonNode previousValue) {
        JsonNode cfg = configOf(component, ComponentTypes.APPROVAL_CHECKLIST);
        if (cfg == null || value == null || !value.isArray()) {
            return null;
        }
        JsonNode steps = cfg.get("steps");
        if (steps == null || !steps.isArray() || steps.isEmpty()) {
            return null;
        }
        Set<String> known = new HashSet<>();
        Set<String> required = new HashSet<>();
        Map<String, String> assignees = new java.util.HashMap<>();
        for (JsonNode step : steps) {
            known.add(text(step, "id"));
            if (step.path("required").asBoolean(false)) {
                required.add(text(step, "id"));
            }
            String assignee = text(step, "assignee");
            if (assignee != null && !assignee.isBlank()) {
                assignees.put(text(step, "id"), assignee.trim());
            }
        }
        // Bước đã tích ở bản đã lưu: giữ nguyên dấu người tích, người
        // nộp sau không bị ép assignee lại nếu không đổi trạng thái.
        Map<String, JsonNode> previous = new java.util.HashMap<>();
        if (previousValue != null && previousValue.isArray()) {
            for (JsonNode item : previousValue) {
                String id = text(item, "stepId");
                if (id != null) {
                    previous.put(id, item);
                }
            }
        }
        boolean hasActor = actor != null && !actor.isBlank()
                && !FormDefaults.SYSTEM_ACTOR.equals(actor);
        boolean requireNote = cfg.path("requireNote").asBoolean(false);
        Set<String> seen = new HashSet<>();
        Set<String> checked = new HashSet<>();
        ArrayNode out = MAPPER.createArrayNode();
        for (JsonNode item : value) {
            if (item == null || !item.isObject()) {
                return null;
            }
            for (Map.Entry<String, JsonNode> entry : item.properties()) {
                if (!Set.of("stepId", "checked", "note", "checkedBy",
                        "checkedAt").contains(entry.getKey())) {
                    return null;
                }
            }
            String stepId = text(item, "stepId");
            JsonNode checkedNode = item.get("checked");
            if (stepId == null || !known.contains(stepId)
                    || !seen.add(stepId) || checkedNode == null
                    || !checkedNode.isBoolean()) {
                return null;
            }
            String note = text(item, "note");
            if (item.hasNonNull("note")
                    && (note == null || note.length() > 1000)) {
                return null;
            }
            if (requireNote && checkedNode.asBoolean()
                    && (note == null || note.isBlank())) {
                return null;
            }
            boolean isChecked = checkedNode.asBoolean();
            JsonNode before = previous.get(stepId);
            boolean unchanged = before != null
                    && before.path("checked").asBoolean(false) == isChecked
                    && java.util.Objects.equals(
                            text(before, "note") == null ? null
                                    : text(before, "note").trim(),
                            note == null || note.isBlank() ? null
                                    : note.trim());
            String assignee = assignees.get(stepId);
            if (isChecked && !unchanged && hasActor
                    && assignee != null
                    && !assignee.equals(actor)
                    && !groups.contains(assignee)) {
                // Chỉ người/nhóm được giao bước mới tích được bước đó.
                return null;
            }
            if (isChecked) {
                checked.add(stepId);
            }
            ObjectNode outItem = MAPPER.createObjectNode();
            outItem.put("stepId", stepId);
            outItem.put("checked", isChecked);
            if (note != null && !note.isBlank()) {
                outItem.put("note", note.trim());
            }
            if (isChecked && unchanged && before != null
                    && text(before, "checkedBy") != null) {
                outItem.put("checkedBy", text(before, "checkedBy"));
                if (text(before, "checkedAt") != null) {
                    outItem.put("checkedAt", text(before, "checkedAt"));
                }
            } else if (isChecked && hasActor) {
                // Đóng dấu server: checkedBy/checkedAt client gửi bị
                // ghi đè, không mạo được người tích.
                outItem.put("checkedBy", actor);
                outItem.put("checkedAt",
                        java.time.Instant.now().toString());
            }
            out.add(outItem);
        }
        return checked.containsAll(required) ? out : null;
    }

    private static JsonNode checkImport(JsonNode component, JsonNode value) {
        JsonNode cfg = configOf(component, ComponentTypes.IMPORT_WIZARD);
        if (cfg == null || value == null || !value.isObject()) {
            return null;
        }
        for (Map.Entry<String, JsonNode> entry : value.properties()) {
            if (!Set.of("fileName", "totalRows", "validRows", "errorRows",
                    "mapping", "status", "rows")
                    .contains(entry.getKey())) {
                return null;
            }
        }
        // Kết quả tính lại từ rows nộp lên; counts/status client khai
        // bị bỏ qua (ghi đè), thiếu rows là từ chối fail-closed.
        JsonNode rowsNode = value.get("rows");
        int maxRows = cfg.path("maxRows").isIntegralNumber()
                ? Math.min(cfg.path("maxRows").asInt(), 10000) : 1000;
        if (rowsNode == null || !rowsNode.isArray()
                || rowsNode.size() > maxRows) {
            return null;
        }
        ArrayNode rows = MAPPER.createArrayNode();
        long totalChars = 0;
        for (JsonNode row : rowsNode) {
            if (row == null || !row.isObject() || row.size() > 100) {
                return null;
            }
            ObjectNode cleanRow = MAPPER.createObjectNode();
            for (Map.Entry<String, JsonNode> cell : row.properties()) {
                if (cell.getKey().isBlank()
                        || cell.getKey().length() > 255
                        || !cell.getValue().isString()
                        || cell.getValue().asString().length() > 2000) {
                    return null;
                }
                totalChars += cell.getValue().asString().length();
                if (totalChars > 2_000_000) {
                    return null;
                }
                cleanRow.put(cell.getKey(),
                        cell.getValue().asString().trim());
            }
            rows.add(cleanRow);
        }
        long total = rows.size();
        JsonNode mapping = value.get("mapping");
        if (mapping == null || !mapping.isObject()) {
            return null;
        }
        Set<String> fields = importFields(cfg, new java.util.ArrayList<>(),
                false);
        ObjectNode outMapping = MAPPER.createObjectNode();
        for (Map.Entry<String, JsonNode> entry : mapping.properties()) {
            if (!fields.contains(entry.getKey())
                    || !entry.getValue().isString()
                    || entry.getValue().asString().isBlank()
                    || entry.getValue().asString().length() > 255) {
                return null;
            }
            outMapping.put(entry.getKey(),
                    entry.getValue().asString().trim());
        }
        JsonNode configFields = cfg.get("fields");
        if (configFields != null && configFields.isArray()) {
            for (JsonNode field : configFields) {
                if (field.path("required").asBoolean(false)
                        && !outMapping.has(text(field, "name"))) {
                    return null;
                }
            }
        }
        long error = 0;
        JsonNode requiredFields = cfg.get("fields");
        for (JsonNode row : rows) {
            boolean rowError = false;
            if (requiredFields != null && requiredFields.isArray()) {
                for (JsonNode field : requiredFields) {
                    if (!field.path("required").asBoolean(false)) {
                        continue;
                    }
                    String column = text(outMapping, text(field, "name"));
                    String cell = column == null ? null
                            : text(row, column);
                    if (cell == null || cell.isBlank()) {
                        rowError = true;
                    }
                }
            }
            if (rowError) {
                error += 1;
            }
        }
        long valid = total - error;
        String status = total == 0 || valid == 0 ? "invalid"
                : error > 0 ? "partial" : "ready";
        if ("invalid".equals(status)) {
            return null;
        }
        if ("partial".equals(status)
                && !cfg.path("allowErrors").asBoolean(false)) {
            return null;
        }
        ObjectNode out = MAPPER.createObjectNode();
        String fileName = text(value, "fileName");
        if (value.hasNonNull("fileName")
                && (fileName == null || fileName.length() > 255)) {
            return null;
        }
        if (fileName != null && !fileName.isBlank()) {
            out.put("fileName", fileName.trim());
        }
        out.put("totalRows", total);
        out.put("validRows", valid);
        out.put("errorRows", error);
        out.set("mapping", outMapping);
        out.set("rows", rows);
        out.put("status", status);
        return out;
    }

}
