package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.ValidationProblem;

import tools.jackson.databind.JsonNode;

/**
 * Gate B: enriches validator problems with the exact element and
 * config field they belong to, derived from the structured path
 * ({@code components[i].components[j]}) and the field named in the
 * message, so a publish blocker can be mapped back to the element in
 * the designer. Never changes problemId/code/message: enrichment is
 * additive, and a problem whose element cannot be resolved keeps its
 * original path.
 */
public final class ProblemEnrichment {

    private static final Pattern COMPONENT_STEP =
            Pattern.compile("components\\[(\\d+)]");

    /** Config fields a missing/invalid-config message can name, most
     *  specific first so e.g. definitionKey wins over key. */
    private static final List<String> KNOWN_FIELDS = List.of(
            "planItemDefinitionId", "definitionKey", "actionKey",
            "typeKey", "serviceKey", "operationKey", "channelKey",
            "eventKey", "formKey", "datasource", "pageDatasource",
            "collectionKey", "dictionaryKey", "recordBinding", "srcs",
            "src", "query", "action", "columns", "variable", "href",
            "expression", "script", "items", "options", "text", "label",
            "kanban", "calendar", "gridData", "name", "components",
            "outcomes", "condition", "key");

    private ProblemEnrichment() {
    }

    /** Exact-duplicate dedup (full record equality), order kept. */
    public static List<ValidationProblem> dedupExact(
            List<ValidationProblem> problems) {
        return problems == null ? List.of()
                : List.copyOf(new java.util.LinkedHashSet<>(problems));
    }

    public static List<ValidationProblem> enrich(JsonNode content,
                                                 List<ValidationProblem> problems) {
        List<ValidationProblem> enriched = new ArrayList<>(problems.size());
        for (ValidationProblem problem : problems) {
            ValidationProblem one = enrichOne(content, problem);
            // The same rule can fire from two validator branches
            // (display + shared security); report it once.
            boolean duplicate = enriched.stream().anyMatch(existing ->
                    existing.problemId().equals(one.problemId())
                            && java.util.Objects.equals(existing.path(),
                                    one.path())
                            && java.util.Objects.equals(existing.message(),
                                    one.message()));
            if (!duplicate) {
                enriched.add(one);
            }
        }
        return dedupExact(enriched);
    }

    private static ValidationProblem enrichOne(JsonNode content,
                                               ValidationProblem problem) {
        String field = problem.field() != null ? problem.field()
                : fieldNamedIn(problem.message());
        JsonNode element = resolveElement(content, problem.path());
        String elementId = element == null ? null
                : text(element, FormFields.ID);
        String elementType = element == null ? null
                : text(element, FormFields.TYPE);
        String path = problem.path();
        if (field != null && path != null
                && path.startsWith("components[")
                && !path.endsWith("." + field)) {
            path = path + "." + field;
        } else if (field != null && (path == null
                || "components".equals(path))) {
            path = field;
        }
        if (elementId == null && elementType == null && field == null) {
            return problem;
        }
        return problem.withElement(elementId, elementType, field, path);
    }

    private static String fieldNamedIn(String message) {
        if (message == null) {
            return null;
        }
        for (String field : KNOWN_FIELDS) {
            if (Pattern.compile("\\b" + Pattern.quote(field) + "\\b")
                    .matcher(message).find()) {
                return field;
            }
        }
        return null;
    }

    /** Walks components[i] steps; nested steps look in the element's
     *  own components/detailComponents (tabs/steps/sections groups are
     *  flattened in document order as a fallback). */
    private static JsonNode resolveElement(JsonNode content, String path) {
        if (content == null || !content.isObject() || path == null) {
            return null;
        }
        Matcher matcher = COMPONENT_STEP.matcher(path);
        JsonNode current = null;
        JsonNode container = content;
        boolean any = false;
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            JsonNode children = childrenOf(container);
            if (children == null || index >= children.size()) {
                return current;
            }
            current = children.get(index);
            container = current;
            any = true;
        }
        return any && current != null && current.isObject() ? current : null;
    }

    private static JsonNode childrenOf(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode components = node.get(FormFields.COMPONENTS);
        if (components != null && components.isArray()) {
            return components;
        }
        JsonNode detail = node.get(FormFields.DETAIL_COMPONENTS);
        return detail != null && detail.isArray() ? detail : null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() && !value.asString().isBlank()
                ? value.asString() : null;
    }
}
