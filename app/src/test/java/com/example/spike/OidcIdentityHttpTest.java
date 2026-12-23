package com.example.spike;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;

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
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * OIDC mode (spike.identity.mode=oidc): Bearer JWTs signed with a
 * Nimbus test RSA key are validated by the resource server and their
 * sub/groups/tenant_id claims bridged to the identity headers.
 * No token / bad token / expired = 401; valid token without the
 * required group = 403 (no dev/system bypass, spoofed identity
 * headers ignored); missing tenant claim = 403 with a stable code.
 */
@SpringBootTest(properties = {
        "spike.identity.mode=oidc",
        "spike.identity.oidc.user-claim=sub",
        "spike.identity.oidc.groups-claim=groups",
        "spike.identity.oidc.tenant-claim=tenant_id"})
class OidcIdentityHttpTest {

    private static final KeyPair KEYS = generateKeys();
    private static final KeyPair OTHER_KEYS = generateKeys();

    @TestConfiguration
    static class TestDecoder {
        @Bean
        JwtDecoder jwtDecoder() {
            return NimbusJwtDecoder
                    .withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity()).build();
    }

    @Test
    void noTokenAndDevHeadersAre401() throws Exception {
        mockMvc.perform(get("/api/identity/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode")
                        .value("IDENTITY_UNAUTHENTICATED"));
        // Dev-header stand-in is not accepted in oidc mode.
        mockMvc.perform(get("/api/identity/users")
                        .header("X-User", "olivia")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/design/workspaces"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validTokenMapsClaimsToIdentity() throws Exception {
        String token = token(KEYS, "alice", "default",
                List.of("access-forms", "approvers"), 300);
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("oidc"))
                .andExpect(jsonPath("$.userId").value("alice"))
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andExpect(jsonPath("$.groups[0]").value("access-forms"));
        mockMvc.perform(get("/api/identity/users")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='olivia')]").isNotEmpty())
                .andExpect(jsonPath("$.items[?(@.id=='other-tenant-user')]")
                        .isEmpty());
    }

    @Test
    void tenantClaimScopesDirectory() throws Exception {
        String token = token(KEYS, "bob", "other",
                List.of("access-forms"), 300);
        mockMvc.perform(get("/api/identity/users")
                        .header("Authorization", "Bearer " + token)
                        // Spoofed tenant header must be overwritten.
                        .header("X-Tenant", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='other-tenant-user')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.items[?(@.id=='olivia')]").isEmpty());
    }

    @Test
    void tokenWithoutGroupsIs403NotDevBypass() throws Exception {
        String token = token(KEYS, "carol", "default", List.of(), 300);
        mockMvc.perform(get("/api/identity/users")
                        .header("Authorization", "Bearer " + token)
                        // Spoofed groups header must be overwritten.
                        .header("X-Groups", "access-forms,admin"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups.length()").value(0));
    }

    @Test
    void missingTenantClaimIs403WithCode() throws Exception {
        String token = token(KEYS, "dave", null,
                List.of("access-forms"), 300);
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("IDENTITY_TENANT_MISSING"));
    }

    @Test
    void expiredAndWrongKeyTokensAre401() throws Exception {
        String expired = token(KEYS, "alice", "default",
                List.of("access-forms"), -300);
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
        String wrongKey = token(OTHER_KEYS, "alice", "default",
                List.of("access-forms"), 300);
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer " + wrongKey))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authorityPrefixesAndRolesAreMapped() throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("erin")
                .issuer("https://issuer.example.test")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim("groups", List.of("GROUP_access-forms",
                        "TENANT_default",
                        "USER_DEFINITION_KEY_approver-def"))
                .claim("roles", List.of("approvers"))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("test-key").build(), claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
        mockMvc.perform(get("/api/identity/me")
                        .header("Authorization",
                                "Bearer " + jwt.serialize()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andExpect(jsonPath("$.groups[?(@=='access-forms')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@=='approvers')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.userDefinitionKey")
                        .value("approver-def"));
    }

    @Test
    void webhookPathStaysPublicForItsOwnAuth() throws Exception {
        // No Bearer token: reaches the webhook handler (own API-key/HMAC
        // auth), so the answer is the handler's, not a 401 from OIDC.
        int status = mockMvc.perform(post("/api/event-registry/webhooks/nope")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn().getResponse().getStatus();
        org.assertj.core.api.Assertions.assertThat(status)
                .isNotEqualTo(401);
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

    private String token(KeyPair keys, String subject, String tenant,
                         List<String> groups, long expiresInSeconds)
            throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer("https://issuer.example.test")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(expiresInSeconds)))
                .claim("groups", groups);
        if (tenant != null) {
            claims.claim("tenant_id", tenant);
        }
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("test-key").build(),
                claims.build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) keys.getPrivate()));
        return jwt.serialize();
    }
}
