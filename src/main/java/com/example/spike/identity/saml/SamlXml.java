package com.example.spike.identity.saml;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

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

/**
 * Hardened XML parsing (XXE/DTD/XInclude off), DOM helpers, and the
 * Redirect/POST binding codecs (raw DEFLATE + Base64 for Redirect,
 * Base64 for POST) for the SAML SP. No external SAML library: JDK only.
 */
public final class SamlXml {

    private SamlXml() {
    }

    /** SAML message ID: NCName-safe, underscore-prefixed UUID. */
    public static String newId() {
        return "_" + UUID.randomUUID();
    }

    public static String instant(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }

    /** Parses a SAML dateTime (Z or offset, fractional seconds allowed). */
    public static Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        try {
            return Instant.parse(trimmed);
        } catch (Exception ignored) {
            return OffsetDateTime.parse(trimmed).toInstant();
        }
    }

    /** XXE-hardened namespace-aware parse; DOCTYPE is rejected outright. */
    public static Document parse(byte[] xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(
                    "http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(
                    "http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature(
                    "http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature(
                    "http://apache.org/xml/features/nonvalidating/load-external-dtd",
                    false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            Document document = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml));
            registerIds(document.getDocumentElement());
            return document;
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "Malformed SAML XML", e);
        }
    }

    /**
     * Marks every {@code ID} attribute as an XML ID so JDK XML DSig can
     * resolve {@code #id} references (SAML has no DTD/schema here to do it).
     */
    public static void registerIds(Element element) {
        if (element == null) {
            return;
        }
        if (element.hasAttribute("ID")) {
            element.setIdAttribute("ID", true);
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child) {
                registerIds(child);
            }
        }
    }

    public static String serialize(Document document) {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            StringWriter writer = new StringWriter();
            transformer.transform(new DOMSource(document),
                    new StreamResult(writer));
            return writer.toString();
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 500,
                    "Cannot serialize SAML XML", e);
        }
    }

    /** Direct child elements with the given namespace + local name. */
    public static List<Element> children(Element parent, String namespace,
                                         String localName) {
        List<Element> result = new ArrayList<>();
        if (parent == null) {
            return result;
        }
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element
                    && namespace.equals(element.getNamespaceURI())
                    && localName.equals(element.getLocalName())) {
                result.add(element);
            }
        }
        return result;
    }

    public static Element child(Element parent, String namespace,
                                String localName) {
        List<Element> found = children(parent, namespace, localName);
        return found.isEmpty() ? null : found.get(0);
    }

    /** All descendant elements with the given namespace + local name. */
    public static List<Element> descendants(Element root, String namespace,
                                            String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = root.getElementsByTagNameNS(namespace, localName);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }

    public static String text(Element element) {
        if (element == null) {
            return null;
        }
        String value = element.getTextContent();
        return value == null || value.isBlank() ? null : value.trim();
    }

    public static String attr(Element element, String name) {
        if (element == null || !element.hasAttribute(name)) {
            return null;
        }
        String value = element.getAttribute(name);
        return value == null || value.isBlank() ? null : value.trim();
    }

    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    // --- Bindings -------------------------------------------------------

    /** Redirect binding encode: raw DEFLATE, then Base64. */
    public static String deflateBase64(String xml) {
        byte[] input = xml.getBytes(StandardCharsets.UTF_8);
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        deflater.setInput(input);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        while (!deflater.finished()) {
            out.write(buffer, 0, deflater.deflate(buffer));
        }
        deflater.end();
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    /** Redirect binding decode; also tolerates zlib-wrapped DEFLATE. */
    public static byte[] inflateBase64(String encoded, int maxBytes) {
        byte[] compressed = decodeBase64(encoded, maxBytes);
        for (boolean nowrap : new boolean[] {true, false}) {
            try {
                Inflater inflater = new Inflater(nowrap);
                inflater.setInput(compressed);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                while (!inflater.finished()) {
                    int count = inflater.inflate(buffer);
                    if (count == 0) {
                        break;
                    }
                    out.write(buffer, 0, count);
                    if (out.size() > maxBytes) {
                        throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                                "SAML message exceeds size limit");
                    }
                }
                inflater.end();
                if (out.size() > 0) {
                    return out.toByteArray();
                }
            } catch (SamlException e) {
                throw e;
            } catch (Exception ignored) {
                // try the other wrapping
            }
        }
        throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                "SAML message is not valid DEFLATE+Base64");
    }

    /** POST binding decode: Base64 only (whitespace tolerated). */
    public static byte[] decodeBase64(String encoded, int maxBytes) {
        if (encoded == null || encoded.isBlank()) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "Empty SAML message");
        }
        try {
            byte[] decoded = Base64.getMimeDecoder().decode(encoded.trim());
            if (decoded.length > maxBytes) {
                throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                        "SAML message exceeds size limit");
            }
            return decoded;
        } catch (IllegalArgumentException e) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "SAML message is not valid Base64", e);
        }
    }
}
