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
import java.util.regex.Pattern;

import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.api.HubException;
import com.example.spike.audit.api.AuditDefaults;
import org.springframework.stereotype.Component;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.web.api.HeaderAccessService;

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

    // OWASP logging: session/cookie/private-key/auth-header names
    // are secrets too, not only password/token (wave1 adv-2).
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|passwd|pwd|secret|token|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key|authorization"
                    + "|auth[-_]?header|credential|session|cookie"
                    + "|bearer|refresh[-_]?token|jwt).*");

    private final AuditTrail audit;
    /** Per-boot salt so a version token never exposes a plain hash
     * of a (possibly secret) variable value; tokens from before a
     * restart simply conflict and the caller reloads. */
    private final String versionSalt =
            java.util.UUID.randomUUID().toString();

    public HubSupport(AuditTrail audit) {
        this.audit = audit;
    }

    public String tenant(HeaderAccessService.Identity identity) {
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
    public <T> T audited(HeaderAccessService.Identity identity, String action,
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
                            + "error=" + failureLabel(e));
            throw e;
        }
    }

    /** Audited write also placed on the instance scoped trail. */
    public <T> T auditedScoped(HeaderAccessService.Identity identity,
                               String action, String resourceType,
                               String resourceId, String detail,
                               String scopeType, String scopeId,
                               String auditType, String subType,
                               Supplier<T> work) {
        return auditedScoped(identity, action, resourceType, resourceId,
                detail, scopeType, scopeId, null, auditType, subType,
                work);
    }

    /**
     * As above, with a sub-scope (the task id when the trail scope is
     * its parent case/process) so the event is also retrievable via
     * {@code scopeType=task} (wave1b adversarial-1).
     */
    public <T> T auditedScoped(HeaderAccessService.Identity identity,
                               String action, String resourceType,
                               String resourceId, String detail,
                               String scopeType, String scopeId,
                               String subScopeId, String auditType,
                               String subType, Supplier<T> work) {
        try {
            T result = work.get();
            audit.record(AuditTrail.AuditEvent.user(
                    tenant(identity), AuditDefaults.HUB, action,
                    identity.userId(), resourceType, resourceId,
                    AuditDefaults.SUCCESS, detail)
                    .withScope(scopeType, scopeId, subScopeId, auditType,
                            subType));
            return result;
        } catch (RuntimeException e) {
            audit.record(AuditTrail.AuditEvent.user(
                    tenant(identity), AuditDefaults.HUB, action,
                    identity.userId(), resourceType, resourceId,
                    AuditDefaults.FAILURE,
                    (detail == null ? "" : detail + " ")
                            + "error=" + failureLabel(e))
                    .withScope(scopeType, scopeId, subScopeId, auditType,
                            subType));
            throw e;
        }
    }

    /** Rejected caller-invented action: unified audit only, under a
     * normalised action name, never on the scoped trail. The
     * attempted token is sanitised + truncated in the detail. */
    public void auditInvalidAction(HeaderAccessService.Identity identity,
                                   String kind, String verb) {
        String attempted = verb == null ? ""
                : verb.replaceAll("[^a-z0-9-]", "-");
        if (attempted.length() > 40) {
            attempted = attempted.substring(0, 40);
        }
        audit.record(tenant(identity), AuditDefaults.HUB,
                "instance.invalid", identity.userId(),
                HubConstants.RES_INSTANCE, null,
                AuditDefaults.FAILURE,
                "type=" + kind + " attempted=" + attempted);
    }

    public void auditView(HeaderAccessService.Identity identity, String action,
                          String resourceType, String resourceId) {
        audit.record(tenant(identity), AuditDefaults.HUB, action,
                identity.userId(), resourceType, resourceId,
                AuditDefaults.SUCCESS, null);
    }

    /** View audit placed on the owning scope trail with a human
     * detail (document name), so the audit detail can name the
     * object instead of showing blank resource/scope (adv-5). */
    public void auditViewScoped(HeaderAccessService.Identity identity,
                                String action, String resourceType,
                                String resourceId, String detail,
                                String scopeType, String scopeId) {
        audit.record(AuditTrail.AuditEvent.user(
                tenant(identity), AuditDefaults.HUB, action,
                identity.userId(), resourceType, resourceId,
                AuditDefaults.SUCCESS, detail)
                .withScope(scopeType, scopeId, null, "document",
                        "view"));
    }

    /**
     * Audit FAILURE detail stays human: only our own HubException
     * message (already sanitised) is recorded; engine/DB exception
     * text (definition ids, JDBC, stack hints) never reaches audit.
     */
    public static String failureLabel(RuntimeException e) {
        return e instanceof HubException hub
                ? hub.getMessage() : "operation failed";
    }

    public static boolean isSecretKey(String name) {
        return name != null && SECRET_KEY.matcher(name).matches();
    }

    /** One merge-cap source scan: the rows kept plus whether the
     * source held more rows than the cap (probed with cap+1). */
    public record Capped<T>(List<T> items, boolean truncated) {
    }

    /**
     * Trim a {@code cap + 1} probe fetch to the cap. Exactly
     * {@code cap} rows is not truncated; {@code cap + 1} proves at
     * least one row was left unscanned.
     */
    public static <T> Capped<T> capped(List<T> probed, int cap) {
        if (probed == null) {
            return new Capped<>(List.of(), false);
        }
        return probed.size() > cap
                ? new Capped<>(new ArrayList<>(probed.subList(0, cap)),
                        true)
                : new Capped<>(probed, false);
    }

    /** Stable error code for a bulk per-item failure, or null for a
     * non-Hub (engine/DB) failure whose raw message must not leak. */
    public static String failureCode(RuntimeException e) {
        return e instanceof HubException hub ? hub.getErrorCode() : null;
    }

    public Map<String, Object> page(List<Map<String, Object>> all,
                                    int page, int perPage) {
        return page(all, page, perPage, false, null);
    }

    /**
     * Paged list body. {@code total} counts the scanned rows only;
     * when a merge-cap source was truncated it is a lower bound and
     * the body says so ({@code truncated} +
     * {@code totalIsLowerBound} + {@code scanLimit} per source), so
     * no caller can present it as the real total (architect P0-3).
     */
    public Map<String, Object> page(List<Map<String, Object>> all,
                                    int page, int perPage,
                                    boolean truncated,
                                    Integer scanLimit) {
        int size = perPage <= 0 ? HubConstants.DEFAULT_PAGE_SIZE
                : Math.min(perPage, HubConstants.MAX_PAGE_SIZE);
        int index = Math.max(0, page);
        int from = (int) Math.min((long) index * size, all.size());
        int to = Math.min(from + size, all.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", new ArrayList<>(all.subList(from, to)));
        body.put("total", all.size());
        body.put("page", index);
        body.put("perPage", size);
        body.put("truncated", truncated);
        body.put("totalIsLowerBound", truncated);
        body.put("scanLimit", scanLimit);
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
                        isSecretKey(entry.getKey())
                                ? HubConstants.MASKED_VALUE
                                : variableValue(entry.getValue())));
        return view;
    }

    /** Names whose text value was capped for display. The UI must
     * not offer inline edit for these: writing the capped text back
     * would silently drop the tail (wave1 adv-1, style guide 7.3). */
    public List<String> truncatedVariableNames(
            Map<String, Object> variables) {
        if (variables == null) {
            return List.of();
        }
        return variables.entrySet().stream()
                .filter(entry -> !isSecretKey(entry.getKey()))
                .filter(entry -> entry.getValue() instanceof String text
                        && text.length() > HubConstants.MAX_VARIABLE_TEXT)
                .map(Map.Entry::getKey).sorted().toList();
    }

    /** True when {@code candidate} is exactly the capped display
     * form of a longer stored value — a write-back that would lose
     * data, rejected by the variable endpoint. */
    public static boolean isTruncatedWriteBack(Object stored,
                                               Object candidate) {
        return stored instanceof String text
                && text.length() > HubConstants.MAX_VARIABLE_TEXT
                && candidate instanceof String value
                && value.equals(text.substring(
                        0, HubConstants.MAX_VARIABLE_TEXT) + "…");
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

    /**
     * Optimistic-concurrency token for one variable value
     * (wave1b adv-3, style guide 7.5): detail responses carry it
     * per variable, writes echo it back as expectedVersion, and a
     * mismatch is a 409 instead of a silent stale overwrite.
     */
    public String variableVersion(Object value) {
        String canonical;
        if (value == null) {
            canonical = "null:";
        } else if (value instanceof Number number) {
            canonical = "number:" + new java.math.BigDecimal(
                    number.toString()).stripTrailingZeros()
                    .toPlainString();
        } else if (value instanceof Boolean bool) {
            canonical = "boolean:" + bool;
        } else if (value instanceof Date date) {
            canonical = "date:" + date.toInstant();
        } else if (value instanceof byte[] bytes) {
            canonical = "binary:" + bytes.length + ":"
                    + java.util.Arrays.hashCode(bytes);
        } else {
            canonical = "text:" + value;
        }
        try {
            byte[] digest = java.security.MessageDigest
                    .getInstance("SHA-256").digest(
                            (versionSalt + "|" + canonical)
                                    .getBytes(java.nio.charset
                                            .StandardCharsets.UTF_8));
            return "v1:" + java.util.HexFormat.of()
                    .formatHex(digest).substring(0, 32);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Version token per visible variable, same cap/sort as the
     * variables view so the UI can echo the one it read. */
    public Map<String, String> variableVersions(
            Map<String, Object> variables) {
        Map<String, String> versions = new LinkedHashMap<>();
        if (variables == null) {
            return versions;
        }
        variables.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .limit(HubConstants.MAX_VARIABLES)
                .forEach(entry -> versions.put(entry.getKey(),
                        variableVersion(entry.getValue())));
        return versions;
    }

    public Map<String, Object> map(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}
