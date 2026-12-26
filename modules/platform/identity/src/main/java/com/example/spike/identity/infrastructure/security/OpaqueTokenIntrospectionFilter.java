package com.example.spike.identity.infrastructure.security;

import java.io.IOException;
import java.util.Map;

import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Opaque access-token support (e.g. WSO2 with token type opaque):
 * when {@code spike.identity.oidc.opaque-token-introspection=true}, a
 * Bearer token that is not JWT-shaped is validated through the IdP
 * introspection endpoint (RFC 7662, client-authenticated) and its
 * claims bridged through the same {@link IdentityClaimMapper} as JWT
 * and BFF login. JWT-shaped tokens pass through to the resource
 * server unchanged. Inactive tokens are 401.
 */
public class OpaqueTokenIntrospectionFilter extends OncePerRequestFilter {

    private final IdentityProperties properties;
    private final OidcClientService oidcClient;
    private final IdentityClaimMapper claimMapper;
    private final TenantProviderRegistry registry;
    private final com.example.spike.identity.access.AppAccessService access;
    private com.example.spike.identity.api.CanonicalMembership
            membership;

    void setMembership(com.example.spike.identity.api
            .CanonicalMembership membership) {
        this.membership = membership;
    }

    private com.example.spike.kernel.context
            .CurrentUserContext userContext;

    void setUserContext(com.example.spike.kernel.context
            .CurrentUserContext userContext) {
        this.userContext = userContext;
    }
    /** Introspection cache: token hash -> identity + expiry (60s). */
    private final java.util.concurrent.ConcurrentHashMap<String, Cached>
            cache = new java.util.concurrent.ConcurrentHashMap<>();
    private record Cached(IdentityClaimMapper.MappedIdentity identity,
            java.time.Instant expiresAt) {}

    public OpaqueTokenIntrospectionFilter(IdentityProperties properties,
                                          OidcClientService oidcClient,
                                          IdentityClaimMapper claimMapper,
                                          TenantProviderRegistry registry,
                                          com.example.spike.identity.access
                                                  .AppAccessService access) {
        this.properties = properties;
        this.oidcClient = oidcClient;
        this.claimMapper = claimMapper;
        this.registry = registry;
        this.access = access;
    }

    public OpaqueTokenIntrospectionFilter(IdentityProperties properties,
                                          OidcClientService oidcClient,
                                          IdentityClaimMapper claimMapper,
                                          TenantProviderRegistry registry) {
        this(properties, oidcClient, claimMapper, registry, null);
    }

    public OpaqueTokenIntrospectionFilter(IdentityProperties properties,
                                          OidcClientService oidcClient,
                                          IdentityClaimMapper claimMapper) {
        this(properties, oidcClient, claimMapper, null);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String authorization = request.getHeader("Authorization");
        boolean opaqueEnabled = properties.getOidc().isOpaqueTokenIntrospection()
                || (registry != null && registry.all().stream().anyMatch(
                        p -> p.oidc().isOpaqueTokenIntrospection()));
        if (!opaqueEnabled
                || authorization == null
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            chain.doFilter(request, response);
            return;
        }
        String token = authorization.substring(7).trim();
        if (isJwtShaped(token)) {
            chain.doFilter(request, response);
            return;
        }
        // Denylist wins over the introspection cache: deprovisioned
        // tokens die immediately, cache only saves IdP round-trips.
        if (access != null && access.isDenied(null, null, token)) {
            JwtIdentityBridgeFilter.writeError(response, 401,
                    ErrorCodes.TOKEN_DENIED,
                    "Bearer token is denylisted (deprovisioned/revoked)");
            return;
        }
        String cacheKey = com.example.spike.identity.access
                .AppAccessService.hash(token);
        Cached hit = cache.get(cacheKey);
        IdentityClaimMapper.MappedIdentity identity =
                hit != null && hit.expiresAt().isAfter(java.time.Instant.now())
                        ? hit.identity() : null;
        try {
            if (identity == null) {
            // Opaque tokens carry no iss: try each tenant provider that
            // enabled introspection until one reports active.
            var providers = registry == null
                    ? java.util.List.<TenantProviderRegistry.TenantProvider>of()
                    : registry.all();
            if (providers.isEmpty()) {
                Map<String, Object> claims = oidcClient.introspect(token);
                if (Boolean.TRUE.equals(claims.get("active"))) {
                    identity = claimMapper.map(claims);
                }
            } else {
                for (var provider : providers) {
                    if (!provider.oidc().isOpaqueTokenIntrospection()) {
                        continue;
                    }
                    try {
                        Map<String, Object> claims = oidcClient.introspect(
                                provider.oidc(), token);
                        if (Boolean.TRUE.equals(claims.get("active"))) {
                            identity = claimMapper.map(claims, provider.oidc());
                            if (provider.isDb() && !provider.tenantId()
                                    .equals(identity.tenant())) {
                                identity = null;
                                continue;
                            }
                            break;
                        }
                    } catch (IdentityException ignored) {
                        // try next tenant provider
                    }
                }
            }
            if (identity == null) {
                JwtIdentityBridgeFilter.writeError(response, 401,
                        ErrorCodes.UNAUTHENTICATED,
                        "Opaque access token is not active");
                return;
            }
            if (access != null && access.isDenied(identity.jti(),
                    identity.subject(), null)) {
                JwtIdentityBridgeFilter.writeError(response, 401,
                        ErrorCodes.TOKEN_DENIED,
                        "Bearer token is denylisted (deprovisioned/revoked)");
                return;
            }
            cache.put(cacheKey, new Cached(identity,
                    java.time.Instant.now().plusSeconds(60)));
            }
        } catch (IdentityException e) {
            int status = e.getStatus() >= 500 ? e.getStatus() : 401;
            JwtIdentityBridgeFilter.writeError(response, status,
                    e.getErrorCode(), e.getMessage());
            return;
        }
        var authentication = new UsernamePasswordAuthenticationToken(
                identity.user(), null,
                identity.groups().stream()
                        .map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
        request.setAttribute(JwtIdentityBridgeFilter.MAPPED_ATTRIBUTE,
                identity);
        if (membership != null) {
            try {
                membership.recordSeenIdentity(identity.tenant(),
                        identity.user(), identity.groups());
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(
                        OpaqueTokenIntrospectionFilter.class)
                        .warn("record seen identity failed "
                                + "tenant={}", identity.tenant(), e);
            }
        }
        if (userContext != null) {
            // Verified introspection identity; never trust client headers.
            userContext.set(new com.example.spike.kernel.context
                    .CurrentUserContext.Principal(identity.user(),
                    identity.tenant(),
                    identity.groups() == null ? java.util.Set.of()
                            : java.util.Set.copyOf(identity.groups())));
        }
        try {
            // Strip Authorization so the downstream Bearer JWT filter
            // does not re-authenticate (and reject) the opaque token.
            chain.doFilter(JwtIdentityBridgeFilter.wrap(
                    new jakarta.servlet.http.HttpServletRequestWrapper(
                            request) {
                        @Override
                        public String getHeader(String name) {
                            return "Authorization".equalsIgnoreCase(name)
                                    ? null : super.getHeader(name);
                        }
                    },
                    identity.user(), identity.tenant(),
                    identity.groups()), response);
        } finally {
            if (userContext != null) userContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    /** Three base64url segments = JWT; anything else is opaque. */
    static boolean isJwtShaped(String token) {
        int first = token.indexOf('.');
        int second = first < 0 ? -1 : token.indexOf('.', first + 1);
        return first > 0 && second > first + 1
                && token.indexOf('.', second + 1) < 0;
    }
}
