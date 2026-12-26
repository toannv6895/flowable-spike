package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import com.example.spike.identity.application.BffSessionService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;

/**
 * Non-dev deployment: a verified BFF session or Bearer JWT must reach the
 * record-definition API with its own tenant and groups, and client-sent
 * identity headers must carry no authority of their own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spike.identity.mode=oidc",
                "spike.identity.oidc.user-claim=cognito:username",
                "spike.identity.oidc.groups-claim=cognito:groups",
                "spike.identity.oidc.tenant-claim=tenant_id",
                "spike.identity.session.encryption-key-ref"
                        + "=secret://m1-session-key",
                "spike.secrets.values.m1-session-key"
                        + "=test-session-material-0123456789abcdef",
                "spring.datasource.url=jdbc:h2:mem:m1bff;DB_CLOSE_DELAY=-1",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.jpa.hibernate.ddl-auto=update",
                "spring.flyway.enabled=false"})
@ActiveProfiles("nondev")
class BffCurrentUserContextHttpTest {

    private static final KeyPair KEYS = generateKeys();

    @TestConfiguration
    static class TestDecoder {
        @Bean
        JwtDecoder jwtDecoder() {
            return NimbusJwtDecoder
                    .withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private BffSessionService sessions;

    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER).build();

    private HttpResponse<String> send(String method, String path,
            String cookie, String csrf, String body, String... headers)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        if (csrf != null) {
            builder.header(BffSessionService.CSRF_HEADER, csrf);
        }
        if (body != null) {
            builder.header("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        }
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String cookie(String user, String tenant, List<String> groups) {
        var created = sessions.create(user, tenant, groups, user,
                user + "@x", null, "password");
        return sessions.cookieName() + "=" + created.sessionId()
                + "|" + created.csrfToken();
    }

    private static String id(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf('|'));
    }

    private static String csrf(String cookie) {
        return cookie.substring(cookie.indexOf('|') + 1);
    }

    @Test
    void bffSessionReturns200OnRecordDefinitionsNonDevWithSpoofedHeaders()
            throws Exception {
        String session = cookie("alice", "tenant-a", List.of("admin"));
        HttpResponse<String> response = send("GET", "/api/records/definitions",
                sessions.cookieName() + "=" + id(session), null, null,
                "X-User", "attacker", "X-Tenant", "evil-tenant",
                "X-Groups", "evil");
        assertEquals(200, response.statusCode(), response.body());
    }

    @Test
    void bffSessionCanCreateDraftInSessionTenantIgnoringSpoofedHeaders()
            throws Exception {
        String session = cookie("alice", "tenant-a", List.of("admin"));
        String other = cookie("bob", "tenant-b", List.of("admin"));
        String body = "{\"tenantId\":\"tenant-a\",\"typeKey\":\"m1_rec_bff\","
                + "\"version\":0,\"status\":\"DRAFT\",\"fields\":[],"
                + "\"allowedGroups\":[\"access-forms\"],"
                + "\"initialStatus\":\"ACTIVE\",\"labels\":{}}";
        HttpResponse<String> created = send("POST", "/api/records/definitions",
                sessions.cookieName() + "=" + id(session), csrf(session), body,
                "X-User", "attacker", "X-Tenant", "evil-tenant");
        assertEquals(201, created.statusCode(), created.body());
        assertTrue(created.body().contains("\"m1_rec_bff\""), created.body());
        HttpResponse<String> listed = send("GET", "/api/records/definitions",
                sessions.cookieName() + "=" + id(session), null, null);
        assertEquals(200, listed.statusCode(), listed.body());
        assertTrue(listed.body().contains("m1_rec_bff"), listed.body());
        HttpResponse<String> otherTenant = send("GET",
                "/api/records/definitions",
                sessions.cookieName() + "=" + id(other), null, null);
        assertEquals(200, otherTenant.statusCode(), otherTenant.body());
        assertFalse(otherTenant.body().contains("m1_rec_bff"),
                "tenant-a draft leaked into tenant-b: " + otherTenant.body());
    }

    @Test
    void bearerJwtSetsPrincipalNonDevReturns200OnRecordDefinitions()
            throws Exception {
        String jwt = token("jwt-alice", "tenant-a", List.of("admin"));
        HttpResponse<String> response = send("GET", "/api/records/definitions",
                null, null, null, "Authorization", "Bearer " + jwt);
        assertEquals(200, response.statusCode(), response.body());
    }

    @Test
    void spoofedIdentityHeadersWithoutCredentialsAre401() throws Exception {
        HttpResponse<String> response = send("GET", "/api/records/definitions",
                null, null, null,
                "X-User", "attacker", "X-Tenant", "tenant-a",
                "X-Groups", "admin");
        assertEquals(401, response.statusCode(), response.body());
    }

    @Test
    void csrfStillEnforcedWithSessionCookie() throws Exception {
        String session = cookie("carol", "tenant-a", List.of("admin"));
        HttpResponse<String> response = send("POST", "/api/records/definitions",
                sessions.cookieName() + "=" + id(session), null,
                "{\"tenantId\":\"tenant-a\",\"typeKey\":\"m1_no_csrf\","
                        + "\"version\":0,\"status\":\"DRAFT\",\"fields\":[]}");
        assertEquals(403, response.statusCode(), response.body());
        assertFalse(response.body().contains("UNAUTHORIZED"), response.body());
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

    private String token(String subject, String tenant, List<String> groups)
            throws Exception {
        Instant now = Instant.now();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID("test-key").build(),
                new JWTClaimsSet.Builder()
                        .subject(subject)
                        .issuer("https://issuer.example.test")
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(300)))
                        .claim("cognito:username", subject)
                        .claim("cognito:groups", groups)
                        .claim("tenant_id", tenant)
                        .build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
        return jwt.serialize();
    }
}
