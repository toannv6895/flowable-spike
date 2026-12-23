package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * sr:reference task compilation (step 7e, design section 5.2):
 * unsupported sr element rejection and the TASK_ELEMENTS-order
 * rewrite of notification/decision-service/audit tasks to their
 * delegate form, moved verbatim from the pre-7e
 * ModelTypeTaskCompiler. Lives in engineshared.application, not
 * in a standard module (DL7-4): mixed documents run one pipeline
 * and engineshared must not import bpmn/cmmn.
 */
final class SrReferenceCompiler {

    private SrReferenceCompiler() {
    }

    /**
     * The TASK_ELEMENTS-order sr:reference rewrite loop of the
     * pre-7e compile(), verbatim: task-element order (not
     * document order), conflict checks before the rename, and
     * the per-element CMMN/BPMN delegate form are behaviour.
     */
    static boolean rewriteSrReferenceTasks(Document document) {
        boolean changed = false;
        for (String localName : ModelElementCatalog.TASK_ELEMENTS) {
            for (Element element
                    : XmlDom.elements(document, localName)) {
                if (!ModelElementCatalog.isModelElement(element)
                        || ModelElementCatalog.hasExtensionAncestor(element)) {
                    continue;
                }
                Map<String, String> reference =
                        ModelElementCatalog.srReference(element);
                String notificationKey = blankToNull(
                        reference.get("notificationKey"));
                String decisionServiceKey = blankToNull(
                        reference.get("decisionServiceKey"));
                boolean auditTask = "true".equals(
                        reference.get("auditTask"));
                if (notificationKey == null
                        && decisionServiceKey == null && !auditTask) {
                    continue;
                }
                if (auditTask) {
                    String auditType = reference.get("auditType");
                    if (auditType == null || auditType.isBlank()) {
                        throw new EngineException(
                                ErrorCodes.DEPLOY_FAILED, 422,
                                "Audit task '"
                                        + element.getAttribute("id")
                                        + "' has no audit type; "
                                        + "set the audit type before "
                                        + "deploying");
                    }
                    if (notificationKey != null
                            || decisionServiceKey != null) {
                        throw new EngineException(
                                ErrorCodes.DEPLOY_FAILED, 422,
                                "Task '" + element.getAttribute("id")
                                        + "' is both an audit task "
                                        + "and a notification/decision "
                                        + "task; choose one");
                    }
                }
                if (notificationKey != null
                        && decisionServiceKey != null) {
                    throw new EngineException(
                            ErrorCodes.DEPLOY_FAILED, 422,
                            "Task '" + element.getAttribute("id")
                                    + "' is both a notification "
                                    + "task and a decision task; "
                                    + "choose one");
                }
                if (decisionServiceKey != null
                        && blankToNull(reference.get(
                                "decisionKey")) != null) {
                    throw new EngineException(
                            ErrorCodes.DEPLOY_FAILED, 422,
                            "Task '" + element.getAttribute("id")
                                    + "' references both a decision "
                                    + "table and a decision service; "
                                    + "choose one");
                }
                Element target = renameIfNeeded(document, element,
                        localName);
                boolean cmmn = ModelElementCatalog.CMMN_MODEL_NS.equals(
                        target.getNamespaceURI());
                String namespace = cmmn ? ModelElementCatalog.FLOWABLE_CMMN_NS
                        : ModelElementCatalog.FLOWABLE_BPMN_NS;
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
        return changed;
    }

    /**
     * Defense behind the validators (W2-BPMN-REV-IDREF22): an
     * sr notification/decision/audit reference on an element the
     * compiler does not rewrite would deploy and silently never
     * run, so deploy rejects it clearly instead. Other
     * sr:reference attributes (formKey, slaKey, ...) on those
     * elements are editor metadata and stay valid.
     */
    static void rejectUnsupportedSrElements(Document document) {
        for (Element element : XmlDom.allElements(document)) {
            if (!ModelElementCatalog.isModelElement(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            // MRR-289 / IDREF29: conflicting duplicate sr:reference
            // attributes must never resolve first-wins at deploy.
            List<String> conflicts = ModelElementCatalog.srReferenceConflicts(element);
            if (!conflicts.isEmpty()) {
                throw new EngineException(ErrorCodes.DEPLOY_FAILED,
                        422, "Task '" + element.getAttribute("id")
                                + "' carries conflicting sr:reference"
                                + " values for '"
                                + String.join("', '", conflicts)
                                + "'; keep one value per attribute"
                                + " before deploying");
            }
            String localName = element.getLocalName();
            if (localName == null
                    || ModelElementCatalog.TASK_ELEMENTS.contains(localName)) {
                continue;
            }
            Map<String, String> reference = ModelElementCatalog.srReference(element);
            if (blankToNull(reference.get("notificationKey")) == null
                    && blankToNull(reference.get(
                            "decisionServiceKey")) == null
                    && !"true".equals(reference.get("auditTask"))) {
                continue;
            }
            throw new EngineException(ErrorCodes.DEPLOY_FAILED,
                    422, "Task '" + element.getAttribute("id")
                            + "' (" + localName + ") carries a "
                            + "notification/decision/audit reference "
                            + "that cannot run on this element; move "
                            + "the reference to a service, send, "
                            + "decision or audit task, or remove it");
        }
    }

    static Element renameIfNeeded(Document document, Element element,
                                   String localName) {
        boolean cmmn = isCmmn(document, element);
        String renamed = switch (localName) {
            // IDREF26: a delegate on a BPMN generic task never
            // runs, so BPMN task/decisionTask rewrite to the
            // serviceTask the engine executes; CMMN runs the
            // delegate on its generic task.
            case "task" -> cmmn ? null : "serviceTask";
            case "decisionTask" -> cmmn ? "task" : "serviceTask";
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
        copy.removeAttributeNS(ModelElementCatalog.FLOWABLE_CMMN_NS,
                "decisionTableReferenceKey");
        copy.removeAttribute("implementation");
        while (element.hasChildNodes()) {
            copy.appendChild(element.getFirstChild());
        }
        element.getParentNode().replaceChild(copy, element);
        return copy;
    }

    static boolean isCmmn(Document document,
                                  Element element) {
        String namespace = element.getNamespaceURI();
        if (namespace == null && document.getDocumentElement() != null) {
            namespace = document.getDocumentElement()
                    .getNamespaceURI();
        }
        return ModelElementCatalog.CMMN_MODEL_NS.equals(namespace);
    }

    static void removeFieldExtensions(Element element, String field) {
        // MRR-320 / IDREF51: only the model extensionElements
        // and model/flowable fields are the engine's; a field
        // in vendor extensionElements is metadata to keep.
        for (Element extensions
                : XmlDom.children(element, "extensionElements")) {
            if (!ModelElementCatalog.isModelElement(extensions)) {
                continue;
            }
            for (Element child
                    : XmlDom.children(extensions, "field")) {
                if (!ModelElementCatalog.isModelElement(child)
                        && !ModelElementCatalog.FLOWABLE_BPMN_NS.equals(
                                child.getNamespaceURI())
                        && !ModelElementCatalog.FLOWABLE_CMMN_NS.equals(
                                child.getNamespaceURI())) {
                    continue;
                }
                if (field.equals(child.getAttribute("name"))) {
                    extensions.removeChild(child);
                }
            }
        }
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
