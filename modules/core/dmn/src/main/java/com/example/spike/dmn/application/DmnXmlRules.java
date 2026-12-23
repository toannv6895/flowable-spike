package com.example.spike.dmn.application;

import com.example.spike.dmn.application.DmnValidationContext.Table;

import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import java.util.List;
import java.util.Set;

/** DMN XML rules: presence/well-formedness/parse, then model rules. */
final class DmnXmlRules {

    private DmnXmlRules() {
    }

    static void xmlPresenceAndParse(DmnValidationContext context) {
        boolean hasXml = context.xml != null && !context.xml.isBlank();
        if (!hasXml) {
            context.problems.add(ValidationProblem.error(
                    ProblemIds.XML_MISSING,
                    "The DMN model has no XML to deploy; save it from the "
                            + "editor or supply DMN XML"));
        } else if (context.xmlInspector.wellFormednessProblem(context.xml)
                .isPresent()) {
            context.problems.add(ValidationProblem.error(
                    ProblemIds.XML_NOT_WELL_FORMED,
                    "The DMN XML is not well-formed; fix the XML syntax "
                            + "(DOCTYPE declarations are not allowed)"));
        } else {
            context.xmlModel = DmnXmlModel.parse(context.xml).orElse(null);
        }
    }

    static void validateXmlModel(DmnValidationContext context) {
        if (context.xmlModel != null) {
            validateXmlModel(context.key, context.xmlModel,
                    context.problems);
        }
    }

    static void validateXmlModel(String key, DmnXmlModel.Model model,
                                  List<ValidationProblem> problems) {
        if (model.decisions().isEmpty()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_DECISION_MISSING,
                    "The DMN XML contains no decision"));
            return;
        }
        for (String duplicate : model.duplicateIds()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_DUPLICATE_ID,
                    "XML id '" + duplicate + "' is used twice"));
        }
        Set<String> referenceable = model.referenceableIds();
        for (DmnXmlModel.Decision decision : model.decisions()) {
            if (decision.id() == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_DECISION_MISSING,
                        "A decision in the DMN XML has no id"));
                continue;
            }
            if (!decision.hasTable()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_DECISION_TABLE_MISSING,
                        "Decision '" + decision.id()
                                + "' has no decision table, so it cannot "
                                + "be evaluated"));
            } else {
                DmnTableRules.validateTable(new Table(decision.id(), decision.name(),
                        decision.hitPolicy(), decision.aggregation(),
                        decision.inputs(), decision.outputs(),
                        decision.rules()), problems);
            }
            for (String href : decision.requirementHrefs()) {
                if (!referenceable.contains(href)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.DMN_REFERENCE_UNKNOWN,
                            "Decision '" + decision.id()
                                    + "' requires unknown '" + href + "'"));
                }
            }
        }
        for (String href : model.serviceHrefs()) {
            if (!referenceable.contains(href)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_REFERENCE_UNKNOWN,
                        "The decision service references unknown decision '"
                                + href + "'"));
            }
        }
        if (key != null && model.decisions().stream()
                .noneMatch(d -> key.equals(d.id()))) {
            String first = model.decisions().get(0).id();
            problems.add(ValidationProblem.error(
                    ProblemIds.XML_ID_MISMATCH,
                    "DMN decision id '" + first + "' differs from key '"
                            + key + "'; deploy/evaluate look the decision "
                            + "up by key, so rename the decision id to '"
                            + key + "'"));
        }
    }
}
