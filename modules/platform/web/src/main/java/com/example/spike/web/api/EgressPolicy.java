package com.example.spike.web.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.example.spike.kernel.net.AddressScope;

/**
 * Egress policy for one outbound call: which trust class the URL
 * belongs to, which hosts the operator has explicitly allowlisted,
 * and whether plain http is refused.
 *
 * <p>Trust classes (P0 design DL-P0-06):
 * <ul>
 *   <li>{@link TrustClass#USER_DEFINED} — URL chosen by a tenant
 *       designer/model author (Service Registry REST + OAuth2 token
 *       endpoint, outbound webhook, modeling HTTP task). Non-public
 *       addresses are refused unless the host is allowlisted; when
 *       an allowlist is configured it is also exclusive (legacy
 *       {@code sr.allowed-hosts} semantics). An empty allowlist does
 *       <em>not</em> disable the guard.</li>
 *   <li>{@link TrustClass#OPERATOR} — URL from operator/tenant-admin
 *       configuration (OIDC discovery and the endpoints it returns,
 *       directory base/token URLs, secret-store endpoints). The
 *       allowlist is an exemption list, not exclusive: public https
 *       hosts work unlisted, while http (when https is required)
 *       and non-public addresses need an explicit entry (on-prem
 *       IdP/Vault).</li>
 *   <li>{@link TrustClass#INTERNAL} — platform-internal service
 *       (Quickwit). Private/loopback is expected; metadata and
 *       link-local are still refused.</li>
 * </ul>
 *
 * <p>Allowlist entries are exact {@code host} or {@code host:port}
 * (IPv6 as {@code [::1]} or {@code [::1]:8080}); {@code *.example.com}
 * matches subdomains only, kept for modeling-allowlist compatibility.
 * An entry without a port matches any port; an entry with a port
 * matches only that effective port. Allowlisting a host permits it
 * to be private/loopback but never permits metadata or link-local
 * addresses.
 */
public record EgressPolicy(TrustClass trustClass,
                           List<String> allowedHosts,
                           boolean httpsRequired) {

    public enum TrustClass {
        USER_DEFINED,
        OPERATOR,
        INTERNAL
    }

    public EgressPolicy {
        allowedHosts = allowedHosts == null ? List.of()
                : List.copyOf(allowedHosts);
    }

    public static EgressPolicy userDefined(List<String> allowedHosts) {
        return new EgressPolicy(TrustClass.USER_DEFINED, allowedHosts,
                false);
    }

    public static EgressPolicy operator(List<String> allowedHosts,
                                        boolean httpsRequired) {
        return new EgressPolicy(TrustClass.OPERATOR, allowedHosts,
                httpsRequired);
    }

    public static EgressPolicy internal() {
        return new EgressPolicy(TrustClass.INTERNAL, List.of(), false);
    }

    /** Parse a comma-separated allowlist property; blanks dropped. */
    public static List<String> parseAllowlist(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        List<String> entries = new ArrayList<>();
        for (String part : csv.split(",")) {
            String entry = part.trim();
            if (!entry.isEmpty()) {
                entries.add(entry);
            }
        }
        return List.copyOf(entries);
    }

    /** Union of allowlist CSVs (legacy property + egress property). */
    public static List<String> unionAllowlist(String... csvs) {
        List<String> entries = new ArrayList<>();
        if (csvs != null) {
            for (String csv : csvs) {
                entries.addAll(parseAllowlist(csv));
            }
        }
        return List.copyOf(entries);
    }

    public boolean hasAllowlist() {
        return !allowedHosts.isEmpty();
    }

    /**
     * True when the normalized host (lower-case, trailing dot
     * stripped, IP literals canonicalized by the caller through
     * {@link #canonicalHost(String)}) matches an allowlist entry at
     * the given effective port.
     */
    public boolean isAllowlisted(String normalizedHost, int effectivePort) {
        for (String rawEntry : allowedHosts) {
            AllowlistEntry entry = AllowlistEntry.parse(rawEntry);
            if (entry != null && entry.matches(normalizedHost,
                    effectivePort)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Canonical form used for allowlist comparison: lower-case,
     * one trailing dot stripped, IP literals in any spelling
     * ({@code 127.1}, {@code 0x7f.0.0.1}, {@code ::ffff:127.0.0.1})
     * reduced to the plain dotted quad / hex groups they denote, so
     * an allowlist entry and a URL host compare by address, not by
     * spelling.
     */
    public static String canonicalHost(String host) {
        if (host == null) {
            return null;
        }
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        if (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return AddressScope.parseLiteral(normalized)
                .map(EgressPolicy::canonicalLiteral)
                .orElse(normalized);
    }

    static String canonicalLiteral(byte[] address) {
        if (address.length == 4) {
            return (address[0] & 0xFF) + "." + (address[1] & 0xFF) + "."
                    + (address[2] & 0xFF) + "." + (address[3] & 0xFF);
        }
        // IPv4-mapped/compatible forms canonicalize to the quad.
        boolean mapped = true;
        for (int i = 0; i < 10; i++) {
            mapped &= address[i] == 0;
        }
        if (mapped && ((address[10] & 0xFF) == 0xFF
                && (address[11] & 0xFF) == 0xFF
                || address[10] == 0 && address[11] == 0)) {
            return canonicalLiteral(new byte[] {
                    address[12], address[13], address[14], address[15] });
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

    private record AllowlistEntry(String hostPattern, int port) {

        static AllowlistEntry parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String entry = raw.trim();
            int port = -1;
            String host = entry;
            if (entry.startsWith("[")) {
                int close = entry.indexOf(']');
                if (close < 0) {
                    return null;
                }
                host = entry.substring(0, close + 1);
                String rest = entry.substring(close + 1);
                if (!rest.isEmpty()) {
                    if (!rest.startsWith(":")) {
                        return null;
                    }
                    port = parsePort(rest.substring(1));
                    if (port < 0) {
                        return null;
                    }
                }
            } else {
                int colon = entry.lastIndexOf(':');
                // A bare IPv6 literal contains several colons and no
                // port; only a single colon separates host:port.
                if (colon > 0 && entry.indexOf(':') == colon) {
                    int parsed = parsePort(entry.substring(colon + 1));
                    if (parsed > 0) {
                        host = entry.substring(0, colon);
                        port = parsed;
                    }
                }
            }
            boolean wildcard = host.startsWith("*.");
            String canonical = canonicalHost(
                    wildcard ? host.substring(2) : host);
            if (canonical == null || canonical.isEmpty()) {
                return null;
            }
            return new AllowlistEntry(
                    wildcard ? "*." + canonical : canonical, port);
        }

        private static int parsePort(String text) {
            try {
                int port = Integer.parseInt(text.trim());
                return port >= 1 && port <= 65535 ? port : -1;
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        boolean matches(String normalizedHost, int effectivePort) {
            if (port > 0 && port != effectivePort) {
                return false;
            }
            if (hostPattern.startsWith("*.")) {
                String suffix = hostPattern.substring(1); // ".example.com"
                return normalizedHost.endsWith(suffix)
                        && normalizedHost.length() > suffix.length();
            }
            return hostPattern.equals(normalizedHost);
        }
    }
}
