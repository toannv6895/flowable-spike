package com.example.spike.secrets.infrastructure;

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
 * Secret-store DNS pinning probe: resolver rebinds to metadata
 * on any second lookup; send connects to the checked address
 * and resolves exactly once.
 */
class SecretPinnedTransportTest {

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
        server.createContext("/v1/secret", exchange -> {
            hits.incrementAndGet();
            byte[] body = "{\"data\":{}}"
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

    @Test
    void rebindingSecondAnswerNeverUsed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        SecretHttpTransport.Jdk transport =
                new SecretHttpTransport.Jdk(
                        List.of("vault.example.test"), false, 1024,
                        host -> {
                            if (resolves.incrementAndGet() > 1) {
                                return List.of(
                                        ip("169.254.169.254"));
                            }
                            return List.of(ip("127.0.0.1"));
                        }, null);
        SecretHttpTransport.Response response = transport.send(
                "GET",
                "http://vault.example.test:" + port + "/v1/secret",
                Map.of("X-Vault-Token", "test"), null);
        assertEquals(200, response.status());
        assertEquals(1, resolves.get());
        assertEquals(1, hits.get());
    }
}
