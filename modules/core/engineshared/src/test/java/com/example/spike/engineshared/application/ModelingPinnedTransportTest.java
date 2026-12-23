package com.example.spike.engineshared.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.kernel.net.AddressScope;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Modeling HTTP DNS pinning probe: resolver rebinds to metadata
 * on any second lookup; send connects to the checked address,
 * resolves exactly once, redirect to private not followed.
 */
class ModelingPinnedTransportTest {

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
    void startStub() throws Exception {
        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/echo", exchange -> {
            hits.incrementAndGet();
            byte[] body = "model-ok".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("X-Stub", "1");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/redir", exchange -> {
            exchange.getResponseHeaders().set("Location",
                    "http://169.254.169.254/latest/meta-data/");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    private JdkModelingHttpTransport transport(
            AtomicInteger resolves) {
        return new JdkModelingHttpTransport(
                "model.example.test", "", 5, 1024, host -> {
                    if (resolves.incrementAndGet() > 1) {
                        return List.of(ip("169.254.169.254"));
                    }
                    return List.of(ip("127.0.0.1"));
                });
    }

    @Test
    void rebindingSecondAnswerNeverUsed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        ModelingHttpTransport.Response response = transport(resolves)
                .send("GET",
                        "http://model.example.test:" + port + "/echo",
                        Map.of(), null);
        assertEquals(200, response.status());
        assertEquals("model-ok", response.body());
        assertEquals("1", response.headers().get("x-stub"));
        assertEquals(1, resolves.get());
        assertEquals(1, hits.get());
        assertEquals(0, privateHits.get());
    }

    @Test
    void redirectToPrivateIsNotFollowed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        ModelingHttpTransport.Response response = transport(resolves)
                .send("GET",
                        "http://model.example.test:" + port + "/redir",
                        Map.of(), null);
        assertEquals(302, response.status());
        assertEquals(1, resolves.get());
    }
}
