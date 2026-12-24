package com.example.spike.eventregistry.relay;

/** String constants for the GD4 event relay (design 02, QA F1/F2/F8). */
public final class RelayConstants {

    private RelayConstants() {
    }

    // event_delivery.status values.
    public static final String PENDING = "PENDING";
    public static final String SENDING = "SENDING";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    public static final String SKIPPED = "SKIPPED";

    // event_delivery.consumer_kind values (design 01 section 4).
    public static final String KIND_EVENT_REGISTRY = "eventRegistry";
    public static final String KIND_AUTOMATION = "automation";
    public static final String KIND_PROJECTION = "projection";
    public static final String KIND_EXTERNAL_CALL = "externalCall";
    public static final String KIND_PROCESS_SIGNAL = "processSignal";

    /**
     * Consumer-key convention for the Event Registry handler:
     * {@code eventRegistry:<channelKey>}. The channel decides inbound
     * publish vs outbound send; the outbox event_type is the event key
     * override.
     */
    public static final String EVENT_REGISTRY_CONSUMER_PREFIX =
            "eventRegistry:";

    /** last_error marker when a crash-loop exhausts attempts (F2). */
    public static final String CRASH_LOOP_ERROR =
            "crashLoop: lease expired without a recorded result";

    public static final String SOURCE_RELAY = "event-outbox-relay";
    public static final int MAX_ERROR_LENGTH = 2000;
}
