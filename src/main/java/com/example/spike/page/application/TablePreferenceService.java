package com.example.spike.page.application;

import java.time.Instant;
import java.util.Set;

import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageException;
import com.example.spike.page.infrastructure.persistence.TablePreferenceEntity;
import com.example.spike.page.infrastructure.persistence.TablePreferenceRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-user datatable preferences: column configuration (order/visible)
 * and favorite views (name + columns + sort + keyword + column filters).
 * Tenant-scoped; a user only ever reads/writes their own row. The JSON
 * shape is validated shallowly (object, bounded size, known keys with
 * bounded arrays) — column names are matched client-side against the
 * schema, unknown names are ignored there.
 */
@Service
public class TablePreferenceService {

    private static final int MAX_JSON_LENGTH = 20000;
    private static final int MAX_FAVORITES = 20;
    private static final Set<String> KEYS = Set.of("columns", "favorites");

    private final TablePreferenceRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TablePreferenceService(TablePreferenceRepository repository) {
        this.repository = repository;
    }

    public JsonNode get(String tenantId, String userId, String scopeKey,
                        String componentId) {
        validateKeys(scopeKey, componentId);
        return repository
                .findByTenantIdAndUserIdAndScopeKeyAndComponentId(
                        tenantId, userId, scopeKey, componentId)
                .map(entity -> parse(entity.getPreferenceJson()))
                .orElseGet(objectMapper::createObjectNode);
    }

    @Transactional
    public JsonNode put(String tenantId, String userId, String scopeKey,
                        String componentId, JsonNode preference) {
        validateKeys(scopeKey, componentId);
        validatePreference(preference);
        String json = preference == null ? "{}" : preference.toString();
        Instant now = Instant.now();
        TablePreferenceEntity entity = repository
                .findByTenantIdAndUserIdAndScopeKeyAndComponentId(
                        tenantId, userId, scopeKey, componentId)
                .orElseGet(() -> new TablePreferenceEntity(
                        tenantId, userId, scopeKey, componentId, json, now));
        entity.update(json, now);
        repository.save(entity);
        return parse(json);
    }

    @Transactional
    public void delete(String tenantId, String userId, String scopeKey,
                       String componentId) {
        validateKeys(scopeKey, componentId);
        repository.findByTenantIdAndUserIdAndScopeKeyAndComponentId(
                        tenantId, userId, scopeKey, componentId)
                .ifPresent(repository::delete);
    }

    private JsonNode parse(String json) {
        try {
            JsonNode node = objectMapper.readTree(json == null ? "{}" : json);
            return node != null && node.isObject()
                    ? node : objectMapper.createObjectNode();
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private void validateKeys(String scopeKey, String componentId) {
        if (scopeKey == null || !scopeKey.matches("[A-Za-z0-9_.-]{1,128}")
                || componentId == null
                || !componentId.matches("[A-Za-z0-9_.-]{1,128}")) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Invalid table preference scope/component");
        }
    }

    private void validatePreference(JsonNode preference) {
        if (preference == null || preference.isNull()) {
            return;
        }
        if (!preference.isObject()
                || preference.toString().length() > MAX_JSON_LENGTH) {
            throw invalid("preference must be a bounded JSON object");
        }
        preference.properties().forEach(entry -> {
            if (!KEYS.contains(entry.getKey())) {
                throw invalid("Unknown preference key " + entry.getKey());
            }
        });
        JsonNode favorites = preference.get("favorites");
        if (favorites != null && !favorites.isNull()) {
            if (!favorites.isArray() || favorites.size() > MAX_FAVORITES) {
                throw invalid("favorites must be an array of at most "
                        + MAX_FAVORITES);
            }
            for (JsonNode favorite : favorites) {
                JsonNode name = favorite == null ? null : favorite.get("name");
                if (name == null || !name.isString() || name.asString().isBlank()
                        || name.asString().length() > 80) {
                    throw invalid("each favorite requires a name (<=80 chars)");
                }
            }
        }
        JsonNode columns = preference.get("columns");
        if (columns != null && !columns.isNull() && !columns.isObject()) {
            throw invalid("columns must be an object {order, visible}");
        }
    }

    private PageException invalid(String message) {
        return new PageException(ErrorCodes.DEFINITION_INVALID, 400, message);
    }
}
