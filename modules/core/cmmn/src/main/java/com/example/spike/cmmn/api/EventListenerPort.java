package com.example.spike.cmmn.api;

import java.util.List;

/**
 * Driven port (step 7c, cluster B): CMMN deploy/start registers the
 * channel side of modeled generic event listeners without modeling
 * depending on the eventregistry module. Only the owning module
 * (modeling) and the adapter module (eventregistry) may reference
 * this port; ArchitectureRatchetTest enforces the allowlist.
 *
 * <p>Contract (design step 7 §4.3, signature matched to the measured
 * need: listeners are parsed from the stored graph in modeling, so
 * the port receives the parsed list, not XML): for each listener, in
 * list order, the adapter checks the event and inbound channel
 * definitions in the caller's tenant (verbatim, no normalisation),
 * redeploys either one when it exists but is not engine-deployed,
 * and returns honesty warnings naming the missing piece instead of
 * failing the case deploy/start. Warning text and ordering are
 * behaviour and stay byte-identical to the pre-port registrar.
 */
public interface EventListenerPort {

    /** One modeled generic listener: node id + event/channel keys. */
    record Listener(String nodeId, String eventKey, String channelKey) {
    }

    /** Ensures event/channel registration; returns honesty warnings. */
    List<String> registerListeners(String tenantId,
                                   List<Listener> listeners);
}
