package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlDom;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
 * Compiles BPMN conversation nodes for deploy.
 *
 * <p>Per BPMN 2.0.2 clause 9.4 a conversation node (conversation /
 * sub-conversation / call conversation) is a <em>logical grouping of
 * logically related message exchanges</em>: it references the grouped
 * message flows ({@code messageFlowRef}), the participants taking part
 * ({@code participantRef} / conversation links) and optionally a
 * correlation key. It has no token, no ordering, no start/end and no
 * execution semantics of its own — inventing a send/receive pair for
 * it (as choreography tasks legitimately compile to, because they
 * name an initiating participant and a message) would fabricate an
 * order and a message the model never stated.
 *
 * <p>The compilable subset is therefore the conversation as an
 * <em>overlay on an executable model</em>: the grouped message
 * exchanges already exist as message flows / message events in an
 * executable process (or a choreography that compiles into one), and
 * those execute for real on the OSS engine. The deployed copy strips
 * the conversation nodes and links (the stored XML keeps the
 * standard form) and records the grouping as
 * {@code sr:conversation} extension metadata on the executable
 * process, so the grouping stays queryable in the deployed
 * definition instead of being silently dropped. A sub-conversation
 * compiles when its children do; a call conversation compiles when
 * the called collaboration / global conversation is defined in the
 * same model.
 *
 * <p>Shapes outside the subset block deploy with a clear 422
 * ({@link ProblemIds#BPMN_CONVERSATION_NOT_COMPILABLE}) instead of
 * being silently dropped or faked: a pure conversation diagram with
 * no executable process/choreography flow (nothing exists to run), a
 * dangling {@code messageFlowRef} / {@code participantRef} /
 * conversation link, and a call conversation whose called
 * collaboration is not in the model.
 */
@Component
public class ConversationCompiler {

    private static final String SR_NS = "http://orchestrate.example/sr";
    private static final List<String> CONVERSATION = List.of(
            "conversation", "subConversation", "callConversation");

    /** Grouping metadata recorded on the deployed process. */
    private record Grouping(String id, String type, String name,
                            List<String> participants,
                            List<String> messageFlowRefs,
                            String calledRef, String parentId) {
    }

    public String compile(String xml, String key, JsonNode content) {
        if (xml == null || CONVERSATION.stream().noneMatch(xml::contains)) {
            return xml;
        }
        Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return xml;
        }
        List<Element> nodes = new ArrayList<>();
        for (String localName : CONVERSATION) {
            nodes.addAll(XmlDom.elements(document, localName));
        }
        if (nodes.isEmpty()) {
            return xml;
        }
        Element process = executableProcess(document);
        if (process == null && !hasChoreographyFlow(document)) {
            Element first = nodes.get(0);
            throw notCompilable(first.getAttribute("id"),
                    "pure conversation diagram has no executable "
                            + "process or choreography flow: a "
                            + "conversation only groups message "
                            + "exchanges (BPMN 2.0.2 clause 9.4) and "
                            + "defines no token, ordering or message "
                            + "to run; model the exchanges as a "
                            + "process with message events or as "
                            + "choreography, and keep the conversation "
                            + "as the grouping overlay");
        }
        validateLinks(document);
        List<Grouping> groupings = new ArrayList<>();
        for (Element node : nodes) {
            groupings.add(validateAndDescribe(document, node, content));
        }
        // Strip conversation nodes/links from the deployed copy.
        for (Element link : XmlDom.elements(document, "conversationLink")) {
            XmlDom.removeDi(document, link.getAttribute("id"));
            XmlDom.remove(link);
        }
        for (Element node : nodes) {
            XmlDom.removeDi(document, node.getAttribute("id"));
            XmlDom.remove(node);
        }
        normalizeCollaborations(document);
        if (process != null) {
            recordGroupings(document, process, groupings);
        }
        try {
            return XmlDom.serialize(document);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Conversation compile failed: " + e.getMessage());
        }
    }

    /** Executable process carrying flow, or null. */
    private Element executableProcess(Document document) {
        for (Element process : XmlDom.elements(document, "process")) {
            if ("false".equals(process.getAttribute("isExecutable"))) {
                continue;
            }
            boolean hasFlow = XmlDom.children(process, null).stream()
                    .anyMatch(child -> !"extensionElements".equals(
                                    child.getLocalName())
                            && !"documentation".equals(child.getLocalName())
                            && !"laneSet".equals(child.getLocalName()));
            if (hasFlow) {
                return process;
            }
        }
        return null;
    }

    /** Choreography flow compiles into an executable process later. */
    private boolean hasChoreographyFlow(Document document) {
        return List.of("choreographyTask", "subChoreography",
                        "callChoreography").stream()
                .anyMatch(name -> !XmlDom.elements(document, name).isEmpty());
    }

    private void validateLinks(Document document) {
        for (Element link : XmlDom.elements(document, "conversationLink")) {
            for (String attribute : List.of("sourceRef", "targetRef")) {
                String ref = XmlDom.attr(link, attribute);
                Element target = ref == null ? null
                        : XmlDom.findById(document, ref);
                if (target == null || !(CONVERSATION.contains(
                                target.getLocalName())
                        || "participant".equals(target.getLocalName()))) {
                    throw notCompilable(link.getAttribute("id"),
                            "conversation link " + attribute + " '"
                                    + ref + "' does not resolve to a "
                                    + "participant or conversation node");
                }
            }
        }
    }

    private Grouping validateAndDescribe(Document document, Element node,
                                         JsonNode content) {
        String id = node.getAttribute("id");
        String type = node.getLocalName();
        List<String> participants = new ArrayList<>();
        for (String ref : refs(node, "participantRef")) {
            Element participant = XmlDom.findById(document, ref);
            if (participant == null
                    || !"participant".equals(participant.getLocalName())) {
                throw notCompilable(id, "participantRef '" + ref
                        + "' does not resolve to a participant");
            }
            participants.add(firstNonBlank(
                    XmlDom.attr(participant, "name"), ref));
        }
        // Graph participant names without a modeled pool are grouping
        // labels (metadata), not dangling XML references.
        String graphNames = graphProp(content, id, "participantName");
        if (graphNames != null) {
            for (String name : graphNames.split(",")) {
                String trimmed = name.trim();
                if (!trimmed.isEmpty() && !participants.contains(trimmed)) {
                    participants.add(trimmed);
                }
            }
        }
        // Spec/moddle XML uses messageFlowRefs; accept the singular
        // spelling from hand-written XML too.
        List<String> messageFlowRefs = new ArrayList<>(
                refs(node, "messageFlowRefs"));
        for (String ref : refs(node, "messageFlowRef")) {
            if (!messageFlowRefs.contains(ref)) {
                messageFlowRefs.add(ref);
            }
        }
        String graphFlows = graphProp(content, id, "messageFlowRefs");
        if (graphFlows != null) {
            for (String ref : graphFlows.split("[,;\\s]+")) {
                if (!ref.isBlank() && !messageFlowRefs.contains(ref.trim())) {
                    messageFlowRefs.add(ref.trim());
                }
            }
        }
        for (String ref : messageFlowRefs) {
            Element flow = XmlDom.findById(document, ref);
            if (flow == null || !"messageFlow".equals(flow.getLocalName())) {
                throw notCompilable(id, "messageFlowRef '" + ref
                        + "' does not resolve to a message flow in "
                        + "this model; the grouped exchange must be "
                        + "modeled (message flow / message event) "
                        + "for it to execute");
            }
        }
        String calledRef = null;
        if ("callConversation".equals(type)) {
            calledRef = XmlDom.attr(node, "calledCollaborationRef");
            if (calledRef == null) {
                String called = graphProp(content, id, "calledElement");
                calledRef = called == null ? null
                        : called.replaceAll("[^A-Za-z0-9_]", "_");
            }
            Element called = calledRef == null ? null
                    : XmlDom.findById(document, calledRef);
            if (called == null || !("collaboration".equals(
                            called.getLocalName())
                    || "globalConversation".equals(called.getLocalName()))) {
                throw notCompilable(id, "called collaboration '"
                        + calledRef + "' is not defined in this "
                        + "model; only a collaboration / global "
                        + "conversation in the same XML can compile");
            }
            for (Element association : XmlDom.children(node,
                    "participantAssociation")) {
                for (String attribute : List.of("innerParticipantRef",
                        "outerParticipantRef")) {
                    String ref = XmlDom.attr(association, attribute);
                    if (ref != null
                            && XmlDom.findById(document, ref) == null) {
                        throw notCompilable(id, "participantAssociation "
                                + attribute + " '" + ref
                                + "' does not resolve");
                    }
                }
            }
        }
        String correlationRef = XmlDom.attr(node, "correlationKeyRef");
        if (correlationRef != null
                && XmlDom.findById(document, correlationRef) == null) {
            throw notCompilable(id, "correlationKeyRef '"
                    + correlationRef + "' does not resolve");
        }
        Element parent = node.getParentNode() instanceof Element element
                ? element : null;
        String parentId = parent != null
                && "subConversation".equals(parent.getLocalName())
                ? parent.getAttribute("id") : null;
        return new Grouping(id, type, XmlDom.attr(node, "name"),
                participants, messageFlowRefs, calledRef, parentId);
    }

    /**
     * A global conversation that still carries participants/message
     * flows becomes a plain collaboration in the deployed copy (the
     * standard form stays in the stored XML); collaborations left
     * empty by stripping conversation nodes are removed.
     */
    private void normalizeCollaborations(Document document) {
        for (Element collaboration : new ArrayList<>(
                XmlDom.elements(document, "globalConversation"))) {
            boolean hasContent = XmlDom.children(collaboration, null)
                    .stream().anyMatch(child -> "participant".equals(
                                    child.getLocalName())
                            || "messageFlow".equals(child.getLocalName()));
            if (hasContent) {
                String prefix = collaboration.getPrefix() == null ? ""
                        : collaboration.getPrefix() + ":";
                document.renameNode(collaboration,
                        collaboration.getNamespaceURI(),
                        prefix + "collaboration");
            } else {
                XmlDom.remove(collaboration);
            }
        }
        for (Element collaboration : new ArrayList<>(
                XmlDom.elements(document, "collaboration"))) {
            if (XmlDom.children(collaboration, null).isEmpty()) {
                XmlDom.remove(collaboration);
            }
        }
    }

    /** Records the grouping on the deployed process as extension data. */
    private void recordGroupings(Document document, Element process,
                                 List<Grouping> groupings) {
        Element root = document.getDocumentElement();
        if (!root.hasAttribute("xmlns:sr")) {
            root.setAttribute("xmlns:sr", SR_NS);
        }
        Element extension = XmlDom.child(process, "extensionElements");
        if (extension == null) {
            extension = XmlDom.create(document, process,
                    "extensionElements");
            process.insertBefore(extension, process.getFirstChild());
        }
        for (Grouping grouping : groupings) {
            Element element = document.createElementNS(SR_NS,
                    "sr:conversation");
            element.setAttribute("conversationId", grouping.id());
            element.setAttribute("type", grouping.type());
            if (grouping.name() != null) {
                element.setAttribute("name", grouping.name());
            }
            if (!grouping.participants().isEmpty()) {
                element.setAttribute("participants",
                        String.join(",", grouping.participants()));
            }
            if (!grouping.messageFlowRefs().isEmpty()) {
                element.setAttribute("messageFlowRefs",
                        String.join(",", grouping.messageFlowRefs()));
            }
            if (grouping.calledRef() != null) {
                element.setAttribute("calledCollaborationRef",
                        grouping.calledRef());
            }
            if (grouping.parentId() != null) {
                element.setAttribute("parentId", grouping.parentId());
            }
            extension.appendChild(element);
        }
    }

    /** References from an attribute and/or child elements of that name. */
    private List<String> refs(Element node, String localName) {
        Set<String> refs = new LinkedHashSet<>();
        String attribute = XmlDom.attr(node, localName);
        if (attribute != null) {
            for (String ref : attribute.split("\\s+")) {
                if (!ref.isBlank()) {
                    refs.add(ref.trim());
                }
            }
        }
        for (Element child : XmlDom.children(node, localName)) {
            String text = child.getTextContent();
            if (text != null && !text.isBlank()) {
                refs.add(text.trim());
            }
        }
        return new ArrayList<>(refs);
    }

    private String graphProp(JsonNode content, String nodeId, String field) {
        JsonNode nodes = JsonNodes.array(content, "nodes");
        if (nodes == null) {
            return null;
        }
        for (JsonNode node : nodes) {
            if (nodeId.equals(JsonNodes.text(node, "id"))) {
                String value = JsonNodes.text(node, field);
                if (value == null && node.hasNonNull("props")) {
                    value = JsonNodes.text(node.get("props"), field);
                }
                return value == null || value.isBlank() ? null : value;
            }
        }
        return null;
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
                "BPMN deploy blocked: conversation '" + id
                        + "' cannot be compiled for the OSS engine ("
                        + ProblemIds.BPMN_CONVERSATION_NOT_COMPILABLE
                        + "): " + reason);
    }
}
