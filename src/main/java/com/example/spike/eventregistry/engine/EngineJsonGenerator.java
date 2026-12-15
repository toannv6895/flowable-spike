package com.example.spike.eventregistry.engine;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.domain.PayloadTypes;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * Adapter from our schema to OSS Event Registry .event/.channel JSON.
 * float/dataDictionary field types map to double/json for the engine;
 * the original type stays in our stored definition.
 */
@Component
public class EngineJsonGenerator {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public String eventJson(EventDefinition definition) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("key", definition.key());
        root.put("name", definition.name());
        ArrayNode correlation = root.putArray("correlationParameters");
        ArrayNode payload = root.putArray("payload");
        for (PayloadField field : definition.safeFields()) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("name", field.name());
            node.put("type", PayloadTypes.toEngineType(
                    field.type() == null ? PayloadTypes.STRING : field.type()));
            if (field.isHeader()) {
                node.put("header", true);
            }
            if (field.isMeta()) {
                node.put("metaParameter", true);
            }
            if (field.isCorrelation()) {
                correlation.add(node);
            } else {
                payload.add(node);
            }
        }
        return write(root);
    }

    public String channelJson(ChannelDefinition definition) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("key", definition.key());
        root.put("name", definition.name());
        if (definition.description() != null) {
            root.put("description", definition.description());
        }
        root.put("channelType", definition.direction());
        root.put("type", engineChannelType(definition.type()));
        String format = definition.format() == null ? ChannelTypes.FORMAT_JSON : definition.format();
        if (definition.isInbound()) {
            root.put("deserializerType", format);
            root.set("channelEventKeyDetection", detectionNode(
                    definition.eventKeyDetectionMode(), definition.eventKeyDetectionValue(),
                    definition.eventKey()));
            if (definition.tenantDetectionMode() != null) {
                root.set("channelEventTenantIdDetection", detectionNode(
                        definition.tenantDetectionMode(), definition.tenantDetectionValue(),
                        definition.effectiveTenant()));
            }
        } else {
            root.put("serializerType", format);
        }
        switch (definition.type() == null ? "" : definition.type()) {
            case ChannelTypes.KAFKA -> {
                if (definition.isInbound()) {
                    root.putArray("topics").add(definition.destination());
                    putIfPresent(root, "groupId", definition.option("groupId"));
                    putIfPresent(root, "concurrency", definition.option("concurrency"));
                    putIfPresent(root, "clientIdPrefix", definition.option("clientIdPrefix"));
                } else {
                    root.put("topic", definition.destination());
                }
            }
            case ChannelTypes.RABBITMQ -> {
                if (definition.isInbound()) {
                    root.putArray("queues").add(definition.destination());
                    putIfPresent(root, "concurrency", definition.option("concurrency"));
                } else {
                    putIfPresent(root, "exchange", definition.option("exchange"));
                    root.put("routingKey", definition.option("routingKey") == null
                            ? definition.destination() : definition.option("routingKey"));
                }
            }
            case ChannelTypes.JMS -> {
                root.put("destination", definition.destination());
                if (definition.isInbound()) {
                    putIfPresent(root, "concurrency", definition.option("concurrency"));
                    putIfPresent(root, "selector", definition.option("selector"));
                }
            }
            default -> {
                // internal/rest: destination kept for export/inspection only
                if (definition.destination() != null) {
                    root.put("destination", definition.destination());
                }
            }
        }
        return write(root);
    }

    /** RabbitMQ is "rabbit" in the OSS channel JSON. */
    private String engineChannelType(String type) {
        return ChannelTypes.RABBITMQ.equals(type) ? "rabbit" : type;
    }

    private ObjectNode detectionNode(String mode, String value, String fallbackFixed) {
        ObjectNode node = objectMapper.createObjectNode();
        String effectiveMode = mode == null || mode.isBlank()
                ? ChannelTypes.DETECT_FIXED : mode;
        String effectiveValue = value == null || value.isBlank() ? fallbackFixed : value;
        switch (effectiveMode) {
            case ChannelTypes.DETECT_JSON_FIELD -> node.put("jsonField", effectiveValue);
            case ChannelTypes.DETECT_JSON_POINTER ->
                    node.put("jsonPointerExpression", effectiveValue);
            case ChannelTypes.DETECT_XPATH -> node.put("xmlXPathExpression", effectiveValue);
            case ChannelTypes.DETECT_EXPRESSION ->
                    node.put("delegateExpression", effectiveValue);
            default -> node.put("fixedValue", effectiveValue);
        }
        return node;
    }

    private void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private String write(ObjectNode node) {
        return objectMapper.writeValueAsString(node);
    }
}
