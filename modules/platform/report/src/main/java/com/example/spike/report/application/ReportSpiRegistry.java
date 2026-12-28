package com.example.spike.report.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * SPI registry for report element/function descriptors
 * (parity28-d D5, V82). Governance rules, fail-closed:
 * <ul>
 *   <li>Only internal bindings on an allowlist can be registered;
 *       a descriptor can never name a class/JAR/scriptlet
 *       (tenant JAR/scriptlet are forbidden outright).</li>
 *   <li>A descriptor is usable only when APPROVED, signature
 *       verifies, version matches the element reference, and its
 *       tenant scope is GLOBAL or the caller's tenant.</li>
 *   <li>Revocation takes effect on the next render: expansion
 *       checks the registry every time, nothing is cached.</li>
 *   <li>Signature = SHA-256 over the canonical descriptor +
 *       approver (tamper-evident approval record; PKI signing
 *       with a managed key is a later hardening step).</li>
 * </ul>
 * Amount-words (AMOUNT_WORDS_VI) is the built-in approved sample
 * element; its descriptor is also seeded by V82.
 */
@Service
public class ReportSpiRegistry {

    public enum Kind { ELEMENT, FUNCTION }

    public enum Status { DRAFT, APPROVED, REJECTED, REVOKED }

    public record Descriptor(String key, Kind kind, int version,
                             Status status, String tenantScope,
                             String binding, String label,
                             Map<String, Object> propertiesSchema,
                             String signature, String approvedBy,
                             String createdBy) {
        public Descriptor withStatus(Status next, String approver) {
            Descriptor unsigned = new Descriptor(key, kind, version,
                    next, tenantScope, binding, label,
                    propertiesSchema, null,
                    next == Status.APPROVED ? approver : approvedBy,
                    createdBy);
            return new Descriptor(key, kind, version, next,
                    tenantScope, binding, label, propertiesSchema,
                    sign(unsigned), unsigned.approvedBy(), createdBy);
        }
    }

    /** Persistence port; JDBC impl is postgres-profile only. */
    public interface Store {
        List<Descriptor> listAll();

        Optional<Descriptor> find(String key, int version);

        void upsert(Descriptor descriptor, Instant now);
    }

    /** Internal bindings a descriptor may point at. */
    public static final java.util.Set<String> ALLOWED_BINDINGS =
            java.util.Set.of("AMOUNT_WORDS_VI");

    public static final String GLOBAL = "GLOBAL";
    public static final String AMOUNT_WORDS_KEY = "amount-words-vi";

    private static volatile ReportSpiRegistry instance;

    private final ObjectProvider<Store> stores;
    private final Store direct;
    private final Map<String, Descriptor> memory =
            new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public ReportSpiRegistry(ObjectProvider<Store> stores) {
        this.stores = stores;
        this.direct = null;
        seedBuiltin();
        instance = this;
    }

    /** Test/direct constructor. */
    public ReportSpiRegistry(Store direct) {
        this.stores = null;
        this.direct = direct;
        seedBuiltin();
        instance = this;
    }

    public ReportSpiRegistry() {
        this((Store) null);
    }

    /** Registry for renderer/JRXML backstop paths (no tenant). */
    public static ReportSpiRegistry current() {
        ReportSpiRegistry current = instance;
        if (current == null) {
            current = new ReportSpiRegistry();
        }
        return current;
    }

    private void seedBuiltin() {
        Descriptor builtin = new Descriptor(AMOUNT_WORDS_KEY,
                Kind.ELEMENT, 1, Status.APPROVED, GLOBAL,
                "AMOUNT_WORDS_VI", "Số tiền bằng chữ",
                Map.of("field", Map.of("type", "FIELD",
                                "required", true),
                        "suffix", Map.of("type", "STRING",
                                "required", false)),
                null, "system", "system");
        memory.put(id(builtin.key(), builtin.version()),
                builtin.withStatus(Status.APPROVED, "system"));
    }

    private Store store() {
        if (direct != null) {
            return direct;
        }
        return stores == null ? null : stores.getIfAvailable();
    }

    private static String id(String key, int version) {
        return key + "@" + version;
    }

    public List<Descriptor> listForTenant(String tenant) {
        Map<String, Descriptor> all = new LinkedHashMap<>(memory);
        Store store = store();
        if (store != null) {
            for (Descriptor descriptor : store.listAll()) {
                Descriptor normalized = normalize(descriptor);
                all.put(id(normalized.key(), normalized.version()),
                        normalized);
            }
        }
        List<Descriptor> visible = new ArrayList<>();
        for (Descriptor descriptor : all.values()) {
            if (GLOBAL.equals(descriptor.tenantScope())
                    || descriptor.tenantScope().equals(tenant)) {
                visible.add(descriptor);
            }
        }
        return visible;
    }

    public Optional<Descriptor> find(String key, int version) {
        Store store = store();
        if (store != null) {
            Optional<Descriptor> found = store.find(key, version);
            if (found.isPresent()) {
                return found.map(this::normalize);
            }
        }
        return Optional.ofNullable(memory.get(id(key, version)));
    }

    /** Register a DRAFT descriptor (admin path in controller). */
    public Descriptor register(Descriptor draft, String actor) {
        validateDescriptorShape(draft);
        Descriptor stored = new Descriptor(draft.key(), draft.kind(),
                draft.version(), Status.DRAFT, draft.tenantScope(),
                draft.binding(), draft.label(),
                draft.propertiesSchema() == null ? Map.of()
                        : draft.propertiesSchema(),
                null, null, actor);
        stored = stored.withStatus(Status.DRAFT, null);
        persist(stored);
        return stored;
    }

    public Descriptor transition(String key, int version,
                                 Status next, String actor) {
        Descriptor current = find(key, version).orElseThrow(() ->
                new IllegalArgumentException(
                        "Không tìm thấy descriptor SPI " + key));
        Descriptor updated = current.withStatus(next, actor);
        persist(updated);
        return updated;
    }

    private void persist(Descriptor descriptor) {
        memory.put(id(descriptor.key(), descriptor.version()),
                descriptor);
        Store store = store();
        if (store != null) {
            store.upsert(descriptor, Instant.now());
        }
    }

    private static void validateDescriptorShape(Descriptor draft) {
        if (draft == null || draft.key() == null
                || !draft.key().matches("[a-z][a-z0-9-]{2,63}")) {
            throw new IllegalArgumentException(
                    "Khoá descriptor SPI không hợp lệ");
        }
        if (draft.kind() == null || draft.version() < 1) {
            throw new IllegalArgumentException(
                    "Descriptor SPI thiếu loại/phiên bản");
        }
        if (draft.binding() == null
                || !ALLOWED_BINDINGS.contains(draft.binding())) {
            throw new IllegalArgumentException(
                    "Binding SPI ngoài allowlist nội bộ bị từ chối: "
                            + draft.binding());
        }
        if (draft.tenantScope() == null
                || draft.tenantScope().isBlank()) {
            throw new IllegalArgumentException(
                    "Descriptor SPI thiếu phạm vi tenant");
        }
        String label = draft.label() == null ? "" : draft.label();
        if (label.toLowerCase().contains(".jar")
                || label.toLowerCase().contains("scriptlet")) {
            throw new IllegalArgumentException(
                    "Descriptor SPI không được trỏ JAR/scriptlet");
        }
    }

    static String sign(Descriptor descriptor) {
        String canonical = String.join("|",
                descriptor.key(), descriptor.kind().name(),
                String.valueOf(descriptor.version()),
                descriptor.status().name(), descriptor.tenantScope(),
                descriptor.binding(),
                String.valueOf(descriptor.label()),
                canonicalValue(descriptor.propertiesSchema()),
                String.valueOf(descriptor.approvedBy()),
                String.valueOf(descriptor.createdBy()));
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(canonical
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Deterministic canonical form (sorted map keys) so a
     * signature verifies across JVM restarts. */
    static String canonicalValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            java.util.TreeMap<String, Object> sorted =
                    new java.util.TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), v));
            StringBuilder out = new StringBuilder("{");
            sorted.forEach((k, v) -> out.append(k).append('=')
                    .append(canonicalValue(v)).append(','));
            return out.append('}').toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            list.forEach(item -> out.append(canonicalValue(item))
                    .append(','));
            return out.append(']').toString();
        }
        return String.valueOf(value);
    }

    /** V82 seed row has no signature (SQL cannot compute it);
     * a system-approved allowlisted row is re-signed on load. */
    private Descriptor normalize(Descriptor descriptor) {
        if (descriptor.signature() == null
                && "system".equals(descriptor.approvedBy())
                && ALLOWED_BINDINGS.contains(descriptor.binding())) {
            Descriptor signed = descriptor.withStatus(
                    descriptor.status(), descriptor.approvedBy());
            memory.put(id(signed.key(), signed.version()), signed);
            return signed;
        }
        return descriptor;
    }

    public boolean signatureValid(Descriptor descriptor) {
        return descriptor.signature() != null
                && descriptor.signature().equals(sign(descriptor));
    }

    /**
     * Expand SPI elements in a definition into canonical IR
     * elements. Tenant may be null on backstop paths: then only
     * GLOBAL approved descriptors expand, tenant-scoped ones are
     * refused fail-closed. Unapproved/revoked/unknown/wrong-version
     * references are refused with a clear message, never dropped
     * silently.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> expand(
            Map<String, Object> definition, String tenant) {
        if (definition == null
                || !(definition.get("bands") instanceof List<?> bands)) {
            return definition;
        }
        boolean anySpi = bands.stream()
                .filter(Map.class::isInstance)
                .map(band -> (Map<String, Object>) band)
                .anyMatch(band -> band.get("elements")
                        instanceof List<?> elements
                        && elements.stream()
                                .filter(Map.class::isInstance)
                                .anyMatch(element -> "SPI".equals(
                                        ((Map<?, ?>) element)
                                                .get("type"))));
        if (!anySpi) {
            return definition;
        }
        Map<String, Object> copy = new LinkedHashMap<>(definition);
        List<Object> newBands = new ArrayList<>();
        for (Object bandObject : bands) {
            if (!(bandObject instanceof Map<?, ?> bandRaw)) {
                newBands.add(bandObject);
                continue;
            }
            Map<String, Object> band =
                    new LinkedHashMap<>((Map<String, Object>) bandRaw);
            if (band.get("elements") instanceof List<?> elements) {
                List<Object> expanded = new ArrayList<>();
                for (Object elementObject : elements) {
                    if (elementObject instanceof Map<?, ?> element
                            && "SPI".equals(element.get("type"))) {
                        expanded.add(expandElement(
                                (Map<String, Object>) element,
                                tenant));
                    } else {
                        expanded.add(elementObject);
                    }
                }
                band.put("elements", expanded);
            }
            newBands.add(band);
        }
        copy.put("bands", newBands);
        return copy;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> expandElement(
            Map<String, Object> element, String tenant) {
        Map<String, Object> spi = element.get("spi")
                instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : Map.of();
        String key = String.valueOf(spi.getOrDefault("key", ""));
        int version = spi.get("version") instanceof Number number
                ? number.intValue() : 0;
        Descriptor descriptor = find(key, version).orElseThrow(() ->
                new IllegalArgumentException(
                        "Phần tử SPI chưa đăng ký: " + key
                                + " v" + version));
        if (descriptor.status() != Status.APPROVED) {
            throw new IllegalArgumentException(
                    "Phần tử SPI chưa được duyệt hoặc đã thu hồi: "
                            + key + " (" + descriptor.status() + ")");
        }
        if (!signatureValid(descriptor)) {
            throw new IllegalArgumentException(
                    "Chữ ký descriptor SPI không khớp: " + key);
        }
        if (!GLOBAL.equals(descriptor.tenantScope())
                && !descriptor.tenantScope().equals(tenant)) {
            throw new IllegalArgumentException(
                    "Phần tử SPI ngoài phạm vi tenant: " + key);
        }
        if (!ALLOWED_BINDINGS.contains(descriptor.binding())) {
            throw new IllegalArgumentException(
                    "Binding SPI ngoài allowlist: "
                            + descriptor.binding());
        }
        Map<String, Object> properties = spi.get("properties")
                instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : Map.of();
        String field = String.valueOf(
                properties.getOrDefault("field", ""));
        if (!field.matches("[A-Za-z][A-Za-z0-9_]{0,63}")) {
            throw new IllegalArgumentException(
                    "Phần tử SPI thiếu trường dữ liệu hợp lệ");
        }
        Map<String, Object> words = Map.of("kind", "FUNCTION",
                "function", descriptor.binding(),
                "args", List.of(Map.of("kind", "FIELD",
                        "ref", field)));
        Object suffix = properties.get("suffix");
        Map<String, Object> expression = suffix == null
                || String.valueOf(suffix).isBlank() ? words
                : Map.of("kind", "FUNCTION", "function", "CONCAT",
                        "args", List.of(words,
                                Map.of("kind", "LITERAL",
                                        "value",
                                        String.valueOf(suffix))));
        Map<String, Object> expanded = new LinkedHashMap<>(element);
        expanded.remove("spi");
        expanded.put("type", "FIELD");
        expanded.put("expression", expression);
        return expanded;
    }
}
