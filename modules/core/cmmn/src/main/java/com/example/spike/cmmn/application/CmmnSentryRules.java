package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ExpressionSyntaxChecker;
import static com.example.spike.cmmn.application.CmmnValidationContext.STANDARD_EVENTS;
import static com.example.spike.cmmn.application.CmmnValidationContext.OCCUR_ONLY_TYPES;
import static com.example.spike.cmmn.application.CmmnValidationContext.EVENT_OCCUR;
import static com.example.spike.cmmn.application.CmmnValidationContext.KIND_ENTRY;
import static com.example.spike.cmmn.application.CmmnValidationContext.KIND_EXIT;
import static com.example.spike.cmmn.application.CmmnValidationContext.normalizedType;
import static com.example.spike.cmmn.application.CmmnValidationContext.propsText;
import static com.example.spike.cmmn.application.CmmnValidationContext.isContainer;

/**
 * Edge, sentry and condition-syntax rules (registry phases {@code graph}/{@code condition}).
 * Method bodies moved verbatim from {@code CmmnValidator} (step 7f);
 * execution order lives only in the {@code CmmnValidator} rule
 * registry — never sort or regroup rules by phase.
 */
final class CmmnSentryRules {

    private CmmnSentryRules() {
    }

    static void validateEdges(CmmnValidationContext ctx) {
        if (!ctx.graphActive) {
            return;
        }
        JsonNode content = ctx.content;
        Map<String, JsonNode> nodesById = ctx.nodesById;
        Map<String, String> typesById = ctx.typesById;
        List<ValidationProblem> problems = ctx.problems;
        JsonNode edges = JsonNodes.array(content, "edges");
        if (edges == null) {
            return;
        }
        for (JsonNode edge : edges) {
            String edgeId = JsonNodes.text(edge, "id");
            String source = JsonNodes.text(edge, "source");
            String target = JsonNodes.text(edge, "target");
            if (source == null || !nodesById.containsKey(source)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_EDGE_SOURCE_UNKNOWN,
                        source == null ? "Edge '" + edgeId + "' is missing its source"
                                : "Edge '" + edgeId + "' source '" + source
                                        + "' is not a node"));
            }
            if (target == null || !nodesById.containsKey(target)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_EDGE_TARGET_UNKNOWN,
                        target == null ? "Edge '" + edgeId + "' is missing its target"
                                : "Edge '" + edgeId + "' target '" + target
                                        + "' is not a node"));
            }
            String edgeEvent = propsText(edge, "standardEvent", "event");
            String edgeSourceType = source == null ? null
                    : typesById.get(source);
            if (edgeSourceType != null && edgeEvent != null
                    && OCCUR_ONLY_TYPES.contains(edgeSourceType)
                    && !EVENT_OCCUR.equals(normalizedType(edgeEvent))) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                        "Sentry '" + edgeId + "' waits for '" + edgeEvent
                                + "' from '" + source + "', but a listener"
                                + " or milestone only emits 'occur'; the"
                                + " sentry would never fire"));
            }
            if (source != null && source.equals(target)) {
                // A self-loop sentry can never fire (the item waits for
                // itself); it must not validate/deploy silently.
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_SENTRY_SOURCE_EQUALS_TARGET,
                        "Edge '" + edgeId + "' source and target are both '"
                                + source + "'; a step cannot wait for itself"));
            }
        }
    }

    static void validateSentries(CmmnValidationContext ctx) {
        if (!ctx.graphActive) {
            return;
        }
        JsonNode content = ctx.content;
        Map<String, JsonNode> nodesById = ctx.nodesById;
        Map<String, String> typesById = ctx.typesById;
        List<ValidationProblem> problems = ctx.problems;
        List<Sentry> sentries = new ArrayList<>();
        collectSentries(JsonNodes.array(content, "sentries"), null, sentries);
        collectSentries(JsonNodes.array(content, "entrySentries"), KIND_ENTRY, sentries);
        collectSentries(JsonNodes.array(content, "exitSentries"), KIND_EXIT, sentries);

        Set<String> sentryIds = new HashSet<>();
        for (Sentry sentry : sentries) {
            if (sentry.id() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_ID_MISSING,
                        "Every sentry needs an id"));
            } else if (!sentryIds.add(sentry.id())) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_ID_DUPLICATE,
                        "Duplicate sentry id '" + sentry.id() + "'"));
            }
            String label = sentry.id() == null ? "<no id>" : sentry.id();
            if (sentry.kind() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_KIND_INVALID,
                        "Sentry '" + label + "' kind must be entry or exit"));
            }
            if (sentry.targetId() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_TARGET_MISSING,
                        "Sentry '" + label + "' has no target plan item"));
            } else if (!nodesById.containsKey(sentry.targetId())) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_TARGET_UNKNOWN,
                        "Sentry '" + label + "' target '" + sentry.targetId()
                                + "' is not a node"));
            } else if (KIND_EXIT.equals(sentry.kind())
                    && !isContainer(typesById.get(sentry.targetId()))) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_SENTRY_EXIT_TARGET_NOT_STAGE,
                        "Exit sentry '" + label + "' target '" + sentry.targetId()
                                + "' is not a stage or plan fragment"));
            }
            if (sentry.sources().isEmpty() && sentry.condition() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_SOURCE_MISSING,
                        "Sentry '" + label + "' needs a source plan item or a condition"));
            }
            for (Source source : sentry.sources()) {
                if (source.sourceId() == null
                        || !nodesById.containsKey(source.sourceId())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_SOURCE_UNKNOWN,
                            "Sentry '" + label + "' source '" + source.sourceId()
                                    + "' is not a node"));
                } else if (source.sourceId().equals(sentry.targetId())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_SOURCE_EQUALS_TARGET,
                            "Sentry '" + label + "' source and target are both '"
                                    + source.sourceId() + "'"));
                }
                if (source.standardEvent() != null
                        && !STANDARD_EVENTS.contains(normalizedType(source.standardEvent()))) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                            "Sentry '" + label + "' standard event '"
                                    + source.standardEvent() + "' is not a CMMN event"));
                }
                // Ghost source already errors above as
                // CMMN_SENTRY_SOURCE_UNKNOWN; its type is unknown,
                // so the occur-only check must not run (and
                // Set.of(...).contains(null) would NPE instead of
                // reporting the dangling source, §7 fail-closed).
                String sourceType = source.sourceId() == null ? null
                        : typesById.get(source.sourceId());
                if (sourceType != null
                        && OCCUR_ONLY_TYPES.contains(sourceType)
                        && source.standardEvent() != null
                        && !EVENT_OCCUR.equals(normalizedType(
                                source.standardEvent()))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                            "Sentry '" + label + "' waits for '"
                                    + source.standardEvent() + "' from '"
                                    + source.sourceId() + "', but a listener"
                                    + " or milestone only emits 'occur'; the"
                                    + " sentry would never fire"));
                }
                if ("casefileitem".equals(typesById.get(source.sourceId()))
                        && source.standardEvent() != null
                        && "delete".equals(normalizedType(
                                source.standardEvent()))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CASE_FILE_TRANSITION_NOT_SUPPORTED,
                            "Sentry '" + label + "' waits for case file "
                                    + "item '" + source.sourceId()
                                    + "' to be deleted, which cannot run; "
                                    + "deploy is blocked"));
                }
            }
            // Condition syntax (closed ${...} and EL grammar) is an
            // error in validateConditionSyntax, shared with the XML
            // if-parts; no separate warning here.
        }
    }

    record Source(String sourceId, String standardEvent) {
    }

    record Sentry(String id, String kind, String targetId,
                          List<Source> sources, String condition) {
    }

    static void collectSentries(JsonNode array, String forcedKind, List<Sentry> sentries) {
        if (array == null) {
            return;
        }
        for (JsonNode node : array) {
            String kind = forcedKind != null ? forcedKind
                    : normalizedKind(propsText(node, "kind", "type", "criterion"));
            List<Source> sources = new ArrayList<>();
            JsonNode onParts = JsonNodes.array(node, "onParts");
            if (onParts != null) {
                for (JsonNode onPart : onParts) {
                    sources.add(new Source(
                            propsText(onPart, "sourceId", "source", "sourceRef"),
                            propsText(onPart, "standardEvent", "event")));
                }
            } else {
                String sourceId = propsText(node, "sourceId", "source", "sourceRef");
                if (sourceId != null) {
                    sources.add(new Source(sourceId,
                            propsText(node, "standardEvent", "event")));
                }
            }
            sentries.add(new Sentry(
                    JsonNodes.text(node, "id"),
                    kind,
                    propsText(node, "targetId", "target", "targetRef", "planItemId"),
                    sources,
                    propsText(node, "condition", "ifPart", "conditionExpression")));
        }
    }

    /** entry/entryCriterion -> entry, exit/exitCriterion -> exit, absent -> entry. */
    static String normalizedKind(String kind) {
        if (kind == null) {
            return KIND_ENTRY;
        }
        String normalized = normalizedType(kind);
        if (normalized.contains(KIND_ENTRY)) {
            return KIND_ENTRY;
        }
        if (normalized.contains(KIND_EXIT)) {
            return KIND_EXIT;
        }
        return null;
    }

    /**
     * Sentry if-part variables that are neither declared in the data
     * contract nor set by convention (form outcome, initiator) warn at
     * validate time: the case still starts (the runtime seeds an empty
     * value), but the modeller should declare or seed them explicitly
     * instead of discovering the dependency at runtime.
     */
    static void validateSentryVariables(CmmnValidationContext ctx) {
        if (!ctx.graphActive) {
            return;
        }
        JsonNode content = ctx.content;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        java.util.Set<String> declared = new java.util.HashSet<>(
                java.util.Set.of("outcome", "initiator", "businessKey"));
        JsonNode variables = JsonNodes.array(content, "variables");
        if (variables != null) {
            for (JsonNode variable : variables) {
                String name = JsonNodes.text(variable, "name");
                if (name != null) {
                    declared.add(name);
                }
            }
        }
        // Method calls resolve against engine beans, not variables: an
        // unregistered root passes validate/deploy and only blows up at
        // case start with a raw expression error, so warn here. A root
        // declared in the data contract is a variable object, not a bean.
        SentryVariableSeeder.beanMethodCalls(content, xml)
                .forEach((root, method) -> {
                    if (!declared.contains(root)) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_SENTRY_BEAN_UNKNOWN,
                                "Sentry condition calls '" + root + "."
                                        + method + "()' but no service "
                                        + "named '" + root + "' is "
                                        + "registered; the case will fail "
                                        + "to start until the condition "
                                        + "uses a declared variable or a "
                                        + "registered service"));
                    }
                });
        for (String variable : SentryVariableSeeder.seeds(content, xml)
                .keySet()) {
            if (!declared.contains(variable)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_SENTRY_VARIABLE_UNDECLARED,
                        "Sentry condition variable '" + variable
                                + "' is not declared in the data contract; "
                                + "it starts empty until a task or form "
                                + "sets it"));
            }
        }
    }

    /**
     * Sentry/completion condition syntax: the engine only parses these
     * expressions when a case starts, so a malformed condition
     * ({@code ${approved &&}}) must be an error here — otherwise it
     * passes validate and deploy and the first case start fails with a
     * raw parser error (validate ⇔ deployable). Both the editor
     * content and the XML if-parts are checked.
     */
    static void validateConditionSyntax(CmmnValidationContext ctx) {
        JsonNode content = ctx.content;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        for (String text : SentryVariableSeeder.conditionTexts(content, xml)) {
            // Whole-field check: exactly one ${...} wrapper (or a bare
            // variable). Text outside the wrapper and a '}' inside a
            // string literal are handled by the checker, not a regex.
            ExpressionSyntaxChecker.conditionProblem(text)
                    .ifPresent(reason -> problems.add(
                            ValidationProblem.error(
                                    ProblemIds.CMMN_SENTRY_CONDITION_INVALID,
                                    "Sentry condition '" + text
                                            + "' is not a valid expression: "
                                            + reason)));
        }
    }
}
