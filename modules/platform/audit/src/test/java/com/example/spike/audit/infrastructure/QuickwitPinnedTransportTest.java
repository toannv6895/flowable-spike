package com.example.spike.audit.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.kernel.net.AddressScope;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Quickwit DNS pinning probe: every send re-resolves and pins;
 * a later answer pointing at metadata is refused before any
 * socket opens (stub hit count unchanged).
 */
class QuickwitPinnedTransportTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger hits = new AtomicInteger();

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
        server.createContext("/health", exchange -> {
            hits.incrementAndGet();
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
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
    void recheckAndPinEverySend() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        QuickwitProperties properties = new QuickwitProperties();
        properties.setEnabled(false);
        properties.setBaseUrl(
                "http://quickwit.example.test:" + port);
        JdkQuickwitTransport transport = new JdkQuickwitTransport(
                properties, host -> {
                    // First send: checked private stub address.
                    // Second send: DNS now points at metadata.
                    return resolves.incrementAndGet() == 1
                            ? List.of(ip("127.0.0.1"))
                            : List.of(ip("169.254.169.254"));
                }, null);
        QuickwitTransport.Response response = transport.send(
                "GET", "/health", null, null, 2000);
        assertEquals(200, response.status());
        assertEquals(1, hits.get());
        assertThrows(Exception.class, () -> transport.send(
                "GET", "/health", null, null, 2000));
        assertEquals(1, hits.get());
        assertEquals(2, resolves.get());
    }
}
