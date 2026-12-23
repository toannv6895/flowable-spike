package com.example.spike.audit.infrastructure;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLContext;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.kernel.net.AddressScope.Scope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Pinned-address HTTP transport; Quickwit is private-network
 * only, no auth.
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
 * startup; an unresolvable host does not, because the internal
 * service may start after the app (the relay retries). Redirects
 * are never followed.
 *
 * <p>DNS pinning (P0 residual cụm G): every send re-resolves,
 * re-classifies and pins the base-url host, then connects only
 * to that checked set (canonical hostname kept for TLS
 * SNI/hostname verification and Host, JVM proxy properties
 * ignored), closing the hostname-changes-after-startup TOCTOU.
 * An unresolvable host at send time fails that send; the relay
 * retries with a fresh check.
 *
 * <p>Requires the {@code audit -> kernel} dependency edge declared
 * directly (integrator; transitive via engineshared is not relied
 * on).
 */
@Component
public class JdkQuickwitTransport implements QuickwitTransport {

    /** DNS seam so tests can script rebinding answers. */
    @FunctionalInterface
    interface HostResolver {
        List<InetAddress> resolve(String host)
                throws UnknownHostException;
    }

    private final QuickwitProperties properties;
    private final HostResolver resolver;
    private final SSLContext sslContext;

    @Autowired
    public JdkQuickwitTransport(QuickwitProperties properties) {
        this(properties,
                host -> Arrays.asList(InetAddress.getAllByName(host)),
                null);
    }

    /** Test seam: scripted DNS + custom TLS trust store. */
    JdkQuickwitTransport(QuickwitProperties properties,
                         HostResolver resolver,
                         SSLContext sslContext) {
        this.properties = properties;
        this.resolver = resolver;
        this.sslContext = sslContext;
        validateBaseUrl(properties.normalizedBaseUrl(),
                properties.isEnabled(), resolver);
    }

    private record PinnedTarget(URI uri, String host,
                                List<InetAddress> addresses,
                                Instant checkedAt) {
    }

    @Override
    public Response send(String method, String path, String body,
                         String contentType, int timeoutMs)
            throws Exception {
        // Re-check + re-pin on every send: properties are mutable
        // and DNS may have changed since startup.
        PinnedTarget target = pin(properties.normalizedBaseUrl(),
                path);
        String verb = switch (method == null ? "GET" : method) {
            case "POST", "PUT" -> method;
            default -> "GET";
        };
        Map<String, String> headers = contentType == null
                ? Map.of() : Map.of("Content-Type", contentType);
        PinnedHttpSender.Result result = PinnedHttpSender.send(
                target.uri(), target.host(), target.addresses(),
                target.checkedAt(), verb, headers,
                "GET".equals(verb) ? null
                        : (body == null ? "" : body),
                Map.of(), Duration.ofSeconds(2),
                Duration.ofMillis(Math.max(1, timeoutMs)),
                Integer.MAX_VALUE, sslContext);
        return new Response(result.status(), result.body());
    }

    /** Resolve once, classify, pin; metadata/link-local refused. */
    private PinnedTarget pin(String baseUrl, String path)
            throws IOException {
        ParsedBase parsed = parseBaseUrl(baseUrl);
        String host = parsed.host();
        if (AddressScope.isMetadataHostname(host)) {
            throw new IOException("Quickwit base-url host " + host
                    + " is a cloud metadata hostname; refusing");
        }
        List<InetAddress> addresses = addressesOf(host, resolver);
        for (InetAddress address : addresses) {
            Scope scope = AddressScope.classify(address);
            if (scope.isAlwaysBlocked()
                    || scope == Scope.MULTICAST
                    || scope == Scope.UNSPECIFIED
                    || scope == Scope.RESERVED) {
                throw new IOException("Quickwit base-url host "
                        + host + " resolves to a " + scope
                        + " address; refusing");
            }
        }
        URI uri = URI.create(parsed.canonicalBase()
                + (path == null ? "" : path));
        return new PinnedTarget(uri, host, addresses, Instant.now());
    }

    private static List<InetAddress> addressesOf(
            String host, HostResolver resolver) throws IOException {
        if (AddressScope.isLoopbackHostname(host)) {
            try {
                return List.of(
                        InetAddress.getByAddress(host,
                                new byte[] { 127, 0, 0, 1 }),
                        InetAddress.getByAddress(host,
                                new byte[] { 0, 0, 0, 0, 0, 0, 0, 0,
                                        0, 0, 0, 0, 0, 0, 0, 1 }));
            } catch (UnknownHostException e) {
                throw new IOException("Quickwit loopback address "
                        + "is not usable", e);
            }
        }
        var literal = AddressScope.parseLiteral(host);
        if (literal.isPresent()) {
            try {
                return List.of(InetAddress.getByAddress(host,
                        literal.get()));
            } catch (UnknownHostException e) {
                throw new IOException("Quickwit base-url host "
                        + host + " is a malformed IP literal", e);
            }
        }
        if (AddressScope.isNumericLiteralCandidate(host)
                || host.indexOf(':') >= 0) {
            throw new IOException("Quickwit base-url host " + host
                    + " is a malformed IP literal");
        }
        List<InetAddress> addresses = resolver.resolve(host);
        if (addresses == null || addresses.isEmpty()
                || addresses.stream().anyMatch(a -> a == null)) {
            throw new UnknownHostException(host);
        }
        return List.copyOf(new java.util.LinkedHashSet<>(addresses));
    }

    /**
     * Startup validation of the Quickwit base-url. Throws
     * {@link IllegalStateException} on a syntax/metadata violation
     * so a misconfigured deployment fails fast instead of egressing.
     * Package-visible for tests.
     */
    static void validateBaseUrl(String baseUrl, boolean resolveHost) {
        validateBaseUrl(baseUrl, resolveHost,
                host -> Arrays.asList(InetAddress.getAllByName(host)));
    }

    static void validateBaseUrl(String baseUrl, boolean resolveHost,
                                HostResolver resolver) {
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
            for (InetAddress address : resolver.resolve(host)) {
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

    private record ParsedBase(String scheme, String host, int port,
                              String canonicalBase) {
    }

    /** Scheme/user-info/host syntax; returns the normalized host. */
    private static String parseHost(String baseUrl) {
        return parseBaseUrl(baseUrl).host();
    }

    private static ParsedBase parseBaseUrl(String baseUrl) {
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
        int port = -1;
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
                port = parsePort(rest.substring(1));
            }
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon >= 0) {
                hostPart = authority.substring(0, colon);
                port = parsePort(authority.substring(colon + 1));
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
        host = canonicalHost(host);
        int effectivePort = port > 0 ? port
                : scheme.equals("https") ? 443 : 80;
        String authorityOut = host.indexOf(':') >= 0
                ? "[" + host + "]" : host;
        if (port > 0) {
            authorityOut += ":" + port;
        }
        String basePath = uri.getRawPath() == null
                ? "" : uri.getRawPath();
        while (basePath.endsWith("/")) {
            basePath = basePath.substring(0, basePath.length() - 1);
        }
        return new ParsedBase(scheme, host, effectivePort,
                scheme + "://" + authorityOut + basePath);
    }

    private static String canonicalHost(String host) {
        return AddressScope.parseLiteral(host)
                .map(bytes -> {
                    if (bytes.length == 4) {
                        return (bytes[0] & 0xFF) + "."
                                + (bytes[1] & 0xFF) + "."
                                + (bytes[2] & 0xFF) + "."
                                + (bytes[3] & 0xFF);
                    }
                    StringBuilder out = new StringBuilder();
                    for (int i = 0; i < 16; i += 2) {
                        if (i > 0) {
                            out.append(':');
                        }
                        out.append(Integer.toHexString(
                                ((bytes[i] & 0xFF) << 8)
                                        | (bytes[i + 1] & 0xFF)));
                    }
                    return out.toString();
                })
                .orElse(host);
    }

    private static int parsePort(String text) {
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw new IllegalStateException(
                        "Quickwit base-url port is out of range");
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalStateException(
                    "Quickwit base-url port is malformed");
        }
    }
}
