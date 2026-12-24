package com.example.spike.hub.application;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.hub.api.HubException;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.infrastructure.HubTenantVariableStore;
import com.example.spike.web.api.HeaderAccessService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Hub Tenant Variables [docs: tenant-scoped key/value config;
 * own-decision: contract details]. A sensitive value is
 * write-only: reads return {@code [redacted]}, audit never carries
 * the value, and a secret-looking key is forced sensitive even if
 * the caller forgets the flag. No runtime resolver reads these
 * variables yet (carry-over, stated plainly — setting one does
 * not change engine behaviour).
 */
@Service
public class HubTenantVariableService {

    static final Pattern KEY_PATTERN =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]{0,99}$");

    private final HubSupport support;
    private final HubTenantVariableStore store;
    private final ObjectMapper mapper = new ObjectMapper();

    public HubTenantVariableService(HubSupport support,
                                    HubTenantVariableStore store) {
        this.support = support;
        this.store = store;
    }

    public Map<String, Object> list(
            HeaderAccessService.Identity identity, String query,
            Integer page, Integer perPage) {
        String tenant = support.tenant(identity);
        HubPaging.Window window = HubPaging.window(page, perPage);
        List<Map<String, Object>> items = store
                .list(tenant, query, window.size(), window.offset())
                .stream().map(this::view).toList();
        return HubPaging.body(items, store.count(tenant, query),
                window, false);
    }

    public Map<String, Object> get(
            HeaderAccessService.Identity identity, String key) {
        String tenant = support.tenant(identity);
        requireValidKey(key);
        return store.find(tenant, key).map(this::view)
                .orElseThrow(() -> HubException.notFound(
                        "Tenant variable"));
    }

    public Map<String, Object> put(
            HeaderAccessService.Identity identity, String key,
            Object value, Boolean sensitive) {
        String tenant = support.tenant(identity);
        return support.audited(identity, "tenant-variable.set",
                HubConstants.RES_TENANT_VARIABLE, key,
                "key=" + safeKeyForAudit(key), () -> {
                    requireValidKey(key);
                    if (value == null) {
                        throw HubException.invalid(
                                "value is required");
                    }
                    String json;
                    try {
                        json = mapper.writeValueAsString(value);
                    } catch (RuntimeException e) {
                        throw HubException.invalid(
                                "value is not serialisable");
                    }
                    if (json.getBytes(StandardCharsets.UTF_8).length
                            > HubConstants
                                    .MAX_TENANT_VARIABLE_VALUE_BYTES) {
                        throw HubException.invalid(
                                "value exceeds 8KB");
                    }
                    boolean secret = Boolean.TRUE.equals(sensitive)
                            || HubSupport.isSecretKey(key);
                    store.upsert(tenant, key, json, secret,
                            identity.userId(), Instant.now());
                    return store.find(tenant, key).map(this::view)
                            .orElseThrow(() -> HubException
                                    .notFound("Tenant variable"));
                });
    }

    public Map<String, Object> delete(
            HeaderAccessService.Identity identity, String key) {
        String tenant = support.tenant(identity);
        return support.audited(identity, "tenant-variable.delete",
                HubConstants.RES_TENANT_VARIABLE, key,
                "key=" + safeKeyForAudit(key), () -> {
                    requireValidKey(key);
                    if (!store.delete(tenant, key)) {
                        throw HubException.notFound(
                                "Tenant variable");
                    }
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("key", key);
                    body.put("deleted", true);
                    return body;
                });
    }

    /** Search support: keys only, values never leave through
     * search (sensitive or not). */
    List<Map<String, Object>> searchKeys(String tenant, String query,
                                         int limit) {
        return store.list(tenant, query, limit, 0).stream()
                .map(row -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", row.key());
                    item.put("name", row.key());
                    item.put("status",
                            row.sensitive() ? "sensitive" : "plain");
                    item.put("createdAt", support.iso(row.updatedAt()));
                    return item;
                }).toList();
    }

    long searchCount(String tenant, String query) {
        return store.count(tenant, query);
    }

    private Map<String, Object> view(HubTenantVariableStore.Row row) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("key", row.key());
        body.put("value", row.sensitive() ? HubConstants.REDACTED
                : decode(row.valueJson()));
        body.put("sensitive", row.sensitive());
        body.put("updatedBy", row.updatedBy());
        body.put("updatedAt", support.iso(row.updatedAt()));
        return body;
    }

    private Object decode(String json) {
        try {
            return mapper.readValue(json, Object.class);
        } catch (RuntimeException e) {
            return json;
        }
    }

    static void requireValidKey(String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw HubException.invalid("key must match "
                    + "^[A-Za-z][A-Za-z0-9_.-]{0,99}$");
        }
    }

    /** Audit detail must not become a log-injection / value leak
     * channel through a hostile key. */
    private static String safeKeyForAudit(String key) {
        if (key == null) {
            return "";
        }
        String cleaned = key.replaceAll("[^A-Za-z0-9_.-]", "-");
        return cleaned.length() > 100
                ? cleaned.substring(0, 100) : cleaned;
    }
}
