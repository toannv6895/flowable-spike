package com.example.spike.eventregistry.engine;

import com.example.spike.eventregistry.domain.MappingDefinition;
import org.springframework.stereotype.Component;

/**
 * Generates the BPMN/CMMN extension-element XML for a mapping definition.
 * This is what the standalone mapping panel shows/copies until the full
 * BPMN/CMMN editors exist; the seed models use the same shapes.
 */
@Component
public class MappingXmlGenerator {

    public String snippet(MappingDefinition mapping) {
        StringBuilder xml = new StringBuilder();
        boolean send = MappingDefinition.SCOPE_BPMN_SEND.equals(mapping.scope());
        xml.append("<!-- ").append(mapping.scope()).append(" mapping ")
                .append(mapping.key()).append(" -->\n");
        xml.append("<extensionElements>\n");
        xml.append("  <flowable:eventType>").append(escape(mapping.eventKey()))
                .append("</flowable:eventType>\n");
        if (mapping.channelKey() != null && !mapping.channelKey().isBlank()) {
            xml.append("  <flowable:channelKey>").append(escape(mapping.channelKey()))
                    .append("</flowable:channelKey>\n");
        }
        for (MappingDefinition.MappingEntry entry : mapping.safeMappings()) {
            String direction = entry.direction() == null ? "in" : entry.direction();
            String type = entry.type() == null ? "string" : entry.type();
            switch (direction) {
                case "correlation" -> xml.append("  <flowable:eventCorrelationParameter name=\"")
                        .append(escape(entry.payloadField())).append("\" type=\"").append(type)
                        .append("\" value=\"")
                        .append(escape(entry.expression() == null
                                ? "${" + entry.variable() + "}" : entry.expression()))
                        .append("\"/>\n");
                case "out" -> xml.append("  <flowable:eventInParameter source=\"")
                        .append(escape(entry.variable())).append("\" sourceType=\"").append(type)
                        .append("\" target=\"").append(escape(entry.payloadField()))
                        .append("\"/>\n");
                default -> xml.append("  <flowable:eventOutParameter source=\"")
                        .append(escape(entry.payloadField())).append("\" sourceType=\"")
                        .append(type).append("\" target=\"").append(escape(entry.variable()))
                        .append("\"/>\n");
            }
        }
        if (send) {
            xml.append("  <!-- send task: serviceTask flowable:type=\"send-event\" "
                    + "or delegate ${internalEventTask} -->\n");
        }
        xml.append("</extensionElements>");
        return xml.toString();
    }

    private String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }
}
