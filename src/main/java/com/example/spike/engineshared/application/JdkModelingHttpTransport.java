package com.example.spike.engineshared.application;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Real HTTP execution for modeled HTTP tasks over {@code java.net.http},
 * hardened against SSRF because the URL comes from a model:
 * <ul>
 *   <li>only {@code http}/{@code https}, no user-info, no redirects
 *       (a redirect could bounce to an internal address);</li>
 *   <li>{@code spike.modeling.http.allowed-hosts} (comma separated,
 *       {@code *.example.com} suffix entries allowed): when set, the
 *       host must match it — listing a host also permits it to be
 *       private/loopback (local stub in dev). When unset, hosts that
 *       resolve to loopback/private/link-local/multicast addresses are
 *       refused;</li>
 *   <li>connect/request timeouts
 *       ({@code spike.modeling.http.timeout-seconds}, default 10) and a
 *       response size cap
 *       ({@code spike.modeling.http.max-response-bytes}, default
 *       1 MiB) enforced while streaming, not after buffering;</li>
 *   <li>hop-by-hop / framing headers from the model are dropped.</li>
 * </ul>
 * Known partial: the resolved-address check and the connect are not
 * pinned to the same DNS answer, so a hostile DNS rebinding between
 * the two could still reach a private address when no allowlist is
 * configured; set the allowlist for untrusted models.
 */
@Component
public class JdkModelingHttpTransport implements ModelingHttpTransport {

    private static final Set<String> METHODS =
            Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD");
    private static final Set<String> BLOCKED_HEADERS = Set.of(
            "host", "content-length", "connection", "transfer-encoding",
            "te", "trailer", "upgrade", "keep-alive", "proxy-authorization");

    private final List<String> allowedHosts;
    private final Duration timeout;
    private final int maxResponseBytes;
    private final HttpClient httpClient;

    public JdkModelingHttpTransport(
            @Value("${spike.modeling.http.allowed-hosts:}")
            String allowedHosts,
            @Value("${spike.modeling.http.timeout-seconds:10}")
            long timeoutSeconds,
            @Value("${spike.modeling.http.max-response-bytes:1048576}")
            int maxResponseBytes) {
        this.allowedHosts = allowedHosts == null || allowedHosts.isBlank()
                ? List.of()
                : Arrays.stream(allowedHosts.split(","))
                        .map(host -> host.trim().toLowerCase(Locale.ROOT))
                        .filter(host -> !host.isEmpty())
                        .toList();
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.maxResponseBytes = Math.max(1024, maxResponseBytes);
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(this.timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public Response send(String method, String url,
                         Map<String, String> headers, String body)
            throws IOException, InterruptedException {
        String verb = method == null ? "GET"
                : method.trim().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(verb)) {
            throw new IOException("HTTP method '" + method
                    + "' is not allowed for modeling HTTP tasks");
        }
        URI uri = guard(url);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Accept", "application/json, text/plain, */*");
        if (headers != null) {
            headers.forEach((name, value) -> {
                if (name != null && value != null && !BLOCKED_HEADERS
                        .contains(name.trim().toLowerCase(Locale.ROOT))) {
                    builder.header(name.trim(), value);
                }
            });
        }
        builder.method(verb, body == null || body.isEmpty()
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body,
                        StandardCharsets.UTF_8));
        HttpResponse<InputStream> response = httpClient.send(builder.build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(maxResponseBytes + 1);
            if (bytes.length > maxResponseBytes) {
                throw new IOException("HTTP response from " + uri.getHost()
                        + " exceeds the " + maxResponseBytes
                        + "-byte modeling cap");
            }
            return new Response(response.statusCode(),
                    new String(bytes, StandardCharsets.UTF_8),
                    response.headers().map().entrySet().stream()
                            .collect(java.util.stream.Collectors.toMap(
                                    Map.Entry::getKey,
                                    entry -> String.join(",",
                                            entry.getValue()))));
        }
    }

    /** SSRF guard; package-visible for tests. Returns the parsed URI. */
    public URI guard(String url) throws IOException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid HTTP task URL '" + url + "'");
        }
        String scheme = uri.getScheme() == null ? ""
                : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IOException("HTTP task URL scheme '" + scheme
                    + "' is not allowed (http/https only)");
        }
        if (uri.getUserInfo() != null) {
            throw new IOException(
                    "HTTP task URL must not contain user-info credentials");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IOException(
                    "HTTP task URL '" + url + "' has no host");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (!allowedHosts.isEmpty()) {
            boolean allowed = allowedHosts.stream().anyMatch(pattern ->
                    pattern.startsWith("*.")
                            ? lowerHost.endsWith(pattern.substring(1))
                                    && lowerHost.length()
                                            > pattern.length() - 1
                            : lowerHost.equals(pattern));
            if (!allowed) {
                throw new IOException("Host '" + host + "' is not in the "
                        + "modeling HTTP allowlist "
                        + "(spike.modeling.http.allowed-hosts)");
            }
            return uri;
        }
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (address.isLoopbackAddress() || address.isSiteLocalAddress()
                    || address.isLinkLocalAddress()
                    || address.isMulticastAddress()
                    || address.isAnyLocalAddress()) {
                throw new IOException("Host '" + host + "' resolves to a "
                        + "non-public address (" + address.getHostAddress()
                        + "); refused by the modeling SSRF guard. "
                        + "Allowlist it via "
                        + "spike.modeling.http.allowed-hosts if intended");
            }
        }
        return uri;
    }
}
