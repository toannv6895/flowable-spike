package com.example.spike.web.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * DNS pinning probes (P0 residual cụm G, adversarial §5.3):
 * rebinding resolver that answers differently on a second lookup,
 * fallback inside the pinned set, IPv6, proxy system properties,
 * redirect to private, target single-use, and TLS SNI/hostname
 * verification against the original hostname while connecting to
 * the pinned IP. Stub servers count hits.
 */
class PinnedEgressTransportTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicInteger privateHits = new AtomicInteger();
    private final AtomicReference<String> hostHeader =
            new AtomicReference<>();

    @TempDir
    static Path tempDir;
    private static Path goodKeyStore;
    private static Path wrongKeyStore;

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByAddress(
                    AddressScope.parseLiteral(literal).orElseThrow());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeAll
    static void generateCertificates() throws Exception {
        goodKeyStore = keyStore("good", "pinned.example.test");
        wrongKeyStore = keyStore("wrong", "other.example.test");
    }

    private static Path keyStore(String name, String dnsName)
            throws Exception {
        Path store = tempDir.resolve(name + ".p12");
        String keytool = Path.of(System.getProperty("java.home"),
                "bin", "keytool").toString();
        Process process = new ProcessBuilder(keytool, "-genkeypair",
                "-alias", name, "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "30", "-dname", "CN=" + dnsName,
                "-ext", "SAN=dns:" + dnsName,
                "-keystore", store.toString(), "-storetype", "PKCS12",
                "-storepass", "pinned-test", "-keypass", "pinned-test")
                .redirectErrorStream(true).start();
        String out = new String(process.getInputStream()
                .readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IllegalStateException("keytool failed: " + out);
        }
        return store;
    }

    private static SSLContext sslContext(Path store) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(store.toFile())) {
            keyStore.load(in, "pinned-test".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, "pinned-test".toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keyStore);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(),
                trust.getTrustManagers(), null);
        return context;
    }

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/echo", exchange -> {
            hits.incrementAndGet();
            hostHeader.set(exchange.getRequestHeaders()
                    .getFirst("Host"));
            byte[] body = "pinned-ok".getBytes(StandardCharsets.UTF_8);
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

    /** Guard whose resolver rebinds on any second lookup. */
    private EgressGuard rebindingGuard(AtomicInteger resolves,
                                       List<InetAddress> first) {
        return new EgressGuard(host -> {
            if (resolves.incrementAndGet() > 1) {
                return List.of(ip("169.254.169.254"));
            }
            return first;
        }, List.of("pinned.example.test", "pinned6.example.test"),
                List.of(), true);
    }

    @Test
    void rebindingSecondAnswerNeverUsed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        EgressGuard guard = rebindingGuard(resolves,
                List.of(ip("127.0.0.1")));
        EgressTarget target = guard.checkUserDefined(
                "http://pinned.example.test:" + port + "/echo");
        HttpTransport.Response response = new JdkHttpTransport()
                .send(target, "GET", Map.of(), null);
        assertEquals(200, response.status());
        assertEquals("pinned-ok", response.body());
        assertEquals(1, resolves.get());
        assertEquals(1, hits.get());
        // Host authority is the original hostname, not the IP.
        assertEquals("pinned.example.test:" + port, hostHeader.get());
        // Target is single-use.
        assertThrows(IOException.class, () -> new JdkHttpTransport()
                .send(target, "GET", Map.of(), null));
        assertEquals(1, hits.get());
    }

    @Test
    void fallbackStaysInsidePinnedSet() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        EgressGuard guard = rebindingGuard(resolves,
                List.of(ip("127.0.0.2"), ip("127.0.0.1")));
        EgressTarget target = guard.checkUserDefined(
                "http://pinned.example.test:" + port + "/echo");
        HttpTransport.Response response = new JdkHttpTransport()
                .send(target, "GET", Map.of(), null);
        assertEquals(200, response.status());
        assertEquals(1, resolves.get());
        assertEquals(1, hits.get());
    }

    @Test
    void ipv6PinnedConnect() throws Exception {
        HttpServer v6 = HttpServer.create(
                new InetSocketAddress("::1", 0), 0);
        v6.createContext("/echo", exchange -> {
            hits.incrementAndGet();
            byte[] body = "v6-ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        v6.start();
        try {
            AtomicInteger resolves = new AtomicInteger();
            EgressGuard guard = rebindingGuard(resolves,
                    List.of(ip("::1")));
            EgressTarget target = guard.checkUserDefined(
                    "http://pinned6.example.test:"
                            + v6.getAddress().getPort() + "/echo");
            HttpTransport.Response response = new JdkHttpTransport()
                    .send(target, "GET", Map.of(), null);
            assertEquals(200, response.status());
            assertEquals("v6-ok", response.body());
            assertEquals(1, resolves.get());
        } finally {
            v6.stop(0);
        }
    }

    @Test
    void proxySystemPropertiesAreIgnored() throws Exception {
        String oldHttp = System.getProperty("http.proxyHost");
        String oldHttpPort = System.getProperty("http.proxyPort");
        String oldNonProxy = System.getProperty("http.nonProxyHosts");
        System.setProperty("http.proxyHost", "127.0.0.1");
        System.setProperty("http.proxyPort", "1");
        System.setProperty("http.nonProxyHosts", "");
        try {
            AtomicInteger resolves = new AtomicInteger();
            EgressGuard guard = rebindingGuard(resolves,
                    List.of(ip("127.0.0.1")));
            EgressTarget target = guard.checkUserDefined(
                    "http://pinned.example.test:" + port + "/echo");
            HttpTransport.Response response = new JdkHttpTransport()
                    .send(target, "GET", Map.of(), null);
            assertEquals(200, response.status());
            assertEquals(1, hits.get());
        } finally {
            restore("http.proxyHost", oldHttp);
            restore("http.proxyPort", oldHttpPort);
            restore("http.nonProxyHosts", oldNonProxy);
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void redirectToPrivateIsNotFollowed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        EgressGuard guard = rebindingGuard(resolves,
                List.of(ip("127.0.0.1")));
        EgressTarget target = guard.checkUserDefined(
                "http://pinned.example.test:" + port + "/redir");
        HttpTransport.Response response = new JdkHttpTransport()
                .send(target, "GET", Map.of(), null);
        assertEquals(302, response.status());
        assertEquals(0, privateHits.get());
    }

    @Test
    void rawUrlSendIsRefused() {
        assertThrows(IOException.class, () -> new JdkHttpTransport()
                .send("GET", "http://127.0.0.1:" + port + "/echo",
                        Map.of(), null));
        assertEquals(0, hits.get());
    }

    @Test
    void tlsVerifiesHostnameWhileConnectingPinnedIp()
            throws Exception {
        HttpsServer tls = HttpsServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        tls.setHttpsConfigurator(new HttpsConfigurator(
                sslContext(goodKeyStore)));
        tls.createContext("/echo", exchange -> {
            hits.incrementAndGet();
            hostHeader.set(exchange.getRequestHeaders()
                    .getFirst("Host"));
            byte[] body = "tls-ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        tls.start();
        try {
            int tlsPort = tls.getAddress().getPort();
            AtomicInteger resolves = new AtomicInteger();
            EgressGuard guard = rebindingGuard(resolves,
                    List.of(ip("127.0.0.1")));
            // Cert SAN is dns:pinned.example.test only (no IP SAN):
            // passing proves verification is against the hostname
            // while the socket connects to the pinned 127.0.0.1.
            EgressTarget target = guard.checkUserDefined(
                    "https://pinned.example.test:" + tlsPort + "/echo");
            JdkHttpTransport transport = new JdkHttpTransport(
                    JdkHttpTransport.DEFAULT_MAX_RESPONSE_BYTES,
                    sslContext(goodKeyStore));
            HttpTransport.Response response = transport.send(
                    target, "GET", Map.of(), null);
            assertEquals(200, response.status());
            assertEquals("tls-ok", response.body());
            assertEquals("pinned.example.test:" + tlsPort,
                    hostHeader.get());
            assertEquals(1, resolves.get());
        } finally {
            tls.stop(0);
        }
    }

    @Test
    void tlsCertForWrongHostnameIsRefused() throws Exception {
        HttpsServer tls = HttpsServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        tls.setHttpsConfigurator(new HttpsConfigurator(
                sslContext(wrongKeyStore)));
        tls.createContext("/echo", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        tls.start();
        try {
            AtomicInteger resolves = new AtomicInteger();
            EgressGuard guard = rebindingGuard(resolves,
                    List.of(ip("127.0.0.1")));
            EgressTarget target = guard.checkUserDefined(
                    "https://pinned.example.test:"
                            + tls.getAddress().getPort() + "/echo");
            JdkHttpTransport transport = new JdkHttpTransport(
                    JdkHttpTransport.DEFAULT_MAX_RESPONSE_BYTES,
                    sslContext(wrongKeyStore));
            IOException e = assertThrows(IOException.class,
                    () -> transport.send(target, "GET", Map.of(),
                            null));
            assertTrue(e.getMessage() != null
                    && !e.getMessage().isBlank());
            assertEquals(0, hits.get());
        } finally {
            tls.stop(0);
        }
    }
}
