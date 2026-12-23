package com.example.spike.audit.infrastructure;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.kernel.net.AddressScope.Scope;
import org.springframework.stereotype.Component;

/**
 * java.net.http transport; Quickwit is private-network only, no auth.
 *
 * <p>INTERNAL egress policy (P0 design §3.3) applied locally on
 * {@link AddressScope} because {@code audit} must not depend on
 * {@code web}: private/loopback base-url is expected, but the
 * base-url is validated at startup — http/https only, no
 * user-info, host required, and metadata/link-local addresses are
 * refused even here (a misconfigured base-url must not become a
 * metadata egress). When Quickwit is enabled the host is also
 * resolved at startup and a metadata/link-local answer fails
 * startup; an unresolvable host does not, because the internal
 * service may start after the app (the relay retries). Redirects
 * are never followed.
 *
 * <p>Requires the {@code audit -> kernel} dependency edge declared
 * directly (integrator; transitive via engineshared is not relied
 * on).
 */
@Component
public class JdkQuickwitTransport implements QuickwitTransport {

    private final QuickwitProperties properties;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1).build();

    public JdkQuickwitTransport(QuickwitProperties properties) {
        this.properties = properties;
        validateBaseUrl(properties.normalizedBaseUrl(),
                properties.isEnabled());
    }

    @Override
    public Response send(String method, String path, String body,
                         String contentType, int timeoutMs) throws Exception {
        // Re-validate syntax/literal on every send: properties are
        // mutable, and the check is cheap (no DNS for literals).
        validateBaseUrl(properties.normalizedBaseUrl(), false);
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create(properties.normalizedBaseUrl() + path))
                .timeout(Duration.ofMillis(Math.max(1, timeoutMs)));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        switch (method) {
            case "POST" -> request.POST(HttpRequest.BodyPublishers
                    .ofString(body == null ? "" : body));
            case "PUT" -> request.PUT(HttpRequest.BodyPublishers
                    .ofString(body == null ? "" : body));
            default -> request.GET();
        }
        HttpResponse<String> response = client.send(request.build(),
                HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), response.body());
    }

    /**
     * Startup validation of the Quickwit base-url. Throws
     * {@link IllegalStateException} on a syntax/metadata violation
     * so a misconfigured deployment fails fast instead of egressing.
     * Package-visible for tests.
     */
    static void validateBaseUrl(String baseUrl, boolean resolveHost) {
        String host = parseHost(baseUrl);
        if (AddressScope.isMetadataHostname(host)) {
            throw new IllegalStateException("Quickwit base-url host "
                    + host + " is a cloud metadata hostname; refusing");
        }
        if (AddressScope.isLoopbackHostname(host)) {
            return;
        }
        var literal = AddressScope.parseLiteral(host);
        if (literal.isPresent()) {
            requireUsableInternal(host,
                    AddressScope.classify(literal.get()));
            return;
        }
        if (AddressScope.isNumericLiteralCandidate(host)
                || host.indexOf(':') >= 0) {
            throw new IllegalStateException("Quickwit base-url host "
                    + host + " is a malformed IP literal");
        }
        if (!resolveHost) {
            return;
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                Scope scope = AddressScope.classify(address);
                if (scope.isAlwaysBlocked()) {
                    throw new IllegalStateException(
                            "Quickwit base-url host " + host
                                    + " resolves to a metadata/"
                                    + "link-local address; refusing");
                }
            }
        } catch (UnknownHostException e) {
            // Internal service may start after the app; syntax and
            // literal checks above still applied, relay retries.
        }
    }

    private static void requireUsableInternal(String host, Scope scope) {
        if (scope.isAlwaysBlocked()) {
            throw new IllegalStateException("Quickwit base-url host "
                    + host + " is a metadata/link-local address; "
                    + "refusing");
        }
        if (scope == Scope.MULTICAST || scope == Scope.UNSPECIFIED
                || scope == Scope.RESERVED) {
            throw new IllegalStateException("Quickwit base-url host "
                    + host + " is not a usable private/loopback "
                    + "address");
        }
    }

    /** Scheme/user-info/host syntax; returns the normalized host. */
    private static String parseHost(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException(
                    "Quickwit base-url is not configured");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "Quickwit base-url is not a valid absolute URL");
        }
        String scheme = uri.getScheme() == null ? ""
                : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalStateException("Quickwit base-url scheme "
                    + "is not allowed (http/https only)");
        }
        String authority = uri.getRawAuthority();
        if (authority == null || authority.isEmpty()) {
            throw new IllegalStateException(
                    "Quickwit base-url has no host");
        }
        if (authority.indexOf('@') >= 0) {
            throw new IllegalStateException("Quickwit base-url must "
                    + "not contain user-info credentials");
        }
        String hostPart;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) {
                throw new IllegalStateException(
                        "Quickwit base-url host is a malformed "
                                + "IPv6 literal");
            }
            hostPart = authority.substring(1, close);
            String rest = authority.substring(close + 1);
            if (!rest.isEmpty() && !rest.startsWith(":")) {
                throw new IllegalStateException(
                        "Quickwit base-url authority is malformed");
            }
            if (rest.startsWith(":")) {
                parsePort(rest.substring(1));
            }
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon >= 0) {
                hostPart = authority.substring(0, colon);
                parsePort(authority.substring(colon + 1));
                if (hostPart.indexOf(':') >= 0) {
                    throw new IllegalStateException(
                            "Quickwit base-url host is malformed");
                }
            } else {
                hostPart = authority;
            }
        }
        String host = hostPart.trim().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty() || host.endsWith(".")
                || (host.indexOf('%') >= 0 && host.indexOf(':') < 0)) {
            throw new IllegalStateException(
                    "Quickwit base-url host is malformed");
        }
        if (host.indexOf(':') < 0) {
            try {
                host = java.net.IDN.toASCII(host,
                        java.net.IDN.ALLOW_UNASSIGNED)
                        .toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException(
                        "Quickwit base-url host is not a valid "
                                + "DNS name");
            }
        }
        return host;
    }

    private static void parsePort(String text) {
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw new IllegalStateException(
                        "Quickwit base-url port is out of range");
            }
        } catch (NumberFormatException e) {
            throw new IllegalStateException(
                    "Quickwit base-url port is malformed");
        }
    }
}
