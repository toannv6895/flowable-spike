package com.example.spike.security.application;

import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.domain.RbacDecisionEngine;

/**
 * Cổng RBAC nối vào bề mặt thật (lát 2): mỗi yêu cầu qua cổng
 * Hub/Design/Work/Inspect đều chạy shadow differential (ghi
 * {@code rbac_shadow_decision} kể cả khi khớp) và, khi cờ enforce
 * của bề mặt bật, quyết định RBAC là hiệu lực: grant allow mở
 * được bề mặt kể cả khi group legacy chưa đủ (interceptor bổ
 * sung group legacy tương đương cho cổng module sở hữu), grant
 * deny đóng được bề mặt kể cả khi group legacy đủ. Seed mapping
 * group cũ giữ nguyên quyền persona legacy nên differential
 * persona lệch 0. Lỗi seed/decide khi enforce bật là deny
 * fail-closed; danh tính thiếu user luôn deny ở cổng này.
 *
 * <p>Thứ tự bật theo cấu hình {@code spike.rbac.enforce.hub|
 * design|work|inspect} (mặc định bật cả bốn sau differential
 * persona lệch 0 ở test; tắt một bề mặt quay về shadow thuần của
 * bề mặt đó, không ảnh hưởng bề mặt khác).
 */
@Component
public class RbacSurfaceGate {

    private static final Logger LOG =
            LoggerFactory.getLogger(RbacSurfaceGate.class);

    /** Permission cổng theo bề mặt + đọc/ghi. */
    public static String permissionFor(RbacSurface surface,
                                       boolean write) {
        return switch (surface) {
            case HUB -> write ? "hub:access:write"
                    : "hub:access:read";
            case DESIGN -> write ? "design:model:update"
                    : "design:model:view";
            case WORK -> write ? "work:task:update"
                    : "work:task:view";
            case INSPECT -> write ? "inspect:instance:update"
                    : "inspect:instance:view";
        };
    }

    /**
     * Permission cổng theo endpoint thật (QA D-01/D-03): grant
     * allow/deny đúng permission của endpoint mới mở/đóng được
     * endpoint đó, ví dụ {@code hub:job:read} cho danh sách job,
     * {@code hub:index:rebuild} cho rebuild,
     * {@code design:model:publish} cho direct deploy (F-01),
     * {@code inspect:instance:delete} cho xoá instance. Endpoint
     * chưa liệt kê dùng permission bề mặt đọc/ghi.
     */
    public static String permissionForPath(RbacSurface surface,
                                           String path,
                                           String method) {
        boolean write = !("GET".equals(method)
                || "HEAD".equals(method)
                || "OPTIONS".equals(method));
        String p = path == null ? "" : path;
        return switch (surface) {
            case HUB -> hubPermission(p, write);
            case DESIGN -> {
                if (p.contains("/record-templates")) {
                    // Marketplace có permission riêng: grant
                    // template-viewer/designer/admin mở đúng
                    // endpoint mẫu, không cần design:model:*.
                    if (p.endsWith("/preview")
                            && !p.contains("/rollback/")) {
                        yield "marketplace:template:preview";
                    }
                    if (p.contains("/install")
                            && !p.endsWith("/installs")) {
                        yield "marketplace:template:install";
                    }
                    if (p.contains("/rollback")) {
                        yield "marketplace:template:install";
                    }
                    if (p.endsWith("/installs")) {
                        yield "marketplace:template:preview";
                    }
                    yield "marketplace:template:view";
                }
                if (write && (p.contains("/deploy")
                        || p.contains("/publish")
                        || p.contains("/package/"))) {
                    yield "design:model:publish";
                }
                if ("DELETE".equals(method)) {
                    yield "design:model:delete";
                }
                yield write ? "design:model:update"
                        : "design:model:view";
            }
            case WORK -> {
                if ("DELETE".equals(method)) {
                    yield "work:task:delete";
                }
                yield write ? "work:task:update" : "work:task:view";
            }
            case INSPECT -> {
                if ("DELETE".equals(method)) {
                    yield "inspect:instance:delete";
                }
                yield write ? "inspect:instance:update"
                        : "inspect:instance:view";
            }
        };
    }

    private static String hubPermission(String p, boolean write) {
        // Đường nhạy cảm/query tường minh trước luật contains
        // chung: rebuild/backfill audit không rơi vào audit:read,
        // app-logs/search/panels không rơi vào access chung.
        if (p.contains("/audit-index/rebuild")) {
            return "hub:index:rebuild";
        }
        if (p.contains("/audit-backfill")) {
            return "hub:audit:backfill";
        }
        if (p.contains("/audit-index")) {
            return "hub:index:read";
        }
        if (p.contains("/app-logs")) {
            return "hub:log:read";
        }
        if (p.contains("/panels/sla-audit")) {
            // Panel kiểm toán SLA lộ dữ liệu SLA: cần quyền SLA,
            // hub-readonly không có thì không xem được.
            return "sla:sla:view";
        }
        if (p.endsWith("/search") || p.contains("/panels/")) {
            return "hub:access:read";
        }
        if (p.contains("/domain-events")) {
            return "hub:incident:read";
        }
        if (p.contains("/indexes/rebuild")
                || p.contains("/indexes/purge")) {
            return "hub:index:rebuild";
        }
        if (p.contains("/indexes")) {
            return "hub:index:read";
        }
        if (p.contains("/housekeeping")) {
            if (p.contains("/execute") || p.endsWith("/run")) {
                return "hub:instance:housekeeping:execute";
            }
            return write ? "hub:instance:housekeeping:update"
                    : "hub:instance:housekeeping:read";
        }
        if (p.contains("/jobs")) {
            return write ? "hub:job:execute" : "hub:job:read";
        }
        if (p.contains("/instances")) {
            if (p.contains("/migration")) {
                return "hub:instance:work:migrate";
            }
            return write ? "hub:access:write"
                    : "hub:instance:work:read";
        }
        if (p.contains("/deployments")
                || p.contains("/definitions")) {
            return write ? "hub:deployment:delete"
                    : "hub:deployment:read";
        }
        if (p.contains("/content-items")) {
            return write ? "hub:content:delete"
                    : "hub:content:read";
        }
        if (p.contains("/secrets")) {
            return write ? "hub:secret:write" : "hub:secret:read";
        }
        if (p.contains("/oauth")) {
            return write ? "hub:oauth:write" : "hub:oauth:read";
        }
        if (p.contains("/tenant-variables")) {
            return write ? "hub:tenant-variable:write"
                    : "hub:tenant-variable:read";
        }
        if (p.contains("/roles")) {
            return write ? "hub:role:write" : "hub:role:read";
        }
        if (p.contains("/environment")) {
            return write ? "hub:environment:write"
                    : "hub:environment:read";
        }
        if (p.contains("/identity")) {
            return "hub:identity:read";
        }
        if (p.contains("/audit")) {
            // Retention/legal-hold/erasure writes are not reads:
            // readonly must not reach them (FIX-QA L42).
            return write ? "hub:permission:audit:write"
                    : "hub:permission:audit:read";
        }
        if (p.contains("/logs")) {
            return "hub:log:read";
        }
        if (p.contains("/incidents")) {
            return "hub:incident:read";
        }
        if (p.contains("/batches")) {
            return "hub:batch:read";
        }
        if (p.contains("/system")) {
            return "hub:system:read";
        }
        return write ? "hub:access:write" : "hub:access:read";
    }

    /**
     * Quyết định gate cũ suy từ group, đúng luật các cổng hiện tại
     * (HubAccessControl / ModelingAccessControl /
     * FormAccessControl+WorkController / InspectAccessControl).
     * Danh tính rỗng (không user, không group) luôn bị gate cũ
     * chặn ở cả bốn bề mặt.
     */
    public static boolean legacyAllowed(RbacSurface surface,
                                        boolean write, String userId,
                                        Set<String> groups) {
        Set<String> caller = groups == null ? Set.of() : groups;
        boolean named = userId != null && !userId.isBlank();
        return switch (surface) {
            case HUB -> hubLegacy(write, caller);
            case DESIGN -> write
                    ? caller.contains("access-modeling-write")
                            || caller.contains("admin")
                    : caller.contains("access-design")
                            || caller.contains("access-modeling")
                            || caller.contains(
                                    "access-modeling-write")
                            || caller.contains("admin");
            case WORK -> named && (caller.contains("access-forms")
                    || caller.contains("admin"));
            case INSPECT -> write
                    ? caller.contains("access-inspect")
                            || caller.contains("admin")
                    : caller.contains("access-inspect")
                            || caller.contains("admin");
        };
    }

    /**
     * Gate cũ của API owning-module quản trị (service registry,
     * data object/dictionary, master data — ManagementAccessControl:
     * access-design / access-modeling-write / admin cho cả đọc và
     * ghi). Đây là đường direct API của carry-over F-01.
     */
    public static boolean legacyOwningAllowed(Set<String> groups) {
        Set<String> caller = groups == null ? Set.of() : groups;
        return caller.contains("access-design")
                || caller.contains("access-modeling-write")
                || caller.contains("admin");
    }

    private static boolean hubLegacy(boolean write,
                                     Set<String> groups) {
        if (groups.contains("admin")
                || groups.contains("access-hub")) {
            return true;
        }
        if (!write && groups.contains("access-hub-readonly")) {
            return true;
        }
        // Permission mịn hub:* mang trong group: đọc thì mọi
        // permission mịn đều mở đọc area của nó; ghi cần action
        // khác read.
        return groups.stream().anyMatch(g -> g != null
                && g.startsWith("hub:") && g.length() > 4
                && (!write || !g.endsWith(":read")));
    }

    /** Kết quả cổng: quyết định cũ, RBAC, khớp/lệch và hiệu lực. */
    public record GateResult(RbacSurface surface, String permission,
                             boolean legacyAllowed,
                             boolean rbacAllowed, boolean matched,
                             boolean enforceEnabled,
                             boolean effectiveAllowed,
                             boolean denyGrant) {
    }

    private final RbacAccess access;
    private final RbacSystemRoleSeeder seeder;
    private final boolean enforceHub;
    private final boolean enforceDesign;
    private final boolean enforceWork;
    private final boolean enforceInspect;

    public RbacSurfaceGate(RbacAccess access,
                           RbacSystemRoleSeeder seeder,
                           @Value("${spike.rbac.enforce.hub:true}")
                           boolean enforceHub,
                           @Value("${spike.rbac.enforce.design:true}")
                           boolean enforceDesign,
                           @Value("${spike.rbac.enforce.work:true}")
                           boolean enforceWork,
                           @Value("${spike.rbac.enforce.inspect:true}")
                           boolean enforceInspect) {
        this.access = access;
        this.seeder = seeder;
        this.enforceHub = enforceHub;
        this.enforceDesign = enforceDesign;
        this.enforceWork = enforceWork;
        this.enforceInspect = enforceInspect;
    }

    public boolean enforceEnabled(RbacSurface surface) {
        return switch (surface) {
            case HUB -> enforceHub;
            case DESIGN -> enforceDesign;
            case WORK -> enforceWork;
            case INSPECT -> enforceInspect;
        };
    }

    /**
     * Chạy một yêu cầu qua cổng: seed hệ thống cho tenant (lười,
     * idempotent), quyết định RBAC trên scope bề mặt, ghi shadow
     * differential, rồi áp enforce của bề mặt. Lỗi seed/decide khi
     * enforce bật là deny fail-closed; khi tắt chỉ ghi log và giữ
     * hiệu lực gate cũ.
     */
    public GateResult check(RbacSurface surface, String permission,
                            boolean legacyAllowed, String tenantId,
                            String userId, Set<String> groups) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId.trim();
        Set<String> caller = groups == null ? Set.of() : groups;
        boolean enforce = enforceEnabled(surface);
        boolean failed = false;
        boolean rbacAllowed = false;
        String reason = "no-matching-grant";
        // Thiếu user là deny fail-closed kể cả khi có group
        // (QA D-05): group header lọt mà không có danh tính
        // không qua được cổng vận hành/thiết kế/công việc/kiểm tra.
        String subject = userId != null && !userId.isBlank()
                ? userId.trim() : null;
        if (subject == null) {
            reason = "empty-identity";
        } else {
            try {
                seeder.ensureSeeded(tenant);
                // Hanh dong nhay cam di cong decideSensitive cua
                // lat 2 cung hoa (SoD dong); counterpart chua biet
                // o cong be mat chung nen truyen null.
                Decision decision = access.isSensitive(permission)
                        ? access.decideSensitive(tenant, subject,
                                caller, permission,
                                List.of(surface.scope()), null)
                        : access.decide(tenant, subject, caller,
                                permission,
                                List.of(surface.scope()));
                reason = decision.reason();
                rbacAllowed = decision.allowed()
                        || !"deny-grant".equals(reason)
                                && directPermissionGroup(caller,
                                        permission);
                if (rbacAllowed && !decision.allowed()) {
                    reason = "direct-permission-group";
                }
            } catch (RuntimeException e) {
                failed = true;
                rbacAllowed = false;
                reason = "rbac-error";
                LOG.warn("RBAC gate failed surface={} tenant={} "
                        + "permission={} enforce={}", surface, tenant,
                        permission, enforce, e);
            }
        }
        access.recordDecision(tenant, subject, permission,
                legacyAllowed, rbacAllowed, reason);
        boolean effective = enforce
                ? rbacAllowed && !failed
                : legacyAllowed;
        return new GateResult(surface, permission, legacyAllowed,
                rbacAllowed, rbacAllowed == legacyAllowed, enforce,
                effective, "deny-grant".equals(reason));
    }

    /**
     * Permission mang thẳng trong group (custom role Hub mịn
     * {@code hub:<area>:<type>:<action>}, mẫu ba segment, hoặc
     * chính permission cổng) vẫn có hiệu lực như gate cũ — trừ
     * khi có deny tường minh thắng trong engine.
     */
    static boolean directPermissionGroup(Set<String> groups,
                                         String permission) {
        for (String group : groups) {
            if (group == null) {
                continue;
            }
            if (RbacDecisionEngine.permissionMatches(group,
                    permission)) {
                return true;
            }
            if ("hub:access:read".equals(permission)
                    && group.startsWith("hub:")
                    && group.length() > 4) {
                return true;
            }
            if ("hub:access:write".equals(permission)
                    && group.startsWith("hub:")
                    && !group.endsWith(":read")) {
                return true;
            }
        }
        return false;
    }
}
