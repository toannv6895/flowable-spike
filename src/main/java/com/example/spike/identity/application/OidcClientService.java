package com.example.spike.identity.application;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.session.ClusterSessionStore;
import com.example.spike.serviceregistry.infrastructure.SecretResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Generic OIDC client for the BFF login: discovery (or per-endpoint
 * overrides), Authorization Code + PKCE, code exchange, refresh,
 * userinfo, opaque-token introspection, RP-initiated logout URL and
 * back-channel logout token validation. No vendor branching — Entra/
 * Keycloak/Okta/WSO2 differ only through preset claim/scope defaults
 * in {@link IdentityClaimMapper} and the configured issuer.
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
                                String returnTo, Instant expiresAt) {
    }

    /** HTTP seam to the IdP; tests substitute a fake IdP transport. */
    public interface Transport {
        record Response(int status, String body) {
        }

        Response send(String method, String uri,
                      Map<String, String> headers, String body)
                throws Exception;
    }

    private final IdentityProperties properties;
    private final IdentityClaimMapper claimMapper;
    private final SecretResolver secretResolver;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Transport transport;
    private final SecureRandom random = new SecureRandom();
    private final ClusterSessionStore pendingStore;
    private volatile Endpoints discovered;
    private volatile JWKSet jwkSet;

    @Autowired
    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             ClusterSessionStore pendingStore) {
        this(properties, claimMapper, secretResolver, jdkTransport(),
                pendingStore);
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver) {
        this(properties, claimMapper, secretResolver, jdkTransport(),
                new ClusterSessionStore());
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             Transport transport) {
        this(properties, claimMapper, secretResolver, transport,
                new ClusterSessionStore());
    }

    public OidcClientService(IdentityProperties properties,
                             IdentityClaimMapper claimMapper,
                             SecretResolver secretResolver,
                             Transport transport,
                             ClusterSessionStore pendingStore) {
        this.properties = properties;
        this.claimMapper = claimMapper;
        this.secretResolver = secretResolver;
        this.transport = transport;
        this.pendingStore = pendingStore;
    }

    private static Transport jdkTransport() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(HTTP_TIMEOUT)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        return (method, uri, headers, body) -> {
            HttpRequest.Builder request = HttpRequest
                    .newBuilder(URI.create(uri)).timeout(HTTP_TIMEOUT);
            headers.forEach(request::header);
            if ("POST".equals(method)) {
                request.POST(HttpRequest.BodyPublishers.ofString(
                        body == null ? "" : body));
            } else {
                request.GET();
            }
            HttpResponse<String> response = client.send(request.build(),
                    HttpResponse.BodyHandlers.ofString());
            return new Transport.Response(response.statusCode(),
                    response.body());
        };
    }

    // --- discovery -------------------------------------------------

    /** Endpoints from overrides, falling back to the discovery doc. */
    public Endpoints endpoints() {
        IdentityProperties.Oidc oidc = properties.getOidc();
        Endpoints doc = needsDiscovery(oidc) ? discover() : null;
        String authorizationUri = firstNonBlank(
                oidc.getAuthorizationUri(),
                doc == null ? null : doc.authorizationUri());
        String endSessionUri = firstNonBlank(oidc.getEndSessionUri(),
                doc == null ? null : doc.endSessionUri());
        if (isBlank(endSessionUri) && isCognitoPreset()) {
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

    private boolean isCognitoPreset() {
        return IdentityProperties.PRESET_COGNITO.equalsIgnoreCase(
                String.valueOf(properties.getOidc().getPreset()).trim());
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

    private Endpoints discover() {
        Endpoints cached = discovered;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (discovered != null) {
                return discovered;
            }
            IdentityProperties.Oidc oidc = properties.getOidc();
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
            discovered = new Endpoints(
                    text(doc, "issuer"),
                    text(doc, "authorization_endpoint"),
                    text(doc, "token_endpoint"),
                    text(doc, "userinfo_endpoint"),
                    text(doc, "jwks_uri"),
                    text(doc, "end_session_endpoint"),
                    text(doc, "introspection_endpoint"),
                    text(doc, "revocation_endpoint"));
            LOG.info("OIDC discovery loaded from {} (issuer={})", url,
                    discovered.issuer());
            return discovered;
        }
    }


    /** Drop cached discovery/JWKS after runtime config reload. */
    public void clearCache() {
        discovered = null;
        jwkSet = null;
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
    public ConfigTest testConfiguration(IdentityProperties.Oidc candidate) {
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
                String resolved = secretResolver.resolve(ref.trim());
                checks.add(new ConfigCheck("clientSecret",
                        resolved != null && !resolved.isBlank(),
                        ref.trim()));
            } catch (RuntimeException e) {
                checks.add(new ConfigCheck("clientSecret", false,
                        e.getMessage()));
            }
        }
        boolean ok = checks.stream().allMatch(ConfigCheck::ok);
        return new ConfigTest(ok, List.copyOf(checks), endpoints);
    }

    // --- login (Authorization Code + PKCE) --------------------------

    /** Starts a login: stores state/nonce/verifier, builds the URL. */
    public LoginStart startLogin(String returnTo) {
        requireBffConfigured();
        Endpoints endpoints = endpoints();
        if (isBlank(endpoints.authorizationUri())) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC authorization endpoint is not configured");
        }
        String state = randomToken();
        String nonce = randomToken();
        String verifier = randomToken() + randomToken();
        pendingStore.putPending(state, new ClusterSessionStore.PendingRow(
                nonce, verifier, safeReturnTo(returnTo),
                Instant.now().plus(PENDING_TTL)));
        String url = endpoints.authorizationUri()
                + (endpoints.authorizationUri().contains("?") ? "&" : "?")
                + "response_type=code"
                + "&client_id=" + encode(clientId())
                + "&redirect_uri=" + encode(redirectUri())
                + "&scope=" + encode(String.join(" ",
                        claimMapper.claimNames().scopes()))
                + "&state=" + encode(state)
                + "&nonce=" + encode(nonce)
                + "&code_challenge=" + encode(codeChallenge(verifier))
                + "&code_challenge_method=S256";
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
        requireBffConfigured();
        PendingLogin login = pendingStore
                .consumePending(state, Instant.now())
                .map(row -> new PendingLogin(row.nonce(), row.codeVerifier(),
                        row.returnTo(), row.expiresAt()))
                .orElse(null);
        if (login == null) {
            throw new IdentityException(ERR_STATE, 400,
                    "Unknown or expired OIDC login state");
        }
        if (isBlank(code)) {
            throw new IdentityException(ERR_STATE, 400,
                    "OIDC callback has no code");
        }
        TokenResponse tokens = tokenRequest(Map.of(
                "grant_type", "authorization_code",
                "code", code,
                "redirect_uri", redirectUri(),
                "code_verifier", login.codeVerifier()));
        Map<String, Object> claims = new LinkedHashMap<>(
                accessTokenClaims(tokens.accessToken()));
        if (!isBlank(tokens.accessToken())
                && !isBlank(endpoints().userInfoUri())) {
            try {
                claims.putAll(userInfo(tokens.accessToken()));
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
                validateIdToken(tokens.idToken(), login.nonce());
        String userinfoSub = IdentityClaimMapper.text(claims, "sub");
        String idSub = IdentityClaimMapper.text(idClaims, "sub");
        if (userinfoSub != null && idSub != null
                && !userinfoSub.equals(idSub)) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "Userinfo subject does not match ID token subject");
        }
        claims.putAll(idClaims);
        return new CompletedLogin(tokens, claims, login.returnTo());
    }

    public record CompletedLogin(TokenResponse tokens,
                                 Map<String, Object> claims,
                                 String returnTo) {
    }

    /** Refresh-token grant; returns the (possibly rotated) tokens. */
    public TokenResponse refresh(String refreshToken) {
        return tokenRequest(Map.of(
                "grant_type", "refresh_token",
                "refresh_token", refreshToken));
    }

    /** Claims from a refreshed ID token, when the IdP issued one. */
    public Map<String, Object> refreshedClaims(TokenResponse tokens) {
        Map<String, Object> claims = new LinkedHashMap<>(
                accessTokenClaims(tokens.accessToken()));
        if (!isBlank(tokens.idToken())) {
            claims.putAll(validateIdToken(tokens.idToken(), null));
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
    private Map<String, Object> accessTokenClaims(String accessToken) {
        if (isBlank(accessToken)
                || accessToken.chars().filter(c -> c == '.').count()
                        != 2) {
            return Map.of();
        }
        try {
            Map<String, Object> claims = validateJwt(accessToken);
            String issuer = endpoints().issuer();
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
        String uri = endpoints().introspectionUri();
        if (isBlank(uri)) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC introspection endpoint is not configured");
        }
        JsonNode node = postForm(uri,
                Map.of("token", token, "token_type_hint", "access_token"),
                true, ERR_TOKEN);
        return toClaimMap(node);
    }

    public Map<String, Object> userInfo(String accessToken) {
        String uri = endpoints().userInfoUri();
        if (isBlank(uri)) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC userinfo endpoint is not configured");
        }
        return toClaimMap(getJson(uri, accessToken, ERR_TOKEN));
    }

    // --- logout ------------------------------------------------------

    /**
     * RP-initiated logout URL, or null when the IdP publishes no
     * end-session endpoint (local session destruction still applies).
     */
    public String endSessionUrl(String idTokenHint) {
        String uri;
        try {
            uri = endpoints().endSessionUri();
        } catch (IdentityException e) {
            LOG.warn("OIDC end-session lookup failed: {}", e.getMessage());
            return null;
        }
        if (isBlank(uri)) {
            return null;
        }
        String postLogout = properties.getOidc()
                .getPostLogoutRedirectUri();
        if (isCognitoPreset()) {
            // Cognito managed-login logout is not RP-initiated OIDC:
            // it takes client_id + logout_uri (must be registered in
            // the app client's sign-out URLs) and ignores
            // id_token_hint/post_logout_redirect_uri.
            StringBuilder url = new StringBuilder(uri)
                    .append(uri.contains("?") ? "&" : "?")
                    .append("client_id=").append(encode(
                            String.valueOf(
                                    properties.getOidc().getClientId())));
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
        Map<String, Object> claims;
        try {
            claims = validateJwt(logoutToken);
        } catch (IdentityException e) {
            throw new IdentityException(ERR_LOGOUT_TOKEN, 400,
                    "Invalid logout token: " + e.getMessage());
        }
        checkIssuerAndAudience(claims, ERR_LOGOUT_TOKEN);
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
        Map<String, Object> claims;
        try {
            claims = validateJwt(idToken);
        } catch (IdentityException e) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "Invalid ID token: " + e.getMessage());
        }
        checkIssuerAndAudience(claims, ERR_ID_TOKEN);
        if (expectedNonce != null && !expectedNonce.equals(
                IdentityClaimMapper.text(claims, "nonce"))) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "ID token nonce does not match the login request");
        }
        return claims;
    }

    private void checkIssuerAndAudience(Map<String, Object> claims,
                                        String errorCode) {
        String issuer = endpoints().issuer();
        String tokenIssuer = IdentityClaimMapper.text(claims, "iss");
        if (!isBlank(issuer) && tokenIssuer != null
                && !issuer.equals(tokenIssuer)) {
            throw new IdentityException(errorCode, 401,
                    "Token issuer does not match the configured issuer");
        }
        List<String> audience =
                IdentityClaimMapper.values(claims, "aud");
        if (!audience.isEmpty() && !audience.contains(clientId())) {
            throw new IdentityException(errorCode, 401,
                    "Token audience does not contain the client id");
        }
    }

    /**
     * Signature (RS256 against the IdP JWKS, fetched through the same
     * transport as every other IdP call) + exp/nbf validation.
     * Unknown kid triggers one JWKS refresh (key rotation).
     */
    private Map<String, Object> validateJwt(String token) {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (Exception e) {
            throw new IdentityException(ERR_ID_TOKEN, 401,
                    "Unparseable JWT");
        }
        String kid = jwt.getHeader().getKeyID();
        if (!verify(jwt, kid, false) && !verify(jwt, kid, true)) {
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

    private boolean verify(SignedJWT jwt, String kid, boolean refresh) {
        JWKSet keys = jwkSet(refresh);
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

    private JWKSet jwkSet(boolean refresh) {
        JWKSet cached = jwkSet;
        if (cached != null && !refresh) {
            return cached;
        }
        synchronized (this) {
            if (jwkSet != null && !refresh) {
                return jwkSet;
            }
            String uri = endpoints().jwkSetUri();
            if (isBlank(uri)) {
                throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                        "OIDC JWKS URI is not configured");
            }
            try {
                jwkSet = JWKSet.parse(
                        getJson(uri, null, ERR_DISCOVERY).toString());
            } catch (IdentityException e) {
                throw e;
            } catch (Exception e) {
                throw new IdentityException(ERR_DISCOVERY, 502,
                        "Cannot parse IdP JWKS: " + e.getMessage());
            }
            return jwkSet;
        }
    }

    // --- HTTP plumbing ------------------------------------------------

    private TokenResponse tokenRequest(Map<String, String> form) {
        String uri = endpoints().tokenUri();
        if (isBlank(uri)) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC token endpoint is not configured");
        }
        Map<String, String> body = new LinkedHashMap<>(form);
        body.put("client_id", clientId());
        JsonNode node = postForm(uri, body, true, ERR_TOKEN);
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

    private JsonNode postForm(String uri, Map<String, String> form,
                              boolean clientAuth, String errorCode) {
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
            String secret = clientSecret();
            if (secret != null) {
                String basic = Base64.getEncoder().encodeToString(
                        (encode(clientId()) + ":" + encode(secret))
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
        try {
            Transport.Response response =
                    transport.send(method, uri, headers, body);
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

    private void requireBffConfigured() {
        if (!properties.isBffLoginConfigured()) {
            throw new IdentityException(ERR_NOT_CONFIGURED, 503,
                    "OIDC BFF login needs spike.identity.mode=oidc, "
                            + "oidc.client-id and oidc.redirect-uri");
        }
        clientSecret(); // fail fast on a non-secret:// reference
    }

    /**
     * Resolved client secret, or null for a public client. Only
     * {@code secret://} references are accepted.
     */
    String clientSecret() {
        String ref = properties.getOidc().getClientSecretRef();
        if (isBlank(ref)) {
            return null;
        }
        if (!ref.trim().startsWith(SECRET_REF_PREFIX)) {
            throw new IdentityException(ERR_SECRET_REF, 503,
                    "spike.identity.oidc.client-secret-ref must be a "
                            + "secret:// reference, not a plain secret");
        }
        return secretResolver.resolve(ref.trim());
    }

    private String clientId() {
        return properties.getOidc().getClientId() == null ? ""
                : properties.getOidc().getClientId().trim();
    }

    private String redirectUri() {
        return properties.getOidc().getRedirectUri().trim();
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
