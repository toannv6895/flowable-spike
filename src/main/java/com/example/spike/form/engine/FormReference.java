package com.example.spike.form.engine;

import java.util.List;
import java.util.Map;

import org.flowable.bpmn.model.ExtensionAttribute;
import org.flowable.bpmn.model.ExtensionElement;

/**
 * Parsed form:reference extension element. Extension elements are keyed by
 * local name, so a task carrying both sla:reference and form:reference has two
 * "reference" elements; the namespace/prefix decides which one is ours.
 */
public record FormReference(String key, Integer version) {

    public static FormReference fromBpmn(Map<String, List<ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        List<ExtensionElement> elements = extensions.get(ExtensionElements.REFERENCE);
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        for (ExtensionElement element : elements) {
            if (isFormElement(element.getNamespace(), element.getNamespacePrefix())) {
                return new FormReference(attribute(element, ExtensionElements.ATTR_KEY),
                        parseVersion(attribute(element, ExtensionElements.ATTR_VERSION)));
            }
        }
        return null;
    }

    public static FormReference fromCmmn(
            Map<String, List<org.flowable.cmmn.model.ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        List<org.flowable.cmmn.model.ExtensionElement> elements = extensions.get(ExtensionElements.REFERENCE);
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        for (org.flowable.cmmn.model.ExtensionElement element : elements) {
            if (isFormElement(element.getNamespace(), element.getNamespacePrefix())) {
                return new FormReference(cmmnAttribute(element, ExtensionElements.ATTR_KEY),
                        parseVersion(cmmnAttribute(element, ExtensionElements.ATTR_VERSION)));
            }
        }
        return null;
    }

    private static boolean isFormElement(String namespace, String prefix) {
        if (ExtensionElements.PREFIX.equals(prefix)) {
            return true;
        }
        return namespace != null && (namespace.equals(ExtensionElements.NAMESPACE)
                || namespace.endsWith("/form") || namespace.endsWith(":form"));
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
