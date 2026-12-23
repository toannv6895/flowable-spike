package com.example.spike.governance.application;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

import tools.jackson.databind.JsonNode;

/**
 * Unified structural diff for every model type [own-decision]: the
 * owning-module snapshot (JSON, with an {@code xml} field for
 * BPMN/CMMN/DMN) is flattened to path -> scalar. Array items carrying
 * id/key/name keep element identity ({@code components[id=x].label}),
 * so element added/removed/changed reads the same for form fields,
 * DMN rules, SLA steps, service operations, ... XML is flattened by
 * element tag+id/name with attributes and text.
 */
@Component
public class StructuralDiff {

    static final int MAX_CHANGES = 500;
    private static final int MAX_VALUE = 300;

    public Map<String, Object> diff(JsonNode before, JsonNode after) {
        Map<String, String> a = flatten(before);
        Map<String, String> b = flatten(after);
        List<Map<String, Object>> changes = new ArrayList<>();
        int added = 0, removed = 0, changed = 0;
        java.util.TreeSet<String> paths = new java.util.TreeSet<>();
        paths.addAll(a.keySet());
        paths.addAll(b.keySet());
        for (String path : paths) {
            String va = a.get(path);
            String vb = b.get(path);
            if (va == null) {
                added++;
                changes.add(change("added", path, null, vb));
            } else if (vb == null) {
                removed++;
                changes.add(change("removed", path, va, null));
            } else if (!va.equals(vb)) {
                changed++;
                changes.add(change("changed", path, va, vb));
            }
            if (changes.size() >= MAX_CHANGES) {
                break;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("added", added);
        result.put("removed", removed);
        result.put("changed", changed);
        result.put("total", added + removed + changed);
        result.put("truncated", added + removed + changed > changes.size());
        result.put("changes", changes);
        return result;
    }

    private Map<String, Object> change(String kind, String path,
                                       String before, String after) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("kind", kind);
        c.put("path", path);
        c.put("element", elementOf(path));
        if (before != null) {
            c.put("before", truncate(before));
        }
        if (after != null) {
            c.put("after", truncate(after));
        }
        return c;
    }

    /** Last [id=..]/[key=..] segment, for element-level grouping in UI. */
    static String elementOf(String path) {
        int open = path.lastIndexOf('[');
        int close = path.lastIndexOf(']');
        if (open >= 0 && close > open) {
            return path.substring(open + 1, close);
        }
        int dot = path.lastIndexOf('.');
        return dot >= 0 ? path.substring(0, dot) : path;
    }

    public Map<String, String> flatten(JsonNode node) {
        Map<String, String> out = new TreeMap<>();
        flattenInto("", node, out);
        return out;
    }

    private void flattenInto(String path, JsonNode node,
                             Map<String, String> out) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            if (node.isEmpty()) {
                return;
            }
            node.properties().forEach(e -> flattenInto(
                    path.isEmpty() ? e.getKey() : path + "." + e.getKey(),
                    e.getValue(), out));
            return;
        }
        if (node.isArray()) {
            if (node.isEmpty()) {
                return;
            }
            int i = 0;
            for (JsonNode item : node) {
                String id = identity(item);
                String segment = id != null ? "[" + id + "]"
                        : "[" + i + "]";
                flattenInto(path + segment, item, out);
                i++;
            }
            return;
        }
        String value = node.isString() ? node.asText() : node.toString();
        if (isXml(value)) {
            flattenXml(path, value, out);
        } else {
            out.put(path, value);
        }
    }

    private String identity(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        for (String field : List.of("id", "key", "name")) {
            JsonNode v = item.get(field);
            if (v != null && v.isString() && !v.asText().isBlank()) {
                return field + "=" + v.asText();
            }
        }
        return null;
    }

    static boolean isXml(String value) {
        String t = value == null ? "" : value.trim();
        return t.startsWith("<") && t.contains(">");
    }

    private void flattenXml(String path, String xml,
                            Map<String, String> out) {
        try {
            DocumentBuilderFactory factory =
                    DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(
                    "http://apache.org/xml/features/disallow-doctype-decl",
                    true);
            Document doc = factory.newDocumentBuilder().parse(
                    new InputSource(new StringReader(xml)));
            flattenElement(path, doc.getDocumentElement(), out);
        } catch (Exception e) {
            // Not parseable XML: line-level fallback, still diffable.
            String[] lines = xml.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (!line.isEmpty()) {
                    out.put(path + ".line[" + i + "]", line);
                }
            }
        }
    }

    private void flattenElement(String path, Element el,
                                Map<String, String> out) {
        String tag = el.getLocalName() == null ? el.getTagName()
                : el.getLocalName();
        String id = el.hasAttribute("id") ? el.getAttribute("id")
                : el.hasAttribute("name") ? el.getAttribute("name") : null;
        String here = path + "." + tag
                + (id == null || id.isBlank() ? "" : "[id=" + id + "]");
        var attrs = el.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String name = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if ("id".equals(name)) {
                continue;
            }
            out.put(here + "@" + name, attr.getNodeValue());
        }
        StringBuilder text = new StringBuilder();
        boolean hasChildElement = false;
        var children = el.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                hasChildElement = true;
                flattenElement(here, (Element) child, out);
            } else if (child.getNodeType() == Node.TEXT_NODE) {
                text.append(child.getNodeValue());
            }
        }
        String trimmed = text.toString().trim();
        if (!trimmed.isEmpty()) {
            out.put(here + "#text", trimmed);
        }
        if (!hasChildElement && attrs.getLength() == 0
                && trimmed.isEmpty()) {
            out.put(here, "");
        }
    }

    private String truncate(String v) {
        return v.length() <= MAX_VALUE ? v
                : v.substring(0, MAX_VALUE) + "…";
    }
}
