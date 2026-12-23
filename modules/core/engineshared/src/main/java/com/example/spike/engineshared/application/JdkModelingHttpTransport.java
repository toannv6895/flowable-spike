package com.example.spike.engineshared.application;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.SSLContext;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.kernel.net.AddressScope.Scope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Real HTTP execution for modeled HTTP tasks (pinned connect),
 * hardened against SSRF because the URL comes from a model
 * (USER_DEFINED trust class, P0 design §3.3). This module is core
 * and must not depend on {@code web}, so the guard is local on the
 * shared {@link AddressScope} CIDR table — same scope decisions as
 * the web egress guard, same test vectors:
 * <ul>
 *   <li>only {@code http}/{@code https}, no user-info, no redirects
 *       (a redirect could bounce to an internal address); host is
 *       parsed from the raw authority so numeric spellings
 *       ({@code 0x7f.0.0.1}, {@code 127.1}, {@code 2130706433}),
 *       trailing-dot and mapped-IPv6 forms cannot slip past;</li>
 *   <li>{@code spike.modeling.http.allowed-hosts} union
 *       {@code spike.egress.user-defined.allowed-hosts} (comma
 *       separated, exact host or host:port, {@code *.example.com}
 *       suffix entries allowed): when set, the host must match it —
 *       listing a host also permits it to be private/loopback
 *       (local stub in dev), but never metadata/link-local. When
 *       unset, any host resolving to a non-public address
 *       (private, loopback, CGNAT, ULA, link-local, multicast,
 *       reserved, metadata) is refused; a mixed public+private DNS
 *       answer is refused, and an unresolvable host is refused
 *       instead of being handed to the transport;</li>
 *   <li>connect/request timeouts
 *       ({@code spike.modeling.http.timeout-seconds}, default 10) and a
 *       response size cap
 *       ({@code spike.modeling.http.max-response-bytes}, default
 *       1 MiB) enforced while streaming, not after buffering;</li>
 *   <li>hop-by-hop / framing headers from the model are dropped.</li>
 * </ul>
 * DNS pinning (P0 residual cụm G, closes DL-P0-08 here): the
 * guard resolves exactly once and the connect uses only that
 * checked address set, keeping the canonical hostname for TLS
 * SNI/hostname verification and Host; redirects are never
 * followed and JVM proxy system properties are ignored.
 */
@Component
public class JdkModelingHttpTransport implements ModelingHttpTransport {

    private static final Set<String> METHODS =
            Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD");
    private static final Set<String> BLOCKED_HEADERS = Set.of(
            "host", "content-length", "connection", "transfer-encoding",
            "te", "trailer", "upgrade", "keep-alive", "proxy-authorization");

    /** DNS seam so tests can script answers (mixed public+private). */
    @FunctionalInterface
    public interface HostResolver {
        List<InetAddress> resolve(String host)
                throws UnknownHostException;
    }

    private final List<String> allowedHosts;
    private final Duration timeout;
    private final int maxResponseBytes;
    private final HostResolver resolver;
    private final SSLContext sslContext;

    @Autowired
    public JdkModelingHttpTransport(
            @Value("${spike.modeling.http.allowed-hosts:}")
            String allowedHosts,
            @Value("${spike.egress.user-defined.allowed-hosts:}")
            String egressAllowedHosts,
            @Value("${spike.modeling.http.timeout-seconds:10}")
            long timeoutSeconds,
            @Value("${spike.modeling.http.max-response-bytes:1048576}")
            int maxResponseBytes) {
        this(allowedHosts, egressAllowedHosts, timeoutSeconds,
                maxResponseBytes,
                host -> Arrays.asList(InetAddress.getAllByName(host)));
    }

    public JdkModelingHttpTransport(String allowedHosts,
                                    long timeoutSeconds,
                                    int maxResponseBytes) {
        this(allowedHosts, "", timeoutSeconds, maxResponseBytes,
                host -> Arrays.asList(InetAddress.getAllByName(host)));
    }

    public JdkModelingHttpTransport(String allowedHosts,
                                    String egressAllowedHosts,
                                    long timeoutSeconds,
                                    int maxResponseBytes,
                                    HostResolver resolver) {
        this(allowedHosts, egressAllowedHosts, timeoutSeconds,
                maxResponseBytes, resolver, null);
    }

    /** Test seam: scripted DNS + custom TLS trust store. */
    JdkModelingHttpTransport(String allowedHosts,
                             String egressAllowedHosts,
                             long timeoutSeconds,
                             int maxResponseBytes,
                             HostResolver resolver,
                             SSLContext sslContext) {
        List<String> entries = new ArrayList<>();
        entries.addAll(parseAllowlist(allowedHosts));
        entries.addAll(parseAllowlist(egressAllowedHosts));
        this.allowedHosts = List.copyOf(entries);
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.maxResponseBytes = Math.max(1024, maxResponseBytes);
        this.resolver = resolver;
        this.sslContext = sslContext;
    }

    /** Guard-checked, pinned connect target (single send). */
    record PinnedTarget(URI uri, String host, int port,
                        List<InetAddress> addresses,
                        Instant checkedAt) {
    }

    private static List<String> parseAllowlist(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
                .map(host -> host.trim().toLowerCase(Locale.ROOT))
                .filter(host -> !host.isEmpty())
                .toList();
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
        PinnedTarget target = guardPinned(url);
        Map<String, String> filtered = new java.util.LinkedHashMap<>();
        if (headers != null) {
            headers.forEach((name, value) -> {
                if (name != null && value != null && !BLOCKED_HEADERS
                        .contains(name.trim().toLowerCase(Locale.ROOT))) {
                    filtered.put(name.trim(), value);
                }
            });
        }
        PinnedHttpSender.Result result = PinnedHttpSender.send(
                target.uri(), target.host(), target.addresses(),
                target.checkedAt(), verb, filtered, body,
                Map.of("Accept", "application/json, text/plain, */*"),
                timeout, timeout, maxResponseBytes, sslContext);
        return new Response(result.status(), result.body(),
                result.headers());
    }

    /**
     * SSRF guard validation only; returns the canonical URI.
     * Sends must use the pinned target from {@link #guardPinned}
     * so the checked DNS answer is the connected one.
     */
    public URI guard(String url) throws IOException {
        return guardPinned(url).uri();
    }

    /** Guard + pin: resolve once, classify every address. */
    PinnedTarget guardPinned(String url) throws IOException {
        Parsed parsed = parse(url);
        String host = parsed.host();
        if (AddressScope.isMetadataHostname(host)) {
            throw new IOException("Host '" + host + "' is a cloud "
                    + "metadata hostname; refused by the modeling "
                    + "SSRF guard");
        }
        boolean allowlisted = isAllowlisted(host, parsed.port());
        if (!allowedHosts.isEmpty() && !allowlisted) {
            throw new IOException("Host '" + host + "' is not in the "
                    + "modeling HTTP allowlist "
                    + "(spike.modeling.http.allowed-hosts)");
        }
        List<InetAddress> addresses = addressesOf(host);
        for (InetAddress address : addresses) {
            Scope scope = AddressScope.classify(address);
            if (scope.isAlwaysBlocked()) {
                throw new IOException("Host '" + host + "' resolves "
                        + "to a non-public metadata/link-local "
                        + "address; refused by the modeling SSRF "
                        + "guard even when allowlisted");
            }
            if (!scope.isPublic() && !allowlisted) {
                throw new IOException("Host '" + host + "' resolves "
                        + "to a non-public address; refused by the "
                        + "modeling SSRF guard. Allowlist it via "
                        + "spike.modeling.http.allowed-hosts if "
                        + "intended");
            }
        }
        return new PinnedTarget(parsed.uri(), host, parsed.port(),
                addresses, Instant.now());
    }

    private List<InetAddress> addressesOf(String host)
            throws IOException {
        if (AddressScope.isLoopbackHostname(host)) {
            try {
                return List.of(
                        InetAddress.getByAddress(host,
                                new byte[] { 127, 0, 0, 1 }),
                        InetAddress.getByAddress(host,
                                new byte[] { 0, 0, 0, 0, 0, 0, 0, 0,
                                        0, 0, 0, 0, 0, 0, 0, 1 }));
            } catch (UnknownHostException e) {
                throw new IOException("Host '" + host
                        + "' loopback address is not usable");
            }
        }
        var literal = AddressScope.parseLiteral(host);
        if (literal.isPresent()) {
            try {
                return List.of(InetAddress.getByAddress(host,
                        literal.get()));
            } catch (UnknownHostException e) {
                throw new IOException("Host '" + host
                        + "' is a malformed IP literal");
            }
        }
        if (AddressScope.isNumericLiteralCandidate(host)
                || host.indexOf(':') >= 0) {
            throw new IOException("Host '" + host + "' is a malformed "
                    + "IP literal; refused by the modeling SSRF guard");
        }
        List<InetAddress> addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException | RuntimeException e) {
            throw new IOException("Host '" + host + "' does not "
                    + "resolve to a non-public-verified address; "
                    + "refused by the modeling SSRF guard");
        }
        if (addresses == null || addresses.isEmpty()
                || addresses.stream().anyMatch(a -> a == null)) {
            throw new IOException("Host '" + host + "' resolves to "
                    + "no addresses; refused by the modeling SSRF "
                    + "guard");
        }
        return List.copyOf(new java.util.LinkedHashSet<>(addresses));
    }

    private boolean isAllowlisted(String host, int effectivePort) {
        for (String rawEntry : allowedHosts) {
            String entry = rawEntry;
            int entryPort = -1;
            String entryHost = entry;
            if (entry.startsWith("[")) {
                int close = entry.indexOf(']');
                if (close < 0) {
                    continue;
                }
                entryHost = entry.substring(1, close);
                String rest = entry.substring(close + 1);
                if (rest.startsWith(":")) {
                    entryPort = parsePortOrMinus(rest.substring(1));
                    if (entryPort < 0) {
                        continue;
                    }
                } else if (!rest.isEmpty()) {
                    continue;
                }
            } else if (entry.indexOf(':') > 0
                    && entry.indexOf(':') == entry.lastIndexOf(':')) {
                int colon = entry.lastIndexOf(':');
                int parsedPort = parsePortOrMinus(
                        entry.substring(colon + 1));
                if (parsedPort > 0) {
                    entryHost = entry.substring(0, colon);
                    entryPort = parsedPort;
                }
            }
            if (entryPort > 0 && entryPort != effectivePort) {
                continue;
            }
            boolean wildcard = entryHost.startsWith("*.");
            String canonical = canonical(wildcard
                    ? entryHost.substring(2) : entryHost);
            if (wildcard) {
                String suffix = "." + canonical;
                if (host.endsWith(suffix)
                        && host.length() > suffix.length()) {
                    return true;
                }
            } else if (canonical.equals(host)) {
                return true;
            }
        }
        return false;
    }

    private static int parsePortOrMinus(String text) {
        try {
            int port = Integer.parseInt(text.trim());
            return port >= 1 && port <= 65535 ? port : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private record Parsed(URI uri, String host, int port) {
    }

    private Parsed parse(String url) throws IOException {
        if (url == null || url.isBlank()) {
            throw new IOException("Invalid HTTP task URL: missing");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid HTTP task URL");
        }
        String scheme = uri.getScheme() == null ? ""
                : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IOException("HTTP task URL scheme '" + scheme
                    + "' is not allowed (http/https only)");
        }
        String authority = uri.getRawAuthority();
        if (authority == null || authority.isEmpty()) {
            throw new IOException("HTTP task URL has no host");
        }
        if (authority.indexOf('@') >= 0) {
            throw new IOException(
                    "HTTP task URL must not contain user-info credentials");
        }
        String hostPart;
        int port = -1;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) {
                throw new IOException(
                        "HTTP task URL host is a malformed IPv6 literal");
            }
            hostPart = authority.substring(1, close);
            String rest = authority.substring(close + 1);
            if (!rest.isEmpty()) {
                if (!rest.startsWith(":")) {
                    throw new IOException(
                            "HTTP task URL authority is malformed");
                }
                port = parsePort(rest.substring(1));
            }
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon >= 0) {
                hostPart = authority.substring(0, colon);
                port = parsePort(authority.substring(colon + 1));
                if (hostPart.indexOf(':') >= 0) {
                    throw new IOException(
                            "HTTP task URL host is malformed");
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
            throw new IOException("HTTP task URL host is malformed");
        }
        if (host.indexOf(':') < 0) {
            try {
                host = java.net.IDN.toASCII(host,
                        java.net.IDN.ALLOW_UNASSIGNED)
                        .toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException e) {
                throw new IOException(
                        "HTTP task URL host is not a valid DNS name");
            }
        }
        int effective = port > 0 ? port
                : scheme.equals("https") ? 443 : 80;
        String canonicalHost = canonical(host);
        String canonicalAuthority = canonicalHost.indexOf(':') >= 0
                ? "[" + canonicalHost + "]" : canonicalHost;
        if (port > 0) {
            canonicalAuthority += ":" + port;
        }
        String path = uri.getRawPath() == null
                || uri.getRawPath().isEmpty()
                ? "/" : uri.getRawPath();
        String query = uri.getRawQuery() == null
                ? "" : "?" + uri.getRawQuery();
        URI canonicalUri = URI.create(
                scheme + "://" + canonicalAuthority + path + query);
        return new Parsed(canonicalUri, canonicalHost, effective);
    }

    private int parsePort(String text) throws IOException {
        int port = parsePortOrMinus(text);
        if (port < 0) {
            throw new IOException("HTTP task URL port is malformed");
        }
        return port;
    }

    private static String canonical(String host) {
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if (normalized.endsWith(".")) {
            normalized = normalized.substring(0,
                    normalized.length() - 1);
        }
        return AddressScope.parseLiteral(normalized)
                .map(JdkModelingHttpTransport::canonicalLiteral)
                .orElse(normalized);
    }

    private static String canonicalLiteral(byte[] address) {
        if (address.length == 4) {
            return (address[0] & 0xFF) + "." + (address[1] & 0xFF)
                    + "." + (address[2] & 0xFF) + "."
                    + (address[3] & 0xFF);
        }
        boolean mapped = true;
        for (int i = 0; i < 10; i++) {
            mapped &= address[i] == 0;
        }
        if (mapped && ((address[10] & 0xFF) == 0xFF
                && (address[11] & 0xFF) == 0xFF
                || address[10] == 0 && address[11] == 0)) {
            return canonicalLiteral(new byte[] { address[12],
                    address[13], address[14], address[15] });
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 16; i += 2) {
            if (i > 0) {
                out.append(':');
            }
            out.append(Integer.toHexString(
                    ((address[i] & 0xFF) << 8) | (address[i + 1] & 0xFF)));
        }
        return out.toString();
    }
}
