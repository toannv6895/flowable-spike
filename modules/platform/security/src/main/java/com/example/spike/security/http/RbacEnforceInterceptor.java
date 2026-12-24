package com.example.spike.security.http;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.example.spike.web.api.HeaderIdentity;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.security.application.RbacSurface;
import com.example.spike.security.application.RbacSurfaceGate;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Nối cổng RBAC vào mọi direct API của Hub/Design/Work/Inspect
 * (lát 2, đóng carry-over F-01 + QA D-01/D-05): interceptor chạy
 * trước controller ở cả container thật lẫn MockMvc. Enforce bật
 * thì quyết định RBAC là hiệu lực — deny chặn 403 kể cả group
 * legacy đủ, allow mở bề mặt kể cả group legacy thiếu bằng cách
 * bổ sung group legacy tương đương vào request attribute để
 * cổng module sở hữu (Hub/Design/Work/Inspect/management) nhận
 * diện; shadow differential ghi mọi yêu cầu qua cổng. Thiếu
 * user là 403 fail-closed (Work giữ 401 của controller).
 *
 * <p>{@code /api/rbac/**} giữ cổng quản trị vai trò riêng;
 * {@code /api/design/governance/**} giữ enforce app-role riêng
 * của governance, không xét lại tại đây.
 */
@Component
public class RbacEnforceInterceptor implements HandlerInterceptor {

    static final String ERR_FORBIDDEN = "RBAC_FORBIDDEN";
    static final String FORBIDDEN_MESSAGE =
            "Không có quyền truy cập bề mặt này";

    private record Route(RbacSurface surface, String permission,
                         boolean legacyAllowed,
                         String augmentedGroup) {
    }

    private final RbacSurfaceGate gate;
    private AuditTrail auditTrail;

    /** Audit deny vào audit chính, tuỳ chọn ở unit test. */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    public RbacEnforceInterceptor(RbacSurfaceGate gate) {
        this.gate = gate;
    }

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {
        String path = request.getRequestURI();
        String method = request.getMethod();
        String user = request.getHeader("X-User");
        Set<String> groups = parseGroups(
                request.getHeader("X-Groups"));
        Route route = route(path, method, user, groups);
        if (route == null) {
            return true;
        }
        var result = gate.check(route.surface(), route.permission(),
                route.legacyAllowed(),
                request.getHeader("X-Tenant"), user, groups);
        if (!result.enforceEnabled()) {
            return true;
        }
        if (result.effectiveAllowed()) {
            if (!route.legacyAllowed()
                    && route.augmentedGroup() != null) {
                request.setAttribute(
                        HeaderIdentity.RBAC_AUGMENTED_GROUPS_ATTRIBUTE,
                        Set.of(route.augmentedGroup()));
            }
            return true;
        }
        // Work thiếu user giữ contract 401 của controller.
        if (route.surface() == RbacSurface.WORK
                && (user == null || user.isBlank())) {
            return true;
        }
        auditDeny(request, route, user, path, method);
        byte[] body = ("{\"errorCode\":\"" + ERR_FORBIDDEN
                + "\",\"message\":\"" + FORBIDDEN_MESSAGE + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
        return false;
    }

    private void auditDeny(HttpServletRequest request, Route route,
                           String user, String path, String method) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(
                    request.getHeader("X-Tenant"),
                    AuditDefaults.AUTHORITY, "rbac.deny", user,
                    "permission", route.permission(),
                    AuditDefaults.DENIED,
                    method + " " + path + " surface="
                            + route.surface())
                    .withContext(AuditTrail.Context.of("security",
                            route.surface().name().toLowerCase())
                            .withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit không phá quyết định deny.
        }
    }

    /** Ánh xạ đường API → bề mặt + permission + gate cũ + group bổ sung. */
    static Route route(String path, String method, String user,
                       Set<String> groups) {
        if (path == null) {
            return null;
        }
        boolean write = !("GET".equals(method)
                || "HEAD".equals(method)
                || "OPTIONS".equals(method));
        if (under(path, "/api/hub")) {
            return surface(RbacSurface.HUB, path, method, user,
                    groups, "access-hub");
        }
        if (under(path, "/api/audit")) {
            boolean legacy = groups.contains("admin")
                    || groups.contains("access-hub")
                    || groups.contains("access-hub-readonly")
                    || groups.contains("access-identity-admin");
            return new Route(RbacSurface.HUB,
                    "hub:permission:audit:read", legacy,
                    "access-hub");
        }
        if (under(path, "/api/design/governance")) {
            return null;
        }
        if (under(path, "/api/design")
                || under(path, "/api/modeling")) {
            return surface(RbacSurface.DESIGN, path, method, user,
                    groups, write ? "access-modeling-write"
                            : "access-design");
        }
        if (under(path, "/api/service-registry")
                || under(path, "/api/data-objects")
                || under(path, "/api/data-dictionary")
                || under(path, "/api/master-data")) {
            // Owning-module quản trị (F-01): gate cũ cùng một
            // tập group cho đọc/ghi, permission cổng là view.
            return new Route(RbacSurface.DESIGN,
                    "design:model:view",
                    RbacSurfaceGate.legacyOwningAllowed(groups),
                    "access-design");
        }
        if (under(path, "/api/work") || under(path, "/api/forms")
                || under(path, "/api/pages")) {
            return surface(RbacSurface.WORK, path, method, user,
                    groups, "access-forms");
        }
        if (under(path, "/api/sla")) {
            // SLA là bề mặt riêng theo permission sla:sla:*;
            // group legacy access-slas/admin giữ nguyên hiệu lực,
            // RBAC allow thì bổ sung group để cổng module SLA
            // (SlaAccessControl) nhận diện.
            boolean legacy = groups.contains("admin")
                    || groups.contains("access-slas");
            String permission = "DELETE".equals(method)
                    ? "sla:sla:delete"
                    : write ? "sla:sla:update" : "sla:sla:view";
            return new Route(RbacSurface.WORK, permission, legacy,
                    "access-slas");
        }
        if (under(path, "/api/inspect")) {
            return surface(RbacSurface.INSPECT, path, method, user,
                    groups, "access-inspect");
        }
        return null;
    }

    private static Route surface(RbacSurface surface, String path,
                                 String method, String user,
                                 Set<String> groups,
                                 String augmentedGroup) {
        boolean write = !("GET".equals(method)
                || "HEAD".equals(method)
                || "OPTIONS".equals(method));
        return new Route(surface,
                RbacSurfaceGate.permissionForPath(surface, path,
                        method),
                RbacSurfaceGate.legacyAllowed(surface, write, user,
                        groups),
                augmentedGroup);
    }

    private static boolean under(String path, String prefix) {
        return path.equals(prefix)
                || path.startsWith(prefix + "/");
    }

    static Set<String> parseGroups(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(",")).map(String::trim)
                .filter(g -> !g.isEmpty())
                .collect(Collectors.toCollection(
                        LinkedHashSet::new));
    }
}
