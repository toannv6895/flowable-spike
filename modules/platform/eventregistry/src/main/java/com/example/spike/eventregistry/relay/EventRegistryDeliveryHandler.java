package com.example.spike.eventregistry.relay;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.eventregistry.api.EventRegistryException;
import com.example.spike.eventregistry.application.EventRuntimeService;

/**
 * Bridges outbox deliveries to the Event Registry runtime
 * (design slice B: {@code eventRegistry} + {@code processSignal}
 * consumers). Consumer-key convention:
 * {@code eventRegistry:<channelKey>} (same for processSignal, whose
 * channel is the internal inbound channel carrying the signal).
 * Inbound channels publish into the engine (correlation/start/catch
 * subscriptions match for real); outbound channels send through
 * their transport. The outbox {@code event_type} is the event key.
 *
 * <p>Dedup (QA F8, declared honestly): the publish is wrapped in
 * {@link EventInbox#processOnce} so concurrent/redelivered copies of
 * the same event cannot both publish from this system, and
 * {@code dedupKey = eventId} makes the runtime return the original
 * audit row instead of delivering again after a crash between
 * publish and mark-SENT. The engine/external receiver hop itself is
 * outside the inbox transaction: delivery to that hop is
 * at-least-once and the receiver must dedup on {@code eventId}
 * (carried in the payload envelope fields below).
 *
 * <p>Event key: the channel declares which event it carries, so
 * the runtime is called with no event-key override. The outbox
 * {@code event_type} (record.transitioned, ...) is not an event
 * definition key and must not be passed as one; it stays available
 * in the payload envelope.
 *
 * <p>Payload mapping: envelope fields ({@code eventId},
 * {@code eventType}, {@code aggregateId}, {@code correlationId},
 * {@code causationId}, {@code executionId}, {@code aggregateVersion},
 * {@code occurredAt}) are merged under the event payload — payload
 * fields win on a name clash, envelope ids stay available for
 * correlation definitions that declare them.
 */
@Component
public class EventRegistryDeliveryHandler implements EventDeliveryHandler {

    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() {
            };

    private final EventRuntimeService runtime;
    private final EventInbox inbox;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public EventRegistryDeliveryHandler(EventRuntimeService runtime,
                                        EventInbox inbox) {
        this.runtime = runtime;
        this.inbox = inbox;
    }

    @Override
    public String consumerKind() {
        return RelayConstants.KIND_EVENT_REGISTRY;
    }

    @Override
    public void handle(DeliveryContext delivery) {
        String channelKey = channelKey(delivery);
        Map<String, Object> payload = payload(delivery);
        inbox.processOnce(delivery.tenantId(), delivery.consumerKey(),
                delivery.eventId(), () -> publish(delivery, channelKey,
                        payload));
    }

    private String publish(DeliveryContext delivery, String channelKey,
                           Map<String, Object> payload) {
        EventRuntimeService.PublishResult result;
        try {
            result = runtime.publishInbound(delivery.tenantId(), channelKey,
                    null, payload,
                    delivery.eventId().toString(),
                    RelayConstants.SOURCE_RELAY);
        } catch (EventRegistryException e) {
            if ("CHANNEL_NOT_INBOUND".equals(e.getErrorCode())) {
                // Outbound channel consumer: send through its
                // transport instead (webhook/broker/internal).
                result = sendOutbound(delivery, channelKey, payload);
            } else {
                // Channel/event/payload configuration problems do not
                // heal by retrying: DLQ for ops, replay after fixing.
                throw new DeliveryFailure.Permanent(
                        e.getErrorCode() + ": " + e.getMessage(), e);
            }
        }
        if (result.duplicate()) {
            // Already delivered before a crash/replay: success.
            return "audit:" + result.auditId();
        }
        if (result.error() != null) {
            throw new DeliveryFailure.Transient(
                    "event registry publish failed: " + result.error());
        }
        return "audit:" + result.auditId();
    }

    private EventRuntimeService.PublishResult sendOutbound(
            DeliveryContext delivery, String channelKey,
            Map<String, Object> payload) {
        try {
            return runtime.sendOutbound(delivery.tenantId(), channelKey,
                    null, payload,
                    delivery.eventId().toString(),
                    RelayConstants.SOURCE_RELAY);
        } catch (EventRegistryException e) {
            throw new DeliveryFailure.Permanent(
                    e.getErrorCode() + ": " + e.getMessage(), e);
        }
    }

    private String channelKey(DeliveryContext delivery) {
        String key = delivery.consumerKey();
        int separator = key.indexOf(':');
        if (separator < 0 || separator == key.length() - 1) {
            throw new DeliveryFailure.Permanent(
                    "consumer_key must be eventRegistry:<channelKey>,"
                            + " got " + key);
        }
        return key.substring(separator + 1);
    }

    private Map<String, Object> payload(DeliveryContext delivery) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", delivery.eventId().toString());
        payload.put("eventType", delivery.eventType());
        if (delivery.aggregateId() != null) {
            payload.put("aggregateId", delivery.aggregateId().toString());
        }
        if (delivery.aggregateTypeKey() != null) {
            payload.put("aggregateTypeKey", delivery.aggregateTypeKey());
        }
        if (delivery.aggregateVersion() != null) {
            payload.put("aggregateVersion", delivery.aggregateVersion());
        }
        payload.put("correlationId",
                delivery.correlationId().toString());
        if (delivery.causationId() != null) {
            payload.put("causationId", delivery.causationId().toString());
        }
        if (delivery.executionId() != null) {
            payload.put("executionId", delivery.executionId().toString());
        }
        payload.put("occurredAt", delivery.occurredAt().toString());
        try {
            Map<String, Object> body = objectMapper.readValue(
                    delivery.payloadJson(), MAP_TYPE);
            if (body != null) {
                payload.putAll(body);
            }
        } catch (RuntimeException e) {
            throw new DeliveryFailure.Permanent(
                    "event payload is not a JSON object", e);
        }
        return payload;
    }
}
