package com.example.spike.form.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.domain.GridTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Cooperative row presence / soft lock for grid editing (Q2 S8):
 * shared store in the database (multi-node safe), heartbeat every
 * {@link GridTypes#PRESENCE_HEARTBEAT_SECONDS}s, holder expires
 * after {@link GridTypes#PRESENCE_TTL_SECONDS}s without a
 * heartbeat (3 missed beats) and is released automatically.
 * Holder granularity is the row. Presence never blocks saving;
 * the optimistic version check (409) remains the correctness guard.
 * API shape unchanged from the in-memory version, plus
 * {@code heartbeatSeconds}.
 */
@Service
public class GridPresenceService {

    private final JdbcTemplate jdbc;
    private volatile boolean tableReady;

    public GridPresenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private void ensureTable() {
        if (tableReady) {
            return;
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS grid_presence ("
                + "tenant_id VARCHAR(255) NOT NULL, "
                + "definition_key VARCHAR(255) NOT NULL, "
                + "row_id VARCHAR(255) NOT NULL, "
                + "user_id VARCHAR(255) NOT NULL, "
                + "mode VARCHAR(32) NOT NULL, "
                + "expires_at TIMESTAMP NOT NULL, "
                + "PRIMARY KEY (tenant_id, definition_key, row_id, user_id))");
        tableReady = true;
    }

    /** Heartbeat: claim/refresh presence on one row. Returns holders. */
    public Map<String, Object> heartbeat(String userId, String tenantId,
                                         JsonNode body) {
        String definitionKey = requireText(body, "definitionKey");
        String rowId = requireText(body, "rowId");
        String mode = GridRowValues.text(body, "mode");
        if (mode == null || mode.isBlank()) {
            mode = "editing";
        }
        if (!"editing".equals(mode) && !"viewing".equals(mode)) {
            throw GridRowValues.invalid("presence mode must be editing or viewing");
        }
        ensureTable();
        purgeExpired();
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM grid_presence", Long.class);
        if (count != null && count >= GridTypes.MAX_PRESENCE_ENTRIES) {
            throw GridRowValues.tooLarge("presence registry is full");
        }
        Instant expiresAt = Instant.now()
                .plusSeconds(GridTypes.PRESENCE_TTL_SECONDS);
        int updated = jdbc.update(
                "UPDATE grid_presence SET mode = ?, expires_at = ? "
                        + "WHERE tenant_id = ? AND definition_key = ? "
                        + "AND row_id = ? AND user_id = ?",
                mode, Timestamp.from(expiresAt), tenantId, definitionKey,
                rowId, userId);
        if (updated == 0) {
            try {
                jdbc.update("INSERT INTO grid_presence (tenant_id, "
                                + "definition_key, row_id, user_id, mode, "
                                + "expires_at) VALUES (?, ?, ?, ?, ?, ?)",
                        tenantId, definitionKey, rowId, userId, mode,
                        Timestamp.from(expiresAt));
            } catch (org.springframework.dao.DuplicateKeyException race) {
                jdbc.update("UPDATE grid_presence SET mode = ?, "
                                + "expires_at = ? WHERE tenant_id = ? "
                                + "AND definition_key = ? AND row_id = ? "
                                + "AND user_id = ?",
                        mode, Timestamp.from(expiresAt), tenantId,
                        definitionKey, rowId, userId);
            }
        }
        return holders(tenantId, definitionKey, rowId, userId);
    }

    /** Who else holds rows right now (caller excluded). */
    public Map<String, Object> list(String userId, String tenantId,
                                    JsonNode body) {
        String definitionKey = requireText(body, "definitionKey");
        JsonNode rowNode = body == null ? null : body.get("rowId");
        String rowId = rowNode == null || rowNode.isNull()
                ? null : requireText(body, "rowId");
        ensureTable();
        purgeExpired();
        return holders(tenantId, definitionKey, rowId, userId);
    }

    public Map<String, Object> release(String userId, String tenantId,
                                       JsonNode body) {
        String definitionKey = requireText(body, "definitionKey");
        String rowId = requireText(body, "rowId");
        ensureTable();
        jdbc.update("DELETE FROM grid_presence WHERE tenant_id = ? "
                        + "AND definition_key = ? AND row_id = ? "
                        + "AND user_id = ?",
                tenantId, definitionKey, rowId, userId);
        return holders(tenantId, definitionKey, rowId, userId);
    }

    private Map<String, Object> holders(String tenantId, String definitionKey,
                                        String rowId, String caller) {
        String sql = "SELECT row_id, user_id, mode, expires_at "
                + "FROM grid_presence WHERE tenant_id = ? "
                + "AND definition_key = ? AND user_id <> ? "
                + "AND expires_at > ?"
                + (rowId == null ? "" : " AND row_id = ?")
                + " ORDER BY user_id, row_id";
        List<Object> params = new java.util.ArrayList<>(List.of(tenantId,
                definitionKey, caller, Timestamp.from(Instant.now())));
        if (rowId != null) {
            params.add(rowId);
        }
        ArrayNode holders = GridRowValues.MAPPER.createArrayNode();
        jdbc.query(sql, rs -> {
            ObjectNode holder = holders.addObject();
            holder.put("rowId", rs.getString("row_id"));
            holder.put("userId", rs.getString("user_id"));
            holder.put("mode", rs.getString("mode"));
            holder.put("expiresAt",
                    rs.getTimestamp("expires_at").toInstant().toString());
        }, params.toArray());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("definitionKey", definitionKey);
        if (rowId != null) {
            out.put("rowId", rowId);
        }
        out.put("holders", holders);
        out.put("ttlSeconds", GridTypes.PRESENCE_TTL_SECONDS);
        out.put("heartbeatSeconds", GridTypes.PRESENCE_HEARTBEAT_SECONDS);
        return out;
    }

    private void purgeExpired() {
        jdbc.update("DELETE FROM grid_presence WHERE expires_at <= ?",
                Timestamp.from(Instant.now()));
    }

    private String requireText(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        String value = node == null || node.isNull() ? null : node.asString();
        if (value == null || value.isBlank() || value.length() > 200) {
            throw GridRowValues.invalid(field + " is required");
        }
        return value.trim();
    }
}
