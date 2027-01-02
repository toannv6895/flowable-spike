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
import com.example.spike.web.api.JsonErrorController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * A ResponseStatusException raised in the web layer must reach the client
 * with its own status and an {errorCode, message} body. Going through
 * response.sendError instead makes Tomcat dispatch /error, which Spring
 * Security sees without an authentication and answers as a fresh 401 with
 * a Bearer challenge — clients read that as an expired session.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spike.identity.mode=oidc",
                "spike.identity.oidc.user-claim=cognito:username",
                "spike.identity.oidc.groups-claim=cognito:groups",
                "spike.identity.oidc.tenant-claim=tenant_id",
                "spike.identity.session.encryption-key-ref"
                        + "=secret://m2-session-key",
                "spike.secrets.values.m2-session-key"
                        + "=test-session-material-0123456789abcdef",
                "spring.datasource.url=jdbc:h2:mem:m2rse;DB_CLOSE_DELAY=-1",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.jpa.hibernate.ddl-auto=update",
                // Q1: test-fixture controller declares its own gate
                // prefix explicitly; unknown /api/** is denied.
                "spike.rbac.own-gate-prefixes=/api/test-rse",
                "spring.flyway.enabled=false"})
@ActiveProfiles("nondev")
class BffResponseStatusExceptionHttpTest {

    private static final KeyPair KEYS = generateKeys();
    private static final ObjectMapper JSON = new ObjectMapper();

    @TestConfiguration
    static class TestBeans {
        @Bean
        JwtDecoder jwtDecoder() {
            return NimbusJwtDecoder
                    .withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
        }

        @Bean
        TestRseController testRseController() {
            return new TestRseController();
        }
    }

    @RestController
    @RequestMapping("/api/test-rse")
    public static class TestRseController {
        @GetMapping("/{code}")
        public void throwStatus(@PathVariable int code) {
            throw new ResponseStatusException(HttpStatus.valueOf(code),
                    code == 401 ? "session invalid" : "reason-" + code);
        }

        @GetMapping("/headers")
        public void throwWithHeaders() {
            ChallengedException e = new ChallengedException(
                    HttpStatus.BAD_REQUEST, "bad");
            e.getHeaders().set(HttpHeaders.RETRY_AFTER, "7");
            e.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            throw e;
        }
    }

    /** Spring's own exception keeps its headers read-only and empty. */
    static final class ChallengedException extends ResponseStatusException {
        private final HttpHeaders headers = new HttpHeaders();

        ChallengedException(HttpStatus status, String reason) {
            super(status, reason);
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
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

    private String[] cookie(String user, String tenant, List<String> groups) {
        var created = sessions.create(user, tenant, groups, user,
                user + "@x", null, "password");
        return new String[] {sessions.cookieName() + "=" + created.sessionId(),
                created.csrfToken()};
    }

    private static JsonNode body(HttpResponse<String> response)
            throws Exception {
        return JSON.readTree(response.body());
    }

    @Test
    void bffSessionRseStatusesAreNotMaskedAs401AndHaveNoWwwAuthenticate()
            throws Exception {
        String[] session = cookie("alice", "tenant-a",
                List.of("access-forms"));
        for (int code : new int[] {400, 401, 403, 404, 409, 422}) {
            HttpResponse<String> response = send("GET",
                    "/api/test-rse/" + code, session[0], null, null);
            assertEquals(code, response.statusCode(),
                    code + " -> " + response.body());
            assertTrue(response.headers().firstValue("WWW-Authenticate")
                            .isEmpty(),
                    code + " carried a Bearer challenge");
            JsonNode json = body(response);
            assertEquals(JsonErrorController.errorCodeFor(code),
                    json.path("errorCode").asText(), response.body());
            assertEquals(code == 401 ? "session invalid" : "reason-" + code,
                    json.path("message").asText(), response.body());
        }
    }

    @Test
    void rse401FromControllerDoesNotMintBearerChallengeHeader()
            throws Exception {
        String[] session = cookie("bob", "tenant-a", List.of("access-forms"));
        HttpResponse<String> response = send("GET", "/api/test-rse/401",
                session[0], null, null);
        assertEquals(401, response.statusCode(), response.body());
        assertEquals("UNAUTHORIZED", body(response).path("errorCode").asText());
        assertTrue(response.headers().firstValue("WWW-Authenticate").isEmpty(),
                "controller 401 minted a Bearer challenge");
    }

    @Test
    void unauthenticatedRequestStillReturns401EntryPoint() throws Exception {
        HttpResponse<String> response = send("GET", "/api/test-rse/400",
                null, null, null);
        assertEquals(401, response.statusCode(), response.body());
        assertEquals("IDENTITY_UNAUTHENTICATED",
                body(response).path("errorCode").asText(), response.body());
        assertTrue(response.headers().firstValue("WWW-Authenticate")
                .isPresent(), "genuine unauthenticated 401 lost its challenge");
    }

    @Test
    void customRseHeadersPreservedWithoutWwwAuthenticate() throws Exception {
        String[] session = cookie("carol", "tenant-a",
                List.of("access-forms"));
        HttpResponse<String> response = send("GET", "/api/test-rse/headers",
                session[0], null, null);
        assertEquals(400, response.statusCode(), response.body());
        assertEquals("7",
                response.headers().firstValue("Retry-After").orElse(null),
                response.body());
        assertTrue(response.headers().firstValue("WWW-Authenticate").isEmpty(),
                response.body());
    }

    @Test
    void productionReportDraftKeyMismatchIs400JsonNot401() throws Exception {
        String[] session = cookie("dora", "tenant-a",
                List.of("access-modeling-write"));
        HttpResponse<String> response = send("PUT",
                "/api/report-templates/definitions/path-key/draft",
                session[0], session[1],
                "{\"definition\":{\"key\":\"different-key\",\"title\":\"t\"}}");
        assertEquals(400, response.statusCode(), response.body());
        assertEquals("INVALID_REQUEST",
                body(response).path("errorCode").asText(), response.body());
        assertFalse(body(response).path("message").asText().isBlank(),
                response.body());
        assertTrue(response.headers().firstValue("WWW-Authenticate").isEmpty(),
                response.body());
    }

    /**
     * ReportRenderController maps ResponseStatusException itself; the advice
     * must not take the exception away from it. A preview body with no
     * definition is the 400 case reachable without a definition store.
     */
    @Test
    void reportRenderControllerLocalHandlerStillWins() throws Exception {
        String[] session = cookie("erin", "tenant-a", List.of("admin"));
        HttpResponse<String> response = send("POST",
                "/api/report-templates/preview", session[0], session[1],
                "{\"format\":\"PDF\"}");
        assertEquals(400, response.statusCode(), response.body());
        assertEquals("REPORT_REFUSED",
                body(response).path("errorCode").asText(), response.body());
        assertTrue(response.headers().firstValue("Cache-Control").orElse("")
                .contains("no-store"), response.body());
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
