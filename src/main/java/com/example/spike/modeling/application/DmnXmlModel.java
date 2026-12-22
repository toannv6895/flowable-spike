package com.example.spike.modeling.application;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Read-only structural view of a DMN document for validation: every
 * decision (with its table, or the absence of one), inputData /
 * knowledgeSource ids, requirement hrefs and decisionService hrefs.
 * DOCTYPE is rejected (no external entities). Parse failure is
 * reported as empty; well-formedness is a separate problem.
 */
final class DmnXmlModel {

    record Column(String id, String label, String expression, String name,
                  String typeRef, List<String> values) {
    }

    record Rule(String id, List<String> inputEntries,
                List<String> outputEntries) {
    }

    record Decision(String id, String name, boolean hasTable,
                    String hitPolicy, String aggregation,
                    List<Column> inputs, List<Column> outputs,
                    List<Rule> rules, List<String> requirementHrefs) {
    }

    record Model(List<Decision> decisions, List<String> inputDataIds,
                 List<String> knowledgeSourceIds,
                 List<String> serviceHrefs,
                 List<String> duplicateIds) {

        /** Every id a requirement/service href may legally point at. */
        java.util.Set<String> referenceableIds() {
            java.util.Set<String> ids = new java.util.LinkedHashSet<>();
            decisions.forEach(d -> ids.add(d.id()));
            ids.addAll(inputDataIds);
            ids.addAll(knowledgeSourceIds);
            return ids;
        }
    }

    private DmnXmlModel() {
    }

    static Optional<Model> parse(String xml) {
        try {
            Document document = parseDocument(xml);
            List<Decision> decisions = new ArrayList<>();
            NodeList decisionNodes =
                    document.getElementsByTagNameNS("*", "decision");
            for (int i = 0; i < decisionNodes.getLength(); i++) {
                decisions.add(readDecision((Element) decisionNodes.item(i)));
            }
            List<String> serviceHrefs = new ArrayList<>();
            NodeList services =
                    document.getElementsByTagNameNS("*", "decisionService");
            for (int i = 0; i < services.getLength(); i++) {
                Element service = (Element) services.item(i);
                for (String tag : List.of("outputDecision",
                        "encapsulatedDecision")) {
                    NodeList refs = service.getElementsByTagNameNS("*", tag);
                    for (int j = 0; j < refs.getLength(); j++) {
                        href((Element) refs.item(j))
                                .ifPresent(serviceHrefs::add);
                    }
                }
            }
            return Optional.of(new Model(decisions,
                    idsOf(document, "inputData", true),
                    idsOf(document, "knowledgeSource", true),
                    serviceHrefs, duplicateIds(document)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static Decision readDecision(Element decision) {
        Element table = firstChild(decision, "decisionTable");
        List<String> hrefs = new ArrayList<>();
        for (String tag : List.of("requiredDecision", "requiredInput",
                "requiredKnowledge", "requiredAuthority")) {
            NodeList refs = decision.getElementsByTagNameNS("*", tag);
            for (int i = 0; i < refs.getLength(); i++) {
                href((Element) refs.item(i)).ifPresent(hrefs::add);
            }
        }
        if (table == null) {
            return new Decision(attr(decision, "id"), attr(decision, "name"),
                    false, null, null, List.of(), List.of(), List.of(),
                    hrefs);
        }
        List<Column> inputs = new ArrayList<>();
        for (Element input : children(table, "input")) {
            Element expression = firstChild(input, "inputExpression");
            inputs.add(new Column(attr(input, "id"), attr(input, "label"),
                    expression == null ? null : textOf(expression),
                    null,
                    expression == null ? null : attr(expression, "typeRef"),
                    valuesOf(input, "inputValues")));
        }
        List<Column> outputs = new ArrayList<>();
        for (Element output : children(table, "output")) {
            outputs.add(new Column(attr(output, "id"),
                    attr(output, "label"), null, attr(output, "name"),
                    attr(output, "typeRef"),
                    valuesOf(output, "outputValues")));
        }
        List<Rule> rules = new ArrayList<>();
        for (Element rule : children(table, "rule")) {
            rules.add(new Rule(attr(rule, "id"),
                    entriesOf(rule, "inputEntry"),
                    entriesOf(rule, "outputEntry")));
        }
        return new Decision(attr(decision, "id"), attr(decision, "name"),
                true, attr(table, "hitPolicy"), attr(table, "aggregation"),
                inputs, outputs, rules, hrefs);
    }

    private static List<String> entriesOf(Element rule, String tag) {
        List<String> entries = new ArrayList<>();
        for (Element entry : children(rule, tag)) {
            String text = textOf(entry);
            entries.add(text == null ? "" : text);
        }
        return entries;
    }

    /** Ordered values of an inputValues/outputValues child, if present. */
    private static List<String> valuesOf(Element column, String tag) {
        Element values = firstChild(column, tag);
        if (values == null) {
            return List.of();
        }
        String text = textOf(values);
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String part : splitTopLevel(text)) {
            String value = part.trim();
            if (!value.isEmpty()) {
                result.add(value);
            }
        }
        return result;
    }

    static List<String> splitTopLevel(String text) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        char quote = '\0';
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != '\0') {
                current.append(c);
                if (c == quote) {
                    quote = '\0';
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                current.append(c);
            } else if (c == '(' || c == '[') {
                depth++;
                current.append(c);
            } else if (c == ')' || c == ']') {
                depth--;
                current.append(c);
            } else if (c == ',' && depth == 0) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.toString().isBlank()) {
            parts.add(current.toString());
        }
        return parts;
    }

    private static List<String> idsOf(Document document, String localName,
                                      boolean requireId) {
        List<String> ids = new ArrayList<>();
        NodeList nodes = document.getElementsByTagNameNS("*", localName);
        for (int i = 0; i < nodes.getLength(); i++) {
            String id = attr((Element) nodes.item(i), "id");
            // <inputData href="#x"/> inside decisionService has no id.
            if (id != null || !requireId) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static List<String> duplicateIds(Document document) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        NodeList all = document.getElementsByTagNameNS("*", "*");
        for (int i = 0; i < all.getLength(); i++) {
            String id = attr((Element) all.item(i), "id");
            if (id != null) {
                counts.merge(id, 1, Integer::sum);
            }
        }
        return counts.entrySet().stream()
                .filter(entry -> entry.getValue() > 1)
                .map(Map.Entry::getKey).toList();
    }

    private static Optional<String> href(Element element) {
        String href = attr(element, "href");
        if (href == null) {
            return Optional.empty();
        }
        return Optional.of(href.startsWith("#") ? href.substring(1) : href);
    }

    private static List<Element> children(Element parent, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element
                    && localName.equals(element.getLocalName())) {
                result.add(element);
            }
        }
        return result;
    }

    private static Element firstChild(Element parent, String localName) {
        List<Element> found = children(parent, localName);
        return found.isEmpty() ? null : found.get(0);
    }

    /** Text of the first {@code <text>} child, trimmed; null if absent. */
    private static String textOf(Element parent) {
        Element text = firstChild(parent, "text");
        if (text == null) {
            return null;
        }
        String value = text.getTextContent();
        return value == null ? null : value.trim();
    }

    private static String attr(Element element, String localName) {
        var attrs = element.getAttributes();
        if (attrs == null) {
            return null;
        }
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String name = attr.getLocalName() != null
                    ? attr.getLocalName() : attr.getNodeName();
            if (localName.equals(name) && !attr.getNodeValue().isBlank()) {
                return attr.getNodeValue().trim();
            }
        }
        return null;
    }

    private static Document parseDocument(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(
                "http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));
    }
}
