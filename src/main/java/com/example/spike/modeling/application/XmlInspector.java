package com.example.spike.modeling.application;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Minimal XML checks for editor-generated documents: well-formedness and the
 * id of the first element with a given local name (BPMN {@code process} /
 * DMN {@code decision}). DOCTYPE is rejected so editor XML cannot smuggle
 * external entities into the parser.
 */
@Component
public class XmlInspector {

    /** Empty when well-formed, otherwise the parser's complaint. */
    public Optional<String> wellFormednessProblem(String xml) {
        try {
            parse(xml);
            return Optional.empty();
        } catch (Exception e) {
            return Optional.of(String.valueOf(e.getMessage()));
        }
    }

    /** Id attribute of the first {@code <localName>} element, if present. */
    public Optional<String> firstElementId(String xml, String localName) {
        try {
            NodeList nodes = parse(xml).getElementsByTagNameNS("*", localName);
            if (nodes.getLength() == 0) {
                return Optional.empty();
            }
            String id = nodes.item(0).getAttributes() == null
                    ? null : nodes.item(0).getAttributes().getNamedItem("id") == null
                    ? null : nodes.item(0).getAttributes().getNamedItem("id").getNodeValue();
            return Optional.ofNullable(id).filter(s -> !s.isBlank());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** How many elements carry this local name (any namespace/prefix). */
    public int countElements(String xml, String localName) {
        try {
            return parse(xml).getElementsByTagNameNS("*", localName).getLength();
        } catch (Exception e) {
            return 0;
        }
    }

    public boolean hasElement(String xml, String localName) {
        return countElements(xml, localName) > 0;
    }

    /**
     * Attributes of every element with this local name, in document order
     * (e.g. {@code adHocSubProcess} ordering/cancelRemainingInstances or
     * {@code standardLoopCharacteristics} testBefore/loopMaximum). Empty
     * when the XML does not parse; well-formedness is reported separately.
     */
    public List<Map<String, String>> elementAttributes(String xml, String localName) {
        List<Map<String, String>> result = new ArrayList<>();
        try {
            NodeList nodes = parse(xml).getElementsByTagNameNS("*", localName);
            for (int i = 0; i < nodes.getLength(); i++) {
                Map<String, String> attributes = new LinkedHashMap<>();
                var attrs = nodes.item(i).getAttributes();
                if (attrs != null) {
                    for (int j = 0; j < attrs.getLength(); j++) {
                        var attr = attrs.item(j);
                        attributes.put(attr.getNodeName(), attr.getNodeValue());
                    }
                }
                result.add(attributes);
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    /** Text of the first child element with this local name, if any. */
    public Optional<String> firstChildText(String xml, String parentLocalName,
                                           String childLocalName) {
        try {
            NodeList parents = parse(xml).getElementsByTagNameNS("*", parentLocalName);
            for (int i = 0; i < parents.getLength(); i++) {
                NodeList children = parents.item(i).getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    var child = children.item(j);
                    if (childLocalName.equals(child.getLocalName())
                            && child.getTextContent() != null
                            && !child.getTextContent().isBlank()) {
                        return Optional.of(child.getTextContent().trim());
                    }
                }
            }
        } catch (Exception e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }
}
