package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import static com.example.spike.cmmn.application.CmmnValidationContext.NODE_TYPES;
import static com.example.spike.cmmn.application.CmmnValidationContext.STAGE;
import static com.example.spike.cmmn.application.CmmnValidationContext.normalizedType;
import static com.example.spike.cmmn.application.CmmnValidationContext.PLAN_FRAGMENT;
import static com.example.spike.cmmn.application.CmmnValidationContext.propsText;
import static com.example.spike.cmmn.application.CmmnValidationContext.isContainer;

/**
 * Graph collection and parent-chain rules (registry phase {@code graph}).
 * Method bodies moved verbatim from {@code CmmnValidator} (step 7f);
 * execution order lives only in the {@code CmmnValidator} rule
 * registry — never sort or regroup rules by phase.
 */
final class CmmnGraphRules {

    private CmmnGraphRules() {
    }

    /**
     * First registry rule: missing content, or collect the editor
     * graph into the context (node id/type problems in node order,
     * exactly as the old {@code validateGraph} head). Sets
     * {@code graphActive} only for a non-empty graph; the graph
     * rules after it in the registry are no-ops otherwise.
     */
    static void collectGraph(CmmnValidationContext ctx) {
        JsonNode content = ctx.content;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        XmlInspector xmlInspector = ctx.xmlInspector;
        Map<String, JsonNode> nodesById = ctx.nodesById;
        Map<String, String> typesById = ctx.typesById;
        if (!JsonNodes.isObject(content)) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "CMMN content object is required"));
            return;
        }
        JsonNode nodes = JsonNodes.array(content, "nodes");
        if (JsonNodes.size(nodes) == 0) {
            // XML-only definition (imported): the XML is the model, the
            // empty editor graph is not an error. But an XML shell with no
            // plan item definitions (the editor generates one for an empty
            // graph) is still an empty model: validate and deploy must
            // agree instead of deploying a case that completes instantly
            // with zero plan items.
            if (xml != null && !xml.isBlank()
                    && xmlInspector.wellFormednessProblem(xml).isEmpty()
                    && !xmlInspector.cmmnPlanItemDefinitions(xml).isEmpty()) {
                // Explicit empty editor content + full XML: Lifecycle
                // would show an empty case while runtime runs the XML
                // plan items — one model, two truths. Import must
                // derive editor content from the XML (the editor does);
                // storing an empty graph over full XML is a mismatch,
                // not an XML-only definition.
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                        "Editor content is empty but the XML contains plan "
                                + "items; the editor and runtime would "
                                + "disagree"));
            } else if (xml == null || xml.isBlank()
                    || (xmlInspector.wellFormednessProblem(xml).isEmpty()
                            && xmlInspector.cmmnPlanItemDefinitions(xml)
                                    .isEmpty())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_NODES_EMPTY,
                        "At least one plan item node is required"));
            }
            return;
        }
        if (xml == null || xml.isBlank()) {
            // Save rejects content-with-plan-items without XML (422
            // MODELING_XML_MISSING) and deploy has nothing to run:
            // validate must not call this valid (sổ tay §7.1).
            problems.add(ValidationProblem.error(ProblemIds.XML_MISSING,
                    "CMMN XML is missing; content with plan items cannot "
                            + "be saved or deployed without its XML"));
        }
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            if (id == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_ID_MISSING,
                        "Every node needs an id"));
                continue;
            }
            if (nodesById.putIfAbsent(id, node) != null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_ID_DUPLICATE,
                        "Duplicate node id '" + id + "'"));
                continue;
            }
            String type = normalizedType(JsonNodes.text(node, "type"));
            typesById.put(id, type);
            if (!NODE_TYPES.contains(type)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_TYPE_UNKNOWN,
                        "Node '" + id + "' has unknown CMMN type '"
                                + JsonNodes.text(node, "type") + "'"));
            }
        }
        ctx.graphActive = true;
    }

    /** Parent must exist, be a stage/plan fragment, and not form a cycle. */
    static void validateParents(CmmnValidationContext ctx) {
        if (!ctx.graphActive) {
            return;
        }
        Map<String, JsonNode> nodesById = ctx.nodesById;
        Map<String, String> typesById = ctx.typesById;
        List<ValidationProblem> problems = ctx.problems;
        Map<String, String> parentById = new HashMap<>();
        Map<String, Integer> childCount = new HashMap<>();
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            String parentId = propsText(entry.getValue(),
                    "parentId", "parent", "stageId", "containerId");
            if (parentId == null) {
                continue;
            }
            parentById.put(id, parentId);
            childCount.merge(parentId, 1, Integer::sum);
            if (!nodesById.containsKey(parentId)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_UNKNOWN,
                        "Node '" + id + "' parent '" + parentId + "' is not a node"));
            } else if (!isContainer(typesById.get(parentId))) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_NOT_STAGE,
                        "Node '" + id + "' parent '" + parentId
                                + "' is not a stage or plan fragment"));
            }
        }
        // One problem per cycle, naming every node in it — not one row
        // per node that happens to walk into the same cycle.
        Set<Set<String>> cyclesReported = new HashSet<>();
        for (String id : nodesById.keySet()) {
            List<String> chain = new ArrayList<>();
            String current = id;
            while (current != null && parentById.containsKey(current)) {
                int repeat = chain.indexOf(current);
                if (repeat >= 0) {
                    Set<String> cycle = new HashSet<>(
                            chain.subList(repeat, chain.size()));
                    if (cyclesReported.add(cycle)) {
                        List<String> names = new ArrayList<>(cycle);
                        java.util.Collections.sort(names);
                        problems.add(ValidationProblem.error(
                                ProblemIds.CMMN_PARENT_CYCLE,
                                "Parent chain cycles between nodes "
                                        + names + "; a stage cannot "
                                        + "contain itself"));
                    }
                    break;
                }
                chain.add(current);
                current = parentById.get(current);
            }
        }
        for (Map.Entry<String, String> entry : typesById.entrySet()) {
            if (childCount.getOrDefault(entry.getKey(), 0) > 0) {
                continue;
            }
            if (STAGE.equals(entry.getValue())) {
                problems.add(ValidationProblem.warning(ProblemIds.CMMN_STAGE_EMPTY,
                        "Stage '" + entry.getKey() + "' contains no plan items"));
            } else if (PLAN_FRAGMENT.equals(entry.getValue())) {
                problems.add(ValidationProblem.warning(ProblemIds.CMMN_PLAN_FRAGMENT_EMPTY,
                        "Plan fragment '" + entry.getKey() + "' contains no plan items"));
            }
        }
    }
}
