package com.example.spike.design.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tenant-scoped read access to running CMMN/BPMN instances for the
 * businessApi get/search operations and test assertions (step 8a-4:
 * contract at the design api door, engine impl
 * {@code EngineInstanceAccess} stays in design.application). The
 * default tenant deploys BPMN with a blank engine tenant and CMMN
 * under "default"; both read as the default tenant.
 */
public interface InstanceAccess {

    record InstanceView(String id, String definitionKey,
                        String businessKey, String state,
                        Map<String, Object> variables) {
    }

    /** One instance by correlation; 404 when absent/other tenant. */
    InstanceView get(String tenant, String targetType,
                     String definitionKey, String correlationType,
                     String correlationValue);

    /** Running instances of one definition in the tenant. */
    List<InstanceView> list(String tenant, String targetType,
                            String definitionKey);

    /** JSON-safe variables of one instance; empty on engine error. */
    Map<String, Object> variables(String tenant, String targetType,
                                  String instanceId);

    /** True when the instance exists in the tenant. */
    boolean exists(String tenant, String targetType, String instanceId);

    /** Terminate/delete the instance; already-ended is a no-op. */
    void delete(String tenant, String targetType, String instanceId);

    static Map<String, Object> jsonSafe(Map<String, Object> variables) {
        Map<String, Object> safe = new LinkedHashMap<>();
        if (variables != null) {
            variables.forEach((key, value) -> safe.put(key,
                    jsonSafeValue(value)));
        }
        return safe;
    }

    static Object jsonSafeValue(Object value) {
        if (value == null || value instanceof String
                || value instanceof Number || value instanceof Boolean
                || value instanceof Map || value instanceof List) {
            return value;
        }
        return String.valueOf(value);
    }
}
