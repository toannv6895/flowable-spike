package com.example.spike.serviceregistry.domain;

import java.util.Map;

/**
 * Contract for BEAN-type services: a Spring bean implementing this interface
 * can be referenced by name from a service definition.
 */
public interface ServiceFunction {

    Map<String, Object> execute(String operationKey, Map<String, Object> inputs);
}
