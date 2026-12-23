package com.example.spike.engineshared.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


/**
 * Parsed sr:reference extension element: the editor's per-node props
 * (assignee routing, automation preset config, approval link, wait flag).
 * Extension elements are keyed by local name, so a task may carry several
 * "reference" elements (form/sla/sr); the namespace/prefix decides which
 * one is ours, mirroring FormReference/SlaReference.
 *
 * <p>Every sr:reference on the element is merged (MRR-288 /
 * IDREF29): imported XML may split the attributes over several
 * references, and first-wins silently dropped the second one's
 * notification/decision/audit kind at runtime. The same attribute
 * with two different non-blank values is a conflict and fails
 * clearly instead of picking a winner — the validators/compiler
 * block it at deploy, this is the runtime backstop. The deploy-side
 * mirror is {@code ModelTypeTaskCompiler.srReference}.
 *
 * <p>Step 8a (cluster A): moved verbatim from
 * {@code notification.api} to {@code engineshared.api} — the
 * sr:reference vocabulary is engine-shared, and the move cuts
 * assignment/audit/decisionservice -&gt; notification. Attribute
 * names, merge and conflict semantics are unchanged.
 */
public record SrReference(Map<String, String> attributes) {

    public String get(String name) {
        String value = attributes.get(name);
        return value == null || value.isBlank() ? null : value;
    }

    public static SrReference fromBpmn(
            Map<String, List<org.flowable.bpmn.model.ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        Map<String, String> merged = null;
        for (org.flowable.bpmn.model.ExtensionElement element
                : extensions.getOrDefault(SrReferenceKeys.REFERENCE, List.of())) {
            if (!isSrElement(element.getNamespace(),
                    element.getNamespacePrefix())) {
                continue;
            }
            // MRR-312 / IDREF45: every value of a duplicated
            // attribute in one element merges (conflict fails),
            // never values.get(0) first-wins.
            Map<String, String> attrs = new LinkedHashMap<>();
            element.getAttributes().forEach((name, values) -> {
                if (values != null) {
                    for (var value : values) {
                        mergeInto(attrs, name, value.getValue());
                    }
                }
            });
            merged = merge(merged, attrs);
        }
        return merged == null ? null : new SrReference(merged);
    }

    public static SrReference fromCmmn(
            Map<String, List<org.flowable.cmmn.model.ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        Map<String, String> merged = null;
        for (org.flowable.cmmn.model.ExtensionElement element
                : extensions.getOrDefault(SrReferenceKeys.REFERENCE, List.of())) {
            if (!isSrElement(element.getNamespace(),
                    element.getNamespacePrefix())) {
                continue;
            }
            // MRR-312 / IDREF45: every value of a duplicated
            // attribute in one element merges (conflict fails),
            // never values.get(0) first-wins.
            Map<String, String> attrs = new LinkedHashMap<>();
            element.getAttributes().forEach((name, values) -> {
                if (values != null) {
                    for (var value : values) {
                        mergeInto(attrs, name, value.getValue());
                    }
                }
            });
            merged = merge(merged, attrs);
        }
        return merged == null ? null : new SrReference(merged);
    }

    /**
     * Merge one reference's attributes; conflict fails clearly.
     * Namespace declarations are not reference attributes
     * (MRR-305 / IDREF39): the engine surfaces xmlns:sr as an
     * attribute named 'sr', and two references declaring it
     * with different URIs must not conflict. Values are trimmed
     * so a padded key merges with its plain twin, mirroring the
     * deploy-side parser.
     */
    private static Map<String, String> merge(Map<String, String> merged,
            Map<String, String> attrs) {
        Map<String, String> result = merged == null
                ? new LinkedHashMap<>() : merged;
        attrs.forEach((name, rawValue) ->
                mergeInto(result, name, rawValue));
        return result;
    }

    private static void mergeInto(Map<String, String> result,
                                  String name, String rawValue) {
        if (SrReferenceKeys.PREFIX.equals(name)
                || "xmlns".equals(name)
                || name.startsWith("xmlns:")) {
            return;
        }
        String value = rawValue == null ? null : rawValue.trim();
        String existing = result.get(name);
        if (existing == null || (existing.isBlank()
                && value != null && !value.isBlank())) {
            result.put(name, value);
        } else if (value != null && !value.isBlank()
                && !existing.isBlank() && !existing.equals(value)) {
            throw new IllegalStateException(
                    "Conflicting sr:reference values for '" + name
                            + "': '" + existing + "' and '" + value
                            + "'; keep one value per attribute");
        }
    }

    private static boolean isSrElement(String namespace, String prefix) {
        if (SrReferenceKeys.PREFIX.equals(prefix)) {
            return true;
        }
        return namespace != null && (namespace.equals(SrReferenceKeys.NAMESPACE)
                || namespace.endsWith("/sr") || namespace.endsWith(":sr")
                || namespace.endsWith("/service-registry"));
    }
}
