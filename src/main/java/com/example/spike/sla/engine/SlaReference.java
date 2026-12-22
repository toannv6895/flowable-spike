package com.example.spike.sla.engine;

import java.util.List;
import java.util.Map;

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
     * (above) and the BPMN validator's XML extractor: the canonical
     * {@code sla} prefix, or any prefix bound to a namespace ending
     * {@code /sla} or {@code :sla}. Validator and runtime must never
     * drift here — a reference the runtime reads but the validator
     * cannot see validates clean, deploys, and only fails at start
     * (GF-1 ghost alias, §7.1).
     */
    public static boolean isSlaElement(String namespace, String prefix) {
        if ("sla".equals(prefix)) {
            return true;
        }
        return namespace != null && (namespace.endsWith("/sla") || namespace.endsWith(":sla"));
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
