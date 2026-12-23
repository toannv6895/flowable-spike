package com.example.spike.serviceregistry.execution;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.AuthTypes;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.web.api.HttpConstants;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Fetches and caches OAuth2 access tokens per service. Modes:
 * client-credentials (default), ON_BEHALF_OF (Entra jwt-bearer grant
 * with the caller's token as assertion), TOKEN_EXCHANGE (RFC 8693
 * subject_token) and PASSTHROUGH (caller's token as-is). Audience
 * and scope come from the auth profile; the user token is read from
 * {@link CurrentUserContext} (set by security filters), is only sent
 * to the configured token endpoint, and is never logged or returned
 * to API callers. Cache keys hash the user token.
 */
@Component
public class OAuth2TokenProvider {

    private static final String ACCESS_TOKEN_FIELD = "access_token";

    private final HttpTransport transport;
    private final SecretResolver secretResolver;
    private final UrlCodec urlCodec;
    private final CurrentUserContext userContext;
    private final SsrfGuard ssrfGuard;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private record CachedToken(String value,
                               java.time.Instant expiresAt) {
    }

    private static final int MAX_CACHE_ENTRIES = 1024;
    private static final long MAX_TOKEN_CACHE_SECONDS = 3600;
    private static final long DEFAULT_TOKEN_CACHE_SECONDS = 300;
    private final Map<String, CachedToken> tokenCache =
            new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public OAuth2TokenProvider(HttpTransport transport,
            SecretResolver secretResolver, UrlCodec urlCodec,
            ObjectProvider<CurrentUserContext> userContext,
            SsrfGuard ssrfGuard) {
        this.transport = transport;
        this.secretResolver = secretResolver;
        this.urlCodec = urlCodec;
        this.userContext = userContext == null ? null
                : userContext.getIfAvailable();
        this.ssrfGuard = ssrfGuard;
    }

    public OAuth2TokenProvider(HttpTransport transport,
            SecretResolver secretResolver, UrlCodec urlCodec,
            ObjectProvider<CurrentUserContext> userContext) {
        this(transport, secretResolver, urlCodec, userContext,
                new SsrfGuard(""));
    }

    public OAuth2TokenProvider(HttpTransport transport,
            SecretResolver secretResolver, UrlCodec urlCodec) {
        this(transport, secretResolver, urlCodec, null);
    }

    public String token(ServiceDefinition definition,
            ServiceDefinition.AuthProfile auth) {
        return token(definition, auth, definition.baseUrl());
    }

    /**
     * Token for a call whose final destination is
     * {@code destinationUrl}. The client secret scope binds to the
     * token endpoint; the token cache key additionally carries the
     * final destination so a token minted for one origin is never
     * replayed to another.
     */
    public String token(ServiceDefinition definition,
            ServiceDefinition.AuthProfile auth, String destinationUrl) {
        var override = userContext == null ? null
                : userContext.propagationOverride();
        if (override != null) {
            auth = new ServiceDefinition.AuthProfile(auth.type(),
                    auth.username(), auth.secretRef(), auth.headerName(),
                    auth.tokenUrl(), auth.clientId(), auth.clientSecretRef(),
                    override.scope() != null ? override.scope() : auth.scope(),
                    override.mode() != null ? override.mode()
                            : auth.propagationMode(),
                    override.audience() != null ? override.audience()
                            : auth.audience(),
                    auth.tokenExchangeUrl());
        }
        String mode = auth.propagationMode() == null
                ? AuthTypes.PROPAGATION_NONE
                : auth.propagationMode().trim().toUpperCase();
        if (AuthTypes.PROPAGATION_PASSTHROUGH.equals(mode)) {
            return requireUserToken(definition);
        }
        // The token endpoint is designer-defined and receives the
        // client secret and, in OBO/token-exchange modes, the real
        // user token: guard it (USER_DEFINED) before the cache is
        // consulted and before any secret is resolved (P0-05).
        String endpoint = tokenEndpoint(auth);
        ssrfGuard.check(endpoint);
        // Resolve (scope-check) the client secret before any cache
        // hit: a revoked/rebound secret must not keep serving a
        // token minted under the old scope.
        String clientSecret = null;
        if (auth.clientSecretRef() != null
                && !auth.clientSecretRef().isBlank()) {
            clientSecret = secretResolver.resolve(
                    SecretContext.tenant(definition.effectiveTenant(),
                            SecretContext.Purpose.SERVICE_OAUTH2,
                            SecretContext.Destination.fromUrl(endpoint)),
                    auth.clientSecretRef());
        }
        String userToken = AuthTypes.PROPAGATION_NONE.equals(mode)
                ? null : requireUserToken(definition);
        SecretContext.Destination destination =
                SecretContext.Destination.fromUrl(destinationUrl);
        String cacheKey = definition.effectiveTenant() + ":"
                + definition.key() + ":" + definition.version() + ":"
                + mode + ":"
                + String.valueOf(auth.audience()) + ":"
                + String.valueOf(auth.scope()) + ":"
                + (userToken == null ? "-" : hash(userToken)) + ":"
                + endpoint + ":" + String.valueOf(auth.clientId()) + ":"
                + String.valueOf(auth.clientSecretRef()) + ":"
                + destination;
        java.time.Instant now = java.time.Instant.now();
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.value();
        }
        if (cached != null) {
            tokenCache.remove(cacheKey, cached);
        }
        ServiceDefinition.AuthProfile effectiveAuth = auth;
        String secret = clientSecret;
        CachedToken fetched = fetchToken(definition, effectiveAuth, mode,
                userToken, secret);
        if (fetched.expiresAt().isAfter(now)) {
            evictCache(now);
            tokenCache.put(cacheKey, fetched);
        }
        return fetched.value();
    }

    private void evictCache(java.time.Instant now) {
        tokenCache.entrySet().removeIf(
                entry -> !now.isBefore(entry.getValue().expiresAt()));
        while (tokenCache.size() >= MAX_CACHE_ENTRIES) {
            var iterator = tokenCache.keySet().iterator();
            if (!iterator.hasNext()) {
                return;
            }
            iterator.next();
            iterator.remove();
        }
    }

    private String requireUserToken(ServiceDefinition definition) {
        String token = userContext == null ? null
                : userContext.userAccessToken();
        if (token == null || token.isBlank()) {
            throw new ServiceRegistryException(ErrorCodes.OAUTH2_TOKEN_FAILED,
                    401, "Token propagation for " + definition.key()
                    + " requires an authenticated user token"
                    + " (no BFF session/Bearer in context)");
        }
        return token;
    }

    private static String tokenEndpoint(
            ServiceDefinition.AuthProfile auth) {
        return auth.tokenExchangeUrl() != null
                && !auth.tokenExchangeUrl().isBlank()
                ? auth.tokenExchangeUrl() : auth.tokenUrl();
    }

    private CachedToken fetchToken(ServiceDefinition definition,
            ServiceDefinition.AuthProfile auth, String mode,
            String userToken, String clientSecret) {
        String endpoint = tokenEndpoint(auth);
        // Defense in depth: guard already ran before the client
        // secret was scope-checked/resolved in token(); re-check at
        // the point of send and pin that target into the transport,
        // so the secret only leaves to checked addresses.
        EgressTarget target = ssrfGuard.check(endpoint);
        StringBuilder form = new StringBuilder();
        switch (mode) {
            case AuthTypes.PROPAGATION_ON_BEHALF_OF -> form
                    .append("grant_type=")
                    .append(urlCodec.encode(
                            "urn:ietf:params:oauth:grant-type:jwt-bearer"))
                    .append("&assertion=").append(urlCodec.encode(userToken))
                    .append("&requested_token_use=on_behalf_of");
            case AuthTypes.PROPAGATION_TOKEN_EXCHANGE -> form
                    .append("grant_type=")
                    .append(urlCodec.encode(
                            "urn:ietf:params:oauth:grant-type:token-exchange"))
                    .append("&subject_token=")
                    .append(urlCodec.encode(userToken))
                    .append("&subject_token_type=")
                    .append(urlCodec.encode(
                            "urn:ietf:params:oauth:token-type:access_token"))
                    .append("&requested_token_type=")
                    .append(urlCodec.encode(
                            "urn:ietf:params:oauth:token-type:access_token"));
            default -> form.append("grant_type=client_credentials");
        }
        form.append("&client_id=").append(urlCodec.encode(auth.clientId()));
        if (clientSecret != null) {
            form.append("&client_secret=")
                    .append(urlCodec.encode(clientSecret));
        }
        if (auth.scope() != null && !auth.scope().isBlank()) {
            form.append("&scope=").append(urlCodec.encode(auth.scope()));
        }
        if (auth.audience() != null && !auth.audience().isBlank()) {
            form.append("&audience=")
                    .append(urlCodec.encode(auth.audience()));
            // Entra OBO also accepts resource= for v1 endpoints.
            form.append("&resource=")
                    .append(urlCodec.encode(auth.audience()));
        }
        try {
            HttpTransport.Response response = transport.send(
                    target, HttpMethods.POST,
                    Map.of(HttpConstants.CONTENT_TYPE,
                            HttpConstants.APPLICATION_FORM_URLENCODED),
                    form.toString());
            JsonNode node = objectMapper.readTree(response.body());
            if (response.status() >= 400 || !node.has(ACCESS_TOKEN_FIELD)) {
                throw new ServiceRegistryException(
                        ErrorCodes.OAUTH2_TOKEN_FAILED, response.status(),
                        "OAuth2 token request failed for " + definition.key()
                        + " mode=" + mode);
            }
            long expiresIn = node.hasNonNull("expires_in")
                    ? node.get("expires_in").asLong(
                            DEFAULT_TOKEN_CACHE_SECONDS)
                    : DEFAULT_TOKEN_CACHE_SECONDS;
            long ttl = Math.max(0, Math.min(MAX_TOKEN_CACHE_SECONDS,
                    expiresIn) - 30);
            return new CachedToken(node.get(ACCESS_TOKEN_FIELD).asText(),
                    java.time.Instant.now().plusSeconds(ttl));
        } catch (ServiceRegistryException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceRegistryException(
                    ErrorCodes.OAUTH2_TOKEN_FAILED, 0, e.getMessage());
        }
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
