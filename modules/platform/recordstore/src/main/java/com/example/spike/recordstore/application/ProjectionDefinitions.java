package com.example.spike.recordstore.application;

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
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.domain.ProjectionPolicy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Đọc định nghĩa published hiện tại + chính sách chiếu + sàn quyền
 * mức loại cho lớp chiếu. Cùng luật với đường nóng: admin tenant
 * hoặc thuộc {@code allowedGroups}; rỗng = chỉ admin (fail-closed).
 * Tenant luôn lấy từ actor/sự kiện, không từ tham số người dùng.
 */
final class ProjectionDefinitions {

    static final String ADMIN_GROUP = "admin";

    private final ObjectMapper mapper = new ObjectMapper();

    ObjectMapper mapper() {
        return mapper;
    }

    static boolean isAdmin(ActorContext actor) {
        return actor.groups().contains(ADMIN_GROUP);
    }

    static boolean actorAllowed(ActorContext actor,
                                RecordTypeDefinition definition) {
        if (isAdmin(actor)) {
            return true;
        }
        return definition.safeAllowedGroups().stream()
                .anyMatch(actor.groups()::contains);
    }

    Optional<RecordTypeDefinition> latestPublished(Connection conn,
                                                   String tenantId,
                                                   String typeKey)
            throws SQLException {
        String sql = "SELECT version, definition_json::text,"
                + " allowed_groups::text FROM record_definition"
                + " WHERE tenant_id = ? AND type_key = ?"
                + " AND status = 'published'"
                + " ORDER BY version DESC LIMIT 1";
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

    Map<String, RecordTypeDefinition> allLatestPublished(Connection conn,
                                                         String tenantId)
            throws SQLException {
        String sql = "SELECT DISTINCT ON (type_key) type_key, version,"
                + " definition_json::text, allowed_groups::text"
                + " FROM record_definition WHERE tenant_id = ?"
                + " AND status = 'published'"
                + " ORDER BY type_key, version DESC";
        Map<String, RecordTypeDefinition> out = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    RecordTypeDefinition def = parse(tenantId,
                            rs.getString(1), rs.getInt(2), rs.getString(3),
                            rs.getString(4));
                    out.put(def.typeKey(), def);
                }
            }
        }
        return out;
    }

    /** Chính sách hiện tại; rỗng khi loại không còn định nghĩa. */
    Optional<ProjectionPolicy> policy(Connection conn, String tenantId,
                                      String typeKey) throws SQLException {
        Optional<RecordTypeDefinition> def =
                latestPublished(conn, tenantId, typeKey);
        if (def.isEmpty()) {
            return Optional.empty();
        }
        Map<String, RecordTypeDefinition> all =
                allLatestPublished(conn, tenantId);
        return Optional.of(ProjectionPolicy.of(def.get(), all::get));
    }

    Map<String, ProjectionPolicy> policies(Connection conn, String tenantId)
            throws SQLException {
        Map<String, RecordTypeDefinition> all =
                allLatestPublished(conn, tenantId);
        Map<String, ProjectionPolicy> out = new LinkedHashMap<>();
        all.forEach((typeKey, def) -> out.put(typeKey,
                ProjectionPolicy.of(def, all::get)));
        return out;
    }

    private RecordTypeDefinition parse(String tenantId, String typeKey,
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
                allowed = parseStringList(
                        root.get("allowedGroups").toString());
            }
            return new RecordTypeDefinition(tenantId, typeKey, version,
                    RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                    text(root, "dictionaryKey"), fields, allowed,
                    text(root, "initialStatus"),
                    text(root, "contentHash"), Map.of(), List.of());
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Định nghĩa loại " + typeKey + " không đọc được", e);
        }
    }

    // Parse tay như DefinitionRepository: biểu thức có hai dạng
    // (chuỗi trần hoặc object), Jackson trực tiếp sẽ khoá cứng.
    private FieldDef parseField(JsonNode node) {
        String kind = text(node, "kind");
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
        return new FieldDef(text(node, "name"), text(node, "typeRef"),
                kind == null ? FieldKind.SCALAR
                        : FieldKind.valueOf(kind.trim().toUpperCase()
                                .replace("CHILDCOLLECTION",
                                        "CHILD_COLLECTION")),
                bool(node, "required"), bool(node, "unique"),
                bool(node, "indexed"), bool(node, "searchable"),
                bool(node, "aggregatable"),
                expression(node.get("defaultExpression")),
                expression(node.get("computedExpression")),
                text(node, "pattern"), text(node, "minValue"),
                text(node, "maxValue"),
                expression(node.get("requiredWhen")),
                null, null, Map.of(),
                node.hasNonNull("order") ? node.get("order").asInt()
                        : null,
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

    private static boolean bool(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isBoolean() && value.asBoolean();
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            @SuppressWarnings("unchecked")
            List<String> values = mapper.convertValue(
                    mapper.readTree(json), List.class);
            return values == null ? List.of() : values;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }
}
