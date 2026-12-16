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
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Normalises ad-hoc subprocess XML for deploy: the BPMN XSD sequence
 * of {@code tAdHocSubProcess} puts {@code completionCondition} after
 * the inner flow elements, so imported/editor XML that places it
 * first fails converter XSD validation. The deployed copy moves it
 * to the end of the ad-hoc subprocess; stored XML is unchanged. The
 * engine itself executes ad-hoc subprocesses (ordering, completion
 * condition, cancelRemainingInstances) for real.
 */
@Component
public class AdhocSubProcessCompiler {

    public String compile(String xml) {
        if (xml == null || !xml.contains("adHocSubProcess")
                || !xml.contains("completionCondition")) {
            return xml;
        }
        try {
            Document document = parse(xml);
            boolean changed = false;
            for (Element adhoc : elements(document, "adHocSubProcess")) {
                List<Element> conditions = new ArrayList<>();
                NodeList children = adhoc.getChildNodes();
                boolean seenFlowElement = false;
                boolean misplaced = false;
                for (int i = 0; i < children.getLength(); i++) {
                    Node child = children.item(i);
                    if (!(child instanceof Element element)) {
                        continue;
                    }
                    if ("completionCondition".equals(element.getLocalName())) {
                        conditions.add(element);
                        if (!seenFlowElement) {
                            misplaced = true;
                        }
                    } else {
                        seenFlowElement = true;
                    }
                }
                if (misplaced) {
                    conditions.forEach(condition -> {
                        adhoc.removeChild(condition);
                        adhoc.appendChild(condition);
                    });
                    changed = true;
                }
            }
            return changed ? serialize(document) : xml;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }

    private List<Element> elements(Document document, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagNameNS("*", localName);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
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
