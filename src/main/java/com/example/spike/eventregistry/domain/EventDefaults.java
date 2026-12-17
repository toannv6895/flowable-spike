package com.example.spike.eventregistry.domain;

/** Shared defaults and permission names for the Channel/Event module. */
public final class EventDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String PERMISSION_ACCESS_EVENTS = "access-events";
    public static final String PERMISSION_ACCESS_CHANNELS = "access-channels";
    public static final String SECRET_REFERENCE_PREFIX = "secret://";
    public static final String ENGINE_DEPLOYED = "DEPLOYED";
    public static final String ENGINE_CONFIG_ONLY = "CONFIG_ONLY";
    public static final String ENGINE_INTERNAL_RUNTIME = "INTERNAL_RUNTIME";
    public static final String ENGINE_FAILED = "FAILED";
    /** EVT-06/07 channel served by our external adapter runtime (SQS/SNS/
     *  Email/Camel poller or sender), not deployed into the OSS engine. */
    public static final String ENGINE_EXTERNAL_RUNTIME = "EXTERNAL_RUNTIME";

    private EventDefaults() {
    }
}
