package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Validates DMN editor content
 * {@code {hitPolicy, inputs:[{id,label,expression,typeRef}],
 * outputs:[{id,label,name,typeRef}],
 * rules:[{id,inputEntries:[string],outputEntries:[string]}]}} plus XML
 * well-formedness / decision-id agreement when XML is supplied.
 */
@Component
public class DmnValidator {

    static final Set<String> HIT_POLICIES = Set.of(
            "UNIQUE", "FIRST", "PRIORITY", "ANY", "COLLECT", "RULE ORDER", "OUTPUT ORDER");
    private static final Pattern OUTPUT_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final XmlInspector xmlInspector;

    public DmnValidator(XmlInspector xmlInspector) {
        this.xmlInspector = xmlInspector;
    }

    public List<ValidationProblem> validate(String key, JsonNode content, String xml) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (!JsonNodes.isObject(content)) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "DMN content object is required"));
        } else {
            validateTable(content, problems);
        }
        validateXml(key, xml, problems);
        return problems;
    }

    private void validateTable(JsonNode content, List<ValidationProblem> problems) {
        String hitPolicy = JsonNodes.text(content, "hitPolicy");
        if (hitPolicy == null || !HIT_POLICIES.contains(hitPolicy)) {
            problems.add(ValidationProblem.error(ProblemIds.DMN_HIT_POLICY_INVALID,
                    "hitPolicy must be one of " + HIT_POLICIES));
        }
        JsonNode inputs = JsonNodes.array(content, "inputs");
        JsonNode outputs = JsonNodes.array(content, "outputs");
        JsonNode rules = JsonNodes.array(content, "rules");
        if (JsonNodes.size(inputs) == 0) {
            problems.add(ValidationProblem.error(ProblemIds.DMN_INPUTS_EMPTY,
                    "At least one input column is required"));
        }
        if (JsonNodes.size(outputs) == 0) {
            problems.add(ValidationProblem.error(ProblemIds.DMN_OUTPUTS_EMPTY,
                    "At least one output column is required"));
        }
        if (JsonNodes.size(rules) == 0) {
            problems.add(ValidationProblem.error(ProblemIds.DMN_RULES_EMPTY,
                    "At least one rule is required"));
        }
        if (inputs != null) {
            for (JsonNode input : inputs) {
                if (JsonNodes.text(input, "expression") == null) {
                    problems.add(ValidationProblem.error(ProblemIds.DMN_INPUT_EXPRESSION_EMPTY,
                            "Input '" + label(input) + "' has an empty expression"));
                }
            }
        }
        if (outputs != null) {
            for (JsonNode output : outputs) {
                String name = JsonNodes.text(output, "name");
                if (name == null || !OUTPUT_NAME.matcher(name).matches()) {
                    problems.add(ValidationProblem.error(ProblemIds.DMN_OUTPUT_NAME_INVALID,
                            "Output '" + label(output) + "' name must match "
                                    + OUTPUT_NAME.pattern()));
                }
            }
        }
        if (rules != null) {
            for (JsonNode rule : rules) {
                String ruleId = JsonNodes.text(rule, "id");
                int inputEntries = JsonNodes.size(JsonNodes.array(rule, "inputEntries"));
                if (inputEntries != JsonNodes.size(inputs)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.DMN_RULE_INPUT_ENTRIES_MISMATCH,
                            "Rule '" + ruleId + "' has " + inputEntries
                                    + " input entries for " + JsonNodes.size(inputs)
                                    + " input columns"));
                }
                int outputEntries = JsonNodes.size(JsonNodes.array(rule, "outputEntries"));
                if (outputEntries != JsonNodes.size(outputs)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.DMN_RULE_OUTPUT_ENTRIES_MISMATCH,
                            "Rule '" + ruleId + "' has " + outputEntries
                                    + " output entries for " + JsonNodes.size(outputs)
                                    + " output columns"));
                }
            }
        }
    }

    private void validateXml(String key, String xml, List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()) {
            return;
        }
        xmlInspector.wellFormednessProblem(xml).ifPresent(message -> problems.add(
                ValidationProblem.error(ProblemIds.XML_NOT_WELL_FORMED,
                        "XML is not well-formed: " + message)));
        if (key != null) {
            xmlInspector.firstElementId(xml, "decision")
                    .filter(id -> !id.equals(key))
                    .ifPresent(id -> problems.add(ValidationProblem.warning(
                            ProblemIds.XML_ID_MISMATCH,
                            "DMN decision id '" + id + "' differs from key '" + key + "'")));
        }
    }

    private String label(JsonNode column) {
        String label = JsonNodes.text(column, "label");
        return label != null ? label : JsonNodes.text(column, "id");
    }
}
