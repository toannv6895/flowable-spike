package com.example.spike.identity.infrastructure.security;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates BFF session-cookie requests (OIDC or SAML login):
 * bridges the server-side session identity to the X-User/X-Tenant/
 * X-Groups headers, refreshes the OIDC access token server-side when
 * it is about to expire (refresh token never leaves the server), and
 * enforces the per-session CSRF token on mutating requests. Bearer
 * requests skip this filter entirely (the resource server owns them,
 * no CSRF needed); requests without a session cookie pass through to
 * the normal chain (401 in oidc mode, dev headers otherwise).
 *
 * <p>CSRF exemptions: configured public paths (webhooks carry their
 * own auth), the back-channel logout endpoint (IdP server-to-server),
 * and SAML endpoints (IdP POSTs the assertion). Everything else that
 * mutates state with a session cookie must echo
 * {@code X-CSRF-Token} from {@code GET /api/identity/me}.
 */
public class BffSessionFilter extends OncePerRequestFilter {

    private static final Logger LOG =
            LoggerFactory.getLogger(BffSessionFilter.class);
    public static final String CSRF_ERROR = "IDENTITY_CSRF";
    private static final Set<String> MUTATING =
            Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final List<String> CSRF_EXEMPT = List.of(
            "/api/identity/back-channel-logout",
            "/api/identity/saml/**",
            "/scim/v2/**");

    private final IdentityProperties properties;
    private final BffSessionService sessions;
    private final OidcClientService oidcClient;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public BffSessionFilter(IdentityProperties properties,
                            BffSessionService sessions,
                            OidcClientService oidcClient) {
        this.properties = properties;
        this.sessions = sessions;
        this.oidcClient = oidcClient;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String authorization = request.getHeader("Authorization");
        if (authorization != null
                && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            chain.doFilter(request, response);
            return;
        }
        String sessionId = sessions.sessionIdFromCookieHeader(
                request.getHeader("Cookie"));
        var found = sessions.find(sessionId);
        if (found.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        BffSessionService.Session session = found.get();
        if (!refreshIfNeeded(session, response)) {
            return;
        }
        if (MUTATING.contains(request.getMethod())
                && !csrfExempt(request)
                && !session.getCsrfToken().equals(
                        request.getHeader(BffSessionService.CSRF_HEADER))) {
            JwtIdentityBridgeFilter.writeError(response, 403, CSRF_ERROR,
                    "Missing or invalid " + BffSessionService.CSRF_HEADER
                            + " for session request");
            return;
        }
        var authentication = new UsernamePasswordAuthenticationToken(
                session.getUser(), null,
                session.getGroups().stream()
                        .map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
        request.setAttribute(JwtIdentityBridgeFilter.SESSION_ATTRIBUTE,
                session);
        try {
            chain.doFilter(JwtIdentityBridgeFilter.wrap(request,
                    session.getUser(), session.getTenant(),
                    session.getGroups()), response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * Refresh-on-expiry for OIDC sessions. Returns false when the
     * session is dead (expired access token, no/failed refresh) and a
     * 401 has been written. Identity/groups stay as mapped at login;
     * only tokens (and subject binding) are updated.
     */
    private boolean refreshIfNeeded(BffSessionService.Session session,
                                    HttpServletResponse response)
            throws IOException {
        if (!IdentityProperties.AUTH_METHOD_OIDC
                .equals(session.getAuthMethod())
                || session.getAccessTokenExpiresAt() == null) {
            return true;
        }
        Instant deadline = Instant.now().plusSeconds(
                Math.max(0, properties.getOidc().getRefreshSkewSeconds()));
        if (session.getAccessTokenExpiresAt().isAfter(deadline)) {
            return true;
        }
        if (session.getRefreshToken() == null
                || session.getRefreshToken().isBlank()) {
            return expire(session, response,
                    "Session access token expired and no refresh token "
                            + "is available; log in again");
        }
        try {
            OidcClientService.TokenResponse tokens =
                    oidcClient.refresh(session.getRefreshToken());
            Map<String, Object> claims = oidcClient.refreshedClaims(tokens);
            Object sub = claims.get("sub");
            sessions.attachTokens(session.getId(), tokens.accessToken(),
                    tokens.refreshToken(), tokens.idToken(),
                    tokens.accessTokenExpiresAt(Instant.now()),
                    sub == null ? null : String.valueOf(sub));
            LOG.debug("Refreshed OIDC access token for session user {}",
                    session.getUser());
            return true;
        } catch (IdentityException e) {
            LOG.warn("OIDC refresh failed for {}: {}", session.getUser(),
                    e.getMessage());
            return expire(session, response,
                    "Session refresh failed; log in again");
        }
    }

    private boolean expire(BffSessionService.Session session,
                           HttpServletResponse response, String message)
            throws IOException {
        sessions.destroy(session.getId());
        response.addHeader("Set-Cookie", sessions.clearCookieHeader());
        JwtIdentityBridgeFilter.writeError(response, 401,
                ErrorCodes.UNAUTHENTICATED, message);
        return false;
    }

    private boolean csrfExempt(HttpServletRequest request) {
        String path = request.getRequestURI();
        for (String pattern : CSRF_EXEMPT) {
            if (pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        for (String pattern : properties.getOidc().getPublicPaths()) {
            if (pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }
}
