package com.example.spike.serviceregistry.execution;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.OAuthClientRuntime;
import com.example.spike.secrets.api.OAuthTokenRevocationPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.api.AuthTypes;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpConstants;
import com.example.spike.web.api.HttpTransport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Fetches and caches OAuth2 access tokens per service. Modes:
 * client-credentials (default), ON_BEHALF_OF (Entra jwt-bearer
 * grant with the caller's token as assertion), TOKEN_EXCHANGE
 * (RFC 8693 subject_token) and PASSTHROUGH (caller's token
 * as-is, legacy inline profiles only).
 *
 * <p>Two client sources (design 2026-12-24 §3.4): a profile
 * with {@code oauthClientKey} uses the tenant's registered
 * client — the binding record that authorizes resolving its
 * secret reference, including {@code secret://tenant/<name>},
 * for the registered token endpoint. The registry is read on
 * every call (no configuration cache), the endpoint passes the
 * OPERATOR egress guard and is pinned before the secret is
 * resolved through {@link BoundSecretPort} with an explicit
 * tenant/purpose/destination context, and only then is the
 * token cache consulted; its key carries
 * {@code clientKey:client.version:fingerprint}, so rotate,
 * edit, disable and delete all take effect on the next call in
 * every instance. Requested scope must stay within the
 * registered ceiling, audience must match the registered
 * audience, and the propagation mode must be allowed — all
 * checked before any secret resolution or token request.
 *
 * <p>Legacy inline profiles ({@code tokenUrl/clientId/
 * clientSecretRef} on the definition) keep working as a
 * deprecated path with the USER_DEFINED egress guard; a
 * free-form {@code secret://tenant/<name>} inline reference
 * fails closed at runtime exactly as validation rejects it.
 * The user token is read from {@link CurrentUserContext}, is
 * only sent to the configured token endpoint, and is never
 * logged or returned to API callers; cache keys hash it.
 * Token-endpoint failures surface status and a generic code
 * only — the endpoint body/message is never echoed.
 *
 * <p>Revocation (2026-12-24): a registry-minted token is
 * recorded in the minted-token ledger
 * ({@link OAuthTokenRevocationPort}) before it may be cached
 * or served; if disable/rotate/delete landed while the mint
 * was in flight the token is discarded, its provider
 * revocation is queued, and the call fails closed. A cached
 * token is served only after a denylist check, and cache
 * entries of superseded client versions are evicted on sight.
 * Without the revocation port a registry profile fails
 * closed — no ledger, no mint. Legacy inline profiles and
 * PASSTHROUGH user tokens are not minted here and are not
 * recorded.
 */
@Component
public class OAuth2TokenProvider {

    private static final String ACCESS_TOKEN_FIELD = "access_token";
    private static final int MAX_CACHE_ENTRIES = 1024;
    private static final long MAX_TOKEN_CACHE_SECONDS = 3600;
    private static final long DEFAULT_TOKEN_CACHE_SECONDS = 300;

    private final HttpTransport transport;
    private final BoundSecretPort boundSecrets;
    private final UrlCodec urlCodec;
    private final CurrentUserContext userContext;
    private final SsrfGuard ssrfGuard;
    private final OAuthClientRuntime oauthClients;
    private final OAuthTokenRevocationPort revocation;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private record CachedToken(String value,
                               java.time.Instant expiresAt,
                               String refreshToken,
                               java.time.Instant providerExpiresAt) {
    }

    private final Map<String, CachedToken> tokenCache =
            new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<CachedToken>>
            inFlight = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public OAuth2TokenProvider(HttpTransport transport,
            BoundSecretPort boundSecrets, UrlCodec urlCodec,
            ObjectProvider<CurrentUserContext> userContext,
            SsrfGuard ssrfGuard,
            OAuthClientRuntime oauthClients,
            OAuthTokenRevocationPort revocation) {
        this.transport = transport;
        this.boundSecrets = boundSecrets;
        this.urlCodec = urlCodec;
        this.userContext = userContext == null ? null
                : userContext.getIfAvailable();
        this.ssrfGuard = ssrfGuard;
        this.oauthClients = oauthClients;
        this.revocation = revocation;
    }

    /** Without a revocation ledger registry profiles fail
     * closed; legacy inline profiles keep working. */
    public OAuth2TokenProvider(HttpTransport transport,
            BoundSecretPort boundSecrets, UrlCodec urlCodec,
            ObjectProvider<CurrentUserContext> userContext,
            SsrfGuard ssrfGuard,
            OAuthClientRuntime oauthClients) {
        this(transport, boundSecrets, urlCodec, userContext,
                ssrfGuard, oauthClients, null);
    }

    /** Test/legacy construction over a plain secret resolver. */
    public OAuth2TokenProvider(HttpTransport transport,
            SecretResolver secretResolver, UrlCodec urlCodec,
            ObjectProvider<CurrentUserContext> userContext,
            SsrfGuard ssrfGuard) {
        this(transport, boundAdapter(secretResolver), urlCodec,
                userContext, ssrfGuard, null, null);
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

    /**
     * Adapter for direct construction in tests: resolves like
     * the bound port for legacy references and fingerprints the
     * value; a tenant-store reference fails closed here too.
     */
    private static BoundSecretPort boundAdapter(
            SecretResolver secretResolver) {
        return (context, secretRef) -> {
            if (secretRef != null && secretRef.startsWith(
                    "secret://tenant/")) {
                throw new BoundSecretPort
                        .SecretNotFoundException();
            }
            String value = secretResolver == null ? null
                    : secretResolver.resolve(context, secretRef);
            if (value == null) {
                throw new BoundSecretPort
                        .SecretNotFoundException();
            }
            return new BoundSecretPort.ResolvedSecret(value,
                    "op:" + hash(value));
        };
    }

    public String token(ServiceDefinition definition,
            ServiceDefinition.AuthProfile auth) {
        return token(definition, auth, definition.baseUrl());
    }

    /**
     * Token for a call whose final destination is
     * {@code destinationUrl}. The client secret scope binds to
     * the token endpoint; the token cache key additionally
     * carries the final destination so a token minted for one
     * origin is never replayed to another.
     */
    public String token(ServiceDefinition definition,
            ServiceDefinition.AuthProfile auth,
            String destinationUrl) {
        var override = userContext == null ? null
                : userContext.propagationOverride();
        if (override != null) {
            auth = new ServiceDefinition.AuthProfile(auth.type(),
                    auth.username(), auth.secretRef(),
                    auth.headerName(), auth.tokenUrl(),
                    auth.clientId(), auth.clientSecretRef(),
                    override.scope() != null ? override.scope()
                            : auth.scope(),
                    override.mode() != null ? override.mode()
                            : auth.propagationMode(),
                    override.audience() != null
                            ? override.audience() : auth.audience(),
                    auth.tokenExchangeUrl(),
                    auth.oauthClientKey());
        }
        String mode = auth.propagationMode() == null
                ? AuthTypes.PROPAGATION_NONE
                : auth.propagationMode().trim().toUpperCase();
        boolean registry = auth.oauthClientKey() != null
                && !auth.oauthClientKey().isBlank();
        if (!registry
                && AuthTypes.PROPAGATION_PASSTHROUGH.equals(mode)) {
            return requireUserToken(definition);
        }

        OAuthClientRuntime.ClientConfig client = null;
        String endpoint;
        String clientId;
        String clientSecretRef;
        String scope;
        String audience;
        String authMethod = "CLIENT_SECRET_POST";
        if (registry) {
            client = registeredClient(definition,
                    auth.oauthClientKey().trim());
            // Ceilings are checked before egress, secret
            // resolution and any token request.
            if (!client.allowedPropagationModes().contains(mode)) {
                throw tokenFailed(definition, 401);
            }
            scope = isSet(auth.scope()) ? auth.scope().trim()
                    : client.scope();
            if (isSet(client.scope()) && isSet(auth.scope())
                    && !tokens(client.scope())
                            .containsAll(tokens(auth.scope()))) {
                throw tokenFailed(definition, 401);
            }
            audience = isSet(auth.audience())
                    ? auth.audience().trim() : client.audience();
            if (isSet(client.audience()) && isSet(auth.audience())
                    && !client.audience().trim()
                            .equals(auth.audience().trim())) {
                throw tokenFailed(definition, 401);
            }
            endpoint = isSet(client.tokenExchangeUrl())
                    ? client.tokenExchangeUrl() : client.tokenUrl();
            clientId = client.clientId();
            clientSecretRef = client.clientSecretRef();
            authMethod = client.authMethod();
        } else {
            endpoint = tokenEndpoint(auth);
            clientId = auth.clientId();
            clientSecretRef = auth.clientSecretRef();
            scope = auth.scope();
            audience = auth.audience();
        }

        // The token endpoint receives the client secret and, in
        // OBO/token-exchange modes, the real user token: guard
        // it and pin the checked target before the cache is
        // consulted and before any secret is resolved. Registry
        // endpoints are operator-authored (OPERATOR trust,
        // https unless allowlisted); inline endpoints are
        // designer-defined (USER_DEFINED, as before).
        EgressTarget target = registry
                ? ssrfGuard.checkOperator(endpoint)
                : ssrfGuard.check(endpoint);

        // Resolve (scope-check) the client secret before any
        // cache hit: a rotated/disabled/revoked secret must not
        // keep serving a token minted under the old scope, and
        // the fingerprint is part of the cache key.
        BoundSecretPort.ResolvedSecret resolved = null;
        if (!registry && isSet(clientSecretRef)
                && clientSecretRef.trim().startsWith(
                        "secret://tenant/")) {
            // Free-form tenant-store reference in a designer
            // definition: rejected at validation, fail-closed
            // here for definitions that predate the rule. The
            // registry record is the only binding that may
            // authorize a tenant-store client secret.
            throw new ServiceRegistryException(
                    ErrorCodes.SECRET_NOT_FOUND, 0,
                    "No secret configured for the requested scope");
        }
        if (isSet(clientSecretRef)) {
            try {
                resolved = boundSecrets.resolveBound(
                        SecretContext.tenant(
                                definition.effectiveTenant(),
                                SecretContext.Purpose.SERVICE_OAUTH2,
                                SecretContext.Destination
                                        .fromUrl(endpoint)),
                        clientSecretRef.trim());
            } catch (BoundSecretPort.SecretNotFoundException e) {
                throw new ServiceRegistryException(
                        ErrorCodes.SECRET_NOT_FOUND, 0,
                        "No secret configured for the requested "
                                + "scope");
            }
        }
        String userToken = AuthTypes.PROPAGATION_NONE.equals(mode)
                ? null : requireUserToken(definition);
        SecretContext.Destination destination =
                SecretContext.Destination.fromUrl(destinationUrl);
        String cacheKey = registry
                ? definition.effectiveTenant() + ":registry:"
                        + client.clientKey() + ":"
                        + client.version() + ":"
                        + (resolved == null ? "-"
                                : resolved.fingerprint()) + ":"
                        + mode + ":"
                        + String.valueOf(audience) + ":"
                        + String.valueOf(scope) + ":"
                        + (userToken == null ? "-"
                                : hash(userToken)) + ":"
                        + endpoint + ":" + destination
                : definition.effectiveTenant() + ":"
                        + definition.key() + ":"
                        + definition.version() + ":" + mode + ":"
                        + String.valueOf(audience) + ":"
                        + String.valueOf(scope) + ":"
                        + (userToken == null ? "-"
                                : hash(userToken)) + ":"
                        + endpoint + ":"
                        + String.valueOf(clientId) + ":"
                        + String.valueOf(clientSecretRef) + ":"
                        + (resolved == null ? "-"
                                : resolved.fingerprint()) + ":"
                        + destination;
        if (registry && revocation == null) {
            throw tokenFailed(definition, 401);
        }
        java.time.Instant now = java.time.Instant.now();
        if (registry) {
            evictSuperseded(definition.effectiveTenant(),
                    client.clientKey(), client.version());
        }
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            if (!registry || !revocation.isTokenRevoked(
                    definition.effectiveTenant(),
                    client.clientKey(), cached.value())) {
                return cached.value();
            }
            // Denylisted after caching (disable/rotate):
            // evict and fall through; the registry resolve
            // above already decided whether a fresh mint is
            // allowed at all, and recordMinted re-checks it.
            evictClientTokens(definition.effectiveTenant(),
                    client.clientKey());
            cached = null;
        }
        if (cached != null) {
            tokenCache.remove(cacheKey, cached);
        }
        String secret = resolved == null ? null : resolved.value();
        String effectiveScope = scope;
        String effectiveAudience = audience;
        String effectiveAuthMethod = authMethod;
        CachedToken fetched = fetchSingleFlight(cacheKey,
                () -> fetchToken(definition, target, endpoint,
                        mode, userToken, clientId, secret,
                        effectiveScope, effectiveAudience,
                        effectiveAuthMethod));
        if (registry) {
            boolean allowed;
            try {
                allowed = revocation.recordMinted(
                        new OAuthTokenRevocationPort.Minted(
                                definition.effectiveTenant(),
                                client.clientKey(),
                                client.registrationId(),
                                client.version(),
                                resolved == null ? null
                                        : resolved.fingerprint(),
                                fetched.value(),
                                fetched.refreshToken(),
                                fetched.providerExpiresAt(),
                                client.revocationUrl(),
                                client.clientId(),
                                client.clientSecretRef(),
                                client.authMethod()));
            } catch (RuntimeException e) {
                // Ledger unavailable: fail closed with the
                // generic token failure, never serve an
                // unrecorded (unrevocable) token.
                throw tokenFailed(definition, 401);
            }
            if (!allowed) {
                evictClientTokens(definition.effectiveTenant(),
                        client.clientKey());
                throw tokenFailed(definition, 401);
            }
        }
        if (fetched.expiresAt().isAfter(now)) {
            evictCache(now);
            tokenCache.put(cacheKey, fetched);
        }
        return fetched.value();
    }

    /**
     * Drop every cached token of one registered client in
     * this instance (all versions/modes/scopes). Other
     * instances are covered by the versioned cache key, the
     * per-call registry resolve and the denylist check.
     */
    public void evictClientTokens(String tenantId,
                                  String clientKey) {
        String prefix = tenantId + ":registry:" + clientKey + ":";
        tokenCache.keySet().removeIf(
                key -> key.startsWith(prefix));
    }

    private void evictSuperseded(String tenantId,
                                 String clientKey, long version) {
        String prefix = tenantId + ":registry:" + clientKey + ":";
        String current = prefix + version + ":";
        tokenCache.keySet().removeIf(key ->
                key.startsWith(prefix)
                        && !key.startsWith(current));
    }

    /**
     * Single-flight per cache key: concurrent calls for the
     * same key mint once and share the token or the failure;
     * different keys never block each other.
     */
    private CachedToken fetchSingleFlight(String cacheKey,
            java.util.function.Supplier<CachedToken> fetch) {
        if (inFlight.size() >= MAX_CACHE_ENTRIES) {
            return fetch.get();
        }
        CompletableFuture<CachedToken> mine =
                new CompletableFuture<>();
        CompletableFuture<CachedToken> existing =
                inFlight.putIfAbsent(cacheKey, mine);
        if (existing != null) {
            try {
                return existing.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ServiceRegistryException(
                        ErrorCodes.OAUTH2_TOKEN_FAILED, 0,
                        "OAuth2 token request was interrupted");
            } catch (ExecutionException e) {
                if (e.getCause()
                        instanceof ServiceRegistryException sre) {
                    throw sre;
                }
                throw new ServiceRegistryException(
                        ErrorCodes.OAUTH2_TOKEN_FAILED, 0,
                        "OAuth2 token request failed");
            }
        }
        try {
            CachedToken fetched = fetch.get();
            mine.complete(fetched);
            return fetched;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(cacheKey, mine);
        }
    }

    private OAuthClientRuntime.ClientConfig registeredClient(
            ServiceDefinition definition, String key) {
        var client = oauthClients == null
                ? java.util.Optional
                        .<OAuthClientRuntime.ClientConfig>empty()
                : oauthClients.resolveClient(
                        definition.effectiveTenant(), key);
        // Missing, DISABLED, deleted and another tenant's key
        // are one indistinguishable failure; the key itself is
        // not echoed.
        return client.orElseThrow(() -> tokenFailed(definition,
                401));
    }

    private static ServiceRegistryException tokenFailed(
            ServiceDefinition definition, int status) {
        return new ServiceRegistryException(
                ErrorCodes.OAUTH2_TOKEN_FAILED, status,
                "OAuth2 token request failed for "
                        + definition.key());
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    private static Set<String> tokens(String scope) {
        Set<String> tokens = new LinkedHashSet<>();
        for (String token : scope.trim().split("\\s+")) {
            if (!token.isBlank()) {
                tokens.add(token);
            }
        }
        return tokens;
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
            throw new ServiceRegistryException(
                    ErrorCodes.OAUTH2_TOKEN_FAILED, 401,
                    "Token propagation for " + definition.key()
                            + " requires an authenticated user "
                            + "token (no BFF session/Bearer "
                            + "context)");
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
            EgressTarget target, String endpoint, String mode,
            String userToken, String clientId, String clientSecret,
            String scope, String audience, String authMethod) {
        StringBuilder form = new StringBuilder();
        switch (mode) {
            case AuthTypes.PROPAGATION_ON_BEHALF_OF -> form
                    .append("grant_type=")
                    .append(urlCodec.encode(
                            "urn:ietf:params:oauth:grant-type:jwt-bearer"))
                    .append("&assertion=")
                    .append(urlCodec.encode(userToken))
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
        form.append("&client_id=").append(urlCodec.encode(clientId));
        boolean basic = "CLIENT_SECRET_BASIC"
                .equals(authMethod);
        if (clientSecret != null && !basic) {
            form.append("&client_secret=")
                    .append(urlCodec.encode(clientSecret));
        }
        if (isSet(scope)) {
            form.append("&scope=").append(urlCodec.encode(scope));
        }
        if (isSet(audience)) {
            form.append("&audience=")
                    .append(urlCodec.encode(audience));
            // Entra OBO also accepts resource= for v1 endpoints.
            form.append("&resource=")
                    .append(urlCodec.encode(audience));
        }
        Map<String, String> headers = new java.util.HashMap<>();
        headers.put(HttpConstants.CONTENT_TYPE,
                HttpConstants.APPLICATION_FORM_URLENCODED);
        if (basic && clientSecret != null) {
            headers.put(HttpConstants.AUTHORIZATION,
                    HttpConstants.BASIC_PREFIX + Base64.getEncoder()
                            .encodeToString((clientId + ":"
                                    + clientSecret).getBytes(
                                            StandardCharsets.UTF_8)));
        }
        try {
            // The pinned target from the pre-resolve guard check
            // is what the transport connects to; redirects are
            // never followed by the transport.
            HttpTransport.Response response = transport.send(
                    target, HttpMethods.POST, headers,
                    form.toString());
            JsonNode node = objectMapper.readTree(response.body());
            if (response.status() >= 400
                    || !node.has(ACCESS_TOKEN_FIELD)) {
                throw new ServiceRegistryException(
                        ErrorCodes.OAUTH2_TOKEN_FAILED,
                        response.status(),
                        "OAuth2 token request failed for "
                                + definition.key() + " mode=" + mode);
            }
            long expiresIn = node.hasNonNull("expires_in")
                    ? node.get("expires_in").asLong(
                            DEFAULT_TOKEN_CACHE_SECONDS)
                    : DEFAULT_TOKEN_CACHE_SECONDS;
            long ttl = Math.max(0, Math.min(MAX_TOKEN_CACHE_SECONDS,
                    expiresIn) - 30);
            java.time.Instant mintedAt = java.time.Instant.now();
            return new CachedToken(
                    node.get(ACCESS_TOKEN_FIELD).asText(),
                    mintedAt.plusSeconds(ttl),
                    node.hasNonNull("refresh_token")
                            ? node.get("refresh_token").asText()
                            : null,
                    mintedAt.plusSeconds(Math.max(0, expiresIn)));
        } catch (ServiceRegistryException e) {
            throw e;
        } catch (Exception e) {
            // Never echo the transport/endpoint message: it can
            // carry the request form or the endpoint's body.
            throw new ServiceRegistryException(
                    ErrorCodes.OAUTH2_TOKEN_FAILED, 0,
                    "OAuth2 token request failed for "
                            + definition.key() + " mode=" + mode);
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
