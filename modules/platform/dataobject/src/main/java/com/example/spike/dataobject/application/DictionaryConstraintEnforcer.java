package com.example.spike.dataobject.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.ErrorCodes;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Q2 B2 runtime enforcement of dictionary constraints that were
 * previously declared but ignored: unique (DB predicate, not a
 * full scan in memory), computed (client value stripped, server
 * derives), onDelete for reference fields (RESTRICT default,
 * CASCADE, SET_NULL, NO_ACTION). min/max/pattern/required/enum
 * live in the dictionary ValueValidator; indexed/searchable are
 * enforced in GridDataQueryService.
 */
@Component
public class DictionaryConstraintEnforcer {

    private final DataDictionaryService dictionaries;
    private final DataObjectDefinitionService definitions;
    private final JdbcTemplate jdbc;
    private volatile Boolean postgres;

    public DictionaryConstraintEnforcer(DataDictionaryService dictionaries,
                                        DataObjectDefinitionService definitions,
                                        JdbcTemplate jdbc) {
        this.dictionaries = dictionaries;
        this.definitions = definitions;
        this.jdbc = jdbc;
    }

    List<DataDictionaryDefinition.FieldDef> fields(String tenant,
                                                   DataObjectDefinition definition) {
        if (definition.dictionaryKey() == null || definition.typeName() == null) {
            return List.of();
        }
        try {
            var dictionary = dictionaries.getRequired(tenant,
                    definition.dictionaryKey());
            var type = dictionary.type(definition.typeName());
            return type == null ? List.of() : type.safeFields();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /**
     * Strip computed fields and check unique constraints.
     * {@code excludeId} is the row being updated (null on create).
     * Returns the data to store.
     */
    public JsonNode prepare(String tenant, DataObjectDefinition definition,
                            JsonNode data, Long excludeId) {
        var fields = fields(tenant, definition);
        if (fields.isEmpty() || data == null || !data.isObject()) {
            return data;
        }
        ObjectNode cleaned = (ObjectNode) data.deepCopy();
        for (var field : fields) {
            if (field.computedExpression() != null
                    && !field.computedExpression().isBlank()) {
                cleaned.remove(field.name());
            }
        }
        for (var field : fields) {
            if (!field.uniqueOrFalse()) {
                continue;
            }
            JsonNode value = cleaned.get(field.name());
            if (value == null || value.isNull()) {
                continue;
            }
            long duplicates = countByField(tenant, definition.key(),
                    field.name(), value.asString(), excludeId);
            if (duplicates > 0) {
                throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                        "Duplicate value for unique field " + field.name()
                                + " of " + definition.key());
            }
        }
        return cleaned;
    }

    private boolean postgres() {
        if (postgres == null) {
            try {
                String product = jdbc.execute((java.sql.Connection c) ->
                        c.getMetaData().getDatabaseProductName());
                postgres = product != null && product.toLowerCase(Locale.ROOT)
                        .contains("postgres");
            } catch (Exception e) {
                postgres = false;
            }
        }
        return postgres;
    }

    String jsonExpr(String field) {
        return postgres()
                ? "(data_json::jsonb #>> '{" + field.replace('.', ',') + "}')"
                : "JSON_VALUE(data_json, '$." + field + "')";
    }

    long countByField(String tenant, String definitionKey, String field,
                      String value, Long excludeId) {
        String sql = "SELECT COUNT(*) FROM do_instance WHERE tenant_id = ? "
                + "AND definition_key = ? AND " + jsonExpr(field) + " = ?"
                + (excludeId == null ? "" : " AND id <> ?");
        List<Object> params = new ArrayList<>(
                List.of(tenant, definitionKey, value));
        if (excludeId != null) {
            params.add(excludeId);
        }
        Long count = jdbc.queryForObject(sql, Long.class, params.toArray());
        return count == null ? 0 : count;
    }

    /**
     * onDelete enforcement before deleting an instance: scan other
     * definitions in the tenant whose dictionary fields reference
     * this definition (referenceType = definition key or type name).
     * RESTRICT (default) blocks, CASCADE deletes referencing rows,
     * SET_NULL clears the reference, NO_ACTION does nothing.
     * Legacy rows only; RECORD definitions enforce via recordstore.
     */
    public void beforeDelete(String tenant, DataObjectDefinition deleted,
                             List<String> deletedKeys) {
        for (DataObjectDefinition other : definitions.list(tenant)) {
            if (other.serviceBacked()) {
                continue;
            }
            for (var field : fields(tenant, other)) {
                if (field.referenceType() == null
                        || !(field.referenceType().equals(deleted.key())
                                || field.referenceType()
                                        .equals(deleted.typeName()))) {
                    continue;
                }
                String behavior = field.onDeleteBehavior() == null
                        ? "RESTRICT"
                        : field.onDeleteBehavior().trim()
                                .toUpperCase(Locale.ROOT);
                if ("NO_ACTION".equals(behavior)) {
                    continue;
                }
                List<Long> referencing = referencingIds(tenant, other.key(),
                        field.name(), deletedKeys);
                if (referencing.isEmpty()) {
                    continue;
                }
                switch (behavior) {
                    case "RESTRICT" -> throw new DataObjectException(
                            ErrorCodes.INSTANCE_INVALID, 409,
                            "Cannot delete " + deleted.key() + ": "
                                    + referencing.size() + " " + other.key()
                                    + " row(s) reference it via "
                                    + field.name() + " (onDelete RESTRICT)");
                    case "CASCADE" -> referencing.forEach(id -> jdbc.update(
                            "DELETE FROM do_instance WHERE tenant_id = ? "
                                    + "AND definition_key = ? AND id = ?",
                            tenant, other.key(), id));
                    case "SET_NULL" -> referencing.forEach(id -> clearField(
                            tenant, other.key(), id, field.name()));
                    default -> throw new DataObjectException(
                            ErrorCodes.INSTANCE_INVALID, 400,
                            "Unknown onDeleteBehavior " + behavior);
                }
            }
        }
    }

    private List<Long> referencingIds(String tenant, String definitionKey,
                                      String field, List<String> keys) {
        if (keys.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",",
                java.util.Collections.nCopies(keys.size(), "?"));
        List<Object> params = new ArrayList<>(List.of(tenant, definitionKey));
        params.addAll(keys);
        return jdbc.queryForList("SELECT id FROM do_instance WHERE tenant_id = ? "
                        + "AND definition_key = ? AND " + jsonExpr(field)
                        + " IN (" + placeholders + ")",
                Long.class, params.toArray());
    }

    private void clearField(String tenant, String definitionKey, long id,
                            String field) {
        List<String> rows = jdbc.queryForList(
                "SELECT data_json FROM do_instance WHERE tenant_id = ? "
                        + "AND definition_key = ? AND id = ?",
                String.class, tenant, definitionKey, id);
        if (rows.isEmpty()) {
            return;
        }
        try {
            var mapper = new tools.jackson.databind.ObjectMapper();
            JsonNode data = mapper.readTree(rows.get(0));
            if (data.isObject()) {
                ((ObjectNode) data).remove(field);
                jdbc.update("UPDATE do_instance SET data_json = ?, "
                                + "version = version + 1 WHERE tenant_id = ? "
                                + "AND definition_key = ? AND id = ?",
                        data.toString(), tenant, definitionKey, id);
            }
        } catch (Exception e) {
            throw new DataObjectException(ErrorCodes.DEFINITION_CORRUPT, 500,
                    "Stored instance data is corrupt");
        }
    }
}
