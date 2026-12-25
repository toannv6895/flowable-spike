package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Hợp đồng template definition mẫu (lát C define-integration):
 * {@code definitions.json} trong mỗi gói là Biểu mẫu/Trang mẫu dựng
 * bằng element hiện có + field binding bản ghi
 * (docs/core-generic/define-integration-plan.md §3), trạng thái
 * {@code pending-runtime} chờ lát A/B nối schema/validator/renderer.
 *
 * <p>Test này kiểm JSON hợp lệ và mọi tham chiếu nội gói đúng
 * (loại/trường/cột/hành động/inputs/báo cáo/mẫu in/trường movement,
 * regex biên dịch được, nối biến chọn dòng → đích), đồng thời
 * khẳng định loader/cài template hiện tại không đổi: loader chỉ
 * đọc 7 file đã biết, {@code definitions.json} chưa được publish.
 */
class TemplateDefinitionsContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> EXISTING_TYPES = Set.of(
            "heading", "text", "number", "date", "textarea", "hidden",
            "datatable", "kpi", "scopeDetail", "masterDetail", "list",
            "chart", "button", "actionButton", "work-action", "record",
            // Element hiện có thêm cho gói giàu (CRM Pro): container
            // tabs + nhập liệu lookup/select/currency/dateRange/file.
            "tabs", "panel", "select", "lookup", "currency",
            "dateRange", "file", "switch",
            // Element nguồn hệ thống/custom trên placeholder Page
            // (gói finance-gl): Việc/Hồ sơ + Data Object/Service.
            "taskList", "caseList", "dataObjectSelect",
            "serviceModelSelect");
    private static final Set<String> PAGE_ONLY = Set.of(
            "datatable", "kpi", "scopeDetail", "record");
    private static final Set<String> EVENT_KINDS = Set.of(
            "script", "assign", "service", "event", "createInstance",
            "navigation", "reload", "recordAction");
    private static final Set<String> EXCEL_MODES = Set.of(
            "export", "import", "both");

    @Test
    void miniManagementDefinitionsMatchPackage() throws Exception {
        checkPackage("mini-management", 6, 5);
    }

    @Test
    void leaveRequestDefinitionsMatchPackage() throws Exception {
        checkPackage("leave-request", 3, 7);
    }

    @Test
    void crmDefinitionsMatchPackage() throws Exception {
        checkPackage("crm", 4, 4);
    }

    @Test
    void erpDefinitionsMatchPackage() throws Exception {
        checkPackage("erp", 32, 30);
    }

    @Test
    void crmProDefinitionsMatchPackage() throws Exception {
        checkPackage("crm-pro", 15, 29);
    }

    @Test
    void accountingDefinitionsMatchPackage() throws Exception {
        checkPackage("accounting", 10, 8);
    }

    @Test
    void financeGlDependsOnErpAndPlaceholderSources()
            throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String name : new String[] {"template.json", "types.json",
                "actions.json", "grants.json", "reports.json",
                "print-templates.json", "sample.json",
                "definitions.json", "surface-access.json",
                "approvals.json"}) {
            files.put(name, readText("finance-gl", name));
        }
        TemplatePackage loaded =
                new TemplatePackageLoader().load(files);
        assertEquals(10, loaded.types().size());
        assertEquals(21, loaded.actions().size());
        assertEquals(1, loaded.dependsOn().size());
        assertEquals("erp",
                loaded.dependsOn().get(0).templateKey());
        assertEquals("erp", loaded.summary().dependsOn().get(0)
                .templateKey());
        // Placeholder Page: field gắn nguồn hệ thống/custom ngay
        // trên element, không trang/element nguồn dữ liệu riêng.
        String definitions = files.get("definitions.json");
        for (String marker : new String[] {"finOverviewPage",
                "\"taskList\"", "\"caseList\"",
                "\"dictionary\"", "\"dataObject\"",
                "\"serviceRegistry\"", "fin_trial_balance",
                "erp_receivable_aging"}) {
            assertTrue(definitions.contains(marker), marker);
        }
        // Bút toán cân Nợ = Có + khoá kỳ + phân bổ nhiều hoá đơn
        // nằm trong hành động khai báo của gói.
        String actions = files.get("actions.json");
        for (String marker : new String[] {
                "fin_post_journal_entry", "totalDebit == $record.totalCredit",
                "period.status == 'OPEN'", "fin_allocate_receipt",
                "fin_allocate_payment", "fin_apply_offset",
                "fin_reconcile_statement"}) {
            assertTrue(actions.contains(marker), marker);
        }
    }

    @Test
    void hrOperationsDefinitionsMatchPackage() throws Exception {
        checkPackage("hr-operations", 15, 12);
    }

    @Test
    void caseManagementDefinitionsMatchPackage() throws Exception {
        checkPackage("case-management", 10, 11);
    }

    @Test
    void approvalProcessDefinitionsMatchPackage() throws Exception {
        checkPackage("approval-process", 5, 7);
    }

    @Test
    void warehouseOperationsDefinitionsMatchPackage()
            throws Exception {
        checkPackage("warehouse-operations", 16, 12);
    }

    @Test
    void bothPackagesCoverEveryBindingKind() throws Exception {
        Set<String> seen = new HashSet<>();
        for (String pkg : new String[] {"mini-management",
                "leave-request"}) {
            JsonNode root = readJson(pkg, "definitions.json");
            for (JsonNode definition : root.get("definitions")) {
                for (JsonNode component : definition.get("schema")
                        .get("components")) {
                    if (component.hasNonNull("excelMode")) {
                        seen.add("excel");
                    }
                    if (component.hasNonNull("reportKey")) {
                        seen.add("report");
                    }
                    if (component.hasNonNull("printTemplateKey")) {
                        seen.add("print");
                    }
                    if (component.hasNonNull("actionKey")) {
                        seen.add("action");
                    }
                    if ("datatable".equals(text(component, "type"))) {
                        seen.add("table");
                    }
                    if ("scopeDetail".equals(text(component, "type"))) {
                        seen.add("detail");
                    }
                    if ("list".equals(text(component, "type"))) {
                        seen.add("history");
                    }
                    JsonNode binding = component.get("recordBinding");
                    if (binding != null && binding.hasNonNull("field")) {
                        seen.add("balance");
                    }
                }
            }
        }
        assertEquals(Set.of("table", "detail", "action", "excel",
                "report", "print", "balance", "history"), seen);
    }

    private void checkPackage(String pkg, int typeCount,
                              int actionCount) throws Exception {
        // Loader/cài hiện tại không đổi dù gói có definitions.json.
        Map<String, String> files = new HashMap<>();
        for (String name : new String[] {"template.json", "types.json",
                "actions.json", "grants.json", "reports.json",
                "print-templates.json", "sample.json"}) {
            files.put(name, readText(pkg, name));
        }
        TemplatePackage loaded = new TemplatePackageLoader().load(files);
        assertEquals(typeCount, loaded.types().size(), pkg);
        assertEquals(actionCount, loaded.actions().size(), pkg);
        files.put("definitions.json", readText(pkg, "definitions.json"));
        TemplatePackage withDefinitions =
                new TemplatePackageLoader().load(files);
        assertEquals(loaded.types().size(),
                withDefinitions.types().size(), pkg);
        assertEquals(loaded.actions().size(),
                withDefinitions.actions().size(), pkg);
        assertEquals(loaded.reports().size(),
                withDefinitions.reports().size(), pkg);
        assertEquals(loaded.printTemplates().size(),
                withDefinitions.printTemplates().size(), pkg);

        Map<String, Set<String>> fieldsByType = new HashMap<>();
        Map<String, Set<String>> movementByType = new HashMap<>();
        Set<String> allFields = new HashSet<>();
        for (JsonNode type : readJson(pkg, "types.json")) {
            Set<String> fields = new HashSet<>();
            Set<String> movement = new HashSet<>();
            for (JsonNode field : type.get("fields")) {
                fields.add(text(field, "name"));
                if (field.hasNonNull("movement")) {
                    movement.add(text(field, "name"));
                }
            }
            fieldsByType.put(text(type, "typeKey"), fields);
            movementByType.put(text(type, "typeKey"), movement);
            allFields.addAll(fields);
        }
        Map<String, JsonNode> actions = indexBy(
                readJson(pkg, "actions.json"), "actionKey");
        Map<String, JsonNode> reports = indexBy(
                readJson(pkg, "reports.json"), "key");
        Map<String, JsonNode> prints = indexBy(
                readJson(pkg, "print-templates.json"), "key");

        JsonNode root = readJson(pkg, "definitions.json");
        assertEquals("runtime", text(root, "status"), pkg);
        assertEquals(1, root.get("contractVersion").asInt(), pkg);
        Set<String> definitionKeys = new HashSet<>();
        for (JsonNode definition : root.get("definitions")) {
            String key = text(definition, "key");
            assertTrue(definitionKeys.add(key), pkg + " trùng " + key);
            String modelType = text(definition, "modelType");
            assertTrue(Set.of("page", "form").contains(modelType),
                    pkg + " " + key);
            JsonNode schema = definition.get("schema");
            assertEquals(key, text(schema, "key"), pkg);
            assertEquals(modelType, text(schema, "modelType"), pkg);
            checkComponents(pkg, key, modelType, schema, fieldsByType,
                    movementByType, allFields, actions, reports, prints);
        }
        assertFalse(definitionKeys.isEmpty(), pkg);
    }

    private void checkComponents(String pkg, String definitionKey,
            String modelType, JsonNode schema,
            Map<String, Set<String>> fieldsByType,
            Map<String, Set<String>> movementByType,
            Set<String> allFields, Map<String, JsonNode> actions,
            Map<String, JsonNode> reports,
            Map<String, JsonNode> prints) {
        Set<String> ids = new HashSet<>();
        Set<String> selectionVariables = new HashSet<>();
        Set<String> hiddenVariables = new HashSet<>();
        java.util.List<JsonNode> flat = new java.util.ArrayList<>();
        flattenComponents(schema.get("components"), flat);
        for (JsonNode component : flat) {
            assertTrue(ids.add(text(component, "id")),
                    pkg + " " + definitionKey + " trùng id");
            JsonNode binding = component.get("recordBinding");
            if (binding != null
                    && binding.hasNonNull("selectionVariable")) {
                selectionVariables.add(
                        text(binding, "selectionVariable"));
            }
            if ("hidden".equals(text(component, "type"))) {
                hiddenVariables.add(text(component, "variable"));
            }
        }
        for (JsonNode component : flat) {
            String where = pkg + " " + definitionKey + " "
                    + text(component, "id");
            String type = text(component, "type");
            assertTrue(EXISTING_TYPES.contains(type),
                    where + " type ngoài element hiện có: " + type);
            if (PAGE_ONLY.contains(type)) {
                assertEquals("page", modelType, where);
            }
            checkValidations(component.get("validations"), where);
            checkEvents(component, ids, where);
            if (component.hasNonNull("excelMode")) {
                assertTrue(EXCEL_MODES.contains(
                        text(component, "excelMode")), where);
            }
            JsonNode binding = component.get("recordBinding");
            String typeKey = binding == null ? null
                    : text(binding, "typeKey");
            if (binding != null) {
                assertTrue(fieldsByType.containsKey(typeKey),
                        where + " typeKey ngoài gói: " + typeKey);
                checkBindingFields(binding, typeKey, fieldsByType,
                        movementByType, allFields, where);
                if (binding.hasNonNull("recordIdVariable")) {
                    String variable =
                            text(binding, "recordIdVariable");
                    assertTrue(selectionVariables.contains(variable)
                            || hiddenVariables.contains(variable),
                            where + " biến đích không được nối: "
                                    + variable);
                }
                checkActionInputs(binding, component, actions, where);
            }
            if (component.hasNonNull("actionKey")) {
                JsonNode action = actions.get(
                        text(component, "actionKey"));
                assertNotNull(action, where + " action ngoài gói");
                assertEquals(typeKey, text(action, "targetTypeKey"),
                        where);
            }
            if (component.hasNonNull("reportKey")) {
                JsonNode report = reports.get(
                        text(component, "reportKey"));
                assertNotNull(report, where + " report ngoài gói");
                assertEquals(typeKey, text(
                        report.get("definition"), "sourceTypeKey"),
                        where);
            }
            if (component.hasNonNull("printTemplateKey")) {
                JsonNode print = prints.get(
                        text(component, "printTemplateKey"));
                assertNotNull(print, where + " mẫu in ngoài gói");
                assertEquals(typeKey, text(
                        print.get("definition"), "typeKey"), where);
            }
            JsonNode valueSource = component.get("valueSource");
            if (valueSource != null) {
                assertEquals("recordField", text(valueSource, "kind"),
                        where);
                String sourceType = text(valueSource, "typeKey");
                assertTrue(fieldsByType.getOrDefault(sourceType,
                        Set.of()).contains(text(valueSource, "field")),
                        where + " valueSource.field ngoài loại");
                String variable =
                        text(valueSource, "recordIdVariable");
                assertTrue(selectionVariables.contains(variable)
                        || hiddenVariables.contains(variable),
                        where + " valueSource biến không được nối");
            }
            JsonNode columns = component.get("columns");
            if (columns != null) {
                for (JsonNode column : columns) {
                    assertTrue(allFields.contains(text(column, "name"))
                            || "status".equals(text(column, "name")),
                            where + " cột ngoài gói: "
                                    + text(column, "name"));
                }
            }
        }
    }

    /** Component trong container (tabs/panel/...) duyệt đệ quy. */
    private void flattenComponents(JsonNode components,
            java.util.List<JsonNode> out) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            out.add(component);
            flattenComponents(component.get("components"), out);
            for (String groupField : new String[] {"tabs",
                    "sections", "steps"}) {
                JsonNode groups = component.get(groupField);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        flattenComponents(group.get("components"),
                                out);
                    }
                }
            }
        }
    }

    private void checkBindingFields(JsonNode binding, String typeKey,
            Map<String, Set<String>> fieldsByType,
            Map<String, Set<String>> movementByType,
            Set<String> allFields, String where) {
        Set<String> fields = fieldsByType.get(typeKey);
        for (String listName : new String[] {"columns", "fields"}) {
            JsonNode list = binding.get(listName);
            if (list == null) {
                continue;
            }
            for (JsonNode item : list) {
                String name = text(item, "name");
                assertTrue(fields.contains(name)
                        || "status".equals(name),
                        where + " " + listName + " ngoài loại: " + name);
            }
        }
        JsonNode search = binding.get("searchFields");
        if (search != null) {
            for (JsonNode item : search) {
                assertTrue(fields.contains(item.asText()),
                        where + " searchField ngoài loại: "
                                + item.asText());
            }
        }
        if (binding.hasNonNull("field")) {
            assertTrue(movementByType.get(typeKey)
                    .contains(text(binding, "field")),
                    where + " field số dư không phải movement");
        }
        if (binding.hasNonNull("mode")) {
            assertTrue(Set.of("view", "edit", "create")
                    .contains(text(binding, "mode")), where);
        }
    }

    private void checkActionInputs(JsonNode binding, JsonNode component,
            Map<String, JsonNode> actions, String where) {
        JsonNode inputs = binding.get("inputs");
        if (inputs == null) {
            return;
        }
        JsonNode action = actions.get(text(component, "actionKey"));
        assertNotNull(action, where + " inputs không có action");
        Set<String> declared = new HashSet<>();
        for (JsonNode input : action.get("inputs")) {
            declared.add(text(input, "name"));
        }
        for (JsonNode input : inputs) {
            assertTrue(declared.contains(text(input, "name")),
                    where + " input ngoài định nghĩa hành động: "
                            + text(input, "name"));
            checkValidations(input.get("validations"), where);
        }
    }

    private void checkValidations(JsonNode validations, String where) {
        if (validations == null) {
            return;
        }
        for (JsonNode validation : validations) {
            if ("pattern".equals(text(validation, "type"))) {
                // Regex hỏng phải đỏ ở test/publish, không ở runtime.
                Pattern.compile(text(validation, "pattern"));
            }
        }
    }

    private void checkEvents(JsonNode component, Set<String> ids,
                             String where) {
        JsonNode events = component.get("events");
        if (events == null) {
            return;
        }
        events.forEach(eventList -> {
            for (JsonNode action : eventList) {
                assertTrue(EVENT_KINDS.contains(text(action, "kind")),
                        where + " event kind lạ");
                if ("reload".equals(text(action, "kind"))) {
                    assertTrue(ids.contains(
                            text(action, "targetComponentId")),
                            where + " reload trỏ component không có");
                }
            }
        });
    }

    private Map<String, JsonNode> indexBy(JsonNode array, String key) {
        Map<String, JsonNode> out = new HashMap<>();
        for (JsonNode item : array) {
            out.put(text(item, key), item);
        }
        return out;
    }

    private JsonNode readJson(String pkg, String name) throws Exception {
        return MAPPER.readTree(readText(pkg, name));
    }

    private String readText(String pkg, String name) throws Exception {
        String path = "/record-templates/" + pkg + "/" + name;
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertNotNull(in, "thiếu resource " + path);
            return new String(in.readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
