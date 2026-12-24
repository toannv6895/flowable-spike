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

    /**
     * Audited work under an explicit category (VIEW for sensitive
     * reads, SECRET/AUTHORITY/ABAC for secret/role/policy changes)
     * so the unified trail classifies by what happened, not only
     * by the hub surface. Context module/screen derive from the
     * action prefix; session/IP/correlation come from the
     * per-request audit context.
     */
    public <T> T audited(HeaderAccessService.Identity identity,
                         String category, String action,
                         String resourceType, String resourceId,
                         String detail, Supplier<T> work) {
        try {
            T result = work.get();
            audit.record(AuditTrail.AuditEvent.user(tenant(identity),
                    category, action, identity.userId(), resourceType,
                    resourceId, AuditDefaults.SUCCESS, detail)
                    .withContext(AuditTrail.Context.of("hub",
                            "hub/" + action)));
            return result;
        } catch (RuntimeException e) {
            audit.record(AuditTrail.AuditEvent.user(tenant(identity),
                    category, action, identity.userId(), resourceType,
                    resourceId, AuditDefaults.FAILURE,
                    (detail == null ? "" : detail + " ")
                            + "error=" + failureLabel(e))
                    .withContext(AuditTrail.Context.of("hub",
                            "hub/" + action)));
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
        return auditedScoped(tenant(identity), identity.userId(),
                action, resourceType, resourceId, detail, scopeType,
                scopeId, subScopeId, auditType, subType, work);
    }

    /** As above for a caller already resolved to tenant/user by
     * the controller gate (migration slice: keeps the service free
     * of a new hub->web import edge, arch ratchet). */
    public <T> T auditedScoped(String tenant, String userId,
                               String action, String resourceType,
                               String resourceId, String detail,
                               String scopeType, String scopeId,
                               String subScopeId, String auditType,
                               String subType, Supplier<T> work) {
        try {
            T result = work.get();
            audit.record(AuditTrail.AuditEvent.user(
                    tenant, AuditDefaults.HUB, action,
                    userId, resourceType, resourceId,
                    AuditDefaults.SUCCESS, detail)
                    .withScope(scopeType, scopeId, subScopeId, auditType,
                            subType));
            return result;
        } catch (RuntimeException e) {
            audit.record(AuditTrail.AuditEvent.user(
                    tenant, AuditDefaults.HUB, action,
                    userId, resourceType, resourceId,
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

    /** One capped detail sub-list scan: rows kept plus whether the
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
     * Paged list body over an already materialised row set (content
     * list; engine-backed lists use {@link #mergedPage}). When
     * {@code truncated} the total is a lower bound and the body
     * says so, never presenting it as the real total.
     */
    public Map<String, Object> page(List<Map<String, Object>> all,
                                    int page, int perPage,
                                    boolean truncated,
                                    Integer scanLimit) {
        // Materialised rows: no merge-window limit here, and a
        // huge page number is an empty page, not an overflow.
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

    /** Normalised paging: page, page size, and the per-source fetch
     * window {@code (page + 1) * size} for a k-source merge. */
    public record PageWindow(int page, int size, int window) {
    }

    /**
     * Validate/normalise paging for merged engine lists. A window
     * beyond {@link HubConstants#MAX_MERGE_WINDOW} is a 400
     * "page too deep" [own-decision, design §2.2] rather than an
     * unbounded fetch or a silently wrong page.
     */
    public PageWindow window(int page, int perPage) {
        int size = perPage <= 0 ? HubConstants.DEFAULT_PAGE_SIZE
                : Math.min(perPage, HubConstants.MAX_PAGE_SIZE);
        int index = Math.max(0, page);
        long window = ((long) index + 1) * size;
        if (window > HubConstants.MAX_MERGE_WINDOW) {
            throw HubException.invalid("page too deep: (page + 1)"
                    + " * perPage must not exceed "
                    + HubConstants.MAX_MERGE_WINDOW);
        }
        return new PageWindow(index, size, (int) window);
    }

    /**
     * Paged body for a k-source merged list: {@code merged} holds
     * the merge-sorted rows fetched with the window from every
     * source (already post-filtered), {@code total} is the engine
     * {@code count()} sum when every predicate was exact, or the
     * filtered window size with {@code totalIsLowerBound} when a
     * predicate could not be pushed exactly (q / derived status)
     * and some source held more rows than the window. Deprecated
     * {@code scanLimit} stays one release as {@code null}.
     */
    public Map<String, Object> mergedPage(
            List<Map<String, Object>> merged, long total,
            PageWindow window, boolean totalIsLowerBound) {
        int from = (int) Math.min((long) window.page() * window.size(),
                merged.size());
        int to = Math.min(from + window.size(), merged.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", new ArrayList<>(merged.subList(from, to)));
        body.put("total", total);
        body.put("page", window.page());
        body.put("perPage", window.size());
        body.put("truncated", totalIsLowerBound);
        body.put("totalIsLowerBound", totalIsLowerBound);
        body.put("scanLimit", null);
        return body;
    }

    /** Escaped LIKE pattern for a contains search, so a caller
     * {@code %}/{@code _} never widens the match. */
    public static String likePattern(String query) {
        return "%" + query.trim()
                .replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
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

    /**
     * Variable view: scalars as before, Map/List rendered as
     * recursive JSON with secret keys masked at every nesting
     * level (hub-inspect-2 §3.5; previously a nested
     * {@code {"apiToken": ...}} leaked through {@code toString}).
     * Depth/node/text caps mark the variable in
     * {@link #truncatedVariableNames}. Non-JSON Java objects render
     * as {@code {"$type": "<simple class name>"}} — never
     * {@code toString}, which can leak fields.
     */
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
                                : variableValue(entry.getValue(), false)));
        return view;
    }

    /** Full single-variable view: same recursive masking, larger
     * node cap, text leaves uncapped (design §3.5). */
    public Object fullVariableValue(Object value) {
        return variableValue(value, true);
    }

    /** Names whose display value was capped (long text leaf at any
     * depth, depth or node cap). The UI must not offer inline edit
     * for these: writing the capped form back would silently drop
     * data (wave1 adv-1, style guide 7.3). */
    public List<String> truncatedVariableNames(
            Map<String, Object> variables) {
        if (variables == null) {
            return List.of();
        }
        return variables.entrySet().stream()
                .filter(entry -> !isSecretKey(entry.getKey()))
                .filter(entry -> render(entry.getValue(), false)
                        .truncated())
                .map(Map.Entry::getKey).sorted().toList();
    }

    /** True when {@code candidate} is exactly the capped display
     * form of a longer stored value (scalar or nested text leaf) —
     * a write-back that would lose data, rejected by the variable
     * endpoint. */
    public static boolean isTruncatedWriteBack(Object stored,
                                               Object candidate) {
        if (stored instanceof String text
                && text.length() > HubConstants.MAX_VARIABLE_TEXT
                && candidate instanceof String value) {
            return value.equals(text.substring(
                    0, HubConstants.MAX_VARIABLE_TEXT) + "…");
        }
        if (stored instanceof Map<?, ?> storedMap
                && candidate instanceof Map<?, ?> candidateMap) {
            for (Map.Entry<?, ?> entry : candidateMap.entrySet()) {
                if (isTruncatedWriteBack(storedMap.get(entry.getKey()),
                        entry.getValue())) {
                    return true;
                }
            }
        }
        if (stored instanceof List<?> storedList
                && candidate instanceof List<?> candidateList) {
            int common = Math.min(storedList.size(),
                    candidateList.size());
            for (int i = 0; i < common; i++) {
                if (isTruncatedWriteBack(storedList.get(i),
                        candidateList.get(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    private record Rendered(Object value, boolean truncated) {
    }

    private Object variableValue(Object value, boolean full) {
        return render(value, full).value();
    }

    private Rendered render(Object value, boolean full) {
        int[] nodes = {0};
        boolean[] truncated = {false};
        int nodeCap = full ? HubConstants.MAX_VARIABLE_NODES_FULL
                : HubConstants.MAX_VARIABLE_NODES;
        Object rendered = renderValue(value, 0, full, nodeCap, nodes,
                truncated);
        return new Rendered(rendered, truncated[0]);
    }

    private Object renderValue(Object value, int depth, boolean full,
                               int nodeCap, int[] nodes,
                               boolean[] truncated) {
        if (++nodes[0] > nodeCap) {
            truncated[0] = true;
            return map("$truncated", true);
        }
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
        if (value instanceof String text) {
            if (!full && text.length()
                    > HubConstants.MAX_VARIABLE_TEXT) {
                truncated[0] = true;
                return text.substring(0,
                        HubConstants.MAX_VARIABLE_TEXT) + "…";
            }
            return text;
        }
        if (depth >= HubConstants.MAX_VARIABLE_DEPTH
                && (value instanceof Map<?, ?>
                        || value instanceof List<?>)) {
            truncated[0] = true;
            return map("$truncated", true);
        }
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> out = new LinkedHashMap<>();
            List<Map.Entry<?, ?>> entries =
                    new ArrayList<>(mapValue.entrySet());
            entries.sort(java.util.Comparator.comparing(
                    entry -> String.valueOf(entry.getKey())));
            for (Map.Entry<?, ?> entry : entries) {
                String key = String.valueOf(entry.getKey());
                if (nodes[0] >= nodeCap) {
                    truncated[0] = true;
                    out.put("$truncated", true);
                    break;
                }
                out.put(key, isSecretKey(key)
                        ? HubConstants.MASKED_VALUE
                        : renderValue(entry.getValue(), depth + 1,
                                full, nodeCap, nodes, truncated));
            }
            return out;
        }
        if (value instanceof List<?> listValue) {
            List<Object> out = new ArrayList<>();
            for (Object item : listValue) {
                if (nodes[0] >= nodeCap) {
                    truncated[0] = true;
                    out.add(map("$truncated", true));
                    break;
                }
                out.add(renderValue(item, depth + 1, full, nodeCap,
                        nodes, truncated));
            }
            return out;
        }
        return map("$type", value.getClass().getSimpleName());
    }

    /**
     * Validate + normalise a variable write value (design §3.5):
     * JSON object/array become LinkedHashMap/ArrayList with scalar
     * leaves (integral → Long, finite decimal → Double). Depth,
     * node, key and serialized-size caps are a 400 with no partial
     * write; anything else (binary, arbitrary objects) is rejected.
     */
    public Object normalizeVariableValue(Object value) {
        int[] nodes = {0};
        Object normalized = normalizeValue(value, 0, nodes);
        if (canonicalJson(normalized).getBytes(
                java.nio.charset.StandardCharsets.UTF_8).length
                > HubConstants.MAX_VARIABLE_SERIALIZED) {
            throw HubException.invalid(
                    "variable value is too large (max "
                            + HubConstants.MAX_VARIABLE_SERIALIZED
                            + " bytes serialized)");
        }
        return normalized;
    }

    private Object normalizeValue(Object value, int depth,
                                  int[] nodes) {
        if (++nodes[0] > HubConstants.MAX_VARIABLE_NODES) {
            throw HubException.invalid("variable value has too many"
                    + " nodes (max "
                    + HubConstants.MAX_VARIABLE_NODES + ")");
        }
        if (value == null || value instanceof Boolean
                || value instanceof String) {
            return value;
        }
        if (value instanceof Number number) {
            if (number instanceof Double || number instanceof Float
                    || number instanceof java.math.BigDecimal) {
                double decimal = number.doubleValue();
                if (!Double.isFinite(decimal)) {
                    throw HubException.invalid(
                            "variable value must be a finite number");
                }
                return decimal;
            }
            return number.longValue();
        }
        if (depth >= HubConstants.MAX_VARIABLE_DEPTH
                && (value instanceof Map<?, ?>
                        || value instanceof List<?>)) {
            throw HubException.invalid("variable value is nested"
                    + " too deep (max "
                    + HubConstants.MAX_VARIABLE_DEPTH + ")");
        }
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : mapValue.entrySet()) {
                if (!(entry.getKey() instanceof String key)
                        || key.isBlank()
                        || key.length()
                                > HubConstants.MAX_VARIABLE_NAME) {
                    throw HubException.invalid(
                            "variable object keys must be non-empty"
                                    + " text up to "
                                    + HubConstants.MAX_VARIABLE_NAME
                                    + " characters");
                }
                out.put(key, normalizeValue(entry.getValue(),
                        depth + 1, nodes));
            }
            return out;
        }
        if (value instanceof List<?> listValue) {
            List<Object> out = new ArrayList<>();
            for (Object item : listValue) {
                out.add(normalizeValue(item, depth + 1, nodes));
            }
            return out;
        }
        throw HubException.invalid("variable value must be text,"
                + " number, boolean, object or array");
    }

    /** Audit-safe kind label for a variable value (no value). */
    public static String variableKind(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?>) {
            return "object";
        }
        if (value instanceof List<?>) {
            return "list";
        }
        if (value instanceof byte[]) {
            return "binary";
        }
        if (value instanceof Date) {
            return "date";
        }
        return "scalar";
    }

    /** Canonical JSON: sorted keys, normalised numbers. Stable
     * across Map iteration order, unlike the v1 toString form. */
    static String canonicalJson(Object value) {
        StringBuilder out = new StringBuilder();
        canonicalJson(value, out, 0);
        return out.toString();
    }

    private static void canonicalJson(Object value, StringBuilder out,
                                      int depth) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Boolean bool) {
            out.append(bool);
        } else if (value instanceof Number number) {
            out.append(new java.math.BigDecimal(number.toString())
                    .stripTrailingZeros().toPlainString());
        } else if (value instanceof String text) {
            appendJsonString(text, out);
        } else if (value instanceof Date date) {
            appendJsonString(date.toInstant().toString(), out);
        } else if (value instanceof byte[] bytes) {
            out.append("{\"$binary\":").append(bytes.length)
                    .append(",\"$hash\":")
                    .append(java.util.Arrays.hashCode(bytes))
                    .append('}');
        } else if (value instanceof Map<?, ?> mapValue
                && depth < 32) {
            List<Map.Entry<?, ?>> entries =
                    new ArrayList<>(mapValue.entrySet());
            entries.sort(java.util.Comparator.comparing(
                    entry -> String.valueOf(entry.getKey())));
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : entries) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                appendJsonString(String.valueOf(entry.getKey()), out);
                out.append(':');
                canonicalJson(entry.getValue(), out, depth + 1);
            }
            out.append('}');
        } else if (value instanceof List<?> listValue && depth < 32) {
            out.append('[');
            boolean first = true;
            for (Object item : listValue) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                canonicalJson(item, out, depth + 1);
            }
            out.append(']');
        } else {
            appendJsonString("$type:"
                    + value.getClass().getSimpleName(), out);
        }
    }

    private static void appendJsonString(String text,
                                         StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /**
     * Optimistic-concurrency token for one variable value
     * (wave1b adv-3, style guide 7.5): detail responses carry it
     * per variable, writes echo it back as expectedVersion, and a
     * mismatch is a 409 instead of a silent stale overwrite.
     * v2 hashes the canonical JSON of every type (design §3.5);
     * a v1 token simply mismatches and the caller reloads.
     */
    public String variableVersion(Object value) {
        try {
            byte[] digest = java.security.MessageDigest
                    .getInstance("SHA-256").digest(
                            (versionSalt + "|" + variableKind(value)
                                    + "|" + canonicalJson(value))
                                    .getBytes(java.nio.charset
                                            .StandardCharsets.UTF_8));
            return "v2:" + java.util.HexFormat.of()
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
