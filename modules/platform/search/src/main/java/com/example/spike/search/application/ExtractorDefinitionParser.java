package com.example.spike.search.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.search.application.ExtractorDefinition.Extractor;
import com.example.spike.search.application.ExtractorDefinition.VariableProperty;
import com.example.spike.security.api.ModelContentGuard;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Pure parser/validator for variable-extractor definitions (B0).
 * No Spring, no IO: every contract rule from PLAN-20261227 fails
 * with {@link ExtractorDefinitionException} (422) naming the field.
 * Transform expressions are only shape-checked here (flag pairing);
 * compiling them is {@link ExtractorTransform} (B4) at deploy time.
 */
public final class ExtractorDefinitionParser {

    /** QA D8 caps: key/name/to/filter.name/scope/property names
     *  fit the varchar(255) columns and index keys they land in;
     *  transform expressions get a wider but bounded cap. */
    static final int MAX_NAME_LENGTH = 255;
    static final int MAX_EXPRESSION_LENGTH = 2000;

    private ExtractorDefinitionParser() {
    }

    /**
     * Parse {@code body}; when {@code expectedKey} is non-null the
     * body's {@code key} (if present) must equal it and the result
     * carries {@code expectedKey}. The returned content is a deep
     * copy with key/name normalized, unknown fields verbatim.
     */
    public static ExtractorDefinition parse(JsonNode body,
                                            String expectedKey) {
        if (body == null || !body.isObject()) {
            throw invalid("Variable extractor model body must be a "
                    + "JSON object");
        }
        ObjectNode content = (ObjectNode) body.deepCopy();
        // QA D5: unknown fields round-trip verbatim, so the whole
        // content (known + unknown, recursively) must pass the
        // credential guard: a sensitive-looking key carrying a
        // plain value is 422, only secret:// references pass.
        ModelContentGuard.rejectCredentials(content,
                ExtractorDefinitionParser::invalid);
        // QA D5 (final round): the shared guard's word list only
        // catches compounds (accessToken, authorization, ...);
        // the standalone keys token/bearer/auth/pwd slip through
        // it. Extractor content gets this extra recursive scan
        // here instead of widening the shared guard for every
        // other module: such a key carrying a plain string is
        // 422, only a secret:// reference passes. Non-string
        // values (object/array/number/boolean/null) are not
        // credential material and pass, recursing into containers.
        rejectStandaloneCredentialKeys(content, "");
        String key = parseKey(content, expectedKey);
        requireMaxLength(key, "key", MAX_NAME_LENGTH);
        String name = text(content, "name");
        requireMaxLength(name, "name", MAX_NAME_LENGTH);
        if (name == null) {
            name = key;
        }
        content.put("key", key);
        content.put("name", name);

        String extendsType = text(content, "extends");
        if (extendsType == null
                || !ExtractorDefinition.EXTENDS_TYPES
                        .contains(extendsType)) {
            throw invalid("Field 'extends' must be one of "
                    + ExtractorDefinition.EXTENDS_TYPES);
        }

        List<VariableProperty> properties =
                parseVariableProperties(content.get("variableProperties"));
        Map<String, VariableProperty> declared = new LinkedHashMap<>();
        for (VariableProperty property : properties) {
            declared.put(property.name(), property);
        }
        List<Extractor> extractors = parseExtractors(
                content.get("variableExtractors"), declared);
        return new ExtractorDefinition(key, name, extendsType,
                List.copyOf(properties), List.copyOf(extractors),
                content);
    }

    /** Standalone credential keys the shared guard misses. */
    private static final java.util.Set<String>
            STANDALONE_CREDENTIAL_KEYS =
            java.util.Set.of("token", "bearer", "auth", "pwd");

    private static void rejectStandaloneCredentialKeys(JsonNode node,
                                                       String path) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            for (var entry : node.properties()) {
                String fieldPath = path.isEmpty() ? entry.getKey()
                        : path + "." + entry.getKey();
                JsonNode value = entry.getValue();
                if (STANDALONE_CREDENTIAL_KEYS.contains(entry.getKey()
                        .toLowerCase(java.util.Locale.ROOT))
                        && value != null && value.isString()
                        && !value.asText().trim()
                                .startsWith("secret://")) {
                    throw invalid("Field '" + fieldPath
                            + "' must not carry a credential value;"
                            + " use a secret:// reference");
                }
                rejectStandaloneCredentialKeys(value, fieldPath);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                rejectStandaloneCredentialKeys(node.get(i),
                        path + "[" + i + "]");
            }
        }
    }

    private static String parseKey(ObjectNode content,
                                   String expectedKey) {
        String bodyKey = text(content, "key");
        if (expectedKey != null && bodyKey != null
                && !expectedKey.equals(bodyKey)) {
            throw invalid("Field 'key' must match the path key '"
                    + expectedKey + "'");
        }
        String key = expectedKey != null ? expectedKey : bodyKey;
        if (key == null
                || !ExtractorDefinition.KEY_PATTERN.matcher(key)
                        .matches()) {
            throw invalid("Field 'key' is required and must match "
                    + ExtractorDefinition.KEY_PATTERN.pattern());
        }
        return key;
    }

    /**
     * Two accepted shapes, one canonical list: the authoring array
     * {@code [{name,type,analyzer}]} (FE) and the documented object
     * map {@code {field:{type,analyzer}}} [docs]. The stored content
     * keeps whichever shape was written verbatim; only the parsed
     * {@link VariableProperty} list is canonical.
     */
    private static List<VariableProperty> parseVariableProperties(
            JsonNode node) {
        List<VariableProperty> result = new ArrayList<>();
        if (node == null || node.isNull()) {
            return result;
        }
        if (!node.isArray() && !node.isObject()) {
            throw invalid("Field 'variableProperties' must be an "
                    + "array or an object map");
        }
        if (node.size()
                > ExtractorDefinition.MAX_VARIABLE_PROPERTIES) {
            throw invalid("Field 'variableProperties' allows at most "
                    + ExtractorDefinition.MAX_VARIABLE_PROPERTIES
                    + " fields");
        }
        // Normalize both shapes to (name, spec) pairs, order kept.
        List<Map.Entry<String, JsonNode>> entries = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (!item.isObject()) {
                    throw invalid("variableProperties entries must be "
                            + "objects");
                }
                entries.add(new java.util.AbstractMap.SimpleEntry<>(
                        text(item, "name"), item));
            }
        } else {
            for (var entry : node.properties()) {
                if (!entry.getValue().isObject()) {
                    throw invalid("variableProperties." + entry.getKey()
                            + " must be an object");
                }
                String innerName = text(entry.getValue(), "name");
                if (innerName != null
                        && !innerName.equals(entry.getKey())) {
                    throw invalid("variableProperties." + entry.getKey()
                            + ".name must match the field name");
                }
                entries.add(Map.entry(entry.getKey(),
                        entry.getValue()));
            }
        }
        for (Map.Entry<String, JsonNode> entry : entries) {
            JsonNode item = entry.getValue();
            String fieldName = entry.getKey();
            requireFieldName(fieldName, "variableProperties[].name");
            requireMaxLength(fieldName, "variableProperties[].name",
                    MAX_NAME_LENGTH);
            if (ExtractorDefinition.RESERVED_FIELD_NAMES
                    .contains(fieldName)) {
                throw invalid("variableProperties field '" + fieldName
                        + "' is reserved");
            }
            requireNotSensitive(fieldName, "variableProperties[].name");
            for (VariableProperty seen : result) {
                if (seen.name().equals(fieldName)) {
                    throw invalid("Duplicate variableProperties field '"
                            + fieldName + "'");
                }
            }
            String type = requireType(text(item, "type"),
                    "variableProperties[].type");
            String analyzer = text(item, "analyzer");
            if (analyzer == null) {
                analyzer = ExtractorDefinition.ANALYZER_KEYWORD;
            } else if (!ExtractorDefinition.ANALYZERS
                    .contains(analyzer)) {
                throw invalid("variableProperties[].analyzer must be "
                        + "one of " + ExtractorDefinition.ANALYZERS);
            }
            if (!ExtractorDefinition.TYPE_STRING.equals(type)
                    && !ExtractorDefinition.ANALYZER_KEYWORD
                            .equals(analyzer)) {
                throw invalid("variableProperties field '" + fieldName
                        + "': analyzer '" + analyzer
                        + "' applies to string fields only");
            }
            result.add(new VariableProperty(fieldName, type, analyzer));
        }
        return result;
    }

    private static List<Extractor> parseExtractors(
            JsonNode node, Map<String, VariableProperty> declared) {
        List<Extractor> result = new ArrayList<>();
        if (node == null || node.isNull()) {
            return result;
        }
        if (!node.isArray()) {
            throw invalid("Field 'variableExtractors' must be an array");
        }
        if (node.size() > ExtractorDefinition.MAX_EXTRACTORS) {
            throw invalid("Field 'variableExtractors' allows at most "
                    + ExtractorDefinition.MAX_EXTRACTORS + " extractors");
        }
        Map<String, Integer> targets = new LinkedHashMap<>();
        int index = 0;
        for (JsonNode item : node) {
            index++;
            result.add(parseExtractor(item, index, declared, targets));
        }
        return result;
    }

    private static Extractor parseExtractor(
            JsonNode item, int index,
            Map<String, VariableProperty> declared,
            Map<String, Integer> targets) {
        String at = "variableExtractors[" + (index - 1) + "]";
        if (!item.isObject()) {
            throw invalid(at + " must be an object");
        }
        JsonNode filter = item.get("filter");
        if (filter == null || !filter.isObject()) {
            throw invalid(at + ".filter must be an object");
        }
        for (var entry : filter.properties()) {
            if (!entry.getKey().equals("name")
                    && !entry.getKey().equals("scopeDefinitionKey")) {
                throw invalid(at + ".filter." + entry.getKey()
                        + " is not supported (only name and "
                        + "scopeDefinitionKey)");
            }
        }
        String filterName = text(filter, "name");
        if (filterName == null) {
            throw invalid(at + ".filter.name is required");
        }
        requireNotSensitive(filterName, at + ".filter.name");
        requireMaxLength(filterName, at + ".filter.name",
                MAX_NAME_LENGTH);
        // Explicit null scope is meaningful: matches any scope
        // definition. Absent behaves the same; the verbatim content
        // keeps whichever form was written.
        String scopeDefinitionKey = null;
        JsonNode scope = filter.get("scopeDefinitionKey");
        if (scope != null && !scope.isNull()) {
            if (!scope.isString() || scope.asText().isBlank()) {
                throw invalid(at + ".filter.scopeDefinitionKey must "
                        + "be a non-blank string or null");
            }
            scopeDefinitionKey = scope.asText().trim();
            requireMaxLength(scopeDefinitionKey,
                    at + ".filter.scopeDefinitionKey",
                    MAX_NAME_LENGTH);
        }

        String to = text(item, "to");
        requireFieldName(to, at + ".to");
        requireMaxLength(to, at + ".to", MAX_NAME_LENGTH);
        requireNotSensitive(to, at + ".to");
        // QA D6: reserved names collide with indexed item fields
        // in BOTH modes; a virtual variable named e.g. "status"
        // would shadow the item field in variables.<name> queries.
        if (ExtractorDefinition.RESERVED_FIELD_NAMES.contains(to)) {
            throw invalid(at + ".to '" + to + "' is reserved");
        }
        if (targets.putIfAbsent(to, index) != null) {
            throw invalid("Duplicate extractor target '" + to + "'");
        }
        String type = requireType(text(item, "type"), at + ".type");

        String path = null;
        List<String> segments = List.of();
        JsonNode pathNode = item.get("path");
        if (pathNode != null && !pathNode.isNull()) {
            if (!pathNode.isString()) {
                throw invalid(at + ".path must be a JSON Pointer "
                        + "string");
            }
            path = pathNode.asText();
            segments = parsePointer(path, at + ".path");
        }

        if (path == null) {
            VariableProperty property = declared.get(to);
            if (property == null) {
                throw invalid(at + ": custom field '" + to
                        + "' must be declared in variableProperties "
                        + "(or give the extractor a path)");
            }
            if (!property.type().equals(type)) {
                throw invalid(at + ": type '" + type
                        + "' does not match variableProperties field '"
                        + to + "' of type '" + property.type() + "'");
            }
        } else if (declared.containsKey(to)) {
            throw invalid(at + ": virtual variable '" + to
                    + "' overlaps the declared custom field of the "
                    + "same name");
        }

        boolean transform = false;
        JsonNode transformNode = item.get("transform");
        if (transformNode != null && !transformNode.isNull()) {
            if (!transformNode.isBoolean()) {
                throw invalid(at + ".transform must be a boolean");
            }
            transform = transformNode.asBoolean();
        }
        String expression = text(item, "transformExpression");
        // Cap the raw stored length too (content is verbatim;
        // trailing-space padding must not bypass the bound).
        JsonNode expressionNode = item.get("transformExpression");
        requireMaxLength(expressionNode != null
                        && expressionNode.isString()
                        ? expressionNode.asText() : expression,
                at + ".transformExpression",
                MAX_EXPRESSION_LENGTH);
        if (transform && expression == null) {
            throw invalid(at + ".transformExpression is required "
                    + "when transform is true");
        }
        if (!transform && expression != null) {
            throw invalid(at + ".transformExpression requires "
                    + "transform: true");
        }
        return new Extractor(filterName, scopeDefinitionKey, path,
                segments, to, type, transform, expression);
    }

    /**
     * JSON Pointer (RFC 6901) segments, decoded. The empty pointer
     * (whole document) is rejected: extracting the entire variable
     * value is never the intent and would bypass per-field masking.
     */
    static List<String> parsePointer(String path, String at) {
        if (path.length() > ExtractorDefinition.MAX_PATH_LENGTH) {
            throw invalid(at + " exceeds "
                    + ExtractorDefinition.MAX_PATH_LENGTH + " characters");
        }
        if (path.isEmpty() || !path.startsWith("/")) {
            throw invalid(at + " must be a JSON Pointer starting "
                    + "with '/'");
        }
        String[] raw = path.substring(1).split("/", -1);
        if (raw.length > ExtractorDefinition.MAX_PATH_DEPTH) {
            throw invalid(at + " exceeds depth "
                    + ExtractorDefinition.MAX_PATH_DEPTH);
        }
        List<String> segments = new ArrayList<>(raw.length);
        for (String segment : raw) {
            if (segment.isEmpty()) {
                throw invalid(at + " contains an empty segment");
            }
            String decoded = decodeSegment(segment, at);
            requireNotSensitive(decoded, at + " segment");
            segments.add(decoded);
        }
        return List.copyOf(segments);
    }

    private static String decodeSegment(String segment, String at) {
        StringBuilder decoded = new StringBuilder(segment.length());
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (c != '~') {
                decoded.append(c);
                continue;
            }
            if (i + 1 >= segment.length()) {
                throw invalid(at + " has a dangling '~' escape");
            }
            char next = segment.charAt(++i);
            if (next == '0') {
                decoded.append('~');
            } else if (next == '1') {
                decoded.append('/');
            } else {
                throw invalid(at + " has an invalid '~" + next
                        + "' escape (only ~0 and ~1)");
            }
        }
        return decoded.toString();
    }

    private static void requireMaxLength(String value, String at,
                                         int max) {
        if (value != null && value.length() > max) {
            throw invalid(at + " exceeds " + max + " characters");
        }
    }

    private static void requireFieldName(String name, String at) {
        if (name == null || !ExtractorDefinition.FIELD_NAME_PATTERN
                .matcher(name).matches()) {
            throw invalid(at + " is required and must match "
                    + ExtractorDefinition.FIELD_NAME_PATTERN.pattern());
        }
    }

    private static String requireType(String type, String at) {
        if (type == null
                || !ExtractorDefinition.FIELD_TYPES.contains(type)) {
            throw invalid(at + " must be one of "
                    + ExtractorDefinition.FIELD_TYPES);
        }
        return type;
    }

    private static void requireNotSensitive(String name, String at) {
        if (ExtractorDefinition.isSensitive(name)) {
            throw invalid(at + " '" + name
                    + "' looks sensitive and can never be extracted");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : null;
    }

    private static ExtractorDefinitionException invalid(
            String message) {
        return new ExtractorDefinitionException(message);
    }
}
