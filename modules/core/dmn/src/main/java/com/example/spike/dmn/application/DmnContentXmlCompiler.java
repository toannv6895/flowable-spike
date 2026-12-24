package com.example.spike.dmn.application;

import com.example.spike.engineshared.api.EngineDefinitionWriter;

import com.example.spike.engineshared.api.JsonNodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Compiles editor DMN content (a single top-level table, or the
 * multi-decision {@code decisions[]} model) to DMN XML on the server,
 * mirroring what the editor generates in the browser. A save that
 * carries content but no XML therefore stores a deployable artifact
 * instead of a dead definition, and overwriting with blank XML can
 * never silently wipe a working table (wave-2 dmn-qa-runtime-1).
 * DRD layout (DMNDI) is editor-only and not regenerated here; the
 * decision tables and the decision-service outputs are.
 */
@org.springframework.stereotype.Component
public class DmnContentXmlCompiler
        implements EngineDefinitionWriter.DefinitionContentCompilerPort {

    @Override
    public String type() {
        // Frozen DMN model-type string (EngineModelTypes.DMN).
        return "dmn";
    }

    @Override
    public Optional<String> compileContent(String key, String name,
                                           JsonNode content) {
        return compile(key, name, content);
    }


    private static final Set<String> HIT_POLICIES = Set.of(
            "UNIQUE", "FIRST", "PRIORITY", "ANY", "COLLECT",
            "RULE ORDER", "OUTPUT ORDER");
    private static final Set<String> AGGREGATIONS = Set.of(
            "SUM", "MIN", "MAX", "COUNT");

    private DmnContentXmlCompiler() {
    }

    /** Generated XML, or empty when the content holds no table. */
    static Optional<String> compile(String key, String name,
                                    JsonNode content) {
        if (!JsonNodes.isObject(content)) {
            return Optional.empty();
        }
        List<JsonNode> decisions = new ArrayList<>();
        JsonNode declared = JsonNodes.array(content, "decisions");
        if (declared != null && declared.size() > 0) {
            declared.forEach(decisions::add);
        } else if (isTable(content)) {
            decisions.add(content);
        }
        if (decisions.isEmpty()
                || decisions.stream().noneMatch(
                        DmnContentXmlCompiler::isTable)) {
            return Optional.empty();
        }
        String modelName = name == null || name.isBlank() ? key : name;
        List<String> lines = new ArrayList<>(List.of(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<definitions"
                        + " xmlns=\"https://www.omg.org/spec/DMN/"
                        + "20191111/MODEL/\""
                        + " xmlns:flowable=\"http://flowable.org/dmn\""
                        + " xmlns:sr=\"http://orchestrate.example/sr\""
                        + " id=\"definitions_" + attr(key) + "\""
                        + " name=\"" + attr(modelName) + "\""
                        + " namespace=\"http://flowable.org/dmn\">"));
        appendDrdNodes(content, lines);
        List<String> decisionIds = new ArrayList<>();
        for (int i = 0; i < decisions.size(); i++) {
            JsonNode decision = decisions.get(i);
            String id = text(decision, "id");
            if (id == null) {
                id = decisions.size() == 1 ? key : "decision_" + (i + 1);
            }
            decisionIds.add(id);
        }
        appendDecisionService(content, decisionIds, lines);
        for (int i = 0; i < decisions.size(); i++) {
            appendDecision(decisions.get(i), decisionIds.get(i),
                    modelName, lines);
        }
        lines.add("</definitions>");
        lines.add("");
        return Optional.of(String.join("\n", lines));
    }

    private static boolean isTable(JsonNode node) {
        return JsonNodes.isObject(node)
                && (nonEmpty(node, "inputs") || nonEmpty(node, "outputs")
                        || nonEmpty(node, "rules"));
    }

    private static boolean nonEmpty(JsonNode node, String field) {
        JsonNode array = JsonNodes.array(node, field);
        return array != null && array.size() > 0;
    }

    private static void appendDrdNodes(JsonNode content,
                                       List<String> lines) {
        JsonNode drd = content.get("drd");
        JsonNode nodes = JsonNodes.array(drd, "nodes");
        if (nodes == null) {
            return;
        }
        for (JsonNode node : nodes) {
            String kind = text(node, "kind");
            String id = text(node, "id");
            if (id == null || kind == null) {
                continue;
            }
            String nodeName = text(node, "name");
            if ("inputData".equals(kind)) {
                String typeRef = text(node, "typeRef");
                lines.add("  <inputData id=\"" + attr(id)
                        + "\" name=\"" + attr(nodeName == null ? id
                                : nodeName) + "\">");
                lines.add("    <variable id=\"" + attr(id + "_var")
                        + "\" name=\"" + attr(nodeName == null ? id
                                : nodeName) + "\" typeRef=\""
                        + attr(typeRef == null ? "string" : typeRef)
                        + "\"/>");
                lines.add("  </inputData>");
            } else if ("knowledgeSource".equals(kind)) {
                lines.add("  <knowledgeSource id=\"" + attr(id)
                        + "\" name=\"" + attr(nodeName == null ? id
                                : nodeName) + "\"/>");
            }
        }
    }

    private static void appendDecisionService(JsonNode content,
                                              List<String> decisionIds,
                                              List<String> lines) {
        JsonNode service = content.get("decisionService");
        if (!JsonNodes.isObject(service)) {
            return;
        }
        String id = text(service, "id");
        if (id == null) {
            id = decisionIds.get(0) + "_service";
        }
        String name = text(service, "name");
        List<String> outputs = new ArrayList<>();
        JsonNode declared = JsonNodes.array(service, "outputDecisionIds");
        if (declared != null) {
            for (JsonNode entry : declared) {
                if (entry.isString()
                        && decisionIds.contains(entry.asString())) {
                    outputs.add(entry.asString());
                }
            }
        }
        if (outputs.isEmpty()) {
            outputs.addAll(decisionIds);
        }
        lines.add("  <decisionService id=\"" + attr(id) + "\" name=\""
                + attr(name == null ? id : name) + "\">");
        for (String output : outputs) {
            lines.add("    <outputDecision href=\"#" + attr(output)
                    + "\"/>");
        }
        for (String decisionId : decisionIds) {
            if (!outputs.contains(decisionId)) {
                lines.add("    <encapsulatedDecision href=\"#"
                        + attr(decisionId) + "\"/>");
            }
        }
        lines.add("  </decisionService>");
    }

    private static void appendDecision(JsonNode decision, String id,
                                       String modelName,
                                       List<String> lines) {
        String name = text(decision, "name");
        String hitPolicy = text(decision, "hitPolicy");
        if (hitPolicy == null || !HIT_POLICIES.contains(hitPolicy)) {
            hitPolicy = "FIRST";
        }
        String aggregation = text(decision, "aggregation");
        String aggregationAttr = "COLLECT".equals(hitPolicy)
                && aggregation != null
                && AGGREGATIONS.contains(aggregation)
                ? " aggregation=\"" + aggregation + "\"" : "";
        lines.add("  <decision id=\"" + attr(id) + "\" name=\""
                + attr(name == null ? modelName : name) + "\">");
        lines.add("    <decisionTable id=\"decisionTable_" + attr(id)
                + "\" hitPolicy=\"" + hitPolicy + "\""
                + aggregationAttr + ">");
        JsonNode inputs = JsonNodes.array(decision, "inputs");
        int inputCount = JsonNodes.size(inputs);
        for (int i = 0; i < inputCount; i++) {
            JsonNode input = inputs.get(i);
            String inputId = idOr(input, "input_" + (i + 1));
            lines.add("      <input id=\"" + attr(inputId)
                    + "\" label=\"" + attr(orEmpty(
                            text(input, "label"))) + "\">");
            // Lát B2 field-first: binding loại bản ghi/recordId/
            // field đi kèm input hiện có; thiếu một phần vẫn ghi
            // nguyên để validator/evaluate chặn rõ, không nuốt.
            String recordType = text(input, "recordType");
            String recordIdVariable = text(input,
                    "recordIdVariable");
            String recordField = text(input, "recordField");
            if (recordType != null || recordIdVariable != null
                    || recordField != null) {
                lines.add("        <extensionElements>");
                lines.add("          <sr:recordField typeKey=\""
                        + attr(orEmpty(recordType))
                        + "\" recordIdVariable=\""
                        + attr(orEmpty(recordIdVariable))
                        + "\" field=\""
                        + attr(orEmpty(recordField)) + "\"/>");
                lines.add("        </extensionElements>");
            }
            lines.add("        <inputExpression id=\""
                    + attr(inputId + "_expression") + "\" typeRef=\""
                    + attr(orDefault(text(input, "typeRef"), "string"))
                    + "\">");
            lines.add("          <text>"
                    + textNode(orEmpty(text(input, "expression")))
                    + "</text>");
            lines.add("        </inputExpression>");
            lines.add("      </input>");
        }
        JsonNode outputs = JsonNodes.array(decision, "outputs");
        int outputCount = JsonNodes.size(outputs);
        for (int i = 0; i < outputCount; i++) {
            appendOutput(outputs.get(i), i, lines);
        }
        JsonNode rules = JsonNodes.array(decision, "rules");
        for (int i = 0; i < JsonNodes.size(rules); i++) {
            JsonNode rule = rules.get(i);
            String ruleId = idOr(rule, "rule_" + (i + 1));
            lines.add("      <rule id=\"" + attr(ruleId) + "\">");
            appendEntries(rule, "inputEntries", "inputEntry", ruleId,
                    inputCount, lines);
            appendEntries(rule, "outputEntries", "outputEntry", ruleId,
                    outputCount, lines);
            lines.add("      </rule>");
        }
        lines.add("    </decisionTable>");
        lines.add("  </decision>");
    }

    private static void appendOutput(JsonNode output, int index,
                                     List<String> lines) {
        String head = "      <output id=\""
                + attr(idOr(output, "output_" + (index + 1)))
                + "\" label=\"" + attr(orEmpty(text(output, "label")))
                + "\" name=\"" + attr(orEmpty(text(output, "name")))
                + "\" typeRef=\""
                + attr(orDefault(text(output, "typeRef"), "string"))
                + "\"";
        List<String> values = new ArrayList<>();
        JsonNode declared = JsonNodes.array(output, "outputValues");
        if (declared != null) {
            for (JsonNode value : declared) {
                if (value.isString() && !value.asString().isBlank()) {
                    values.add(value.asString().trim());
                }
            }
        }
        if (values.isEmpty()) {
            lines.add(head + "/>");
            return;
        }
        lines.add(head + ">");
        lines.add("        <outputValues>");
        lines.add("          <text>"
                + textNode(String.join(", ", values)) + "</text>");
        lines.add("        </outputValues>");
        lines.add("      </output>");
    }

    private static void appendEntries(JsonNode rule, String field,
                                      String tag, String ruleId,
                                      int count, List<String> lines) {
        JsonNode entries = JsonNodes.array(rule, field);
        for (int i = 0; i < count; i++) {
            String entry = "";
            if (entries != null && i < entries.size()
                    && entries.get(i).isString()) {
                entry = entries.get(i).asString();
            }
            lines.add("        <" + tag + " id=\"" + attr(ruleId + "_"
                    + ("inputEntry".equals(tag) ? "input_" : "output_")
                    + (i + 1)) + "\">");
            lines.add("          <text>" + textNode(entry) + "</text>");
            lines.add("        </" + tag + ">");
        }
    }

    private static String text(JsonNode node, String field) {
        return JsonNodes.text(node, field);
    }

    private static String idOr(JsonNode node, String fallback) {
        String id = text(node, "id");
        return id == null ? fallback : id;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String orDefault(String value, String fallback) {
        return value == null ? fallback : value;
    }

    private static String attr(String value) {
        return orEmpty(value).replace("&", "&amp;")
                .replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String textNode(String value) {
        return orEmpty(value).replace("&", "&amp;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }
}
