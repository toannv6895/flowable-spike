package com.example.spike.identity.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.kernel.context.CurrentUserContext;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The identity filters are the only place a request principal is minted
 * outside the dev profile: a verified BFF session, Bearer JWT or
 * introspected opaque token must publish a {@code CurrentUserContext}
 * principal built from server-side data, and must take it back off the
 * pooled thread on every exit path (normal return or throw).
 */
class CurrentUserContextFilterTest {

    private final CurrentUserContext userContext = new CurrentUserContext();

    @AfterEach
    void cleanUp() {
        userContext.clear();
        userContext.clearUserAccessToken();
        SecurityContextHolder.clearContext();
    }

    private IdentityProperties properties() {
        IdentityProperties properties = new IdentityProperties();
        properties.setMode(IdentityProperties.MODE_OIDC);
        properties.getOidc().setUserClaim("cognito:username");
        properties.getOidc().setGroupsClaim("cognito:groups");
        properties.getOidc().setTenantClaim("tenant_id");
        return properties;
    }

    private final class CapturingChain implements FilterChain {
        private final AtomicReference<CurrentUserContext.Principal> seen =
                new AtomicReference<>();
        private final AtomicReference<String> tokenSeen =
                new AtomicReference<>();
        private final RuntimeException toThrow;

        CapturingChain(RuntimeException toThrow) {
            this.toThrow = toThrow;
        }

        @Override
        public void doFilter(jakarta.servlet.ServletRequest request,
                             jakarta.servlet.ServletResponse response) {
            seen.set(userContext.get());
            tokenSeen.set(userContext.userAccessToken());
            if (toThrow != null) {
                throw toThrow;
            }
        }
    }

    private BffSessionFilter sessionFilter(IdentityProperties properties,
            BffSessionService sessions) {
        BffSessionFilter filter = new BffSessionFilter(properties, sessions,
                Mockito.mock(OidcClientService.class),
                new IdentityClaimMapper(properties), null, null);
        filter.setUserContext(userContext);
        return filter;
    }

    @Test
    void bffFilterSetsPrincipalFromSessionOnNormalPath() throws Exception {
        IdentityProperties properties = properties();
        BffSessionService sessions = new BffSessionService(properties);
        var created = sessions.create("alice", "tenant-a", List.of("admin"),
                "Alice", "a@x", null, "password");
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/records/definitions");
        request.addHeader("Cookie",
                sessions.cookieName() + "=" + created.sessionId());
        CapturingChain chain = new CapturingChain(null);
        sessionFilter(properties, sessions)
                .doFilter(request, new MockHttpServletResponse(), chain);
        CurrentUserContext.Principal principal = chain.seen.get();
        assertNotNull(principal, "principal must be set for the request");
        assertEquals("alice", principal.userId());
        assertEquals("tenant-a", principal.tenantId());
        assertTrue(principal.groups().contains("admin"));
        assertNull(userContext.get(), "principal cleared after the chain");
        assertNull(userContext.userAccessToken());
    }

    @Test
    void bffFilterClearsPrincipalWhenChainThrows() {
        IdentityProperties properties = properties();
        BffSessionService sessions = new BffSessionService(properties);
        var created = sessions.create("alice", "tenant-a", List.of("admin"),
                "Alice", "a@x", null, "password");
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", "/api/records/definitions");
        request.addHeader("Cookie",
                sessions.cookieName() + "=" + created.sessionId());
        request.addHeader(BffSessionService.CSRF_HEADER, created.csrfToken());
        userContext.set(new CurrentUserContext.Principal("stale", "stale",
                Set.of("stale")));
        userContext.setUserAccessToken("stale-token");
        assertThrows(IllegalStateException.class, () -> sessionFilter(properties,
                sessions).doFilter(request, new MockHttpServletResponse(),
                new CapturingChain(new IllegalStateException("boom"))));
        assertNull(userContext.get(),
                "pooled thread must not keep an identity after a throw");
        assertNull(userContext.userAccessToken());
    }

    @Test
    void bffFilterKeepsSentinelOutOfPrincipalGroups() throws Exception {
        IdentityProperties properties = properties();
        BffSessionService sessions = new BffSessionService(properties);
        var created = sessions.create("solo", "tenant-a", List.of(),
                "Solo", "s@x", null, "password");
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/records/definitions");
        request.addHeader("Cookie",
                sessions.cookieName() + "=" + created.sessionId());
        CapturingChain chain = new CapturingChain(null);
        sessionFilter(properties, sessions)
                .doFilter(request, new MockHttpServletResponse(), chain);
        CurrentUserContext.Principal principal = chain.seen.get();
        assertNotNull(principal);
        assertTrue(principal.groups().isEmpty(),
                "empty session groups must be an empty set");
        assertFalse(principal.groups().contains("__oidc_no_groups__"));
        assertNull(userContext.get());
    }

    @Test
    void jwtBridgeFilterSetsPrincipalFromClaimsAndClears() throws Exception {
        IdentityProperties properties = properties();
        Jwt jwt = Jwt.withTokenValue("raw-jwt-token")
                .header("alg", "RS256")
                .subject("jwt-alice")
                .claim("cognito:username", "jwt-alice")
                .claim("tenant_id", "tenant-a")
                .claim("cognito:groups", List.of("g1", "g2"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt,
                        List.of(new SimpleGrantedAuthority("g1"))));
        JwtIdentityBridgeFilter filter = new JwtIdentityBridgeFilter(properties,
                new IdentityClaimMapper(properties), null);
        filter.setUserContext(userContext);
        CapturingChain chain = new CapturingChain(null);
        filter.doFilter(new MockHttpServletRequest("GET",
                "/api/records/definitions"), new MockHttpServletResponse(),
                chain);
        CurrentUserContext.Principal principal = chain.seen.get();
        assertNotNull(principal);
        assertEquals("jwt-alice", principal.userId());
        assertEquals("tenant-a", principal.tenantId());
        assertEquals(Set.of("g1", "g2"), principal.groups());
        assertEquals("raw-jwt-token", chain.tokenSeen.get());
        assertNull(userContext.get());
        assertNull(userContext.userAccessToken());
    }

    @Test
    void jwtBridgeFilterClearsPrincipalWhenChainThrows() {
        IdentityProperties properties = properties();
        Jwt jwt = Jwt.withTokenValue("raw-jwt-token")
                .header("alg", "RS256")
                .subject("jwt-alice")
                .claim("cognito:username", "jwt-alice")
                .claim("tenant_id", "tenant-a")
                .claim("cognito:groups", List.of("g1"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt,
                        List.of(new SimpleGrantedAuthority("g1"))));
        JwtIdentityBridgeFilter filter = new JwtIdentityBridgeFilter(properties,
                new IdentityClaimMapper(properties), null);
        filter.setUserContext(userContext);
        assertThrows(IllegalStateException.class, () -> filter.doFilter(
                new MockHttpServletRequest("GET", "/api/records/definitions"),
                new MockHttpServletResponse(),
                new CapturingChain(new IllegalStateException("boom"))));
        assertNull(userContext.get());
        assertNull(userContext.userAccessToken());
    }

    @Test
    void unauthenticatedRequestGetsNoPrincipal() throws Exception {
        IdentityProperties properties = properties();
        BffSessionService sessions = new BffSessionService(properties);
        CapturingChain chain = new CapturingChain(null);
        sessionFilter(properties, sessions).doFilter(
                new MockHttpServletRequest("GET", "/api/records/definitions"),
                new MockHttpServletResponse(), chain);
        assertNull(chain.seen.get(), "no session means no principal");
        assertNull(userContext.get());
    }

    /** Header spoofing cannot mint an identity for the downstream code. */
    @Test
    void wrappedRequestCarriesVerifiedIdentityHeaders() throws Exception {
        IdentityProperties properties = properties();
        BffSessionService sessions = new BffSessionService(properties);
        var created = sessions.create("alice", "tenant-a", List.of("admin"),
                "Alice", "a@x", null, "password");
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/records/definitions");
        request.addHeader("Cookie",
                sessions.cookieName() + "=" + created.sessionId());
        request.addHeader("X-User", "attacker");
        request.addHeader("X-Tenant", "evil-tenant");
        AtomicReference<String> user = new AtomicReference<>();
        AtomicReference<String> tenant = new AtomicReference<>();
        sessionFilter(properties, sessions).doFilter(request,
                new MockHttpServletResponse(), (rq, rs) -> {
                    jakarta.servlet.http.HttpServletRequest wrapped =
                            (jakarta.servlet.http.HttpServletRequest) rq;
                    user.set(wrapped.getHeader("X-User"));
                    tenant.set(wrapped.getHeader("X-Tenant"));
                });
        assertEquals("alice", user.get());
        assertEquals("tenant-a", tenant.get());
    }
}
