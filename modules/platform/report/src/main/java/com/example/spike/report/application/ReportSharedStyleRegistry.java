package com.example.spike.report.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Cross-report shared styles (MISSING lane D, 2026-12-29),
 * modelled on the SPI registry governance pattern and on the
 * Bold Reports tenant custom-style pattern (tenant uploads its
 * own style set, reports pick a style key): a shared style is
 * tenant-scoped (or GLOBAL), versioned immutably, and a report
 * pins {@code styles[].sharedRef {key, version}} instead of
 * copying props. Publishing a new version never changes a
 * report pinned to an older one.
 *
 * <p>Materialisation is fail-closed: {@link #expand} resolves
 * every sharedRef for the caller's tenant (own tenant or
 * GLOBAL) into inline style props before validation/render;
 * a missing key/version or another tenant's style refuses the
 * whole render with a clear message, never a silent fallback
 * to unstyled output. Inline props beside sharedRef act as
 * per-report overrides merged over the shared props.
 */
@Service
public class ReportSharedStyleRegistry {

    public record SharedStyle(String key, int version,
                              String tenantScope, String label,
                              Map<String, Object> props,
                              String createdBy) {
    }

    /** Persistence port; JDBC impl is postgres-profile only. */
    public interface Store {
        List<SharedStyle> listAll();

        Optional<SharedStyle> find(String key, int version,
                                   String tenantScope);

        void insert(SharedStyle style, Instant now);
    }

    public static final String GLOBAL = "GLOBAL";

    /** Style props a shared style may carry (schema style). */
    static final Set<String> ALLOWED_PROPS = Set.of(
            "fontFamily", "fontSizePt", "bold", "italic",
            "underline", "strikethrough", "lineSpacing", "color",
            "backgroundColor", "align", "border");

    private static volatile ReportSharedStyleRegistry instance;

    private final ObjectProvider<Store> stores;
    private final Store direct;
    private final Map<String, SharedStyle> memory =
            new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public ReportSharedStyleRegistry(ObjectProvider<Store> stores) {
        this.stores = stores;
        this.direct = null;
        instance = this;
    }

    /** Test/direct constructor. */
    public ReportSharedStyleRegistry(Store direct) {
        this.stores = null;
        this.direct = direct;
        instance = this;
    }

    public ReportSharedStyleRegistry() {
        this((Store) null);
    }

    public static ReportSharedStyleRegistry current() {
        ReportSharedStyleRegistry current = instance;
        if (current == null) {
            current = new ReportSharedStyleRegistry();
        }
        return current;
    }

    private Store store() {
        if (direct != null) {
            return direct;
        }
        return stores == null ? null : stores.getIfAvailable();
    }

    private static String memKey(String key, int version,
                                 String scope) {
        return scope + "|" + key + "|" + version;
    }

    /** Styles visible to a tenant: own scope plus GLOBAL. */
    public List<SharedStyle> listForTenant(String tenant) {
        List<SharedStyle> all = new ArrayList<>();
        Store store = store();
        if (store != null) {
            all.addAll(store.listAll());
        }
        all.addAll(memory.values());
        Map<String, SharedStyle> visible = new LinkedHashMap<>();
        for (SharedStyle style : all) {
            if (GLOBAL.equals(style.tenantScope())
                    || (tenant != null
                            && tenant.equals(style.tenantScope()))) {
                visible.put(memKey(style.key(), style.version(),
                        style.tenantScope()), style);
            }
        }
        return List.copyOf(visible.values());
    }

    public Optional<SharedStyle> resolve(String key, int version,
                                         String tenant) {
        // Own tenant wins over GLOBAL for the same key+version.
        if (tenant != null && !tenant.isBlank()) {
            Optional<SharedStyle> own = find(key, version, tenant);
            if (own.isPresent()) {
                return own;
            }
        }
        return find(key, version, GLOBAL);
    }

    private Optional<SharedStyle> find(String key, int version,
                                       String scope) {
        SharedStyle cached = memory.get(memKey(key, version, scope));
        if (cached != null) {
            return Optional.of(cached);
        }
        Store store = store();
        return store == null ? Optional.empty()
                : store.find(key, version, scope);
    }

    /**
     * Publish the next version of a shared style for a tenant
     * scope. Versions are immutable: publishing always creates
     * {@code max+1}; there is no update path, so pinned reports
     * are reproducible. Only the owning tenant may write via
     * HTTP (controller-enforced, QA MISSING F-05: a tenant
     * admin is not a global admin; GLOBAL/cross-tenant writes
     * fail closed until an explicit global-admin exists).
     */
    public synchronized SharedStyle publish(String key,
            String tenantScope, String label,
            Map<String, Object> props, String createdBy) {
        if (key == null || !key.matches("[a-z][a-z0-9-]{2,63}")) {
            throw new IllegalArgumentException(
                    "Khoá kiểu dùng chung không hợp lệ");
        }
        if (tenantScope == null || tenantScope.isBlank()) {
            throw new IllegalArgumentException(
                    "Kiểu dùng chung phải thuộc một đơn vị");
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        if (props != null) {
            for (Map.Entry<String, Object> entry
                    : props.entrySet()) {
                if (!ALLOWED_PROPS.contains(entry.getKey())) {
                    throw new IllegalArgumentException(
                            "Thuộc tính kiểu dùng chung không hỗ trợ: "
                                    + entry.getKey());
                }
                if (entry.getValue() != null) {
                    clean.put(entry.getKey(), entry.getValue());
                }
            }
        }
        int next = listForTenant(
                GLOBAL.equals(tenantScope) ? null : tenantScope)
                .stream()
                .filter(s -> s.key().equals(key)
                        && s.tenantScope().equals(tenantScope))
                .mapToInt(SharedStyle::version).max().orElse(0) + 1;
        // listForTenant(null) sees GLOBAL only; for a tenant
        // scope it also sees GLOBAL, filtered out above.
        SharedStyle style = new SharedStyle(key, next, tenantScope,
                label, Map.copyOf(clean), createdBy);
        Store store = store();
        if (store != null) {
            store.insert(style, Instant.now());
        }
        memory.put(memKey(key, next, tenantScope), style);
        return style;
    }

    /**
     * Materialise sharedRef style entries into inline props for
     * one tenant. Returns the definition unchanged when it has
     * no sharedRef. Throws IllegalArgumentException (fail
     * closed) when a reference cannot resolve for this tenant.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> expand(
            Map<String, Object> definition, String tenant) {
        if (definition == null
                || !(definition.get("styles") instanceof List<?> styles)
                || styles.stream().noneMatch(s -> s instanceof Map<?, ?> m
                        && m.get("sharedRef") != null)) {
            return definition;
        }
        List<Object> expanded = new ArrayList<>();
        for (Object item : styles) {
            if (!(item instanceof Map<?, ?> raw)
                    || raw.get("sharedRef") == null) {
                expanded.add(item);
                continue;
            }
            Map<String, Object> style =
                    new LinkedHashMap<>((Map<String, Object>) raw);
            Map<String, Object> ref = style.get("sharedRef")
                    instanceof Map<?, ?> r
                    ? (Map<String, Object>) r : Map.of();
            String refKey = ref.get("key") instanceof String s
                    ? s : null;
            int refVersion = ref.get("version") instanceof Number n
                    ? n.intValue() : 0;
            SharedStyle shared = resolve(refKey, refVersion, tenant)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Kiểu dùng chung " + refKey + " phiên bản "
                                    + refVersion
                                    + " không tồn tại trong đơn vị này; "
                                    + "hãy xuất bản kiểu hoặc chọn kiểu khác"));
            Map<String, Object> merged = new LinkedHashMap<>();
            merged.put("key", style.get("key"));
            merged.putAll(shared.props());
            // Per-report inline props override the shared ones.
            style.forEach((k, v) -> {
                if (!"sharedRef".equals(k) && !"key".equals(k)) {
                    merged.put(k, v);
                }
            });
            merged.put("sharedRef", Map.of(
                    "key", refKey, "version", refVersion));
            expanded.add(merged);
        }
        Map<String, Object> copy = new LinkedHashMap<>(definition);
        copy.put("styles", expanded);
        return copy;
    }
}
