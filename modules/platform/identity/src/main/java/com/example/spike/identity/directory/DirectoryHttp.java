package com.example.spike.identity.directory;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Injectable HTTP seam for directory adapters: wraps the existing
 * HttpTransport (fake in tests) + SecretResolver (secret:// only) and
 * caches client-credentials tokens until shortly before expiry.
 *
 * <p>Every URL is operator-configured (directory base/token URL,
 * pagination next-links returned by the server) and carries a
 * client secret or bearer token, so each call passes the shared
 * {@link EgressGuard} OPERATOR policy before any secret is
 * resolved or header sent (P0-07): https outside dev unless
 * allowlisted, non-public only when allowlisted,
 * metadata/link-local never.
 */
@Component
public class DirectoryHttp {
    private final HttpTransport transport;
    private final SecretResolver secrets;
    private final EgressGuard egressGuard;
    private final ObjectMapper mapper = new ObjectMapper();
    /** Non-null = tenant-authored directory config: secrets resolve
     *  only under a binding for this tenant + exact destination. */
    private final String tenantId;
    /** Robert L51: cap cached-token lifetime so secret rotation
     *  under the same ref takes effect even when the IdP grants a
     *  very long expires_in. */
    static final long TOKEN_CACHE_CAP_SECONDS = 600;
    private volatile String cachedToken;
    private volatile String cachedTokenKey;
    private volatile Instant tokenExpiresAt = Instant.EPOCH;

    @Autowired
    public DirectoryHttp(HttpTransport transport, SecretResolver secrets,
                         EgressGuard egressGuard) {
        this(transport, secrets, egressGuard, null);
    }

    private DirectoryHttp(HttpTransport transport, SecretResolver secrets,
                          EgressGuard egressGuard, String tenantId) {
        this.transport = transport;
        this.secrets = secrets;
        this.egressGuard = egressGuard;
        this.tenantId = tenantId;
    }

    /** Tenant-scoped copy: own token cache, tenant-bound secrets. */
    public DirectoryHttp forTenant(String tenant) {
        return new DirectoryHttp(transport, secrets, egressGuard, tenant);
    }

    public String tenantId() { return tenantId; }

    private SecretContext secretContext(String destinationUrl) {
        SecretContext.Destination destination =
                SecretContext.Destination.fromUrl(destinationUrl);
        if (tenantId == null) {
            return SecretContext.operator(
                    SecretContext.Purpose.OPERATOR, destination);
        }
        if (destination == null) {
            throw new DirectoryException("Tenant directory secret needs "
                    + "an exact destination URL (fail closed)");
        }
        return SecretContext.tenant(tenantId,
                SecretContext.Purpose.IDENTITY_DIRECTORY, destination);
    }

    /** Direct construction (tests): strict guard, no allowlist. */
    public DirectoryHttp(HttpTransport transport, SecretResolver secrets) {
        this(transport, secrets,
                new EgressGuard(EgressGuard.defaultResolver()));
    }

    /**
     * OPERATOR egress check for adapters that must call
     * HttpTransport directly (password grant, SSWS header).
     * Call before resolving any secret for the URL.
     */
    public EgressTarget checkOperatorUrl(String url) {
        try {
            return egressGuard.checkOperator(url);
        } catch (EgressBlockedException e) {
            throw new DirectoryException(e.getMessage(), e);
        }
    }

    public String secret(String ref) {
        return secret(ref, null);
    }

    /** Secret sent to {@code destinationUrl}; tenant config is bound
     *  to tenant + that exact destination, operator config is not. */
    public String secret(String ref, String destinationUrl) {
        if (ref == null || ref.isBlank()) {
            throw new DirectoryException("Missing secret:// reference in directory configuration");
        }
        if (!ref.startsWith("secret://")) {
            throw new DirectoryException("Directory secrets must be secret:// references, not raw values");
        }
        return secrets.resolve(secretContext(destinationUrl), ref);
    }

    /** OAuth2 client credentials; secret resolved from secret://, token cached. */
    public synchronized String clientCredentialsToken(String tokenUrl, String clientId,
                                                      String clientSecretRef, String scope) {
        // Guard before the cache and before resolving the secret.
        checkOperatorUrl(tokenUrl);
        // Cache key carries endpoint + client + secret reference +
        // scope: rotating the secret ref or moving the endpoint
        // must never serve a token minted under the old scope.
        String key = tokenUrl + "|" + clientId + "|"
                + clientSecretRef + "|" + scope;
        if (key.equals(cachedTokenKey) && cachedToken != null
                && tokenExpiresAt.isAfter(Instant.now().plusSeconds(30))) {
            return cachedToken;
        }
        String form = "grant_type=client_credentials"
                + "&client_id=" + enc(clientId)
                + "&client_secret=" + enc(secrets.resolve(
                        secretContext(tokenUrl),
                        clientSecretRef))
                + (scope == null || scope.isBlank() ? "" : "&scope=" + enc(scope));
        JsonNode node = send("POST", tokenUrl,
                Map.of("Content-Type", "application/x-www-form-urlencoded"), form);
        JsonNode token = node.get("access_token");
        if (token == null || token.asText().isBlank()) {
            throw new DirectoryException("Token endpoint returned no access_token: " + tokenUrl);
        }
        cachedToken = token.asText();
        cachedTokenKey = key;
        long expiresIn = node.path("expires_in").asLong(3600);
        tokenExpiresAt = Instant.now().plusSeconds(Math.min(
                TOKEN_CACHE_CAP_SECONDS, Math.max(60, expiresIn)));
        return cachedToken;
    }

    public JsonNode getJson(String url, String bearerToken) {
        return getJson(url, bearerToken, Map.of());
    }

    public JsonNode getJson(String url, String bearerToken,
                            Map<String, String> extraHeaders) {
        Map<String, String> headers = new java.util.LinkedHashMap<>(extraHeaders);
        headers.put("Authorization", "Bearer " + bearerToken);
        headers.put("Accept", "application/json");
        return send("GET", url, headers, null);
    }

    /** POST JSON with bearer auth (Graph $batch, SCIM .search style calls). */
    public JsonNode postJson(String url, String bearerToken, String jsonBody) {
        return send("POST", url, Map.of("Authorization", "Bearer " + bearerToken,
                "Accept", "application/json",
                "Content-Type", "application/json"), jsonBody);
    }

    private JsonNode send(String method, String url, Map<String, String> headers, String body) {
        EgressTarget target = checkOperatorUrl(url);
        try {
            HttpTransport.Response response =
                    transport.send(target, method, headers, body);
            if (response.status() >= 400) {
                throw new DirectoryException("Directory HTTP " + response.status() + " for " + stripQuery(url), response.status());
            }
            return mapper.readTree(response.body() == null || response.body().isBlank() ? "{}" : response.body());
        } catch (DirectoryException e) {
            throw e;
        } catch (Exception e) {
            throw new DirectoryException("Directory HTTP call failed for " + stripQuery(url) + ": " + e.getMessage(), e);
        }
    }

    public static String enc(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String stripQuery(String url) {
        int q = url == null ? -1 : url.indexOf('?');
        return q < 0 ? url : url.substring(0, q);
    }
}
