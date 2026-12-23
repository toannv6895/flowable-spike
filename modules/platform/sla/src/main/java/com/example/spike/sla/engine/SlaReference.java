package com.example.spike.sla.engine;

import java.util.List;
import java.util.Map;

import com.example.spike.engineshared.api.SlaReferenceSyntax;

import org.flowable.bpmn.model.ExtensionAttribute;
import org.flowable.bpmn.model.ExtensionElement;

/**
 * Parsed sla:reference extension element. Extension elements are keyed by
 * local name, so a task carrying both sla:reference and form:reference has two
 * "reference" elements; the namespace/prefix decides which one is ours.
 */
public record SlaReference(String key, Integer version) {

    public static SlaReference fromBpmn(Map<String, List<ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        List<ExtensionElement> elements = extensions.get(ExtensionElements.REFERENCE);
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        for (ExtensionElement element : elements) {
            if (isSlaElement(element.getNamespace(), element.getNamespacePrefix())) {
                return new SlaReference(attribute(element, ExtensionElements.ATTR_KEY),
                        parseVersion(attribute(element, ExtensionElements.ATTR_VERSION)));
            }
        }
        return null;
    }

    public static SlaReference fromCmmn(
            Map<String, List<org.flowable.cmmn.model.ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        List<org.flowable.cmmn.model.ExtensionElement> elements = extensions.get(ExtensionElements.REFERENCE);
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        for (org.flowable.cmmn.model.ExtensionElement element : elements) {
            if (isSlaElement(element.getNamespace(), element.getNamespacePrefix())) {
                return new SlaReference(cmmnAttribute(element, ExtensionElements.ATTR_KEY),
                        parseVersion(cmmnAttribute(element, ExtensionElements.ATTR_VERSION)));
            }
        }
        return null;
    }

    /**
     * The one SLA-reference recognition rule, shared by the runtime
     * (above) and the BPMN validator's XML extractor. The rule itself
     * lives in {@link SlaReferenceSyntax} (step 5) so structural-only
     * validation recognises references without a wired port; this
     * delegate keeps the runtime API and guarantees validator and
     * runtime never drift — a reference the runtime reads but the
     * validator cannot see validates clean and deploys (GF-1 ghost
     * alias, §7.1). Do not copy the rule back here.
     */
    public static boolean isSlaElement(String namespace, String prefix) {
        return SlaReferenceSyntax.isSlaReferenceElement(namespace, prefix);
    }

    private static String attribute(ExtensionElement element, String name) {
        List<ExtensionAttribute> attrs = element.getAttributes().get(name);
        return attrs == null || attrs.isEmpty() ? null : attrs.get(0).getValue();
    }

    private static String cmmnAttribute(org.flowable.cmmn.model.ExtensionElement element, String name) {
        List<org.flowable.cmmn.model.ExtensionAttribute> attrs = element.getAttributes().get(name);
        return attrs == null || attrs.isEmpty() ? null : attrs.get(0).getValue();
    }

    private static Integer parseVersion(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
