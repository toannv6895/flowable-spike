package com.example.spike.modeling.application;

import java.io.StringReader;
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

    private Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }
}
