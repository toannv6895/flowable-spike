package com.example.spike.eventregistry.application;

import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.api.EventRegistryException;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.domain.PayloadTypes;
import com.example.spike.eventregistry.domain.ProblemIds;
import com.example.spike.eventregistry.api.ValidationProblem;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditEntity;
import com.example.spike.eventregistry.engine.BrokerConnectionTester;
import com.example.spike.eventregistry.engine.BrokerInboundAuditConsumer;
import com.example.spike.eventregistry.engine.BrokerProperties;
import com.example.spike.eventregistry.engine.InternalChannelRegistrar;
import com.example.spike.eventregistry.external.ExternalChannelService;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditRepository;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.eventregistry.api.EventRegistry;
import org.flowable.eventregistry.api.EventRepositoryService;
import org.flowable.eventregistry.model.ChannelEventKeyDetection;
import org.flowable.eventregistry.model.ChannelEventTenantIdDetection;
import org.flowable.eventregistry.impl.runtime.EventInstanceImpl;
import org.flowable.eventregistry.impl.runtime.EventPayloadInstanceImpl;
import org.flowable.eventregistry.model.ChannelModel;
import org.flowable.eventregistry.model.EventModel;
import org.flowable.eventregistry.model.InboundChannelModel;
import org.flowable.eventregistry.model.OutboundChannelModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Runtime pipeline (EVT-02/EVT-05): publish into an inbound channel
 * (internal or REST webhook after auth), send through an outbound channel
 * (internal delivery or real REST webhook), audit every event instance and
 * de-duplicate on an optional dedup key. Inbound delivery goes through the
 * OSS Event Registry engine so BPMN/CMMN correlation subscriptions match
 * for real.
 */
@Service
public class EventRuntimeService {

    public record PublishResult(Long auditId, String eventKey, String channelKey, String direction,
                                String status, boolean duplicate,
                                Map<String, Object> correlationValues, String error) {
    }

    public record AuditView(Long id, String tenantId, String eventKey, String channelKey,
                            String direction, String status, String correlationValuesJson,
                            String payloadJson, String dedupKey, String source, String error,
                            String createdAt) {
    }

    private final EventDefinitionService eventService;
    private final ChannelDefinitionService channelService;
    private final EventAuditRepository auditRepository;
    private final EventAuditWriter auditWriter;
    private final WebhookAuthenticator authenticator;
    private final WebhookTransport webhookTransport;
    private final EgressGuard egressGuard;
    private final EventRegistry eventRegistry;
    private final EventRepositoryService eventRepositoryService;
    private final InternalChannelRegistrar channelRegistrar;
    private final BrokerProperties brokerProperties;
    private final BrokerConnectionTester brokerConnectionTester;
    private final ExternalChannelService externalChannelService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    // Fixed stripe locks making dedup check + deliver + audit atomic per
    // dedup key within this instance (W3-CHAN-2); a fixed stripe table
    // keeps memory bounded however many distinct keys arrive. Multi-
    // instance deployments still need a DB unique constraint on
    // (tenant, channel, dedup_key).
    private static final int DEDUP_LOCK_STRIPES = 64;
    private final Object[] dedupLocks = new Object[DEDUP_LOCK_STRIPES];

    {
        for (int i = 0; i < DEDUP_LOCK_STRIPES; i++) {
            dedupLocks[i] = new Object();
        }
    }

    private PublishResult withDedupLock(String tenant, String channelKey, String direction,
                                        String dedupKey,
                                        java.util.function.Supplier<PublishResult> action) {
        if (dedupKey == null || dedupKey.isBlank()) {
            return action.get();
        }
        String lockKey = tenant + "|" + channelKey + "|" + direction + "|" + dedupKey;
        Object lock = dedupLocks[Math.floorMod(lockKey.hashCode(), DEDUP_LOCK_STRIPES)];
        synchronized (lock) {
            return action.get();
        }
    }

    @Autowired
    public EventRuntimeService(EventDefinitionService eventService,
                               ChannelDefinitionService channelService,
                               EventAuditRepository auditRepository,
                               EventAuditWriter auditWriter,
                               WebhookAuthenticator authenticator,
                               WebhookTransport webhookTransport,
                               EventRegistry eventRegistry,
                               EventRepositoryService eventRepositoryService,
                               InternalChannelRegistrar channelRegistrar,
                               BrokerProperties brokerProperties,
                               BrokerConnectionTester brokerConnectionTester,
                               ExternalChannelService externalChannelService,
                               EgressGuard egressGuard) {
        this.eventService = eventService;
        this.channelService = channelService;
        this.auditRepository = auditRepository;
        this.auditWriter = auditWriter;
        this.authenticator = authenticator;
        this.webhookTransport = webhookTransport;
        this.eventRegistry = eventRegistry;
        this.eventRepositoryService = eventRepositoryService;
        this.channelRegistrar = channelRegistrar;
        this.brokerProperties = brokerProperties;
        this.brokerConnectionTester = brokerConnectionTester;
        this.externalChannelService = externalChannelService;
        this.egressGuard = egressGuard;
    }

    public EventRuntimeService(EventDefinitionService eventService,
                               ChannelDefinitionService channelService,
                               EventAuditRepository auditRepository,
                               EventAuditWriter auditWriter,
                               WebhookAuthenticator authenticator,
                               WebhookTransport webhookTransport,
                               EventRegistry eventRegistry,
                               EventRepositoryService eventRepositoryService,
                               InternalChannelRegistrar channelRegistrar,
                               BrokerProperties brokerProperties,
                               BrokerConnectionTester brokerConnectionTester,
                               ExternalChannelService externalChannelService) {
        this(eventService, channelService, auditRepository, auditWriter,
                authenticator, webhookTransport, eventRegistry,
                eventRepositoryService, channelRegistrar, brokerProperties,
                brokerConnectionTester, externalChannelService,
                new EgressGuard(EgressGuard.defaultResolver()));
    }

    /** Test/internal publish into an inbound channel (management API, permission-checked). */
    public PublishResult publishInbound(String tenant, String channelKey, String eventKeyOverride,
                                        Map<String, Object> payload, String dedupKey, String source) {
        ChannelDefinition channel = channelService.getRequired(tenant, channelKey, null);
        if (!channel.isInbound()) {
            throw new EventRegistryException(ErrorCodes.CHANNEL_NOT_INBOUND, 400,
                    "Channel " + channelKey + " is not inbound");
        }
        return deliverInbound(tenant, channel, eventKeyOverride, payload, dedupKey, source);
    }

    /** Inbound REST webhook: authenticate first, then run the same pipeline. */
    public PublishResult receiveWebhook(String tenant, String channelKey, String authHeaderValue,
                                        String rawBody, String dedupKey) {
        ChannelDefinition channel = channelService.getRequired(tenant, channelKey, null);
        if (!channel.isInbound() || !ChannelTypes.REST.equals(channel.type())) {
            throw new EventRegistryException(ErrorCodes.CHANNEL_NOT_INBOUND, 400,
                    "Channel " + channelKey + " is not an inbound REST channel");
        }
        var auth = authenticator.authenticate(channel, authHeaderValue, rawBody);
        if (!auth.ok()) {
            audit(tenant, channel.eventKey(), channelKey, ChannelTypes.INBOUND,
                    EventAuditEntity.STATUS_REJECTED, Map.of(), rawBody, dedupKey, "webhook",
                    auth.detail());
            throw new EventRegistryException(ErrorCodes.WEBHOOK_UNAUTHORIZED, 401,
                    "Webhook authentication failed: " + auth.detail());
        }
        Map<String, Object> payload = parseRawPayload(channel, rawBody);
        String detectedEventKey = detect(channel.eventKeyDetectionMode(),
                channel.eventKeyDetectionValue(), payload, channel.eventKey());
        String detectedTenant = detect(channel.tenantDetectionMode(),
                channel.tenantDetectionValue(), payload, tenant);
        if (!tenant.equals(detectedTenant)) {
            audit(tenant, detectedEventKey, channelKey, ChannelTypes.INBOUND,
                    EventAuditEntity.STATUS_REJECTED, Map.of(), rawBody, dedupKey, "webhook",
                    "tenant detection mismatch: " + detectedTenant);
            throw new EventRegistryException(ErrorCodes.WEBHOOK_UNAUTHORIZED, 401,
                    "Tenant detection mismatch for channel " + channelKey);
        }
        return deliverInbound(tenant, channel, detectedEventKey, payload, dedupKey, "webhook");
    }

    /** Send through an outbound channel: internal delivery or real REST webhook. */
    // AG-1 BLOCKED (operational timeout): outbound channel sends are
    // not yet registered with OperationalTimeoutService. Unlike the
    // Service Registry execution contract, this path has duplicate/
    // dedup semantics (a duplicate returns without sending) and
    // per-channel result statuses instead of exceptions, and there
    // is no per-channel timeout configuration; wrapping it as-is
    // would register timeouts for sends that never happened. The
    // event contract (OperationalTimeoutEvents + dead-letter
    // listener) is the seam to wire once channel timeout config and
    // duplicate handling are designed.
    public PublishResult sendOutbound(String tenant, String channelKey, String eventKeyOverride,
                                      Map<String, Object> payload, String dedupKey, String source) {
        return withDedupLock(tenant, channelKey, ChannelTypes.OUTBOUND, dedupKey,
                () -> sendOutboundLocked(tenant, channelKey, eventKeyOverride, payload, dedupKey, source));
    }

    private PublishResult sendOutboundLocked(String tenant, String channelKey, String eventKeyOverride,
                                      Map<String, Object> payload, String dedupKey, String source) {
        ChannelDefinition channel = channelService.getRequired(tenant, channelKey, null);
        if (channel.isInbound()) {
            throw new EventRegistryException(ErrorCodes.CHANNEL_NOT_OUTBOUND, 400,
                    "Channel " + channelKey + " is not outbound");
        }
        String eventKey = firstNonBlank(eventKeyOverride, channel.eventKey());
        EventDefinition event = eventService.getRequired(tenant, eventKey, null);
        Map<String, Object> effectivePayload = applyPayloadMappings(channel, payload);
        validatePayload(event, effectivePayload);
        Map<String, Object> correlation = correlationValues(event, effectivePayload);

        PublishResult duplicate = duplicateResult(tenant, channelKey, eventKey,
                ChannelTypes.OUTBOUND, dedupKey, correlation);
        if (duplicate != null) {
            return duplicate;
        }

        if (ChannelTypes.INTERNAL.equals(channel.type())) {
            // Internal outbound delivers to the same engine consumers an
            // inbound internal channel would reach (start/catch/boundary).
            deliverToEngine(tenant, channel, eventKey, effectivePayload);
            EventAuditEntity row = audit(tenant, eventKey, channelKey, ChannelTypes.OUTBOUND,
                    EventAuditEntity.STATUS_SENT, correlation, toJson(effectivePayload),
                    dedupKey, source, null);
            return result(row, false, correlation, null);
        }
        if (ChannelTypes.REST.equals(channel.type())) {
            return sendWebhook(tenant, channel, eventKey, effectivePayload, correlation,
                    dedupKey, source);
        }
        if (ChannelTypes.EXTERNAL.contains(channel.type())) {
            return sendExternal(tenant, channel, eventKey, effectivePayload, correlation,
                    dedupKey, source);
        }
        return sendBroker(tenant, channel, event, eventKey, effectivePayload, correlation,
                dedupKey, source);
    }

    /**
     * Sends through an EVT-06/07 external outbound channel (SQS/SNS/Email/
     * Camel File/SQL). Audit SENT carries the adapter detail (message id,
     * file path); disabled/config-only channels audit FAILED with the exact
     * property/component reason — never a fake SENT.
     */
    private PublishResult sendExternal(String tenant, ChannelDefinition channel,
                                       String eventKey, Map<String, Object> payload,
                                       Map<String, Object> correlation,
                                       String dedupKey, String source) {
        try {
            String detail = externalChannelService.send(channel, eventKey,
                    toJson(payload), payload, dedupKey);
            EventAuditEntity row = audit(tenant, eventKey, channel.key(),
                    ChannelTypes.OUTBOUND, EventAuditEntity.STATUS_SENT, correlation,
                    toJson(payload), dedupKey, source, detail);
            return result(row, false, correlation, null);
        } catch (RuntimeException e) {
            EventAuditEntity row = audit(tenant, eventKey, channel.key(),
                    ChannelTypes.OUTBOUND, EventAuditEntity.STATUS_FAILED, correlation,
                    toJson(payload), dedupKey, source,
                    "External send failed: " + e.getMessage());
            return result(row, false, correlation, row.getErrorMessage());
        }
    }

    /**
     * Inbound message from an external adapter (SQS poll, IMAP fetch, Camel
     * file): raw JSON/XML body through the same detection + pipeline +
     * audit/dedup path as a webhook, without webhook auth (the adapter's
     * own credentials authenticated the source).
     */
    public PublishResult receiveExternalRaw(String tenant, ChannelDefinition channel,
                                            String rawBody, String dedupKey,
                                            String source) {
        Map<String, Object> payload = parseRawPayload(channel, rawBody);
        return receiveExternalMap(tenant, channel, payload, dedupKey, source);
    }

    /**
     * Inbound structured payload from an external adapter (Camel SQL row,
     * non-JSON email). Keys are matched to event fields case-insensitively
     * so SQL column casing (LOANID) still maps to loanId.
     */
    public PublishResult receiveExternalMap(String tenant, ChannelDefinition channel,
                                            Map<String, Object> payload, String dedupKey,
                                            String source) {
        String detectedEventKey = detect(channel.eventKeyDetectionMode(),
                channel.eventKeyDetectionValue(), payload, channel.eventKey());
        String detectedTenant = detect(channel.tenantDetectionMode(),
                channel.tenantDetectionValue(), payload, tenant);
        if (!tenant.equals(detectedTenant)) {
            EventAuditEntity row = audit(tenant, detectedEventKey, channel.key(),
                    ChannelTypes.INBOUND, EventAuditEntity.STATUS_REJECTED, Map.of(),
                    toJson(payload), dedupKey, source,
                    "tenant detection mismatch: " + detectedTenant);
            return result(row, false, Map.of(), row.getErrorMessage());
        }
        Map<String, Object> normalized = normalizeFieldCasing(tenant, detectedEventKey,
                payload);
        return deliverInbound(tenant, channel, detectedEventKey, normalized, dedupKey,
                source);
    }

    private Map<String, Object> normalizeFieldCasing(String tenant, String eventKey,
                                                     Map<String, Object> payload) {
        if (eventKey == null || payload == null) {
            return payload == null ? Map.of() : payload;
        }
        EventDefinition event;
        try {
            event = eventService.getRequired(tenant, eventKey, null);
        } catch (RuntimeException e) {
            return payload; // deliverInbound reports the unknown event honestly
        }
        Map<String, Object> normalized = new LinkedHashMap<>(payload);
        for (PayloadField field : event.safeFields()) {
            if (!normalized.containsKey(field.name())) {
                payload.forEach((key, value) -> {
                    if (key.equalsIgnoreCase(field.name())) {
                        normalized.put(field.name(), value);
                    }
                });
            }
        }
        return normalized;
    }

    /**
     * Sends through a deployed broker outbound channel via the OSS engine
     * outbound pipeline (serializer -> adapter). Audit SENT means the event
     * was handed to the broker adapter; Kafka/Rabbit publisher confirms are
     * asynchronous and logged by the template callbacks.
     */
    private PublishResult sendBroker(String tenant, ChannelDefinition channel,
                                     EventDefinition event, String eventKey,
                                     Map<String, Object> payload,
                                     Map<String, Object> correlation,
                                     String dedupKey, String source) {
        if (!brokerProperties.isEnabled(channel.type())) {
            EventAuditEntity row = audit(tenant, eventKey, channel.key(),
                    ChannelTypes.OUTBOUND, EventAuditEntity.STATUS_FAILED, correlation,
                    toJson(payload), dedupKey, source,
                    "Broker " + channel.type() + " is disabled server-side (CONFIG_ONLY); set "
                            + brokerProperties.enableProperty(channel.type())
                            + "=true and restart");
            return result(row, false, correlation, row.getErrorMessage());
        }
        try {
            ChannelModel deployed = eventRepositoryService
                    .getChannelModelByKey(channel.key(), tenant);
            if (!(deployed instanceof OutboundChannelModel outbound)
                    || outbound.getOutboundEventChannelAdapter() == null) {
                throw new IllegalStateException("Channel " + channel.key()
                        + " is not deployed as a live outbound channel (engineStatus="
                        + channel.engineStatus() + "); redeploy it with the broker enabled");
            }
            EventModel eventModel = eventRepositoryService.getEventModelByKey(eventKey, tenant);
            var payloadInstances = new java.util.ArrayList<org.flowable.eventregistry.api.runtime.EventPayloadInstance>();
            var headerInstances = new java.util.ArrayList<org.flowable.eventregistry.api.runtime.EventPayloadInstance>();
            var correlationInstances = new java.util.ArrayList<org.flowable.eventregistry.api.runtime.EventPayloadInstance>();
            for (PayloadField field : event.safeFields()) {
                Object value = payload.get(field.name());
                if (value == null) {
                    continue;
                }
                var definition = eventModel == null ? null : eventModel.getPayload(field.name());
                if (definition == null) {
                    continue;
                }
                var instance = new EventPayloadInstanceImpl(definition, value);
                // Correlation/header fields also belong in the payload list:
                // the OSS serializer writes payloadInstances as the message
                // body, and the inbound pipeline extracts correlation from
                // that body. The separate lists mirror engine semantics.
                payloadInstances.add(instance);
                if (field.isCorrelation()) {
                    correlationInstances.add(instance);
                } else if (field.isHeader()) {
                    headerInstances.add(instance);
                }
            }
            EventInstanceImpl eventInstance =
                    new EventInstanceImpl(eventKey, payloadInstances, tenant);
            eventInstance.setHeaderInstances(new java.util.ArrayList<>(headerInstances));
            eventInstance.setCorrelationParameterInstances(
                    new java.util.ArrayList<>(correlationInstances));
            BrokerInboundAuditConsumer.runSuppressed(() ->
                    eventRegistry.sendEventOutbound(eventInstance, List.of(outbound)));
            EventAuditEntity row = audit(tenant, eventKey, channel.key(),
                    ChannelTypes.OUTBOUND, EventAuditEntity.STATUS_SENT, correlation,
                    toJson(payload), dedupKey, source, null);
            return result(row, false, correlation, null);
        } catch (RuntimeException e) {
            EventAuditEntity row = audit(tenant, eventKey, channel.key(),
                    ChannelTypes.OUTBOUND, EventAuditEntity.STATUS_FAILED, correlation,
                    toJson(payload), dedupKey, source,
                    "Broker send failed: " + e.getMessage());
            return result(row, false, correlation, row.getErrorMessage());
        }
    }

    public List<AuditView> auditList(String tenant, String eventKey) {
        List<EventAuditEntity> rows = eventKey == null || eventKey.isBlank()
                ? auditRepository.findTop100ByTenantIdOrderByIdDesc(tenant)
                : auditRepository.findTop100ByTenantIdAndEventKeyOrderByIdDesc(tenant, eventKey);
        return rows.stream().map(row -> new AuditView(row.getId(), row.getTenantId(),
                row.getEventKey(), row.getChannelKey(), row.getDirection(), row.getStatus(),
                row.getCorrelationValuesJson(), row.getPayloadJson(), row.getDedupKey(),
                row.getSource(), row.getErrorMessage(),
                row.getCreatedAt() == null ? null : row.getCreatedAt().toString())).toList();
    }

    /**
     * Honest connection test: internal is available, broker channels run a
     * real connection test when enabled (BLOCKED with the enable property
     * when disabled), outbound REST probes the real URL.
     */
    public Map<String, Object> testConnection(String tenant, String channelKey) {
        ChannelDefinition channel = channelService.getRequired(tenant, channelKey, null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("channelKey", channelKey);
        result.put("type", channel.type());
        result.put("direction", channel.direction());
        result.put("engineStatus", channel.engineStatus());
        switch (channel.type()) {
            case ChannelTypes.INTERNAL -> {
                result.put("status", "OK");
                result.put("detail", "Internal runtime pipeline is available");
            }
            case ChannelTypes.REST -> {
                if (channel.isInbound()) {
                    result.put("status", "OK");
                    result.put("detail", "Webhook endpoint is listening on this application");
                } else {
                    probeWebhook(channel, result);
                }
            }
            case ChannelTypes.SQS, ChannelTypes.SNS, ChannelTypes.EMAIL,
                    ChannelTypes.CAMEL -> {
                return externalChannelService.testConnection(channel);
            }
            default -> {
                return brokerConnectionTester.test(channel);
            }
        }
        return result;
    }

    private void probeWebhook(ChannelDefinition channel, Map<String, Object> result) {
        String url = channel.option("url");
        try {
            // Designer-defined URL: USER_DEFINED egress guard first,
            // so the probe is not an SSRF oracle into private or
            // metadata addresses (P0-06). Detail never echoes the
            // raw URL (userinfo/query may carry credentials).
            EgressTarget target = egressGuard.checkUserDefined(url);
            WebhookTransport.Response response = webhookTransport.send(target, "GET",
                    Map.of("X-Event-Channel-Test", channel.key()), null);
            result.put("status", response.status() < 500 ? "OK" : "FAILED");
            result.put("detail", "Probe GET returned HTTP " + response.status());
            result.put("httpStatus", response.status());
        } catch (Exception e) {
            result.put("status", "BLOCKED");
            result.put("detail", "Probe GET failed: " + e.getMessage());
        }
    }

    private PublishResult deliverInbound(String tenant, ChannelDefinition channel,
                                         String eventKeyOverride, Map<String, Object> payload,
                                         String dedupKey, String source) {
        return withDedupLock(tenant, channel.key(), ChannelTypes.INBOUND, dedupKey,
                () -> deliverInboundLocked(tenant, channel, eventKeyOverride, payload, dedupKey, source));
    }

    private PublishResult deliverInboundLocked(String tenant, ChannelDefinition channel,
                                         String eventKeyOverride, Map<String, Object> payload,
                                         String dedupKey, String source) {
        String eventKey = firstNonBlank(eventKeyOverride, channel.eventKey());
        if (eventKey == null) {
            throw new EventRegistryException(ErrorCodes.PAYLOAD_INVALID, 400,
                    "Cannot detect event key for channel " + channel.key());
        }
        EventDefinition event = eventService.getRequired(tenant, eventKey, null);
        Map<String, Object> effectivePayload = applyPayloadMappings(channel, payload);
        validatePayload(event, effectivePayload);
        Map<String, Object> correlation = correlationValues(event, effectivePayload);

        PublishResult duplicate = duplicateResult(tenant, channel.key(), eventKey,
                ChannelTypes.INBOUND, dedupKey, correlation);
        if (duplicate != null) {
            return duplicate;
        }
        try {
            deliverToEngine(tenant, channel, eventKey, effectivePayload);
        } catch (RuntimeException e) {
            EventAuditEntity row = audit(tenant, eventKey, channel.key(), ChannelTypes.INBOUND,
                    EventAuditEntity.STATUS_FAILED, correlation, toJson(effectivePayload),
                    dedupKey, source, e.getMessage());
            return result(row, false, correlation, e.getMessage());
        }
        EventAuditEntity row = audit(tenant, eventKey, channel.key(), ChannelTypes.INBOUND,
                EventAuditEntity.STATUS_RECEIVED, correlation, toJson(effectivePayload),
                dedupKey, source, null);
        return result(row, false, correlation, null);
    }

    private PublishResult sendWebhook(String tenant, ChannelDefinition channel, String eventKey,
                                      Map<String, Object> payload, Map<String, Object> correlation,
                                      String dedupKey, String source) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("eventKey", eventKey);
        body.put("channelKey", channel.key());
        body.put("tenantId", tenant);
        body.set("payload", objectMapper.valueToTree(payload));
        String rawBody = body.toString();
        String method = channel.option("method") == null ? "POST" : channel.option("method");
        try {
            // USER_DEFINED egress guard before the channel auth
            // secret is resolved or any socket opens (P0-06); a
            // blocked URL keeps the existing FAILED audit shape.
            EgressTarget target =
                    egressGuard.checkUserDefined(channel.option("url"));
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/json");
            String authValue = authenticator.outboundAuthValue(channel, rawBody,
                    channel.option("url"));
            if (authValue != null) {
                headers.put(channel.authHeader() == null ? "X-Signature" : channel.authHeader(),
                        authValue);
            }
            WebhookTransport.Response response = webhookTransport.send(
                    target, method, headers, rawBody);
            boolean ok = response.status() >= 200 && response.status() < 300;
            EventAuditEntity row = audit(tenant, eventKey, channel.key(), ChannelTypes.OUTBOUND,
                    ok ? EventAuditEntity.STATUS_SENT : EventAuditEntity.STATUS_FAILED,
                    correlation, rawBody, dedupKey, source,
                    ok ? null : "Webhook returned HTTP " + response.status());
            return result(row, false, correlation, row.getErrorMessage());
        } catch (Exception e) {
            EventAuditEntity row = audit(tenant, eventKey, channel.key(), ChannelTypes.OUTBOUND,
                    EventAuditEntity.STATUS_FAILED, correlation, rawBody, dedupKey, source,
                    "Webhook call failed: " + e.getMessage());
            return result(row, false, correlation, row.getErrorMessage());
        }
    }

    /** Hand the raw JSON message to the OSS engine inbound pipeline. */
    private void deliverToEngine(String tenant, ChannelDefinition channel, String eventKey,
                                 Map<String, Object> payload) {
        InboundChannelModel model = engineChannelModel(tenant, channel, eventKey);
        BrokerInboundAuditConsumer.runSuppressed(() ->
                eventRegistry.eventReceived(withEventKeyDetection(model, tenant, eventKey),
                        toJson(payload)));
    }

    /**
     * The engine pipeline detects the event key from the channel model.
     * When a channel carries more than one event (test publish override or
     * webhook detection), copy the deployed model and point its fixed
     * detection at the actual event, reusing the deployed pipeline.
     */
    private InboundChannelModel withEventKeyDetection(InboundChannelModel model, String tenant,
                                                      String eventKey) {
        var detection = model.getChannelEventKeyDetection();
        if (detection != null && eventKey.equals(detection.getFixedValue())) {
            return model;
        }
        InboundChannelModel copy = new InboundChannelModel();
        copy.setKey(model.getKey());
        copy.setName(model.getName());
        copy.setChannelType(ChannelTypes.INBOUND);
        copy.setType(model.getType());
        copy.setDeserializerType(model.getDeserializerType());
        ChannelEventKeyDetection keyDetection = new ChannelEventKeyDetection();
        keyDetection.setFixedValue(eventKey);
        copy.setChannelEventKeyDetection(keyDetection);
        ChannelEventTenantIdDetection tenantDetection = new ChannelEventTenantIdDetection();
        tenantDetection.setFixedValue(tenant);
        copy.setChannelEventTenantIdDetection(tenantDetection);
        // The deployed pipeline's key detector captured the channel's fixed
        // event key, so a copy for another event needs a fresh pipeline.
        copy.setInboundEventProcessingPipeline(
                channelRegistrar.inboundProcessor().pipelineFor(copy, eventRepositoryService));
        copy.setInboundEventChannelAdapter(model.getInboundEventChannelAdapter());
        return copy;
    }

    private InboundChannelModel engineChannelModel(String tenant, ChannelDefinition channel,
                                                   String eventKey) {
        InboundChannelModel deployed = deployedInboundModel(tenant, channel.key());
        if (deployed != null) {
            return deployed;
        }
        // Outbound internal channel: deliver through a deployed inbound
        // channel carrying the same event so the engine pipeline exists.
        for (ChannelDefinition candidate : channelService.list(tenant)) {
            if (candidate.isInbound() && eventKey.equals(candidate.eventKey())) {
                deployed = deployedInboundModel(tenant, candidate.key());
                if (deployed != null) {
                    return deployed;
                }
            }
        }
        InboundChannelModel model = new InboundChannelModel();
        model.setKey(channel.key());
        model.setName(channel.name());
        model.setChannelType(ChannelTypes.INBOUND);
        model.setType(ChannelTypes.INTERNAL);
        model.setDeserializerType(ChannelTypes.FORMAT_JSON);
        ChannelEventKeyDetection keyDetection = new ChannelEventKeyDetection();
        keyDetection.setFixedValue(eventKey);
        model.setChannelEventKeyDetection(keyDetection);
        ChannelEventTenantIdDetection tenantDetection = new ChannelEventTenantIdDetection();
        tenantDetection.setFixedValue(tenant);
        model.setChannelEventTenantIdDetection(tenantDetection);
        // No deployed internal channel carries this event (typical for
        // SQS/Email/Camel inbound): build the standard JSON pipeline so
        // correlation subscriptions still match through the engine.
        model.setInboundEventProcessingPipeline(
                channelRegistrar.inboundProcessor().pipelineFor(model,
                        eventRepositoryService));
        return model;
    }

    private InboundChannelModel deployedInboundModel(String tenant, String channelKey) {
        try {
            ChannelModel deployed = eventRepositoryService
                    .getChannelModelByKey(channelKey, tenant);
            if (deployed instanceof InboundChannelModel inbound
                    && inbound.getInboundEventProcessingPipeline() != null) {
                return inbound;
            }
        } catch (RuntimeException ignored) {
            // not deployed as an engine channel
        }
        return null;
    }

    private PublishResult duplicateResult(String tenant, String channelKey, String eventKey,
                                          String direction, String dedupKey,
                                          Map<String, Object> correlation) {
        if (dedupKey == null || dedupKey.isBlank()) {
            return null;
        }
        return auditRepository
                .findFirstByTenantIdAndChannelKeyAndDedupKeyAndStatusInOrderByIdDesc(
                        tenant, channelKey, dedupKey,
                        List.of(EventAuditEntity.STATUS_RECEIVED, EventAuditEntity.STATUS_SENT))
                .map(existing -> new PublishResult(existing.getId(), eventKey, channelKey,
                        direction, EventAuditEntity.STATUS_DUPLICATE, true, correlation,
                        "Duplicate of audit " + existing.getId() + "; not delivered again"))
                .orElse(null);
    }

    private Map<String, Object> applyPayloadMappings(ChannelDefinition channel,
                                                     Map<String, Object> payload) {
        Map<String, Object> effective = new LinkedHashMap<>(
                payload == null ? Map.of() : payload);
        channel.safePayloadMappings().forEach(mapping -> {
            Object value = readPath(effective, mapping.source());
            if (value != null) {
                effective.put(mapping.target(), value);
            }
        });
        return effective;
    }

    private void validatePayload(EventDefinition event, Map<String, Object> payload) {
        List<ValidationProblem> problems = new java.util.ArrayList<>();
        for (PayloadField field : event.safeFields()) {
            Object value = payload.get(field.name());
            if (value == null) {
                if (field.isCorrelation()) {
                    problems.add(new ValidationProblem(ProblemIds.CORRELATION_VALUE_REQUIRED,
                            field.name(),
                            "Correlation field " + field.name() + " is required"));
                }
                continue;
            }
            if (!typeMatches(field.type(), value)) {
                problems.add(new ValidationProblem(ProblemIds.PAYLOAD_FIELD_TYPE_MISMATCH,
                        field.name(),
                        "Field " + field.name() + " must be " + field.type()
                                + " but was " + value.getClass().getSimpleName()));
            }
        }
        if (!problems.isEmpty()) {
            throw new EventRegistryException(ErrorCodes.PAYLOAD_INVALID, 422,
                    "Event payload is invalid for " + event.key(), problems);
        }
    }

    private boolean typeMatches(String type, Object value) {
        return switch (type == null ? PayloadTypes.STRING : type) {
            case PayloadTypes.STRING -> value instanceof String;
            case PayloadTypes.BOOLEAN -> value instanceof Boolean;
            case PayloadTypes.INTEGER, PayloadTypes.LONG -> value instanceof Number number
                    && number.doubleValue() == Math.rint(number.doubleValue());
            case PayloadTypes.DOUBLE, PayloadTypes.FLOAT -> value instanceof Number;
            case PayloadTypes.JSON, PayloadTypes.DATA_DICTIONARY -> true;
            default -> true;
        };
    }

    private Map<String, Object> correlationValues(EventDefinition event,
                                                  Map<String, Object> payload) {
        Map<String, Object> correlation = new LinkedHashMap<>();
        event.correlationFields().forEach(field -> correlation.put(field.name(),
                payload.get(field.name())));
        return correlation;
    }

    private Map<String, Object> parseRawPayload(ChannelDefinition channel, String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return Map.of();
        }
        if (ChannelTypes.FORMAT_XML.equals(channel.format())) {
            return parseXmlPayload(rawBody);
        }
        try {
            JsonNode node = objectMapper.readTree(rawBody);
            if (!node.isObject()) {
                throw new EventRegistryException(ErrorCodes.PAYLOAD_INVALID, 400,
                        "Webhook body must be a JSON object");
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            node.properties().forEach(entry -> payload.put(entry.getKey(),
                    objectMapper.convertValue(entry.getValue(), Object.class)));
            // Accept {"payload": {...}} envelopes as well as flat bodies.
            if (payload.get("payload") instanceof Map<?, ?> nested && payload.size() <= 3) {
                Map<String, Object> merged = new LinkedHashMap<>();
                nested.forEach((k, v) -> merged.put(String.valueOf(k), v));
                payload.forEach((k, v) -> {
                    if (!"payload".equals(k)) {
                        merged.putIfAbsent(k, v);
                    }
                });
                return merged;
            }
            return payload;
        } catch (EventRegistryException e) {
            throw e;
        } catch (Exception e) {
            throw new EventRegistryException(ErrorCodes.PAYLOAD_INVALID, 400,
                    "Webhook body is not valid JSON: " + e.getMessage());
        }
    }

    private Map<String, Object> parseXmlPayload(String rawBody) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document document = factory.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(rawBody)));
            Map<String, Object> payload = new LinkedHashMap<>();
            NodeList children = document.getDocumentElement().getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                var child = children.item(i);
                if (child.getNodeType() == org.w3c.dom.Node.ELEMENT_NODE) {
                    payload.put(child.getNodeName(), child.getTextContent().trim());
                }
            }
            return payload;
        } catch (Exception e) {
            throw new EventRegistryException(ErrorCodes.PAYLOAD_INVALID, 400,
                    "Webhook body is not valid XML: " + e.getMessage());
        }
    }

    private String detect(String mode, String value, Map<String, Object> payload,
                          String fallback) {
        if (mode == null || mode.isBlank()) {
            return fallback;
        }
        return switch (mode) {
            case ChannelTypes.DETECT_FIXED -> value == null ? fallback : value;
            case ChannelTypes.DETECT_JSON_FIELD -> stringValue(payload.get(value), fallback);
            case ChannelTypes.DETECT_JSON_POINTER ->
                    stringValue(readPath(payload, value), fallback);
            case ChannelTypes.DETECT_EXPRESSION -> {
                String field = value == null ? "" : value.replace("${", "").replace("}", "").trim();
                yield stringValue(readPath(payload, field), fallback);
            }
            case ChannelTypes.DETECT_XPATH -> {
                String field = value == null ? "" : value.substring(value.lastIndexOf('/') + 1);
                yield stringValue(payload.get(field), fallback);
            }
            default -> fallback;
        };
    }

    /** Reads a dot path or JSON pointer (/a/b) from a nested payload map. */
    private Object readPath(Map<String, Object> payload, String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String normalized = path.startsWith("/") ? path.substring(1).replace('/', '.')
                : path.startsWith("$.") ? path.substring(2) : path;
        Object current = payload;
        for (String part : normalized.split("\\.")) {
            if (current instanceof Map<?, ?> map) {
                current = map.get(part);
            } else {
                return null;
            }
        }
        return current;
    }

    private String stringValue(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    private EventAuditEntity audit(String tenant, String eventKey, String channelKey,
                                   String direction, String status,
                                   Map<String, Object> correlation, String payloadJson,
                                   String dedupKey, String source, String error) {
        // Dual-write: silo row + unified/Quickwit mirror (EventAuditWriter).
        return auditWriter.record(new EventAuditEntity(tenant, eventKey, channelKey, direction,
                status, toJson(correlation), payloadJson, dedupKey, source, error));
    }

    private PublishResult result(EventAuditEntity row, boolean duplicate,
                                 Map<String, Object> correlation, String error) {
        return new PublishResult(row.getId(), row.getEventKey(), row.getChannelKey(),
                row.getDirection(), row.getStatus(), duplicate, correlation, error);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }
}
