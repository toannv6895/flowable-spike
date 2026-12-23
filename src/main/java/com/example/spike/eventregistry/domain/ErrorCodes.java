package com.example.spike.eventregistry.domain;


/** Stable error codes returned by the Channel/Event API. */
public final class ErrorCodes {
    public static final String FORBIDDEN = "EVENT_FORBIDDEN";
    public static final String EVENT_NOT_FOUND = "EVENT_DEFINITION_NOT_FOUND";
    public static final String CHANNEL_NOT_FOUND = "CHANNEL_DEFINITION_NOT_FOUND";
    public static final String MAPPING_NOT_FOUND = "EVENT_MAPPING_NOT_FOUND";
    public static final String DEFINITION_INVALID = "EVENT_DEFINITION_INVALID";
    public static final String PAYLOAD_INVALID = "EVENT_PAYLOAD_INVALID";
    public static final String WEBHOOK_UNAUTHORIZED = "WEBHOOK_UNAUTHORIZED";
    public static final String CHANNEL_NOT_INBOUND = "CHANNEL_NOT_INBOUND";
    public static final String CHANNEL_NOT_OUTBOUND = "CHANNEL_NOT_OUTBOUND";
    public static final String ENGINE_DEPLOY_FAILED = "EVENT_ENGINE_DEPLOY_FAILED";
    public static final String PUBLISH_FAILED = "EVENT_PUBLISH_FAILED";

    private ErrorCodes() {
    }
}
