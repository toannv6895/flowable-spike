package com.example.spike.recordstore.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * view {@code list} (+ nút {@code button} view Excel khi gói khai
 * {@code excelMode}), chi tiết→{@code scopeDetail}/{@code masterDetail}
 * view {@code detail}, nút hành động→{@code button} view
 * {@code action} (giữ {@code actionKey}), nút in→{@code button}
 * view {@code print}, lịch sử→{@code list} view {@code history},
 * KPI số dư→{@code record} view {@code balances}, chart báo
 * cáo→{@code record} view {@code report}. Input giữ
 * {@code valueSource} (bỏ {@code refreshOn}) + {@code validations}
 * (regex) nguyên trạng.
 *
 * <p>Phần schema A chưa có field tương ứng nên <b>không</b> mang
 * sang bản publish (PARTIAL, ghi rõ ở báo cáo integrator + kế
 * hoạch define §7): {@code columns}/{@code searchFields}/
 * {@code selectionVariable}/{@code pageSize}/{@code showTotal}/
 * {@code selectable} của bảng (bảng bản ghi tự có cột/tìm kiếm/
 * phân trang), {@code fields}/{@code mode} của chi tiết,
 * {@code limit} của lịch sử, {@code inputs}/{@code confirm} của
 * nút hành động (lấy từ định nghĩa hành động lúc chạy),
 * {@code events} nối element và {@code refreshOn}. Hệ quả: chọn
 * dòng trên bảng chưa tự nạp id vào chi tiết/nút kề bên; mở bản
 * ghi từ bảng vẫn xem được chi tiết trong chính bảng.
 */
final class TemplateScreenConverter {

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
        JsonNode binding = component.get("recordBinding");
        boolean hasBinding = binding != null && binding.isObject();
        switch (type == null ? "" : type) {
            case "heading", "label", "divider" ->
                    out.add(base(component, type));
            case "datatable" -> {
                ObjectNode table = base(component, "datatable");
                table.set("recordBinding",
                        binding("list", component, binding));
                out.add(table);
                addExcelButtons(component, binding, out);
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

    /** Nút Excel riêng cạnh bảng: excelMode của gói thành view. */
    private void addExcelButtons(JsonNode component, JsonNode binding,
                                 ArrayNode out) {
        String mode = text(component, "excelMode");
        if (mode == null) {
            return;
        }
        if ("export".equals(mode) || "both".equals(mode)) {
            out.add(excelButton(component, binding, "excelExport",
                    "ExcelExport", "Xuất Excel", "Export Excel"));
        }
        if ("import".equals(mode) || "both".equals(mode)) {
            out.add(excelButton(component, binding, "excelImport",
                    "ExcelImport", "Nhập Excel", "Import Excel"));
        }
        if (!List.of("export", "import", "both").contains(mode)) {
            throw invalid("excelMode không hợp lệ: " + mode);
        }
    }

    private ObjectNode excelButton(JsonNode component, JsonNode binding,
                                   String view, String suffix,
                                   String vi, String en) {
        ObjectNode button = mapper.createObjectNode();
        button.put("id", text(component, "id") + suffix);
        button.put("type", "button");
        ObjectNode label = button.putObject("label");
        label.put("vi", vi);
        label.put("en", en);
        button.put("span", 4);
        button.set("recordBinding", binding(view, component, binding));
        return button;
    }

    /** Field chung mọi element: id/type/label/span. */
    private ObjectNode base(JsonNode component, String type) {
        ObjectNode out = mapper.createObjectNode();
        out.put("id", text(component, "id"));
        out.put("type", type);
        if (component.hasNonNull("label")) {
            out.set("label", component.get("label").deepCopy());
        }
        if (component.hasNonNull("span")) {
            out.set("span", component.get("span").deepCopy());
        }
        return out;
    }

    /** Input field thật: giữ biến + regex + nguồn giá trị. */
    private ObjectNode input(JsonNode component, String type) {
        ObjectNode out = base(component, type);
        for (String field : List.of("variable", "required",
                "disabled", "validations")) {
            if (component.hasNonNull(field)) {
                out.set(field, component.get(field).deepCopy());
            }
        }
        JsonNode source = component.get("valueSource");
        if (source != null && source.isObject()) {
            ObjectNode clean = ((ObjectNode) source).deepCopy();
            clean.remove("refreshOn");
            out.set("valueSource", clean);
        }
        return out;
    }

    /**
     * Binding schema A: chỉ view + tham chiếu model. actionKey/
     * reportKey/printTemplateKey của hợp đồng C nằm trên element,
     * schema A nằm trong binding — gom về một chỗ tại đây.
     */
    private ObjectNode binding(String view, JsonNode component,
                               JsonNode binding) {
        ObjectNode out = mapper.createObjectNode();
        out.put("view", view);
        putText(out, "typeKey",
                binding == null ? null : text(binding, "typeKey"));
        putText(out, "recordIdVariable", binding == null ? null
                : text(binding, "recordIdVariable"));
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
