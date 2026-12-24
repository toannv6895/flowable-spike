package com.example.spike.eventregistry.relay;

import org.springframework.stereotype.Component;

/**
 * {@code processSignal} consumer: startProcess/signalEvent intent
 * delivered through the same Event Registry bridge (consumer key
 * {@code processSignal:<channelKey>}, internal inbound channel).
 * Dedup declaration (QA F8): inbox-wrapped publish plus
 * {@code dedupKey = eventId}; the engine hop is at-least-once unless
 * the engine transaction joins the inbox transaction, which this
 * slice does not claim — correlation subscriptions must tolerate a
 * duplicate signal carrying the same eventId.
 */
@Component
public class ProcessSignalDeliveryHandler implements EventDeliveryHandler {

    private final EventRegistryDeliveryHandler delegate;

    public ProcessSignalDeliveryHandler(
            EventRegistryDeliveryHandler delegate) {
        this.delegate = delegate;
    }

    @Override
    public String consumerKind() {
        return RelayConstants.KIND_PROCESS_SIGNAL;
    }

    @Override
    public void handle(DeliveryContext delivery) {
        delegate.handle(delivery);
    }
}
