package com.example.spike.serviceregistry.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A versioned service definition as stored by the Service Registry.
 * Defined once in Design, deployed as part of an app, reused from
 * BPMN, CMMN, forms and data objects.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ServiceDefinition(
        String key,
        String name,
        String type,               // REST | DATABASE | SCRIPT | BEAN | EXPRESSION
        String tenantId,
        int version,
        String baseUrl,
        AuthProfile auth,
        List<String> allowedGroups,
        Map<String, OperationDefinition> operations,
        String jdbcProfileKey) {

    /** Pre-Q3 shape: no external JDBC profile (internal SELECT-only). */
    public ServiceDefinition(String key, String name, String type,
            String tenantId, int version, String baseUrl,
            AuthProfile auth, List<String> allowedGroups,
            Map<String, OperationDefinition> operations) {
        this(key, name, type, tenantId, version, baseUrl, auth,
                allowedGroups, operations, null);
    }

    public ServiceDefinition withTenant(String newTenantId) {
        return new ServiceDefinition(key, name, type, newTenantId, version, baseUrl, auth, allowedGroups, operations, jdbcProfileKey);
    }

    public ServiceDefinition withVersion(int newVersion) {
        return new ServiceDefinition(key, name, type, tenantId, newVersion, baseUrl, auth, allowedGroups, operations, jdbcProfileKey);
    }

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? RegistryDefaults.DEFAULT_TENANT : tenantId;
    }

    public String effectiveType() {
        return type == null || type.isBlank() ? ServiceTypes.REST : type.toUpperCase();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AuthProfile(
            String type,           // NONE | BASIC | BEARER | API_KEY | CUSTOM_HEADER | OAUTH2
            String username,
            String secretRef,      // secret://name, never a raw secret in the model
            String headerName,
            String tokenUrl,
            String clientId,
            String clientSecretRef,
            String scope,
            String propagationMode,
            String audience,
            String tokenExchangeUrl,
            String oauthClientKey) {

        /**
         * Legacy inline profile (pre-registry): tokenUrl,
         * clientId and clientSecretRef live on the definition
         * itself. Kept so existing definitions and callers are
         * unchanged; {@code oauthClientKey} is null.
         */
        public AuthProfile(String type, String username, String secretRef,
                String headerName, String tokenUrl, String clientId,
                String clientSecretRef, String scope,
                String propagationMode, String audience,
                String tokenExchangeUrl) {
            this(type, username, secretRef, headerName, tokenUrl, clientId,
                    clientSecretRef, scope, propagationMode, audience,
                    tokenExchangeUrl, null);
        }

        public AuthProfile(String type, String username, String secretRef,
                String headerName, String tokenUrl, String clientId,
                String clientSecretRef, String scope) {
            this(type, username, secretRef, headerName, tokenUrl, clientId,
                    clientSecretRef, scope, null, null, null, null);
        }

        public static AuthProfile none() {
            return new AuthProfile(AuthTypes.NONE, null, null, null, null, null, null, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ParameterDef(String name, String type, boolean required, String path) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OperationDefinition(
            String key,
            String type,           // lookup | search | create | update | delete | execute
            String method,
            String pathTemplate,
            Map<String, String> headers,
            String bodyTemplate,
            List<ParameterDef> inputParameters,
            List<ParameterDef> outputParameters,
            List<ParameterDef> errorParameters,
            String script,
            String beanName,
            String sql) {

        public List<ParameterDef> inputs() {
            return inputParameters == null ? List.of() : inputParameters;
        }

        public List<ParameterDef> outputs() {
            return outputParameters == null ? List.of() : outputParameters;
        }
    }
}
