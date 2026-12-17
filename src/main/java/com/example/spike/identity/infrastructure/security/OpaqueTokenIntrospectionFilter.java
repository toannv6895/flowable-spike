package com.example.spike.identity.infrastructure.security;

import java.io.IOException;
import java.util.Map;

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

    public OpaqueTokenIntrospectionFilter(IdentityProperties properties,
                                          OidcClientService oidcClient,
                                          IdentityClaimMapper claimMapper) {
        this.properties = properties;
        this.oidcClient = oidcClient;
        this.claimMapper = claimMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String authorization = request.getHeader("Authorization");
        if (!properties.getOidc().isOpaqueTokenIntrospection()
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
        IdentityClaimMapper.MappedIdentity identity;
        try {
            Map<String, Object> claims = oidcClient.introspect(token);
            if (!Boolean.TRUE.equals(claims.get("active"))) {
                JwtIdentityBridgeFilter.writeError(response, 401,
                        ErrorCodes.UNAUTHENTICATED,
                        "Opaque access token is not active");
                return;
            }
            identity = claimMapper.map(claims);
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
