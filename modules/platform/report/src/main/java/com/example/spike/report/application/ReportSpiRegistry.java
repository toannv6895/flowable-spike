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
                                "required", false),
                        "scope", Map.of("type", "STRING",
                                "required", false),
                        "expression", Map.of("type", "EXPRESSION",
                                "required", false),
                        "factor", Map.of("type", "NUMBER",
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
        List<Object> syntheticVariables = new ArrayList<>();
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
                                tenant, band, syntheticVariables));
                    } else {
                        expanded.add(elementObject);
                    }
                }
                band.put("elements", expanded);
            }
            newBands.add(band);
        }
        copy.put("bands", newBands);
        if (!syntheticVariables.isEmpty()) {
            List<Object> variables = new ArrayList<>();
            if (definition.get("variables") instanceof List<?> existing) {
                variables.addAll(existing);
            }
            variables.addAll(syntheticVariables);
            copy.put("variables", variables);
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> expandElement(
            Map<String, Object> element, String tenant,
            Map<String, Object> band,
            List<Object> syntheticVariables) {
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
        // PAIRED28-C3 F3: amount-words may bind an aggregate /
        // computed expression (e.g. SUM(quantity x unit price))
        // instead of one raw field, with an optional factor
        // (e.g. 1.1 for a VAT-inclusive payable total). The
        // expression is allowlist-checked here and aggregates
        // lower to synthetic variables, so masking/dependency
        // analysis sees every field it reads.
        Map<String, Object> boundExpression =
                properties.get("expression") instanceof Map<?, ?> rawExpr
                        ? (Map<String, Object>) rawExpr : null;
        if (boundExpression == null
                && !field.matches("[A-Za-z][A-Za-z0-9_]{0,63}")) {
            throw new IllegalArgumentException(
                    "Phần tử SPI thiếu trường dữ liệu hợp lệ");
        }
        Object factorRaw = properties.get("factor");
        double factor = 1d;
        if (factorRaw != null) {
            if (!(factorRaw instanceof Number number)
                    || !Double.isFinite(number.doubleValue())
                    || number.doubleValue() == 0d) {
                throw new IllegalArgumentException(
                        "Hệ số phần tử SPI không hợp lệ");
            }
            factor = number.doubleValue();
        }
        // Amount-words semantics (integrator, parity28 merge):
        // the element reads the TOTAL by default in aggregate
        // bands (SUMMARY/TITLE = report total, GROUP_FOOTER =
        // group total) — designer placement already redirects
        // SPI there as an aggregate element, but expanding to
        // the raw FIELD printed the first/last detail row's
        // amount in words. DETAIL keeps row semantics.
        // properties.scope = "ROW" | "TOTAL" overrides the
        // band default; anything else refuses fail-closed.
        String bandType = String.valueOf(band.get("type"));
        Object scopeRaw = properties.get("scope");
        String scope = scopeRaw == null ? null
                : String.valueOf(scopeRaw);
        if (scope != null && !"ROW".equals(scope)
                && !"TOTAL".equals(scope)) {
            throw new IllegalArgumentException(
                    "Phạm vi phần tử SPI không hợp lệ: " + scope);
        }
        boolean total = scope != null ? "TOTAL".equals(scope)
                : "SUMMARY".equals(bandType)
                        || "TITLE".equals(bandType)
                        || "GROUP_FOOTER".equals(bandType);
        Map<String, Object> amountArg;
        if (boundExpression != null) {
            amountArg = expandAmountExpression(boundExpression,
                    element, band, bandType, total,
                    syntheticVariables);
        } else if (total) {
            amountArg = syntheticTotal(element, band, bandType,
                    "SUM",
                    Map.of("kind", "FIELD", "ref", field),
                    syntheticVariables, "");
        } else {
            amountArg = Map.of("kind", "FIELD", "ref", field);
        }
        if (factor != 1d) {
            amountArg = Map.of("kind", "BINARY",
                    "operator", "MULTIPLY",
                    "args", List.of(amountArg,
                            Map.of("kind", "LITERAL",
                                    "value", factor)));
        }
        Map<String, Object> words = Map.of("kind", "FUNCTION",
                "function", descriptor.binding(),
                "args", List.of(amountArg));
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

    /** Synthetic SUM/COUNT/... variable for one aggregate. */
    private Map<String, Object> syntheticTotal(
            Map<String, Object> element, Map<String, Object> band,
            String bandType, String calculation,
            Map<String, Object> rowExpression,
            List<Object> syntheticVariables, String suffix) {
        String elementKey = String.valueOf(
                element.getOrDefault("key", "spi"))
                .replaceAll("[^A-Za-z0-9_]", "_");
        String variableKey = "spiTotal_" + elementKey + suffix;
        Map<String, Object> variable = new LinkedHashMap<>();
        variable.put("key", variableKey);
        variable.put("calculation", calculation);
        if ("GROUP_FOOTER".equals(bandType)
                && band.get("groupKey") != null) {
            variable.put("resetScope", "GROUP");
            variable.put("resetGroup",
                    String.valueOf(band.get("groupKey")));
            variable.put("evaluationTime", "GROUP");
        } else {
            variable.put("resetScope", "REPORT");
            variable.put("evaluationTime", "REPORT");
        }
        variable.put("expression", rowExpression);
        syntheticVariables.add(variable);
        return Map.of("kind", "VARIABLE", "ref", variableKey);
    }

    /**
     * Allowlisted amount expression: FIELD / numeric LITERAL /
     * arithmetic BINARY / aggregate FUNCTION over a row
     * expression. Aggregates become synthetic variables; anything
     * else refuses fail-closed. A plain row expression in a total
     * band is summed (same semantics as the raw-field binding).
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> expandAmountExpression(
            Map<String, Object> expr, Map<String, Object> element,
            Map<String, Object> band, String bandType,
            boolean total, List<Object> syntheticVariables) {
        int[] counter = {0};
        boolean[] sawAggregate = {false};
        Map<String, Object> expanded = expandAmountNode(expr,
                element, band, bandType, syntheticVariables,
                counter, sawAggregate, false);
        if (!sawAggregate[0] && total) {
            return syntheticTotal(element, band, bandType, "SUM",
                    expanded, syntheticVariables, "");
        }
        if (sawAggregate[0] && !total) {
            throw new IllegalArgumentException(
                    "Biểu thức tổng của phần tử SPI phải đặt ở "
                            + "dải tổng kết");
        }
        return expanded;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> expandAmountNode(
            Map<String, Object> expr, Map<String, Object> element,
            Map<String, Object> band, String bandType,
            List<Object> syntheticVariables, int[] counter,
            boolean[] sawAggregate, boolean insideAggregate) {
        String kind = String.valueOf(expr.getOrDefault("kind", ""));
        switch (kind) {
            case "FIELD" -> {
                String ref = String.valueOf(
                        expr.getOrDefault("ref", ""));
                if (!ref.matches("[A-Za-z][A-Za-z0-9_]{0,63}")) {
                    throw new IllegalArgumentException(
                            "Biểu thức phần tử SPI có trường "
                                    + "không hợp lệ: " + ref);
                }
                return Map.of("kind", "FIELD", "ref", ref);
            }
            case "LITERAL" -> {
                if (!(expr.get("value") instanceof Number number)
                        || !Double.isFinite(number.doubleValue())) {
                    throw new IllegalArgumentException(
                            "Biểu thức phần tử SPI chỉ nhận "
                                    + "hằng số");
                }
                return Map.of("kind", "LITERAL",
                        "value", number);
            }
            case "BINARY" -> {
                String operator = String.valueOf(
                        expr.getOrDefault("operator", ""));
                if (!java.util.Set.of("ADD", "SUBTRACT",
                        "MULTIPLY", "DIVIDE").contains(operator)
                        || !(expr.get("args") instanceof List<?> args)
                        || args.size() != 2) {
                    throw new IllegalArgumentException(
                            "Biểu thức phần tử SPI có phép tính "
                                    + "không hỗ trợ: " + operator);
                }
                return Map.of("kind", "BINARY",
                        "operator", operator,
                        "args", List.of(
                                expandAmountNode(
                                        (Map<String, Object>) args.get(0),
                                        element, band, bandType,
                                        syntheticVariables, counter,
                                        sawAggregate, insideAggregate),
                                expandAmountNode(
                                        (Map<String, Object>) args.get(1),
                                        element, band, bandType,
                                        syntheticVariables, counter,
                                        sawAggregate, insideAggregate)));
            }
            case "FUNCTION" -> {
                String function = String.valueOf(
                        expr.getOrDefault("function", ""));
                if (insideAggregate
                        || !java.util.Set.of("SUM", "COUNT",
                                "AVERAGE", "MIN", "MAX")
                                .contains(function)
                        || !(expr.get("args") instanceof List<?> args)
                        || args.size() != 1) {
                    throw new IllegalArgumentException(
                            "Biểu thức phần tử SPI có hàm không "
                                    + "hỗ trợ: " + function);
                }
                sawAggregate[0] = true;
                Map<String, Object> row = expandAmountNode(
                        (Map<String, Object>) args.get(0),
                        element, band, bandType, syntheticVariables,
                        counter, sawAggregate, true);
                counter[0] += 1;
                return syntheticTotal(element, band, bandType,
                        function, row, syntheticVariables,
                        counter[0] == 1 ? "" : "_" + counter[0]);
            }
            default -> throw new IllegalArgumentException(
                    "Biểu thức phần tử SPI không hỗ trợ: " + kind);
        }
    }
}
