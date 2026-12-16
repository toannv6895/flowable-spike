package com.example.spike.modeling.application;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Compiles BPMN link event pairs away before deploy: the editor keeps
 * standard link throw/catch events in the stored XML, but the Flowable
 * OSS parser does not recognize linkEventDefinition. Each throw/catch
 * pair with the same link name is replaced by direct sequence flows from
 * the throw's incoming sources to the catch's outgoing targets.
 * Unpaired link events are left untouched so deploy fails loudly.
 */
@Component
public class LinkEventCompiler {

    private static final String BPMN_NS = "http://www.omg.org/spec/BPMN/20100524/MODEL";
    private static final String BPMNDI_NS = "http://www.omg.org/spec/BPMN/20100524/DI";

    public String compile(String xml) {
        if (xml == null || !xml.contains("linkEventDefinition")) {
            return xml;
        }
        try {
            Document document = parse(xml);
            Map<String, Element> throwsByName = new HashMap<>();
            Map<String, Element> catchesByName = new HashMap<>();
            collect(document, "intermediateThrowEvent", throwsByName);
            collect(document, "intermediateCatchEvent", catchesByName);
            boolean changed = false;
            for (Map.Entry<String, Element> entry : throwsByName.entrySet()) {
                Element linkCatch = catchesByName.get(entry.getKey());
                if (linkCatch == null) {
                    continue;
                }
                Element linkThrow = entry.getValue();
                List<Element> incoming = flows(document, null, linkThrow.getAttribute("id"));
                List<Element> outgoing = flows(document, linkCatch.getAttribute("id"), null);
                for (Element in : incoming) {
                    for (Element out : outgoing) {
                        Element flow = document.createElementNS(BPMN_NS, "bpmn:sequenceFlow");
                        flow.setAttribute("id", in.getAttribute("id") + "_link_" + out.getAttribute("id"));
                        flow.setAttribute("sourceRef", in.getAttribute("sourceRef"));
                        flow.setAttribute("targetRef", out.getAttribute("targetRef"));
                        if (out.hasAttribute("name")) {
                            flow.setAttribute("name", out.getAttribute("name"));
                        }
                        copyCondition(out, flow);
                        in.getParentNode().appendChild(flow);
                    }
                }
                incoming.forEach(flow -> flow.getParentNode().removeChild(flow));
                outgoing.forEach(flow -> flow.getParentNode().removeChild(flow));
                removeDi(document, linkThrow.getAttribute("id"));
                removeDi(document, linkCatch.getAttribute("id"));
                linkThrow.getParentNode().removeChild(linkThrow);
                linkCatch.getParentNode().removeChild(linkCatch);
                changed = true;
            }
            return changed ? serialize(document) : xml;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }

    private void collect(Document document, String localName, Map<String, Element> byName) {
        NodeList events = document.getElementsByTagNameNS(BPMN_NS, localName);
        for (int i = 0; i < events.getLength(); i++) {
            Element event = (Element) events.item(i);
            NodeList definitions = event.getElementsByTagNameNS(BPMN_NS, "linkEventDefinition");
            if (definitions.getLength() > 0) {
                String name = ((Element) definitions.item(0)).getAttribute("name");
                if (!name.isBlank()) {
                    byName.put(name, event);
                }
            }
        }
    }

    private List<Element> flows(Document document, String sourceId, String targetId) {
        List<Element> result = new ArrayList<>();
        NodeList flows = document.getElementsByTagNameNS(BPMN_NS, "sequenceFlow");
        for (int i = 0; i < flows.getLength(); i++) {
            Element flow = (Element) flows.item(i);
            if ((sourceId == null || sourceId.equals(flow.getAttribute("sourceRef")))
                    && (targetId == null || targetId.equals(flow.getAttribute("targetRef")))) {
                result.add(flow);
            }
        }
        return result;
    }

    private void copyCondition(Element from, Element to) {
        NodeList conditions = from.getElementsByTagNameNS(BPMN_NS, "conditionExpression");
        if (conditions.getLength() > 0) {
            to.appendChild(from.getOwnerDocument()
                    .importNode(conditions.item(0), true));
        }
    }

    private void removeDi(Document document, String bpmnElementId) {
        for (String localName : List.of("BPMNShape", "BPMNEdge")) {
            NodeList shapes = document.getElementsByTagNameNS(BPMNDI_NS, localName);
            List<Node> remove = new ArrayList<>();
            for (int i = 0; i < shapes.getLength(); i++) {
                Element shape = (Element) shapes.item(i);
                if (bpmnElementId.equals(shape.getAttribute("bpmnElement"))) {
                    remove.add(shape);
                }
            }
            remove.forEach(node -> node.getParentNode().removeChild(node));
        }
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
