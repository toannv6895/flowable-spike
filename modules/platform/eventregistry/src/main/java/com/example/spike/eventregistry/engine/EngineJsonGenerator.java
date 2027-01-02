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
            // Q5 tenant isolation: always pin tenant detection. Without
            // it the engine event tenant is blank and broker inbound
            // audit/correlation fall back to the default tenant.
            // detectionNode defaults to fixedValue=channel tenant;
            // an explicit jsonField/jsonPointer mode still wins.
            root.set("channelEventTenantIdDetection", detectionNode(
                    definition.tenantDetectionMode(), definition.tenantDetectionValue(),
                    definition.effectiveTenant()));
        } else {
            root.put("serializerType", format);
        }
        switch (definition.type() == null ? "" : definition.type()) {
            case ChannelTypes.KAFKA -> kafkaJson(root, definition);
            case ChannelTypes.RABBITMQ -> rabbitJson(root, definition);
            case ChannelTypes.JMS -> jmsJson(root, definition);
            case ChannelTypes.SQS, ChannelTypes.SNS, ChannelTypes.EMAIL,
                    ChannelTypes.CAMEL -> externalJson(root, definition);
            default -> {
                // internal/rest: destination kept for export/inspection only
                if (definition.destination() != null) {
                    root.put("destination", definition.destination());
                }
            }
        }
        return write(root);
    }

    private void kafkaJson(ObjectNode root, ChannelDefinition definition) {
        if (!definition.isInbound()) {
            root.put("topic", definition.destination());
            ObjectNode recordKey = objectMapper.createObjectNode();
            putIfPresent(recordKey, "fixedValue", definition.option("recordKeyFixed"));
            putIfPresent(recordKey, "eventField", definition.option("recordKeyField"));
            putIfPresent(recordKey, "delegateExpression",
                    definition.option("recordKeyExpression"));
            if (!recordKey.isEmpty()) {
                root.set("recordKey", recordKey);
            }
            ObjectNode partition = objectMapper.createObjectNode();
            putIfPresent(partition, "eventField", definition.option("partitionField"));
            putIfPresent(partition, "roundRobin", definition.option("partitionRoundRobin"));
            putIfPresent(partition, "delegateExpression",
                    definition.option("partitionExpression"));
            if (!partition.isEmpty()) {
                root.set("partition", partition);
            }
            return;
        }
        if (definition.destination() != null && !definition.destination().isBlank()) {
            ArrayNode topics = root.putArray("topics");
            for (String topic : definition.destination().split(",")) {
                if (!topic.isBlank()) {
                    topics.add(topic.trim());
                }
            }
        }
        putIfPresent(root, "topicPattern", definition.option("topicPattern"));
        // Enterprise default: consumer group is channel key + tenant.
        root.put("groupId", definition.option("groupId") == null
                ? definition.key() + "-" + definition.effectiveTenant()
                : definition.option("groupId"));
        putIfPresent(root, "concurrency", definition.option("concurrency"));
        putIfPresent(root, "clientIdPrefix", definition.option("clientIdPrefix"));
        putIfPresent(root, "partitionOutputName", definition.option("partitionOutputName"));
        putIfPresent(root, "offsetOutputName", definition.option("offsetOutputName"));
        putIfPresent(root, "topicOutputName", definition.option("topicOutputName"));
        ArrayNode customProperties = null;
        for (var entry : definition.safeOptions().entrySet()) {
            if (entry.getKey().startsWith("custom.") && entry.getValue() != null) {
                if (customProperties == null) {
                    customProperties = root.putArray("customProperties");
                }
                ObjectNode property = customProperties.addObject();
                property.put("name", entry.getKey().substring("custom.".length()));
                property.put("value", entry.getValue());
            }
        }
        ObjectNode retry = objectMapper.createObjectNode();
        putIfPresent(retry, "attempts", definition.option("retryAttempts"));
        putIfPresent(retry, "dltTopicSuffix",
                firstPresent(definition, "deadLetterTopicSuffix", "dltTopicSuffix"));
        putIfPresent(retry, "retryTopicSuffix", definition.option("retryTopicSuffix"));
        putIfPresent(retry, "fixedDelayTopicStrategy",
                definition.option("fixedDelayTopicStrategy"));
        putIfPresent(retry, "topicSuffixingStrategy",
                definition.option("topicSuffixingStrategy"));
        putIfPresent(retry, "autoCreateTopics", definition.option("autoCreateTopics"));
        putIfPresent(retry, "numPartitions", definition.option("retryNumPartitions"));
        putIfPresent(retry, "replicationFactor",
                definition.option("retryReplicationFactor"));
        ObjectNode backOff = objectMapper.createObjectNode();
        putIfPresent(backOff, "delay", definition.option("retryBackoffDelay"));
        putIfPresent(backOff, "maxDelay", definition.option("retryBackoffMaxDelay"));
        putIfPresent(backOff, "multiplier", definition.option("retryBackoffMultiplier"));
        putIfPresent(backOff, "random", definition.option("retryBackoffRandom"));
        if (!backOff.isEmpty()) {
            retry.set("nonBlockingBackOff", backOff);
        }
        if (!retry.isEmpty()) {
            root.set("retry", retry);
        }
    }

    private void rabbitJson(ObjectNode root, ChannelDefinition definition) {
        if (definition.isInbound()) {
            ArrayNode queues = root.putArray("queues");
            for (String queue : definition.destination().split(",")) {
                if (!queue.isBlank()) {
                    queues.add(queue.trim());
                }
            }
            putIfPresent(root, "concurrency", definition.option("concurrency"));
            putIfPresent(root, "priority", definition.option("priority"));
            putIfPresent(root, "ackMode", definition.option("ackMode"));
            // Lets the OSS processor resolve our RabbitAdmin so the listener
            // container auto-declares the queues on startup.
            root.put("admin", definition.option("admin") == null
                    ? "rabbitAdmin" : definition.option("admin"));
            if ("true".equalsIgnoreCase(definition.option("exclusive"))) {
                root.put("exclusive", true);
            }
        } else {
            putIfPresent(root, "exchange", definition.option("exchange"));
            root.put("routingKey", definition.option("routingKey") == null
                    ? definition.destination() : definition.option("routingKey"));
        }
    }

    private void jmsJson(ObjectNode root, ChannelDefinition definition) {
        root.put("destination", definition.destination());
        if (definition.isInbound()) {
            putIfPresent(root, "concurrency", definition.option("concurrency"));
            putIfPresent(root, "selector", definition.option("selector"));
            putIfPresent(root, "subscription", definition.option("subscription"));
        }
    }

    /**
     * EVT-06/07 export JSON: destination + options as configured. Secret
     * options are secret:// references by validator rule, never values, so
     * exporting them leaks nothing.
     */
    private void externalJson(ObjectNode root, ChannelDefinition definition) {
        putIfPresent(root, "destination", definition.destination());
        ObjectNode options = objectMapper.createObjectNode();
        definition.safeOptions().forEach((name, value) -> {
            if (value != null && !value.isBlank()) {
                options.put(name, value);
            }
        });
        if (!options.isEmpty()) {
            root.set("options", options);
        }
    }

    private String firstPresent(ChannelDefinition definition, String... names) {
        for (String name : names) {
            String value = definition.option(name);
            if (value != null) {
                return value;
            }
        }
        return null;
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
