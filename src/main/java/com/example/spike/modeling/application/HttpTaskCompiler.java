package com.example.spike.modeling.application;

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

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Compiles modeled HTTP tasks to the modeling HTTP delegate for deploy:
 * a task carrying {@code flowable:type="http"} (CMMN {@code cmmn:task},
 * BPMN {@code bpmn:serviceTask}) becomes
 * {@code flowable:type="java"} /
 * {@code flowable:delegateExpression="${modelingHttpTask}"} in the
 * deployed copy, keeping the editor's {@code flowable:field} extensions
 * ({@code requestMethod/requestUrl/requestHeaders/requestBody}) that
 * {@link ModelingHttpTask} reads. The OSS engines' built-in HTTP
 * behaviour is not on this classpath and has no SSRF guard, so the
 * delegate (allowlist/timeout/size cap) is the runtime. Stored XML is
 * unchanged, mirroring the other deploy compilers.
 */
@Component
public class HttpTaskCompiler {

    private static final String FLOWABLE_NS = "http://flowable.org/bpmn";
    private static final String FLOWABLE_CMMN_NS =
            "http://flowable.org/cmmn";

    public String compile(String xml) {
        if (xml == null || !xml.contains("\"http\"")) {
            return xml;
        }
        try {
            Document document = parse(xml);
            boolean changed = false;
            for (Element element : allElements(document)) {
                String type = flowableAttribute(element, "type");
                if (!"http".equals(type)) {
                    continue;
                }
                String namespace = element.getNamespaceURI() != null
                        && element.getNamespaceURI().contains("CMMN")
                                ? FLOWABLE_CMMN_NS : FLOWABLE_NS;
                element.setAttributeNS(namespace, "flowable:type", "java");
                element.setAttributeNS(namespace,
                        "flowable:delegateExpression", "${modelingHttpTask}");
                changed = true;
            }
            return changed ? serialize(document) : xml;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }

    private String flowableAttribute(Element element, String localName) {
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node attribute = attributes.item(i);
            if (localName.equals(attribute.getLocalName())
                    && attribute.getNamespaceURI() != null
                    && attribute.getNamespaceURI().contains("flowable")) {
                return attribute.getNodeValue();
            }
        }
        return null;
    }

    private List<Element> allElements(Document document) {
        NodeList nodes = document.getElementsByTagName("*");
        List<Element> result = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }

    private Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature(
                "http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));
    }

    private String serialize(Document document) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        StringWriter writer = new StringWriter();
        var transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.transform(new DOMSource(document),
                new StreamResult(writer));
        return writer.toString();
    }
}
