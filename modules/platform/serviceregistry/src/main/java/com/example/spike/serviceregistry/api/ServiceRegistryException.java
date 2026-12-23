package com.example.spike.serviceregistry.api;

import com.example.spike.kernel.error.ApiException;

import tools.jackson.databind.JsonNode;

public class ServiceRegistryException extends ApiException {

    private final transient JsonNode payload;

    public ServiceRegistryException(String errorCode, int status, String message) {
        this(errorCode, status, message, null);
    }

    public ServiceRegistryException(String errorCode, int status, String message, JsonNode payload) {
        super(errorCode, status, message);
        this.payload = payload;
    }

    public JsonNode getPayload() {
        return payload;
    }
}
