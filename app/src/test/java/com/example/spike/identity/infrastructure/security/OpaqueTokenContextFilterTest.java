package com.example.spike.identity.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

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
import org.springframework.security.core.context.SecurityContextHolder;

/** Introspected opaque Bearer callers must publish the same principal. */
class OpaqueTokenContextFilterTest {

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
        properties.getOidc().setOpaqueTokenIntrospection(true);
        return properties;
    }

    private final class CapturingChain implements FilterChain {
        private final AtomicReference<CurrentUserContext.Principal> seen =
                new AtomicReference<>();
        private final RuntimeException toThrow;

        CapturingChain(RuntimeException toThrow) {
            this.toThrow = toThrow;
        }

        @Override
        public void doFilter(jakarta.servlet.ServletRequest request,
                             jakarta.servlet.ServletResponse response) {
            seen.set(userContext.get());
            if (toThrow != null) {
                throw toThrow;
            }
        }
    }

    private OpaqueTokenIntrospectionFilter filter(
            IdentityProperties properties, OidcClientService oidc) {
        OpaqueTokenIntrospectionFilter filter =
                new OpaqueTokenIntrospectionFilter(properties, oidc,
                        new IdentityClaimMapper(properties), null, null);
        filter.setUserContext(userContext);
        return filter;
    }

    @Test
    void opaqueFilterSetsPrincipalFromIntrospectionAndClears()
            throws Exception {
        IdentityProperties properties = properties();
        OidcClientService oidc = Mockito.mock(OidcClientService.class);
        Mockito.when(oidc.introspect("opaque-token-1")).thenReturn(Map.of(
                "active", true,
                "cognito:username", "op-user",
                "tenant_id", "tenant-a",
                "cognito:groups", List.of("g-op")));
        OpaqueTokenIntrospectionFilter filter = filter(properties, oidc);
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/records/definitions");
        request.addHeader("Authorization", "Bearer opaque-token-1");
        CapturingChain chain = new CapturingChain(null);
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        CurrentUserContext.Principal principal = chain.seen.get();
        assertNotNull(principal, "opaque caller must have a principal");
        assertEquals("op-user", principal.userId());
        assertEquals("tenant-a", principal.tenantId());
        assertEquals(Set.of("g-op"), principal.groups());
        assertNull(userContext.get());
    }

    @Test
    void opaqueFilterClearsPrincipalWhenChainThrows() {
        IdentityProperties properties = properties();
        OidcClientService oidc = Mockito.mock(OidcClientService.class);
        Mockito.when(oidc.introspect("opaque-token-2")).thenReturn(Map.of(
                "active", true,
                "cognito:username", "op-user",
                "tenant_id", "tenant-a",
                "cognito:groups", List.of("g-op")));
        OpaqueTokenIntrospectionFilter filter = filter(properties, oidc);
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/records/definitions");
        request.addHeader("Authorization", "Bearer opaque-token-2");
        assertThrows(IllegalStateException.class, () -> filter.doFilter(request,
                new MockHttpServletResponse(),
                new CapturingChain(new IllegalStateException("boom"))));
        assertNull(userContext.get());
    }

}
