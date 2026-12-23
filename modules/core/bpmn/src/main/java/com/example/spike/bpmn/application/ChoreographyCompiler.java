package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlDom;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.ProblemIds;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Compiles BPMN choreography into an executable process before deploy:
 * the Flowable OSS engine has no choreography runtime, so the
 * {@code choreography} root element would be ignored. The stored XML
 * keeps the standard form; the deployed copy moves the choreography
 * flow elements into the executable process and rewrites:
 * <ul>
 *   <li><b>choreography task</b> → a send/receive pair: a send
 *       service task (original id; a BPMN sendTask cannot carry a
 *       delegate in Flowable, so {@link ChoreographyMessageSender}
 *       records the exchange as the send implementation) flowing
 *       into a message receive catch event
 *       ({@code <id>_receive}; a BPMN receiveTask has no message
 *       subscription in Flowable, a catch event does) with the same
 *       message. The token waits
 *       at the receive event until the receiving participant's delivery
 *       is correlated ({@code messageEventReceived(messageName,
 *       executionId)}) — the receiver is external to this process, so
 *       that wait is the honest semantics, not a pass-through. The
 *       message name comes from the editor graph
 *       ({@code props.messageName}), a modeled message flow, or the
 *       task name; the initiating participant from
 *       {@code props.participantName} or {@code participantRef}.</li>
 *   <li><b>sub-choreography</b> → a subprocess containing the compiled
 *       children;</li>
 *   <li><b>call choreography</b> → a call activity to a separate
 *       executable process compiled from the called choreography
 *       root element (start/end synthesised when it has none).</li>
 * </ul>
 * A pure choreography model (empty/absent process) gets synthesised
 * start/end events around its source/sink nodes. Choreography that
 * is disconnected from an existing process flow, a choreography task
 * without any participant or message, and a call choreography whose
 * called choreography is missing/empty block deploy with a clear 422.
 * <b>Conversation</b> nodes are handled by
 * {@link ConversationCompiler} before this compiler runs: they group
 * message exchanges and compile away over an executable model.
 */
@Component
public class ChoreographyCompiler {

    private static final String FLOWABLE_NS = "http://flowable.org/bpmn";
    private static final List<String> CHOREOGRAPHY = List.of(
            "choreographyTask", "subChoreography", "callChoreography");

    /** Editor graph props by node id (participant/message/called). */
    private record GraphProps(String participantName, String messageName,
                              String calledElement) {
    }

    public String compile(String xml, String key, JsonNode content) {
        if (xml == null) {
            return xml;
        }
        boolean hasChoreography = xml.contains("choreography")
                || xml.contains("Choreography");
        boolean hasCorrelationKey = xml.contains("correlationKey");
        if (!hasChoreography && !hasCorrelationKey) {
            return xml;
        }
        Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return xml;
        }
        // correlationKey is correlation metadata with no engine
        // runtime: inside a process/subProcess/callActivity the
        // engine XSD rejects it at deploy, so the deploy copy
        // drops it there exactly like in choreography containers
        // (W2-BPMN-REV-IDREF16; stored XML keeps it, and the
        // standard collaboration/choreography placement deploys
        // as-is).
        boolean stripped = stripMisplacedCorrelationKeys(document);
        List<Element> choreographies = XmlDom.elements(document, "choreography");
        boolean hasChoreographyElements = CHOREOGRAPHY.stream()
                .anyMatch(name -> !XmlDom.elements(document, name).isEmpty());
        if (choreographies.isEmpty() && !hasChoreographyElements) {
            if (!stripped) {
                return xml;
            }
            try {
                return XmlDom.serialize(document);
            } catch (Exception e) {
                return xml;
            }
        }
        Map<String, GraphProps> graph = graphProps(content);
        Set<String> calledIds = new HashSet<>();
        for (Element call : XmlDom.elements(document, "callChoreography")) {
            String called = calledChoreographyId(call, graph);
            if (called != null) {
                calledIds.add(called);
            }
        }
        Element process = executableProcess(document, key);
        boolean processHadFlow = XmlDom.children(process, null).stream()
                .anyMatch(child -> !"extensionElements".equals(child.getLocalName())
                        && !"documentation".equals(child.getLocalName())
                        && !"laneSet".equals(child.getLocalName()));
        List<Element> moved = new ArrayList<>();
        for (Element choreography : choreographies) {
            String choreographyId = choreography.getAttribute("id");
            if (calledIds.contains(choreographyId)) {
                compileCalledChoreography(document, choreography, graph);
            } else {
                moved.addAll(moveInto(document, choreography, process, graph));
            }
            XmlDom.removeDi(document, choreographyId);
            XmlDom.remove(choreography);
        }
        // Choreography elements modeled directly inside the process
        // (no choreography root) compile in place.
        for (String localName : CHOREOGRAPHY) {
            for (Element element : XmlDom.elements(document, localName)) {
                if (element.getParentNode() != null) {
                    convert(document, element, graph);
                    moved.add(element);
                }
            }
        }
        if (!moved.isEmpty()) {
            connect(document, process, moved, processHadFlow, key);
        }
        try {
            return XmlDom.serialize(document);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Choreography compile failed: " + e.getMessage());
        }
    }

    /** Drops correlationKey everywhere except its standard
     *  collaboration/choreography placement (whitelist,
     *  W2-BPMN-REV-IDREF21): the earlier container blacklist left
     *  userTask/gateway/laneSet/serviceTask/lane parents in the
     *  deploy copy, where the engine XSD rejected them with a
     *  generic 422 while validate stayed clean. Correlation
     *  metadata has no engine runtime, so the deploy copy drops
     *  it and the stored XML keeps it. Returns whether anything
     *  was dropped. */
    private boolean stripMisplacedCorrelationKeys(
            Document document) {
        boolean stripped = false;
        for (Element correlationKey
                : XmlDom.elements(document, "correlationKey")) {
            org.w3c.dom.Node parent = correlationKey.getParentNode();
            String parentName = parent == null ? null
                    : parent.getLocalName();
            if (parentName == null || !Set.of("collaboration",
                    "choreography").contains(parentName)) {
                XmlDom.remove(correlationKey);
                stripped = true;
            }
        }
        return stripped;
    }

    /** Moves a choreography root's flow elements into {@code process}. */
    private List<Element> moveInto(Document document, Element choreography,
                                   Element process,
                                   Map<String, GraphProps> graph) {
        List<Element> moved = new ArrayList<>();
        for (Element child : XmlDom.children(choreography, null)) {
            String localName = child.getLocalName();
            if ("participant".equals(localName)
                    || "messageFlow".equals(localName)
                    || "correlationKey".equals(localName)
                    || "artifact".equals(localName)
                    || "association".equals(localName)
                    || "textAnnotation".equals(localName)
                    || "group".equals(localName)) {
                // Correlation keys are non-executable metadata
                // of the choreography root: moving one into the
                // process/subprocess/call activity breaks the
                // element order and fails deploy (REV-IDREF11).
                // Artifacts are non-executable annotations: they
                // stay with the choreography root that is removed,
                // like participants and message flows, instead of
                // moving into the process as flow elements
                // (REV-IDREF8: an association in a choreography
                // blocked deploy as a disconnected element, and
                // before a moved task broke the process element
                // order).
                continue;
            }
            choreography.removeChild(child);
            insertBeforeTail(process, child);
            moved.add(child);
        }
        for (Element element : new ArrayList<>(moved)) {
            if (CHOREOGRAPHY.contains(element.getLocalName())) {
                convert(document, element, graph);
            }
        }
        return moved;
    }

    /** Compiles a called choreography root into its own process. */
    private void compileCalledChoreography(Document document,
                                           Element choreography,
                                           Map<String, GraphProps> graph) {
        String id = choreography.getAttribute("id");
        List<Element> flowChildren = XmlDom.children(choreography, null).stream()
                .filter(child -> !"participant".equals(child.getLocalName())
                        && !"messageFlow".equals(child.getLocalName())
                        && !"correlationKey".equals(child.getLocalName())
                        && !"association".equals(child.getLocalName())
                        && !"textAnnotation".equals(child.getLocalName())
                        && !"group".equals(child.getLocalName()))
                .toList();
        if (flowChildren.isEmpty()) {
            throw notCompilable(id, "called choreography '" + id
                    + "' has no flow elements in this model; model its "
                    + "tasks or remove the call choreography");
        }
        Element process = XmlDom.create(document, choreography, "process");
        process.setAttribute("id", id);
        String name = XmlDom.attr(choreography, "name");
        if (name != null) {
            process.setAttribute("name", name);
        }
        process.setAttribute("isExecutable", "true");
        document.getDocumentElement().appendChild(process);
        List<Element> moved = moveInto(document, choreography, process, graph);
        connect(document, process, moved, false, id);
    }

    /** Rewrites one choreography element in its current container. */
    private void convert(Document document, Element element,
                         Map<String, GraphProps> graph) {
        switch (element.getLocalName()) {
            case "choreographyTask" -> convertTask(document, element, graph);
            case "subChoreography" -> convertSub(document, element, graph);
            case "callChoreography" -> convertCall(document, element, graph);
            default -> {
                // Not a choreography element.
            }
        }
    }

    private void convertTask(Document document, Element task,
                             Map<String, GraphProps> graph) {
        String id = task.getAttribute("id");
        GraphProps props = graph.getOrDefault(id, new GraphProps(null, null, null));
        String participant = firstNonBlank(props.participantName(),
                participantName(document, task));
        String messageName = firstNonBlank(props.messageName(),
                messageFlowName(document, task), XmlDom.attr(task, "name"));
        if (participant == null) {
            throw notCompilable(id, "choreography task has no participant "
                    + "(set participantName / participantRef) to compile "
                    + "to a send/receive pair");
        }
        if (messageName == null) {
            throw notCompilable(id, "choreography task has no message "
                    + "(set messageName or name the task) to compile to "
                    + "a send/receive pair");
        }
        String receiver = receiverName(document, task, participant);
        Element container = (Element) task.getParentNode();
        Set<String> used = XmlDom.ids(document);
        String messageRef = ensureMessage(document, task, messageName, used);

        Element send = XmlDom.create(document, task, "serviceTask");
        send.setAttribute("id", id);
        send.setAttribute("name", firstNonBlank(XmlDom.attr(task, "name"),
                messageName));
        Element root = document.getDocumentElement();
        if (!root.hasAttribute("xmlns:flowable")) {
            root.setAttribute("xmlns:flowable", FLOWABLE_NS);
        }
        send.setAttributeNS(FLOWABLE_NS, "flowable:delegateExpression",
                "${" + ChoreographyMessageSender.BEAN_NAME + "}");
        Element extension = XmlDom.create(document, task, "extensionElements");
        addField(document, extension, "messageName", messageName);
        addField(document, extension, "participantName", participant);
        if (receiver != null) {
            addField(document, extension, "receiverName", receiver);
        }
        send.appendChild(extension);

        Element receive = XmlDom.create(document, task,
                "intermediateCatchEvent");
        String receiveId = XmlDom.uniqueId(used, id + "_receive");
        receive.setAttribute("id", receiveId);
        receive.setAttribute("name", firstNonBlank(XmlDom.attr(task, "name"),
                messageName) + " (receive)");
        Element messageDefinition = XmlDom.create(document, task,
                "messageEventDefinition");
        messageDefinition.setAttribute("id", receiveId + "_messageDef");
        messageDefinition.setAttribute("messageRef", messageRef);
        receive.appendChild(messageDefinition);

        container.insertBefore(send, task);
        container.insertBefore(receive, task);
        // Outgoing flows now leave from the receive event; incoming
        // flows keep targeting the send task (original id).
        for (Element flow : XmlDom.flows(document, id, null)) {
            flow.setAttribute("sourceRef", receiveId);
        }
        Element sendReceiveFlow = XmlDom.addFlow(document, container,
                task, XmlDom.uniqueId(used, id + "_sendReceiveFlow"),
                id, receiveId, null);
        container.removeChild(sendReceiveFlow);
        insertBeforeTail(container, sendReceiveFlow);
        XmlDom.remove(task);
    }

    private void convertSub(Document document, Element sub,
                            Map<String, GraphProps> graph) {
        String id = sub.getAttribute("id");
        GraphProps props = graph.getOrDefault(id, new GraphProps(null, null, null));
        if (firstNonBlank(props.participantName(),
                participantName(document, sub)) == null) {
            throw notCompilable(id, "sub-choreography has no participant "
                    + "(set participantName / participantRef)");
        }
        // Children compile first (nested choreography tasks/sub/calls),
        // then the container itself becomes a subprocess.
        for (Element child : XmlDom.children(sub, null)) {
            if (CHOREOGRAPHY.contains(child.getLocalName())) {
                convert(document, child, graph);
            }
        }
        String prefix = sub.getPrefix() == null ? "" : sub.getPrefix() + ":";
        Element subprocess = (Element) document.renameNode(sub,
                sub.getNamespaceURI(), prefix + "subProcess");
        subprocess.removeAttribute("initiatingParticipantRef");
        // participantRef children/attributes are not subprocess shape.
        for (Element child : XmlDom.children(subprocess, "participantRef")) {
            XmlDom.remove(child);
        }
        for (Element child : XmlDom.children(subprocess, "correlationKey")) {
            XmlDom.remove(child);
        }
        subprocess.removeAttribute("participantRef");
        // A subprocess needs inner start/end; choreography children
        // have neither, so synthesise around source/sink children.
        synthesizeStartEnd(document, subprocess, id);
    }

    /** Adds start/end events around source/sink flow nodes if absent. */
    private void synthesizeStartEnd(Document document, Element container,
                                    String key) {
        List<Element> nodes = XmlDom.children(container, null).stream()
                .filter(child -> !"sequenceFlow".equals(child.getLocalName())
                        && !"extensionElements".equals(child.getLocalName())
                        && !"documentation".equals(child.getLocalName())
                        && !"laneSet".equals(child.getLocalName())
                        && !"boundaryEvent".equals(child.getLocalName())
                        && !"association".equals(child.getLocalName())
                        && !"textAnnotation".equals(child.getLocalName())
                        && !"correlationKey".equals(child.getLocalName())
                        && !"group".equals(child.getLocalName()))
                .toList();
        if (nodes.isEmpty()) {
            throw notCompilable(key, "choreography container has no "
                    + "flow elements to execute");
        }
        Set<String> used = XmlDom.ids(document);
        Element template = nodes.get(0);
        if (nodes.stream().noneMatch(node ->
                "startEvent".equals(node.getLocalName()))) {
            List<Element> sources = nodes.stream()
                    .filter(node -> XmlDom.flows(document, null,
                            node.getAttribute("id")).stream()
                            .noneMatch(flow -> isInside(container,
                                    flow.getAttribute("sourceRef"))))
                    .toList();
            if (sources.isEmpty()) {
                throw notCompilable(key, "choreography flow has no "
                        + "source node to start from (cycle without a "
                        + "start event)");
            }
            Element start = XmlDom.create(document, template, "startEvent");
            String startId = XmlDom.uniqueId(used, key + "_choreographyStart");
            start.setAttribute("id", startId);
            start.setAttribute("name", "Start");
            insertBeforeTail(container, start);
            if (sources.size() == 1) {
                Element flow = XmlDom.addFlow(document, container,
                        template,
                        XmlDom.uniqueId(used, startId + "_flow"), startId,
                        sources.get(0).getAttribute("id"), null);
                container.removeChild(flow);
                insertBeforeTail(container, flow);
            } else {
                Element fork = XmlDom.create(document, template,
                        "parallelGateway");
                String forkId = XmlDom.uniqueId(used,
                        key + "_choreographyFork");
                fork.setAttribute("id", forkId);
                insertBeforeTail(container, fork);
                Element flow = XmlDom.addFlow(document, container,
                        template,
                        XmlDom.uniqueId(used, startId + "_flow"), startId,
                        forkId, null);
                container.removeChild(flow);
                insertBeforeTail(container, flow);
                for (Element source : sources) {
                    Element forkFlow = XmlDom.addFlow(document,
                            container, template,
                            XmlDom.uniqueId(used, forkId + "_to_"
                                    + source.getAttribute("id")),
                            forkId, source.getAttribute("id"), null);
                    container.removeChild(forkFlow);
                    insertBeforeTail(container, forkFlow);
                }
            }
        }
        if (nodes.stream().noneMatch(node ->
                "endEvent".equals(node.getLocalName()))) {
            List<Element> sinks = nodes.stream()
                    .filter(node -> !"startEvent".equals(node.getLocalName()))
                    .filter(node -> XmlDom.flows(document,
                            node.getAttribute("id"), null).stream()
                            .noneMatch(flow -> isInside(container,
                                    flow.getAttribute("targetRef"))))
                    .toList();
            if (sinks.isEmpty()) {
                throw notCompilable(key, "choreography flow has no sink "
                        + "node to end at (cycle without an end event)");
            }
            Element end = XmlDom.create(document, template, "endEvent");
            String endId = XmlDom.uniqueId(used, key + "_choreographyEnd");
            end.setAttribute("id", endId);
            end.setAttribute("name", "End");
            insertBeforeTail(container, end);
            for (Element sink : sinks) {
                XmlDom.addFlow(document, container, template,
                        XmlDom.uniqueId(used,
                                sink.getAttribute("id") + "_toEnd"),
                        sink.getAttribute("id"), endId, null);
            }
        }
    }

    private boolean isInside(Element container, String elementId) {
        return XmlDom.children(container, null).stream()
                .anyMatch(child -> elementId != null
                        && elementId.equals(child.getAttribute("id")));
    }

    private void convertCall(Document document, Element call,
                             Map<String, GraphProps> graph) {
        String id = call.getAttribute("id");
        String called = calledChoreographyId(call, graph);
        if (called == null) {
            throw notCompilable(id, "call choreography has no "
                    + "calledChoreographyRef / calledElement");
        }
        Element calledElement = XmlDom.findById(document, called);
        boolean calledIsProcess = calledElement != null
                && "process".equals(calledElement.getLocalName());
        boolean calledIsChoreography = calledElement != null
                && "choreography".equals(calledElement.getLocalName());
        if (!calledIsProcess && !calledIsChoreography) {
            throw notCompilable(id, "called choreography '" + called
                    + "' is not in this model; only a choreography "
                    + "defined in the same XML can compile to a call "
                    + "activity");
        }
        String prefix = call.getPrefix() == null ? "" : call.getPrefix() + ":";
        Element callActivity = (Element) document.renameNode(call,
                call.getNamespaceURI(), prefix + "callActivity");
        callActivity.setAttribute("calledElement", called);
        callActivity.removeAttribute("calledChoreographyRef");
        callActivity.removeAttribute("initiatingParticipantRef");
        callActivity.removeAttribute("participantRef");
        for (Element child : XmlDom.children(callActivity, "participantRef")) {
            XmlDom.remove(child);
        }
        for (Element child : XmlDom.children(callActivity, "participantAssociation")) {
            XmlDom.remove(child);
        }
        for (Element child : XmlDom.children(callActivity, "correlationKey")) {
            XmlDom.remove(child);
        }
    }

    /**
     * Ensures the compiled choreography is reachable: synthesises
     * start/end for a pure choreography process, or blocks when the
     * choreography component is disconnected from an existing process
     * flow (it would deploy but never run).
     */
    private void connect(Document document, Element process,
                         List<Element> moved, boolean processHadFlow,
                         String key) {
        // A moved sequence flow or artifact alone needs no
        // connection: the flow runs between its process ends.
        List<Element> movedNodes = moved.stream()
                .filter(element -> !"sequenceFlow".equals(
                        element.getLocalName())
                        && !"association".equals(element.getLocalName())
                        && !"textAnnotation".equals(
                                element.getLocalName())
                        && !"group".equals(element.getLocalName()))
                .toList();
        if (movedNodes.isEmpty()) {
            return;
        }
        moved = movedNodes;
        Set<String> movedIds = new HashSet<>();
        moved.forEach(element -> movedIds.add(element.getAttribute("id")));
        boolean hasStart = XmlDom.children(process, "startEvent").stream()
                .anyMatch(start -> XmlDom.flows(document,
                        start.getAttribute("id"), null).stream()
                        .anyMatch(flow -> movedIds.contains(
                                flow.getAttribute("targetRef"))));
        if (processHadFlow && !moved.isEmpty()) {
            boolean connected = XmlDom.flows(document, null, null).stream()
                    .anyMatch(flow -> movedIds.contains(flow.getAttribute("sourceRef"))
                            != movedIds.contains(flow.getAttribute("targetRef")));
            boolean movedHasStart = moved.stream().anyMatch(element ->
                    "startEvent".equals(element.getLocalName()));
            if (!connected && !movedHasStart && !hasStart) {
                throw notCompilable(key, "choreography elements "
                        + movedIds + " are not connected to the process "
                        + "flow; connect them with sequence flows or "
                        + "model the choreography on its own");
            }
            if (connected || hasStart) {
                return;
            }
        }
        synthesizeStartEnd(document, process, key);
    }

    /**
     * Inserts {@code element} before the container tail
     * (artifact/resourceRole/correlationSubscription/supports)
     * so the compiled process/subprocess keeps the BPMN element
     * order deploy accepts (REV-IDREF7/8).
     */
    private static void insertBeforeTail(Element container,
            Element element) {
        boolean process = "process".equals(container.getLocalName());
        for (Element child : XmlDom.children(container, null)) {
            String local = child.getLocalName();
            if ("association".equals(local)
                    || "textAnnotation".equals(local)
                    || "group".equals(local)
                    || "completionCondition".equals(local)
                    || (process && ("resourceRole".equals(local)
                            || "performer".equals(local)
                            || "humanPerformer".equals(local)
                            || "potentialOwner".equals(local)
                            || "correlationSubscription".equals(local)
                            || "supports".equals(local)))) {
                container.insertBefore(element, child);
                return;
            }
        }
        container.appendChild(element);
    }

    private Element executableProcess(Document document, String key) {
        for (Element process : XmlDom.elements(document, "process")) {
            if (!"false".equals(process.getAttribute("isExecutable"))) {
                return process;
            }
        }
        Element process = XmlDom.create(document,
                document.getDocumentElement(), "process");
        process.setAttribute("id", key);
        process.setAttribute("name", key);
        process.setAttribute("isExecutable", "true");
        document.getDocumentElement().appendChild(process);
        return process;
    }

    private String calledChoreographyId(Element call,
                                        Map<String, GraphProps> graph) {
        String called = XmlDom.attr(call, "calledChoreographyRef");
        if (called == null) {
            GraphProps props = graph.get(call.getAttribute("id"));
            called = props == null ? null : props.calledElement();
            if (called != null) {
                called = called.replaceAll("[^A-Za-z0-9_]", "_");
            }
        }
        return called;
    }

    /** Initiating participant name from participantRef attributes/children. */
    private String participantName(Document document, Element element) {
        String ref = firstNonBlank(
                XmlDom.attr(element, "initiatingParticipantRef"),
                XmlDom.attr(element, "participantRef"));
        if (ref == null) {
            List<Element> refs = XmlDom.children(element, "participantRef");
            if (!refs.isEmpty()) {
                ref = refs.get(0).getTextContent().trim();
            }
        }
        if (ref == null || ref.isBlank()) {
            return null;
        }
        Element participant = XmlDom.findById(document, ref.split("\\s+")[0]);
        return participant == null ? ref
                : firstNonBlank(XmlDom.attr(participant, "name"), ref);
    }

    /** The other choreography participant, when exactly one exists. */
    private String receiverName(Document document, Element task,
                                String participant) {
        // The task may already have been moved out of its choreography
        // root into the process; choreography participants still exist
        // in the document at compile time.
        List<String> others = XmlDom.elements(document, "participant").stream()
                .filter(p -> p.getParentNode() instanceof Element parent
                        && "choreography".equals(parent.getLocalName()))
                .map(p -> firstNonBlank(XmlDom.attr(p, "name"),
                        p.getAttribute("id")))
                .filter(name -> name != null && !name.equals(participant))
                .toList();
        return others.size() == 1 ? others.get(0) : null;
    }

    /** Message name from a modeled messageFlowRef/message flow. */
    private String messageFlowName(Document document, Element task) {
        List<String> flowRefs = new ArrayList<>();
        String attr = XmlDom.attr(task, "messageFlowRef");
        if (attr != null) {
            flowRefs.addAll(List.of(attr.split("\\s+")));
        }
        XmlDom.children(task, "messageFlowRef").forEach(ref ->
                flowRefs.add(ref.getTextContent().trim()));
        for (String flowRef : flowRefs) {
            Element flow = XmlDom.findById(document, flowRef);
            if (flow == null) {
                continue;
            }
            String messageRef = XmlDom.attr(flow, "messageRef");
            Element message = messageRef == null ? null
                    : XmlDom.findById(document, messageRef);
            String name = message == null ? XmlDom.attr(flow, "name")
                    : XmlDom.attr(message, "name");
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    private String ensureMessage(Document document, Element template,
                                 String messageName, Set<String> used) {
        for (Element message : XmlDom.elements(document, "message")) {
            if (messageName.equals(XmlDom.attr(message, "name"))) {
                return message.getAttribute("id");
            }
        }
        Element message = XmlDom.create(document, template, "message");
        String id = XmlDom.uniqueId(used,
                "Message_" + XmlDom.sanitize(messageName));
        message.setAttribute("id", id);
        message.setAttribute("name", messageName);
        document.getDocumentElement().appendChild(message);
        return id;
    }

    private void addField(Document document, Element extension, String name,
                          String value) {
        Element field = document.createElementNS(FLOWABLE_NS, "flowable:field");
        field.setAttribute("name", name);
        field.setAttribute("stringValue", value);
        extension.appendChild(field);
    }

    private Map<String, GraphProps> graphProps(JsonNode content) {
        Map<String, GraphProps> graph = new HashMap<>();
        JsonNode nodes = JsonNodes.array(content, "nodes");
        if (nodes != null) {
            for (JsonNode node : nodes) {
                String id = JsonNodes.text(node, "id");
                if (id != null) {
                    graph.put(id, new GraphProps(
                            propsText(node, "participantName"),
                            propsText(node, "messageName"),
                            propsText(node, "calledElement")));
                }
            }
        }
        return graph;
    }

    private String propsText(JsonNode node, String field) {
        String value = JsonNodes.text(node, field);
        if (value == null && node.hasNonNull("props")) {
            value = JsonNodes.text(node.get("props"), field);
        }
        return value == null || value.isBlank() ? null : value;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private EngineException notCompilable(String id, String reason) {
        return new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                "BPMN deploy blocked: choreography '" + id
                        + "' cannot be compiled for the OSS engine ("
                        + ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE
                        + "): " + reason);
    }
}
