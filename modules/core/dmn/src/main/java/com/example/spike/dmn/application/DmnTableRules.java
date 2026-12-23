package com.example.spike.dmn.application;

import com.example.spike.dmn.application.DmnValidationContext.Table;

import com.example.spike.engineshared.api.ExpressionSyntaxChecker;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Shared decision-table rules, run on content tables and XML tables
 * alike, in the former {@code validateTable} order.
 */
final class DmnTableRules {

    static final Set<String> HIT_POLICIES = Set.of(
            "UNIQUE", "FIRST", "PRIORITY", "ANY", "COLLECT", "RULE ORDER",
            "OUTPUT ORDER");
    static final Set<String> AGGREGATIONS = Set.of(
            "SUM", "MIN", "MAX", "COUNT");
    static final Set<String> TYPE_REFS = Set.of(
            "string", "number", "boolean", "date", "dateTime", "integer",
            "long", "double", "any");
    private static final Pattern OUTPUT_NAME =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private DmnTableRules() {
    }

    static void validateContentTables(DmnValidationContext context) {
        if (context.hasContent) {
            for (Table table : context.contentTables) {
                validateTable(table, context.problems);
            }
        }
    }

    static void validateTable(Table table,
                               List<ValidationProblem> problems) {
        String where = table.id() == null ? "The decision table"
                : "Decision '" + table.id() + "'";
        String hitPolicy = table.hitPolicy();
        if (hitPolicy == null || !HIT_POLICIES.contains(hitPolicy)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_HIT_POLICY_INVALID,
                    where + ": hitPolicy must be one of " + HIT_POLICIES));
        }
        String aggregation = table.aggregation();
        if (aggregation != null && !"COLLECT".equals(hitPolicy)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_AGGREGATION_INVALID,
                    where + ": aggregation only applies to COLLECT"));
        }
        if ("COLLECT".equals(hitPolicy) && aggregation != null
                && !AGGREGATIONS.contains(aggregation)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_AGGREGATION_INVALID,
                    where + ": aggregation must be one of " + AGGREGATIONS));
        }
        if (table.inputs().isEmpty()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_INPUTS_EMPTY,
                    where + ": at least one input column is required"));
        }
        if (table.outputs().isEmpty()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_OUTPUTS_EMPTY,
                    where + ": at least one output column is required"));
        }
        if (table.rules().isEmpty()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_RULES_EMPTY,
                    where + ": at least one rule is required"));
        }
        Set<String> ids = new LinkedHashSet<>();
        for (DmnXmlModel.Column input : table.inputs()) {
            checkId(ids, input.id(), where, problems);
            checkTypeRef(input, where, problems);
            if (input.expression() == null
                    || input.expression().isBlank()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_INPUT_EXPRESSION_EMPTY,
                        where + ": input '" + label(input)
                                + "' has an empty expression"));
            } else {
                ExpressionSyntaxChecker
                        .conditionProblem(input.expression())
                        .ifPresent(reason -> problems.add(
                                ValidationProblem.error(
                                        ProblemIds.DMN_ENTRY_INVALID,
                                        where + ": input '" + label(input)
                                                + "' expression is invalid: "
                                                + reason)));
            }
        }
        Set<String> outputNames = new LinkedHashSet<>();
        for (DmnXmlModel.Column output : table.outputs()) {
            checkId(ids, output.id(), where, problems);
            checkTypeRef(output, where, problems);
            if (output.name() == null
                    || !OUTPUT_NAME.matcher(output.name()).matches()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_OUTPUT_NAME_INVALID,
                        where + ": output '" + label(output)
                                + "' name must be a variable name"));
            } else if (!outputNames.add(output.name())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_DUPLICATE_ID,
                        where + ": output name '" + output.name()
                                + "' is used twice"));
            }
        }
        validateOutputValues(table, where, problems);
        for (DmnXmlModel.Rule rule : table.rules()) {
            checkId(ids, rule.id(), where, problems);
            if (rule.inputEntries().size() != table.inputs().size()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_RULE_INPUT_ENTRIES_MISMATCH,
                        where + ": rule '" + rule.id() + "' has "
                                + rule.inputEntries().size()
                                + " input entries for "
                                + table.inputs().size() + " input columns"));
            }
            if (rule.outputEntries().size() != table.outputs().size()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_RULE_OUTPUT_ENTRIES_MISMATCH,
                        where + ": rule '" + rule.id() + "' has "
                                + rule.outputEntries().size()
                                + " output entries for "
                                + table.outputs().size()
                                + " output columns"));
            }
            for (String entry : rule.inputEntries()) {
                DmnEntrySyntax.unaryTestProblem(entry)
                        .ifPresent(reason -> problems.add(
                                ValidationProblem.error(
                                        ProblemIds.DMN_ENTRY_INVALID,
                                        where + ": rule '" + rule.id()
                                                + "' input entry '" + entry
                                                + "' is not a valid "
                                                + "condition: " + reason)));
            }
            for (String entry : rule.outputEntries()) {
                DmnEntrySyntax.outputEntryProblem(entry)
                        .ifPresent(reason -> problems.add(
                                ValidationProblem.error(
                                        ProblemIds.DMN_ENTRY_INVALID,
                                        where + ": rule '" + rule.id()
                                                + "' output entry '" + entry
                                                + "' is invalid: " + reason)));
            }
        }
        validateAggregationTypes(table, where, problems);
    }

    /**
     * PRIORITY / OUTPUT ORDER rank rules by the ordered output values
     * of the first output; without them the engine evaluates to a
     * silent empty result, so they are required, and every literal
     * rule output must appear in the list.
     */
    static void validateOutputValues(Table table, String where,
                                      List<ValidationProblem> problems) {
        if (!"PRIORITY".equals(table.hitPolicy())
                && !"OUTPUT ORDER".equals(table.hitPolicy())) {
            return;
        }
        if (table.outputs().isEmpty()) {
            return;
        }
        List<String> values = table.outputs().get(0).values();
        if (values.isEmpty()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_OUTPUT_VALUES_MISSING,
                    where + ": " + table.hitPolicy()
                            + " needs the ordered output values of '"
                            + label(table.outputs().get(0))
                            + "' (highest priority first)"));
            return;
        }
        Set<String> allowed = new LinkedHashSet<>();
        values.forEach(v -> allowed.add(DmnEntrySyntax.normalize(v)));
        for (DmnXmlModel.Rule rule : table.rules()) {
            if (rule.outputEntries().isEmpty()) {
                continue;
            }
            String entry = rule.outputEntries().get(0);
            if (DmnEntrySyntax.literal(entry).isPresent()
                    && !allowed.contains(
                            DmnEntrySyntax.normalize(entry))) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_OUTPUT_VALUES_MISSING,
                        where + ": rule '" + rule.id() + "' output "
                                + entry + " is not in the ordered output "
                                + "values " + values));
            }
        }
    }

    /** SUM/MIN/MAX over non-numeric outputs evaluates empty: reject. */
    static void validateAggregationTypes(Table table, String where,
                                          List<ValidationProblem> problems) {
        if (!"COLLECT".equals(table.hitPolicy())
                || table.aggregation() == null
                || "COUNT".equals(table.aggregation())
                || table.outputs().isEmpty()) {
            return;
        }
        DmnXmlModel.Column output = table.outputs().get(0);
        if (output.typeRef() != null
                && !Set.of("number", "integer", "long", "double", "any")
                        .contains(output.typeRef())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_AGGREGATION_INVALID,
                    where + ": COLLECT " + table.aggregation()
                            + " needs a numeric output, but '"
                            + label(output) + "' is " + output.typeRef()));
            return;
        }
        for (DmnXmlModel.Rule rule : table.rules()) {
            if (rule.outputEntries().isEmpty()) {
                continue;
            }
            var literal = DmnEntrySyntax.literal(
                    rule.outputEntries().get(0));
            if (literal.isPresent()
                    && !(literal.get() instanceof Number)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_AGGREGATION_INVALID,
                        where + ": COLLECT " + table.aggregation()
                                + " over non-numeric output "
                                + rule.outputEntries().get(0)
                                + " in rule '" + rule.id() + "'"));
            }
        }
    }

    static void checkId(Set<String> ids, String id, String where,
                         List<ValidationProblem> problems) {
        if (id != null && !ids.add(id)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_DUPLICATE_ID,
                    where + ": id '" + id + "' is used twice"));
        }
    }

    static void checkTypeRef(DmnXmlModel.Column column, String where,
                              List<ValidationProblem> problems) {
        if (column.typeRef() != null
                && !TYPE_REFS.contains(column.typeRef())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_TYPE_REF_INVALID,
                    where + ": column '" + label(column)
                            + "' has unknown type '" + column.typeRef()
                            + "'; use one of " + TYPE_REFS));
        }
    }

    static String label(DmnXmlModel.Column column) {
        return column.label() != null ? column.label()
                : column.name() != null ? column.name() : column.id();
    }
}
