package com.example.spike.dmn.application;

import com.example.spike.dmn.application.DmnValidationContext.Table;

import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.RecordFieldBinding;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Editor-content DMN rules: content tables and DRD/service refs. */
final class DmnContentRules {

    private DmnContentRules() {
    }

    static void detectContent(DmnValidationContext context) {
        // An empty object is "no editor content" (XML-only model),
        // not an empty table.
        // Empty inputs/outputs/rules arrays are a placeholder for
        // "no editor content" (API-created XML models), not an empty
        // table disagreeing with the XML: treating them as content
        // blocked deploy of a valid decision-service XML with 422
        // (runtime-2). A table the editor really cleared also
        // regenerates empty XML, which XML validation still catches.
        context.hasContent = JsonNodes.isObject(context.content)
                && (nonEmptyArray(context.content, "inputs")
                        || nonEmptyArray(context.content, "outputs")
                        || nonEmptyArray(context.content, "rules")
                        || nonEmptyArray(context.content, "decisions"));
    }

    static void buildContentTables(DmnValidationContext context) {
        if (context.hasContent) {
            context.contentTables = contentTables(context.key,
                    context.content, context.problems);
        }
    }

    static void validateContentReferencesOrMissing(
            DmnValidationContext context) {
        if (context.hasContent) {
            validateContentReferences(context.content,
                    context.contentTables, context.problems);
        } else if (context.xmlModel == null) {
            context.problems.add(ValidationProblem.error(
                    ProblemIds.CONTENT_MISSING,
                    "DMN content or DMN XML is required"));
        }
    }

    static boolean nonEmptyArray(JsonNode content, String field) {
        JsonNode node = content.get(field);
        return node != null && node.isArray() && node.size() > 0;
    }

    static List<Table> contentTables(String key, JsonNode content,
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
                if (!DmnComparisonRules.sameTable(mirror, primary)) {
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

    static Table contentTable(String id, String label, JsonNode node,
                               List<ValidationProblem> problems) {
        List<DmnXmlModel.Column> inputs = new ArrayList<>();
        JsonNode inputNodes = JsonNodes.array(node, "inputs");
        if (inputNodes != null) {
            for (JsonNode input : inputNodes) {
                // Lát B2 field-first: binding phải đủ loại bản
                // ghi + biến recordId + field, hoặc không khai.
                String recordType = JsonNodes.text(input,
                        "recordType");
                String recordIdVariable = JsonNodes.text(input,
                        "recordIdVariable");
                String recordField = JsonNodes.text(input,
                        "recordField");
                if (recordType != null || recordIdVariable != null
                        || recordField != null) {
                    var binding = new RecordFieldBinding.Binding(
                            recordType, recordIdVariable,
                            recordField);
                    for (String problem : RecordFieldBinding
                            .problems(binding)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds
                                        .DMN_RECORD_BINDING_INVALID,
                                "DMN input '"
                                        + JsonNodes.text(input,
                                                "id")
                                        + "' record field binding "
                                        + "is invalid: "
                                        + problem));
                    }
                }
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
    static List<String> entries(JsonNode node, String decisionId,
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

    static List<String> stringList(JsonNode node) {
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
    static void validateContentReferences(JsonNode content,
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
}
