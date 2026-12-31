package com.example.spike.identity.application;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.session.ClusterSessionStore;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretRefs;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Generic OIDC client for the BFF login: discovery (or per-endpoint
 * overrides), Authorization Code + PKCE, code exchange, refresh,
 * userinfo, opaque-token introspection, RP-initiated logout URL and
 * back-channel logout token validation. No vendor branching — Entra/
 * Keycloak/Okta/WSO2 differ only through preset claim/scope defaults
 * in {@link IdentityClaimMapper} and the configured issuer.
 * Per-tenant providers: every operation takes the tenant's Oidc
 * settings (discovery/JWKS cached per issuer fingerprint, pending
 * login carries its tenant); no-arg forms use the env/default config.
 *
 * <p>The client secret is accepted only as a {@code secret://}
 * reference resolved through the platform {@link SecretResolver}; a
 * plain value in configuration is rejected before any IdP call. With
 * no secret reference the client is public and PKCE is the proof.
 * Pending login state (state/nonce/verifier) lives in the cluster
 * session store (JDBC by default) with a 10-minute TTL, so a callback
 * landing on another node still completes.
 */
@Service
public class OidcClientService {

    private static final Logger LOG =
            LoggerFactory.getLogger(OidcClientService.class);

    public static final String ERR_NOT_CONFIGURED =
            "IDENTITY_OIDC_NOT_CONFIGURED";
    public static final String ERR_DISCOVERY = "IDENTITY_OIDC_DISCOVERY";
    public static final String ERR_TOKEN = "IDENTITY_OIDC_TOKEN";
    public static final String ERR_STATE = "IDENTITY_OIDC_STATE";
    public static final String ERR_ID_TOKEN = "IDENTITY_OIDC_ID_TOKEN";
    public static final String ERR_LOGOUT_TOKEN =
            "IDENTITY_OIDC_LOGOUT_TOKEN";
    public static final String ERR_SECRET_REF =
            "IDENTITY_OIDC_SECRET_REF";
    public static final String BACKCHANNEL_LOGOUT_EVENT =
            "http://schemas.openxmlformats.org/ws/2005/06/backchannel-logout";
    private static final String SECRET_REF_PREFIX = "secret://";
    private static final Duration PENDING_TTL = Duration.ofMinutes(10);
    /**
     * Robert L51: discovery/JWKS caches expire. Without a TTL a
     * removed IdP key (or moved endpoint) stayed trusted until
     * restart/manual clear; unknown-kid refresh alone does not
     * bound staleness of known keys.
     */
    static final Duration DISCOVERY_CACHE_TTL =
            Duration.ofMinutes(10);
    static final Duration JWKS_CACHE_TTL = Duration.ofMinutes(5);

    /** Mutable holder so expiry is testable and refresh atomic. */
    static final class Cached<T> {
        final T value;
        volatile Instant fetchedAt;

        Cached(T value) {
            this.value = value;
            this.fetchedAt = Instant.now();
        }

        boolean fresh(Duration ttl) {
            return fetchedAt.plus(ttl).isAfter(Instant.now());
        }
    }
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(10);

    /** Resolved IdP endpoints; any field may be null if unknown. */
    public record Endpoints(String issuer, String authorizationUri,
                            String tokenUri, String userInfoUri,
                            String jwkSetUri, String endSessionUri,
                            String introspectionUri, String revocationUri) {
    }

    public record TokenResponse(String accessToken, String refreshToken,
                                String idToken, long expiresInSeconds,
                                String tokenType, String scope) {
        public Instant accessTokenExpiresAt(Instant issuedAt) {
            // Negative = IdP sent no expires_in (unknown); 0 = already
            // expired, which must trigger refresh on the next request.
            return expiresInSeconds >= 0
                    ? issuedAt.plusSeconds(expiresInSeconds) : null;
        }
    }

    /** A started login: where to send the browser. */
    public record LoginStart(String authorizationUrl, String state) {
    }

    private record PendingLogin(String nonce, String codeVerifier,
                                String returnTo, Instant expiresAt,
                                String tenantId,
                                String environmentKey) {
    }

    /** HTTP seam to the IdP; tests substitute a fake IdP transport. */
    public interface Transport {
        record Response(int status, String body) {
        }

        /** Raw seam for test fakes; production refuses this form. */
        Response send(String method, String uri,
                      Map<String, String> headers, String body)
                throws Exception;

        /**
         * Pinned send (DNS rebinding): connect only to the
         * guard-checked addresses. Default delegates to the raw
         * form for lambda test fakes; production delegates to the
         * pinned web {@link HttpTransport}.
         */
        default Response send(EgressTarget target, String method,
                              Map<String, String> headers, String body)
                throws Exception {
            return send(method, target.uri().toString(), headers,
                    body);
        }
    }

    private final IdentityProperties properties;
    private final IdentityClaimMapper claimMapper;
    private final SecretResolver secretResolver;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Transport transport;
    private final SecureRandom random = new SecureRandom();
    private final ClusterSessionStore pendingStore;
    private final ObjectProvider<TenantProviderRegistry> registry;
    private final EgressGuard egressGuard;
    private com.example.spike.identity.environment
            .EnvironmentRegistryService environmentRegistry;

    /** Optional: login-by-host environment binding resolver. */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setEnvironmentRegistry(
            com.example.spike.identity.environment
                    .EnvironmentRegistryService registryService) {
        this.environmentRegistry = registryService;
    }
    private final Map<String, Cached<Endpoints>> discoveredByFingerprint =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Cached<JWKSet>> jwkSetByFingerprint =
            new java.util.concurrent.ConcurrentHashMap<>();

    @Autowired
    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             ClusterSessionStore pendingStore,
                             ObjectProvider<TenantProviderRegistry> registry,
                             EgressGuard egressGuard,
                             HttpTransport httpTransport) {
        this(properties, claimMapper, secretResolver,
                pinnedTransport(httpTransport),
                pendingStore, registry, egressGuard);
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver) {
        this(properties, claimMapper, secretResolver,
                unconfiguredTransport(),
                new ClusterSessionStore(), null);
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             Transport transport) {
        this(properties, claimMapper, secretResolver, transport,
                new ClusterSessionStore(), null);
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             Transport transport,
                             ClusterSessionStore pendingStore) {
        this(properties, claimMapper, secretResolver, transport,
                pendingStore, null);
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             Transport transport,
                             ClusterSessionStore pendingStore,
                             ObjectProvider<TenantProviderRegistry> registry) {
        this(properties, claimMapper, secretResolver, transport,
                pendingStore, registry,
                new EgressGuard(EgressGuard.defaultResolver()));
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             Transport transport,
                             ClusterSessionStore pendingStore,
                             ObjectProvider<TenantProviderRegistry> registry,
                             EgressGuard egressGuard) {
        this.properties = properties;
        this.claimMapper = claimMapper;
        this.secretResolver = secretResolver;
        this.transport = transport;
        this.pendingStore = pendingStore;
        this.registry = registry;
        this.egressGuard = egressGuard;
    }

    /**
     * OPERATOR egress check for an IdP URL (discovery document and
     * every endpoint taken from it, or configured overrides):
     * https outside dev unless allowlisted, non-public only when
     * allowlisted, metadata/link-local never (P0-07). Mapped to the
     * existing discovery/token error contract, 502.
     */
    private EgressTarget checkOperatorUrl(String uri,
                                          String errorCode) {
        try {
            return egressGuard.checkOperator(uri);
        } catch (EgressBlockedException e) {
            throw new IdentityException(errorCode, 502, e.getMessage());
        }
    }

    private IdentityProperties.Oidc oidcForTenant(String tenantId) {
        if (registry != null && tenantId != null && !tenantId.isBlank()) {
            TenantProviderRegistry reg = registry.getIfAvailable();
            if (reg != null) {
                var provider = reg.forTenant(tenantId);
                if (provider.isPresent()) {
                    return provider.get().oidc();
                }
            }
        }
        return properties.getOidc();
    }

    /**
     * Client that must exchange this pending login's code. An
     * environment-bound login resolves the environment binding
     * again and fails closed when it vanished or was disabled —
     * never a silent fallback to the tenant default client.
     */
    private IdentityProperties.Oidc oidcForPending(
            PendingLogin login) {
        IdentityProperties.Oidc base = oidcForTenant(
                login.tenantId());
        if (login.environmentKey() == null
                || login.environmentKey().isBlank()) {
            return base;
        }
        if (environmentRegistry == null) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "Environment login binding is unavailable");
        }
        return environmentRegistry.loginOidc(login.tenantId(),
                        login.environmentKey(), base)
                .orElseThrow(() -> new IdentityException(
                        ERR_NOT_CONFIGURED, 503,
                        "Environment login client is no longer"
                                + " available"));
    }

    private static String fingerprint(IdentityProperties.Oidc oidc) {
        return String.valueOf(oidc.getIssuerUri()) + "|"
                + oidc.getDiscoveryUri() + "|" + oidc.getJwkSetUri() + "|"
                + oidc.getClientId();
    }

    /**
     * Production transport: the pinned web transport. The guard
     * target is claimed there (single-use, TTL), so the IdP
     * connect can only reach the checked addresses, with the
     * canonical hostname kept for SNI/hostname verification/Host,
     * no proxy, redirects never followed.
     */
    private static Transport pinnedTransport(
            HttpTransport httpTransport) {
        return new Transport() {
            @Override
            public Response send(String method, String uri,
                                 Map<String, String> headers,
                                 String body) throws IOException {
                throw new IOException("Unpinned OIDC send refused: "
                        + "the egress guard target is required");
            }

            @Override
            public Response send(EgressTarget target, String method,
                                 Map<String, String> headers,
                                 String body) throws Exception {
                HttpTransport.Response response = httpTransport.send(
                        target, method, headers, body, HTTP_TIMEOUT,
                        HTTP_TIMEOUT);
                return new Response(response.status(),
                        response.body());
            }
        };
    }

    /**
     * Manual construction without a transport (tests of URL
     * derivation / secret-ref validation): any real IdP call
     * fails closed instead of opening an unpinned socket.
     */
    private static Transport unconfiguredTransport() {
        return (method, uri, headers, body) -> {
            throw new IOException("OIDC transport is not configured "
                    + "(pinned HttpTransport required)");
        };
    }

    // --- discovery -------------------------------------------------

    public Endpoints endpoints() {
        return endpoints(properties.getOidc());
    }

    /** Endpoints from overrides, falling back to the discovery doc. */
    public Endpoints endpoints(IdentityProperties.Oidc oidc) {
        Endpoints doc = needsDiscovery(oidc) ? discover(oidc) : null;
        String authorizationUri = firstNonBlank(
                oidc.getAuthorizationUri(),
                doc == null ? null : doc.authorizationUri());
        String endSessionUri = firstNonBlank(oidc.getEndSessionUri(),
                doc == null ? null : doc.endSessionUri());
        if (isBlank(endSessionUri) && isCognitoPreset(oidc)) {
            // Cognito discovery publishes no end_session_endpoint; the
            // managed-login logout lives at <hosted-ui-domain>/logout.
            endSessionUri = cognitoLogoutUri(authorizationUri);
        }
        return new Endpoints(
                firstNonBlank(oidc.getIssuerUri(),
                        doc == null ? null : doc.issuer()),
                authorizationUri,
                firstNonBlank(oidc.getTokenUri(),
                        doc == null ? null : doc.tokenUri()),
                firstNonBlank(oidc.getUserInfoUri(),
                        doc == null ? null : doc.userInfoUri()),
                firstNonBlank(oidc.getJwkSetUri(),
                        doc == null ? null : doc.jwkSetUri()),
                endSessionUri,
                firstNonBlank(oidc.getIntrospectionUri(),
                        doc == null ? null : doc.introspectionUri()),
                firstNonBlank(oidc.getRevocationUri(),
                        doc == null ? null : doc.revocationUri()));
    }

    private boolean isCognitoPreset(IdentityProperties.Oidc oidc) {
        return IdentityProperties.PRESET_COGNITO.equalsIgnoreCase(
                String.valueOf(oidc.getPreset()).trim());
    }

    /** Hosted UI origin + /logout, or null when not derivable. */
    private static String cognitoLogoutUri(String authorizationUri) {
        if (isBlank(authorizationUri)) {
            return null;
        }
        try {
            URI uri = URI.create(authorizationUri.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            StringBuilder origin = new StringBuilder()
                    .append(uri.getScheme()).append("://")
                    .append(uri.getHost());
            if (uri.getPort() > 0) {
                origin.append(':').append(uri.getPort());
            }
            return origin.append("/logout").toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean needsDiscovery(IdentityProperties.Oidc oidc) {
        // End-session is optional (Cognito publishes none; its logout
        // is derived in endpoints()), so it never forces discovery.
        return isBlank(oidc.getAuthorizationUri())
                || isBlank(oidc.getTokenUri())
                || isBlank(oidc.getJwkSetUri())
                || isBlank(oidc.getUserInfoUri())
                || (oidc.isOpaqueTokenIntrospection()
                        && isBlank(oidc.getIntrospectionUri()));
    }

    private Endpoints discover(IdentityProperties.Oidc oidc) {
        String key = fingerprint(oidc);
        Cached<Endpoints> cached = discoveredByFingerprint.get(key);
        if (cached != null && cached.fresh(DISCOVERY_CACHE_TTL)) {
            return cached.value;
        }
        synchronized (this) {
            cached = discoveredByFingerprint.get(key);
            if (cached != null
                    && cached.fresh(DISCOVERY_CACHE_TTL)) {
                return cached.value;
            }
            String url = firstNonBlank(oidc.getDiscoveryUri(), null);
            if (url == null) {
                String issuer = firstNonBlank(oidc.getIssuerUri(), null);
                if (issuer == null) {
                    throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                            "OIDC issuer-uri/discovery-uri is not "
                                    + "configured and endpoint overrides "
                                    + "are incomplete");
                }
                url = stripTrailingSlash(issuer)
                        + "/.well-known/openid-configuration";
            }
            JsonNode doc = getJson(url, null, ERR_DISCOVERY);
            Endpoints discovered = new Endpoints(
                    text(doc, "issuer"),
                    text(doc, "authorization_endpoint"),
                    text(doc, "token_endpoint"),
                    text(doc, "userinfo_endpoint"),
                    text(doc, "jwks_uri"),
                    text(doc, "end_session_endpoint"),
                    text(doc, "introspection_endpoint"),
                    text(doc, "revocation_endpoint"));
            // A discovery document must not steer the client secret
            // or tokens elsewhere: issuer must match the configured
            // issuer when one is set, and every endpoint taken from
            // the document passes the OPERATOR egress guard before
            // it is cached or used (P0-07).
            String configuredIssuer = firstNonBlank(
                    oidc.getIssuerUri(), null);
            if (configuredIssuer != null
                    && !configuredIssuer.trim()
                            .equals(discovered.issuer())) {
                throw new IdentityException(ERR_DISCOVERY, 502,
                        "OIDC discovery issuer differs from the "
                                + "configured issuer");
            }
            validateEndpoints(discovered);
            discoveredByFingerprint.put(key, new Cached<>(discovered));
            LOG.info("OIDC discovery loaded from {} (issuer={})", url,
                    discovered.issuer());
            return discovered;
        }
    }


    /** Guard every non-blank endpoint URI (browser or server). */
    private void validateEndpoints(Endpoints endpoints) {
        for (String uri : new String[] {
                endpoints.authorizationUri(), endpoints.tokenUri(),
                endpoints.userInfoUri(), endpoints.jwkSetUri(),
                endpoints.endSessionUri(),
                endpoints.introspectionUri(),
                endpoints.revocationUri() }) {
            if (!isBlank(uri)) {
                checkOperatorUrl(uri.trim(), ERR_DISCOVERY);
            }
        }
    }

    /** Drop cached discovery/JWKS after runtime config reload. */
    public void clearCache() {
        discoveredByFingerprint.clear();
        jwkSetByFingerprint.clear();
        pendingStore.clearPending();
    }

    public record ConfigCheck(String name, boolean ok, String detail) {}
    public record ConfigTest(boolean ok, List<ConfigCheck> checks,
                             Endpoints endpoints) {}

    /**
     * Test a candidate config without activating it: discovery (when
     * endpoints are not all overridden), JWKS parse, required
     * endpoints, issuer match and secret-reference resolvability.
     * The resolved secret value is never returned or logged.
     */
    public ConfigTest testConfiguration(String tenantId,
                                        IdentityProperties.Oidc candidate) {
        java.util.List<ConfigCheck> checks = new java.util.ArrayList<>();
        Endpoints doc = null;
        boolean needsDoc = isBlank(candidate.getAuthorizationUri())
                || isBlank(candidate.getTokenUri())
                || isBlank(candidate.getJwkSetUri());
        if (needsDoc) {
            String url = firstNonBlank(candidate.getDiscoveryUri(), null);
            if (url == null && !isBlank(candidate.getIssuerUri())) {
                url = stripTrailingSlash(candidate.getIssuerUri().trim())
                        + "/.well-known/openid-configuration";
            }
            if (url == null) {
                checks.add(new ConfigCheck("discovery", false,
                        "issuer/discovery URI missing"));
            } else {
                try {
                    JsonNode node = getJson(url, null, ERR_DISCOVERY);
                    doc = new Endpoints(text(node, "issuer"),
                            text(node, "authorization_endpoint"),
                            text(node, "token_endpoint"),
                            text(node, "userinfo_endpoint"),
                            text(node, "jwks_uri"),
                            text(node, "end_session_endpoint"),
                            text(node, "introspection_endpoint"),
                            text(node, "revocation_endpoint"));
                    checks.add(new ConfigCheck("discovery", true, url));
                } catch (RuntimeException e) {
                    checks.add(new ConfigCheck("discovery", false,
                            e.getMessage()));
                }
            }
        } else {
            checks.add(new ConfigCheck("discovery", true,
                    "endpoint overrides"));
        }
        Endpoints endpoints = new Endpoints(
                firstNonBlank(candidate.getIssuerUri(),
                        doc == null ? null : doc.issuer()),
                firstNonBlank(candidate.getAuthorizationUri(),
                        doc == null ? null : doc.authorizationUri()),
                firstNonBlank(candidate.getTokenUri(),
                        doc == null ? null : doc.tokenUri()),
                firstNonBlank(candidate.getUserInfoUri(),
                        doc == null ? null : doc.userInfoUri()),
                firstNonBlank(candidate.getJwkSetUri(),
                        doc == null ? null : doc.jwkSetUri()),
                firstNonBlank(candidate.getEndSessionUri(),
                        doc == null ? null : doc.endSessionUri()),
                firstNonBlank(candidate.getIntrospectionUri(),
                        doc == null ? null : doc.introspectionUri()),
                firstNonBlank(candidate.getRevocationUri(),
                        doc == null ? null : doc.revocationUri()));
        if (doc != null && !isBlank(candidate.getIssuerUri())
                && !isBlank(doc.issuer())
                && !candidate.getIssuerUri().trim().equals(doc.issuer())) {
            checks.add(new ConfigCheck("issuer", false,
                    "discovery issuer differs: " + doc.issuer()));
        } else {
            checks.add(new ConfigCheck("issuer",
                    !isBlank(endpoints.issuer()),
                    endpoints.issuer()));
        }
        try {
            validateEndpoints(endpoints);
            checks.add(new ConfigCheck("egress", true,
                    "endpoints pass the operator egress guard"));
        } catch (IdentityException e) {
            checks.add(new ConfigCheck("egress", false, e.getMessage()));
        }
        checks.add(new ConfigCheck("authorizationEndpoint",
                !isBlank(endpoints.authorizationUri()),
                endpoints.authorizationUri()));
        checks.add(new ConfigCheck("tokenEndpoint",
                !isBlank(endpoints.tokenUri()), endpoints.tokenUri()));
        if (isBlank(endpoints.jwkSetUri())) {
            checks.add(new ConfigCheck("jwks", false, "JWKS URI missing"));
        } else {
            try {
                JWKSet keys = JWKSet.parse(getJson(
                        endpoints.jwkSetUri(), null,
                        ERR_DISCOVERY).toString());
                checks.add(new ConfigCheck("jwks",
                        !keys.getKeys().isEmpty(),
                        keys.getKeys().size() + " key(s)"));
            } catch (Exception e) {
                checks.add(new ConfigCheck("jwks", false,
                        e.getMessage()));
            }
        }
        String ref = candidate.getClientSecretRef();
        if (isBlank(ref)) {
            checks.add(new ConfigCheck("clientSecret", true,
                    "public client (PKCE)"));
        } else if (!ref.trim().startsWith(SECRET_REF_PREFIX)) {
            checks.add(new ConfigCheck("clientSecret", false,
                    "must be secret:// reference"));
        } else {
            try {
                // Candidate config is tenant-authored: the secret
                // must be bound to this tenant + token endpoint.
                String resolved = secretResolver.resolve(
                        SecretContext.tenant(tenantId,
                                SecretContext.Purpose.IDENTITY_OIDC,
                                SecretContext.Destination.fromUrl(
                                        endpoints.tokenUri())),
                        ref.trim());
                checks.add(new ConfigCheck("clientSecret",
                        resolved != null && !resolved.isBlank(),
                        "secret reference resolves in scope"));
            } catch (RuntimeException e) {
                checks.add(new ConfigCheck("clientSecret", false,
                        "secret reference does not resolve in scope"));
            }
        }
        boolean ok = checks.stream().allMatch(ConfigCheck::ok);
        return new ConfigTest(ok, List.copyOf(checks), endpoints);
    }

    // --- login (Authorization Code + PKCE) --------------------------

    public LoginStart startLogin(String returnTo) {
        return startLogin(returnTo, null, properties.getOidc(), null);
    }

    /**
     * Starts a login for one tenant provider: stores state/nonce/
     * verifier/tenant, builds the URL (login_hint forwarded when the
     * discovery hint was an email).
     */
    public LoginStart startLogin(String returnTo, String tenantId,
                                 IdentityProperties.Oidc oidc,
                                 String loginHint) {
        return startLogin(returnTo, tenantId, oidc, loginHint, null);
    }

    /**
     * Step-up login: acrValues (space separated) are sent as
     * acr_values with prompt=login and max_age=0 so the IdP forces
     * fresh MFA instead of silently reusing its SSO session.
     */
    public LoginStart startLogin(String returnTo, String tenantId,
                                 IdentityProperties.Oidc oidc,
                                 String loginHint,
                                 java.util.List<String> acrValues) {
        return startLogin(returnTo, tenantId, oidc, loginHint,
                acrValues, null);
    }

    /**
     * Login started on an environment host: the pending row binds
     * tenant + environment so the callback exchanges the code at
     * exactly the client that issued it, never the tenant default.
     */
    public LoginStart startLogin(String returnTo, String tenantId,
                                 IdentityProperties.Oidc oidc,
                                 String loginHint,
                                 java.util.List<String> acrValues,
                                 String environmentKey) {
        requireBffConfigured(oidc);
        Endpoints endpoints = endpoints(oidc);
        if (isBlank(endpoints.authorizationUri())) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC authorization endpoint is not configured");
        }
        checkOperatorUrl(endpoints.authorizationUri().trim(),
                ERR_DISCOVERY);
        String state = randomToken();
        String nonce = randomToken();
        String verifier = randomToken() + randomToken();
        pendingStore.putPending(state, new ClusterSessionStore.PendingRow(
                nonce, verifier, safeReturnTo(returnTo),
                Instant.now().plus(PENDING_TTL), tenantId,
                environmentKey));
        String url = endpoints.authorizationUri()
                + (endpoints.authorizationUri().contains("?") ? "&" : "?")
                + "response_type=code"
                + "&client_id=" + encode(clientId(oidc))
                + "&redirect_uri=" + encode(redirectUri(oidc))
                + "&scope=" + encode(String.join(" ",
                        claimMapper.claimNames(oidc).scopes()))
                + (isBlank(loginHint) ? ""
                        : "&login_hint=" + encode(loginHint.trim()))
                + "&state=" + encode(state)
                + "&nonce=" + encode(nonce)
                + "&code_challenge=" + encode(codeChallenge(verifier))
                + "&code_challenge_method=S256"
                + (acrValues == null || acrValues.isEmpty() ? ""
                        : "&acr_values=" + encode(String.join(" ", acrValues))
                        + "&prompt=login&max_age=0");
        return new LoginStart(url, state);
    }

    /**
     * Completes a login from the callback parameters: consumes the
     * pending state, exchanges the code (PKCE verifier + client
     * secret when configured), validates the ID token (signature,
     * issuer, audience = client id, expiry, nonce), merges userinfo
     * claims when the IdP exposes them, and returns tokens + claims.
     * Access-token JWT claims fill gaps only (WSO2/Asgardeo releases
     * groups/roles/email as access-token attributes while the ID
     * token and userinfo carry just sub/org); userinfo and the ID
     * token override them, in that order.
     */
    public CompletedLogin completeLogin(String code, String state) {
        return completeLogin(code, state, null);
    }

    /**
     * Callback on a resolved environment host: a pending login
     * bound to another environment is rejected before any token
     * exchange (host is a selector, the pending binding decides).
     */
    public CompletedLogin completeLogin(String code, String state,
                                        String hostEnvironmentKey) {
        PendingLogin login = pendingStore
                .consumePending(state, Instant.now())
                .map(row -> new PendingLogin(row.nonce(), row.codeVerifier(),
                        row.returnTo(), row.expiresAt(), row.tenantId(),
                        row.environmentKey()))
                .orElse(null);
        if (login == null) {
            throw new IdentityException(ERR_STATE, 400,
                    "Unknown or expired OIDC login state");
        }
        if (isBlank(code)) {
            throw new IdentityException(ERR_STATE, 400,
                    "OIDC callback has no code");
        }
        if (hostEnvironmentKey != null
                && !hostEnvironmentKey.isBlank()
                && login.environmentKey() != null
                && !hostEnvironmentKey.equals(
                        login.environmentKey())) {
            throw new IdentityException(ERR_STATE, 403,
                    "Login was started in another environment");
        }
        IdentityProperties.Oidc oidc = oidcForPending(login);
        requireBffConfigured(oidc);
        TokenResponse tokens = tokenRequest(oidc, Map.of(
                "grant_type", "authorization_code",
                "code", code,
                "redirect_uri", redirectUri(oidc),
                "code_verifier", login.codeVerifier()));
        Map<String, Object> claims = new LinkedHashMap<>(
                accessTokenClaims(oidc, tokens.accessToken()));
        if (!isBlank(tokens.accessToken())
                && !isBlank(endpoints(oidc).userInfoUri())) {
            try {
                claims.putAll(userInfo(oidc, tokens.accessToken()));
            } catch (IdentityException e) {
                // Userinfo is enrichment; the ID token is authoritative.
                LOG.warn("OIDC userinfo failed, continuing with ID "
                        + "token claims: {}", e.getMessage());
            }
        }
        if (isBlank(tokens.idToken())) {
            throw new IdentityException(ERR_ID_TOKEN, 502,
                    "Token response has no id_token (openid scope?)");
        }
        Map<String, Object> idClaims =
                validateIdToken(oidc, tokens.idToken(), login.nonce());
        String userinfoSub = IdentityClaimMapper.text(claims, "sub");
        String idSub = IdentityClaimMapper.text(idClaims, "sub");
        if (userinfoSub != null && idSub != null
                && !userinfoSub.equals(idSub)) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "Userinfo subject does not match ID token subject");
        }
        claims.putAll(idClaims);
        return new CompletedLogin(tokens, claims, login.returnTo(),
                login.tenantId(), oidc);
    }

    public record CompletedLogin(TokenResponse tokens,
                                 Map<String, Object> claims,
                                 String returnTo, String tenantId,
                                 IdentityProperties.Oidc oidc) {
    }

    /** Refresh-token grant; returns the (possibly rotated) tokens. */
    public TokenResponse refresh(String refreshToken) {
        return refresh(properties.getOidc(), refreshToken);
    }

    public TokenResponse refresh(IdentityProperties.Oidc oidc,
                                 String refreshToken) {
        return tokenRequest(oidc, Map.of(
                "grant_type", "refresh_token",
                "refresh_token", refreshToken));
    }

    /** Claims from a refreshed ID token, when the IdP issued one. */
    public Map<String, Object> refreshedClaims(TokenResponse tokens) {
        return refreshedClaims(properties.getOidc(), tokens);
    }

    public Map<String, Object> refreshedClaims(IdentityProperties.Oidc oidc,
                                               TokenResponse tokens) {
        Map<String, Object> claims = new LinkedHashMap<>(
                accessTokenClaims(oidc, tokens.accessToken()));
        if (!isBlank(tokens.idToken())) {
            claims.putAll(validateIdToken(oidc, tokens.idToken(), null));
        }
        return claims;
    }

    /**
     * Claims of a JWT access token received directly from the token
     * endpoint, signature/expiry verified against the IdP JWKS and
     * issuer checked when configured. Opaque or unverifiable access
     * tokens contribute nothing. Audience is not checked: access
     * tokens are issued for resource servers, not this client.
     */
    private Map<String, Object> accessTokenClaims(IdentityProperties.Oidc oidc,
                                                  String accessToken) {
        if (isBlank(accessToken)
                || accessToken.chars().filter(c -> c == '.').count()
                        != 2) {
            return Map.of();
        }
        try {
            Map<String, Object> claims = validateJwt(oidc, accessToken);
            String issuer = endpoints(oidc).issuer();
            String tokenIssuer =
                    IdentityClaimMapper.text(claims, "iss");
            if (!isBlank(issuer) && tokenIssuer != null
                    && !issuer.equals(tokenIssuer)) {
                LOG.warn("OIDC access token issuer {} does not match "
                        + "configured issuer; ignoring its claims",
                        tokenIssuer);
                return Map.of();
            }
            return claims;
        } catch (RuntimeException e) {
            LOG.warn("OIDC access token claims not usable: {}",
                    e.getMessage());
            return Map.of();
        }
    }

    // --- introspection / userinfo -----------------------------------

    /**
     * RFC 7662 introspection for opaque access tokens. Returns the
     * response claims; {@code active=false} is returned as-is for the
     * caller to reject.
     */
    public Map<String, Object> introspect(String token) {
        return introspect(properties.getOidc(), token);
    }

    public Map<String, Object> introspect(IdentityProperties.Oidc oidc,
                                          String token) {
        String uri = endpoints(oidc).introspectionUri();
        if (isBlank(uri)) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC introspection endpoint is not configured");
        }
        JsonNode node = postForm(oidc, uri,
                Map.of("token", token, "token_type_hint", "access_token"),
                true, ERR_TOKEN);
        return toClaimMap(node);
    }

    public Map<String, Object> userInfo(String accessToken) {
        return userInfo(properties.getOidc(), accessToken);
    }

    public Map<String, Object> userInfo(IdentityProperties.Oidc oidc,
                                        String accessToken) {
        String uri = endpoints(oidc).userInfoUri();
        if (isBlank(uri)) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC userinfo endpoint is not configured");
        }
        return toClaimMap(getJson(uri, accessToken, ERR_TOKEN));
    }

    /**
     * RFC 7009 token revocation (refresh token preferred, then access).
     * Best effort: returns false when no revocation endpoint is
     * published or the IdP rejects; never throws, never logs tokens.
     */
    public boolean revokeToken(IdentityProperties.Oidc oidc, String token,
            String tokenTypeHint) {
        if (isBlank(token)) return false;
        try {
            String uri = endpoints(oidc).revocationUri();
            if (isBlank(uri)) return false;
            Map<String, String> body = new LinkedHashMap<>();
            body.put("token", token);
            if (!isBlank(tokenTypeHint)) {
                body.put("token_type_hint", tokenTypeHint);
            }
            body.put("client_id", clientId(oidc));
            postForm(oidc, uri, body, true, ERR_TOKEN);
            return true;
        } catch (RuntimeException e) {
            LOG.warn("OIDC token revocation failed: {}", e.getMessage());
            return false;
        }
    }

    // --- logout ------------------------------------------------------

    /**
     * RP-initiated logout URL, or null when the IdP publishes no
     * end-session endpoint (local session destruction still applies).
     */
    public String endSessionUrl(String idTokenHint) {
        return endSessionUrl(properties.getOidc(), idTokenHint);
    }

    public String endSessionUrl(IdentityProperties.Oidc oidc,
                                String idTokenHint) {
        String uri;
        try {
            uri = endpoints(oidc).endSessionUri();
        } catch (IdentityException e) {
            LOG.warn("OIDC end-session lookup failed: {}", e.getMessage());
            return null;
        }
        if (isBlank(uri)) {
            return null;
        }
        try {
            checkOperatorUrl(uri.trim(), ERR_DISCOVERY);
        } catch (IdentityException e) {
            LOG.warn("OIDC end-session endpoint blocked: {}",
                    e.getMessage());
            return null;
        }
        String postLogout = oidc.getPostLogoutRedirectUri();
        if (isCognitoPreset(oidc)) {
            // Cognito managed-login logout is not RP-initiated OIDC:
            // it takes client_id + logout_uri (must be registered in
            // the app client's sign-out URLs) and ignores
            // id_token_hint/post_logout_redirect_uri.
            StringBuilder url = new StringBuilder(uri)
                    .append(uri.contains("?") ? "&" : "?")
                    .append("client_id=").append(encode(
                            String.valueOf(
                                    oidc.getClientId())));
            if (!isBlank(postLogout)) {
                url.append("&logout_uri=")
                        .append(encode(postLogout.trim()));
            }
            return url.toString();
        }
        StringBuilder url = new StringBuilder(uri)
                .append(uri.contains("?") ? "&" : "?")
                .append("state=").append(encode(randomToken()));
        if (!isBlank(idTokenHint)) {
            url.append("&id_token_hint=").append(encode(idTokenHint));
        }
        if (!isBlank(postLogout)) {
            url.append("&post_logout_redirect_uri=")
                    .append(encode(postLogout.trim()));
        }
        return url.toString();
    }

    /**
     * Validates a back-channel logout token (signature, issuer,
     * audience, expiry, {@code events} backchannel-logout member, no
     * {@code nonce}, {@code sid} and/or {@code sub} present) and
     * returns its claims.
     */
    public Map<String, Object> validateLogoutToken(String logoutToken) {
        return validateLogoutToken(properties.getOidc(), logoutToken);
    }

    public Map<String, Object> validateLogoutToken(
            IdentityProperties.Oidc oidc, String logoutToken) {
        Map<String, Object> claims;
        try {
            claims = validateJwt(oidc, logoutToken);
        } catch (IdentityException e) {
            throw new IdentityException(ERR_LOGOUT_TOKEN, 400,
                    "Invalid logout token: " + e.getMessage());
        }
        checkIssuerAndAudience(oidc, claims, ERR_LOGOUT_TOKEN);
        Object events = claims.get("events");
        boolean backchannel = events instanceof Map<?, ?> map
                && map.containsKey(BACKCHANNEL_LOGOUT_EVENT);
        if (!backchannel || claims.containsKey("nonce")
                || (isBlank(IdentityClaimMapper.text(claims, "sid"))
                        && isBlank(IdentityClaimMapper.text(claims,
                                "sub")))) {
            throw new IdentityException(ERR_LOGOUT_TOKEN, 400,
                    "Logout token lacks backchannel-logout event or "
                            + "sid/sub");
        }
        return claims;
    }

    // --- ID token validation -----------------------------------------

    /** Validates an ID token and returns its claims. */
    public Map<String, Object> validateIdToken(String idToken,
                                               String expectedNonce) {
        return validateIdToken(properties.getOidc(), idToken, expectedNonce);
    }

    public Map<String, Object> validateIdToken(IdentityProperties.Oidc oidc,
                                               String idToken,
                                               String expectedNonce) {
        Map<String, Object> claims;
        try {
            claims = validateJwt(oidc, idToken);
        } catch (IdentityException e) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "Invalid ID token: " + e.getMessage());
        }
        checkIssuerAndAudience(oidc, claims, ERR_ID_TOKEN);
        if (expectedNonce != null && !expectedNonce.equals(
                IdentityClaimMapper.text(claims, "nonce"))) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "ID token nonce does not match the login request");
        }
        return claims;
    }

    private void checkIssuerAndAudience(IdentityProperties.Oidc oidc,
                                        Map<String, Object> claims,
                                        String errorCode) {
        String issuer = endpoints(oidc).issuer();
        String tokenIssuer = IdentityClaimMapper.text(claims, "iss");
        if (!isBlank(issuer) && tokenIssuer != null
                && !issuer.equals(tokenIssuer)) {
            throw new IdentityException(errorCode, 401,
                    "Token issuer does not match the configured issuer");
        }
        List<String> audience =
                IdentityClaimMapper.values(claims, "aud");
        if (!audience.isEmpty() && !audience.contains(clientId(oidc))) {
            throw new IdentityException(errorCode, 401,
                    "Token audience does not contain the client id");
        }
    }

    /**
     * Signature (RS256 against the IdP JWKS, fetched through the same
     * transport as every other IdP call) + exp/nbf validation.
     * Unknown kid triggers one JWKS refresh (key rotation).
     */
    private Map<String, Object> validateJwt(IdentityProperties.Oidc oidc,
                                            String token) {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (Exception e) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "Unparseable JWT");
        }
        String kid = jwt.getHeader().getKeyID();
        if (!verify(oidc, jwt, kid, false) && !verify(oidc, jwt, kid, true)) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "JWT signature verification failed");
        }
        Map<String, Object> claims;
        try {
            claims = new LinkedHashMap<>(
                    jwt.getJWTClaimsSet().getClaims());
        } catch (Exception e) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "Unparseable JWT claims");
        }
        long now = Instant.now().getEpochSecond();
        Object exp = claims.get("exp");
        if (exp instanceof Number number && number.longValue() < now) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "JWT is expired");
        }
        Object nbf = claims.get("nbf");
        if (nbf instanceof Number number && number.longValue() > now + 60) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "JWT is not yet valid");
        }
        return claims;
    }

    private boolean verify(IdentityProperties.Oidc oidc, SignedJWT jwt,
                           String kid, boolean refresh) {
        JWKSet keys = jwkSet(oidc, refresh);
        JWK key = kid == null ? null : keys.getKeyByKeyId(kid);
        if (key == null && keys.getKeys().size() == 1) {
            key = keys.getKeys().get(0);
        }
        if (!(key instanceof RSAKey rsaKey)) {
            return false;
        }
        try {
            return jwt.verify(new RSASSAVerifier(
                    rsaKey.toRSAPublicKey()));
        } catch (Exception e) {
            return false;
        }
    }

    private JWKSet jwkSet(IdentityProperties.Oidc oidc, boolean refresh) {
        String key = fingerprint(oidc);
        Cached<JWKSet> cached = jwkSetByFingerprint.get(key);
        if (cached != null && !refresh
                && cached.fresh(JWKS_CACHE_TTL)) {
            return cached.value;
        }
        synchronized (this) {
            cached = jwkSetByFingerprint.get(key);
            if (cached != null && !refresh
                    && cached.fresh(JWKS_CACHE_TTL)) {
                return cached.value;
            }
            String uri = endpoints(oidc).jwkSetUri();
            if (isBlank(uri)) {
                throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                        "OIDC JWKS URI is not configured");
            }
            try {
                JWKSet parsed = JWKSet.parse(
                        getJson(uri, null, ERR_DISCOVERY).toString());
                jwkSetByFingerprint.put(key, new Cached<>(parsed));
                return parsed;
            } catch (IdentityException e) {
                throw e;
            } catch (Exception e) {
                throw new IdentityException(ERR_DISCOVERY, 502,
                        "Cannot parse IdP JWKS: " + e.getMessage());
            }
        }
    }

    // --- HTTP plumbing ------------------------------------------------

    private TokenResponse tokenRequest(IdentityProperties.Oidc oidc,
                                       Map<String, String> form) {
        String uri = endpoints(oidc).tokenUri();
        if (isBlank(uri)) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC token endpoint is not configured");
        }
        Map<String, String> body = new LinkedHashMap<>(form);
        body.put("client_id", clientId(oidc));
        JsonNode node = postForm(oidc, uri, body, true, ERR_TOKEN);
        String access = text(node, "access_token");
        if (isBlank(access)) {
            throw new IdentityException(ERR_TOKEN, 502,
                    "Token response has no access_token");
        }
        JsonNode expires = node.get("expires_in");
        return new TokenResponse(access, text(node, "refresh_token"),
                text(node, "id_token"),
                expires == null ? -1 : expires.asLong(0),
                text(node, "token_type"), text(node, "scope"));
    }

    private JsonNode postForm(IdentityProperties.Oidc oidc, String uri,
                              Map<String, String> form,
                              boolean clientAuth, String errorCode) {
        // Before the client secret is resolved into the header.
        checkOperatorUrl(uri, errorCode);
        StringBuilder body = new StringBuilder();
        form.forEach((key, value) -> {
            if (!body.isEmpty()) {
                body.append('&');
            }
            body.append(encode(key)).append('=').append(encode(value));
        });
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("Accept", "application/json");
        if (clientAuth) {
            String secret = clientSecret(oidc, uri);
            if (secret != null) {
                String basic = Base64.getEncoder().encodeToString(
                        (encode(clientId(oidc)) + ":" + encode(secret))
                                .getBytes(StandardCharsets.UTF_8));
                headers.put("Authorization", "Basic " + basic);
            }
        }
        return send("POST", uri, headers, body.toString(), errorCode);
    }

    private JsonNode getJson(String uri, String bearerToken,
                             String errorCode) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (!isBlank(bearerToken)) {
            headers.put("Authorization", "Bearer " + bearerToken);
        }
        return send("GET", uri, headers, null, errorCode);
    }

    private JsonNode send(String method, String uri,
                          Map<String, String> headers, String body,
                          String errorCode) {
        // Guard at the point of send as well as at discovery, so
        // configured endpoint overrides are checked too, before
        // client-secret/bearer headers leave the process.
        EgressTarget target = checkOperatorUrl(uri, errorCode);
        try {
            Transport.Response response =
                    transport.send(target, method, headers, body);
            JsonNode node = response.body() == null
                    || response.body().isBlank()
                    ? objectMapper.createObjectNode()
                    : objectMapper.readTree(response.body());
            if (response.status() >= 400) {
                String detail = text(node, "error_description");
                if (detail == null) {
                    detail = text(node, "error");
                }
                throw new IdentityException(errorCode, 502,
                        "IdP request failed (HTTP " + response.status()
                                + ")"
                                + (detail == null ? "" : ": " + detail));
            }
            return node;
        } catch (IdentityException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdentityException(errorCode, 502,
                    "IdP request interrupted");
        } catch (Exception e) {
            throw new IdentityException(errorCode, 502,
                    "IdP request failed: " + e.getMessage());
        }
    }

    // --- configuration helpers ----------------------------------------

    private void requireBffConfigured(IdentityProperties.Oidc oidc) {
        if (!properties.isOidcMode() || isBlank(oidc.getClientId())
                || isBlank(oidc.getRedirectUri())) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC BFF login needs spike.identity.mode=oidc, "
                            + "oidc.client-id and oidc.redirect-uri");
        }
        // Fail fast on a non-canonical reference only; resolving
        // needs the real token endpoint as destination scope.
        String ref = oidc.getClientSecretRef();
        if (!isBlank(ref) && !ref.trim().startsWith(SECRET_REF_PREFIX)) {
            throw new IdentityException(ERR_SECRET_REF, 503,
                    "spike.identity.oidc.client-secret-ref must be a "
                            + "secret:// reference, not a plain secret");
        }
        if (!isBlank(ref)
                && SecretRefs.tenantName(ref.trim()) == null
                && oidc != properties.getOidc()) {
            throw new IdentityException(ERR_SECRET_REF, 503,
                    "client-secret-ref must be secret://<name>");
        }
    }

    /**
     * Resolved client secret, or null for a public client. Only
     * {@code secret://} references are accepted.
     */
    String clientSecret() {
        return clientSecret(properties.getOidc(),
                properties.getOidc().getTokenUri());
    }

    /**
     * Resolved client secret for a call to {@code destinationUri},
     * or null for a public client. Env/default config is operator
     * authored; a per-tenant DB config is tenant-authored and its
     * reference must be bound to that tenant + the token endpoint.
     */
    String clientSecret(IdentityProperties.Oidc oidc,
                        String destinationUri) {
        String ref = oidc.getClientSecretRef();
        if (isBlank(ref)) {
            return null;
        }
        if (!ref.trim().startsWith(SECRET_REF_PREFIX)) {
            throw new IdentityException(ERR_SECRET_REF, 503,
                    "spike.identity.oidc.client-secret-ref must be a "
                            + "secret:// reference, not a plain secret");
        }
        SecretContext context = oidc == properties.getOidc()
                ? SecretContext.operator(
                        SecretContext.Purpose.IDENTITY_OIDC,
                        SecretContext.Destination.fromUrl(destinationUri))
                : SecretContext.tenant(oidc.getDefaultTenant(),
                        SecretContext.Purpose.IDENTITY_OIDC,
                        SecretContext.Destination.fromUrl(destinationUri));
        try {
            return secretResolver.resolve(context, ref.trim());
        } catch (RuntimeException e) {
            throw new IdentityException(ERR_SECRET_REF, 503,
                    "OIDC client secret does not resolve in scope");
        }
    }

    private String clientId(IdentityProperties.Oidc oidc) {
        return oidc.getClientId() == null ? "" : oidc.getClientId().trim();
    }

    private String redirectUri(IdentityProperties.Oidc oidc) {
        return oidc.getRedirectUri().trim();
    }

    /** Only same-site relative return paths are honoured. */
    static String safeReturnTo(String returnTo) {
        if (returnTo == null || returnTo.isBlank()
                || !returnTo.startsWith("/")
                || returnTo.startsWith("//")
                || returnTo.contains("\\")) {
            return "/";
        }
        return returnTo.trim();
    }

    static String codeChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(bytes);
    }

    private Map<String, Object> toClaimMap(JsonNode node) {
        Map<String, Object> claims = new LinkedHashMap<>();
        node.properties().forEach(entry -> claims.put(entry.getKey(),
                convert(entry.getValue())));
        return claims;
    }

    private Object convert(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            return toClaimMap(node);
        }
        if (node.isArray()) {
            List<Object> items = new java.util.ArrayList<>();
            node.forEach(item -> items.add(convert(item)));
            return items;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isNumber()) {
            return node.numberValue();
        }
        return node.asText();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null
                : IdentityClaimMapper.blankToNull(value.asText());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value,
                StandardCharsets.UTF_8);
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/")
                ? value.substring(0, value.length() - 1) : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String firstNonBlank(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim();
    }
}
