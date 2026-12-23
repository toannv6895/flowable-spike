package com.example.spike.eventregistry.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.SSLContext;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactory;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.util.Timeout;

/**
 * Pinned-address HTTP sender (P0 residual cụm G): connects only to
 * the addresses the egress guard already resolved and classified,
 * never resolves the hostname again, and keeps the original
 * hostname for TLS SNI, hostname verification and the Host header
 * (the request URI carries the canonical hostname authority; the
 * Apache HttpClient {@link DnsResolver} seam returns exactly the
 * pinned set). Connect fallback stays inside the pinned set.
 *
 * <p>Explicit egress policy, fail-closed: no proxy (JVM
 * {@code http.proxyHost}/{@code https.proxyHost}/
 * {@code nonProxyHosts} are ignored, so a proxy can never resolve
 * the target instead of the guard), redirects never followed (a
 * 3xx is returned to the caller; following one would need a fresh
 * guard check + re-pin), no automatic retries, no content
 * compression, no cookie/auth-challenge handling, HTTP/1.1, and a
 * fresh single-connection client per send so no pooled connection
 * can be reused across targets, tenants or policies.
 *
 * <p>This class is duplicated per module on purpose: the module
 * ratchet forbids the edges a shared home would need (core
 * {@code engineshared}, {@code secrets} and {@code audit} must not
 * depend on {@code web}; the kernel admits no I/O). Keep the
 * copies behaviour-identical; see ADR-0001.
 */
final class PinnedHttpSender {

    record Result(int status, String body, Map<String, String> headers) {
    }

    /** Hop-by-hop / framing headers a caller must never set. */
    private static final Set<String> RESTRICTED_HEADERS = Set.of(
            "host", "content-length", "connection", "transfer-encoding",
            "te", "trailer", "upgrade", "keep-alive",
            "proxy-authorization", "proxy-connection", "expect");

    /** Explicit no-proxy: JVM proxy properties are never read. */
    private static final ProxySelector NO_PROXY_SELECTOR =
            new ProxySelector() {
                @Override
                public List<Proxy> select(URI uri) {
                    return List.of(Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(URI uri,
                        SocketAddress address, IOException failure) {
                    // No proxy to fail over from.
                }
            };

    private static final Duration TARGET_TTL = Duration.ofSeconds(30);
    private static final int MAX_PINNED_ADDRESSES = 32;

    private PinnedHttpSender() {
    }

    static Result send(URI uri, String host,
                       List<InetAddress> pinnedAddresses,
                       Instant checkedAt, String method,
                       Map<String, String> headers, String body,
                       Map<String, String> defaultHeaders,
                       Duration connectTimeout, Duration requestTimeout,
                       int maxResponseBytes, SSLContext sslContext)
            throws IOException {
        if (pinnedAddresses == null || pinnedAddresses.isEmpty()) {
            throw new IOException("No pinned address for host " + host
                    + "; refusing to resolve at connect time");
        }
        if (checkedAt != null
                && checkedAt.plus(TARGET_TTL).isBefore(Instant.now())) {
            throw new IOException("Pinned egress target for host "
                    + host + " expired; re-run the egress guard");
        }
        List<InetAddress> pinned = pinnedAddresses.size()
                > MAX_PINNED_ADDRESSES
                ? pinnedAddresses.subList(0, MAX_PINNED_ADDRESSES)
                : pinnedAddresses;
        String verb = method == null ? "GET"
                : method.trim().toUpperCase(Locale.ROOT);
        HttpUriRequestBase request = new HttpUriRequestBase(verb, uri);
        Map<String, String> merged = new LinkedHashMap<>();
        if (defaultHeaders != null) {
            defaultHeaders.forEach((name, value) -> merged.put(
                    name.toLowerCase(Locale.ROOT), value));
        }
        if (headers != null) {
            headers.forEach((name, value) -> {
                if (name != null && value != null) {
                    merged.put(name.trim().toLowerCase(Locale.ROOT),
                            value);
                }
            });
        }
        // Keep the caller's original header-name casing where given.
        Map<String, String> originalNames = new LinkedHashMap<>();
        if (headers != null) {
            headers.keySet().forEach(name -> {
                if (name != null) {
                    originalNames.put(
                            name.trim().toLowerCase(Locale.ROOT),
                            name.trim());
                }
            });
        }
        for (Map.Entry<String, String> header : merged.entrySet()) {
            String lower = header.getKey();
            String name = originalNames.getOrDefault(lower, lower);
            validateHeader(name, header.getValue());
            if (RESTRICTED_HEADERS.contains(lower)) {
                throw new IOException("Header '" + name
                        + "' must not be set by the caller");
            }
            request.addHeader(name, header.getValue());
        }
        if (body != null) {
            request.setEntity(new ByteArrayEntity(
                    body.getBytes(StandardCharsets.UTF_8), null));
        } else if (verb.equals("POST") || verb.equals("PUT")
                || verb.equals("PATCH")) {
            request.setEntity(new ByteArrayEntity(new byte[0], null));
        }
        // Per-address connect budget: fallback across the pinned
        // set stays inside the caller's connect timeout overall.
        long perAddressMs = Math.max(250L,
                connectTimeout.toMillis() / pinned.size());
        request.setConfig(RequestConfig.custom()
                .setConnectTimeout(Timeout.ofMilliseconds(perAddressMs))
                .setResponseTimeout(Timeout.of(requestTimeout))
                .setConnectionRequestTimeout(
                        Timeout.of(connectTimeout))
                .setRedirectsEnabled(false)
                .setContentCompressionEnabled(false)
                .setAuthenticationEnabled(false)
                .build());
        DnsResolver pinnedResolver = new DnsResolver() {
            @Override
            public InetAddress[] resolve(String hostname)
                    throws UnknownHostException {
                if (!host.equalsIgnoreCase(hostname)) {
                    throw new UnknownHostException(
                            "Pinned transport refuses to resolve "
                                    + hostname + " (target host is "
                                    + host + ")");
                }
                if (checkedAt != null && checkedAt.plus(TARGET_TTL)
                        .isBefore(Instant.now())) {
                    throw new UnknownHostException(
                            "Pinned egress target for host " + host
                                    + " expired; re-run the guard");
                }
                return pinned.toArray(new InetAddress[0]);
            }

            @Override
            public String resolveCanonicalHostname(String hostname) {
                return host;
            }
        };
        PoolingHttpClientConnectionManager manager =
                PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(pinnedResolver)
                        .setMaxConnTotal(1)
                        .setMaxConnPerRoute(1)
                        .setSSLSocketFactory(sslContext == null
                                ? SSLConnectionSocketFactory
                                        .getSocketFactory()
                                : new SSLConnectionSocketFactory(
                                        sslContext,
                                        new DefaultHostnameVerifier()))
                        .build();
        Instant deadline = Instant.now().plus(requestTimeout);
        try (CloseableHttpClient client = HttpClients.custom()
                .setConnectionManager(manager)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableContentCompression()
                .disableCookieManagement()
                .disableAuthCaching()
                .setProxySelector(NO_PROXY_SELECTOR)
                .setUserAgent("Java-http-client/"
                        + Runtime.version().feature())
                .build()) {
            return client.execute(request, response -> {
                Map<String, String> responseHeaders =
                        new LinkedHashMap<>();
                for (Header header : response.getHeaders()) {
                    responseHeaders.merge(
                            header.getName().toLowerCase(Locale.ROOT),
                            header.getValue(),
                            (a, b) -> a + "," + b);
                }
                HttpEntity entity = response.getEntity();
                String responseBody = "";
                if (entity != null) {
                    try (InputStream in = entity.getContent()) {
                        responseBody = new String(
                                readCapped(in, maxResponseBytes,
                                        deadline),
                                StandardCharsets.UTF_8);
                    }
                }
                return new Result(response.getCode(), responseBody,
                        responseHeaders);
            });
        }
    }

    private static byte[] readCapped(InputStream in, int maxBytes,
                                     Instant deadline)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) >= 0) {
            if (out.size() + read > maxBytes) {
                throw new IOException("HTTP response exceeds the "
                        + maxBytes + "-byte egress cap");
            }
            out.write(buffer, 0, read);
            if (Instant.now().isAfter(deadline)) {
                throw new IOException(
                        "HTTP response read exceeded the request "
                                + "timeout");
            }
        }
        return out.toByteArray();
    }

    private static void validateHeader(String name, String value)
            throws IOException {
        if (name == null || name.isBlank() || !name.chars().allMatch(
                c -> c > 32 && c < 127 && "()<>@,;:\\\"/[]?={}"
                        .indexOf(c) < 0)) {
            throw new IOException("Invalid HTTP header name");
        }
        if (value == null || value.indexOf('\r') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\0') >= 0) {
            throw new IOException(
                    "Invalid value for HTTP header '" + name + "'");
        }
    }
}
