package com.example.spike.serviceregistry.execution;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/** Parses a response body (JSON, XML, or plain text) into a JSON payload. */
@Component
public class PayloadParser {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return objectMapper.createObjectNode();
        }
        String trimmed = body.trim();
        try {
            if (trimmed.startsWith("<")) {
                return objectMapper.valueToTree(xmlToMap(trimmed));
            }
            return objectMapper.readTree(trimmed);
        } catch (ServiceRegistryException e) {
            throw e;
        } catch (Exception e) {
            return objectMapper.valueToTree(Map.of("result", body));
        }
    }

    private Map<String, Object> xmlToMap(String xml) {
        try {
            var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var doc = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            return Map.of(doc.getDocumentElement().getTagName(), elementToValue(doc.getDocumentElement()));
        } catch (Exception e) {
            throw new ServiceRegistryException(ErrorCodes.SERVICE_BAD_RESPONSE, 0, "Response is not valid XML/JSON");
        }
    }

    private Object elementToValue(Element element) {
        Map<String, Object> map = new LinkedHashMap<>();
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child) {
                map.put(child.getTagName(), elementToValue(child));
            }
        }
        return map.isEmpty() ? element.getTextContent().trim() : map;
    }
}
