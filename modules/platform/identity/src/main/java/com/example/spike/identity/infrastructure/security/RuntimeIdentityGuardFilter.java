package com.example.spike.identity.infrastructure.security;

import java.io.IOException;
import java.util.List;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.domain.ErrorCodes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runtime-mode guard: when admin activates oidc mode without a
 * restart (the filter chain may have been built in dev-header
 * mode), unauthenticated API calls are still rejected. Public
 * identity/webhook paths stay reachable.
 */
public class RuntimeIdentityGuardFilter extends OncePerRequestFilter {
    private final IdentityProperties properties;
    private final AntPathMatcher matcher = new AntPathMatcher();

    public RuntimeIdentityGuardFilter(IdentityProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!properties.isOidcMode() || isPublic(request)) {
            chain.doFilter(request, response);
            return;
        }
        Authentication auth = SecurityContextHolder.getContext()
                .getAuthentication();
        boolean authenticated = auth != null && auth.isAuthenticated()
                && !"anonymousUser".equals(auth.getPrincipal());
        if (!authenticated
                && request.getAttribute(
                        JwtIdentityBridgeFilter.SESSION_ATTRIBUTE)
                        == null) {
            JwtIdentityBridgeFilter.writeError(response, 401,
                    ErrorCodes.UNAUTHENTICATED,
                    "Authentication required");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isPublic(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) {
            return true;
        }
        List<String> publics = new java.util.ArrayList<>(
                IdentitySecurityConfiguration.IDENTITY_PUBLIC_PATHS);
        publics.addAll(properties.getOidc().getPublicPaths());
        return publics.stream()
                .anyMatch(p -> matcher.match(p, path));
    }
}
