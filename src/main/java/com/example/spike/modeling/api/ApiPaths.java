package com.example.spike.modeling.api;

/** Modeling REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/modeling";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION = "/definitions/{type}/{key}";
    public static final String VALIDATE = "/definitions/{type}/{key}/validate";
    public static final String BPMN_DEPLOY = "/definitions/bpmn/{key}/deploy";
    public static final String BPMN_START = "/definitions/bpmn/{key}/start";
    public static final String DMN_DEPLOY = "/definitions/dmn/{key}/deploy";
    public static final String DMN_EVALUATE = "/definitions/dmn/{key}/evaluate";

    private ApiPaths() {
    }
}
