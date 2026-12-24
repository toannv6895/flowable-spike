package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.RecordActionExtension;
import com.example.spike.engineshared.api.XmlDom;

import java.util.List;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Compiler field-first lát B2 (ADR-0009): service task mang
 * {@code sr:recordAction} được gắn delegate
 * {@code ${recordActionTask}} trên bản deploy (XML lưu giữ dạng
 * editor). Cấu hình sai, extension đặt trên element không chạy
 * được, hoặc implementation khác tranh chấp (class/expression/
 * delegate khác/type khác java) đều chặn deploy fail-closed —
 * không để task deploy xanh rồi chạy im lặng/không chạy.
 */
final class RecordActionCompiler {

    private RecordActionCompiler() {
    }

    static boolean rewriteRecordActionTasks(Document document) {
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!RecordActionExtension.hasExtension(element)) {
                continue;
            }
            String localName = element.getLocalName();
            boolean cmmn = SrReferenceCompiler.isCmmn(document,
                    element);
            boolean runnable = ModelElementCatalog
                    .isModelElement(element)
                    && !ModelElementCatalog
                            .hasExtensionAncestor(element)
                    && ("serviceTask".equals(localName)
                            || (cmmn && "task".equals(localName)));
            if (!runnable) {
                throw new EngineException(ErrorCodes.DEPLOY_FAILED,
                        422, "Element '"
                                + element.getAttribute("id")
                                + "' (" + localName
                                + ") carries a record action "
                                + "field that cannot run on this "
                                + "element; move it to a service "
                                + "task or remove it");
            }
            RecordActionExtension.Config config =
                    RecordActionExtension.read(element);
            List<String> problems =
                    RecordActionExtension.problems(config);
            if (!problems.isEmpty()) {
                throw new EngineException(ErrorCodes.DEPLOY_FAILED,
                        422, "Service task '"
                                + element.getAttribute("id")
                                + "' record action field is "
                                + "invalid: "
                                + String.join("; ", problems));
            }
            rejectConflictingImplementation(element, cmmn);
            String namespace = cmmn
                    ? ModelElementCatalog.FLOWABLE_CMMN_NS
                    : ModelElementCatalog.FLOWABLE_BPMN_NS;
            if (cmmn) {
                element.setAttributeNS(namespace, "flowable:type",
                        "java");
            } else {
                element.removeAttributeNS(namespace, "type");
            }
            String current = element.getAttributeNS(namespace,
                    "delegateExpression");
            if (!RecordActionExtension.DELEGATE.equals(current)) {
                element.setAttributeNS(namespace,
                        "flowable:delegateExpression",
                        RecordActionExtension.DELEGATE);
                changed = true;
            }
        }
        return changed;
    }

    private static void rejectConflictingImplementation(
            Element element, boolean cmmn) {
        String namespace = cmmn
                ? ModelElementCatalog.FLOWABLE_CMMN_NS
                : ModelElementCatalog.FLOWABLE_BPMN_NS;
        for (String attribute : List.of("class", "expression")) {
            String value = firstNonBlank(
                    element.getAttributeNS(namespace, attribute),
                    element.getAttribute(attribute));
            if (value != null) {
                throw conflict(element, attribute);
            }
        }
        String delegate = firstNonBlank(
                element.getAttributeNS(namespace,
                        "delegateExpression"),
                element.getAttribute("delegateExpression"));
        if (delegate != null
                && !RecordActionExtension.DELEGATE.equals(delegate)
                && !"${serviceRegistryTask}".equals(delegate)) {
            // Editor BPMN mặc định ghi ${serviceRegistryTask} cho
            // mọi serviceTask; field actionKey thắng mặc định đó.
            // Delegate tường minh khác là tranh chấp thật.
            throw conflict(element, "delegateExpression");
        }
        String type = firstNonBlank(
                element.getAttributeNS(namespace, "type"),
                element.getAttribute("type"));
        if (type != null && !"java".equals(type)) {
            throw conflict(element, "type");
        }
        java.util.Map<String, String> reference =
                ModelElementCatalog.srReference(element);
        for (String key : List.of("serviceKey", "notificationKey",
                "decisionServiceKey", "decisionKey",
                "customEventKey")) {
            if (RecordActionExtension.blankToNull(
                    reference.get(key)) != null) {
                throw conflict(element, key);
            }
        }
        if ("true".equals(reference.get("auditTask"))) {
            throw conflict(element, "auditTask");
        }
    }

    private static EngineException conflict(Element element,
                                            String field) {
        return new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                "Service task '" + element.getAttribute("id")
                        + "' carries both a record action field "
                        + "and '" + field + "'; choose one "
                        + "implementation before deploying");
    }

    private static String firstNonBlank(String first,
                                        String second) {
        String value = RecordActionExtension.blankToNull(first);
        return value != null ? value
                : RecordActionExtension.blankToNull(second);
    }
}
