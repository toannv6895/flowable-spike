package com.example.spike.eventregistry.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.web.api.EgressGuard;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * DL-P0-07: webhook redirects are never followed; the stub counts
 * hits on the redirect target and must stay at zero.
 */
class JdkWebhookTransportRedirectTest {

    private HttpServer server;
    private final AtomicInteger privateHits = new AtomicInteger();
    private String base;

    @BeforeEach
    void startStub() throws Exception {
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
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    @Test
    void redirectToPrivateIsNotFollowed() throws Exception {
        var target = new EgressGuard(EgressGuard.defaultResolver(),
                java.util.List.of("127.0.0.1"), java.util.List.of(),
                true).checkUserDefined(base + "/redir");
        WebhookTransport.Response response =
                new JdkWebhookTransport().send(target, "POST",
                        Map.of(), "{}");
        assertEquals(302, response.status());
        assertEquals(0, privateHits.get());
    }
}
