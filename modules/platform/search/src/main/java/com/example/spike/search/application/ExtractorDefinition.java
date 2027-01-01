package com.example.spike.search.application;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.node.ObjectNode;

/**
 * Parsed variable-extractor model definition (B0, PLAN-20261227).
 * Content keeps the documented shape verbatim
 * {@code {key,name,version,extends,variableProperties,
 * variableExtractors[{filter,path?,to,type,transform?,
 * transformExpression?}]}} [docs]; unknown fields round-trip in
 * {@link #content()} untouched.
 *
 * <p>Two modes [own-decision D3]: an extractor with {@code path}
 * produces a virtual variable named {@code to}; without {@code path}
 * it fills the custom field {@code to}, which must be declared in
 * {@code variableProperties}. Overlap between the two namespaces is
 * ambiguous and rejected at parse time.
 */
public record ExtractorDefinition(
        String key,
        String name,
        String extendsType,
        List<VariableProperty> variableProperties,
        List<Extractor> variableExtractors,
        ObjectNode content) {

    /** One declared custom field of the extended item type. */
    public record VariableProperty(String name, String type,
                                   String analyzer) {
    }

    /**
     * One extraction rule. {@code scopeDefinitionKey} is null when
     * absent or explicitly null (matches any scope definition);
     * {@code path} is null in custom-field mode, otherwise the JSON
     * Pointer as written plus its decoded segments.
     */
    public record Extractor(String filterName,
                            String scopeDefinitionKey,
                            String path,
                            List<String> pathSegments,
                            String to,
                            String type,
                            boolean transform,
                            String transformExpression) {

        public boolean customFieldMode() {
            return path == null;
        }
    }

    public static final String EXTENDS_TASKS = "tasks";
    public static final String EXTENDS_CASE_INSTANCES =
            "case-instances";
    public static final String EXTENDS_PROCESS_INSTANCES =
            "process-instances";
    public static final String EXTENDS_WORK = "work";
    public static final Set<String> EXTENDS_TYPES = Set.of(
            EXTENDS_TASKS, EXTENDS_CASE_INSTANCES,
            EXTENDS_PROCESS_INSTANCES, EXTENDS_WORK);

    public static final Set<String> FIELD_TYPES = Set.of(
            "string", "integer", "long", "double", "boolean", "date");
    public static final String TYPE_STRING = "string";

    public static final String ANALYZER_KEYWORD = "keyword";
    public static final String ANALYZER_WHITESPACE = "whitespace";
    public static final String ANALYZER_STANDARD = "standard";
    public static final Set<String> ANALYZERS = Set.of(
            ANALYZER_KEYWORD, ANALYZER_WHITESPACE, ANALYZER_STANDARD);

    public static final int MAX_EXTRACTORS = 100;
    public static final int MAX_VARIABLE_PROPERTIES = 50;
    public static final int MAX_PATH_LENGTH = 512;
    public static final int MAX_PATH_DEPTH = 32;

    /** Model key, same vocabulary as action models. */
    public static final Pattern KEY_PATTERN =
            Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");
    /** Custom-field / virtual-variable target name. */
    public static final Pattern FIELD_NAME_PATTERN =
            Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

    /**
     * Names a custom field may not take: they collide with indexed
     * item fields or the synthetic {@code variables.*} query row
     * [own-decision].
     */
    public static final Set<String> RESERVED_FIELD_NAMES = Set.of(
            "id", "tenantId", "type", "definitionKey",
            "definitionName", "name", "businessKey", "businessStatus",
            "state", "status", "assignee", "owner", "startedBy",
            "parentId", "scopeType", "candidateUsers",
            "candidateGroups", "participants", "watchers",
            "policyKeys", "variables", "searchText", "startTime",
            "endTime", "dueDate", "completed", "deleted", "indexedAt");

    /**
     * Secret-looking names are never extracted (D10 masking, same
     * regex as the legacy extractor): applies to filter.name, path
     * segments, {@code to} and variableProperties names, checked
     * before any transform runs.
     */
    public static final Pattern SENSITIVE_NAME = Pattern.compile(
            "(?i).*(password|passwd|pwd|secret|token|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key|authorization"
                    + "|credential|session|cookie|bearer|jwt).*");

    public static boolean isSensitive(String name) {
        return name != null && SENSITIVE_NAME.matcher(name).matches();
    }
}
