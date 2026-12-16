package com.example.spike.identity.infrastructure.security;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityDefaults;
import com.example.spike.serviceregistry.api.ApiHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bridges a validated OIDC JWT to the X-User/X-Tenant/X-Groups headers
 * every module already reads, so oidc mode needs no controller changes
 * and client-supplied identity headers are always overwritten (never
 * trusted) in oidc mode. Claim names are configurable
 * ({@code spike.identity.oidc.user-claim/groups-claim/tenant-claim},
 * dotted paths into nested claims allowed, e.g.
 * {@code realm_access.roles}); groups may be a list or a space/comma
 * separated string, and a leading {@code /} (Keycloak group path) is
 * stripped. A token with no groups gets
 * {@link IdentityDefaults#NO_GROUPS_SENTINEL} so downstream permission
 * checks return 403 instead of the no-groups dev/system bypass. A
 * token without a user claim is 401, without a tenant claim (and no
 * configured default tenant) is 403 — both with a stable error code.
 */
public class JwtIdentityBridgeFilter extends OncePerRequestFilter {

    private final IdentityProperties properties;

    public JwtIdentityBridgeFilter(IdentityProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)
                || !token.isAuthenticated()) {
            // Public path (webhook/health) or dev-header mode: pass through.
            chain.doFilter(request, response);
            return;
        }
        Jwt jwt = token.getToken();
        IdentityProperties.Oidc oidc = properties.getOidc();
        String user = textClaim(jwt, oidc.getUserClaim());
        if (user == null) {
            writeError(response, 401, ErrorCodes.USER_MISSING,
                    "JWT has no '" + oidc.getUserClaim() + "' claim");
            return;
        }
        String tenant = textClaim(jwt, oidc.getTenantClaim());
        if (tenant == null) {
            tenant = blankToNull(oidc.getDefaultTenant());
        }
        if (tenant == null) {
            writeError(response, 403, ErrorCodes.TENANT_MISSING,
                    "JWT has no '" + oidc.getTenantClaim()
                            + "' claim and no default tenant is configured");
            return;
        }
        List<String> groups = groupsClaim(jwt, oidc.getGroupsClaim());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(ApiHeaders.USER, user);
        headers.put(ApiHeaders.TENANT, tenant);
        headers.put(ApiHeaders.GROUPS, groups.isEmpty()
                ? IdentityDefaults.NO_GROUPS_SENTINEL
                : String.join(",", groups));
        chain.doFilter(new HeaderOverrideRequest(request, headers), response);
    }

    /** Claim value at a dotted path, as text; null when absent/blank. */
    static String textClaim(Jwt jwt, String claimPath) {
        Object value = claimValue(jwt, claimPath);
        return value == null ? null : blankToNull(String.valueOf(value));
    }

    /** Groups claim as a de-duplicated list (list or delimited string). */
    static List<String> groupsClaim(Jwt jwt, String claimPath) {
        Object value = claimValue(jwt, claimPath);
        Set<String> groups = new LinkedHashSet<>();
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                addGroup(groups, item == null ? null : String.valueOf(item));
            }
        } else if (value instanceof String text) {
            for (String item : text.split("[,\\s]+")) {
                addGroup(groups, item);
            }
        }
        return new ArrayList<>(groups);
    }

    private static void addGroup(Set<String> groups, String raw) {
        String group = blankToNull(raw);
        if (group != null && group.startsWith("/")) {
            group = blankToNull(group.substring(1));
        }
        if (group != null) {
            groups.add(group);
        }
    }

    private static Object claimValue(Jwt jwt, String claimPath) {
        if (claimPath == null || claimPath.isBlank()) {
            return null;
        }
        Object current = jwt.getClaims();
        for (String part : claimPath.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
        }
        return current;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static void writeError(HttpServletResponse response, int status,
                           String errorCode, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        if (status == 401) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        response.getWriter().write("{\"errorCode\":\"" + errorCode
                + "\",\"message\":\""
                + message.replace("\\", "\\\\").replace("\"", "\\\"")
                + "\"}");
    }

    /** Request wrapper replacing the identity headers with claim values. */
    private static final class HeaderOverrideRequest
            extends HttpServletRequestWrapper {
        private final Map<String, String> overrides;

        HeaderOverrideRequest(HttpServletRequest request,
                              Map<String, String> overrides) {
            super(request);
            this.overrides = overrides;
        }

        @Override
        public String getHeader(String name) {
            String value = override(name);
            return value != null ? value : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            String value = override(name);
            return value != null
                    ? Collections.enumeration(List.of(value))
                    : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Set<String> names = new LinkedHashSet<>(overrides.keySet());
            Enumeration<String> original = super.getHeaderNames();
            while (original.hasMoreElements()) {
                names.add(original.nextElement());
            }
            return Collections.enumeration(names);
        }

        private String override(String name) {
            for (Map.Entry<String, String> entry : overrides.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name)) {
                    return entry.getValue();
                }
            }
            return null;
        }
    }
}
