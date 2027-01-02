package com.example.spike.serviceregistry.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.serviceregistry.api.AuthTypes;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Q4-5/Q4-6 + timeout (Q4-3) against a real local HTTP server on
 * loopback through the production pinned transport. The digest
 * password is generated per run; no secret literal is committed.
 */
class DigestMultipartQ4Test {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String start(com.sun.net.httpserver.HttpHandler handler)
            throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors
                .newCachedThreadPool());
        server.createContext("/", handler);
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String hash(String algorithm, String input)
            throws Exception {
        return HexFormat.of().formatHex(MessageDigest
                .getInstance(algorithm)
                .digest(input.getBytes(StandardCharsets.UTF_8)));
    }

    /** Digest-protected handler verifying RFC 7616 responses. */
    private com.sun.net.httpserver.HttpHandler digestHandler(
            String algorithm, String username, String password,
            AtomicInteger hits) {
        String nonce = "q4nonce" + UUID.randomUUID();
        return exchange -> {
            hits.incrementAndGet();
            String auth = exchange.getRequestHeaders()
                    .getFirst("Authorization");
            boolean ok = false;
            if (auth != null && auth.startsWith("Digest ")) {
                try {
                    String jca = algorithm.startsWith("SHA")
                            ? "SHA-256" : "MD5";
                    String ha1 = hash(jca,
                            username + ":q4realm:" + password);
                    String ha2 = hash(jca, exchange.getRequestMethod()
                            + ":" + exchange.getRequestURI());
                    // Recompute with the cnonce the client sent.
                    String cnonce = auth.replaceAll(
                            ".*cnonce=\"([^\"]+)\".*", "$1");
                    String expected = hash(jca, ha1 + ":" + nonce
                            + ":00000001:" + cnonce + ":auth:" + ha2);
                    ok = auth.contains("response=\"" + expected + "\"")
                            && auth.contains("username=\"" + username
                                    + "\"");
                } catch (Exception e) {
                    ok = false;
                }
            }
            if (!ok) {
                exchange.getResponseHeaders().set("WWW-Authenticate",
                        "Digest realm=\"q4realm\", nonce=\"" + nonce
                                + "\", qop=\"auth\", algorithm="
                                + algorithm);
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(401, body.length);
                exchange.getResponseBody().write(body);
            } else {
                byte[] body = "{\"ok\":true}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        };
    }

    private ServiceDefinition digestDef(String base, String username) {
        var auth = new ServiceDefinition.AuthProfile(AuthTypes.DIGEST,
                username, "secret://digest-pw", null, null, null,
                null, null);
        return Q4TestSupport.definition("t1", base, auth,
                Q4TestSupport.operation("GET", null, null));
    }

    @Test
    void digestMd5ChallengeResponseSucceeds() throws Exception {
        String password = UUID.randomUUID().toString();
        var hits = new AtomicInteger();
        String base = start(digestHandler("MD5", "alice", password, hits));
        var executor = Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1",
                        Map.of("secret://digest-pw", password)));
        ServiceDefinition definition = digestDef(base, "alice");
        var result = executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of());
        assertThat(result.get("ok").asBoolean()).isTrue();
        assertThat(hits.get()).isEqualTo(2);
    }

    @Test
    void digestSha256ChallengeResponseSucceeds() throws Exception {
        String password = UUID.randomUUID().toString();
        var hits = new AtomicInteger();
        String base = start(
                digestHandler("SHA-256", "bob", password, hits));
        var executor = Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1",
                        Map.of("secret://digest-pw", password)));
        ServiceDefinition definition = digestDef(base, "bob");
        var result = executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of());
        assertThat(result.get("ok").asBoolean()).isTrue();
        assertThat(hits.get()).isEqualTo(2);
    }

    @Test
    void digestWrongPasswordFailsWithoutLoop() throws Exception {
        var hits = new AtomicInteger();
        String base = start(digestHandler("SHA-256", "alice",
                UUID.randomUUID().toString(), hits));
        var executor = Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1", Map.of(
                        "secret://digest-pw",
                        UUID.randomUUID().toString())));
        ServiceDefinition definition = digestDef(base, "alice");
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SERVICE_HTTP_401");
        // Challenge + one answer, never a loop.
        assertThat(hits.get()).isEqualTo(2);
    }

    @Test
    void multipartFieldAndFileArriveIntact() throws Exception {
        var received = new AtomicReference<String>();
        var contentType = new AtomicReference<String>();
        String base = start(exchange -> {
            contentType.set(exchange.getRequestHeaders()
                    .getFirst("Content-Type"));
            received.set(new String(
                    exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        var spec = new ServiceDefinition.MultipartSpec(List.of(
                new ServiceDefinition.MultipartPart("title", null, null,
                        "{{title}}", "TEXT"),
                new ServiceDefinition.MultipartPart("doc",
                        "{{filename}}", "text/plain", "{{content}}",
                        "TEXT"),
                new ServiceDefinition.MultipartPart("empty",
                        "empty.txt", null, "", "TEXT")),
                null);
        var operation = Q4TestSupport.operation("POST", null, spec);
        ServiceDefinition definition = Q4TestSupport.definition(
                "t1", base, ServiceDefinition.AuthProfile.none(),
                operation);
        var executor = Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1", Map.of()));
        executor.execute(definition, operation, Map.of(
                "title", "Bao cao", "filename", "a.txt",
                "content", "hello-multipart"), List.of());
        assertThat(contentType.get())
                .startsWith("multipart/form-data; boundary=");
        assertThat(received.get())
                .contains("name=\"title\"")
                .contains("Bao cao")
                .contains("name=\"doc\"; filename=\"a.txt\"")
                .contains("hello-multipart")
                .contains("name=\"empty\"; filename=\"empty.txt\"");
    }

    @Test
    void multipartLargeWithinCapAndOverCapRejectedBeforeNetwork()
            throws Exception {
        var hits = new AtomicInteger();
        String base = start(exchange -> {
            hits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        String big = "x".repeat(1024 * 1024);
        var spec = new ServiceDefinition.MultipartSpec(List.of(
                new ServiceDefinition.MultipartPart("blob", "b.bin",
                        null, "{{blob}}", "TEXT")),
                2L * 1024 * 1024);
        var operation = Q4TestSupport.operation("POST", null, spec);
        ServiceDefinition definition = Q4TestSupport.definition(
                "t1", base, ServiceDefinition.AuthProfile.none(),
                operation);
        var executor = Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1", Map.of()));
        executor.execute(definition, operation, Map.of("blob", big),
                List.of());
        assertThat(hits.get()).isEqualTo(1);

        var smallCap = new ServiceDefinition.MultipartSpec(
                spec.parts(), 1024L);
        var cappedOperation = Q4TestSupport.operation("POST", null,
                smallCap);
        ServiceDefinition capped = Q4TestSupport.definition(
                "t1", base, ServiceDefinition.AuthProfile.none(),
                cappedOperation);
        assertThatThrownBy(() -> executor.execute(capped,
                cappedOperation, Map.of("blob", big), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.MULTIPART_TOO_LARGE);
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void requestTimeoutCutsSlowCallAndRetryRecovers()
            throws Exception {
        var hits = new AtomicInteger();
        String base = start(exchange -> {
            if (hits.incrementAndGet() == 1) {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            try {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } catch (IOException ignored) {
                // Client already timed out on the first hit.
            }
            exchange.close();
        });
        var policy = new ServiceDefinition.ResiliencePolicy(2, 1L, 1.0,
                5L, null, null, 300L, null, null);
        var operation = Q4TestSupport.operation("GET", policy, null);
        ServiceDefinition definition = Q4TestSupport.definition(
                "t1", base, ServiceDefinition.AuthProfile.none(),
                operation);
        var executor = Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1", Map.of()));
        long startMs = System.currentTimeMillis();
        var result = executor.execute(definition, operation,
                Map.of(), List.of());
        long elapsed = System.currentTimeMillis() - startMs;
        assertThat(result.get("ok").asBoolean()).isTrue();
        assertThat(hits.get()).isEqualTo(2);
        assertThat(elapsed).isLessThan(1400);
    }

    @Test
    void pairwiseMultipartPostRetriesOnlyWithIdempotencyKey()
            throws Exception {
        var hits = new AtomicInteger();
        var keys = new java.util.concurrent.CopyOnWriteArrayList<String>();
        String base = start(exchange -> {
            exchange.getRequestBody().readAllBytes();
            keys.add(exchange.getRequestHeaders()
                    .getFirst("Idempotency-Key"));
            int status = hits.incrementAndGet() == 1 ? 503 : 200;
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        var spec = new ServiceDefinition.MultipartSpec(List.of(
                new ServiceDefinition.MultipartPart("f", "f.txt", null,
                        "data", "TEXT")), null);
        var operation = Q4TestSupport.operation("POST",
                Q4TestSupport.resilience(3, "{{uuid}}", null), spec);
        ServiceDefinition definition = Q4TestSupport.definition(
                "t1", base, ServiceDefinition.AuthProfile.none(),
                operation);
        var executor = Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1", Map.of()));
        executor.execute(definition, operation, Map.of(), List.of());
        assertThat(hits.get()).isEqualTo(2);
        assertThat(keys.get(0)).isNotBlank().isEqualTo(keys.get(1));
    }
}
