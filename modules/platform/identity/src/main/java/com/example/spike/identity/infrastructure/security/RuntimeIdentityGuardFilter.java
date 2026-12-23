package com.example.spike.identity.infrastructure.security;

import java.io.IOException;
import java.util.List;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.domain.ErrorCodes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runtime-mode guard: when admin activates oidc mode without a
 * restart (the filter chain may have been built in dev-header
 * mode), unauthenticated API calls are still rejected. Public
 * identity/webhook paths stay reachable.
 *
 * <p>P0 fail-closed (DL-P0-01): the reverse switch is closed too.
 * A runtime mode of dev-header outside the dev profile, or an
 * unknown mode in any profile, never reaches the API unauthenticated
 * — startup validation and the identity-admin activate/load checks
 * reject those configurations first; this filter is the second
 * layer if the mutable mode is changed by any other path.
 */
public class RuntimeIdentityGuardFilter extends OncePerRequestFilter {
    private final IdentityProperties properties;
    private final Environment environment;
    private final AntPathMatcher matcher = new AntPathMatcher();

    public RuntimeIdentityGuardFilter(IdentityProperties properties,
            Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isPublic(request)) {
            chain.doFilter(request, response);
            return;
        }
        if (!properties.isOidcMode()) {
            if (properties.isDevHeaderMode()
                    && IdentityProperties.isDevProfile(environment)) {
                chain.doFilter(request, response);
                return;
            }
            JwtIdentityBridgeFilter.writeError(response, 401,
                    ErrorCodes.UNAUTHENTICATED,
                    "Authentication required");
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
