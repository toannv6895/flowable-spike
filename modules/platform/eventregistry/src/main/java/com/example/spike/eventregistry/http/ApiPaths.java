package com.example.spike.eventregistry.http;

/** Channel/Event REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/event-registry";
    public static final String EVENTS = "/events";
    public static final String EVENT = "/events/{key}";
    public static final String EVENT_VERSIONS = "/events/{key}/versions";
    public static final String EVENT_VALIDATE = "/events/{key}/validate";
    public static final String EVENT_ENGINE_JSON = "/events/{key}/engine-json";
    public static final String CHANNELS = "/channels";
    public static final String CHANNEL = "/channels/{key}";
    public static final String CHANNEL_VERSIONS = "/channels/{key}/versions";
    public static final String CHANNEL_VALIDATE = "/channels/{key}/validate";
    public static final String CHANNEL_ENGINE_JSON = "/channels/{key}/engine-json";
    public static final String CHANNEL_TEST_CONNECTION = "/channels/{key}/test-connection";
    public static final String MAPPINGS = "/mappings";
    public static final String MAPPING = "/mappings/{key}";
    public static final String MAPPING_VERSIONS = "/mappings/{key}/versions";
    public static final String MAPPING_VALIDATE = "/mappings/{key}/validate";
    public static final String MAPPING_XML_SNIPPET = "/mappings/{key}/xml-snippet";
    public static final String RUNTIME_PUBLISH = "/runtime/publish";
    public static final String RUNTIME_SEND = "/runtime/send";
    public static final String RUNTIME_AUDIT = "/runtime/audit";
    public static final String RUNTIME_DEPLOYED = "/runtime/deployed";
    public static final String RUNTIME_POLL = "/runtime/poll";
    public static final String WEBHOOK = "/webhooks/{channelKey}";
    // Q5 relay ops (tenant-scoped, access-events).
    public static final String OPS_DELIVERIES = "/ops/deliveries";
    public static final String OPS_DELIVERY_REPLAY =
            "/ops/deliveries/{id}/replay";
    public static final String OPS_DELIVERY_SKIP =
            "/ops/deliveries/{id}/skip";
    public static final String OPS_RELAY_PAUSE = "/ops/relay/pause";
    public static final String OPS_RELAY_RESUME = "/ops/relay/resume";
    public static final String OPS_RELAY_STATUS = "/ops/relay/status";

    private ApiPaths() {
    }
}
