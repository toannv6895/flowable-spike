package com.example.spike.serviceregistry.application;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.secrets.api.SecretRefs;
import com.example.spike.serviceregistry.api.ServiceTypes;
import org.springframework.stereotype.Component;

/**
 * Validates a service definition before it is deployed.
 *
 * <p>P0 (design §3.4 / adversarial P0-11): credential material must
 * not be authored into a definition — definitions are versioned,
 * exported and shown in Design. A credential-named operation header
 * may only carry a {@code secret://} reference or a pure
 * {@code {{template}}} (optionally behind an auth scheme word such as
 * {@code Bearer {{token}}}); a literal credential is rejected.
 * URLs (baseUrl, OAuth2 token URLs) must not embed userinfo.
 * The proper path for a real credential is the auth profile's
 * {@code secretRef} (resolved by AuthApplier at call time).
 */
@Component
public class DefinitionValidator {

    /** Header names that carry credentials by convention. */
    private static final Set<String> CREDENTIAL_HEADERS = Set.of(
            "authorization", "proxy-authorization", "x-api-key",
            "api-key", "apikey", "x-auth-token", "x-access-token",
            "x-amz-security-token", "private-token", "x-csrf-token",
            "cookie", "set-cookie");
    /** Name fragments that mark a header as credential-bearing. */
    private static final Set<String> CREDENTIAL_FRAGMENTS = Set.of(
            "password", "passwd", "secret", "credential", "apikey",
            "accesstoken", "privatekey", "clientsecret", "authorization");

    public void validate(ServiceDefinition definition) {
        if (definition.key() == null || definition.key().isBlank()) {
            throw invalid("Service key is required");
        }
        if (definition.operations() == null || definition.operations().isEmpty()) {
            throw invalid("At least one operation is required");
        }
        if (ServiceTypes.REST.equals(definition.effectiveType())
                && (definition.baseUrl() == null || definition.baseUrl().isBlank())) {
            throw invalid("REST service requires baseUrl");
        }
        rejectUrlUserinfo(definition.baseUrl(), "baseUrl");
        if (definition.auth() != null) {
            rejectUrlUserinfo(definition.auth().tokenUrl(), "auth.tokenUrl");
            rejectUrlUserinfo(definition.auth().tokenExchangeUrl(),
                    "auth.tokenExchangeUrl");
            // Tenant-authored refs are secret://<name> only; the
            // operator binding decides the backend store path.
            validateTenantSecretRef(definition.auth().secretRef(),
                    "auth.secretRef");
            validateTenantSecretRef(
                    definition.auth().clientSecretRef(),
                    "auth.clientSecretRef");
            validateTenantSecretRef(definition.auth().clientCertRef(),
                    "auth.clientCertRef");
            validateTenantSecretRef(
                    definition.auth().clientCertPasswordRef(),
                    "auth.clientCertPasswordRef");
            validateTenantSecretRef(definition.auth().caCertRef(),
                    "auth.caCertRef");
            validateDigest(definition);
            validateMtls(definition);
            validateOAuthClientKey(definition.auth());
        }
        definition.operations().forEach((opKey, op) -> {
            for (ServiceDefinition.ParameterDef param : op.inputs()) {
                if (param.name() == null || param.name().isBlank()) {
                    throw invalid("Input parameter name is required in operation " + opKey);
                }
            }
            if (op.headers() != null) {
                op.headers().forEach((name, value) ->
                        validateHeader(opKey, name, value));
            }
            validateResilience(opKey, op.resilience());
            validateMultipart(opKey, op.multipart());
        });
    }

    private void validateHeader(String opKey, String name, String value) {
        if (name == null || value == null || value.isBlank()
                || !isCredentialHeader(name)) {
            return;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("secret://")) {
            if (SecretRefs.tenantName(trimmed) == null) {
                throw invalid("Header '" + name + "' in operation "
                        + opKey + " secret reference must be "
                        + "secret://<name> (no env/store path, "
                        + "no secret://tenant/<name> free-form)");
            }
            return;
        }
        if (isPureTemplate(trimmed)) {
            return;
        }
        throw invalid("Header '" + name + "' in operation " + opKey
                + " must not carry a plain credential; use the auth "
                + "profile secretRef (secret://...) or a {{template}}");
    }

    /**
     * True when removing every {@code {{...}}} placeholder leaves only
     * an optional auth scheme word and separators — i.e. no literal
     * credential material remains in the authored value.
     */
    static boolean isPureTemplate(String value) {
        if (!value.contains("{{")) {
            return false;
        }
        String literal = value.replaceAll("\\{\\{[^}]*}}", "").trim();
        return literal.matches("(?i)(bearer|basic|token)?[\\s:=]*");
    }

    static boolean isCredentialHeader(String name) {
        String normalized = name.toLowerCase(Locale.ROOT).trim();
        if (CREDENTIAL_HEADERS.contains(normalized)) {
            return true;
        }
        String compact = normalized.replace("-", "").replace("_", "");
        return CREDENTIAL_FRAGMENTS.stream().anyMatch(compact::contains);
    }

    private void validateTenantSecretRef(String ref, String field) {
        if (ref == null || ref.isBlank()) {
            return;
        }
        if (SecretRefs.isTenantStoreReference(ref)) {
            // Design 2026-12-24 D3: a free-form tenant-store
            // reference in a designer definition would let the
            // designer point an operator-provisioned secret at
            // a destination of their choosing. Tenant-store
            // secrets resolve only through a binding record
            // (OAuth client registry, git policy/environment).
            throw invalid(field + " must not be "
                    + "secret://tenant/<name> in a definition; "
                    + "register an OAuth client in Hub and "
                    + "reference it with auth.oauthClientKey");
        }
        if (SecretRefs.tenantName(ref) == null) {
            throw invalid(field + " must be secret://<name> "
                    + "(no env/store path or field; the operator "
                    + "binding decides the backend)");
        }
    }

    /**
     * Registry reference (design 2026-12-24 D5): with
     * {@code oauthClientKey} the registered client is the
     * single source for tokenUrl/clientId/clientSecretRef/
     * tokenExchangeUrl, so the inline fields must be blank.
     * Scope, audience and propagation mode stay per-service
     * profile settings, bounded by the registered ceilings at
     * runtime. Existence/tenant of the client is a runtime
     * lookup (fail-closed, no oracle), not a definition-time
     * check.
     */
    private void validateOAuthClientKey(
            ServiceDefinition.AuthProfile auth) {
        String key = auth.oauthClientKey();
        if (key == null || key.isBlank()) {
            return;
        }
        if (!"OAUTH2".equalsIgnoreCase(
                auth.type() == null ? "" : auth.type())) {
            throw invalid("auth.oauthClientKey requires "
                    + "auth type OAUTH2");
        }
        if (!key.trim().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            throw invalid("auth.oauthClientKey must be a "
                    + "registered OAuth client key");
        }
        if (isSet(auth.tokenUrl()) || isSet(auth.clientId())
                || isSet(auth.clientSecretRef())
                || isSet(auth.tokenExchangeUrl())) {
            throw invalid("auth.oauthClientKey cannot be "
                    + "combined with inline auth.tokenUrl, "
                    + "auth.clientId, auth.clientSecretRef or "
                    + "auth.tokenExchangeUrl; the registered "
                    + "client supplies them");
        }
        if ("PASSTHROUGH".equalsIgnoreCase(
                auth.propagationMode() == null ? ""
                        : auth.propagationMode())) {
            throw invalid("auth.oauthClientKey cannot be "
                    + "combined with PASSTHROUGH propagation");
        }
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    private void rejectUrlUserinfo(String url, String field) {
        if (url == null || url.isBlank()) {
            return;
        }
        try {
            if (URI.create(url.trim()).getUserInfo() != null) {
                throw invalid(field + " must not embed credentials "
                        + "(userinfo); use the auth profile secretRef");
            }
        } catch (IllegalArgumentException e) {
            // Unparseable URL is the SSRF/egress layer's error to
            // report; a literal user:pass@ still must not slip by.
            String trimmed = url.trim();
            int scheme = trimmed.indexOf("://");
            int at = trimmed.indexOf('@');
            int slash = scheme < 0 ? -1 : trimmed.indexOf('/', scheme + 3);
            if (scheme >= 0 && at > scheme && (slash < 0 || at < slash)) {
                throw invalid(field + " must not embed credentials "
                        + "(userinfo); use the auth profile secretRef");
            }
        }
    }

    /** Q4: DIGEST needs a username and a secret:// password. */
    private void validateDigest(ServiceDefinition definition) {
        ServiceDefinition.AuthProfile auth = definition.auth();
        if (!"DIGEST".equalsIgnoreCase(
                auth.type() == null ? "" : auth.type())) {
            return;
        }
        if (!isSet(auth.username()) || !isSet(auth.secretRef())) {
            throw invalid("auth type DIGEST requires auth.username "
                    + "and auth.secretRef (secret://<name>)");
        }
    }

    /** Q4: mTLS material only over https; cert needs its password ref pairing checked at runtime. */
    private void validateMtls(ServiceDefinition definition) {
        ServiceDefinition.AuthProfile auth = definition.auth();
        if (!auth.hasMtls()) {
            return;
        }
        String baseUrl = definition.baseUrl();
        if (baseUrl == null
                || !baseUrl.trim().toLowerCase(Locale.ROOT)
                        .startsWith("https://")) {
            throw invalid("mTLS references (auth.clientCertRef / "
                    + "auth.caCertRef) require an https baseUrl");
        }
    }

    /** Q4: resilience ranges; caps mirror the executor ceilings. */
    private void validateResilience(String opKey,
            ServiceDefinition.ResiliencePolicy policy) {
        if (policy == null) {
            return;
        }
        requireRange(opKey, "resilience.maxAttempts",
                policy.maxAttempts(), 1, 5);
        requireRange(opKey, "resilience.initialBackoffMs",
                policy.initialBackoffMs(), 0, 60_000);
        requireRange(opKey, "resilience.maxBackoffMs",
                policy.maxBackoffMs(), 0, 300_000);
        requireRange(opKey, "resilience.connectTimeoutMs",
                policy.connectTimeoutMs(), 100, 30_000);
        requireRange(opKey, "resilience.requestTimeoutMs",
                policy.requestTimeoutMs(), 100, 120_000);
        if (policy.backoffMultiplier() != null
                && (policy.backoffMultiplier() < 1.0
                        || policy.backoffMultiplier() > 10.0)) {
            throw invalid("resilience.backoffMultiplier in operation "
                    + opKey + " must be between 1 and 10");
        }
        if (policy.retryOnStatus() != null) {
            for (Integer status : policy.retryOnStatus()) {
                if (status == null || status < 400 || status > 599) {
                    throw invalid("resilience.retryOnStatus in "
                            + "operation " + opKey
                            + " must contain HTTP error statuses");
                }
            }
        }
        ServiceDefinition.CircuitBreakerPolicy breaker =
                policy.circuitBreaker();
        if (breaker != null) {
            requireRange(opKey,
                    "resilience.circuitBreaker.failureThreshold",
                    breaker.failureThreshold(), 1, 100);
            requireRange(opKey,
                    "resilience.circuitBreaker.openDurationMs",
                    breaker.openDurationMs(), 100, 3_600_000);
            requireRange(opKey,
                    "resilience.circuitBreaker.halfOpenPermittedCalls",
                    breaker.halfOpenPermittedCalls(), 1, 10);
        }
    }

    /** Q4: multipart parts and size cap (hard ceiling 64 MiB). */
    private void validateMultipart(String opKey,
            ServiceDefinition.MultipartSpec spec) {
        if (spec == null) {
            return;
        }
        if (spec.parts() == null || spec.parts().isEmpty()) {
            throw invalid("multipart.parts in operation " + opKey
                    + " must contain at least one part");
        }
        requireRange(opKey, "multipart.maxTotalBytes",
                spec.maxTotalBytes(), 1, 64L * 1024 * 1024);
        for (ServiceDefinition.MultipartPart part : spec.parts()) {
            if (!isSet(part.name())
                    || part.name().matches(".*[\"\\r\\n].*")) {
                throw invalid("multipart part name in operation "
                        + opKey + " is required and must not contain "
                        + "quotes or line breaks");
            }
            String encoding = part.contentEncoding();
            if (encoding != null && !encoding.isBlank()
                    && !"TEXT".equalsIgnoreCase(encoding)
                    && !"BASE64".equalsIgnoreCase(encoding)) {
                throw invalid("multipart part '" + part.name()
                        + "' contentEncoding in operation " + opKey
                        + " must be TEXT or BASE64");
            }
        }
    }

    private void requireRange(String opKey, String field, Number value,
                              long min, long max) {
        if (value != null
                && (value.longValue() < min || value.longValue() > max)) {
            throw invalid(field + " in operation " + opKey
                    + " must be between " + min + " and " + max);
        }
    }

    private ServiceRegistryException invalid(String message) {
        return new ServiceRegistryException(ErrorCodes.DEFINITION_INVALID, 400, message);
    }
}
