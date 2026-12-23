package com.example.spike.eventregistry.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Webhook DNS pinning probe: the resolver rebinds to metadata on
 * any second lookup; the send must connect to the checked
 * address, resolve exactly once, and never follow a redirect to
 * a private address.
 */
class JdkWebhookTransportPinnedTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicInteger privateHits = new AtomicInteger();

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByAddress(
                    AddressScope.parseLiteral(literal).orElseThrow());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/hook", exchange -> {
            hits.incrementAndGet();
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/redir", exchange -> {
            exchange.getResponseHeaders().set("Location",
                    "http://127.0.0.1:" + port + "/private");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/private", exchange -> {
            privateHits.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    private EgressGuard rebindingGuard(AtomicInteger resolves) {
        return new EgressGuard(host -> {
            if (resolves.incrementAndGet() > 1) {
                return List.of(ip("169.254.169.254"));
            }
            return List.of(ip("127.0.0.1"));
        }, List.of("hook.example.test"), List.of(), true);
    }

    @Test
    void rebindingSecondAnswerNeverUsed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        EgressTarget target = rebindingGuard(resolves)
                .checkUserDefined(
                        "http://hook.example.test:" + port + "/hook");
        WebhookTransport.Response response =
                new JdkWebhookTransport().send(target, "POST",
                        Map.of("Content-Type", "application/json"),
                        "{}");
        assertEquals(200, response.status());
        assertEquals(1, resolves.get());
        assertEquals(1, hits.get());
    }

    @Test
    void redirectToPrivateIsNotFollowed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        EgressTarget target = rebindingGuard(resolves)
                .checkUserDefined(
                        "http://hook.example.test:" + port + "/redir");
        WebhookTransport.Response response =
                new JdkWebhookTransport().send(target, "POST",
                        Map.of(), "{}");
        assertEquals(302, response.status());
        assertEquals(0, privateHits.get());
    }

    @Test
    void rawUrlSendIsRefused() {
        assertThrows(IOException.class,
                () -> new JdkWebhookTransport().send("POST",
                        "http://127.0.0.1:" + port + "/hook",
                        Map.of(), "{}"));
        assertEquals(0, hits.get());
    }
}
