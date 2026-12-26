package com.example.spike.identity.infrastructure.security;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.api.IdentityDefaults;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.kernel.http.ApiHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bridges a validated OIDC JWT to the X-User/X-Tenant/X-Groups headers
 * every module already reads, so oidc mode needs no controller changes
 * and client-supplied identity headers are always overwritten (never
 * trusted) in oidc mode. Claim mapping (preset claim names, roles,
 * GROUP_/TENANT_/USER_DEFINITION_KEY_ prefixes, group mappings) lives
 * in {@link IdentityClaimMapper}, shared with the BFF login and opaque
 * token introspection. A token with no groups gets
 * {@link IdentityDefaults#NO_GROUPS_SENTINEL} so downstream permission
 * checks return 403 instead of the no-groups dev/system bypass. A
 * token without a user claim is 401, without a tenant is 403 — both
 * with a stable error code. BFF session requests are bridged by
 * {@link BffSessionFilter} before this filter and pass through here.
 */
public class JwtIdentityBridgeFilter extends OncePerRequestFilter {

    /** Request attribute holding the BFF session, when present. */
    public static final String SESSION_ATTRIBUTE =
            "spike.identity.bffSession";
    /** Request attribute holding the mapped Bearer identity. */
    public static final String MAPPED_ATTRIBUTE =
            "spike.identity.mappedIdentity";

    private final IdentityClaimMapper claimMapper;
    private final TenantProviderRegistry registry;
    private com.example.spike.identity.api.CanonicalMembership
            membership;

    void setMembership(com.example.spike.identity.api
            .CanonicalMembership membership) {
        this.membership = membership;
    }
    private final com.example.spike.identity.access.AppAccessService access;
    private com.example.spike.kernel.context
            .CurrentUserContext userContext;

    void setUserContext(com.example.spike.kernel.context
            .CurrentUserContext userContext) {
        this.userContext = userContext;
    }

    public JwtIdentityBridgeFilter(IdentityProperties properties,
                                   IdentityClaimMapper claimMapper,
                                   TenantProviderRegistry registry,
                                   com.example.spike.identity.access
                                           .AppAccessService access) {
        this.claimMapper = claimMapper;
        this.registry = registry;
        this.access = access;
    }

    public JwtIdentityBridgeFilter(IdentityProperties properties,
                                   IdentityClaimMapper claimMapper,
                                   TenantProviderRegistry registry) {
        this(properties, claimMapper, registry, null);
    }

    public JwtIdentityBridgeFilter(IdentityProperties properties,
                                   IdentityClaimMapper claimMapper) {
        this(properties, claimMapper, null);
    }

    /** Backwards-compatible constructor for tests/wiring. */
    public JwtIdentityBridgeFilter(IdentityProperties properties) {
        this(properties, new IdentityClaimMapper(properties), null);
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
            // Public path, dev-header mode, or BFF session (already
            // bridged): pass through.
            chain.doFilter(request, response);
            return;
        }
        IdentityClaimMapper.MappedIdentity identity;
        try {
            Map<String, Object> claims = token.getToken().getClaims();
            var provider = registry == null ? java.util.Optional
                    .<TenantProviderRegistry.TenantProvider>empty()
                    : registry.forIssuer(
                            IdentityClaimMapper.text(claims, "iss"));
            identity = provider.isPresent()
                    ? claimMapper.map(claims, provider.get().oidc())
                    : claimMapper.map(claims);
            if (access != null && access.isDenied(identity.jti(),
                    identity.subject(), token.getToken().getTokenValue())) {
                throw new IdentityException(
                        com.example.spike.identity.domain.ErrorCodes.TOKEN_DENIED,
                        401, "Bearer token is denylisted (deprovisioned/revoked)");
            }
            if (provider.isPresent() && provider.get().isDb()
                    && !provider.get().tenantId().equals(identity.tenant())) {
                throw new IdentityException(
                        com.example.spike.identity.domain.ErrorCodes.TENANT_MISSING,
                        403, "Token tenant does not match provider tenant");
            }
        } catch (IdentityException e) {
            writeError(response, e.getStatus(), e.getErrorCode(),
                    e.getMessage());
            return;
        }
        request.setAttribute(MAPPED_ATTRIBUTE, identity);
        recordSeen(identity);
        if (userContext != null) {
            // Verified claim identity; never trust raw client headers.
            userContext.setUserAccessToken(
                    token.getToken().getTokenValue());
            userContext.set(new com.example.spike.kernel.context
                    .CurrentUserContext.Principal(identity.user(),
                    identity.tenant(),
                    identity.groups() == null ? java.util.Set.of()
                            : java.util.Set.copyOf(identity.groups())));
        }
        try {
            chain.doFilter(wrap(request, identity.user(), identity.tenant(),
                    identity.groups()), response);
        } finally {
            if (userContext != null) {
                userContext.clear();
                userContext.clearUserAccessToken();
            }
        }
    }

    /** Ghi danh tính IdP thật cho preview/gán quyền; lỗi ghi
     * không chặn request đã xác thực. */
    private void recordSeen(
            IdentityClaimMapper.MappedIdentity identity) {
        if (membership == null) {
            return;
        }
        try {
            membership.recordSeenIdentity(identity.tenant(),
                    identity.user(), identity.groups());
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(
                    JwtIdentityBridgeFilter.class)
                    .warn("record seen identity failed tenant={}",
                            identity.tenant(), e);
        }
    }

    /** Request with identity headers replaced by validated values. */
    static HttpServletRequest wrap(HttpServletRequest request, String user,
                                   String tenant, List<String> groups) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(ApiHeaders.USER, user);
        headers.put(ApiHeaders.TENANT, tenant);
        headers.put(ApiHeaders.GROUPS, groups == null || groups.isEmpty()
                ? IdentityDefaults.NO_GROUPS_SENTINEL
                : String.join(",", groups));
        return new HeaderOverrideRequest(request, headers);
    }

    public static void writeError(HttpServletResponse response, int status,
                           String errorCode, String message)
            throws IOException {
        // Bytes + exact Content-Length + commit, same framing
        // contract as TenantHeaderFilter: an uncommitted Writer
        // body lets the container error valve stamp a wrong
        // Content-Length over it (wave1b adv-2 retest).
        byte[] body = ("{\"errorCode\":\"" + errorCode
                + "\",\"message\":\""
                + message.replace("\\", "\\\\").replace("\"", "\\\"")
                + "\"}").getBytes(
                        java.nio.charset.StandardCharsets.UTF_8);
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        if (status == 401) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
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
