package com.example.spike.sla.engine;

import java.util.List;
import java.util.Map;

import org.flowable.bpmn.model.ExtensionAttribute;
import org.flowable.bpmn.model.ExtensionElement;

/** Parsed sla:reference extension element. */
public record SlaReference(String key, Integer version) {

    public static SlaReference fromBpmn(Map<String, List<ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        List<ExtensionElement> elements = extensions.get(ExtensionElements.REFERENCE);
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        ExtensionElement element = elements.get(0);
        return new SlaReference(attribute(element, ExtensionElements.ATTR_KEY),
                parseVersion(attribute(element, ExtensionElements.ATTR_VERSION)));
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
        org.flowable.cmmn.model.ExtensionElement element = elements.get(0);
        return new SlaReference(cmmnAttribute(element, ExtensionElements.ATTR_KEY),
                parseVersion(cmmnAttribute(element, ExtensionElements.ATTR_VERSION)));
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
        return value == null || value.isBlank() ? null : Integer.valueOf(value.trim());
    }
}
