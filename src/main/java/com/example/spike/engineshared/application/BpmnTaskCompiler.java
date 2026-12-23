package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import java.util.List;
import java.util.ArrayList;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Governing decision-task compilation (step 7e): the
 * serviceTask/businessRuleTask/decisionTask loop in its locked
 * order, with the BPMN DMN serviceTask rewrite inline and the
 * CMMN decisionTask branch delegated to CmmnTaskCompiler at the
 * same point. Moved verbatim from the pre-7e
 * ModelTypeTaskCompiler; lives in engineshared.application
 * (DL7-4), not in the bpmn module.
 */
final class BpmnTaskCompiler {

    private BpmnTaskCompiler() {
    }

    /**
     * Governing decision shapes the engine cannot run as stored,
     * rewritten to the DMN serviceTask it does run (MRR-307/310,
     * IDREF41/48, coordinator decision): a businessRuleTask
     * editor shape (implementation and/or sr decisionKey naming
     * a decision table — the engine has no Drools) becomes
     * {@code serviceTask flowable:type="dmn"} carrying the
     * governing key in the decisionTableReferenceKey field, and
     * a {@code serviceTask type="dmn"} naming its table only in
     * the attribute gets the same field written from the
     * attribute (precedence field&gt;attr MRR-301 is executed,
     * not just declared). A decisionServiceKey / notification /
     * audit reference keeps the delegate rewrite below; a
     * conflicting dual-form attribute (MRR-309 / IDREF43)
     * blocks here as the deploy backstop behind the validators.
     * Stored XML keeps the editor form.
     */
    static boolean rewriteGoverningDecisionTasks(
            Document document) {
        boolean changed = false;
        String documentKind = ModelElementCatalog.documentKind(document);
        for (String localName : List.of("serviceTask",
                "businessRuleTask", "decisionTask")) {
            for (Element element : XmlDom.elements(document,
                    localName)) {
                if (!ModelElementCatalog.isModelElement(element)) {
                    continue;
                }
                ModelElementCatalog.DecisionReference reference =
                        ModelElementCatalog.decisionReference(element);
                boolean delegateKind = ModelElementCatalog.delegateKind(element);
                // MRR-321/322 / IDREF52: governing shape in the
                // wrong model blocks clearly at deploy too (the
                // validators name it first); rewriting it into
                // the other engine's shape silently ran nothing.
                if (ModelElementCatalog.wrongModelDecision(documentKind, reference,
                        delegateKind)) {
                    throw new EngineException(
                            ErrorCodes.DEPLOY_FAILED, 422,
                            "Task '" + element.getAttribute("id")
                                    + "' (" + localName
                                    + ") carries a decision "
                                    + "reference that cannot run "
                                    + "in a " + documentKind
                                    + " model; use "
                                    + ("BPMN".equals(documentKind)
                                            ? "a business rule or "
                                                    + "DMN task"
                                            : "a decision task")
                                    + " for a decision table, or "
                                    + "remove the reference");
                }
                if (reference.conflict()) {
                    throw new EngineException(
                            ErrorCodes.DEPLOY_FAILED, 422,
                            "Task '" + element.getAttribute("id")
                                    + "' carries conflicting "
                                    + "decision reference values "
                                    + "(attribute forms or "
                                    + "governing attributes "
                                    + "disagree); keep one "
                                    + "decision value before "
                                    + "deploying");
                }
                if (delegateKind) {
                    continue;
                }
                String governing = reference.governingTableKey();
                if (governing == null) {
                    continue;
                }
                boolean business = "businessRuleTask"
                        .equals(localName);
                boolean dmnService = "serviceTask".equals(localName)
                        && "dmn".equals(reference.type());
                if ("decisionTask".equals(localName)) {
                    // INT-REV-RUNTIME-1 reopen (QA1/QA2): the
                    // engine converter reads only the plain
                    // decisionRef attribute pointing at a
                    // <decision externalRef=key> declaration, or
                    // a decisionRefExpression child it evaluates
                    // to the key. flowable:decisionRef /
                    // decisionTableReferenceKey are editor forms
                    // it ignores (decisionKey null at start).
                    // Translate the governing key to the engine
                    // shape on the deploy copy; stored XML keeps
                    // the editor form.
                    changed |= CmmnTaskCompiler.rewriteDecisionTask(document, element,
                            governing);
                    continue;
                }
                if (!business && !dmnService) {
                    continue;
                }
                Element target = business
                        ? SrReferenceCompiler.renameIfNeeded(document, element,
                                localName)
                        : element;
                // Live IDREF43 guard: plain type="dmn" is not
                // allowed on a BPMN serviceTask (engine XSD);
                // keep exactly one flowable:type form.
                removeAttributeForms(target, "type");
                target.setAttributeNS(ModelElementCatalog.FLOWABLE_BPMN_NS,
                        "flowable:type", "dmn");
                // MRR-328 / IDREF56: exactly one governing
                // value survives on the deploy copy — surplus
                // implementation/decisionRef forms (same value
                // guard included) must not ride along for the
                // engine or diagram to read differently.
                removeAttributeForms(target, "implementation");
                removeAttributeForms(target, "decisionRef");
                removeAttributeForms(target,
                        "decisionTableReferenceKey");
                ensureDecisionField(document, target, governing);
                changed = true;
            }
        }
        return changed;
    }

    static boolean hasAttributeForm(Element element,
            String localName) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (localName.equals(local) && ModelElementCatalog.isModelAttribute(attr)) {
                return true;
            }
        }
        return false;
    }

    /** Drop every plain/flowable form of one attribute. */
    static void removeAttributeForms(Element element,
                                             String localName) {
        List<Node> drop = new ArrayList<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (localName.equals(local) && ModelElementCatalog.isModelAttribute(attr)) {
                drop.add(attr);
            }
        }
        for (Node attr : drop) {
            if (attr.getNamespaceURI() != null) {
                element.removeAttributeNS(attr.getNamespaceURI(),
                        attr.getLocalName());
            } else {
                element.removeAttribute(attr.getNodeName());
            }
        }
    }

    /**
     * The decisionTableReferenceKey field the DMN serviceTask
     * engine reads, written once with the governing key; other
     * extension elements (sr:reference) stay untouched.
     */
    static void ensureDecisionField(Document document,
                                     Element target, String key) {
        Element extensions = null;
        for (Element child : XmlDom.children(target,
                "extensionElements")) {
            if (ModelElementCatalog.isModelElement(child)) {
                extensions = child;
                break;
            }
        }
        if (extensions == null) {
            String prefix = target.getPrefix();
            String qualified = prefix == null || prefix.isBlank()
                    ? "extensionElements"
                    : prefix + ":extensionElements";
            extensions = document.createElementNS(
                    target.getNamespaceURI(), qualified);
            target.insertBefore(extensions,
                    target.getFirstChild());
        }
        SrReferenceCompiler.removeFieldExtensions(target, "decisionTableReferenceKey");
        Element field = document.createElementNS(ModelElementCatalog.FLOWABLE_BPMN_NS,
                "flowable:field");
        field.setAttribute("name", "decisionTableReferenceKey");
        Element string = document.createElementNS(ModelElementCatalog.FLOWABLE_BPMN_NS,
                "flowable:string");
        string.setTextContent(key);
        field.appendChild(string);
        extensions.appendChild(field);
    }
}
