package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlDom;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Compiles BPMN complex gateways away before deploy: the Flowable OSS
 * converter has no complex gateway, so the element would fail deploy
 * (or be dropped). The stored XML keeps the standard form; the
 * deployed copy rewrites by shape:
 * <ul>
 *   <li><b>join</b> (many in, one out) with an activation condition:
 *       incoming flows land on an exclusive merge whose start listener
 *       counts arrivals ({@link ComplexGatewayCounter}), then an
 *       exclusive gateway evaluates the activation condition per
 *       arrival — the token proceeds when it holds and ends at a sink
 *       end event otherwise. Token-count identifiers
 *       ({@code nrOfIncomingTokens}, {@code nrOfTokens},
 *       {@code tokenCount}, {@code tokens}, {@code arrivals}, ...) and
 *       simple forms ({@code 2}, {@code >= 2}, {@code atLeast(2)})
 *       compile to the counter variable; a plain variable condition
 *       ({@code ${approved}}) is used as-is, evaluated on each
 *       arrival;</li>
 *   <li><b>join without activation condition</b>: an inclusive
 *       gateway (wait for every token that can still arrive);</li>
 *   <li><b>split</b> (one in, many out): an inclusive gateway over the
 *       modeled outgoing conditions/default; a modeled activation
 *       condition becomes an exclusive gate in front of it (token ends
 *       at the sink when the condition is false);</li>
 *   <li><b>join + split</b>: merge + activation gate + inclusive
 *       split, composed as above.</li>
 * </ul>
 * Activation conditions outside that grammar — unknown token-count
 * functions, assignments, unbalanced expressions — block deploy with
 * a clear 422 instead of guessing. The arrival counter is cumulative
 * per process instance (see {@link ComplexGatewayCounter}).
 */
@Component
public class ComplexGatewayCompiler {

    private static final String FLOWABLE_NS = "http://flowable.org/bpmn";
    private static final Pattern TOKEN_COUNT = Pattern.compile(
            "(?<![\\w.])(nrOfIncomingTokens|nrOfTokens|numberOfTokens"
                    + "|incomingTokens|tokenCount|tokens|arrivals)(?![\\w])");
    private static final Pattern SIMPLE_COUNT = Pattern.compile(
            "^(>=|>|==|=)?\\s*(\\d+)$");
    private static final Pattern AT_LEAST = Pattern.compile(
            "^(?:atLeast|minTokens|atleast)\\s*\\(\\s*(\\d+)\\s*\\)$");

    public String compile(String xml) {
        if (xml == null || !xml.contains("complexGateway")) {
            return xml;
        }
        Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return xml;
        }
        for (Element gateway : XmlDom.elements(document, "complexGateway")) {
            compileOne(document, gateway);
        }
        try {
            return XmlDom.serialize(document);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Complex gateway compile failed: " + e.getMessage());
        }
    }

    private void compileOne(Document document, Element gateway) {
        String id = XmlDom.attr(gateway, "id");
        if (id == null) {
            throw notCompilable("?", "complex gateway has no id");
        }
        List<Element> incoming = XmlDom.flows(document, null, id);
        List<Element> outgoing = XmlDom.flows(document, id, null);
        if (incoming.isEmpty() || outgoing.isEmpty()) {
            throw notCompilable(id, "complex gateway needs incoming and "
                    + "outgoing flows (incoming=" + incoming.size()
                    + ", outgoing=" + outgoing.size() + ")");
        }
        String activation = activationExpression(
                XmlDom.childText(gateway, "activationCondition"), id);
        Element container = (Element) gateway.getParentNode();
        Set<String> used = XmlDom.ids(document);
        boolean join = incoming.size() > 1;
        boolean split = outgoing.size() > 1;
        // The modeled activation condition is consumed by the rewrite.
        Element activationElement = XmlDom.child(gateway, "activationCondition");
        XmlDom.remove(activationElement);

        if (activation == null) {
            // No activation condition: inclusive join/split semantics.
            rename(document, gateway, "inclusiveGateway");
            return;
        }
        if (!join) {
            // Split with activation gate: exclusive gate -> inclusive split.
            Element gate = gatewayElement(document, gateway, "exclusiveGateway",
                    XmlDom.uniqueId(used, id + "_complexGate"));
            container.appendChild(gate);
            incoming.forEach(flow -> flow.setAttribute("targetRef",
                    gate.getAttribute("id")));
            Element sink = sink(document, gateway, used, id);
            container.appendChild(sink);
            Element proceed = XmlDom.addFlow(document, container, gateway,
                    XmlDom.uniqueId(used, id + "_complexProceed"),
                    gate.getAttribute("id"), id, activation);
            Element sinkFlow = XmlDom.addFlow(document, container, gateway,
                    XmlDom.uniqueId(used, id + "_complexSinkFlow"),
                    gate.getAttribute("id"), sink.getAttribute("id"), null);
            gate.setAttribute("default", sinkFlow.getAttribute("id"));
            rename(document, gateway, "inclusiveGateway");
            return;
        }
        // Join (with or without split) + activation condition.
        Element merge = gatewayElement(document, gateway, "exclusiveGateway",
                XmlDom.uniqueId(used, id + ComplexGatewayCounter.MERGE_SUFFIX));
        addCounterListener(document, merge);
        container.appendChild(merge);
        incoming.forEach(flow -> flow.setAttribute("targetRef",
                merge.getAttribute("id")));
        Element sink = sink(document, gateway, used, id);
        container.appendChild(sink);
        if (!split) {
            // The gateway itself becomes the activation exclusive
            // gateway: original outgoing flow carries the condition,
            // default flow ends the token at the sink.
            rename(document, gateway, "exclusiveGateway");
            XmlDom.addFlow(document, container, gateway,
                    XmlDom.uniqueId(used, id + "_complexMergeFlow"),
                    merge.getAttribute("id"), id, null);
            Element out = outgoing.get(0);
            String existing = XmlDom.childText(out, "conditionExpression");
            String combined = existing == null || existing.isBlank()
                    ? activation
                    : "${(" + unwrap(activation) + ") && ("
                            + unwrap(existing) + ")}";
            setFlowCondition(document, gateway, out, combined);
            Element sinkFlow = XmlDom.addFlow(document, container, gateway,
                    XmlDom.uniqueId(used, id + "_complexSinkFlow"),
                    id, sink.getAttribute("id"), null);
            gateway.setAttribute("default", sinkFlow.getAttribute("id"));
        } else {
            Element gate = gatewayElement(document, gateway, "exclusiveGateway",
                    XmlDom.uniqueId(used, id + "_complexGate"));
            container.appendChild(gate);
            XmlDom.addFlow(document, container, gateway,
                    XmlDom.uniqueId(used, id + "_complexMergeFlow"),
                    merge.getAttribute("id"), gate.getAttribute("id"), null);
            XmlDom.addFlow(document, container, gateway,
                    XmlDom.uniqueId(used, id + "_complexProceed"),
                    gate.getAttribute("id"), id, activation);
            Element sinkFlow = XmlDom.addFlow(document, container, gateway,
                    XmlDom.uniqueId(used, id + "_complexSinkFlow"),
                    gate.getAttribute("id"), sink.getAttribute("id"), null);
            gate.setAttribute("default", sinkFlow.getAttribute("id"));
            rename(document, gateway, "inclusiveGateway");
        }
    }

    /**
     * Normalises a modeled activation condition to a gateway
     * {@code ${...}} condition, or null when absent. Shared with the
     * validator so validate and deploy agree on the grammar.
     *
     * @throws EngineException 422 when the condition is outside the
     *         supported simple grammar
     */
    static String activationExpression(String raw, String gatewayId) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String body = unwrap(raw.trim());
        String counter = ComplexGatewayCounter.counterVariable(gatewayId);
        Matcher simple = SIMPLE_COUNT.matcher(body);
        if (simple.matches()) {
            String operator = simple.group(1) == null
                    || "=".equals(simple.group(1)) ? ">=" : simple.group(1);
            return "${" + counter + " " + operator + " " + simple.group(2) + "}";
        }
        Matcher atLeast = AT_LEAST.matcher(body);
        if (atLeast.matches()) {
            return "${" + counter + " >= " + atLeast.group(1) + "}";
        }
        if (body.contains(";") || body.contains("nrOf")
                && !TOKEN_COUNT.matcher(body).find()) {
            throw notCompilableStatic(gatewayId, "activation condition '"
                    + raw.trim() + "' is outside the supported grammar "
                    + "(token count like ${nrOfIncomingTokens >= 2}, "
                    + "atLeast(2), or a plain ${...} variable condition)");
        }
        // Reject assignment (single = that is not ==/>=/<=/!=).
        if (Pattern.compile("(?<![=!<>])=(?!=)").matcher(body).find()) {
            throw notCompilableStatic(gatewayId, "activation condition '"
                    + raw.trim() + "' contains an assignment");
        }
        if (!balanced(body)) {
            throw notCompilableStatic(gatewayId, "activation condition '"
                    + raw.trim() + "' has unbalanced parentheses/quotes");
        }
        String replaced = TOKEN_COUNT.matcher(body).replaceAll(counter);
        if (replaced.contains("nrOf")) {
            throw notCompilableStatic(gatewayId, "activation condition '"
                    + raw.trim() + "' uses an unknown token-count "
                    + "identifier; use nrOfIncomingTokens");
        }
        return "${" + replaced + "}";
    }

    private static boolean balanced(String body) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                return false;
            }
        }
        return depth == 0 && quote == 0;
    }

    private static String unwrap(String expression) {
        String body = expression.trim();
        if ((body.startsWith("${") || body.startsWith("#{"))
                && body.endsWith("}") && body.length() > 3) {
            return body.substring(2, body.length() - 1).trim();
        }
        return body;
    }

    private Element rename(Document document, Element gateway, String localName) {
        String prefix = gateway.getPrefix() == null
                ? "" : gateway.getPrefix() + ":";
        return (Element) document.renameNode(gateway,
                gateway.getNamespaceURI(), prefix + localName);
    }

    private Element gatewayElement(Document document, Element template,
                                   String localName, String id) {
        Element gateway = XmlDom.create(document, template, localName);
        gateway.setAttribute("id", id);
        String name = XmlDom.attr(template, "name");
        if (name != null) {
            gateway.setAttribute("name", name);
        }
        return gateway;
    }

    private Element sink(Document document, Element template,
                         Set<String> used, String gatewayId) {
        Element sink = XmlDom.create(document, template, "endEvent");
        sink.setAttribute("id", XmlDom.uniqueId(used, gatewayId + "_complexSink"));
        sink.setAttribute("name", "Not activated");
        return sink;
    }

    private void setFlowCondition(Document document, Element template,
                                  Element flow, String condition) {
        Element existing = XmlDom.child(flow, "conditionExpression");
        if (existing == null) {
            existing = XmlDom.create(document, template, "conditionExpression");
            flow.appendChild(existing);
        }
        existing.setTextContent(condition);
    }

    private void addCounterListener(Document document, Element merge) {
        Element root = document.getDocumentElement();
        if (!root.hasAttribute("xmlns:flowable")) {
            root.setAttribute("xmlns:flowable", FLOWABLE_NS);
        }
        Element extension = XmlDom.child(merge, "extensionElements");
        if (extension == null) {
            extension = XmlDom.create(document, merge, "extensionElements");
            merge.appendChild(extension);
        }
        Element listener = document.createElementNS(FLOWABLE_NS,
                "flowable:executionListener");
        listener.setAttribute("event", "start");
        listener.setAttribute("delegateExpression",
                "${" + ComplexGatewayCounter.BEAN_NAME + "}");
        extension.appendChild(listener);
    }

    private EngineException notCompilable(String id, String reason) {
        return notCompilableStatic(id, reason);
    }

    private static EngineException notCompilableStatic(String id, String reason) {
        return new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                "BPMN deploy blocked: complex gateway '" + id
                        + "' cannot be compiled for the OSS engine ("
                        + ProblemIds.BPMN_COMPLEX_GATEWAY_NOT_COMPILABLE
                        + "): " + reason);
    }
}
