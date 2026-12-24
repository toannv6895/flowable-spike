package com.example.spike.recordstore.infrastructure;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordConstraint;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Đọc định nghĩa đã publish trực tiếp từ {@code record_definition}
 * bằng JDBC thuần. Recordstore không gọi recordmodel service: lát C
 * sở hữu vòng đời draft/publish, lát D chỉ thi hành bản published.
 * Parse {@code definition_json} dung sai hai dạng biểu thức (chuỗi
 * trần hoặc object {@code {source, semanticsVersion, legacy}}) để
 * không khoá cứng hình dạng JSON nội bộ của recordmodel.
 */
final class DefinitionRepository {

    private final ObjectMapper mapper;

    DefinitionRepository(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    Optional<DefinitionSnapshot> latestPublished(Connection conn,
                                                 String tenantId,
                                                 String typeKey)
            throws SQLException {
        String sql = "SELECT version, definition_json::text, allowed_groups::text "
                + "FROM record_definition WHERE tenant_id = ? AND type_key = ? "
                + "AND status = 'published' ORDER BY version DESC LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setString(2, typeKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(parse(tenantId, typeKey, rs.getInt(1),
                        rs.getString(2), rs.getString(3)));
            }
        }
    }

    Optional<DefinitionSnapshot> publishedVersion(Connection conn,
                                                  String tenantId,
                                                  String typeKey,
                                                  int version)
            throws SQLException {
        String sql = "SELECT definition_json::text, allowed_groups::text "
                + "FROM record_definition WHERE tenant_id = ? AND type_key = ? "
                + "AND version = ? AND status IN ('published', 'retired')";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setString(2, typeKey);
            ps.setInt(3, version);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(parse(tenantId, typeKey, version,
                        rs.getString(1), rs.getString(2)));
            }
        }
    }

    /** Bản published mới nhất của mọi loại trong tenant (kiểm reference khi xoá). */
    List<DefinitionSnapshot> allLatestPublished(Connection conn, String tenantId)
            throws SQLException {
        String sql = "SELECT DISTINCT ON (type_key) type_key, version, "
                + "definition_json::text, allowed_groups::text "
                + "FROM record_definition WHERE tenant_id = ? "
                + "AND status = 'published' ORDER BY type_key, version DESC";
        List<DefinitionSnapshot> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(parse(tenantId, rs.getString(1), rs.getInt(2),
                            rs.getString(3), rs.getString(4)));
                }
            }
        }
        return out;
    }

    private DefinitionSnapshot parse(String tenantId, String typeKey,
                                     int version, String definitionJson,
                                     String allowedGroupsJson) {
        try {
            JsonNode root = mapper.readTree(definitionJson);
            List<FieldDef> fields = new ArrayList<>();
            JsonNode fieldsNode = root.get("fields");
            if (fieldsNode != null && fieldsNode.isArray()) {
                for (JsonNode node : fieldsNode) {
                    fields.add(parseField(node));
                }
            }
            List<String> allowed = parseStringList(allowedGroupsJson);
            if (allowed.isEmpty() && root.has("allowedGroups")) {
                allowed = parseStringList(root.get("allowedGroups").toString());
            }
            RecordTypeDefinition definition = new RecordTypeDefinition(
                    tenantId, typeKey, version,
                    RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                    text(root, "dictionaryKey"), fields, allowed,
                    text(root, "initialStatus"), text(root, "contentHash"),
                    parseLabels(root.get("labels")),
                    parseTransitions(root.get("transitions")),
                    parseConstraints(root.get("constraints")),
                    parseStringList(root.has("lockedStatuses")
                            ? root.get("lockedStatuses").toString()
                            : null));
            return new DefinitionSnapshot(definition);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Định nghĩa loại " + typeKey + " không đọc được", e);
        }
    }

    private FieldDef parseField(JsonNode node) {
        FieldDef.ReferenceDef reference = null;
        JsonNode refNode = node.get("reference");
        if (refNode != null && refNode.isObject()) {
            String onDelete = text(refNode, "onDelete");
            reference = new FieldDef.ReferenceDef(
                    text(refNode, "targetTypeKey"),
                    onDelete == null ? FieldDef.OnDeleteBehavior.BLOCK
                            : FieldDef.OnDeleteBehavior.valueOf(
                                    onDelete.trim().toUpperCase()
                                            .replace("CASCADESOFT", "CASCADE_SOFT")));
        }
        FieldDef.ChildDef child = null;
        JsonNode childNode = node.get("child");
        if (childNode != null && childNode.isObject()) {
            child = new FieldDef.ChildDef(text(childNode, "childTypeKey"),
                    text(childNode, "orderBy"));
        }
        String kind = text(node, "kind");
        FieldDef.MovementDef movement = null;
        JsonNode movementNode = node.get("movement");
        if (movementNode != null && movementNode.isObject()) {
            movement = new FieldDef.MovementDef(
                    movementNode.hasNonNull("scale")
                            ? movementNode.get("scale").asInt() : null,
                    text(movementNode, "minBalance"),
                    text(movementNode, "maxBalance"),
                    text(movementNode, "guard"),
                    text(movementNode, "guardMessage"),
                    text(movementNode, "allowGuardOverride"),
                    text(movementNode, "reversalGuard"));
        }
        FieldDef.RollupDef rollup = null;
        JsonNode rollupNode = node.get("rollup");
        if (rollupNode != null && rollupNode.isObject()) {
            rollup = new FieldDef.RollupDef(
                    text(rollupNode, "sourceKind"),
                    text(rollupNode, "sourceTypeKey"),
                    text(rollupNode, "referenceField"),
                    text(rollupNode, "childField"),
                    text(rollupNode, "relationKey"),
                    text(rollupNode, "function"),
                    text(rollupNode, "sourceField"),
                    text(rollupNode, "filter"),
                    rollupNode.hasNonNull("scale")
                            ? rollupNode.get("scale").asInt() : null);
        }
        return new FieldDef(
                text(node, "name"), text(node, "typeRef"),
                kind == null ? FieldKind.SCALAR
                        : FieldKind.valueOf(kind.trim().toUpperCase()
                                .replace("CHILDCOLLECTION", "CHILD_COLLECTION")),
                bool(node, "required"), bool(node, "unique"),
                bool(node, "indexed"), bool(node, "searchable"),
                bool(node, "aggregatable"),
                expression(node.get("defaultExpression")),
                expression(node.get("computedExpression")),
                text(node, "pattern"), text(node, "minValue"),
                text(node, "maxValue"),
                expression(node.get("requiredWhen")),
                reference, child, parseLabels(node.get("labels")),
                node.hasNonNull("order") ? node.get("order").asInt() : null,
                bool(node, "projectable"), bool(node, "sensitive"),
                movement, rollup);
    }

    private ExpressionSource expression(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return ExpressionSource.of(node.asText(), 2);
        }
        String source = text(node, "source");
        if (source == null || source.isBlank()) {
            return null;
        }
        int semantics = node.hasNonNull("semanticsVersion")
                ? node.get("semanticsVersion").asInt() : 2;
        return new ExpressionSource(source, text(node, "astHash"),
                semantics, bool(node, "legacy"));
    }

    private List<String> parseStringList(String json) throws Exception {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode node = mapper.readTree(json);
        List<String> out = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isTextual() && !item.asText().isBlank()) {
                    out.add(item.asText());
                }
            }
        }
        return out;
    }

    private List<StateTransition> parseTransitions(JsonNode node)
            throws Exception {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<StateTransition> out = new ArrayList<>();
        for (JsonNode item : node) {
            if (item != null && item.isObject()) {
                out.add(new StateTransition(
                        text(item, "name"),
                        parseStringList(item.has("fromStatuses")
                                ? item.get("fromStatuses").toString() : null),
                        text(item, "toStatus"),
                        text(item, "guardExpression"),
                        parseLabels(item.get("labels")),
                        parseStringList(item.has("callerGroups")
                                ? item.get("callerGroups").toString()
                                : null),
                        item.hasNonNull("actionOnly")
                                ? item.get("actionOnly").asBoolean()
                                : null));
            }
        }
        return out;
    }

    private List<RecordConstraint> parseConstraints(JsonNode node)
            throws Exception {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<RecordConstraint> out = new ArrayList<>();
        for (JsonNode item : node) {
            if (item != null && item.isObject()) {
                out.add(new RecordConstraint(
                        text(item, "name"), text(item, "kind"),
                        text(item, "expression"),
                        parseStringList(item.has("groupFields")
                                ? item.get("groupFields").toString()
                                : null),
                        text(item, "startField"),
                        text(item, "endField"),
                        parseStringList(item.has("statuses")
                                ? item.get("statuses").toString()
                                : null),
                        parseLabels(item.get("messages"))));
            }
        }
        return out;
    }

    private Map<String, String> parseLabels(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        node.properties().forEach(e -> {
            if (e.getValue().isTextual()) {
                out.put(e.getKey(), e.getValue().asText());
            }
        });
        return out;
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static boolean bool(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        return value != null && value.isBoolean() && value.booleanValue();
    }
}
