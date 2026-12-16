package com.example.spike.notification.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.notification.domain.SrReferenceKeys;

/**
 * Parsed sr:reference extension element: the editor's per-node props
 * (assignee routing, automation preset config, approval link, wait flag).
 * Extension elements are keyed by local name, so a task may carry several
 * "reference" elements (form/sla/sr); the namespace/prefix decides which
 * one is ours, mirroring FormReference/SlaReference.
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
        for (org.flowable.bpmn.model.ExtensionElement element
                : extensions.getOrDefault(SrReferenceKeys.REFERENCE, List.of())) {
            if (isSrElement(element.getNamespace(),
                    element.getNamespacePrefix())) {
                Map<String, String> attrs = new LinkedHashMap<>();
                element.getAttributes().forEach((name, values) -> {
                    if (values != null && !values.isEmpty()) {
                        attrs.put(name, values.get(0).getValue());
                    }
                });
                return new SrReference(attrs);
            }
        }
        return null;
    }

    public static SrReference fromCmmn(
            Map<String, List<org.flowable.cmmn.model.ExtensionElement>> extensions) {
        if (extensions == null) {
            return null;
        }
        for (org.flowable.cmmn.model.ExtensionElement element
                : extensions.getOrDefault(SrReferenceKeys.REFERENCE, List.of())) {
            if (isSrElement(element.getNamespace(),
                    element.getNamespacePrefix())) {
                Map<String, String> attrs = new LinkedHashMap<>();
                element.getAttributes().forEach((name, values) -> {
                    if (values != null && !values.isEmpty()) {
                        attrs.put(name, values.get(0).getValue());
                    }
                });
                return new SrReference(attrs);
            }
        }
        return null;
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
