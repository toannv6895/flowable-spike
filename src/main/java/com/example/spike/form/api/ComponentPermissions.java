package com.example.spike.form.api;

import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Component-permission gate for action/event endpoints outside the
 * form module (step 6b B4 contract). Consumer modules are
 * allowlisted in ArchitectureRatchetTest (form, action,
 * eventregistry). Denial status/problemId/message semantics are
 * the form gate's, unchanged; system identity bypasses as before.
 */
public interface ComponentPermissions {

    void requireAction(String tenantId, Set<String> groups,
                       boolean system, JsonNode componentRef,
                       ActionRequest request, boolean refRequired);

    /** Null means allowed. */
    Denial checkAction(String tenantId, Set<String> groups,
                       boolean system, JsonNode componentRef,
                       ActionRequest request, boolean refRequired);

    record Denial(int status, String problemId, String message) {
    }

    record ActionRequest(Kind kind, String key, String instanceKind,
                         String planItemDefinitionId,
                         String serviceKey, String operationKey,
                         String actionKey) {

        public enum Kind { CREATE_INSTANCE, USER_EVENT, SERVICE,
                WORK_ACTION, EVENT_PUBLISH }

        public static ActionRequest createInstance(
                String key, String instanceKind) {
            return new ActionRequest(Kind.CREATE_INSTANCE, key,
                    instanceKind == null || instanceKind.isBlank()
                            ? "process" : instanceKind,
                    null, null, null, null);
        }

        public static ActionRequest userEvent(
                String planItemDefinitionId) {
            return new ActionRequest(Kind.USER_EVENT, null, null,
                    planItemDefinitionId, null, null, null);
        }

        public static ActionRequest service(String serviceKey,
                                            String operationKey) {
            return new ActionRequest(Kind.SERVICE, null, null, null,
                    serviceKey, operationKey, null);
        }

        public static ActionRequest eventPublish(String channelKey,
                                                 String eventKey) {
            return new ActionRequest(Kind.EVENT_PUBLISH, null, null,
                    null, channelKey, eventKey, null);
        }

        public static ActionRequest workAction(String actionKey) {
            return new ActionRequest(Kind.WORK_ACTION, null, null,
                    null, null, null, actionKey);
        }
    }
}
