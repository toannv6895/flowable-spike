package com.example.spike.identity.environment;

import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.environment.EnvironmentRegistryService.Snapshot;
import com.example.spike.identity.infrastructure.security.JwtIdentityBridgeFilter;
import com.example.spike.kernel.http.ApiHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Post-authentication environment binding, running after the
 * identity bridge/session filters have replaced the identity
 * headers with claim values: the caller's tenant must be the
 * environment's tenant (no cross-tenant use of a subdomain), the
 * environment role mapping expands IdP groups into platform
 * groups for this environment only, and {@code accessGroups}
 * (when set) gates entry. Public identity paths (login, config,
 * banner, discovery, SAML/SCIM callbacks) pass so sign-in can
 * start; the session they create is bound on every later request.
 */
public class EnvironmentAccessFilter extends OncePerRequestFilter {

    private static final List<String> PUBLIC_PREFIXES = List.of(
            "/api/identity/config",
            "/api/identity/environment/current",
            "/api/identity/login",
            "/api/identity/callback",
            "/api/identity/discovery",
            "/api/identity/logout",
            "/api/identity/front-channel-logout",
            "/api/identity/back-channel-logout",
            "/api/identity/saml/",
            "/api/identity/step-up",
            "/api/identity/sync/event",
            "/scim/v2/",
            "/actuator/health");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Object attribute = request.getAttribute(
                EnvironmentRegistryService.REQUEST_ATTRIBUTE);
        if (!(attribute instanceof Snapshot env)
                || isPublic(request.getRequestURI())) {
            chain.doFilter(request, response);
            return;
        }
        String tenant = request.getHeader(ApiHeaders.TENANT);
        if (tenant != null && !tenant.isBlank()
                && !env.tenantId().equals(tenant.trim())) {
            JwtIdentityBridgeFilter.writeError(response, 403,
                    ErrorCodes.ENV_TENANT_MISMATCH,
                    "Caller tenant does not match this"
                            + " environment");
            return;
        }
        Set<String> groups = parseGroups(
                request.getHeader(ApiHeaders.GROUPS));
        Set<String> mapped = applyRoleMapping(groups,
                env.roleMapping());
        if (!env.accessGroups().isEmpty()
                && env.accessGroups().stream()
                        .noneMatch(mapped::contains)) {
            JwtIdentityBridgeFilter.writeError(response, 403,
                    ErrorCodes.ENV_ACCESS_DENIED,
                    "Caller has no access to this environment");
            return;
        }
        if (mapped.equals(groups)) {
            chain.doFilter(request, response);
            return;
        }
        chain.doFilter(new GroupsWrapper(request,
                String.join(",", mapped)), response);
    }

    static Set<String> applyRoleMapping(Set<String> groups,
            Map<String, List<String>> roleMapping) {
        Set<String> mapped = new LinkedHashSet<>(groups);
        if (roleMapping != null) {
            roleMapping.forEach((source, targets) -> {
                if (groups.contains(source)) {
                    mapped.addAll(targets);
                }
            });
        }
        return mapped;
    }

    static Set<String> parseGroups(String header) {
        Set<String> groups = new LinkedHashSet<>();
        if (header != null) {
            for (String part : header.split(",")) {
                String group = part.trim();
                if (!group.isEmpty()) {
                    groups.add(group);
                }
            }
        }
        return groups;
    }

    private static boolean isPublic(String uri) {
        if (uri == null) {
            return false;
        }
        return PUBLIC_PREFIXES.stream().anyMatch(uri::startsWith);
    }

    /** Request wrapper replacing only the groups header. */
    private static final class GroupsWrapper
            extends HttpServletRequestWrapper {
        private final String groups;

        GroupsWrapper(HttpServletRequest request, String groups) {
            super(request);
            this.groups = groups;
        }

        @Override
        public String getHeader(String name) {
            return ApiHeaders.GROUPS.equalsIgnoreCase(name)
                    ? groups : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return ApiHeaders.GROUPS.equalsIgnoreCase(name)
                    ? Collections.enumeration(List.of(groups))
                    : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Map<String, Boolean> names = new LinkedHashMap<>();
            super.getHeaderNames().asIterator().forEachRemaining(
                    name -> names.put(name, Boolean.TRUE));
            names.put(ApiHeaders.GROUPS, Boolean.TRUE);
            return Collections.enumeration(
                    new ArrayList<>(names.keySet()));
        }
    }
}
