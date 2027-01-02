package com.example.spike.recordstore.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.TemplateErrorCodes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Chuyển {@code definitions.json} của gói template (hợp đồng giàu
 * của lát C: cột bảng, trường chi tiết, event nối bảng→chi tiết,
 * Excel trên bảng, KPI/chart) sang schema Biểu mẫu/Trang mẫu hiện
 * có + field {@code recordBinding} của lát A để publish thật khi
 * cài gói (core-define integrator 2026-12-24).
 *
 * <p>Ánh xạ giữ nguyên element hiện có: bảng→{@code datatable}
 * view {@code list} (giữ {@code excelMode} trực tiếp trên bảng,
 * runtime hiện nút Xuất/Nhập Excel trên thanh công cụ của bảng),
 * chi tiết→{@code scopeDetail}/{@code masterDetail} view
 * {@code detail}, nút hành động→{@code button} view {@code action}
 * (giữ {@code actionKey}), nút in→{@code button} view
 * {@code print}, lịch sử→{@code list} view {@code history}, KPI số
 * dư→{@code record} view {@code balances}, chart báo
 * cáo→{@code record} view {@code report}.
 *
 * <p>Field giàu mang đủ sang bản publish (lát A còn lại
 * 2026-12-24): {@code columns}/{@code searchFields}/
 * {@code selectionVariable}/{@code pageSize}/{@code showTotal}/
 * {@code selectable} của bảng, {@code fields}/{@code mode} của chi
 * tiết, {@code limit} của lịch sử, {@code inputs} của nút hành
 * động, {@code field} của số dư nằm trong {@code recordBinding};
 * {@code confirm}/{@code events}/{@code excelMode}/{@code variant}/
 * cột cấp element nằm trên element; {@code valueSource} giữ cả
 * {@code refreshOn}. Chọn dòng trên bảng ghi id vào
 * {@code selectionVariable} nên chi tiết/nút kề bên đọc cùng biến
 * tự nạp theo. Key lạ trong element/binding/valueSource/events bị
 * chặn tường minh thay vì rơi lặng thành cấu hình chết (kế hoạch
 * define §4.2); hình dạng chi tiết do validator form/page kiểm lúc
 * publish.
 */
final class TemplateScreenConverter {

    /** Key element của hợp đồng gói được mang sang bản publish. */
    private static final Set<String> COMPONENT_KEYS = Set.of(
            "id", "type", "label", "span", "variant", "chartType",
            "href", "columns", "confirm", "events", "excelMode",
            "recordBinding", "valueSource", "actionKey", "reportKey",
            "printTemplateKey", "variable", "required", "disabled",
            "validations",
            // Container + input cấu hình giàu của element hiện có
            // (tabs/panel/accordion/wizard/modal/subform/splitter,
            // lookup/select/currency/dateRange/file...): mang nguyên
            // trạng, validator form/page kiểm hình dạng lúc publish.
            "tabs", "tabConfig", "sections", "steps", "components",
            "datasource", "lookup", "currency", "dateRange", "masked",
            "textConfig", "dataPreset",
            "tagbox", "treeSelect", "accept", "maxSize", "multiple",
            "maxFiles", "minFiles", "previewType", "placeholder",
            "tooltip", "description", "visibleWhen",
            "permissionGroups", "repeat", "grid", "src", "fileIds",
            "allocationPanel",
            "height", "imageFit", "previewable", "detailComponents",
            "triggerLabel", "offset");

    /** Field giàu trong recordBinding được mang sang nguyên trạng. */
    private static final List<String> BINDING_FIELDS = List.of(
            "typeKey", "recordIdVariable", "recordId", "field",
            "columns", "searchFields", "selectionVariable", "pageSize",
            "showTotal", "selectable", "fields", "mode", "limit",
            "inputs",
            // Kanban/timeline (lát D): cột theo trạng thái + nguồn
            // hợp nhất mang nguyên trạng, validator form/page kiểm
            // hình dạng lúc publish.
            "titleField", "cardFields", "sumField", "statusOrder",
            "statusLabels", "sources",
            // Bảng liên quan lọc theo bản ghi neo (vd tab 360):
            // {field, valueVariable} mang nguyên trạng.
            "filter");

    private static final Set<String> BINDING_KEYS = Set.of(
            "view", "typeKey", "recordIdVariable", "recordId", "field",
            "columns", "searchFields", "selectionVariable", "pageSize",
            "showTotal", "selectable", "fields", "mode", "limit",
            "inputs", "actionKey", "reportKey", "printTemplateKey",
            "titleField", "cardFields", "sumField", "statusOrder",
            "statusLabels", "sources", "filter");

    private static final Set<String> VALUE_SOURCE_KEYS = Set.of(
            "kind", "value", "variable", "expression", "typeKey",
            "recordIdVariable", "recordId", "field", "refreshOn",
            "source", "sourceType", "sourceKey");

    private static final Set<String> EVENT_KEYS = Set.of(
            "onRowSelect", "onActionDone", "onRecordSaved");

    private static final Set<String> REFRESH_TRIGGERS = Set.of(
            "rowSelect", "actionDone", "recordSaved");

    private static final Set<String> EXCEL_MODES = Set.of(
            "export", "import", "both");

    private final ObjectMapper mapper = new ObjectMapper();

    List<TemplatePackage.ScreenDefinition> convert(JsonNode root) {
        if (root == null || !root.isObject()
                || root.path("contractVersion").asInt(0) != 1
                || !root.path("definitions").isArray()) {
            throw invalid("definitions.json phải là hợp đồng "
                    + "contractVersion 1 với mảng definitions");
        }
        List<TemplatePackage.ScreenDefinition> out = new ArrayList<>();
        for (JsonNode definition : root.get("definitions")) {
            out.add(convertDefinition(definition));
        }
        return out;
    }

    private TemplatePackage.ScreenDefinition convertDefinition(
            JsonNode definition) {
        String key = text(definition, "key");
        String modelType = text(definition, "modelType");
        JsonNode schema = definition.get("schema");
        if (key == null || key.isBlank() || schema == null
                || !schema.isObject()
                || !("form".equals(modelType)
                        || "page".equals(modelType))
                || !key.equals(text(schema, "key"))
                || !modelType.equals(text(schema, "modelType"))) {
            throw invalid("Định nghĩa màn hình trong gói thiếu "
                    + "key/modelType form|page hoặc schema lệch key");
        }
        ObjectNode published = mapper.createObjectNode();
        published.put("key", key);
        published.set("name", schema.hasNonNull("name")
                ? schema.get("name").deepCopy()
                : definition.path("name").deepCopy());
        published.put("modelType", modelType);
        published.put("schemaVersion",
                schema.path("schemaVersion").asInt(2));
        published.put("expressionSemanticsVersion",
                schema.path("expressionSemanticsVersion").asInt(2));
        published.set("outcomes", schema.hasNonNull("outcomes")
                ? schema.get("outcomes").deepCopy()
                : mapper.createArrayNode());
        ArrayNode components = published.putArray("components");
        for (JsonNode component : schema.path("components")) {
            convertComponent(key, component, components);
        }
        Map<String, String> labels = new LinkedHashMap<>();
        JsonNode name = definition.get("name");
        if (name != null && name.isObject()) {
            name.properties().forEach(entry -> {
                if (entry.getValue().isTextual()) {
                    labels.put(entry.getKey(),
                            entry.getValue().asText());
                }
            });
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> schemaMap = mapper.convertValue(published,
                Map.class);
        return new TemplatePackage.ScreenDefinition(key, modelType,
                labels, schemaMap);
    }

    private void convertComponent(String screenKey, JsonNode component,
                                  ArrayNode out) {
        String type = text(component, "type");
        checkKeys(screenKey, component, COMPONENT_KEYS, "element");
        checkExcelMode(screenKey, component);
        checkEvents(screenKey, component);
        checkValueSource(screenKey, component);
        JsonNode binding = component.get("recordBinding");
        boolean hasBinding = binding != null && binding.isObject();
        if (hasBinding) {
            checkKeys(screenKey, binding, BINDING_KEYS,
                    "recordBinding");
        }
        switch (type == null ? "" : type) {
            case "heading", "label", "divider" ->
                    out.add(base(component, type));
            case "datatable" -> {
                ObjectNode table = base(component, "datatable");
                table.set("recordBinding",
                        binding("list", component, binding));
                out.add(table);
            }
            case "scopeDetail", "masterDetail" -> {
                ObjectNode detail = base(component, type);
                detail.set("recordBinding",
                        binding("detail", component, binding));
                out.add(detail);
            }
            case "list" -> {
                ObjectNode history = base(component, "list");
                history.set("recordBinding",
                        binding("history", component, binding));
                out.add(history);
            }
            case "actionButton", "work-action" -> {
                ObjectNode button = base(component, "button");
                button.set("recordBinding",
                        binding("action", component, binding));
                out.add(button);
            }
            case "button", "link" -> {
                ObjectNode button = base(component, type);
                if (hasBinding) {
                    String view = text(binding, "view");
                    if (view == null
                            && text(component, "printTemplateKey")
                                    != null) {
                        view = "print";
                    }
                    button.set("recordBinding", binding(
                            view == null ? "action" : view,
                            component, binding));
                }
                out.add(button);
            }
            case "allocationPanel" -> {
                // Element phân bổ/giữ chỗ: cấu hình bind pool/demand/
                // nhóm đối chiếu mang nguyên trạng, runtime gọi API
                // allocation thật (ADR-0014 + lát dọc 1).
                ObjectNode panel = base(component, "allocationPanel");
                if (component.hasNonNull("allocationPanel")) {
                    panel.set("allocationPanel",
                            component.get("allocationPanel").deepCopy());
                }
                out.add(panel);
            }
            case "kpi" -> {
                ObjectNode balances = base(component, "record");
                balances.set("recordBinding",
                        binding("balances", component, binding));
                out.add(balances);
            }
            case "chart" -> {
                ObjectNode report = base(component, "record");
                report.set("recordBinding",
                        binding("report", component, binding));
                out.add(report);
            }
            case "record" -> {
                ObjectNode record = base(component, "record");
                String view = hasBinding ? text(binding, "view") : null;
                record.set("recordBinding", binding(
                        view == null ? "list" : view, component,
                        binding));
                out.add(record);
            }
            case "tabs", "panel", "accordion", "wizard", "modal",
                    "subform", "splitter" -> {
                if (hasBinding) {
                    throw invalid("Màn hình " + screenKey
                            + ": container " + type
                            + " không mang recordBinding");
                }
                out.add(container(screenKey, component, type));
            }
            default -> {
                if (hasBinding) {
                    throw invalid("Màn hình " + screenKey
                            + ": element " + type
                            + " mang recordBinding chưa có ánh xạ "
                            + "sang schema hiện có");
                }
                out.add(input(component, type));
            }
        }
    }

    /**
     * Container element hiện có: component con chuyển đệ quy cùng
     * luật (kể cả bảng/chi tiết/nút mang recordBinding trong tab),
     * nhãn/khoá tab/mục giữ nguyên; key lạ trong tab/mục bị chặn
     * như key lạ cấp element.
     */
    private ObjectNode container(String screenKey, JsonNode component,
                                 String type) {
        ObjectNode out = base(component, type);
        for (String field : List.of("tabConfig", "triggerLabel",
                "variable", "required", "disabled", "repeat", "grid",
                "detailComponents")) {
            if (component.hasNonNull(field)) {
                out.set(field, component.get(field).deepCopy());
            }
        }
        if (component.hasNonNull("components")) {
            ArrayNode children = out.putArray("components");
            for (JsonNode child : component.get("components")) {
                convertComponent(screenKey, child, children);
            }
        }
        for (String groupField : List.of("tabs", "sections", "steps")) {
            if (!component.hasNonNull(groupField)) {
                continue;
            }
            ArrayNode groups = out.putArray(groupField);
            for (JsonNode group : component.get(groupField)) {
                checkKeys(screenKey, group, Set.of("key", "label",
                        "components", "badgeText", "badgeVariable",
                        "permissionGroups", "closable", "visibleWhen",
                        "enabledWhen", "disabled"),
                        groupField + "[]");
                ObjectNode groupOut = mapper.createObjectNode();
                for (String field : List.of("key", "label", "badgeText",
                        "badgeVariable", "permissionGroups", "closable",
                        "visibleWhen", "enabledWhen", "disabled")) {
                    if (group.hasNonNull(field)) {
                        groupOut.set(field,
                                group.get(field).deepCopy());
                    }
                }
                ArrayNode children = groupOut.putArray("components");
                for (JsonNode child : group.path("components")) {
                    convertComponent(screenKey, child, children);
                }
                groups.add(groupOut);
            }
        }
        return out;
    }

    /** excelMode ở lại trên bảng; giá trị lạ chặn ngay tại loader. */
    private void checkExcelMode(String screenKey, JsonNode component) {
        JsonNode mode = component.get("excelMode");
        if (mode == null || mode.isNull()) {
            return;
        }
        if (!mode.isTextual() || !EXCEL_MODES.contains(mode.asText())) {
            throw invalid("Màn hình " + screenKey
                    + ": excelMode không hợp lệ: " + mode);
        }
    }

    /** events chỉ nhận ba móc nối element đã chốt. */
    private void checkEvents(String screenKey, JsonNode component) {
        JsonNode events = component.get("events");
        if (events == null || events.isNull()) {
            return;
        }
        if (!events.isObject()) {
            throw invalid("Màn hình " + screenKey
                    + ": events phải là object");
        }
        checkKeys(screenKey, events, EVENT_KEYS, "events");
    }

    /** valueSource giữ refreshOn; móc làm mới lạ bị chặn. */
    private void checkValueSource(String screenKey,
                                  JsonNode component) {
        JsonNode source = component.get("valueSource");
        if (source == null || source.isNull()) {
            return;
        }
        if (!source.isObject()) {
            throw invalid("Màn hình " + screenKey
                    + ": valueSource phải là object");
        }
        checkKeys(screenKey, source, VALUE_SOURCE_KEYS, "valueSource");
        JsonNode refreshOn = source.get("refreshOn");
        if (refreshOn == null || refreshOn.isNull()) {
            return;
        }
        if (!refreshOn.isArray()) {
            throw invalid("Màn hình " + screenKey
                    + ": refreshOn phải là mảng");
        }
        for (JsonNode trigger : refreshOn) {
            if (!trigger.isTextual()
                    || !REFRESH_TRIGGERS.contains(trigger.asText())) {
                throw invalid("Màn hình " + screenKey
                        + ": refreshOn không hợp lệ: " + trigger);
            }
        }
    }

    private void checkKeys(String screenKey, JsonNode node,
                           Set<String> allowed, String where) {
        node.properties().forEach(entry -> {
            if (!allowed.contains(entry.getKey())) {
                throw invalid("Màn hình " + screenKey + ": " + where
                        + " có field chưa có ánh xạ sang schema hiện "
                        + "có: " + entry.getKey());
            }
        });
    }

    /**
     * Field chung mọi element: id/type/label/span cộng cấu hình
     * trình bày của hợp đồng giàu (variant/chartType/href/cột cấp
     * element/confirm/events/excelMode/valueSource nguyên trạng).
     */
    private ObjectNode base(JsonNode component, String type) {
        ObjectNode out = mapper.createObjectNode();
        out.put("id", text(component, "id"));
        out.put("type", type);
        for (String field : List.of("label", "span", "variant",
                "chartType", "href", "columns", "confirm", "events",
                "excelMode", "valueSource", "placeholder", "tooltip",
                "description", "visibleWhen", "permissionGroups",
                "offset")) {
            if (component.hasNonNull(field)) {
                out.set(field, component.get(field).deepCopy());
            }
        }
        return out;
    }

    /**
     * Input field thật: giữ biến + regex + nguồn giá trị + cấu hình
     * riêng của element hiện có (datasource lookup/select, currency,
     * dateRange, file...) nguyên trạng cho validator/runtime.
     */
    private ObjectNode input(JsonNode component, String type) {
        ObjectNode out = base(component, type);
        for (String field : List.of("variable", "required",
                "disabled", "validations", "datasource", "lookup",
                "currency", "dateRange", "masked", "tagbox",
                "textConfig", "dataPreset",
                "treeSelect", "accept", "maxSize", "multiple",
                "maxFiles", "minFiles", "previewType", "src",
                "fileIds", "height", "imageFit", "previewable")) {
            if (component.hasNonNull(field)) {
                out.set(field, component.get(field).deepCopy());
            }
        }
        return out;
    }

    /**
     * Binding schema A + field giàu: view, tham chiếu model và cấu
     * hình trình bày (cột/tìm kiếm/chọn dòng/trường chi tiết/limit/
     * inputs/field số dư) mang nguyên trạng. actionKey/reportKey/
     * printTemplateKey của hợp đồng C nằm trên element, schema A nằm
     * trong binding — gom về một chỗ tại đây.
     */
    private ObjectNode binding(String view, JsonNode component,
                               JsonNode binding) {
        ObjectNode out = mapper.createObjectNode();
        out.put("view", view);
        if (binding != null && binding.isObject()) {
            for (String field : BINDING_FIELDS) {
                if (binding.hasNonNull(field)) {
                    out.set(field, binding.get(field).deepCopy());
                }
            }
        }
        putText(out, "actionKey", firstText(
                text(component, "actionKey"),
                binding == null ? null : text(binding, "actionKey")));
        putText(out, "reportKey", firstText(
                text(component, "reportKey"),
                binding == null ? null : text(binding, "reportKey")));
        putText(out, "printTemplateKey", firstText(
                text(component, "printTemplateKey"),
                binding == null ? null
                        : text(binding, "printTemplateKey")));
        return out;
    }

    private static void putText(ObjectNode out, String field,
                                String value) {
        if (value != null && !value.isBlank()) {
            out.put(field, value);
        }
    }

    private static String firstText(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual()
                ? value.asText() : null;
    }

    private static RecordStoreException invalid(String message) {
        return new RecordStoreException(TemplateErrorCodes.INVALID,
                message);
    }
}
