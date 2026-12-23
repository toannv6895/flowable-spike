package com.example.spike.secrets.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.kernel.net.AddressScope.Scope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** HTTP seam to external secret stores; tests substitute a fake. */
public interface SecretHttpTransport {
    record Response(int status, String body) {
    }

    Response send(String method, String uri, Map<String, String> headers,
                  String body) throws Exception;

    /**
     * JDK transport with the OPERATOR egress policy applied at the
     * point of send (P0 design §3.3): this module must not depend
     * on {@code web}, so the check is local on
     * {@link AddressScope} — same rules as the shared guard.
     * Vault/AWS/Azure endpoints are operator configuration and the
     * bootstrap credential rides along, so: http/https only, no
     * user-info, https required outside dev unless the host is in
     * {@code spike.egress.operator.allowed-hosts}, non-public
     * addresses only when allowlisted, metadata/link-local never.
     * Redirects are never followed and the response is capped
     * ({@code spike.egress.max-response-bytes}, default 1 MiB).
     *
     * <p>Requires the {@code secrets -> kernel} dependency edge
     * (integrator declares it; see dev C report).
     */
    @Component
    class Jdk implements SecretHttpTransport {

        static final String OPERATOR_ALLOWED_HOSTS =
                "spike.egress.operator.allowed-hosts";
        static final String OPERATOR_REQUIRE_HTTPS =
                "spike.egress.operator.require-https";
        static final String MAX_RESPONSE_BYTES =
                "spike.egress.max-response-bytes";
        static final int DEFAULT_MAX_RESPONSE_BYTES = 1024 * 1024;

        private final List<String> allowlist;
        private final boolean httpsRequired;
        private final int maxResponseBytes;
        private final HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).build();

        @Autowired
        public Jdk(@Value("${" + OPERATOR_ALLOWED_HOSTS + ":}")
                   String allowedHosts,
                   @Value("${" + OPERATOR_REQUIRE_HTTPS + ":}")
                   String requireHttps,
                   @Value("${" + MAX_RESPONSE_BYTES + ":"
                           + DEFAULT_MAX_RESPONSE_BYTES + "}")
                   int maxResponseBytes,
                   Environment environment) {
            this.allowlist = parseAllowlist(allowedHosts);
            this.httpsRequired = resolveHttpsRequired(requireHttps,
                    environment);
            this.maxResponseBytes = Math.max(1024, maxResponseBytes);
        }

        public Jdk() {
            this("", "", DEFAULT_MAX_RESPONSE_BYTES, null);
        }

        @Override
        public Response send(String method, String uri,
                             Map<String, String> headers, String body)
                throws Exception {
            guard(uri);
            HttpRequest.Builder request = HttpRequest
                    .newBuilder(URI.create(uri))
                    .timeout(Duration.ofSeconds(10));
            headers.forEach(request::header);
            if ("POST".equals(method)) {
                request.POST(HttpRequest.BodyPublishers.ofString(
                        body == null ? "" : body));
            } else {
                request.GET();
            }
            HttpResponse<InputStream> response = client.send(
                    request.build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                byte[] bytes = in.readNBytes(maxResponseBytes + 1);
                if (bytes.length > maxResponseBytes) {
                    throw new IOException("Secret-store response "
                            + "exceeds the " + maxResponseBytes
                            + "-byte egress cap");
                }
                return new Response(response.statusCode(),
                        new String(bytes, StandardCharsets.UTF_8));
            }
        }

        /** OPERATOR check; package-visible for tests. */
        void guard(String url) throws IOException {
            OperatorEgressCheck.check(url, allowlist, httpsRequired);
        }

        private static List<String> parseAllowlist(String csv) {
            if (csv == null || csv.isBlank()) {
                return List.of();
            }
            return Arrays.stream(csv.split(",")).map(String::trim)
                    .filter(s -> !s.isEmpty()).toList();
        }

        private static boolean resolveHttpsRequired(String property,
                                                    Environment env) {
            if (property != null && !property.isBlank()) {
                return Boolean.parseBoolean(property.trim());
            }
            if (env == null) {
                return true;
            }
            String[] active = env.getActiveProfiles();
            if (active.length == 0) {
                return false;
            }
            boolean dev = false;
            for (String profile : active) {
                String name = profile.toLowerCase(Locale.ROOT);
                if (name.equals("prod") || name.equals("production")) {
                    return true;
                }
                dev |= name.equals("dev") || name.equals("default");
            }
            return !dev;
        }
    }

    /**
     * Local OPERATOR egress check shared shape with the web guard;
     * duplicated because {@code secrets} must not depend on
     * {@code web} (ratchet). Classification is the shared
     * {@link AddressScope} table, so scope decisions cannot drift.
     */
    final class OperatorEgressCheck {

        private OperatorEgressCheck() {
        }

        static void check(String url, List<String> allowlist,
                          boolean httpsRequired) throws IOException {
            Parsed parsed = parse(url);
            String host = parsed.host();
            boolean allowlisted = isAllowlisted(allowlist, host,
                    parsed.port());
            if (AddressScope.isMetadataHostname(host)) {
                throw blocked(host, "cloud metadata hostname is "
                        + "never reachable");
            }
            if (httpsRequired && "http".equals(parsed.scheme())
                    && !allowlisted) {
                throw blocked(host, "https is required for secret-store "
                        + "endpoints outside dev; allowlist via "
                        + Jdk.OPERATOR_ALLOWED_HOSTS);
            }
            for (Scope scope : scopesOf(host)) {
                if (scope.isAlwaysBlocked()) {
                    throw blocked(host, "host resolves to a "
                            + "metadata/link-local address, which is "
                            + "never reachable");
                }
                if (!scope.isPublic() && !allowlisted) {
                    throw blocked(host, "host resolves to a non-public "
                            + "address; allowlist via "
                            + Jdk.OPERATOR_ALLOWED_HOSTS
                            + " for an on-prem store");
                }
            }
        }

        private static java.util.Set<Scope> scopesOf(String host)
                throws IOException {
            if (AddressScope.isLoopbackHostname(host)) {
                return java.util.Set.of(Scope.LOOPBACK);
            }
            var literal = AddressScope.parseLiteral(host);
            if (literal.isPresent()) {
                return java.util.Set.of(
                        AddressScope.classify(literal.get()));
            }
            if (AddressScope.isNumericLiteralCandidate(host)
                    || host.indexOf(':') >= 0) {
                throw blocked(host, "host is a malformed IP literal");
            }
            try {
                InetAddress[] addresses =
                        InetAddress.getAllByName(host);
                if (addresses.length == 0) {
                    throw blocked(host, "host resolves to no addresses");
                }
                java.util.Set<Scope> scopes = new java.util.HashSet<>();
                for (InetAddress address : addresses) {
                    scopes.add(AddressScope.classify(address));
                }
                return scopes;
            } catch (UnknownHostException e) {
                throw blocked(host, "host does not resolve; refusing "
                        + "to hand an unverified host to the transport");
            }
        }

        private record Parsed(String scheme, String host, int port) {
        }

        private static Parsed parse(String url) throws IOException {
            if (url == null || url.isBlank()) {
                throw blocked(null, "URL is missing");
            }
            URI uri;
            try {
                uri = URI.create(url.trim());
            } catch (IllegalArgumentException e) {
                throw blocked(null, "URL is not a valid absolute URL");
            }
            String scheme = uri.getScheme() == null ? ""
                    : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw blocked(null, "URL scheme is not allowed "
                        + "(http/https only)");
            }
            String authority = uri.getRawAuthority();
            if (authority == null || authority.isEmpty()) {
                throw blocked(null, "URL has no host");
            }
            if (authority.indexOf('@') >= 0) {
                throw blocked(null, "URL must not contain user-info");
            }
            String hostPart;
            int port = -1;
            if (authority.startsWith("[")) {
                int close = authority.indexOf(']');
                if (close < 0) {
                    throw blocked(null, "malformed IPv6 literal");
                }
                hostPart = authority.substring(1, close);
                String rest = authority.substring(close + 1);
                if (!rest.isEmpty()) {
                    if (!rest.startsWith(":")) {
                        throw blocked(null, "authority is malformed");
                    }
                    port = parsePort(rest.substring(1));
                }
            } else {
                int colon = authority.lastIndexOf(':');
                if (colon >= 0) {
                    hostPart = authority.substring(0, colon);
                    port = parsePort(authority.substring(colon + 1));
                    if (hostPart.indexOf(':') >= 0) {
                        throw blocked(null, "host is malformed");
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
                    || host.indexOf('%') >= 0
                    && host.indexOf(':') < 0) {
                throw blocked(null, "URL host is malformed");
            }
            if (host.indexOf(':') < 0) {
                try {
                    host = java.net.IDN.toASCII(host,
                            java.net.IDN.ALLOW_UNASSIGNED)
                            .toLowerCase(Locale.ROOT);
                } catch (IllegalArgumentException e) {
                    throw blocked(null, "host is not a valid DNS name");
                }
            }
            host = canonical(host);
            int effective = port > 0 ? port
                    : scheme.equals("https") ? 443 : 80;
            return new Parsed(scheme, host, effective);
        }

        private static int parsePort(String text) throws IOException {
            try {
                int port = Integer.parseInt(text);
                if (port < 1 || port > 65535) {
                    throw blocked(null, "URL port is out of range");
                }
                return port;
            } catch (NumberFormatException e) {
                throw blocked(null, "URL port is malformed");
            }
        }

        private static boolean isAllowlisted(List<String> allowlist,
                                             String host, int port) {
            for (String raw : allowlist) {
                String entry = raw.trim();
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
                        try {
                            entryPort = Integer.parseInt(
                                    rest.substring(1));
                        } catch (NumberFormatException e) {
                            continue;
                        }
                    } else if (!rest.isEmpty()) {
                        continue;
                    }
                } else if (entry.indexOf(':') > 0
                        && entry.indexOf(':') == entry.lastIndexOf(':')) {
                    int colon = entry.lastIndexOf(':');
                    try {
                        entryPort = Integer.parseInt(
                                entry.substring(colon + 1));
                        entryHost = entry.substring(0, colon);
                    } catch (NumberFormatException e) {
                        entryPort = -1;
                    }
                }
                if (entryPort > 0 && entryPort != port) {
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

        private static String canonical(String host) {
            String normalized = host.trim().toLowerCase(Locale.ROOT);
            if (normalized.endsWith(".")) {
                normalized = normalized.substring(0,
                        normalized.length() - 1);
            }
            return AddressScope.parseLiteral(normalized)
                    .map(OperatorEgressCheck::canonicalLiteral)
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
                        ((address[i] & 0xFF) << 8)
                                | (address[i + 1] & 0xFF)));
            }
            return out.toString();
        }

        private static IOException blocked(String host, String detail) {
            return new IOException("Egress blocked"
                    + (host == null ? "" : " for host " + host)
                    + ": " + detail);
        }
    }
}
