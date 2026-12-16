package com.example.spike.eventregistry.external;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.engine.BrokerProperties;
import org.springframework.stereotype.Service;

/**
 * Outbound dispatch + connection test for EVT-06/07 external channels
 * (SQS/SNS/Email/Camel). Honest states only: a disabled type or a
 * config-only Camel component (FTP/SFTP/Azure) reports BLOCKED / throws a
 * clear error instead of pretending delivery. Inbound polling lives in
 * {@link ChannelPollService}.
 */
@Service
public class ExternalChannelService {

    private final BrokerProperties properties;
    private final AwsChannelClient awsClient;
    private final EmailTransport emailTransport;
    private final CamelChannelRuntime camelRuntime;

    public ExternalChannelService(BrokerProperties properties,
                                  AwsChannelClient awsClient,
                                  EmailTransport emailTransport,
                                  CamelChannelRuntime camelRuntime) {
        this.properties = properties;
        this.awsClient = awsClient;
        this.emailTransport = emailTransport;
        this.camelRuntime = camelRuntime;
    }

    public boolean isEnabled(ChannelDefinition channel) {
        return properties.isEnabled(channel.type());
    }

    public boolean isConfigOnly(ChannelDefinition channel) {
        return ChannelTypes.CAMEL.equals(channel.type())
                && camelRuntime.isConfigOnly(channel);
    }

    /** Why this channel cannot run live right now, or null when it can. */
    public String blockedReason(ChannelDefinition channel) {
        if (isConfigOnly(channel)) {
            return "Camel component " + channel.option("component")
                    + " is config-only in this subset (File/SQL run for real)";
        }
        if (!isEnabled(channel)) {
            return "Channel type " + channel.type() + " is disabled server-side "
                    + "(CONFIG_ONLY); set " + properties.enableProperty(channel.type())
                    + "=true and restart";
        }
        return null;
    }

    /**
     * Sends one event through an outbound external channel; returns a detail
     * string (message id / file path / ...) for the audit trail. Throws when
     * blocked or when the adapter fails — the caller audits FAILED.
     */
    public String send(ChannelDefinition channel, String eventKey, String bodyJson,
                       Map<String, Object> payload, String dedupKey) {
        String blocked = blockedReason(channel);
        if (blocked != null) {
            throw new IllegalStateException(blocked);
        }
        Map<String, String> attributes = scalarAttributes(payload);
        return switch (channel.type()) {
            case ChannelTypes.SQS -> "SQS messageId="
                    + awsClient.sendSqs(channel, eventKey, bodyJson, attributes, dedupKey);
            case ChannelTypes.SNS -> "SNS messageId="
                    + awsClient.publishSns(channel, eventKey, bodyJson, attributes, dedupKey);
            case ChannelTypes.EMAIL -> emailTransport.send(channel,
                    firstNonBlank(channel.option("subject"), eventKey), bodyJson);
            case ChannelTypes.CAMEL ->
                    camelRuntime.sendOutbound(channel, eventKey, bodyJson, payload);
            default -> throw new IllegalStateException(
                    "Not an external channel type: " + channel.type());
        };
    }

    /** Honest connection test: BLOCKED when disabled/config-only, else real. */
    public Map<String, Object> testConnection(ChannelDefinition channel) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("channelKey", channel.key());
        result.put("type", channel.type());
        result.put("direction", channel.direction());
        result.put("engineStatus", channel.engineStatus());
        String blocked = blockedReason(channel);
        if (blocked != null) {
            result.put("status", "BLOCKED");
            result.put("detail", blocked);
            return result;
        }
        try {
            String detail = switch (channel.type()) {
                case ChannelTypes.SQS, ChannelTypes.SNS -> awsClient.testConnection(channel);
                case ChannelTypes.EMAIL -> emailTransport.testConnection(channel);
                case ChannelTypes.CAMEL -> camelRuntime.testConnection(channel);
                default -> throw new IllegalStateException(
                        "Not an external channel type: " + channel.type());
            };
            result.put("status", "OK");
            result.put("detail", detail);
        } catch (RuntimeException e) {
            result.put("status", "FAILED");
            result.put("detail", e.getMessage());
        }
        return result;
    }

    private Map<String, String> scalarAttributes(Map<String, Object> payload) {
        Map<String, String> attributes = new LinkedHashMap<>();
        if (payload != null) {
            payload.forEach((name, value) -> {
                if (value instanceof String || value instanceof Number
                        || value instanceof Boolean) {
                    attributes.put(name, String.valueOf(value));
                }
            });
        }
        return attributes;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
