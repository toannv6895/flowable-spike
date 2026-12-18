package com.example.spike.hub.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.domain.HubException;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import org.springframework.stereotype.Component;

/**
 * Shared Hub plumbing: tenant mapping, paging, date bounds, variable
 * sanitising and the audit wrapper every write action goes through
 * (SUCCESS and FAILURE both recorded, category HUB).
 *
 * <p>Tenant rule mirrors the rest of the spike: the API tenant
 * {@code default} is the blank engine tenant, any other tenant matches
 * the engine tenant id exactly. Another tenant's row is always 404.
 */
@Component
public class HubSupport {

    private final UnifiedAuditService audit;

    public HubSupport(UnifiedAuditService audit) {
        this.audit = audit;
    }

    public String tenant(FormAccessControl.Identity identity) {
        return identity.effectiveTenant();
    }

    public boolean isDefaultTenant(String tenant) {
        return tenant == null || tenant.isBlank()
                || HubConstants.DEFAULT_TENANT.equals(tenant);
    }

    /** Engine tenant id, or null for the default (blank) tenant. */
    public String engineTenantId(String tenant) {
        return isDefaultTenant(tenant) ? null : tenant;
    }

    public boolean matchesTenant(String tenant, String engineTenantId) {
        if (isDefaultTenant(tenant)) {
            return engineTenantId == null || engineTenantId.isBlank();
        }
        return tenant.equals(engineTenantId);
    }

    public String effectiveTenant(String engineTenantId) {
        return engineTenantId == null || engineTenantId.isBlank()
                ? HubConstants.DEFAULT_TENANT : engineTenantId;
    }

    /**
     * Run a write action with audit on both outcomes. The failure row
     * is written before rethrowing so a rejected guard (for example a
     * deployment delete blocked by running instances) still leaves a
     * trace; the audit service itself never breaks the action.
     */
    public <T> T audited(FormAccessControl.Identity identity, String action,
                         String resourceType, String resourceId,
                         String detail, Supplier<T> work) {
        try {
            T result = work.get();
            audit.record(tenant(identity), AuditDefaults.HUB, action,
                    identity.userId(), resourceType, resourceId,
                    AuditDefaults.SUCCESS, detail);
            return result;
        } catch (RuntimeException e) {
            audit.record(tenant(identity), AuditDefaults.HUB, action,
                    identity.userId(), resourceType, resourceId,
                    AuditDefaults.FAILURE,
                    (detail == null ? "" : detail + " ")
                            + "error=" + e.getMessage());
            throw e;
        }
    }

    public void auditView(FormAccessControl.Identity identity, String action,
                          String resourceType, String resourceId) {
        audit.record(tenant(identity), AuditDefaults.HUB, action,
                identity.userId(), resourceType, resourceId,
                AuditDefaults.SUCCESS, null);
    }

    public Map<String, Object> page(List<Map<String, Object>> all,
                                    int page, int perPage) {
        int size = perPage <= 0 ? HubConstants.DEFAULT_PAGE_SIZE
                : Math.min(perPage, HubConstants.MAX_PAGE_SIZE);
        int index = Math.max(0, page);
        int from = Math.min(index * size, all.size());
        int to = Math.min(from + size, all.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", new ArrayList<>(all.subList(from, to)));
        body.put("total", all.size());
        body.put("page", index);
        body.put("perPage", size);
        return body;
    }

    /** ISO instant or date-only bound; {@code end} makes date-only inclusive. */
    public Instant parseBound(String value, boolean end) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            return Instant.parse(text);
        } catch (RuntimeException ignored) {
            // fall through to date-only
        }
        try {
            LocalDate date = LocalDate.parse(text);
            return (end ? date.plusDays(1) : date)
                    .atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (RuntimeException e) {
            throw HubException.invalid("Invalid date: " + value);
        }
    }

    public boolean inRange(Instant time, Instant from, Instant to) {
        if (time == null) {
            return from == null && to == null;
        }
        return (from == null || !time.isBefore(from))
                && (to == null || time.isBefore(to));
    }

    public boolean matchesQuery(String query, String... fields) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String needle = query.trim().toLowerCase();
        for (String field : fields) {
            if (field != null && field.toLowerCase().contains(needle)) {
                return true;
            }
        }
        return false;
    }

    public String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }

    public String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    /** Scalar-safe variable view: no binary, capped text, sorted keys. */
    public Map<String, Object> variablesView(Map<String, Object> variables) {
        Map<String, Object> view = new LinkedHashMap<>();
        if (variables == null) {
            return view;
        }
        variables.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .limit(HubConstants.MAX_VARIABLES)
                .forEach(entry -> view.put(entry.getKey(),
                        variableValue(entry.getValue())));
        return view;
    }

    private Object variableValue(Object value) {
        if (value == null || value instanceof Number
                || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Date date) {
            return iso(date);
        }
        if (value instanceof byte[] bytes) {
            return "<binary " + bytes.length + " bytes>";
        }
        String text = String.valueOf(value);
        return text.length() > HubConstants.MAX_VARIABLE_TEXT
                ? text.substring(0, HubConstants.MAX_VARIABLE_TEXT) + "…"
                : text;
    }

    public Map<String, Object> map(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}
