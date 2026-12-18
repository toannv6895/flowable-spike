package com.example.spike.modeling.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.modeling.domain.ModelingDefinition;
import tools.jackson.databind.JsonNode;

/**
 * Collects {@code securityPolicyKey} references from a modeling
 * definition: case/process-level props, node props (flat or under
 * {@code props}), and the XML attribute of the same name (any prefix,
 * e.g. {@code sr:reference securityPolicyKey="loanPolicy"}). Optionally
 * scoped to one node id (the plan item being triggered/planned) plus
 * the case/process-level keys.
 */
final class SecurityPolicyKeys {

    private static final Pattern XML_ATTRIBUTE = Pattern.compile(
            "(?:securityPolicyKey|securitypolicy)\\s*=\\s*\"([^\"]+)\"");

    private SecurityPolicyKeys() {
    }

    static Set<String> all(ModelingDefinition definition) {
        return collect(definition, null, true);
    }

    /** Case/process-level keys plus the keys of one node (by node id). */
    static Set<String> forNode(ModelingDefinition definition, String nodeId) {
        return collect(definition, nodeId, false);
    }

    private static Set<String> collect(ModelingDefinition definition,
                                       String nodeId, boolean allNodes) {
        Set<String> keys = new LinkedHashSet<>();
        if (definition == null) {
            return keys;
        }
        JsonNode content = definition.content();
        if (JsonNodes.isObject(content)) {
            add(keys, JsonNodes.text(content, "securityPolicyKey"));
            for (String propsField : new String[]{"caseProps", "processProps"}) {
                JsonNode props = content.get(propsField);
                if (JsonNodes.isObject(props)) {
                    add(keys, JsonNodes.text(props, "securityPolicyKey"));
                    // Observed demo shape: securitypolicy:{id,key}.
                    JsonNode reference = props.get("securitypolicy");
                    if (reference != null && reference.isObject()) {
                        add(keys, JsonNodes.text(reference, "key"));
                    } else if (reference != null
                            && reference.isString()) {
                        add(keys, reference.asText());
                    }
                }
            }
            JsonNode nodes = JsonNodes.array(content, "nodes");
            if (nodes != null) {
                for (JsonNode node : nodes) {
                    String id = JsonNodes.text(node, "id");
                    if (!allNodes && (nodeId == null || !nodeId.equals(id))) {
                        continue;
                    }
                    add(keys, JsonNodes.text(node, "securityPolicyKey"));
                    if (node.hasNonNull("props")) {
                        add(keys, JsonNodes.text(node.get("props"),
                                "securityPolicyKey"));
                    }
                }
            }
        }
        if (allNodes && definition.xml() != null) {
            Matcher matcher = XML_ATTRIBUTE.matcher(definition.xml());
            while (matcher.find()) {
                add(keys, matcher.group(1));
            }
        }
        return keys;
    }

    private static void add(Set<String> keys, String key) {
        if (key != null && !key.isBlank()) {
            keys.add(key.trim());
        }
    }
}
