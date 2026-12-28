package com.example.spike.search.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Pure variable-extractor engine (B3, PLAN-20261227): applicable
 * definitions + one item's variables in, extracted virtual
 * variables + custom fields + warnings out. No I/O, no Spring;
 * indexing and preview share it.
 *
 * <p>Contract with BE-A: input definitions are the parsed
 * {@link ExtractorDefinition} (B0) wrapped with their deployed
 * version; transforms evaluate through {@link ExtractorTransform}
 * (B4) after the sensitive-name check (D10). Every failure —
 * missing path, non-scalar leaf, coercion, transform, caps — is a
 * warning naming the target only (never a value), never an
 * exception: extraction must not fail indexing.
 *
 * <p>Applicability: {@code extends} gates the item type
 * (tasks/case-instances/process-instances/work); a task also
 * inherits a case/process definition of its parent (legacy parity).
 * {@code scopeDefinitionKey} null (absent or explicit) matches any
 * scope; otherwise it must equal the item's own definition key or
 * its parent definition key (for an inherited task definition, the
 * parent key).
 *
 * <p>Winner rule (QA D4, deterministic): definitions apply in
 * ascending extractor-key order and the later-by-key definition
 * wins on a duplicate target, regardless of definition name or
 * the caller's list order; the {@value #MAX_TARGETS}-target cap
 * is consumed in that same key order and blocks only NEW
 * targets — overwriting an already-extracted target is always
 * allowed, even past the cap, so a later-by-key definition
 * still wins its duplicates. Cross-mode collision (one
 * definition's virtual variable vs another's custom field of the
 * same name): both are stored, the virtual variable wins query
 * lookup and the custom field's analyzer never applies to it
 * (BoolQueryEvaluator).
 */
public final class ExtractorEngine {

    /** One deployed definition version ready to extract. */
    public record Applicable(ExtractorDefinition definition,
                             int version) {
    }

    /**
     * Extraction outcome; maps are insertion-ordered, never null.
     * {@code variableProvenance} stamps each virtual variable with
     * the definition that produced it (QA D1) so persistence can
     * scrub exactly that definition's rows; legacy variables have
     * no provenance entry.
     */
    public record Result(Map<String, Object> variables,
                         Map<String, SearchIndexItem.CustomField>
                                 customFields,
                         Map<String, String> analyzers,
                         List<String> warnings,
                         Map<String, SearchIndexItem.Provenance>
                                 variableProvenance) {

        public static Result empty() {
            return new Result(Map.of(), Map.of(), Map.of(), List.of(),
                    Map.of());
        }
    }

    static final int MAX_TARGETS = 100;
    static final int MAX_TEXT_LENGTH = 8000;
    static final int MAX_KEYWORD_LENGTH = 1024;
    static final int MAX_JSON_STRING_LENGTH = 256 * 1024;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ZoneId DATE_ZONE =
            ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Object MISSING = new Object();
    private static final Object FAILED = new Object();

    private ExtractorEngine() {
    }

    /**
     * Extract from every applicable definition.
     *
     * @param itemType case/process/task
     * @param ownDefinitionKey the item's definition key (task
     *        definition key for tasks), may be null
     * @param parentDefinitionKey parent case/process definition key
     *        for tasks, may be null
     * @param parentType case/process for tasks, may be null
     */
    public static Result extract(List<Applicable> definitions,
                                 String itemType,
                                 String ownDefinitionKey,
                                 String parentDefinitionKey,
                                 String parentType,
                                 Map<String, Object> variables,
                                 ExtractorTransform transform) {
        Map<String, Object> virtual = new LinkedHashMap<>();
        Map<String, SearchIndexItem.CustomField> custom =
                new LinkedHashMap<>();
        Map<String, SearchIndexItem.Provenance> provenance =
                new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        if (definitions == null || variables == null) {
            return new Result(virtual, custom, Map.of(), warnings,
                    provenance);
        }
        // QA D4: ascending extractor-key order, later-by-key wins.
        List<Applicable> ordered = new ArrayList<>(definitions);
        ordered.sort(java.util.Comparator.comparing(
                applicable -> applicable == null
                        || applicable.definition() == null
                        ? "" : applicable.definition().key()));
        boolean capWarned = false;
        for (Applicable applicable : ordered) {
            if (applicable == null || applicable.definition() == null) {
                continue;
            }
            ExtractorDefinition definition = applicable.definition();
            Map<String, ExtractorDefinition.VariableProperty>
                    properties = new LinkedHashMap<>();
            for (var property : definition.variableProperties()) {
                properties.put(property.name(), property);
            }
            for (ExtractorDefinition.Extractor extractor
                    : definition.variableExtractors()) {
                try {
                    if (!applies(definition, extractor, itemType,
                            ownDefinitionKey, parentDefinitionKey,
                            parentType)) {
                        continue;
                    }
                    boolean isCustom = extractor.customFieldMode();
                    boolean alreadyTarget = isCustom
                            ? custom.containsKey(extractor.to())
                            : virtual.containsKey(extractor.to());
                    if (!alreadyTarget
                            && virtual.size() + custom.size()
                                    >= MAX_TARGETS) {
                        // QA D4: cap blocks only this NEW target.
                        // Never break out: a later-by-key
                        // definition may still overwrite a target
                        // already extracted, and that overwrite
                        // must win regardless of the cap.
                        if (!capWarned) {
                            warnings.add("extractor target cap "
                                    + MAX_TARGETS + " reached");
                            capWarned = true;
                        }
                        continue;
                    }
                    extractOne(applicable, extractor,
                            properties.get(extractor.to()), variables,
                            virtual, custom, provenance, warnings,
                            transform);
                } catch (RuntimeException e) {
                    // Never fail indexing (B3): one bad rule is a
                    // warning, the rest still extract.
                    warnings.add("extractor " + definition.key() + "/"
                            + extractor.to() + " failed: "
                            + e.getClass().getSimpleName());
                }
            }
        }
        Map<String, String> analyzers = new LinkedHashMap<>();
        custom.forEach((field, value) -> analyzers.put(field,
                value.analyzer()));
        // Provenance only for virtual variables still present.
        provenance.keySet().retainAll(virtual.keySet());
        return new Result(virtual, custom, analyzers, warnings,
                provenance);
    }

    /** Whether one extractor rule applies to this item. */
    public static boolean applies(ExtractorDefinition definition,
                                  ExtractorDefinition.Extractor extractor,
                                  String itemType,
                                  String ownDefinitionKey,
                                  String parentDefinitionKey,
                                  String parentType) {
        boolean direct = switch (definition.extendsType()) {
            case ExtractorDefinition.EXTENDS_TASKS ->
                    SearchConstants.TYPE_TASK.equals(itemType);
            case ExtractorDefinition.EXTENDS_CASE_INSTANCES ->
                    SearchConstants.TYPE_CASE.equals(itemType);
            case ExtractorDefinition.EXTENDS_PROCESS_INSTANCES ->
                    SearchConstants.TYPE_PROCESS.equals(itemType);
            case ExtractorDefinition.EXTENDS_WORK -> true;
            default -> false;
        };
        boolean inherited = SearchConstants.TYPE_TASK.equals(itemType)
                && ((ExtractorDefinition.EXTENDS_CASE_INSTANCES
                                .equals(definition.extendsType())
                        && SearchConstants.TYPE_CASE.equals(parentType))
                    || (ExtractorDefinition.EXTENDS_PROCESS_INSTANCES
                                .equals(definition.extendsType())
                        && SearchConstants.TYPE_PROCESS
                                .equals(parentType)));
        if (!direct && !inherited) {
            return false;
        }
        String scope = extractor.scopeDefinitionKey();
        if (scope == null) {
            return true;
        }
        if (inherited && !direct) {
            return scope.equals(parentDefinitionKey);
        }
        return scope.equals(ownDefinitionKey)
                || scope.equals(parentDefinitionKey);
    }

    private static void extractOne(
            Applicable applicable,
            ExtractorDefinition.Extractor extractor,
            ExtractorDefinition.VariableProperty property,
            Map<String, Object> variables,
            Map<String, Object> virtual,
            Map<String, SearchIndexItem.CustomField> custom,
            Map<String, SearchIndexItem.Provenance> provenance,
            List<String> warnings, ExtractorTransform transform) {
        String definitionKey = applicable.definition().key();
        String to = extractor.to();
        boolean isCustom = extractor.customFieldMode();
        // D10 masking before anything reads a value.
        if (ExtractorDefinition.isSensitive(extractor.filterName())
                || ExtractorDefinition.isSensitive(to)
                || extractor.pathSegments() != null
                        && extractor.pathSegments().stream()
                                .anyMatch(ExtractorDefinition
                                        ::isSensitive)) {
            warnings.add("extractor " + definitionKey + "/" + to
                    + " skipped: sensitive name");
            return;
        }
        if (ExtractorDefinition.RESERVED_FIELD_NAMES.contains(to)) {
            warnings.add("extractor " + definitionKey + "/" + to
                    + " skipped: reserved target name");
            return;
        }
        if (isCustom && property == null) {
            warnings.add("extractor " + definitionKey + "/" + to
                    + " skipped: custom field not declared in"
                    + " variableProperties");
            return;
        }
        if (!variables.containsKey(extractor.filterName())) {
            return; // Absent variable is normal, not a warning.
        }
        Object raw = variables.get(extractor.filterName());
        if (!isCustom) {
            raw = walkPath(raw, extractor, definitionKey, warnings);
            if (raw == MISSING || raw == FAILED) {
                return;
            }
        }
        raw = leafScalar(raw, definitionKey, to, warnings);
        if (raw == FAILED) {
            return;
        }
        String type = extractor.type() != null ? extractor.type()
                : isCustom ? property.type() : null;
        if (raw == null && !"null".equals(type)) {
            return; // Explicit null extracts nothing unless typed.
        }
        Object value = raw;
        if (extractor.transform()) {
            try {
                if (transform == null) {
                    throw new IllegalStateException(
                            "transform engine unavailable");
                }
                value = transform.apply(
                        extractor.transformExpression(), raw);
            } catch (RuntimeException e) {
                warnings.add("extractor " + definitionKey + "/" + to
                        + " skipped: transform failed");
                return;
            }
            value = leafScalar(value, definitionKey, to, warnings);
            if (value == FAILED) {
                return;
            }
            if (value == null && !"null".equals(type)) {
                return;
            }
        }
        Object coerced = coerce(value, type, definitionKey, to,
                warnings);
        if (coerced == FAILED) {
            return;
        }
        if (coerced instanceof String text
                && text.length() > MAX_TEXT_LENGTH) {
            coerced = text.substring(0, MAX_TEXT_LENGTH);
            warnings.add("extractor " + definitionKey + "/" + to
                    + " truncated to " + MAX_TEXT_LENGTH + " chars");
        }
        if (!isCustom) {
            virtual.put(to, coerced);
            provenance.put(to, new SearchIndexItem.Provenance(
                    definitionKey, applicable.version()));
            return;
        }
        String analyzer = property.analyzer() != null
                && ExtractorDefinition.ANALYZERS
                        .contains(property.analyzer())
                ? property.analyzer()
                : ExtractorDefinition.ANALYZER_KEYWORD;
        if (ExtractorDefinition.ANALYZER_KEYWORD.equals(analyzer)
                && coerced instanceof String text
                && text.length() > MAX_KEYWORD_LENGTH) {
            warnings.add("extractor " + definitionKey + "/" + to
                    + " skipped: keyword value over "
                    + MAX_KEYWORD_LENGTH + " chars");
            return;
        }
        custom.put(to, new SearchIndexItem.CustomField(to, coerced,
                analyzer, definitionKey, applicable.version()));
    }

    /** JSON Pointer walk over JsonNode/Map/List/JSON-string. */
    private static Object walkPath(
            Object source, ExtractorDefinition.Extractor extractor,
            String definitionKey, List<String> warnings) {
        List<String> segments = extractor.pathSegments();
        if (segments == null) {
            segments = decodePointer(extractor.path());
        }
        if (segments == null
                || segments.size() > ExtractorDefinition.MAX_PATH_DEPTH
                || extractor.path() != null && extractor.path()
                        .length() > ExtractorDefinition.MAX_PATH_LENGTH) {
            warnings.add("extractor " + definitionKey + "/"
                    + extractor.to() + " skipped: invalid path");
            return FAILED;
        }
        Object current = source;
        if (current instanceof String text) {
            if (text.length() > MAX_JSON_STRING_LENGTH) {
                warnings.add("extractor " + definitionKey + "/"
                        + extractor.to()
                        + " skipped: JSON string over 256KB");
                return FAILED;
            }
            try {
                current = MAPPER.readTree(text);
            } catch (RuntimeException e) {
                warnings.add("extractor " + definitionKey + "/"
                        + extractor.to()
                        + " skipped: variable is not JSON");
                return FAILED;
            }
        }
        for (String segment : segments) {
            current = step(current, segment);
            if (current == MISSING) {
                warnings.add("extractor " + definitionKey + "/"
                        + extractor.to() + " skipped: path segment '"
                        + segment + "' not found");
                return MISSING;
            }
        }
        return current;
    }

    private static Object step(Object current, String segment) {
        if (current instanceof JsonNode node) {
            if (node.isObject()) {
                JsonNode child = node.get(segment);
                return child == null ? MISSING : child;
            }
            if (node.isArray()) {
                Integer index = index(segment);
                return index == null || index >= node.size()
                        ? MISSING : node.get(index);
            }
            return MISSING;
        }
        if (current instanceof Map<?, ?> map) {
            return map.containsKey(segment)
                    ? map.get(segment) : MISSING;
        }
        if (current instanceof List<?> list) {
            Integer index = index(segment);
            return index == null || index >= list.size()
                    ? MISSING : list.get(index);
        }
        if (current != null && current.getClass().isArray()) {
            Integer index = index(segment);
            int length = java.lang.reflect.Array.getLength(current);
            return index == null || index >= length ? MISSING
                    : java.lang.reflect.Array.get(current, index);
        }
        return MISSING;
    }

    private static Integer index(String segment) {
        try {
            int value = Integer.parseInt(segment);
            return value < 0 ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<String> decodePointer(String path) {
        if (path == null || path.isEmpty()) {
            return List.of();
        }
        if (!path.startsWith("/")) {
            return null;
        }
        List<String> segments = new ArrayList<>();
        for (String raw : path.substring(1).split("/", -1)) {
            segments.add(raw.replace("~1", "/").replace("~0", "~"));
        }
        return segments;
    }

    /**
     * Leaf must be scalar (or null): maps/lists/JsonNode containers
     * never extract. JsonNode leaves convert to Java scalars;
     * BigDecimal/Float normalize to Long/Double for the typed EAV.
     */
    private static Object leafScalar(Object value, String definitionKey,
                                     String to,
                                     List<String> warnings) {
        if (value instanceof JsonNode node) {
            if (node.isNull() || node.isMissingNode()) {
                return null;
            }
            if (node.isBoolean()) {
                return node.asBoolean();
            }
            if (node.isIntegralNumber()) {
                // QA D9: a JSON integer beyond Long range must warn
                // and skip, never wrap via asLong().
                if (!node.canConvertToLong()) {
                    warnings.add("extractor " + definitionKey + "/"
                            + to + " skipped: integer out of long"
                            + " range");
                    return FAILED;
                }
                return node.asLong();
            }
            if (node.isNumber()) {
                return node.asDouble();
            }
            if (node.isString()) {
                return node.asText();
            }
            warnings.add("extractor " + definitionKey + "/" + to
                    + " skipped: non-scalar leaf");
            return FAILED;
        }
        if (value == null || value instanceof String
                || value instanceof Boolean
                || value instanceof Instant || value instanceof Date
                || value instanceof LocalDate
                || value instanceof LocalDateTime
                || value instanceof OffsetDateTime
                || value instanceof UUID) {
            return value;
        }
        if (value instanceof BigDecimal decimal) {
            if (decimal.stripTrailingZeros().scale() > 0) {
                return decimal.doubleValue();
            }
            // QA D9: exact conversion; overflow warns and skips
            // instead of wrapping via longValue().
            try {
                return decimal.longValueExact();
            } catch (ArithmeticException e) {
                warnings.add("extractor " + definitionKey + "/" + to
                        + " skipped: decimal out of long range");
                return FAILED;
            }
        }
        if (value instanceof java.math.BigInteger big) {
            try {
                return big.longValueExact();
            } catch (ArithmeticException e) {
                warnings.add("extractor " + definitionKey + "/" + to
                        + " skipped: integer out of long range");
                return FAILED;
            }
        }
        if (value instanceof Float number) {
            return number.doubleValue();
        }
        if (value instanceof Byte || value instanceof Short) {
            return ((Number) value).intValue();
        }
        if (value instanceof Number) {
            return value;
        }
        warnings.add("extractor " + definitionKey + "/" + to
                + " skipped: non-scalar leaf");
        return FAILED;
    }

    /**
     * Type coercion table. Declared types are the B0 set
     * (string/integer/long/double/boolean/date); short/uuid/null
     * are accepted as a superset so a future parser widening needs
     * no engine change. No declared type infers the scalar as-is.
     */
    private static Object coerce(Object value, String type,
                                 String definitionKey, String to,
                                 List<String> warnings) {
        if (type == null) {
            return value;
        }
        try {
            return switch (type) {
                case "string" -> value == null ? null
                        : stringValue(value);
                case "integer" -> (int) integral(value,
                        Integer.MIN_VALUE, Integer.MAX_VALUE);
                case "long" -> integral(value, Long.MIN_VALUE,
                        Long.MAX_VALUE);
                case "short" -> (short) integral(value,
                        Short.MIN_VALUE, Short.MAX_VALUE);
                case "double" -> doubleValue(value);
                case "boolean" -> booleanValue(value);
                case "date" -> dateValue(value);
                case "uuid" -> value instanceof UUID uuid ? uuid
                        : UUID.fromString(String.valueOf(value)
                                .trim());
                case "null" -> {
                    if (value != null) {
                        throw new IllegalArgumentException(
                                "non-null value for null type");
                    }
                    yield null;
                }
                default -> {
                    warnings.add("extractor " + definitionKey + "/"
                            + to + " skipped: unknown type " + type);
                    yield FAILED;
                }
            };
        } catch (RuntimeException e) {
            warnings.add("extractor " + definitionKey + "/" + to
                    + " skipped: cannot coerce to " + type);
            return FAILED;
        }
    }

    private static String stringValue(Object value) {
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return String.valueOf(value);
    }

    private static long integral(Object value, long min, long max) {
        long result;
        if (value instanceof Number number) {
            BigDecimal decimal = new BigDecimal(number.toString());
            result = decimal.longValueExact();
        } else if (value instanceof String text) {
            result = new BigDecimal(text.trim()).longValueExact();
        } else {
            throw new IllegalArgumentException("not integral");
        }
        if (result < min || result > max) {
            throw new IllegalArgumentException("out of range");
        }
        return result;
    }

    private static double doubleValue(Object value) {
        double result;
        if (value instanceof Number number) {
            result = number.doubleValue();
        } else if (value instanceof String text) {
            result = Double.parseDouble(text.trim());
        } else {
            throw new IllegalArgumentException("not numeric");
        }
        if (Double.isNaN(result) || Double.isInfinite(result)) {
            throw new IllegalArgumentException("not finite");
        }
        return result;
    }

    private static boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text) {
            if ("true".equalsIgnoreCase(text.trim())) {
                return true;
            }
            if ("false".equalsIgnoreCase(text.trim())) {
                return false;
            }
        }
        throw new IllegalArgumentException("not boolean");
    }

    /** Dates normalize to Instant; local dates use the business zone. */
    private static Instant dateValue(Object value) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Date date) {
            return date.toInstant();
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        if (value instanceof LocalDateTime local) {
            return local.atZone(DATE_ZONE).toInstant();
        }
        if (value instanceof LocalDate local) {
            return local.atStartOfDay(DATE_ZONE).toInstant();
        }
        if (value instanceof Number) {
            // QA D9: epoch millis convert exactly — a BigInteger/
            // BigDecimal/Double beyond long range (or fractional)
            // must warn and skip via coerce's catch, never wrap
            // or saturate via longValue().
            return Instant.ofEpochMilli(integral(value,
                    Long.MIN_VALUE, Long.MAX_VALUE));
        }
        String text = String.valueOf(value).trim();
        try {
            return Instant.parse(text);
        } catch (RuntimeException ignored) {
            // Try the next documented shape below.
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (RuntimeException ignored) {
            // Try the next documented shape below.
        }
        try {
            return LocalDateTime.parse(text).atZone(DATE_ZONE)
                    .toInstant();
        } catch (RuntimeException ignored) {
            return LocalDate.parse(text).atStartOfDay(DATE_ZONE)
                    .toInstant();
        }
    }
}
