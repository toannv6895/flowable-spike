package com.example.spike.recordstore.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Một hình dạng grant duy nhất trong DB: canonical
 * {@link DataGrant} ({@code subjectKind/subjectKey/operations} enum
 * hoa/{@code fieldDefault/fieldOverrides}) — đúng hình dạng cổng
 * {@code DataAccessGate} đọc. Bề mặt HTTP quản trị dùng hình dạng
 * thân thiện ({@code subject{kind,key}}, operations thường,
 * {@code fields{default,overrides}}); lớp này dịch hai chiều tại
 * biên controller. Trước GĐ6 controller ghi thẳng hình dạng HTTP
 * vào {@code grants_json} còn cổng đọc {@code List<DataGrant>} nên
 * chính sách publish qua UI làm simulate/truy vấn vỡ
 * {@code DATA_POLICY_INVALID}; {@link #parseStored} đọc được cả hai
 * hình dạng để hàng cũ trong DB tự lành khi đọc.
 */
public final class DataGrantJson {

    private static final int MAX_GRANTS = 512;
    private static final int MAX_PREDICATE_LENGTH = 4_000;
    private static final Map<String, DataGrant.SubjectKind> SUBJECT_KINDS =
            Map.of("group", DataGrant.SubjectKind.GROUP,
                    "user", DataGrant.SubjectKind.USER,
                    "tenantrole", DataGrant.SubjectKind.TENANT_ROLE,
                    "automation", DataGrant.SubjectKind.AUTOMATION,
                    "agent", DataGrant.SubjectKind.AGENT);

    private DataGrantJson() {
    }

    /** Lỗi hình dạng grant; thông điệp nêu vị trí, không echo giá trị. */
    public static final class InvalidGrantException
            extends IllegalArgumentException {
        public InvalidGrantException(String message) {
            super(message);
        }
    }

    /** Đọc grants đã lưu: canonical hoặc hình dạng HTTP cũ. */
    public static List<DataGrant> parseStored(String json,
                                              ObjectMapper mapper) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode node = mapper.readTree(json);
        return parse(node, mapper);
    }

    /**
     * Parse mảng grant từ biên HTTP: nhận hình dạng HTTP và cả
     * canonical (client nội bộ/template), trả canonical.
     */
    public static List<DataGrant> parse(JsonNode grants,
                                        ObjectMapper mapper) {
        if (grants == null || !grants.isArray()) {
            throw new InvalidGrantException("grants phải là mảng");
        }
        if (grants.size() > MAX_GRANTS) {
            throw new InvalidGrantException(
                    "grants vượt trần " + MAX_GRANTS);
        }
        List<DataGrant> out = new ArrayList<>();
        for (int i = 0; i < grants.size(); i++) {
            out.add(parseOne(grants.get(i), i, mapper));
        }
        return List.copyOf(out);
    }

    private static DataGrant parseOne(JsonNode grant, int index,
                                      ObjectMapper mapper) {
        String at = "grants[" + index + "]";
        if (grant == null || !grant.isObject()) {
            throw new InvalidGrantException(at + " phải là object");
        }
        if (grant.has("subjectKind")) {
            try {
                DataGrant parsed = mapper.convertValue(grant,
                        DataGrant.class);
                if (parsed.subjectKind() == null
                        || blank(parsed.subjectKey())
                        || blank(parsed.typeKey())
                        || parsed.operations().isEmpty()) {
                    throw new InvalidGrantException(
                            at + " thiếu chủ thể/loại/thao tác");
                }
                return parsed;
            } catch (InvalidGrantException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new InvalidGrantException(
                        at + " không đúng hình dạng grant");
            }
        }
        JsonNode subject = grant.get("subject");
        String kindRaw = subject == null ? null : text(subject, "kind");
        String subjectKey = subject == null ? null : text(subject, "key");
        if (subject == null || !subject.isObject() || blank(kindRaw)
                || blank(subjectKey)) {
            throw new InvalidGrantException(at + ".subject không hợp lệ");
        }
        DataGrant.SubjectKind subjectKind = SUBJECT_KINDS.get(
                kindRaw.trim().toLowerCase(Locale.ROOT)
                        .replace("_", ""));
        if (subjectKind == null) {
            // orgUnit chưa là SubjectKind v1 (phạm vi đơn vị đi qua
            // thuộc tính chủ thể orgUnit trong predicate, gd5 §1):
            // chối tường minh thay vì lưu grant cổng không khớp ai.
            throw new InvalidGrantException(at
                    + ".subject.kind không hỗ trợ; phạm vi đơn vị dùng"
                    + " điều kiện thuộc tính orgUnit trong phạm vi hàng");
        }
        String typeKey = text(grant, "typeKey");
        if (blank(typeKey)) {
            throw new InvalidGrantException(at + ".typeKey trống");
        }
        Set<Operation> operations = new LinkedHashSet<>();
        JsonNode ops = grant.get("operations");
        if (ops == null || !ops.isArray() || ops.isEmpty()) {
            throw new InvalidGrantException(at + ".operations trống");
        }
        for (JsonNode op : ops) {
            if (!op.isTextual()) {
                throw new InvalidGrantException(
                        at + ".operations có thao tác lạ");
            }
            try {
                operations.add(Operation.valueOf(
                        op.asText().trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new InvalidGrantException(
                        at + ".operations có thao tác lạ");
            }
        }
        String predicate = null;
        JsonNode predicateNode = grant.get("rowPredicate");
        if (predicateNode != null && !predicateNode.isNull()) {
            predicate = predicateNode.isTextual()
                    ? predicateNode.asText()
                    : mapper.writeValueAsString(predicateNode);
            if (predicate.length() > MAX_PREDICATE_LENGTH) {
                throw new InvalidGrantException(
                        at + ".rowPredicate không hợp lệ");
            }
            if (predicate.isBlank()) {
                predicate = null;
            }
        }
        FieldAccess fieldDefault = FieldAccess.HIDDEN;
        Map<String, FieldAccess> overrides = new LinkedHashMap<>();
        JsonNode fields = grant.get("fields");
        if (fields != null && !fields.isNull()) {
            if (!fields.isObject()) {
                throw new InvalidGrantException(
                        at + ".fields phải là object");
            }
            fieldDefault = fieldAccess(text(fields, "default"),
                    at + ".fields.default", FieldAccess.HIDDEN);
            JsonNode overrideNode = fields.get("overrides");
            if (overrideNode != null && !overrideNode.isNull()) {
                if (!overrideNode.isObject()) {
                    throw new InvalidGrantException(
                            at + ".fields.overrides phải là object");
                }
                for (Map.Entry<String, JsonNode> entry
                        : overrideNode.properties()) {
                    overrides.put(entry.getKey(), fieldAccess(
                            entry.getValue().isTextual()
                                    ? entry.getValue().asText() : null,
                            at + ".fields.overrides", null));
                }
            }
        }
        Set<String> actions = new LinkedHashSet<>();
        JsonNode actionNode = grant.get("actions");
        if (actionNode != null && !actionNode.isNull()) {
            if (!actionNode.isArray()) {
                throw new InvalidGrantException(
                        at + ".actions phải là mảng");
            }
            for (JsonNode action : actionNode) {
                if (!action.isTextual() || blank(action.asText())) {
                    throw new InvalidGrantException(
                            at + ".actions có phần tử lạ");
                }
                actions.add(action.asText().trim());
            }
        }
        String source = text(grant, "source");
        return new DataGrant(subjectKind, subjectKey.trim(),
                typeKey.trim(), operations, predicate, fieldDefault,
                overrides, actions,
                source == null || source.isBlank() ? null
                        : source.trim());
    }

    /** Canonical -> hình dạng HTTP cho builder đọc lại. */
    public static ArrayNode toHttp(List<DataGrant> grants,
                                   ObjectMapper mapper) {
        ArrayNode out = mapper.createArrayNode();
        for (DataGrant grant : grants) {
            ObjectNode node = out.addObject();
            ObjectNode subject = node.putObject("subject");
            subject.put("kind", httpKind(grant.subjectKind()));
            subject.put("key", grant.subjectKey());
            node.put("typeKey", grant.typeKey());
            ArrayNode ops = node.putArray("operations");
            grant.operations().stream().map(Operation::name).sorted()
                    .forEach(op -> ops.add(
                            op.toLowerCase(Locale.ROOT)));
            if (grant.rowPredicate() == null) {
                node.putNull("rowPredicate");
            } else {
                node.put("rowPredicate", grant.rowPredicate());
            }
            ObjectNode fields = node.putObject("fields");
            fields.put("default", grant.fieldDefault().name()
                    .toLowerCase(Locale.ROOT));
            ObjectNode overrides = fields.putObject("overrides");
            grant.fieldOverrides().forEach((field, access) ->
                    overrides.put(field, access.name()
                            .toLowerCase(Locale.ROOT)));
            ArrayNode actions = node.putArray("actions");
            grant.actions().stream().sorted().forEach(actions::add);
            if (grant.source() == null) {
                node.putNull("source");
            } else {
                node.put("source", grant.source());
            }
        }
        return out;
    }

    /** Hình dạng lưu DB duy nhất (canonical DataGrant). */
    public static String toStoredJson(List<DataGrant> grants,
                                      ObjectMapper mapper) {
        return mapper.writeValueAsString(grants);
    }

    private static String httpKind(DataGrant.SubjectKind kind) {
        return switch (kind) {
            case GROUP -> "group";
            case USER -> "user";
            case TENANT_ROLE -> "tenantRole";
            case AUTOMATION -> "automation";
            case AGENT -> "agent";
        };
    }

    private static FieldAccess fieldAccess(String raw, String at,
                                           FieldAccess fallback) {
        if (blank(raw)) {
            if (fallback != null) {
                return fallback;
            }
            throw new InvalidGrantException(at + " không hợp lệ");
        }
        try {
            return FieldAccess.valueOf(
                    raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidGrantException(at + " không hợp lệ");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || !value.isTextual() ? null
                : value.asText();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
