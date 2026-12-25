package com.example.spike.form.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.form.domain.GridTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Cooperative row presence / soft lock for grid editing: a client
 * heartbeats while a row is open for edit; other clients see who
 * holds it. Entries expire after {@link GridTypes#PRESENCE_TTL_SECONDS}
 * without a heartbeat, so a crashed tab never locks a row forever.
 * This is a presence contract, not a hard lock: the optimistic
 * version check on save remains the correctness guard.
 *
 * <p>Known partial: state is in-memory per node. A multi-node
 * deployment needs the same contract backed by the database or a
 * shared store; the API shape does not change.
 */
@Service
public class GridPresenceService {

    private record Entry(String tenantId, String definitionKey, String rowId,
                         String userId, String mode, Instant expiresAt) {
    }

    private final ConcurrentHashMap<String, Entry> entries =
            new ConcurrentHashMap<>();

    private String key(String tenantId, String definitionKey, String rowId,
                       String userId) {
        return tenantId + "\n" + definitionKey + "\n" + rowId + "\n" + userId;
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
        purgeExpired();
        if (entries.size() >= GridTypes.MAX_PRESENCE_ENTRIES) {
            throw GridRowValues.tooLarge("presence registry is full");
        }
        entries.put(key(tenantId, definitionKey, rowId, userId),
                new Entry(tenantId, definitionKey, rowId, userId, mode,
                        Instant.now().plusSeconds(GridTypes.PRESENCE_TTL_SECONDS)));
        return holders(tenantId, definitionKey, rowId, userId);
    }

    /**
     * Who else holds rows right now (caller excluded). With rowId:
     * that row only. Without rowId: every holder of the definition
     * (grid page poll, one call instead of one per row); each holder
     * then carries its rowId.
     */
    public Map<String, Object> list(String userId, String tenantId, JsonNode body) {
        String definitionKey = requireText(body, "definitionKey");
        JsonNode rowNode = body == null ? null : body.get("rowId");
        String rowId = rowNode == null || rowNode.isNull()
                ? null : requireText(body, "rowId");
        purgeExpired();
        return holders(tenantId, definitionKey, rowId, userId);
    }

    public Map<String, Object> release(String userId, String tenantId,
                                       JsonNode body) {
        String definitionKey = requireText(body, "definitionKey");
        String rowId = requireText(body, "rowId");
        entries.remove(key(tenantId, definitionKey, rowId, userId));
        return holders(tenantId, definitionKey, rowId, userId);
    }

    private Map<String, Object> holders(String tenantId, String definitionKey,
                                        String rowId, String caller) {
        ArrayNode holders = GridRowValues.MAPPER.createArrayNode();
        List<Entry> sorted = new ArrayList<>(entries.values());
        sorted.sort((a, b) -> a.userId().compareTo(b.userId()));
        for (Entry entry : sorted) {
            if (entry.tenantId().equals(tenantId)
                    && entry.definitionKey().equals(definitionKey)
                    && (rowId == null || entry.rowId().equals(rowId))
                    && !entry.userId().equals(caller)) {
                ObjectNode holder = holders.addObject();
                holder.put("rowId", entry.rowId());
                holder.put("userId", entry.userId());
                holder.put("mode", entry.mode());
                holder.put("expiresAt", entry.expiresAt().toString());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("definitionKey", definitionKey);
        if (rowId != null) {
            out.put("rowId", rowId);
        }
        out.put("holders", holders);
        out.put("ttlSeconds", GridTypes.PRESENCE_TTL_SECONDS);
        return out;
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        entries.values().removeIf(e -> e.expiresAt().isBefore(now));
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
