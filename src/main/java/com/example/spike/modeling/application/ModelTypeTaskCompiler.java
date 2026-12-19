package com.example.spike.modeling.application;

import java.util.List;
import java.util.Map;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Compiles đợt-2 model-type task props to delegates at deploy (stored
 * XML keeps the editor form): a task whose sr:reference carries
 * {@code notificationKey} becomes {@code ${notificationTask}}, one
 * with {@code decisionServiceKey} becomes
 * {@code ${decisionServiceTask}} and an audit task
 * ({@code auditTask="true"}) becomes {@code ${auditTask}} — a missing
 * {@code auditType} or a second task kind on the same node is a 422.
 * A decision task referencing a
 * decision service excludes a decision table [observed]: both
 * decisionKey and decisionServiceKey on one node is a 422. CMMN
 * decisionTask / BPMN businessRuleTask elements are renamed to the
 * generic task/serviceTask the delegate runs on; planItem definitionRef
 * and sequence flows keep pointing at the same id.
 */
@Component
public class ModelTypeTaskCompiler {

    private static final String FLOWABLE_BPMN_NS =
            "http://flowable.org/bpmn";
    private static final String FLOWABLE_CMMN_NS =
            "http://flowable.org/cmmn";
    private static final List<String> TASK_ELEMENTS = List.of(
            "serviceTask", "task", "decisionTask", "businessRuleTask",
            "sendTask");

    public String compile(String xml) {
        if (xml == null || (!xml.contains("notificationKey")
                && !xml.contains("decisionServiceKey")
                && !xml.contains("auditTask"))) {
            return xml;
        }
        try {
            Document document = XmlDom.parse(xml);
            boolean changed = false;
            for (String localName : TASK_ELEMENTS) {
                for (Element element
                        : XmlDom.elements(document, localName)) {
                    Map<String, String> reference =
                            srReference(element);
                    String notificationKey =
                            reference.get("notificationKey");
                    String decisionServiceKey =
                            reference.get("decisionServiceKey");
                    boolean auditTask = "true".equals(
                            reference.get("auditTask"));
                    if (notificationKey == null
                            && decisionServiceKey == null && !auditTask) {
                        continue;
                    }
                    if (auditTask) {
                        String auditType = reference.get("auditType");
                        if (auditType == null || auditType.isBlank()) {
                            throw new ModelingException(
                                    ErrorCodes.DEPLOY_FAILED, 422,
                                    "Audit task '"
                                            + element.getAttribute("id")
                                            + "' has no audit type; "
                                            + "set the audit type before "
                                            + "deploying");
                        }
                        if (notificationKey != null
                                || decisionServiceKey != null) {
                            throw new ModelingException(
                                    ErrorCodes.DEPLOY_FAILED, 422,
                                    "Task '" + element.getAttribute("id")
                                            + "' is both an audit task "
                                            + "and a notification/decision "
                                            + "task; choose one");
                        }
                    }
                    if (decisionServiceKey != null
                            && reference.get("decisionKey") != null) {
                        throw new ModelingException(
                                ErrorCodes.DEPLOY_FAILED, 422,
                                "Task '" + element.getAttribute("id")
                                        + "' references both a decision "
                                        + "table and a decision service; "
                                        + "choose one");
                    }
                    Element target = renameIfNeeded(document, element,
                            localName);
                    boolean cmmn = target.getNamespaceURI() != null
                            && target.getNamespaceURI().contains("CMMN");
                    String namespace = cmmn ? FLOWABLE_CMMN_NS
                            : FLOWABLE_BPMN_NS;
                    if (cmmn) {
                        target.setAttributeNS(namespace, "flowable:type",
                                "java");
                    } else {
                        // BPMN service tasks take the delegate
                        // expression alone; flowable:type="java" is
                        // invalid there (dmn/http types are dropped).
                        target.removeAttributeNS(namespace, "type");
                    }
                    target.setAttributeNS(namespace,
                            "flowable:delegateExpression",
                            auditTask ? "${auditTask}"
                                    : notificationKey != null
                                            ? "${notificationTask}"
                                            : "${decisionServiceTask}");
                    // DMN-task field extensions would confuse the
                    // delegate task; sr:reference stays the config.
                    removeFieldExtensions(target,
                            "decisionTableReferenceKey");
                    changed = true;
                }
            }
            return changed ? XmlDom.serialize(document) : xml;
        } catch (ModelingException e) {
            throw e;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }

    private Element renameIfNeeded(Document document, Element element,
                                   String localName) {
        String renamed = switch (localName) {
            case "decisionTask" -> "task";
            case "businessRuleTask", "sendTask" -> "serviceTask";
            default -> null;
        };
        if (renamed == null) {
            return element;
        }
        String prefix = element.getPrefix();
        String qualified = prefix == null || prefix.isBlank()
                ? renamed : prefix + ":" + renamed;
        Element copy = document.createElementNS(
                element.getNamespaceURI(), qualified);
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node attribute = attributes.item(i);
            if (attribute.getNamespaceURI() != null) {
                copy.setAttributeNS(attribute.getNamespaceURI(),
                        attribute.getNodeName(),
                        attribute.getNodeValue());
            } else {
                copy.setAttribute(attribute.getNodeName(),
                        attribute.getNodeValue());
            }
        }
        // Decision-task-only attrs do not belong on a generic task.
        copy.removeAttribute("decisionRef");
        copy.removeAttributeNS(FLOWABLE_CMMN_NS,
                "decisionTableReferenceKey");
        copy.removeAttribute("implementation");
        while (element.hasChildNodes()) {
            copy.appendChild(element.getFirstChild());
        }
        element.getParentNode().replaceChild(copy, element);
        return copy;
    }

    private void removeFieldExtensions(Element element, String field) {
        for (Element extensions
                : XmlDom.children(element, "extensionElements")) {
            for (Element child
                    : XmlDom.children(extensions, "field")) {
                if (field.equals(child.getAttribute("name"))) {
                    extensions.removeChild(child);
                }
            }
        }
    }

    /** sr:reference attributes of one element (empty when absent). */
    static Map<String, String> srReference(Element element) {
        for (Element extensions
                : XmlDom.children(element, "extensionElements")) {
            for (Element child : XmlDom.children(extensions, null)) {
                if (!"reference".equals(child.getLocalName())) {
                    continue;
                }
                String prefix = child.getPrefix();
                String namespace = child.getNamespaceURI();
                if (!"sr".equals(prefix) && (namespace == null
                        || !(namespace.endsWith("/sr")
                        || namespace.endsWith(":sr")
                        || namespace.endsWith("/service-registry")))) {
                    continue;
                }
                Map<String, String> attributes =
                        new java.util.LinkedHashMap<>();
                NamedNodeMap attrs = child.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    Node attr = attrs.item(i);
                    attributes.put(attr.getLocalName() == null
                            ? attr.getNodeName() : attr.getLocalName(),
                            attr.getNodeValue());
                }
                return attributes;
            }
        }
        return Map.of();
    }
}
