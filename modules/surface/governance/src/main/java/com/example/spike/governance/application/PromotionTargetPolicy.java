package com.example.spike.governance.application;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.example.spike.design.api.DesignException;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressPolicy;
import com.example.spike.web.api.EgressTarget;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Operator policy for cross-instance promotion targets (lát D,
 * own-decision). A target base URL is tenant-admin authored but
 * credential-bearing, so sending is stricter than a designer
 * URL: the exact {@code host:port} must be on the operator
 * allowlist ({@code spike.governance.promotion-allowed-hosts},
 * empty = direct promotion disabled, fail-closed), https is
 * required unless the operator explicitly allows http for an
 * internal/dev target ({@code spike.governance
 * .promotion-allow-http}), and the shared egress guard
 * (SSRF classification + DNS pinning) must pass before any
 * secret resolves. Redirects are never followed by the pinned
 * transport.
 */
@Component
public class PromotionTargetPolicy {

    /** Path appended to the configured base URL. */
    static final String INBOUND_PATH =
            "/api/design/governance/inbound/promotions";

    /** A validated target base URL plus its inbound endpoint. */
    record Target(String baseUrl, String scheme, String host,
                  int port, String endpointUrl) {
    }

    private final Set<String> allowedHostPorts;
    private final List<String> allowlistEntries;
    private final boolean allowHttp;
    private final String instanceId;

    @Autowired
    public PromotionTargetPolicy(
            @Value("${spike.governance"
                    + ".promotion-allowed-hosts:}")
            String allowedHosts,
            @Value("${spike.governance.promotion-allow-http:false}")
            boolean allowHttp,
            @Value("${spike.governance.promotion-instance-id:}")
            String instanceId) {
        this.allowedHostPorts = parseAllowedHosts(allowedHosts);
        this.allowlistEntries = List.copyOf(allowedHostPorts);
        this.allowHttp = allowHttp;
        this.instanceId = instanceId == null
                || instanceId.isBlank() ? "local"
                        : instanceId.trim();
    }

    /** Fixture constructor. */
    PromotionTargetPolicy(String allowedHosts, boolean allowHttp) {
        this(allowedHosts, allowHttp, "test-instance");
    }

    String instanceId() {
        return instanceId;
    }

    boolean allowHttp() {
        return allowHttp;
    }

    /**
     * Shape validation shared by environment save and send:
     * http/https only, real host, no userinfo/query/fragment
     * (credential carriers), no whitespace or backslash.
     * Returns the canonical base URL (lowercase scheme/host,
     * no trailing slash) to store and send to.
     */
    Target validateBaseUrl(String url) {
        if (url == null) {
            throw invalid("targetBaseUrl is required");
        }
        String value = url.trim();
        if (value.isEmpty() || !value.equals(url)
                || value.chars().anyMatch(
                        c -> c <= ' ' || c == 0x7f || c == '\\')) {
            throw invalid("targetBaseUrl is invalid");
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw invalid("targetBaseUrl is invalid");
        }
        String scheme = uri.getScheme() == null ? ""
                : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            throw invalid("targetBaseUrl must use https"
                    + (allowHttp ? " or http" : ""));
        }
        if (scheme.equals("http") && !allowHttp) {
            throw invalid("targetBaseUrl must use https; http is"
                    + " only allowed when the operator enables"
                    + " spike.governance.promotion-allow-http");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw invalid("targetBaseUrl must not embed"
                    + " credentials or a query; use"
                    + " targetSecretRef secret:// instead");
        }
        String host = uri.getHost() == null ? null
                : GovernanceService.normalizeHost(uri.getHost());
        if (host == null) {
            throw invalid("targetBaseUrl host is invalid");
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            throw invalid("targetBaseUrl port is invalid");
        }
        int effectivePort = port < 0
                ? (scheme.equals("https") ? 443 : 80) : port;
        String path = uri.getPath() == null ? "" : uri.getPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        String authority = host.indexOf(':') >= 0
                ? "[" + host + "]" : host;
        if (port >= 0) {
            authority += ":" + port;
        }
        String base = scheme + "://" + authority + path;
        return new Target(base, scheme, host, effectivePort,
                base + INBOUND_PATH);
    }

    /**
     * Send gate, run before the secret resolves: exact
     * host:port on the operator allowlist, then the shared
     * egress guard (metadata/link-local always blocked,
     * non-public only when allowlisted, DNS answer pinned).
     */
    EgressTarget requireSendable(EgressGuard egress,
                                 Target target) {
        if (!allowedHostPorts.contains(
                target.host() + ":" + target.port())) {
            throw invalid("promotion target host is not in the"
                    + " operator allowlist (spike.governance"
                    + ".promotion-allowed-hosts); direct"
                    + " promotion is fail-closed without it");
        }
        try {
            return egress.check(target.endpointUrl(),
                    EgressPolicy.operator(allowlistEntries,
                            !allowHttp));
        } catch (EgressBlockedException e) {
            throw invalid("promotion target is blocked by the"
                    + " egress policy");
        }
    }

    /**
     * Parse exact {@code host:port} entries; a host-only entry
     * means the https default port 443 only (same rule as the
     * git remote allowlist). Malformed entries fail startup.
     */
    static Set<String> parseAllowedHosts(String raw) {
        Set<String> hosts = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return hosts;
        }
        for (String entry : raw.split(",")) {
            String value = entry.trim().toLowerCase(Locale.ROOT);
            if (value.isEmpty()) {
                continue;
            }
            String host = value;
            int port = 443;
            if (value.startsWith("[")) {
                int close = value.indexOf(']');
                if (close < 0) {
                    throw new IllegalStateException(
                            "Invalid promotion allowed host entry");
                }
                host = value.substring(1, close);
                String rest = value.substring(close + 1);
                if (!rest.isEmpty()) {
                    if (!rest.startsWith(":")) {
                        throw new IllegalStateException(
                                "Invalid promotion allowed host"
                                        + " entry");
                    }
                    port = parsePort(rest.substring(1));
                }
            } else if (value.indexOf(':') >= 0) {
                int colon = value.lastIndexOf(':');
                host = value.substring(0, colon);
                port = parsePort(value.substring(colon + 1));
            }
            host = GovernanceService.normalizeHost(host);
            if (host == null) {
                throw new IllegalStateException(
                        "Invalid promotion allowed host entry");
            }
            hosts.add(host + ":" + port);
        }
        return hosts;
    }

    private static int parsePort(String text) {
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw new NumberFormatException(text);
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalStateException(
                    "Invalid promotion allowed host port");
        }
    }

    private static DesignException invalid(String message) {
        return new DesignException(
                GovernanceConstants.ERR_INVALID, 400, message);
    }
}
