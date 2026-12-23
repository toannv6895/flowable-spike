package com.example.spike.eventregistry.application;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.eventregistry.api.EventDefaults;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.cmmn.api.EventListenerPort;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link EventListenerPort} (step 7c,
 * cluster B): the one eventregistry file that references the port.
 * The engine subscription itself is created by the CMMN engine from
 * the deployed {@code eventListener} extension elements, but it
 * only ever fires when the referenced event and inbound channel
 * exist in the Event Registry and are deployed to the engine — a
 * modeled listener pointing at a missing channel used to deploy
 * silently and never trigger.
 *
 * <p>For each listener, in order, this checks the event and channel
 * definitions in the caller's tenant, redeploys either one when it
 * exists but is not engine-deployed, and returns a warning naming
 * the missing piece instead of failing the case deploy (the case
 * may legitimately be deployed before its channel). Warning text,
 * ordering and the catch-and-warn failure semantics are
 * byte-identical to the pre-port registrar in modeling.
 */
@Component
public class EventListenerPortAdapter implements EventListenerPort {

    private final EventDefinitionService eventService;
    private final ChannelDefinitionService channelService;

    public EventListenerPortAdapter(EventDefinitionService eventService,
                                    ChannelDefinitionService channelService) {
        this.eventService = eventService;
        this.channelService = channelService;
    }

    @Override
    public List<String> registerListeners(String tenantId,
                                          List<Listener> listeners) {
        List<String> warnings = new ArrayList<>();
        for (Listener listener : listeners) {
            if (listener.eventKey() == null
                    && listener.channelKey() == null) {
                warnings.add("Generic event listener '"
                        + listener.nodeId()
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
}
