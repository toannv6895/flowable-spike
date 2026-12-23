package com.example.spike.engineshared.api;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Shared DOM helpers for the deploy-time XML compilers (multiple event,
 * complex gateway, choreography, case file). Elements are matched by
 * local name so both prefixed ({@code bpmn:startEvent}) and default
 * namespace editor XML compile the same way; created elements reuse the
 * namespace/prefix of a sibling template element.
 */
public final class XmlDom {

    private XmlDom() {
    }

    public static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));
    }

    public static String serialize(Document document) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        StringWriter writer = new StringWriter();
        var transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.transform(new DOMSource(document), new StreamResult(writer));
        return writer.toString();
    }

    /** All elements with this local name, in document order (snapshot). */
    public static List<Element> elements(Document document, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagNameNS("*", localName);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }

    public static List<Element> allElements(Document document) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }

    /** Direct child elements; {@code localName == null} means all. */
    public static List<Element> children(Element parent, String localName) {
        List<Element> result = new ArrayList<>();
        if (parent == null) {
            return result;
        }
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element child
                    && (localName == null
                            || localName.equals(child.getLocalName()))) {
                result.add(child);
            }
        }
        return result;
    }

    public static Element child(Element parent, String localName) {
        List<Element> found = children(parent, localName);
        return found.isEmpty() ? null : found.get(0);
    }

    public static String childText(Element parent, String localName) {
        Element child = child(parent, localName);
        return child == null ? null : directText(child);
    }

    /**
     * Direct text/CDATA content only (MRR-355 / IDREF79):
     * a mixed-content expression may carry documentation/
     * extensionElements metadata children, and their text
     * is not part of the expression the validator judges
     * or the compiler keeps in the deploy copy.
     */
    public static String directText(Element element) {
        StringBuilder text = new StringBuilder();
        NodeList nodes = element.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() == Node.TEXT_NODE
                    || node.getNodeType()
                            == Node.CDATA_SECTION_NODE) {
                text.append(node.getNodeValue());
            }
        }
        return text.toString();
    }

    /** Creates an element in the template's namespace/prefix. */
    public static Element create(Document document, Element template, String localName) {
        String prefix = template == null || template.getPrefix() == null
                ? "" : template.getPrefix() + ":";
        String namespace = template == null ? null : template.getNamespaceURI();
        return document.createElementNS(namespace, prefix + localName);
    }

    public static Element findById(Document document, String id) {
        if (id == null) {
            return null;
        }
        for (Element element : allElements(document)) {
            if (id.equals(element.getAttribute("id"))) {
                return element;
            }
        }
        return null;
    }

    public static Set<String> ids(Document document) {
        Set<String> ids = new HashSet<>();
        for (Element element : allElements(document)) {
            String id = element.getAttribute("id");
            if (id != null && !id.isBlank()) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** {@code base} or {@code base_2}, {@code base_3}... not in {@code used}. */
    public static String uniqueId(Set<String> used, String base) {
        String candidate = base;
        int suffix = 2;
        while (!used.add(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    /** Sequence flows with the given source/target (null = any). */
    public static List<Element> flows(Document document, String sourceId, String targetId) {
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

    /** Appends a sequence flow to {@code container}; returns the flow. */
    public static Element addFlow(Document document, Element container, Element template,
                           String id, String sourceRef, String targetRef,
                           String condition) {
        Element flow = create(document, template, "sequenceFlow");
        flow.setAttribute("id", id);
        flow.setAttribute("sourceRef", sourceRef);
        flow.setAttribute("targetRef", targetRef);
        if (condition != null && !condition.isBlank()) {
            Element conditionElement = create(document, template, "conditionExpression");
            conditionElement.setTextContent(condition);
            flow.appendChild(conditionElement);
        }
        container.appendChild(flow);
        return flow;
    }

    /** Clones a sequence flow with a new id/source/target (condition kept). */
    public static Element cloneFlow(Document document, Element original, String id,
                             String sourceRef, String targetRef) {
        Element flow = (Element) document.importNode(original, true);
        flow.setAttribute("id", id);
        flow.setAttribute("sourceRef", sourceRef);
        flow.setAttribute("targetRef", targetRef);
        original.getParentNode().appendChild(flow);
        return flow;
    }

    public static void remove(Node node) {
        if (node != null && node.getParentNode() != null) {
            node.getParentNode().removeChild(node);
        }
    }

    /** Removes DI shapes/edges pointing at a removed element id. */
    public static void removeDi(Document document, String elementId) {
        for (String localName : List.of("BPMNShape", "BPMNEdge",
                "CMMNShape", "CMMNEdge")) {
            for (Element shape : elements(document, localName)) {
                if (elementId.equals(shape.getAttribute("bpmnElement"))
                        || elementId.equals(shape.getAttribute("cmmnElementRef"))) {
                    remove(shape);
                }
            }
        }
    }

    public static String attr(Element element, String name) {
        String value = element == null ? null : element.getAttribute(name);
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Attribute by local name regardless of prefix (flowable:type etc.). */
    public static String attrByLocalName(Element element, String localName) {
        if (element == null) {
            return null;
        }
        var attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node attribute = attributes.item(i);
            if (localName.equals(attribute.getLocalName())
                    && attribute.getNodeValue() != null
                    && !attribute.getNodeValue().isBlank()) {
                return attribute.getNodeValue().trim();
            }
        }
        return null;
    }

    public static String sanitize(String id) {
        return id == null ? "" : id.replaceAll("[^A-Za-z0-9_]", "_");
    }
}
