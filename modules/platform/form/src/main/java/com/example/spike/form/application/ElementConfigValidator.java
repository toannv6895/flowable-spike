package com.example.spike.form.application;

import java.util.List;
import java.util.Set;

import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;

/**
 * Definition-time validation of the {@code richText} and {@code wizard}
 * config blocks (p0e). Absent config keeps old definitions valid; present
 * config must match the canonical schema the builder writes — toolbar
 * tools are the same allowlist the server sanitizer honours, so a
 * definition can never enable markup that submit would strip.
 */
final class ElementConfigValidator {

    static final Set<String> RICH_TEXT_TOOLS = Set.of(
            "bold", "italic", "underline", "strike", "heading2", "heading3",
            "bulletList", "orderedList", "blockquote", "codeBlock", "link",
            "undo", "redo");

    void validateRichText(JsonNode component, List<ValidationProblem> problems) {
        JsonNode config = component.get(FormFields.RICH_TEXT);
        if (config == null || config.isNull()) {
            return;
        }
        if (!config.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "richText config must be an object"));
            return;
        }
        JsonNode toolbar = config.get("toolbar");
        if (toolbar != null && !toolbar.isNull()) {
            if (!toolbar.isArray() || toolbar.isEmpty()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "richText toolbar must be a non-empty array"));
            } else {
                for (JsonNode tool : toolbar) {
                    if (!tool.isString()
                            || !RICH_TEXT_TOOLS.contains(tool.asString())) {
                        problems.add(ValidationProblem.of(
                                ProblemIds.INVALID_COMPONENT,
                                "richText toolbar contains an unknown tool"));
                        break;
                    }
                }
            }
        }
        checkIntRange(config, "maxLength", 1, 1_000_000, "richText", problems);
        checkIntRange(config, "minHeight", 64, 480, "richText", problems);
        checkBoolean(config, "sensitive", "richText", problems);
    }

    void validateWizard(JsonNode component, List<ValidationProblem> problems) {
        JsonNode config = component.get(FormFields.WIZARD);
        if (config == null || config.isNull()) {
            return;
        }
        if (!config.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "wizard config must be an object"));
            return;
        }
        JsonNode orientation = config.get("orientation");
        if (orientation != null && !orientation.isNull()
                && !(orientation.isString()
                        && Set.of("horizontal", "vertical")
                                .contains(orientation.asString()))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "wizard orientation must be horizontal or vertical"));
        }
        for (String flag : List.of("allowJump", "showProgress",
                "validateOnNext")) {
            checkBoolean(config, flag, "wizard", problems);
        }
        for (String label : List.of("nextLabel", "backLabel")) {
            JsonNode node = config.get(label);
            if (node != null && !node.isNull() && !node.isString()
                    && !node.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "wizard " + label
                                + " must be a string or a LocalizedText object"));
            }
        }
    }

    /** Configured richText plain-text cap, or -1 when unset/invalid. */
    int richTextMaxLength(JsonNode component) {
        JsonNode node = component.path(FormFields.RICH_TEXT).get("maxLength");
        return node != null && node.isIntegralNumber() && node.asInt() > 0
                ? node.asInt() : -1;
    }

    private void checkIntRange(JsonNode config, String field, int min, int max,
                               String owner, List<ValidationProblem> problems) {
        JsonNode node = config.get(field);
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isIntegralNumber() || node.asInt() < min
                || node.asInt() > max) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    owner + " " + field + " must be an integer in [" + min
                            + ", " + max + "]"));
        }
    }

    private void checkBoolean(JsonNode config, String field, String owner,
                              List<ValidationProblem> problems) {
        JsonNode node = config.get(field);
        if (node != null && !node.isNull() && !node.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    owner + " " + field + " must be a boolean"));
        }
    }
}
