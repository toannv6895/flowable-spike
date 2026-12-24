package com.example.spike.identity.environment;

import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.environment.EnvironmentRegistryService.Snapshot;
import com.example.spike.identity.infrastructure.security.JwtIdentityBridgeFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.springframework.core.env.Environment;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Pre-authentication host binding: once environment routing is
 * active, a request whose Host matches no registered environment
 * fails closed, a disabled environment rejects, and a bearer token
 * issued for another environment (issuer/audience mismatch) is
 * rejected before signature validation runs downstream. The
 * unverified claim read here only binds the token to the host; the
 * existing multi-issuer decoder still validates signature, expiry,
 * issuer and audience. Loopback hosts bypass only under a
 * dev/test/local profile. The reverse proxy must forward the real
 * Host and strip client-supplied loopback hosts in production.
 */
public class EnvironmentHostFilter extends OncePerRequestFilter {

    private final EnvironmentRegistryService registry;
    private final Environment springEnvironment;
    private final ObjectMapper mapper = new ObjectMapper();

    public EnvironmentHostFilter(
            EnvironmentRegistryService registry,
            Environment springEnvironment) {
        this.registry = registry;
        this.springEnvironment = springEnvironment;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!registry.routingActive()
                || isHealthPath(request.getRequestURI())) {
            chain.doFilter(request, response);
            return;
        }
        String host = EnvironmentRegistryService.normalizeHost(
                request.getHeader("Host"));
        if (EnvironmentRegistryService.isLoopback(host)
                && loopbackProfile()) {
            chain.doFilter(request, response);
            return;
        }
        Optional<Snapshot> resolved = registry.resolveHost(host);
        if (resolved.isEmpty()) {
            JwtIdentityBridgeFilter.writeError(response, 403,
                    ErrorCodes.ENV_HOST_UNKNOWN,
                    "Host is not a registered environment");
            return;
        }
        Snapshot env = resolved.get();
        if (!env.enabled()) {
            JwtIdentityBridgeFilter.writeError(response, 403,
                    ErrorCodes.ENV_DISABLED,
                    "Environment is disabled");
            return;
        }
        if (!tokenMatchesEnvironment(request, env)) {
            JwtIdentityBridgeFilter.writeError(response, 401,
                    ErrorCodes.ENV_TOKEN_MISMATCH,
                    "Token was not issued for this environment");
            return;
        }
        request.setAttribute(
                EnvironmentRegistryService.REQUEST_ATTRIBUTE, env);
        chain.doFilter(request, response);
    }

    private boolean tokenMatchesEnvironment(
            HttpServletRequest request, Snapshot env) {
        if (env.oidcIssuer() == null) {
            return true;
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null
                || !authorization.startsWith("Bearer ")) {
            // BFF session requests carry no bearer token; the
            // access filter binds the session tenant instead.
            return true;
        }
        JsonNode claims = unverifiedClaims(
                authorization.substring("Bearer ".length()).trim());
        if (claims == null) {
            return false;
        }
        String issuer = text(claims, "iss");
        if (issuer == null || !EnvironmentRegistryService
                .stripSlash(issuer).equals(
                        EnvironmentRegistryService.stripSlash(
                                env.oidcIssuer()))) {
            return false;
        }
        if (env.oidcAudience() == null) {
            return true;
        }
        JsonNode audience = claims.get("aud");
        if (audience == null) {
            return false;
        }
        if (audience.isArray()) {
            for (JsonNode value : audience) {
                if (env.oidcAudience().equals(value.asString())) {
                    return true;
                }
            }
            return false;
        }
        return env.oidcAudience().equals(audience.asString());
    }

    private JsonNode unverifiedClaims(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            byte[] payload = Base64.getUrlDecoder()
                    .decode(parts[1]);
            return mapper.readTree(
                    new String(payload, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private boolean loopbackProfile() {
        return springEnvironment.acceptsProfiles(
                org.springframework.core.env.Profiles.of(
                        "dev", "test", "local"));
    }

    private static boolean isHealthPath(String uri) {
        return uri != null && (uri.equals("/actuator/health")
                || uri.startsWith("/actuator/health/"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null
                : value.asString();
    }

    static List<String> publicPaths() {
        return List.of("/api/identity/environment/current");
    }
}
