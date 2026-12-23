package com.example.spike.eventregistry.domain;

import com.example.spike.eventregistry.api.EventDefaults;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * BPMN/CMMN event mapping (EVT-04): which event/channel an element uses and
 * how payload fields map to variables (in), variables to payload (out) and
 * correlation parameters to expressions. The mapping panel is standalone
 * until the BPMN/CMMN editors land; xmlSnippet is generated from this.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MappingDefinition(String key, String name, String tenantId, Integer version,
                                String scope, String eventKey, String channelKey,
                                List<MappingEntry> mappings) {

    public static final String SCOPE_BPMN_START = "bpmnStart";
    public static final String SCOPE_BPMN_CATCH = "bpmnCatch";
    public static final String SCOPE_BPMN_BOUNDARY = "bpmnBoundary";
    public static final String SCOPE_BPMN_SEND = "bpmnSend";
    public static final String SCOPE_CMMN_LISTENER = "cmmnListener";
    public static final String SCOPE_CMMN_START = "cmmnStart";

    public List<MappingEntry> safeMappings() {
        return mappings == null ? List.of() : mappings;
    }

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? EventDefaults.DEFAULT_TENANT : tenantId;
    }

    public MappingDefinition withVersion(String tenant, int newVersion) {
        return new MappingDefinition(key, name, tenant, newVersion, scope, eventKey, channelKey,
                safeMappings());
    }

    /** direction: in (payload->variable), out (variable->payload), correlation. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MappingEntry(String payloadField, String variable, String direction,
                               String expression, String type) {
    }
}
