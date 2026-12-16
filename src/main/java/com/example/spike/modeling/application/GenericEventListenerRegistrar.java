package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.modeling.domain.ModelingDefinition;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Registers the channel side of CMMN generic event listeners at deploy
 * time. The engine subscription itself is created by the CMMN engine
 * from the deployed {@code eventListener} extension elements
 * ({@code flowable:eventType} / {@code flowable:channelKey} /
 * correlation / out parameters), but it only ever fires when the
 * referenced event and inbound channel exist in the Event Registry
 * and are deployed to the engine — a modeled listener pointing at a
 * missing channel used to deploy silently and never trigger.
 *
 * <p>For each {@code genericEventListener} node of the stored graph
 * this checks the event and channel definitions in the caller's
 * tenant, redeploys either one when it exists but is not
 * engine-deployed, and returns a warning naming the missing piece
 * instead of failing the case deploy (the case may legitimately be
 * deployed before its channel). Publishing then goes through the
 * channel runtime ({@code EventRuntimeService.publishInbound} /
 * webhook), which delivers to the engine subscription and activates
 * the plan item (correlation-matched).
 */
@Component
public class GenericEventListenerRegistrar {

    private final EventDefinitionService eventService;
    private final ChannelDefinitionService channelService;

    public GenericEventListenerRegistrar(EventDefinitionService eventService,
                                         ChannelDefinitionService channelService) {
        this.eventService = eventService;
        this.channelService = channelService;
    }

    /** One modeled generic listener: node id + event/channel keys. */
    record Listener(String nodeId, String eventKey, String channelKey) {
    }

    /** Ensures event/channel registration; returns honesty warnings. */
    public List<String> ensureRegistered(String tenantId,
                                         ModelingDefinition definition) {
        List<String> warnings = new ArrayList<>();
        for (Listener listener : listeners(definition)) {
            if (listener.eventKey() == null && listener.channelKey() == null) {
                warnings.add("Generic event listener '" + listener.nodeId()
                        + "' has no eventKey/channelKey; it will never "
                        + "trigger");
                continue;
            }
            if (listener.eventKey() != null) {
                ensureEvent(tenantId, listener, warnings);
            }
            if (listener.channelKey() != null) {
                ensureChannel(tenantId, listener, warnings);
            }
        }
        return warnings;
    }

    private void ensureEvent(String tenantId, Listener listener,
                             List<String> warnings) {
        try {
            EventDefinition event = eventService.getRequired(
                    tenantId, listener.eventKey(), null);
            if (!EventDefaults.ENGINE_DEPLOYED.equals(event.engineStatus())) {
                eventService.deploy(tenantId, event);
            }
        } catch (RuntimeException e) {
            warnings.add("Generic event listener '" + listener.nodeId()
                    + "' references event '" + listener.eventKey()
                    + "' which is not registered in this tenant; create "
                    + "and deploy the event definition or the listener "
                    + "will never trigger");
        }
    }

    private void ensureChannel(String tenantId, Listener listener,
                               List<String> warnings) {
        try {
            ChannelDefinition channel = channelService.getRequired(
                    tenantId, listener.channelKey(), null);
            if (!channel.isInbound()) {
                warnings.add("Generic event listener '" + listener.nodeId()
                        + "' channel '" + listener.channelKey()
                        + "' is outbound; a listener needs an inbound "
                        + "channel");
                return;
            }
            if (!EventDefaults.ENGINE_DEPLOYED
                    .equals(channel.engineStatus())) {
                channelService.deploy(tenantId, channel);
            }
        } catch (RuntimeException e) {
            warnings.add("Generic event listener '" + listener.nodeId()
                    + "' references channel '" + listener.channelKey()
                    + "' which is not registered in this tenant; create "
                    + "and deploy the inbound channel or the listener "
                    + "will never trigger");
        }
    }

    /** Generic listeners from the stored graph, de-duplicated by node. */
    List<Listener> listeners(ModelingDefinition definition) {
        List<Listener> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        JsonNode nodes = definition == null ? null
                : JsonNodes.array(definition.content(), "nodes");
        if (nodes == null) {
            return result;
        }
        for (JsonNode node : nodes) {
            String type = JsonNodes.text(node, "type");
            if (type == null
                    || !"genericeventlistener".equalsIgnoreCase(type)) {
                continue;
            }
            String id = JsonNodes.text(node, "id");
            if (id != null && seen.add(id)) {
                result.add(new Listener(id,
                        propsText(node, "eventKey", "eventType"),
                        propsText(node, "channelKey")));
            }
        }
        return result;
    }

    private String propsText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = JsonNodes.text(node, field);
            if (value == null && node.hasNonNull("props")) {
                value = JsonNodes.text(node.get("props"), field);
            }
            if (value != null) {
                return value;
            }
        }
        return null;
    }
}
