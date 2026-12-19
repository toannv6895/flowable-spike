package com.example.spike.eventregistry.engine;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.infrastructure.persistence.ChannelDefinitionRepository;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditEntity;
import com.example.spike.eventregistry.application.EventAuditWriter;
import tools.jackson.databind.ObjectMapper;
import org.flowable.eventregistry.api.EventRegistry;
import org.flowable.eventregistry.api.EventRegistryEvent;
import org.flowable.eventregistry.api.EventRegistryEventConsumer;
import org.flowable.eventregistry.api.EventRegistryProcessingInfo;
import org.flowable.eventregistry.api.runtime.EventInstance;
import org.flowable.eventregistry.api.runtime.EventPayloadInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Audits events that arrive through a real broker listener (Kafka/RabbitMQ/
 * JMS processors call the engine directly, bypassing EventRuntimeService).
 * Our own internal/webhook publishes set a thread-local suppression marker
 * because they already write their audit row; broker listener threads do
 * not, so each broker-delivered event gets one RECEIVED audit row here.
 * Pipeline failures before this point surface as listener errors / retry /
 * dead-letter on the broker side and are not audited here.
 */
@Component
public class BrokerInboundAuditConsumer implements EventRegistryEventConsumer {

    private static final Logger LOG = LoggerFactory.getLogger(BrokerInboundAuditConsumer.class);
    private static final ThreadLocal<Boolean> SUPPRESSED = new ThreadLocal<>();

    private final EventAuditWriter auditWriter;
    private final ChannelDefinitionRepository channelRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BrokerInboundAuditConsumer(EventRegistry eventRegistry,
                                      EventAuditWriter auditWriter,
                                      ChannelDefinitionRepository channelRepository) {
        this.auditWriter = auditWriter;
        this.channelRepository = channelRepository;
        eventRegistry.registerEventRegistryEventConsumer(this);
    }

    /** Runs {@code action} without broker audit (our own publish already audits). */
    public static void runSuppressed(Runnable action) {
        SUPPRESSED.set(Boolean.TRUE);
        try {
            action.run();
        } finally {
            SUPPRESSED.remove();
        }
    }

    @Override
    public String getConsumerKey() {
        return "spike-broker-inbound-audit";
    }

    @Override
    public EventRegistryProcessingInfo eventReceived(EventRegistryEvent event) {
        EventRegistryProcessingInfo info = new EventRegistryProcessingInfo();
        if (Boolean.TRUE.equals(SUPPRESSED.get())
                || !(event.getEventObject() instanceof EventInstance instance)) {
            return info;
        }
        try {
            String tenant = instance.getTenantId() == null || instance.getTenantId().isBlank()
                    ? EventDefaults.DEFAULT_TENANT : instance.getTenantId();
            Map<String, Object> payload = new LinkedHashMap<>();
            Map<String, Object> correlation = new LinkedHashMap<>();
            collect(instance.getPayloadInstances(), payload);
            collect(instance.getHeaderInstances(), payload);
            collect(instance.getCorrelationParameterInstances(), correlation);
            payload.putAll(correlation);
            // Dual-write: silo row + unified/Quickwit mirror.
            auditWriter.record(new EventAuditEntity(tenant, instance.getEventKey(),
                    channelKeyFor(tenant, instance.getEventKey()), ChannelTypes.INBOUND,
                    EventAuditEntity.STATUS_RECEIVED, toJson(correlation), toJson(payload),
                    null, "broker", null));
        } catch (RuntimeException e) {
            // Audit must never break event delivery to BPMN/CMMN consumers.
            LOG.warn("Broker inbound audit failed for {}: {}",
                    instance.getEventKey(), e.getMessage());
        }
        return info;
    }

    private void collect(Iterable<EventPayloadInstance> instances, Map<String, Object> target) {
        if (instances == null) {
            return;
        }
        instances.forEach(instance -> target.put(instance.getDefinitionName(),
                instance.getValue()));
    }

    /** Best-effort channel lookup: latest inbound broker channel carrying this event. */
    private String channelKeyFor(String tenant, String eventKey) {
        try {
            return channelRepository.findByTenantIdOrderByChannelKeyAscVersionDesc(tenant)
                    .stream()
                    .filter(entity -> entity.getDefinitionJson() != null
                            && entity.getDefinitionJson().contains("\"" + eventKey + "\""))
                    .map(entity -> entity.getChannelKey())
                    .findFirst()
                    .orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String toJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (RuntimeException e) {
            return String.valueOf(value);
        }
    }
}
