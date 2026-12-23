package com.example.spike.web.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * DL-P0-07: redirects are never followed, so a checked URL cannot
 * bounce to a private address; the stub counts hits on the
 * redirect target and must stay at zero. Response cap is enforced
 * while streaming.
 */
class JdkHttpTransportRedirectTest {

    private HttpServer server;
    private final AtomicInteger privateHits = new AtomicInteger();
    private String base;

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/redir", exchange -> {
            exchange.getResponseHeaders().set("Location",
                    base + "/private");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/private", exchange -> {
            privateHits.incrementAndGet();
            byte[] body = "secret".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/big", exchange -> {
            byte[] body = "x".repeat(4096)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    private com.example.spike.web.api.EgressTarget target(String url)
            throws Exception {
        return new EgressGuard(EgressGuard.defaultResolver(),
                java.util.List.of("127.0.0.1"), java.util.List.of(),
                true).checkUserDefined(url);
    }

    @Test
    void redirectToPrivateIsNotFollowed() throws Exception {
        HttpTransport.Response response = new JdkHttpTransport()
                .send(target(base + "/redir"), "GET", Map.of(), null);
        assertEquals(302, response.status());
        assertEquals(0, privateHits.get());
    }

    @Test
    void responseCapEnforcedWhileStreaming() {
        JdkHttpTransport transport = new JdkHttpTransport(1024);
        assertThrows(IOException.class, () -> transport.send(
                target(base + "/big"), "GET", Map.of(), null));
    }
}
