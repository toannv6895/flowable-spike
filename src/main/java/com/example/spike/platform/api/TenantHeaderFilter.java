package com.example.spike.platform.api;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

import com.example.spike.serviceregistry.api.ApiHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * One tenant-header contract for every module (wave1b adv-2,
 * style guide 7.4 fail-closed): {@code X-Tenant} is canonical and
 * {@code X-Tenant-Id} is an accepted alias. Either header alone
 * names the tenant; both present must agree, otherwise the
 * request is rejected 400 instead of silently running in the
 * default (or the other) tenant. The resolved value is exposed
 * under both names so modules reading either spelling (Hub reads
 * {@code X-Tenant}, Org/Assignment also read the alias) see the
 * same tenant. No header at all keeps the existing default-tenant
 * behaviour for internal/system callers.
 *
 * <p>Runs after the security chain (order &gt; -100), so in OIDC
 * mode the session/JWT-bridged {@code X-Tenant} is already in
 * place: a client alias naming a different tenant then conflicts
 * and is rejected instead of escaping the session tenant.
 */
@Component
@Order(100)
public class TenantHeaderFilter extends OncePerRequestFilter {

    public static final String ERR_TENANT_HEADER_CONFLICT =
            "TENANT_HEADER_CONFLICT";
    static final String CONFLICT_MESSAGE =
            "Conflicting tenant headers; send only one tenant";

    /** Resolved tenant, or {@code null} when neither header is
     * present. Throws on conflicting non-blank values. */
    public static String resolve(String tenant, String tenantId) {
        String canonical = blankToNull(tenant);
        String alias = blankToNull(tenantId);
        if (canonical != null && alias != null
                && !canonical.equals(alias)) {
            throw new TenantHeaderConflictException();
        }
        return canonical != null ? canonical : alias;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Both tenant headers present with different values. */
    public static class TenantHeaderConflictException
            extends RuntimeException {
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String resolved;
        try {
            resolved = resolve(request.getHeader(ApiHeaders.TENANT),
                    request.getHeader(ApiHeaders.TENANT_ALIAS));
        } catch (TenantHeaderConflictException e) {
            // Write bytes with an exact Content-Length and commit:
            // a buffered Writer body left uncommitted lets the
            // container error valve stamp its own (longer)
            // Content-Length over this shorter body, and strict
            // clients then fail with IncompleteRead instead of
            // reading the 400 contract (wave1b adv-2 retest).
            byte[] body = ("{\"errorCode\":\""
                    + ERR_TENANT_HEADER_CONFLICT
                    + "\",\"message\":\"" + CONFLICT_MESSAGE + "\"}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.setContentLength(body.length);
            response.getOutputStream().write(body);
            response.flushBuffer();
            return;
        }
        if (resolved == null) {
            chain.doFilter(request, response);
            return;
        }
        chain.doFilter(new TenantRequest(request, resolved), response);
    }

    /** Exposes the resolved tenant under both header names. */
    private static final class TenantRequest
            extends HttpServletRequestWrapper {

        private final String tenant;

        TenantRequest(HttpServletRequest request, String tenant) {
            super(request);
            this.tenant = tenant;
        }

        private boolean isTenantHeader(String name) {
            return ApiHeaders.TENANT.equalsIgnoreCase(name)
                    || ApiHeaders.TENANT_ALIAS.equalsIgnoreCase(name);
        }

        @Override
        public String getHeader(String name) {
            return isTenantHeader(name) ? tenant
                    : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return isTenantHeader(name)
                    ? Collections.enumeration(Set.of(tenant))
                    : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Set<String> names = new LinkedHashSet<>();
            names.add(ApiHeaders.TENANT);
            names.add(ApiHeaders.TENANT_ALIAS);
            Enumeration<String> original = super.getHeaderNames();
            while (original != null && original.hasMoreElements()) {
                String name = original.nextElement();
                if (!isTenantHeader(name)) {
                    names.add(name);
                }
            }
            return Collections.enumeration(names);
        }
    }
}
