package com.example.spike.serviceregistry.domain;

import tools.jackson.databind.JsonNode;

public class ServiceRegistryException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final transient JsonNode payload;

    public ServiceRegistryException(String errorCode, int status, String message) {
        this(errorCode, status, message, null);
    }

    public ServiceRegistryException(String errorCode, int status, String message, JsonNode payload) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
        this.payload = payload;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }

    public JsonNode getPayload() {
        return payload;
    }
}
