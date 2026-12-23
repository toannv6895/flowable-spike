package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigInteger;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.session.ClusterSessionStore;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Identity P1 OIDC BFF against a fake IdP (transport seam, no sockets
 * — sandbox blocks loopback TCP): discovery,
 * Authorization Code + PKCE login/callback, HttpOnly server session,
 * CSRF on mutating session requests, refresh-on-expiry with rotation,
 * RP logout, back-channel logout by sid, opaque-token introspection,
 * claim mapping (GROUP_/TENANT_/USER_DEFINITION_KEY_ prefixes, group
 * object-ID mapping, roles), preset defaults, secret:// enforcement
 * and the BffSessionService API the SAML login builds on.
 */
@SpringBootTest
class OidcBffTest {

    private static final String CLIENT_ID = "test-client";
    private static final String CLIENT_SECRET = "test-secret";
    private static final String GROUP_GUID =
            "11111111-2222-3333-4444-555555555555";
    private static final KeyPair KEYS = generateKeys();
    private static final FakeIdp IDP = new FakeIdp();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spike.identity.mode", () -> "oidc");
        registry.add("spike.identity.oidc.preset", () -> "generic");
        registry.add("spike.identity.oidc.issuer-uri", () -> IDP.issuer());
        registry.add("spike.identity.oidc.client-id", () -> CLIENT_ID);
        registry.add("spike.identity.oidc.client-secret-ref",
                () -> "secret://oidc-client-secret");
        registry.add("sr.secrets.oidc-client-secret",
                () -> CLIENT_SECRET);
        registry.add("spike.identity.oidc.redirect-uri",
                () -> "http://localhost/api/identity/callback");
        registry.add("spike.identity.oidc.post-logout-redirect-uri",
                () -> "http://localhost/");
        registry.add("spike.identity.oidc.user-claim",
                () -> "preferred_username");
        registry.add("spike.identity.oidc.group-mappings[" + GROUP_GUID
                + "]", () -> "managers");
        registry.add("spike.identity.oidc.opaque-token-introspection",
                () -> "true");
    }

    @TestConfiguration
    static class FakeIdpBeans {
        /** Resource-server decoder without network discovery. */
        @Bean
        JwtDecoder jwtDecoder() {
            return NimbusJwtDecoder
                    .withPublicKey((RSAPublicKey) KEYS.getPublic())
                    .build();
        }

        @Bean
        @Primary
        OidcClientService oidcClientService(
                IdentityProperties properties,
                IdentityClaimMapper claimMapper,
                SecretResolver secretResolver) {
            // Fake IdP behind the transport seam: scripted DNS +
            // exact-host operator allowlist for the http stub
            // issuer; production egress policy unchanged.
            return new OidcClientService(properties, claimMapper,
                    secretResolver, IDP, new ClusterSessionStore(), null,
                    IdentityStubEgress.guard("idp.test"));
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private BffSessionService sessions;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity()).build();
        IDP.codeExpiresIn = 3600;
        IDP.accessTokenClaimsOnly = false;
    }

    @Test
    void configIsPublicAndMeRequiresAuth() throws Exception {
        mockMvc.perform(get("/api/identity/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("oidc"))
                .andExpect(jsonPath("$.bffLogin").value(true))
                .andExpect(jsonPath("$.loginUrl")
                        .value("/api/identity/login"));
        mockMvc.perform(get("/api/identity/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pkceLoginCreatesSessionAndMapsClaims() throws Exception {
        Login login = login();
        assertThat(login.setCookie()).contains("HttpOnly")
                .contains("SameSite=Lax");
        mockMvc.perform(get("/api/identity/me")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.userId").value("alice"))
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andExpect(jsonPath("$.name").value("Alice"))
                .andExpect(jsonPath("$.email")
                        .value("alice@example.com"))
                .andExpect(jsonPath("$.authMethod").value("oidc"))
                .andExpect(jsonPath("$.csrfToken").isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@=='access-forms')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@=='managers')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@=='approvers')]")
                        .isNotEmpty())
                .andExpect(jsonPath(
                        "$.groups[?(@=='user-definition-key:approver-def')]")
                        .isNotEmpty());
        // Directory works with the session identity, no dev headers.
        mockMvc.perform(get("/api/identity/users")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isOk());
    }

    @Test
    void accessTokenClaimsFillGapsWhenIdTokenIsMinimal()
            throws Exception {
        // WSO2/Asgardeo shape: groups/roles/email released only as
        // access-token attributes; ID token + userinfo carry sub only.
        IDP.accessTokenClaimsOnly = true;
        Login login = login();
        mockMvc.perform(get("/api/identity/me")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("alice"))
                .andExpect(jsonPath("$.email")
                        .value("alice@example.com"))
                .andExpect(jsonPath("$.groups[?(@=='admin')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@=='approvers')]")
                        .isNotEmpty());
    }

    @Test
    void mutatingSessionRequestNeedsCsrfToken() throws Exception {
        Login login = login();
        String csrf = csrfOf(login);
        mockMvc.perform(post("/api/identity/users")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("IDENTITY_CSRF"));
        // With the token the request passes the filter (405: no POST
        // mapping on /users, proving it reached the dispatcher).
        mockMvc.perform(post("/api/identity/users")
                        .header("Cookie", login.cookie())
                        .header("X-CSRF-Token", csrf))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void expiredAccessTokenRefreshesServerSideWithRotation()
            throws Exception {
        IDP.codeExpiresIn = 0;
        int before = IDP.refreshCount.get();
        Login login = login();
        mockMvc.perform(get("/api/identity/me")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("alice"));
        assertThat(IDP.refreshCount.get()).isEqualTo(before + 1);
        // Force expiry again: the rotated refresh token must be used.
        sessions.find(login.sessionId()).orElseThrow()
                .setAccessTokenExpiresAt(Instant.now().minusSeconds(5));
        mockMvc.perform(get("/api/identity/me")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isOk());
        assertThat(IDP.refreshCount.get()).isEqualTo(before + 2);
    }

    @Test
    void logoutDestroysSessionAndReturnsRpLogoutUrl() throws Exception {
        Login login = login();
        MvcResult result = mockMvc.perform(post("/api/identity/logout")
                        .header("Cookie", login.cookie())
                        .header("X-CSRF-Token", csrfOf(login)))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("/logout?").contains("id_token_hint=");
        assertThat(result.getResponse().getHeader("Set-Cookie"))
                .contains("Max-Age=0");
        mockMvc.perform(get("/api/identity/me")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void backChannelLogoutDestroysSessionBySid() throws Exception {
        Login login = login();
        String logoutToken = sign(new JWTClaimsSet.Builder()
                .subject("sub-alice")
                .issuer(IDP.issuer())
                .audience(CLIENT_ID)
                .issueTime(new Date())
                .expirationTime(Date.from(
                        Instant.now().plusSeconds(300)))
                .claim("sid", "sid-1")
                .claim("events", Map.of(
                        OidcClientService.BACKCHANNEL_LOGOUT_EVENT,
                        Map.of())));
        mockMvc.perform(post("/api/identity/back-channel-logout")
                        .contentType(
                                MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", logoutToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.destroyed").value(
                        org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        mockMvc.perform(get("/api/identity/me")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isUnauthorized());
        // A plain ID token is not a logout token.
        String notLogout = sign(new JWTClaimsSet.Builder()
                .subject("sub-alice").issuer(IDP.issuer())
                .audience(CLIENT_ID).issueTime(new Date())
                .expirationTime(Date.from(
                        Instant.now().plusSeconds(300))));
        mockMvc.perform(post("/api/identity/back-channel-logout")
                        .contentType(
                                MediaType.APPLICATION_FORM_URLENCODED)
                        .param("logout_token", notLogout))
                .andExpect(status().isBadRequest());
    }

    @Test
    void opaqueBearerTokenIsIntrospected() throws Exception {
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer opaque-good"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("carol"))
                .andExpect(jsonPath("$.authMethod").value("bearer"));
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer opaque-bad"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void presetClaimDefaults() {
        // Entra: preferred_username, tid tenant mapping, app roles.
        IdentityProperties entra = properties("entra");
        entra.getOidc().getTenantMappings().put("tid-123", "default");
        var entraIdentity = new IdentityClaimMapper(entra).map(Map.of(
                "sub", "oid-1", "preferred_username", "alice@corp.test",
                "tid", "tid-123", "groups", List.of("GROUP_access-forms"),
                "roles", List.of("approvers"), "name", "Alice"));
        assertThat(entraIdentity.user()).isEqualTo("alice@corp.test");
        assertThat(entraIdentity.tenant()).isEqualTo("default");
        assertThat(entraIdentity.groups())
                .containsExactlyInAnyOrder("access-forms", "approvers");
        assertThat(entraIdentity.email()).isEqualTo("alice@corp.test");
        assertThat(new IdentityClaimMapper(entra).claimNames().scopes())
                .contains("offline_access");

        // Keycloak: realm_access.roles, group path stripping.
        var keycloak = new IdentityClaimMapper(properties("keycloak"))
                .map(Map.of(
                        "sub", "kc-1", "preferred_username", "bob",
                        "tenant_id", "default",
                        "groups", List.of("/access-forms"),
                        "realm_access",
                        Map.of("roles", List.of("managers"))));
        assertThat(keycloak.groups())
                .containsExactlyInAnyOrder("access-forms", "managers");

        // WSO2: org_id tenant, groups/roles scopes, legacy role claim.
        IdentityClaimMapper wso2 =
                new IdentityClaimMapper(properties("wso2"));
        var wso2Identity = wso2.map(Map.of(
                "sub", "nimal", "org_id", "org-9",
                "groups", List.of("access-forms"),
                IdentityClaimMapper.WSO2_ROLE_CLAIM,
                List.of("approvers")));
        assertThat(wso2Identity.tenant()).isEqualTo("org-9");
        assertThat(wso2Identity.groups())
                .containsExactlyInAnyOrder("access-forms", "approvers");
        assertThat(wso2.claimNames().scopes())
                .containsExactly("openid", "profile", "email", "groups",
                        "roles");
        // application_roles is the roles fallback when roles is absent.
        var wso2AppRoles = wso2.map(Map.of(
                "sub", "nimal", "org_id", "org-9",
                "groups", List.of("admin"),
                "application_roles", List.of("approvers")));
        assertThat(wso2AppRoles.groups())
                .containsExactlyInAnyOrder("admin", "approvers");

        // Okta: preferred_username + offline_access for refresh.
        IdentityClaimMapper okta =
                new IdentityClaimMapper(properties("okta"));
        assertThat(okta.claimNames().user())
                .isEqualTo("preferred_username");
        assertThat(okta.claimNames().scopes()).contains("offline_access");

        // Cognito: cognito:username/groups claims, custom tenant
        // attribute, no groups/offline_access scope.
        IdentityProperties cognitoProps = properties("cognito");
        cognitoProps.getOidc().setDefaultTenant("default");
        IdentityClaimMapper cognito =
                new IdentityClaimMapper(cognitoProps);
        var cognitoIdentity = cognito.map(Map.of(
                "sub", "cog-1", "cognito:username", "dave@example.com",
                "cognito:groups", List.of("admin"),
                "email", "dave@example.com", "name", "Dave"));
        assertThat(cognitoIdentity.user())
                .isEqualTo("dave@example.com");
        assertThat(cognitoIdentity.tenant()).isEqualTo("default");
        assertThat(cognitoIdentity.groups())
                .containsExactly("admin");
        assertThat(cognito.claimNames().scopes())
                .containsExactly("openid", "profile", "email");
        // A custom:tenant_id claim in the token wins over the
        // configured default tenant (tenant isolation).
        var otherTenant = cognito.map(Map.of(
                "sub", "cog-2", "cognito:username", "erin",
                "cognito:groups", List.of("users"),
                "custom:tenant_id", "tenant-b"));
        assertThat(otherTenant.tenant()).isEqualTo("tenant-b");

        // Entra tid is an IdP-scoped identifier, not an application
        // tenant: unmapped it falls back to the configured default
        // tenant (single-tenant / per-tenant provider), and only
        // stays the raw tid when no default is configured.
        IdentityProperties entraDefault = properties("entra");
        entraDefault.getOidc().setDefaultTenant("default");
        var entraUnmapped = new IdentityClaimMapper(entraDefault)
                .map(Map.of(
                        "sub", "oid-2",
                        "preferred_username", "alice@corp.test",
                        "tid", "tid-unmapped"));
        assertThat(entraUnmapped.tenant()).isEqualTo("default");
        var entraNoDefault = new IdentityClaimMapper(properties("entra"))
                .map(Map.of(
                        "sub", "oid-3",
                        "preferred_username", "alice@corp.test",
                        "tid", "tid-unmapped"));
        assertThat(entraNoDefault.tenant()).isEqualTo("tid-unmapped");

        // WSO2 org_id is likewise IdP-scoped: default wins unmapped.
        IdentityProperties wso2Default = properties("wso2");
        wso2Default.getOidc().setDefaultTenant("default");
        var wso2Unmapped = new IdentityClaimMapper(wso2Default)
                .map(Map.of("sub", "nimal", "org_id", "org-9"));
        assertThat(wso2Unmapped.tenant()).isEqualTo("default");
    }

    @Test
    void cognitoLogoutUrlUsesClientIdAndLogoutUri() {
        IdentityProperties props = properties("cognito");
        props.setMode(IdentityProperties.MODE_OIDC);
        props.getOidc().setIssuerUri(
                "https://cognito-idp.ap-southeast-1.amazonaws.com/"
                        + "ap-southeast-1_test");
        props.getOidc().setAuthorizationUri(
                "https://example.auth.ap-southeast-1.amazoncognito.com"
                        + "/oauth2/authorize");
        props.getOidc().setTokenUri(
                "https://example.auth.ap-southeast-1.amazoncognito.com"
                        + "/oauth2/token");
        props.getOidc().setUserInfoUri(
                "https://example.auth.ap-southeast-1.amazoncognito.com"
                        + "/oauth2/userInfo");
        props.getOidc().setJwkSetUri(
                "https://cognito-idp.ap-southeast-1.amazonaws.com/"
                        + "ap-southeast-1_test/.well-known/jwks.json");
        props.getOidc().setClientId("cognito-client");
        props.getOidc().setRedirectUri(
                "http://localhost:8080/api/identity/callback");
        props.getOidc().setPostLogoutRedirectUri(
                "http://localhost:5173/");
        OidcClientService client = new OidcClientService(props,
                new IdentityClaimMapper(props),
                new SecretResolverImpl(new MockEnvironment()));
        // No end_session_endpoint in Cognito discovery: /logout is
        // derived from the hosted UI domain, with client_id +
        // logout_uri instead of id_token_hint.
        assertThat(client.endSessionUrl("id-token"))
                .isEqualTo("https://example.auth.ap-southeast-1"
                        + ".amazoncognito.com/logout"
                        + "?client_id=cognito-client"
                        + "&logout_uri=http%3A%2F%2Flocalhost%3A5173%2F");
    }

    @Test
    void bffSessionServiceApiForSaml() {
        BffSessionService service =
                new BffSessionService(new IdentityProperties());
        var created = service.create("saml-user", "default",
                List.of("access-forms"), "Saml User", "s@example.com",
                "saml-session-index", "saml");
        assertThat(created.sessionId()).isNotBlank();
        assertThat(created.csrfToken()).isNotBlank();
        assertThat(service.find(created.sessionId())).isPresent();
        assertThat(service.sessionCookieHeader(created))
                .contains("HttpOnly");
        assertThat(service.destroyBySidOrSubject("saml-session-index",
                null)).isEqualTo(1);
        assertThat(service.find(created.sessionId())).isEmpty();
        var second = service.create("saml-user", "default", List.of(),
                null, null, null, "saml");
        assertThat(service.destroyBySidOrSubject(null, "saml-user"))
                .isEqualTo(1);
        assertThat(service.destroy(second.sessionId())).isFalse();
    }

    @Test
    void plainClientSecretIsRejected() {
        IdentityProperties props = properties("generic");
        props.setMode(IdentityProperties.MODE_OIDC);
        props.getOidc().setClientId(CLIENT_ID);
        props.getOidc().setRedirectUri("http://localhost/callback");
        props.getOidc().setClientSecretRef("plain-secret-value");
        OidcClientService client = new OidcClientService(props,
                new IdentityClaimMapper(props),
                new SecretResolverImpl(new MockEnvironment()));
        assertThatThrownBy(() -> client.startLogin("/"))
                .isInstanceOf(IdentityException.class)
                .hasMessageContaining("secret://");
    }

    // --- helpers ----------------------------------------------------

    private record Login(String cookie, String sessionId,
                         String setCookie) {
    }

    private Login login() throws Exception {
        MvcResult start = mockMvc.perform(
                        get("/api/identity/login").param("returnTo", "/"))
                .andExpect(status().isFound()).andReturn();
        String authorizeUrl = start.getResponse().getHeader("Location");
        assertThat(authorizeUrl).contains("code_challenge_method=S256")
                .contains("response_type=code").contains("scope=openid");
        String callback = IDP.authorize(authorizeUrl);
        Map<String, String> query = parseQuery(
                URI.create(callback).getRawQuery());
        MvcResult result = mockMvc.perform(get("/api/identity/callback")
                        .param("code", query.get("code"))
                        .param("state", query.get("state")))
                .andExpect(status().isFound()).andReturn();
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).isNotNull();
        String cookie = setCookie.split(";", 2)[0];
        return new Login(cookie, cookie.split("=", 2)[1], setCookie);
    }

    private String csrfOf(Login login) throws Exception {
        MvcResult me = mockMvc.perform(get("/api/identity/me")
                        .header("Cookie", login.cookie()))
                .andExpect(status().isOk()).andReturn();
        String body = me.getResponse().getContentAsString();
        var matcher = java.util.regex.Pattern
                .compile("\"csrfToken\":\"([^\"]+)\"").matcher(body);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private IdentityProperties properties(String preset) {
        IdentityProperties props = new IdentityProperties();
        props.getOidc().setPreset(preset);
        return props;
    }

    private static String sign(JWTClaimsSet.Builder claims)
            throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("test-key").build(),
                claims.build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
        return jwt.serialize();
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> result = new HashMap<>();
        if (raw == null) {
            return result;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                result.put(URLDecoder.decode(pair.substring(0, eq),
                                StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1),
                                StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    private static KeyPair generateKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Minimal OIDC provider behind the transport seam. */
    private static final class FakeIdp
            implements OidcClientService.Transport {
        private volatile String codeChallenge;
        private volatile String nonce;
        volatile long codeExpiresIn = 3600;
        volatile boolean accessTokenClaimsOnly;
        final AtomicInteger refreshCount = new AtomicInteger();

        String issuer() {
            return "http://idp.test";
        }

        String authorize(String authorizeUrl) {
            Map<String, String> query = parseQuery(
                    URI.create(authorizeUrl).getRawQuery());
            codeChallenge = query.get("code_challenge");
            nonce = query.get("nonce");
            return query.get("redirect_uri") + "?code=auth-code&state="
                    + query.get("state");
        }

        @Override
        public Response send(String method, String uri,
                             Map<String, String> headers, String body) {
            String path = URI.create(uri).getPath();
            return switch (path) {
                case "/.well-known/openid-configuration" -> ok("{"
                        + "\"issuer\":\"" + issuer() + "\","
                        + "\"authorization_endpoint\":\"" + issuer()
                        + "/authorize\","
                        + "\"token_endpoint\":\"" + issuer()
                        + "/token\","
                        + "\"userinfo_endpoint\":\"" + issuer()
                        + "/userinfo\","
                        + "\"jwks_uri\":\"" + issuer() + "/jwks\","
                        + "\"end_session_endpoint\":\"" + issuer()
                        + "/logout\","
                        + "\"introspection_endpoint\":\"" + issuer()
                        + "/introspect\"}");
                case "/token" -> token(headers, parseQuery(body));
                case "/userinfo" -> ok(accessTokenClaimsOnly
                        ? "{\"sub\":\"sub-alice\"}"
                        : "{\"sub\":\"sub-alice\","
                                + "\"name\":\"Alice Userinfo\","
                                + "\"email\":\"alice@example.com\"}");
                case "/jwks" -> ok(jwks());
                case "/introspect" -> introspect(parseQuery(body));
                default -> new Response(404,
                        "{\"error\":\"not_found\"}");
            };
        }

        private Response introspect(Map<String, String> form) {
            if ("opaque-good".equals(form.get("token"))) {
                return ok("{\"active\":true,\"sub\":\"sub-carol\","
                        + "\"preferred_username\":\"carol\","
                        + "\"tenant_id\":\"default\","
                        + "\"groups\":[\"access-forms\"]}");
            }
            return ok("{\"active\":false}");
        }

        private Response token(Map<String, String> headers,
                               Map<String, String> form) {
            String basic = headers.get("Authorization");
            String decoded = basic == null ? "" : new String(
                    Base64.getDecoder().decode(basic.substring(6)),
                    StandardCharsets.UTF_8);
            if (!decoded.equals(CLIENT_ID + ":" + CLIENT_SECRET)) {
                return new Response(401,
                        "{\"error\":\"invalid_client\"}");
            }
            try {
                if ("authorization_code".equals(form.get("grant_type"))) {
                    String challenge = Base64.getUrlEncoder()
                            .withoutPadding().encodeToString(MessageDigest
                                    .getInstance("SHA-256").digest(form
                                            .get("code_verifier")
                                            .getBytes(StandardCharsets
                                                    .US_ASCII)));
                    if (!challenge.equals(codeChallenge)) {
                        return new Response(400,
                                "{\"error\":\"invalid_grant\"}");
                    }
                    return ok(tokenJson("access-1", "refresh-1",
                            codeExpiresIn, true));
                }
                if ("refresh_token".equals(form.get("grant_type"))) {
                    int count = refreshCount.incrementAndGet();
                    return ok(tokenJson("access-r" + count,
                            "refresh-" + (count + 1), 3600, false));
                }
                return new Response(400,
                        "{\"error\":\"unsupported_grant_type\"}");
            } catch (Exception e) {
                return new Response(500,
                        "{\"error\":\"server_error\"}");
            }
        }

        private String tokenJson(String access, String refresh,
                                 long expiresIn, boolean withNonce)
                throws Exception {
            if (accessTokenClaimsOnly) {
                JWTClaimsSet.Builder idClaims =
                        new JWTClaimsSet.Builder()
                                .subject("sub-alice")
                                .issuer(issuer())
                                .audience(CLIENT_ID)
                                .issueTime(new Date())
                                .expirationTime(Date.from(Instant.now()
                                        .plusSeconds(3600)))
                                .claim("org_handle", "toan")
                                .claim("sid", "sid-1");
                if (withNonce) {
                    idClaims.claim("nonce", nonce);
                }
                String accessJwt = sign(new JWTClaimsSet.Builder()
                        .subject("sub-alice")
                        .issuer(issuer())
                        .audience(CLIENT_ID)
                        .issueTime(new Date())
                        .expirationTime(Date.from(
                                Instant.now().plusSeconds(3600)))
                        .claim("preferred_username", "alice")
                        .claim("username", "alice@example.com")
                        .claim("email", "alice@example.com")
                        .claim("groups", List.of("admin"))
                        .claim("roles", List.of("approvers",
                                "everyone"))
                        .claim("tenant_id", "default"));
                return "{\"access_token\":\"" + accessJwt + "\","
                        + "\"refresh_token\":\"" + refresh + "\","
                        + "\"id_token\":\"" + sign(idClaims) + "\","
                        + "\"token_type\":\"Bearer\",\"expires_in\":"
                        + expiresIn + "}";
            }
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                    .subject("sub-alice")
                    .issuer(issuer())
                    .audience(CLIENT_ID)
                    .issueTime(new Date())
                    .expirationTime(Date.from(
                            Instant.now().plusSeconds(3600)))
                    .claim("preferred_username", "alice")
                    .claim("name", "Alice")
                    .claim("email", "alice@example.com")
                    .claim("sid", "sid-1")
                    .claim("tenant_id", "ignored-tenant")
                    .claim("groups", List.of("GROUP_access-forms",
                            GROUP_GUID, "TENANT_default",
                            "USER_DEFINITION_KEY_approver-def"))
                    .claim("roles", List.of("approvers"));
            if (withNonce) {
                claims.claim("nonce", nonce);
            }
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256)
                            .keyID("test-key").build(),
                    claims.build());
            jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
            return "{\"access_token\":\"" + access + "\","
                    + "\"refresh_token\":\"" + refresh + "\","
                    + "\"id_token\":\"" + jwt.serialize() + "\","
                    + "\"token_type\":\"Bearer\",\"expires_in\":"
                    + expiresIn + "}";
        }

        private String jwks() {
            RSAPublicKey pub = (RSAPublicKey) KEYS.getPublic();
            return "{\"keys\":[{\"kty\":\"RSA\",\"kid\":\"test-key\","
                    + "\"use\":\"sig\",\"alg\":\"RS256\",\"n\":\""
                    + base64Url(pub.getModulus()) + "\",\"e\":\""
                    + base64Url(pub.getPublicExponent()) + "\"}]}";
        }

        private String base64Url(BigInteger value) {
            byte[] bytes = value.toByteArray();
            int offset = bytes.length > 1 && bytes[0] == 0 ? 1 : 0;
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    java.util.Arrays.copyOfRange(bytes, offset,
                            bytes.length));
        }

        private Response ok(String body) {
            return new Response(200, body);
        }
    }
}
