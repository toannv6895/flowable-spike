package com.example.spike.serviceregistry.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A versioned service definition as stored by the Service Registry.
 * Defined once in Design, deployed as part of an app, reused from
 * BPMN, CMMN, forms and data objects.
 *
 * <p>Q4 (Service Registry depth): {@code AuthProfile} gained the
 * mTLS secret references and {@code OperationDefinition} gained the
 * optional {@code resilience} / {@code multipart} blocks. All new
 * fields are nullable and absent in old definitions, which keep
 * executing exactly as before (single attempt, transport default
 * timeouts, JSON body). No database migration: the definition is
 * stored as JSON.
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
        Map<String, OperationDefinition> operations) {

    public ServiceDefinition withTenant(String newTenantId) {
        return new ServiceDefinition(key, name, type, newTenantId, version, baseUrl, auth, allowedGroups, operations);
    }

    public ServiceDefinition withVersion(int newVersion) {
        return new ServiceDefinition(key, name, type, tenantId, newVersion, baseUrl, auth, allowedGroups, operations);
    }

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? RegistryDefaults.DEFAULT_TENANT : tenantId;
    }

    public String effectiveType() {
        return type == null || type.isBlank() ? ServiceTypes.REST : type.toUpperCase();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AuthProfile(
            String type,           // NONE | BASIC | BEARER | API_KEY | CUSTOM_HEADER | OAUTH2 | DIGEST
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
            String oauthClientKey,
            String clientCertRef,          // secret://name of base64 PKCS12 (mTLS), Q4
            String clientCertPasswordRef,  // secret://name, Q4
            String caCertRef) {            // secret://name of PEM CA bundle (custom trust), Q4

        /** Pre-Q4 profile shape (no mTLS references). */
        public AuthProfile(String type, String username, String secretRef,
                String headerName, String tokenUrl, String clientId,
                String clientSecretRef, String scope,
                String propagationMode, String audience,
                String tokenExchangeUrl, String oauthClientKey) {
            this(type, username, secretRef, headerName, tokenUrl, clientId,
                    clientSecretRef, scope, propagationMode, audience,
                    tokenExchangeUrl, oauthClientKey, null, null, null);
        }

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
                    tokenExchangeUrl, null, null, null, null);
        }

        public AuthProfile(String type, String username, String secretRef,
                String headerName, String tokenUrl, String clientId,
                String clientSecretRef, String scope) {
            this(type, username, secretRef, headerName, tokenUrl, clientId,
                    clientSecretRef, scope, null, null, null, null,
                    null, null, null);
        }

        public static AuthProfile none() {
            return new AuthProfile(AuthTypes.NONE, null, null, null, null, null, null, null);
        }

        /** True when any mTLS reference is set (client cert and/or CA). */
        public boolean hasMtls() {
            return isSet(clientCertRef) || isSet(caCertRef);
        }

        private static boolean isSet(String value) {
            return value != null && !value.isBlank();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ParameterDef(String name, String type, boolean required, String path) {
    }

    /**
     * Retry / timeout / idempotency / circuit-breaker policy for one
     * REST operation (Q4). Every field nullable; when the block is
     * present the executor applies the documented defaults
     * (3 attempts, 200ms backoff x2 capped at 5s, retry on
     * 429/502/503/504 and transport failures). Retries only run for
     * idempotent methods or when an idempotency key is present.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResiliencePolicy(
            Integer maxAttempts,
            Long initialBackoffMs,
            Double backoffMultiplier,
            Long maxBackoffMs,
            List<Integer> retryOnStatus,
            Long connectTimeoutMs,
            Long requestTimeoutMs,
            String idempotencyKeyTemplate,
            CircuitBreakerPolicy circuitBreaker) {
    }

    /** Consecutive-failure circuit breaker for one operation (Q4). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CircuitBreakerPolicy(
            Integer failureThreshold,
            Long openDurationMs,
            Integer halfOpenPermittedCalls) {
    }

    /**
     * {@code multipart/form-data} request body for one REST
     * operation (Q4). When present it replaces {@code bodyTemplate}.
     * {@code maxTotalBytes} caps the rendered body (default 10 MiB,
     * hard ceiling 64 MiB at validation time).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MultipartSpec(
            List<MultipartPart> parts,
            Long maxTotalBytes) {
    }

    /**
     * One multipart part. A part with a {@code filenameTemplate} is
     * a file part; without one it is a plain field.
     * {@code contentEncoding} is {@code TEXT} (default, UTF-8) or
     * {@code BASE64} (rendered value is base64-decoded to raw bytes).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MultipartPart(
            String name,
            String filenameTemplate,
            String contentType,
            String valueTemplate,
            String contentEncoding) {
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
            String sql,
            ResiliencePolicy resilience,
            MultipartSpec multipart) {

        /** Pre-Q4 operation shape (no resilience / multipart). */
        public OperationDefinition(
                String key, String type, String method, String pathTemplate,
                Map<String, String> headers, String bodyTemplate,
                List<ParameterDef> inputParameters,
                List<ParameterDef> outputParameters,
                List<ParameterDef> errorParameters,
                String script, String beanName, String sql) {
            this(key, type, method, pathTemplate, headers, bodyTemplate,
                    inputParameters, outputParameters, errorParameters,
                    script, beanName, sql, null, null);
        }

        public List<ParameterDef> inputs() {
            return inputParameters == null ? List.of() : inputParameters;
        }

        public List<ParameterDef> outputs() {
            return outputParameters == null ? List.of() : outputParameters;
        }
    }
}
