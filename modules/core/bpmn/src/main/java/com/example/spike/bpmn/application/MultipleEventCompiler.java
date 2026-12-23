package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlDom;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Compiles BPMN multiple events away before deploy. The Flowable OSS
 * parser keeps only one event definition per event, so a modeled
 * multiple start/catch/boundary would silently lose triggers. The
 * stored XML keeps the standard form; the deployed copy rewrites:
 * <ul>
 *   <li><b>multiple start</b> (OR): one start event per definition,
 *       each with the original outgoing flows — any trigger starts the
 *       process (in an event subprocess each start triggers its own
 *       subprocess instance, which is also the engine's native shape);</li>
 *   <li><b>multiple catch</b> (OR): an event-based gateway fanning out
 *       to one intermediate catch event per definition, each flowing
 *       to the original targets — the first trigger wins and the
 *       engine withdraws the other subscriptions;</li>
 *   <li><b>parallel multiple catch</b> (AND): a parallel fork to one
 *       catch event per definition and a parallel join — the token
 *       proceeds only after every trigger occurred (a trigger that
 *       never occurs waits forever, which is the modeled semantics);</li>
 *   <li><b>multiple boundary</b> (OR): one boundary event per
 *       definition on the same host with the same
 *       interrupting flag and outgoing flows. Interrupting: the first
 *       trigger interrupts the host and removes the others.
 *       Non-interrupting: each definition can fire on its own.</li>
 * </ul>
 * Shapes that cannot be compiled safely block deploy with a clear 422
 * instead of dropping triggers: error/escalation definitions on a
 * process start or intermediate catch (only valid on boundary/end or
 * event-subprocess starts), cancel mixed into a multiple boundary,
 * a parallel-multiple boundary that is interrupting (waiting for all
 * triggers while the host is interrupted by the first one has no
 * safe rewrite; a non-interrupting parallel boundary compiles to
 * split boundaries feeding a parallel join), link/terminate/compensate
 * definitions where the engine has no catch semantics, and events
 * without the incoming/outgoing flows the rewrite needs. A multiple
 * throw/end event (all definitions thrown) is likewise blocked: it
 * is not part of the modeled palette and has no safe single-token
 * rewrite here.
 */
@Component
public class MultipleEventCompiler {

    private static final Set<String> START_KINDS = Set.of(
            "messageEventDefinition", "timerEventDefinition",
            "signalEventDefinition", "conditionalEventDefinition");
    private static final Set<String> EVENT_SUBPROCESS_START_KINDS = Set.of(
            "messageEventDefinition", "timerEventDefinition",
            "signalEventDefinition", "conditionalEventDefinition",
            "errorEventDefinition", "escalationEventDefinition",
            "compensateEventDefinition");
    private static final Set<String> CATCH_KINDS = START_KINDS;
    private static final Set<String> BOUNDARY_KINDS = Set.of(
            "messageEventDefinition", "timerEventDefinition",
            "signalEventDefinition", "conditionalEventDefinition",
            "errorEventDefinition", "escalationEventDefinition",
            "compensateEventDefinition");

    public String compile(String xml) {
        if (xml == null || !xml.contains("EventDefinition")) {
            return xml;
        }
        Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
        boolean changed = false;
        // Snapshot first: compiling one event adds single-definition
        // events that must not be revisited.
        for (Element event : events(document)) {
            changed |= compileEvent(document, event);
        }
        if (!changed) {
            return xml;
        }
        try {
            return XmlDom.serialize(document);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Multiple event compile failed: " + e.getMessage());
        }
    }

    private List<Element> events(Document document) {
        List<Element> events = new ArrayList<>();
        for (String localName : List.of("startEvent", "intermediateCatchEvent",
                "boundaryEvent", "intermediateThrowEvent", "endEvent")) {
            events.addAll(XmlDom.elements(document, localName));
        }
        return events;
    }

    private boolean compileEvent(Document document, Element event) {
        if (event.getParentNode() == null) {
            return false;
        }
        List<Element> definitions = definitions(event);
        boolean parallel = "true".equals(event.getAttribute("parallelMultiple"));
        if (definitions.size() <= 1 && !parallel) {
            return false;
        }
        String kind = event.getLocalName();
        String id = XmlDom.attr(event, "id");
        if (id == null) {
            throw notCompilable(kind, "?", "event has no id");
        }
        if ("intermediateThrowEvent".equals(kind) || "endEvent".equals(kind)) {
            throw notCompilable(kind, id, "multiple " + kind + " (all "
                    + definitions.size() + " definitions thrown at once) "
                    + "has no safe compile; model separate throw/end events");
        }
        if (definitions.isEmpty()) {
            throw notCompilable(kind, id,
                    "parallelMultiple is set but there is no event definition");
        }
        return switch (kind) {
            case "startEvent" -> compileStart(document, event, definitions, parallel);
            case "intermediateCatchEvent" ->
                    compileCatch(document, event, definitions, parallel);
            case "boundaryEvent" ->
                    compileBoundary(document, event, definitions, parallel);
            default -> false;
        };
    }

    private boolean compileStart(Document document, Element event,
                                 List<Element> definitions, boolean parallel) {
        String id = event.getAttribute("id");
        if (parallel) {
            throw notCompilable("startEvent", id, "parallel multiple start "
                    + "(wait for all triggers before starting) cannot be "
                    + "compiled; use a multiple start (OR) plus a parallel "
                    + "multiple catch after it");
        }
        boolean eventSubprocess = event.getParentNode() instanceof Element parent
                && "subProcess".equals(parent.getLocalName())
                && "true".equals(parent.getAttribute("triggeredByEvent"));
        requireKinds(event, definitions,
                eventSubprocess ? EVENT_SUBPROCESS_START_KINDS : START_KINDS,
                eventSubprocess ? "event-subprocess start" : "process start");
        List<Element> outgoing = XmlDom.flows(document, id, null);
        if (outgoing.isEmpty()) {
            throw notCompilable("startEvent", id, "start event has no outgoing flow");
        }
        if (!XmlDom.flows(document, null, id).isEmpty()) {
            throw notCompilable("startEvent", id, "start event has an incoming flow");
        }
        splitEvent(document, event, definitions, outgoing, false);
        return true;
    }

    private boolean compileCatch(Document document, Element event,
                                 List<Element> definitions, boolean parallel) {
        String id = event.getAttribute("id");
        requireKinds(event, definitions, CATCH_KINDS, "intermediate catch");
        List<Element> incoming = XmlDom.flows(document, null, id);
        List<Element> outgoing = XmlDom.flows(document, id, null);
        if (incoming.isEmpty() || outgoing.isEmpty()) {
            throw notCompilable("intermediateCatchEvent", id,
                    "catch event needs incoming and outgoing flows to compile "
                            + "(incoming=" + incoming.size()
                            + ", outgoing=" + outgoing.size() + ")");
        }
        Element container = (Element) event.getParentNode();
        Set<String> used = XmlDom.ids(document);
        if (!parallel && definitions.size() == 1) {
            event.removeAttribute("parallelMultiple");
            return true;
        }
        if (parallel) {
            // Fork -> one catch per definition -> join -> targets.
            Element fork = gateway(document, event, "parallelGateway",
                    XmlDom.uniqueId(used, id + "_parallelFork"));
            Element join = gateway(document, event, "parallelGateway",
                    XmlDom.uniqueId(used, id + "_parallelJoin"));
            container.appendChild(fork);
            container.appendChild(join);
            incoming.forEach(flow -> flow.setAttribute("targetRef",
                    fork.getAttribute("id")));
            for (int i = 0; i < definitions.size(); i++) {
                Element catchEvent = splitCopy(document, event, definitions.get(i),
                        XmlDom.uniqueId(used, id + "_catch" + i));
                container.appendChild(catchEvent);
                XmlDom.addFlow(document, container, event,
                        XmlDom.uniqueId(used, id + "_forkFlow" + i),
                        fork.getAttribute("id"), catchEvent.getAttribute("id"), null);
                XmlDom.addFlow(document, container, event,
                        XmlDom.uniqueId(used, id + "_joinFlow" + i),
                        catchEvent.getAttribute("id"), join.getAttribute("id"), null);
            }
            outgoing.forEach(flow -> flow.setAttribute("sourceRef",
                    join.getAttribute("id")));
        } else {
            // Event-based gateway -> one catch per definition -> targets.
            Element gateway = gateway(document, event, "eventBasedGateway",
                    XmlDom.uniqueId(used, id + "_eventGateway"));
            container.appendChild(gateway);
            incoming.forEach(flow -> flow.setAttribute("targetRef",
                    gateway.getAttribute("id")));
            for (int i = 0; i < definitions.size(); i++) {
                Element catchEvent = splitCopy(document, event, definitions.get(i),
                        XmlDom.uniqueId(used, id + "_catch" + i));
                container.appendChild(catchEvent);
                XmlDom.addFlow(document, container, event,
                        XmlDom.uniqueId(used, id + "_gatewayFlow" + i),
                        gateway.getAttribute("id"), catchEvent.getAttribute("id"), null);
                for (Element out : outgoing) {
                    XmlDom.cloneFlow(document, out,
                            XmlDom.uniqueId(used, out.getAttribute("id") + "_from" + i),
                            catchEvent.getAttribute("id"),
                            out.getAttribute("targetRef"));
                }
            }
            outgoing.forEach(XmlDom::remove);
        }
        XmlDom.removeDi(document, id);
        XmlDom.remove(event);
        return true;
    }

    private boolean compileBoundary(Document document, Element event,
                                    List<Element> definitions, boolean parallel) {
        String id = event.getAttribute("id");
        requireKinds(event, definitions, BOUNDARY_KINDS, "boundary event");
        String host = XmlDom.attr(event, "attachedToRef");
        if (host == null) {
            throw notCompilable("boundaryEvent", id,
                    "boundary event has no attachedToRef host");
        }
        List<Element> outgoing = XmlDom.flows(document, id, null);
        if (outgoing.isEmpty()) {
            throw notCompilable("boundaryEvent", id,
                    "boundary event has no outgoing flow");
        }
        boolean interrupting = !"false".equals(event.getAttribute("cancelActivity"));
        if (parallel && interrupting) {
            throw notCompilable("boundaryEvent", id, "parallel multiple "
                    + "boundary (wait for all triggers) cannot interrupt "
                    + "the host on the first trigger; make it "
                    + "non-interrupting (cancelActivity=false) to compile "
                    + "to split boundaries plus a parallel join, or model "
                    + "separate boundary events");
        }
        if (!parallel) {
            splitEvent(document, event, definitions, outgoing, true);
            return true;
        }
        // Non-interrupting parallel boundary: split boundaries feed a
        // parallel join; the host keeps running (documented limit: the
        // join token proceeds only once every trigger fired at least
        // once, and a trigger firing again starts a new join round).
        Element container = (Element) event.getParentNode();
        Set<String> used = XmlDom.ids(document);
        Element join = gateway(document, event, "parallelGateway",
                XmlDom.uniqueId(used, id + "_parallelJoin"));
        container.appendChild(join);
        for (int i = 0; i < definitions.size(); i++) {
            Element boundary = splitCopy(document, event, definitions.get(i),
                    XmlDom.uniqueId(used, id + "_boundary" + i));
            boundary.removeAttribute("parallelMultiple");
            container.appendChild(boundary);
            XmlDom.addFlow(document, container, event,
                    XmlDom.uniqueId(used, id + "_joinFlow" + i),
                    boundary.getAttribute("id"), join.getAttribute("id"), null);
        }
        outgoing.forEach(flow -> flow.setAttribute("sourceRef",
                join.getAttribute("id")));
        XmlDom.removeDi(document, id);
        XmlDom.remove(event);
        return true;
    }

    /**
     * Splits a start/boundary event into one copy per definition. The
     * first copy keeps the original id (DI and references stay valid);
     * outgoing flows are duplicated per copy.
     */
    private void splitEvent(Document document, Element event,
                            List<Element> definitions, List<Element> outgoing,
                            boolean boundary) {
        Element container = (Element) event.getParentNode();
        String id = event.getAttribute("id");
        Set<String> used = XmlDom.ids(document);
        for (int i = 0; i < definitions.size(); i++) {
            String copyId = i == 0 ? id
                    : XmlDom.uniqueId(used, id + (boundary ? "_boundary" : "_start") + i);
            Element copy = splitCopy(document, event, definitions.get(i), copyId);
            container.appendChild(copy);
            if (i > 0) {
                for (Element out : outgoing) {
                    XmlDom.cloneFlow(document, out,
                            XmlDom.uniqueId(used, out.getAttribute("id") + "_from" + i),
                            copyId, out.getAttribute("targetRef"));
                }
            }
        }
        XmlDom.remove(event);
    }

    /** A copy of {@code event} carrying only {@code definition}. */
    private Element splitCopy(Document document, Element event,
                              Element definition, String copyId) {
        Element copy = (Element) document.importNode(event, true);
        copy.setAttribute("id", copyId);
        copy.removeAttribute("parallelMultiple");
        for (Element child : XmlDom.children(copy, null)) {
            if (child.getLocalName() != null
                    && child.getLocalName().endsWith("EventDefinition")) {
                XmlDom.remove(child);
            }
        }
        Element definitionCopy = (Element) document.importNode(definition, true);
        String definitionId = XmlDom.attr(definitionCopy, "id");
        if (definitionId != null) {
            definitionCopy.setAttribute("id",
                    copyId + "_" + XmlDom.sanitize(definitionId));
        }
        copy.appendChild(definitionCopy);
        return copy;
    }

    private Element gateway(Document document, Element template, String localName,
                            String id) {
        Element gateway = XmlDom.create(document, template, localName);
        gateway.setAttribute("id", id);
        String name = XmlDom.attr(template, "name");
        if (name != null) {
            gateway.setAttribute("name", name);
        }
        return gateway;
    }

    private List<Element> definitions(Element event) {
        List<Element> definitions = new ArrayList<>();
        for (Element child : XmlDom.children(event, null)) {
            if (child.getLocalName() != null
                    && child.getLocalName().endsWith("EventDefinition")) {
                definitions.add(child);
            }
        }
        return definitions;
    }

    private void requireKinds(Element event, List<Element> definitions,
                              Set<String> allowed, String context) {
        for (Element definition : definitions) {
            if (!allowed.contains(definition.getLocalName())) {
                throw notCompilable(event.getLocalName(),
                        event.getAttribute("id"), definition.getLocalName()
                                + " is not valid on a " + context
                                + " event and cannot be compiled; allowed: "
                                + allowed);
            }
        }
    }

    private EngineException notCompilable(String kind, String id, String reason) {
        return new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                "BPMN deploy blocked: multiple " + kind + " '" + id
                        + "' cannot be compiled for the OSS engine ("
                        + ProblemIds.BPMN_MULTIPLE_EVENT_NOT_COMPILABLE
                        + "): " + reason);
    }
}
