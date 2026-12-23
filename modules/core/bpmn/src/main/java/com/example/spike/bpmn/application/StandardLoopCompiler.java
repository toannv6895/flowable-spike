package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlDom;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Compiles BPMN standard loops away before deploy. Verified against
 * Flowable OSS 8.0.0: the converter ignores
 * {@code standardLoopCharacteristics} (only multi-instance loop
 * characteristics exist in the engine model), so a loop activity would
 * silently run exactly once. The stored XML keeps the standard form;
 * the deployed copy rewrites each loop activity {@code A} into an
 * exclusive-gateway loop-back:
 * <ul>
 *   <li>{@code testBefore=false} (do-while): {@code A -> gateway},
 *       gateway loops back to {@code A} while the loop condition holds
 *       and the iteration count is below {@code loopMaximum}, otherwise
 *       takes the original outgoing flow as default;</li>
 *   <li>{@code testBefore=true} (while): incoming flows land on the
 *       gateway first, so {@code A} is skipped entirely when the
 *       condition is already false.</li>
 * </ul>
 * Iterations are counted by {@link StandardLoopCounter} (execution
 * listener on {@code A}, variable {@code __loop_<activityId>_count}).
 * Shapes the rewrite cannot preserve — not exactly one outgoing flow,
 * a conditional outgoing flow, or neither condition nor maximum —
 * block deploy with a clear 422 instead of running once silently.
 */
@Component
public class StandardLoopCompiler {

    private static final String FLOWABLE_NS = "http://flowable.org/bpmn";

    public String compile(String xml) {
        if (xml == null || !xml.contains("standardLoopCharacteristics")) {
            return xml;
        }
        Document document;
        try {
            document = parse(xml);
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
        List<Element> loops = elements(document, "standardLoopCharacteristics");
        for (Element loop : loops) {
            compileOne(document, loop);
        }
        try {
            return serialize(document);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Standard loop compile failed: " + e.getMessage());
        }
    }

    private void compileOne(Document document, Element loop) {
        Element activity = (Element) loop.getParentNode();
        String activityId = activity.getAttribute("id");
        String condition = childText(loop, "loopCondition");
        String maximum = loop.getAttribute("loopMaximum");
        boolean testBefore = "true".equals(loop.getAttribute("testBefore"));
        if (activityId == null || activityId.isBlank()) {
            throw notCompilable(activityId, "activity has no id");
        }
        // MRR-358 / IDREF82: a loopMaximum outside the int
        // lexical space (1.5/abc/overflow) strips to absent
        // (plain integer MRR-355); this compiler runs before
        // the plain-attr strip, so it must read it as absent
        // itself instead of blocking a table-allow shape.
        // An integer maximum that is not positive still
        // blocks, matching the validator.
        Integer max = null;
        if (maximum != null && isIntLexical(maximum)) {
            max = Integer.parseInt(maximum.trim());
            if (max <= 0) {
                throw notCompilable(activityId,
                        "loopMaximum '" + maximum + "' is not a positive integer");
            }
        }
        if ((condition == null || condition.isBlank())
                && max == null) {
            throw notCompilable(activityId,
                    "neither loopCondition nor loopMaximum is set");
        }
        List<Element> outgoing = flows(document, activityId, null);
        if (outgoing.size() != 1) {
            throw notCompilable(activityId, "activity has " + outgoing.size()
                    + " outgoing flows; the loop compiler needs exactly one");
        }
        Element outgoingFlow = outgoing.get(0);
        if (!elements(outgoingFlow, "conditionExpression").isEmpty()) {
            throw notCompilable(activityId,
                    "outgoing flow is conditional; move the condition to a "
                            + "gateway after the loop activity");
        }
        loop.getParentNode().removeChild(loop);
        addCounterListener(document, activity);

        String ns = activity.getNamespaceURI();
        String prefix = activity.getPrefix() == null ? "" : activity.getPrefix() + ":";
        String gatewayId = activityId + "_loopGateway";
        Element gateway = document.createElementNS(ns, prefix + "exclusiveGateway");
        gateway.setAttribute("id", gatewayId);
        gateway.setAttribute("name", "Loop " + activityId);
        gateway.setAttribute("default", outgoingFlow.getAttribute("id"));
        activity.getParentNode().appendChild(gateway);

        String repeatCondition = repeatCondition(activityId, condition, max, testBefore);
        if (testBefore) {
            // Incoming flows land on the gateway; A runs only while the
            // condition holds, then returns to the gateway to re-check.
            for (Element incoming : flows(document, null, activityId)) {
                incoming.setAttribute("targetRef", gatewayId);
            }
            outgoingFlow.setAttribute("sourceRef", gatewayId);
            appendFlow(document, activity, activityId + "_loopBack",
                    activityId, gatewayId, null);
            appendFlow(document, activity, activityId + "_loopEnter",
                    gatewayId, activityId, repeatCondition);
        } else {
            outgoingFlow.setAttribute("sourceRef", gatewayId);
            appendFlow(document, activity, activityId + "_loopCheck",
                    activityId, gatewayId, null);
            appendFlow(document, activity, activityId + "_loopRepeat",
                    gatewayId, activityId, repeatCondition);
        }
    }

    /** {@code ${ (condition) && (count < max) }} with either part optional. */
    private String repeatCondition(String activityId, String condition,
                                   Integer max, boolean testBefore) {
        List<String> parts = new ArrayList<>();
        if (condition != null && !condition.isBlank()) {
            String inner = condition.trim();
            if (inner.startsWith("${") && inner.endsWith("}")) {
                inner = inner.substring(2, inner.length() - 1).trim();
            }
            parts.add("(" + inner + ")");
        }
        if (max != null) {
            String counter = StandardLoopCounter.counterVariable(activityId);
            parts.add(testBefore
                    ? "(" + counter + " == null || " + counter + " < " + max + ")"
                    : "(" + counter + " < " + max + ")");
        }
        return "${" + String.join(" && ", parts) + "}";
    }

    private void addCounterListener(Document document, Element activity) {
        Element root = document.getDocumentElement();
        if (!root.hasAttribute("xmlns:flowable")) {
            root.setAttribute("xmlns:flowable", FLOWABLE_NS);
        }
        Element extension = childElement(activity, "extensionElements");
        if (extension == null) {
            String prefix = activity.getPrefix() == null
                    ? "" : activity.getPrefix() + ":";
            extension = document.createElementNS(
                    activity.getNamespaceURI(), prefix + "extensionElements");
            activity.insertBefore(extension, activity.getFirstChild());
        }
        Element listener = document.createElementNS(
                FLOWABLE_NS, "flowable:executionListener");
        listener.setAttribute("event", "end");
        listener.setAttribute("delegateExpression",
                "${" + StandardLoopCounter.BEAN_NAME + "}");
        extension.appendChild(listener);
    }

    private void appendFlow(Document document, Element activity, String id,
                            String sourceRef, String targetRef, String condition) {
        String prefix = activity.getPrefix() == null ? "" : activity.getPrefix() + ":";
        Element flow = document.createElementNS(
                activity.getNamespaceURI(), prefix + "sequenceFlow");
        flow.setAttribute("id", id);
        flow.setAttribute("sourceRef", sourceRef);
        flow.setAttribute("targetRef", targetRef);
        if (condition != null) {
            Element conditionElement = document.createElementNS(
                    activity.getNamespaceURI(), prefix + "conditionExpression");
            conditionElement.setTextContent(condition);
            flow.appendChild(conditionElement);
        }
        activity.getParentNode().appendChild(flow);
    }

    private static boolean isIntLexical(String value) {
        if (value == null
                || !value.trim().matches("[+-]?[0-9]+")) {
            return false;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            return parsed >= Integer.MIN_VALUE
                    && parsed <= Integer.MAX_VALUE;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private EngineException notCompilable(String activityId, String reason) {
        return new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                "BPMN deploy blocked: standard loop on activity '"
                        + activityId + "' cannot be compiled for the OSS "
                        + "engine (" + ProblemIds.BPMN_LOOP_NOT_COMPILABLE
                        + "): " + reason);
    }

    private List<Element> flows(Document document, String sourceId, String targetId) {
        List<Element> result = new ArrayList<>();
        for (Element flow : elements(document, "sequenceFlow")) {
            if ((sourceId == null || sourceId.equals(flow.getAttribute("sourceRef")))
                    && (targetId == null
                            || targetId.equals(flow.getAttribute("targetRef")))) {
                result.add(flow);
            }
        }
        return result;
    }

    private List<Element> elements(org.w3c.dom.Node root, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = root instanceof Document document
                ? document.getElementsByTagNameNS("*", localName)
                : ((Element) root).getElementsByTagNameNS("*", localName);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }

    private Element childElement(Element parent, String localName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child
                    && localName.equals(child.getLocalName())) {
                return child;
            }
        }
        return null;
    }

    private String childText(Element parent, String localName) {
        // MRR-356 / IDREF80: loopCondition is mixed-content;
        // documentation/extensionElements metadata text is
        // not part of the condition (this compiler runs
        // before ModelTypeTaskCompiler strips doc/ext).
        // MRR-360 / IDREF84: duplicate loopCondition whose
        // first child is documentation-only — the validator
        // sees the expression child (anyMatch), so read the
        // first non-blank direct text, not the first child.
        String first = null;
        var children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child
                    && localName.equals(child.getLocalName())) {
                String text = XmlDom.directText(child);
                if (first == null) {
                    first = text;
                }
                if (!text.isBlank()) {
                    return text;
                }
            }
        }
        return first;
    }

    private Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));
    }

    private String serialize(Document document) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        StringWriter writer = new StringWriter();
        var transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.transform(new DOMSource(document), new StreamResult(writer));
        return writer.toString();
    }
}
