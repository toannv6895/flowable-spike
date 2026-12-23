package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.SrReferenceKeySyntax;
import java.util.List;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * CMMN task compilation (step 7e): decisionTask governing-key
 * translation, decision declaration completion and the
 * tenant-aware processTask fallback injection, moved verbatim
 * from the pre-7e ModelTypeTaskCompiler. Lives in
 * engineshared.application (DL7-4), not in the cmmn module.
 */
final class CmmnTaskCompiler {

    private CmmnTaskCompiler() {
    }

    /**
     * One CMMN decisionTask to the shape the engine runs
     * (INT-REV-RUNTIME-1 reopen): a plain governing key becomes
     * plain {@code decisionRef} pointing at a
     * {@code <decision externalRef=key>} declaration the
     * compiler ensures under definitions (the editor writes
     * that declaration itself; API/import shapes without it
     * started with decisionKey null); an expression governing
     * key becomes the {@code decisionRefExpression} child the
     * engine evaluates, and the editor's
     * {@code <decision id="${...}">} declaration — invalid
     * NCName, deploy 422 — is dropped from the deploy copy.
     * Surplus governing attribute forms never ride along
     * (MRR-328).
     */
    static boolean rewriteDecisionTask(Document document,
            Element element, String governing) {
        boolean changed = false;
        boolean expression =
                SrReferenceKeySyntax.isExpression(governing);
        for (String attr : List.of("decisionRef", "implementation",
                "decisionTableReferenceKey")) {
            if (BpmnTaskCompiler.hasAttributeForm(element, attr)) {
                BpmnTaskCompiler.removeAttributeForms(element, attr);
                changed = true;
            }
        }
        List<Element> refExpressions = XmlDom.children(element,
                "decisionRefExpression");
        if (expression) {
            // Drop the editor declaration for this expression:
            // id/externalRef carry the literal ${...}, which is
            // not a valid NCName and blocks deploy.
            Element root = document.getDocumentElement();
            if (root != null) {
                for (Element declaration : XmlDom.children(root,
                        "decision")) {
                    if (ModelElementCatalog.isModelElement(declaration)
                            && (governing.equals(declaration
                                            .getAttribute("id"))
                                    || governing.equals(declaration
                                            .getAttribute(
                                                    "externalRef")))) {
                        root.removeChild(declaration);
                        changed = true;
                    }
                }
            }
            boolean keep = refExpressions.size() == 1
                    && governing.equals(SrReferenceCompiler.blankToNull(XmlDom.directText(
                            refExpressions.get(0))) == null ? null
                            : XmlDom.directText(
                                    refExpressions.get(0)).trim());
            if (!keep) {
                for (Element child : refExpressions) {
                    element.removeChild(child);
                }
                String prefix = element.getPrefix();
                String qualified = prefix == null || prefix.isBlank()
                        ? "decisionRefExpression"
                        : prefix + ":decisionRefExpression";
                Element expressionElement = document
                        .createElementNS(element.getNamespaceURI(),
                                qualified);
                expressionElement.setTextContent(governing);
                element.appendChild(expressionElement);
                changed = true;
            }
            return changed;
        }
        for (Element child : refExpressions) {
            element.removeChild(child);
            changed = true;
        }
        String declarationId = ensureDecisionDeclaration(document,
                element, governing);
        element.setAttribute("decisionRef", declarationId);
        return true;
    }

    /**
     * Id of a {@code <decision externalRef=key>} declaration
     * under definitions, creating it at the tDefinitions
     * sequence position (after case/process, before
     * extensionElements/relationship) when absent. An existing
     * declaration is reused only when id and externalRef both
     * name the key; a colliding id (another element, or a
     * declaration for a different key) gets a derived id so
     * the deploy copy stays xs:ID-unique and no user
     * declaration is overwritten.
     */
    static String ensureDecisionDeclaration(Document document,
            Element task, String key) {
        Element root = document.getDocumentElement();
        java.util.Set<String> takenIds = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            String id = element.getAttribute("id");
            if (id != null && !id.isBlank()) {
                takenIds.add(id);
            }
        }
        if (root != null) {
            for (Element declaration : XmlDom.children(root,
                    "decision")) {
                if (ModelElementCatalog.isModelElement(declaration)
                        && key.equals(declaration
                                .getAttribute("externalRef"))
                        && DiNormalization.isNcName(declaration.getAttribute("id"))) {
                    return declaration.getAttribute("id");
                }
            }
        }
        String id = key;
        if (!DiNormalization.isNcName(id) || takenIds.contains(id)) {
            id = key.replaceAll("[^A-Za-z0-9_.-]", "_")
                    + "Decision";
            if (!DiNormalization.isNcName(id)) {
                id = "decision" + id;
            }
            int suffix = 2;
            String candidate = id;
            while (takenIds.contains(candidate)) {
                candidate = id + suffix++;
            }
            id = candidate;
        }
        String prefix = task.getPrefix();
        String qualified = prefix == null || prefix.isBlank()
                ? "decision" : prefix + ":decision";
        Element declaration = document.createElementNS(
                task.getNamespaceURI(), qualified);
        declaration.setAttribute("id", id);
        declaration.setAttribute("name", key);
        declaration.setAttribute("externalRef", key);
        if (root == null) {
            return id;
        }
        Element before = null;
        for (Element child : XmlDom.children(root, null)) {
            String local = child.getLocalName();
            boolean own = child.getNamespaceURI() == null
                    || child.getNamespaceURI().isBlank()
                    || ModelElementCatalog.CMMN_MODEL_NS.equals(child.getNamespaceURI());
            if (!own || !java.util.Set.of("import",
                    "caseFileItemDefinition", "case", "process",
                    "decision", "documentation").contains(local)) {
                before = child;
                break;
            }
        }
        if (before == null) {
            root.appendChild(declaration);
        } else {
            root.insertBefore(declaration, before);
        }
        return id;
    }

    /**
     * CMMN processTask fallback, tenant-aware (MRR-285 /
     * IDREF28, security): the editor always writes
     * {@code flowable:fallbackToDefaultTenant="true"} so a child
     * process deployed in the blank tenant resolves from a case
     * running under the explicit "default" tenant (IDREF24).
     * Outside the default tenant that same flag would let a case
     * run a child process that only exists in the default tenant
     * — a cross-tenant leak (§7.4 fail-closed) — so injection
     * happens only for the default tenant, and an explicit
     * {@code true} (namespaced, prefixed or unqualified) in any
     * other tenant is normalised to {@code false}: the child
     * must resolve in the case's own tenant, and the validator
     * blocks the deploy clearly when it does not exist there.
     * An explicit {@code false} is the modeller's choice and is
     * recognised in every attribute form, including unqualified.
     */
    static boolean ensureProcessTaskFallback(Document document,
                                              String tenantId) {
        boolean defaultTenant = tenantId == null
                || tenantId.isBlank()
                || com.example.spike.engineshared.api.EngineDefaults
                        .DEFAULT_TENANT.equals(tenantId);
        boolean changed = false;
        for (Element element
                : XmlDom.elements(document, "processTask")) {
            if (!ModelElementCatalog.isModelElement(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            changed |= rewriteProcessRefExpression(document, element);
            String existing = fallbackValue(element);
            if (defaultTenant) {
                if (existing == null) {
                    element.setAttributeNS(ModelElementCatalog.FLOWABLE_CMMN_NS,
                            "flowable:fallbackToDefaultTenant",
                            "true");
                    changed = true;
                }
            } else if ("true".equalsIgnoreCase(
                    existing == null ? "" : existing.trim())) {
                // Fail closed: drop every form, write one false.
                element.removeAttributeNS(ModelElementCatalog.FLOWABLE_CMMN_NS,
                        "fallbackToDefaultTenant");
                element.removeAttribute(
                        "flowable:fallbackToDefaultTenant");
                element.removeAttribute("fallbackToDefaultTenant");
                element.setAttributeNS(ModelElementCatalog.FLOWABLE_CMMN_NS,
                        "flowable:fallbackToDefaultTenant",
                        "false");
                changed = true;
            }
        }
        return changed;
    }

    /**
     * A processRef expression (MRR-290/298/299 / IDREF30/34): the
     * editor and API carry {@code processRef="${childKey}"}, but
     * the CMMN engine looks that up as a literal process key — the
     * shape it evaluates is the {@code processRefExpression}
     * child element (mutually exclusive with processRef). Rewrite
     * at deploy like the sr task kinds; stored XML keeps the
     * editor form. A native child needs no rewrite; attr + child
     * naming the same value drops the redundant shape the engine
     * does not read; conflicting shapes block clearly instead of
     * deploying whichever the engine happens to pick.
     */
    static boolean rewriteProcessRefExpression(Document document,
            Element element) {
        ModelElementCatalog.ProcessReference reference = ModelElementCatalog.processReference(element);
        if (reference.conflict()) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Process task '" + element.getAttribute("id")
                            + "' carries conflicting processRef "
                            + "values (attribute and/or "
                            + "processRefExpression child); keep one "
                            + "process reference before deploying");
        }
        String processRef = reference.governing();
        if (processRef == null) {
            return false;
        }
        boolean expression =
                SrReferenceKeySyntax.isExpression(processRef);
        if (reference.hasAttribute() && reference.hasChild()) {
            // Same value in both shapes: keep the one the engine
            // reads (child for an expression, attribute for a
            // plain key), drop the other.
            if (expression) {
                removeProcessRefAttributes(element);
            } else {
                for (Element child : XmlDom.children(element,
                        "processRefExpression")) {
                    element.removeChild(child);
                }
            }
            return true;
        }
        if (!expression || reference.hasChild()) {
            return false;
        }
        removeProcessRefAttributes(element);
        String prefix = element.getPrefix();
        String qualified = prefix == null || prefix.isBlank()
                ? "processRefExpression"
                : prefix + ":processRefExpression";
        Element expressionElement = document.createElementNS(
                element.getNamespaceURI(), qualified);
        expressionElement.setTextContent(processRef);
        element.appendChild(expressionElement);
        return true;
    }

    static void removeProcessRefAttributes(Element element) {
        BpmnTaskCompiler.removeAttributeForms(element, "processRef");
    }

    /** fallbackToDefaultTenant in any attribute form, or null. */
    static String fallbackValue(Element element) {
        if (element.hasAttributeNS(ModelElementCatalog.FLOWABLE_CMMN_NS,
                "fallbackToDefaultTenant")) {
            return element.getAttributeNS(ModelElementCatalog.FLOWABLE_CMMN_NS,
                    "fallbackToDefaultTenant");
        }
        if (element.hasAttribute(
                "flowable:fallbackToDefaultTenant")) {
            return element.getAttribute(
                    "flowable:fallbackToDefaultTenant");
        }
        if (element.hasAttribute("fallbackToDefaultTenant")) {
            return element.getAttribute("fallbackToDefaultTenant");
        }
        return null;
    }
}
