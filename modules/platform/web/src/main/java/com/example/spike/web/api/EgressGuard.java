package com.example.spike.web.api;

import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.kernel.net.AddressScope.Scope;
import com.example.spike.web.api.EgressBlockedException.Reason;
import com.example.spike.web.api.EgressPolicy.TrustClass;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Shared SSRF egress guard (P0 design §3.3, DL-P0-06/07/08).
 * Every outbound URL is checked here before a socket opens:
 *
 * <ul>
 *   <li>scheme http/https only, user-info refused, host required —
 *       parsed from the raw authority because {@link URI#getHost()}
 *       returns null for spellings a resolver still accepts
 *       ({@code 0x7f.0.0.1}, {@code 127.1});</li>
 *   <li>host normalized (lower-case, trailing dot stripped,
 *       IDN to punycode, IP literals in any numeric spelling
 *       classified by {@link AddressScope} before DNS);</li>
 *   <li>metadata hostnames and metadata/link-local addresses are
 *       refused for every trust class, allowlist or not;</li>
 *   <li>hostnames are resolved all-addresses: if <em>any</em>
 *       answer is non-public the call is refused (mixed
 *       public+private DNS answers do not slip through), and an
 *       unresolvable host is refused for user-defined/operator
 *       URLs instead of being handed to the transport;</li>
 *   <li>allowlist semantics per {@link EgressPolicy}: an empty
 *       allowlist never disables the guard, and prod is not forced
 *       into a hard allowlist for user-defined URLs (DL-P0-06
 *       recommendation) — public hosts work, private ones need an
 *       explicit entry.</li>
 * </ul>
 *
 * <p>DNS pinning (P0 residual cụm G, closes DL-P0-08 for the
 * HTTP transports wired to {@link EgressTarget}): the checked
 * DNS answer is returned inside the target and the transport
 * connects only to those addresses, keeping the canonical
 * hostname for TLS SNI/hostname verification and Host. The
 * guard resolves exactly once per send; a hostile resolver
 * answering differently on a second lookup never gets a second
 * lookup. Transports ignore JVM proxy system properties, so a
 * proxy cannot resolve the target instead of the guard.
 *
 * <p>Properties: {@code spike.egress.user-defined.allowed-hosts},
 * {@code spike.egress.operator.allowed-hosts},
 * {@code spike.egress.operator.require-https} (empty = required
 * outside the dev profile).
 */
@Component
public class EgressGuard {

    public static final String USER_DEFINED_ALLOWED_HOSTS =
            "spike.egress.user-defined.allowed-hosts";
    public static final String OPERATOR_ALLOWED_HOSTS =
            "spike.egress.operator.allowed-hosts";
    public static final String OPERATOR_REQUIRE_HTTPS =
            "spike.egress.operator.require-https";
    public static final String MAX_RESPONSE_BYTES =
            "spike.egress.max-response-bytes";

    /** DNS seam so tests can script answers (mixed, rebinding). */
    @FunctionalInterface
    public interface HostResolver {
        List<InetAddress> resolve(String host)
                throws UnknownHostException;
    }

    private final HostResolver resolver;
    private final List<String> userDefinedAllowlist;
    private final List<String> operatorAllowlist;
    private final boolean operatorHttpsRequired;

    @Autowired
    public EgressGuard(
            @Value("${" + USER_DEFINED_ALLOWED_HOSTS + ":}")
            String userDefinedAllowedHosts,
            @Value("${" + OPERATOR_ALLOWED_HOSTS + ":}")
            String operatorAllowedHosts,
            @Value("${" + OPERATOR_REQUIRE_HTTPS + ":}")
            String requireHttps,
            Environment environment) {
        this(defaultResolver(),
                EgressPolicy.parseAllowlist(userDefinedAllowedHosts),
                EgressPolicy.parseAllowlist(operatorAllowedHosts),
                resolveHttpsRequired(requireHttps, environment));
    }

    public EgressGuard(HostResolver resolver,
                       List<String> userDefinedAllowlist,
                       List<String> operatorAllowlist,
                       boolean operatorHttpsRequired) {
        this.resolver = resolver;
        this.userDefinedAllowlist = userDefinedAllowlist == null
                ? List.of() : List.copyOf(userDefinedAllowlist);
        this.operatorAllowlist = operatorAllowlist == null
                ? List.of() : List.copyOf(operatorAllowlist);
        this.operatorHttpsRequired = operatorHttpsRequired;
    }

    /** Guard with the system resolver and no allowlists. */
    public EgressGuard(HostResolver resolver) {
        this(resolver, List.of(), List.of(), true);
    }

    public static HostResolver defaultResolver() {
        return host -> Arrays.asList(InetAddress.getAllByName(host));
    }

    /**
     * https is required for operator URLs outside dev unless the
     * property says otherwise. No active profile means the default
     * (dev) profile; any non-dev profile, or prod explicitly,
     * requires https.
     */
    static boolean resolveHttpsRequired(String property,
                                        Environment environment) {
        if (property != null && !property.isBlank()) {
            return Boolean.parseBoolean(property.trim());
        }
        if (environment == null) {
            return true;
        }
        String[] active = environment.getActiveProfiles();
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

    /** User-defined URL; extra CSVs are legacy allowlist properties. */
    public EgressTarget checkUserDefined(String url,
                                         String... legacyAllowlistCsvs)
            throws EgressBlockedException {
        List<String> allowlist = new ArrayList<>(
                userDefinedAllowlist);
        allowlist.addAll(EgressPolicy.unionAllowlist(legacyAllowlistCsvs));
        return check(url, EgressPolicy.userDefined(allowlist));
    }

    /** Operator-configured URL (OIDC, directory, secret store). */
    public EgressTarget checkOperator(String url)
            throws EgressBlockedException {
        return check(url, EgressPolicy.operator(operatorAllowlist,
                operatorHttpsRequired));
    }

    /** Platform-internal URL (Quickwit): private ok, metadata not. */
    public EgressTarget checkInternal(String url)
            throws EgressBlockedException {
        return check(url, EgressPolicy.internal());
    }

    public EgressPolicy userDefinedPolicy(String... legacyAllowlistCsvs) {
        List<String> allowlist = new ArrayList<>(
                userDefinedAllowlist);
        allowlist.addAll(EgressPolicy.unionAllowlist(legacyAllowlistCsvs));
        return EgressPolicy.userDefined(allowlist);
    }

    public EgressPolicy operatorPolicy() {
        return EgressPolicy.operator(operatorAllowlist,
                operatorHttpsRequired);
    }

    /**
     * Validate {@code url} against {@code policy}; returns the
     * pinned target (canonical URI + the exact checked
     * addresses). Throws before any network I/O beyond the one
     * DNS resolution whose answer is pinned.
     */
    public EgressTarget check(String url, EgressPolicy policy)
            throws EgressBlockedException {
        Parsed parsed = parse(url);
        String host = parsed.host();
        boolean allowlisted = policy.isAllowlisted(host, parsed.port());

        if (AddressScope.isMetadataHostname(host)) {
            throw blocked(Reason.METADATA, host,
                    "cloud metadata hostname is never reachable");
        }
        if (policy.trustClass() == TrustClass.USER_DEFINED
                && policy.hasAllowlist() && !allowlisted) {
            throw blocked(Reason.NOT_ALLOWLISTED, host,
                    "host is not in the egress allowlist ("
                            + USER_DEFINED_ALLOWED_HOSTS + ")");
        }
        if (policy.httpsRequired() && "http".equals(parsed.scheme())
                && !allowlisted) {
            throw blocked(Reason.SCHEME, host,
                    "https is required for this endpoint; allowlist "
                            + "the host via " + OPERATOR_ALLOWED_HOSTS
                            + " for an on-prem http endpoint");
        }

        List<InetAddress> addresses = addressesOf(parsed, policy);
        Set<Scope> scopes = new java.util.HashSet<>();
        for (InetAddress address : addresses) {
            scopes.add(AddressScope.classify(address));
        }
        for (Scope scope : scopes) {
            if (scope == Scope.METADATA) {
                throw blocked(Reason.METADATA, host,
                        "host resolves to a cloud metadata address, "
                                + "which is never reachable");
            }
            if (scope == Scope.LINK_LOCAL) {
                throw blocked(Reason.NON_PUBLIC, host,
                        "host resolves to a link-local address, "
                                + "which is never reachable");
            }
        }
        boolean nonPublic = scopes.stream().anyMatch(s -> !s.isPublic());
        if (!nonPublic) {
            return target(parsed, policy, addresses);
        }
        switch (policy.trustClass()) {
            case USER_DEFINED, OPERATOR -> {
                if (!allowlisted) {
                    throw blocked(Reason.NON_PUBLIC, host,
                            "host resolves to a non-public address; "
                                    + "allowlist it explicitly if this "
                                    + "internal endpoint is intended");
                }
            }
            case INTERNAL -> {
                boolean unusable = scopes.stream().anyMatch(s ->
                        s == Scope.MULTICAST || s == Scope.UNSPECIFIED
                                || s == Scope.RESERVED);
                if (unusable) {
                    throw blocked(Reason.NON_PUBLIC, host,
                            "internal endpoint address is not a usable "
                                    + "private/loopback address");
                }
            }
        }
        return target(parsed, policy, addresses);
    }

    private EgressTarget target(Parsed parsed, EgressPolicy policy,
                                List<InetAddress> addresses) {
        return new EgressTarget(parsed.uri(), parsed.host(),
                parsed.port(), addresses, policy.trustClass(),
                Instant.now());
    }

    /**
     * Resolve exactly once and return the addresses to pin.
     * Loopback hostnames and IP literals never touch DNS.
     */
    private List<InetAddress> addressesOf(Parsed parsed,
                                          EgressPolicy policy)
            throws EgressBlockedException {
        String host = parsed.host();
        if (AddressScope.isLoopbackHostname(host)) {
            try {
                return List.of(
                        InetAddress.getByAddress(host,
                                new byte[] { 127, 0, 0, 1 }),
                        InetAddress.getByAddress(host,
                                new byte[] { 0, 0, 0, 0, 0, 0, 0, 0,
                                        0, 0, 0, 0, 0, 0, 0, 1 }));
            } catch (UnknownHostException e) {
                throw blocked(Reason.NON_PUBLIC, host,
                        "loopback address is not usable");
            }
        }
        var literal = AddressScope.parseLiteral(host);
        if (literal.isPresent()) {
            try {
                return List.of(InetAddress.getByAddress(host,
                        literal.get()));
            } catch (UnknownHostException e) {
                throw blocked(Reason.HOST_MISSING, host,
                        "host is a malformed IP literal");
            }
        }
        if (AddressScope.isNumericLiteralCandidate(host)
                || host.indexOf(':') >= 0) {
            throw blocked(Reason.HOST_MISSING, host,
                    "host is a malformed IP literal");
        }
        List<InetAddress> addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException | RuntimeException e) {
            // Pinning needs a checked address for every trust
            // class: an unresolvable host is refused here instead
            // of being handed to the transport to resolve again
            // (internal callers retry; the next check pins the
            // then-current answer).
            throw blocked(Reason.NON_PUBLIC, host,
                    "host does not resolve; refusing to hand an "
                            + "unverified host to the transport");
        }
        if (addresses == null || addresses.isEmpty()
                || addresses.stream().anyMatch(a -> a == null)) {
            throw blocked(Reason.NON_PUBLIC, host,
                    "host resolves to no addresses");
        }
        // Dedupe, preserving resolver order (fallback order).
        return List.copyOf(new LinkedHashSet<>(addresses));
    }

    private record Parsed(URI uri, String scheme, String host, int port,
                          boolean explicitPort) {
    }

    /**
     * Parse scheme/authority by hand: {@link URI#getHost()} is null
     * for numeric spellings ({@code 0x7f.0.0.1}, {@code 127.1}) and
     * keeps brackets on IPv6, both of which a guard must see.
     */
    private Parsed parse(String url) throws EgressBlockedException {
        if (url == null || url.isBlank()) {
            throw blocked(Reason.HOST_MISSING, null, "URL is missing");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw blocked(Reason.HOST_MISSING, null,
                    "URL is not a valid absolute URL");
        }
        String scheme = uri.getScheme() == null ? ""
                : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw blocked(Reason.SCHEME, null,
                    "URL scheme is not allowed (http/https only)");
        }
        String authority = uri.getRawAuthority();
        if (authority == null || authority.isEmpty()) {
            throw blocked(Reason.HOST_MISSING, null, "URL has no host");
        }
        if (authority.indexOf('@') >= 0) {
            throw blocked(Reason.USERINFO, null,
                    "URL must not contain user-info credentials");
        }
        String hostPart;
        int port = -1;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) {
                throw blocked(Reason.HOST_MISSING, null,
                        "URL host is a malformed IPv6 literal");
            }
            hostPart = authority.substring(1, close);
            String rest = authority.substring(close + 1);
            if (!rest.isEmpty()) {
                if (!rest.startsWith(":")) {
                    throw blocked(Reason.HOST_MISSING, null,
                            "URL authority is malformed");
                }
                port = parsePort(rest.substring(1));
            }
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon >= 0) {
                hostPart = authority.substring(0, colon);
                port = parsePort(authority.substring(colon + 1));
                if (hostPart.indexOf(':') >= 0) {
                    throw blocked(Reason.HOST_MISSING, null,
                            "URL host is malformed (unbracketed IPv6?)");
                }
            } else {
                hostPart = authority;
            }
        }
        String host = normalizeHost(hostPart);
        int effectivePort = port > 0 ? port
                : scheme.equals("https") ? 443 : 80;
        return new Parsed(canonicalUri(uri, scheme, host, port),
                scheme, host, effectivePort, port > 0);
    }

    /**
     * Rebuild the URI with the canonical authority so the
     * transport, TLS SNI/hostname verification and the Host
     * header all see the exact hostname the guard checked
     * (no trailing-dot / case / IDN spelling split), preserving
     * the raw path and query and dropping any fragment (never
     * sent over HTTP).
     */
    private URI canonicalUri(URI uri, String scheme, String host,
                             int explicitPort) {
        String authority = host.indexOf(':') >= 0
                ? "[" + host + "]" : host;
        if (explicitPort > 0) {
            authority += ":" + explicitPort;
        }
        String path = uri.getRawPath() == null
                || uri.getRawPath().isEmpty()
                ? "/" : uri.getRawPath();
        String query = uri.getRawQuery() == null
                ? "" : "?" + uri.getRawQuery();
        return URI.create(scheme + "://" + authority + path + query);
    }

    private int parsePort(String text) throws EgressBlockedException {
        if (text == null || text.isEmpty()) {
            throw blocked(Reason.HOST_MISSING, null,
                    "URL port is malformed");
        }
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isDigit(text.charAt(i))) {
                throw blocked(Reason.HOST_MISSING, null,
                        "URL port is malformed");
            }
        }
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw blocked(Reason.HOST_MISSING, null,
                        "URL port is out of range");
            }
            return port;
        } catch (NumberFormatException e) {
            throw blocked(Reason.HOST_MISSING, null,
                    "URL port is malformed");
        }
    }

    private String normalizeHost(String hostPart)
            throws EgressBlockedException {
        if (hostPart == null || hostPart.isBlank()) {
            throw blocked(Reason.HOST_MISSING, null, "URL has no host");
        }
        String host = hostPart.trim().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty() || host.endsWith(".") || host.startsWith(".")
                || host.contains("..")) {
            throw blocked(Reason.HOST_MISSING, null,
                    "URL host is malformed");
        }
        if (host.indexOf(':') >= 0) {
            // IPv6 literal (brackets already stripped). A zone id is
            // only meaningful on link-local, which is blocked after
            // classification; keep it for the classifier.
            if (AddressScope.parseLiteral(host).isEmpty()) {
                throw blocked(Reason.HOST_MISSING, null,
                        "URL host is a malformed IPv6 literal");
            }
            return EgressPolicy.canonicalHost(host);
        }
        if (host.indexOf('%') >= 0) {
            throw blocked(Reason.HOST_MISSING, null,
                    "URL host must not contain percent-encoding");
        }
        String ascii;
        try {
            ascii = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED);
        } catch (IllegalArgumentException e) {
            throw blocked(Reason.HOST_MISSING, null,
                    "URL host is not a valid DNS name");
        }
        ascii = ascii.toLowerCase(Locale.ROOT);
        if (ascii.length() > 253) {
            throw blocked(Reason.HOST_MISSING, null,
                    "URL host is too long");
        }
        for (String label : ascii.split("\\.", -1)) {
            if (label.isEmpty() || label.length() > 63
                    || label.startsWith("-") || label.endsWith("-")
                    || !label.chars().allMatch(c ->
                            Character.isLetterOrDigit(c) || c == '-'
                                    || c == '_')) {
                throw blocked(Reason.HOST_MISSING, null,
                        "URL host is not a valid DNS name");
            }
        }
        return EgressPolicy.canonicalHost(ascii);
    }

    private static EgressBlockedException blocked(Reason reason,
                                                  String host,
                                                  String detail) {
        String where = host == null ? "" : " for host " + host;
        return new EgressBlockedException(reason, host,
                "Egress blocked" + where + ": " + detail);
    }
}
