package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Validates a DMN model so that {@code valid=true} means deployable
 * and evaluable (validate ⇔ deployable): every decision table in the
 * editor content (top-level mirror + {@code decisions[]}) and in the
 * XML, hit policy / aggregation / typeRef vocabularies, entry syntax,
 * PRIORITY / OUTPUT ORDER output values, duplicate ids and output
 * names, DRD / requirement references, the main decision id equalling
 * the model key, and editor content agreeing with the XML deploy
 * actually runs. XML alone (no editor content) is valid when the XML
 * itself is; content alone is compiled to XML by the server on
 * save/validate ({@link DmnContentXmlCompiler}), so a blank XML here
 * means there was no table to compile.
 */
@Component
public class DmnValidator {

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

    private final XmlInspector xmlInspector;

    public DmnValidator(XmlInspector xmlInspector) {
        this.xmlInspector = xmlInspector;
    }

    /** One decision table, from content or XML, in a common shape. */
    private record Table(String id, String label, String hitPolicy,
                         String aggregation,
                         List<DmnXmlModel.Column> inputs,
                         List<DmnXmlModel.Column> outputs,
                         List<DmnXmlModel.Rule> rules) {
    }

    public List<ValidationProblem> validate(String key, JsonNode content,
                                            String xml) {
        List<ValidationProblem> problems = new ArrayList<>();
        boolean hasXml = xml != null && !xml.isBlank();
        DmnXmlModel.Model xmlModel = null;
        if (!hasXml) {
            problems.add(ValidationProblem.error(ProblemIds.XML_MISSING,
                    "The DMN model has no XML to deploy; save it from the "
                            + "editor or supply DMN XML"));
        } else if (xmlInspector.wellFormednessProblem(xml).isPresent()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.XML_NOT_WELL_FORMED,
                    "The DMN XML is not well-formed; fix the XML syntax "
                            + "(DOCTYPE declarations are not allowed)"));
        } else {
            xmlModel = DmnXmlModel.parse(xml).orElse(null);
        }

        List<Table> contentTables = List.of();
        // An empty object is "no editor content" (XML-only model),
        // not an empty table.
        // Empty inputs/outputs/rules arrays are a placeholder for
        // "no editor content" (API-created XML models), not an empty
        // table disagreeing with the XML: treating them as content
        // blocked deploy of a valid decision-service XML with 422
        // (runtime-2). A table the editor really cleared also
        // regenerates empty XML, which XML validation still catches.
        boolean hasContent = JsonNodes.isObject(content)
                && (nonEmptyArray(content, "inputs")
                        || nonEmptyArray(content, "outputs")
                        || nonEmptyArray(content, "rules")
                        || nonEmptyArray(content, "decisions"));
        if (hasContent) {
            contentTables = contentTables(key, content, problems);
            for (Table table : contentTables) {
                validateTable(table, problems);
            }
            validateContentReferences(content, contentTables, problems);
        } else if (xmlModel == null) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "DMN content or DMN XML is required"));
        }

        if (xmlModel != null) {
            validateXmlModel(key, xmlModel, problems);
            if (!contentTables.isEmpty()) {
                compareContentXml(key, contentTables, xmlModel, problems);
            }
        }
        // Content and XML carry the same table; report each distinct
        // problem once instead of once per copy.
        return problems.stream().distinct().toList();
    }

    private static boolean nonEmptyArray(JsonNode content, String field) {
        JsonNode node = content.get(field);
        return node != null && node.isArray() && node.size() > 0;
    }

    // --- editor content ---------------------------------------------------

    private List<Table> contentTables(String key, JsonNode content,
                                      List<ValidationProblem> problems) {
        List<Table> tables = new ArrayList<>();
        JsonNode decisions = JsonNodes.array(content, "decisions");
        if (decisions != null && decisions.size() > 0) {
            Set<String> ids = new LinkedHashSet<>();
            for (JsonNode decision : decisions) {
                String id = JsonNodes.text(decision, "id");
                if (id == null) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.DMN_DECISION_MISSING,
                            "A decision in the model has no id"));
                    continue;
                }
                if (!ids.add(id)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.DMN_DUPLICATE_ID,
                            "Decision id '" + id + "' is used twice"));
                }
                tables.add(contentTable(id,
                        JsonNodes.text(decision, "name"), decision,
                        problems));
            }
            // The top-level mirror must agree with its decision: it is
            // what older readers (and the deploy key) see.
            Table primary = tables.isEmpty() ? null : tables.get(0);
            for (Table table : tables) {
                if (table.id().equals(key)) {
                    primary = table;
                }
            }
            if (JsonNodes.array(content, "inputs") != null && primary != null) {
                Table mirror = contentTable(primary.id(), primary.label(),
                        content, problems);
                if (!sameTable(mirror, primary)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.DMN_CONTENT_XML_MISMATCH,
                            "The main decision table and decisions[] "
                                    + "disagree; save from the editor so "
                                    + "both carry the same rules"));
                }
            }
            return tables;
        }
        tables.add(contentTable(key, null, content, problems));
        return tables;
    }

    private Table contentTable(String id, String label, JsonNode node,
                               List<ValidationProblem> problems) {
        List<DmnXmlModel.Column> inputs = new ArrayList<>();
        JsonNode inputNodes = JsonNodes.array(node, "inputs");
        if (inputNodes != null) {
            for (JsonNode input : inputNodes) {
                inputs.add(new DmnXmlModel.Column(
                        JsonNodes.text(input, "id"),
                        JsonNodes.text(input, "label"),
                        JsonNodes.text(input, "expression"), null,
                        JsonNodes.text(input, "typeRef"),
                        stringList(input.get("inputValues"))));
            }
        }
        List<DmnXmlModel.Column> outputs = new ArrayList<>();
        JsonNode outputNodes = JsonNodes.array(node, "outputs");
        if (outputNodes != null) {
            for (JsonNode output : outputNodes) {
                outputs.add(new DmnXmlModel.Column(
                        JsonNodes.text(output, "id"),
                        JsonNodes.text(output, "label"), null,
                        JsonNodes.text(output, "name"),
                        JsonNodes.text(output, "typeRef"),
                        stringList(output.get("outputValues"))));
            }
        }
        List<DmnXmlModel.Rule> rules = new ArrayList<>();
        JsonNode ruleNodes = JsonNodes.array(node, "rules");
        if (ruleNodes != null) {
            for (JsonNode rule : ruleNodes) {
                rules.add(new DmnXmlModel.Rule(
                        JsonNodes.text(rule, "id"),
                        entries(rule.get("inputEntries"), id, problems),
                        entries(rule.get("outputEntries"), id, problems)));
            }
        }
        return new Table(id, label, JsonNodes.text(node, "hitPolicy"),
                JsonNodes.text(node, "aggregation"), inputs, outputs,
                rules);
    }

    /** Rule entries; null / non-string entries are errors, kept as "". */
    private List<String> entries(JsonNode node, String decisionId,
                                 List<ValidationProblem> problems) {
        List<String> entries = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return entries;
        }
        for (JsonNode entry : node) {
            if (entry == null || entry.isNull() || !entry.isString()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_ENTRY_INVALID,
                        "A rule entry in decision '" + decisionId
                                + "' is empty or not text; write the "
                                + "condition/value or '-' for any"));
                entries.add("");
            } else {
                entries.add(entry.asString());
            }
        }
        return entries;
    }

    private List<String> stringList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                if (item != null && item.isString()
                        && !item.asString().isBlank()) {
                    values.add(item.asString().trim());
                }
            }
        }
        return values;
    }

    /** DRD nodes/requirements + decisionService refs must resolve. */
    private void validateContentReferences(JsonNode content,
                                           List<Table> tables,
                                           List<ValidationProblem> problems) {
        Set<String> decisionIds = new LinkedHashSet<>();
        tables.forEach(t -> {
            if (t.id() != null) {
                decisionIds.add(t.id());
            }
        });
        JsonNode drd = content.get("drd");
        if (drd != null && drd.isObject()) {
            Set<String> nodeIds = new LinkedHashSet<>();
            JsonNode nodes = JsonNodes.array(drd, "nodes");
            if (nodes != null) {
                for (JsonNode node : nodes) {
                    String nodeId = JsonNodes.text(node, "id");
                    if (nodeId != null && !nodeIds.add(nodeId)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.DMN_DUPLICATE_ID,
                                "DRD node id '" + nodeId
                                        + "' is used twice"));
                    }
                    String decisionId = JsonNodes.text(node, "decisionId");
                    if ("decision".equals(JsonNodes.text(node, "kind"))
                            && decisionId != null
                            && !decisionIds.contains(decisionId)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.DMN_REFERENCE_UNKNOWN,
                                "DRD node '" + nodeId
                                        + "' points at unknown decision '"
                                        + decisionId + "'"));
                    }
                }
            }
            JsonNode requirements = JsonNodes.array(drd, "requirements");
            if (requirements != null) {
                for (JsonNode req : requirements) {
                    for (String field : List.of("sourceId", "targetId")) {
                        String ref = JsonNodes.text(req, field);
                        if (ref == null || !nodeIds.contains(ref)) {
                            problems.add(ValidationProblem.error(
                                    ProblemIds.DMN_REFERENCE_UNKNOWN,
                                    "A DRD requirement points at unknown "
                                            + "node '" + ref + "'"));
                        }
                    }
                }
            }
        }
        JsonNode service = content.get("decisionService");
        if (service != null && service.isObject()) {
            JsonNode outputs = JsonNodes.array(service, "outputDecisionIds");
            if (outputs != null) {
                for (JsonNode output : outputs) {
                    String ref = output != null && output.isString()
                            ? output.asString() : null;
                    if (ref == null || !decisionIds.contains(ref)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.DMN_REFERENCE_UNKNOWN,
                                "The decision service outputs unknown "
                                        + "decision '" + ref + "'"));
                    }
                }
            }
            JsonNode mappings = JsonNodes.array(service, "inputMappings");
            if (mappings != null) {
                for (JsonNode mapping : mappings) {
                    String target =
                            JsonNodes.text(mapping, "targetDecisionId");
                    if (target == null
                            || !decisionIds.contains(target)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.DMN_REFERENCE_UNKNOWN,
                                "An input mapping targets unknown "
                                        + "decision '" + target + "'"));
                    }
                }
            }
        }
    }

    // --- XML ----------------------------------------------------------------

    private void validateXmlModel(String key, DmnXmlModel.Model model,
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
                validateTable(new Table(decision.id(), decision.name(),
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

    // --- shared table rules ---------------------------------------------------

    private void validateTable(Table table,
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
    private void validateOutputValues(Table table, String where,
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
    private void validateAggregationTypes(Table table, String where,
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

    private void checkId(Set<String> ids, String id, String where,
                         List<ValidationProblem> problems) {
        if (id != null && !ids.add(id)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.DMN_DUPLICATE_ID,
                    where + ": id '" + id + "' is used twice"));
        }
    }

    private void checkTypeRef(DmnXmlModel.Column column, String where,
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

    // --- content vs XML -------------------------------------------------------

    private void compareContentXml(String key, List<Table> contentTables,
                                   DmnXmlModel.Model xmlModel,
                                   List<ValidationProblem> problems) {
        Map<String, DmnXmlModel.Decision> xmlById = new LinkedHashMap<>();
        xmlModel.decisions().forEach(d -> {
            if (d.id() != null) {
                xmlById.put(d.id(), d);
            }
        });
        for (Table table : contentTables) {
            String id = table.id() != null ? table.id() : key;
            DmnXmlModel.Decision xmlDecision = xmlById.get(id);
            if (xmlDecision == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_CONTENT_XML_MISMATCH,
                        "Decision '" + id
                                + "' is in the editor content but not in "
                                + "the XML that deploy runs; save from the "
                                + "editor to regenerate the XML"));
                continue;
            }
            Table xmlTable = new Table(xmlDecision.id(),
                    xmlDecision.name(), xmlDecision.hitPolicy(),
                    xmlDecision.aggregation(), xmlDecision.inputs(),
                    xmlDecision.outputs(), xmlDecision.rules());
            if (!sameTable(table, xmlTable)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_CONTENT_XML_MISMATCH,
                        "Decision '" + id
                                + "' differs between editor content and "
                                + "XML (hit policy, columns or rules); "
                                + "deploy runs the XML, so save from the "
                                + "editor to make both agree"));
            }
        }
        Set<String> contentIds = new LinkedHashSet<>();
        contentTables.forEach(t -> contentIds.add(
                t.id() != null ? t.id() : key));
        for (String xmlId : xmlById.keySet()) {
            if (!contentIds.contains(xmlId)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_CONTENT_XML_MISMATCH,
                        "Decision '" + xmlId
                                + "' is in the XML but not in the editor "
                                + "content; it would deploy invisibly"));
            }
        }
    }

    /** Semantic table equality: policy, columns, normalized entries. */
    private boolean sameTable(Table a, Table b) {
        if (!java.util.Objects.equals(a.hitPolicy(), b.hitPolicy())
                || !java.util.Objects.equals(a.aggregation(),
                        b.aggregation())
                || a.inputs().size() != b.inputs().size()
                || a.outputs().size() != b.outputs().size()
                || a.rules().size() != b.rules().size()) {
            return false;
        }
        for (int i = 0; i < a.inputs().size(); i++) {
            if (!java.util.Objects.equals(
                    normalizeExpr(a.inputs().get(i).expression()),
                    normalizeExpr(b.inputs().get(i).expression()))) {
                return false;
            }
        }
        for (int i = 0; i < a.outputs().size(); i++) {
            if (!java.util.Objects.equals(a.outputs().get(i).name(),
                    b.outputs().get(i).name())
                    || !normalizedValues(a.outputs().get(i).values())
                            .equals(normalizedValues(
                                    b.outputs().get(i).values()))) {
                return false;
            }
        }
        for (int i = 0; i < a.rules().size(); i++) {
            if (!normalizedEntries(a.rules().get(i).inputEntries())
                    .equals(normalizedEntries(
                            b.rules().get(i).inputEntries()))
                    || !normalizedEntries(a.rules().get(i).outputEntries())
                            .equals(normalizedEntries(
                                    b.rules().get(i).outputEntries()))) {
                return false;
            }
        }
        return true;
    }

    private List<String> normalizedEntries(List<String> entries) {
        return entries.stream().map(DmnEntrySyntax::normalize).toList();
    }

    private List<String> normalizedValues(List<String> values) {
        return values.stream().map(DmnEntrySyntax::normalize).toList();
    }

    private String normalizeExpr(String expression) {
        return expression == null ? null : expression.trim();
    }

    private String label(DmnXmlModel.Column column) {
        return column.label() != null ? column.label()
                : column.name() != null ? column.name() : column.id();
    }
}
