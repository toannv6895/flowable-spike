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
import java.security.interfaces.RSAPublicKey;
import java.util.List;

import com.example.spike.identity.application.BffSessionService;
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
 * Non-dev deployment: a session in the {@code access-viewer} group reads
 * business surfaces and is refused by the RBAC surface gate on every
 * write, complete and export route before any controller runs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spike.identity.mode=oidc",
                "spike.identity.oidc.user-claim=cognito:username",
                "spike.identity.oidc.groups-claim=cognito:groups",
                "spike.identity.oidc.tenant-claim=tenant_id",
                "spike.identity.session.encryption-key-ref"
                        + "=secret://vw-session-key",
                "spike.secrets.values.vw-session-key"
                        + "=test-session-material-0123456789abcdef",
                "spring.datasource.url=jdbc:h2:mem:vwrbac;DB_CLOSE_DELAY=-1",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.jpa.hibernate.ddl-auto=update",
                "spring.flyway.enabled=false"})
@ActiveProfiles("nondev")
class ViewerReadOnlyHttpTest {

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

    /** {cookie header, csrf token} of one session. */
    private String[] session(String user, List<String> groups) {
        var created = sessions.create(user, "tenant-a", groups, user,
                user + "@x", null, "password");
        return new String[] {
                sessions.cookieName() + "=" + created.sessionId(),
                created.csrfToken()};
    }

    private HttpResponse<String> send(String method, String path,
            String cookie, String csrf, String body) throws Exception {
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
        return client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void viewerReadsBusinessSurfacesThroughRbacGate() throws Exception {
        String[] session = session("v-reader", List.of("access-viewer"));
        HttpResponse<String> me = send("GET", "/api/identity/me",
                session[0], null, null);
        assertEquals(200, me.statusCode(), me.body());
        HttpResponse<String> dashboards = send("GET", "/api/dashboards",
                session[0], null, null);
        assertEquals(200, dashboards.statusCode(), dashboards.body());
        assertFalse(dashboards.body().contains("RBAC_FORBIDDEN"),
                dashboards.body());
    }

    @Test
    void viewerIsRefusedOnWriteCompleteAndExportRoutes() throws Exception {
        String[] session = session("v-writer", List.of("access-viewer"));
        assertRefused(send("POST", "/api/report-templates/export",
                session[0], session[1], "{}"));
        assertRefused(send("POST", "/api/dashboards",
                session[0], session[1], "{}"));
        assertRefused(send("POST", "/api/work/tasks/some-id/actions",
                session[0], session[1], "{\"actionId\":\"approve\"}"));
    }

    @Test
    void adminSessionStillPassesTheSameRoutes() throws Exception {
        String[] session = session("a-writer", List.of("admin"));
        HttpResponse<String> response = send("POST", "/api/dashboards",
                session[0], session[1], "{}");
        assertFalse(response.body().contains("RBAC_FORBIDDEN"),
                "admin session refused by the RBAC gate: "
                        + response.statusCode() + " " + response.body());
        assertTrue(response.statusCode() == 200
                        || response.statusCode() == 400,
                "unexpected status for admin: " + response.statusCode()
                        + " " + response.body());
    }

    private static void assertRefused(HttpResponse<String> response) {
        assertEquals(403, response.statusCode(), response.body());
        assertTrue(response.body().contains("RBAC_FORBIDDEN"),
                response.body());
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
}
