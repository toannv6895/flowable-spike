package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.cmmn.api.EventListenerPort;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.EngineDefinition;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Registers the channel side of CMMN generic event listeners at deploy
 * time. The modeled listeners are parsed from the stored graph here
 * (core authoring shape); the event/channel registration itself goes
 * through modeling's driven {@link EventListenerPort} (step 7c), so
 * core does not depend on the eventregistry module. The adapter
 * checks each referenced event/inbound channel in the caller's
 * tenant, redeploys either one when it exists but is not
 * engine-deployed, and returns honesty warnings naming the missing
 * piece instead of failing the case deploy (the case may legitimately
 * be deployed before its channel).
 */
@Component
public class GenericEventListenerRegistrar {

    private final EventListenerPort eventListenerPort;

    public GenericEventListenerRegistrar(
            EventListenerPort eventListenerPort) {
        this.eventListenerPort = eventListenerPort;
    }

    /** One modeled generic listener: node id + event/channel keys. */
    record Listener(String nodeId, String eventKey, String channelKey) {
    }

    /** Ensures event/channel registration; returns honesty warnings. */
    public List<String> ensureRegistered(String tenantId,
                                         EngineDefinition definition) {
        return eventListenerPort.registerListeners(tenantId,
                listeners(definition).stream()
                        .map(listener -> new EventListenerPort.Listener(
                                listener.nodeId(), listener.eventKey(),
                                listener.channelKey()))
                        .toList());
    }

    /** Generic listeners from the stored graph, de-duplicated by node. */
    List<Listener> listeners(EngineDefinition definition) {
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
