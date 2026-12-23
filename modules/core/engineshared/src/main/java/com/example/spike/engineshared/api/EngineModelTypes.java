package com.example.spike.engineshared.api;

import java.util.Set;

/**
 * Engine model-type vocabulary (step 7b inbound closure, contract
 * freeze). Home is {@code engineshared.api}; step 7d moves this
 * class to {@code engineshared.api} unchanged. Values are the frozen
 * type strings persisted with each definition and carried in
 * URLs/XML, and must not change.
 * {@code modeling.domain.EngineModelTypes} extends this class until 7d
 * so there is exactly one source for every value.
 */
public class EngineModelTypes {
    public static final String BPMN = "bpmn";
    public static final String DMN = "dmn";
    public static final String CMMN = "cmmn";
    public static final Set<String> ALL = Set.of(BPMN, DMN, CMMN);

    protected EngineModelTypes() {
    }

    public static boolean isSupported(String type) {
        return type != null && ALL.contains(type);
    }
}
