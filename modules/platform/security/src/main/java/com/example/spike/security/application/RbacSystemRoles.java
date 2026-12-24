package com.example.spike.security.application;

import java.util.Comparator;
import java.util.List;

import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;

/**
 * Role hệ thống seed từ hiện trạng (lát 2, own-decision theo
 * research RBAC 2026-12-24): admin / modeler / reader / approver
 * / hub-admin, kèm mapping group cũ → role. Mapping giữ đúng bề
 * mặt group cũ vốn mở bằng role phụ theo bề mặt:
 * {@code access-design} chỉ nhận reader ở Design + Inspect (đọc),
 * {@code access-hub-readonly} chỉ ở Hub, {@code access-forms} chỉ
 * ở Work — nhờ vậy differential persona so với gate cũ lệch 0
 * trước khi bật enforce, và RBAC không tự mở thêm bề mặt nào.
 *
 * <p>{@code allowedGroups} của định nghĩa dữ liệu không seed
 * tĩnh tại đây (giá trị do tenant khai): xem
 * {@link RbacSystemRoleSeeder#ensureAllowedGroupMapping} gán
 * reader theo scope {@code resourceType:<key>}.
 */
public final class RbacSystemRoles {

    public static final String ADMIN = "admin";
    public static final String MODELER = "modeler";
    public static final String READER = "reader";
    public static final String APPROVER = "approver";
    public static final String HUB_ADMIN = "hub-admin";
    // Role phụ theo bề mặt cho mapping group cũ: gán ở scope
    // tenant để deny tenant thắng allow khi xung đột (allow gán
    // theo scope bề mặt hẹp hơn sẽ thắng deny tenant, QA D-01).
    public static final String READER_HUB = "reader-hub";
    public static final String READER_DESIGN = "reader-design";
    public static final String READER_WORK = "reader-work";
    public static final String INSPECTOR = "inspector";
    public static final String SLA_MANAGER = "sla-manager";

    /** Một role hệ thống: khoá + định nghĩa published khi seed. */
    public record SystemRole(String roleKey,
                             RoleDefinition definition) {
    }

    /** Mapping group cũ → role hệ thống, có thể thu hẹp bề mặt. */
    public record GroupMapping(String roleKey, String group,
                               Scope scope) {
    }

    private RbacSystemRoles() {
    }

    public static List<SystemRole> roles() {
        return List.of(
                new SystemRole(ADMIN, definition("Quản trị viên",
                        "Toàn quyền mọi bề mặt của tenant",
                        "hub:*:*", "hub:*:*:*", "identity:*:*", "design:*:*",
                        "work:*:*", "inspect:*:*", "governance:*:*",
                        "audit:*:*", "data:*:*", "dashboard:*:*", "sla:*:*")),
                new SystemRole(MODELER, definition("Người thiết kế",
                        "Thiết kế và phát hành mô hình, ứng dụng",
                        "design:*:*")),
                new SystemRole(READER, definition("Người đọc",
                        "Đọc các bề mặt được gán; tham gia công việc "
                                + "ở Work như group access-forms cũ",
                        "hub:access:read", "hub:job:read",
                        "hub:deployment:read", "hub:content:read",
                        "hub:index:read", "hub:identity:read",
                        "hub:log:read", "hub:incident:read",
                        "hub:batch:read", "hub:system:read",
                        "hub:tenant-variable:read",
                        "hub:instance:work:read",
                        "hub:instance:housekeeping:read",
                        "hub:permission:audit:read",
                        "design:workspace:view",
                        "design:app:view", "design:model:view",
                        "work:case:view", "work:case:create",
                        "work:case:update", "work:task:view",
                        "work:task:update", "work:task:complete",
                        "work:task:delete",
                        "work:document:view", "work:document:create",
                        "inspect:instance:view", "data:record:view",
                        "dashboard:dashboard:view")),
                new SystemRole(APPROVER, definition("Người duyệt",
                        "Xử lý và duyệt việc, duyệt phát hành ứng dụng",
                        "work:case:view", "work:case:update",
                        "work:task:view", "work:task:update",
                        "work:task:assign", "work:task:complete",
                        "work:document:view", "work:document:create",
                        "governance:app:view",
                        "governance:app:approve")),
                new SystemRole(HUB_ADMIN, definition("Quản trị Hub",
                        "Vận hành Hub và xem kiểm toán",
                        "hub:*:*", "hub:*:*:*", "audit:log:view",
                        "audit:log:export")),
                new SystemRole(READER_HUB,
                        definition("Người đọc Hub",
                                "Chỉ đọc Hub (access-hub-readonly)",
                                "hub:access:read", "hub:job:read",
                                "hub:deployment:read",
                                "hub:content:read", "hub:index:read",
                                "hub:identity:read", "hub:log:read",
                                "hub:incident:read", "hub:batch:read",
                                "hub:system:read",
                                "hub:tenant-variable:read",
                                "hub:instance:work:read",
                                "hub:instance:housekeeping:read",
                                "hub:permission:audit:read")),
                new SystemRole(READER_DESIGN,
                        definition("Người đọc thiết kế",
                                "Đọc Design + Inspect "
                                        + "(access-design)",
                                "design:workspace:view",
                                "design:app:view", "design:model:view",
                                "inspect:instance:view")),
                new SystemRole(READER_WORK,
                        definition("Người tham gia công việc",
                                "Work như access-forms cũ",
                                "work:case:view", "work:case:create",
                                "work:case:update", "work:task:view",
                                "work:task:update",
                                "work:task:complete",
                                "work:task:delete",
                                "work:document:view",
                                "work:document:create")),
                new SystemRole(SLA_MANAGER,
                        definition("Quản trị SLA",
                                "Xem và quản trị SLA (access-slas)",
                                "sla:*:*")),
                new SystemRole(INSPECTOR,
                        definition("Người kiểm tra",
                                "Inspect đọc/ghi (access-inspect)",
                                "inspect:*:*")));
    }

    public static List<GroupMapping> groupMappings() {
        return List.of(
                mapping(ADMIN, "admin", Scope.tenant()),
                mapping(HUB_ADMIN, "access-hub", Scope.tenant()),
                mapping(HUB_ADMIN, HUB_ADMIN, Scope.tenant()),
                mapping(MODELER, "access-modeling-write",
                        Scope.tenant()),
                mapping(MODELER, MODELER, Scope.tenant()),
                mapping(APPROVER, "approvers", Scope.tenant()),
                mapping(APPROVER, APPROVER, Scope.tenant()),
                mapping(READER, READER, Scope.tenant()),
                // Group cũ chỉ mở đúng bề mặt nó vốn mở, qua role
                // phụ theo bề mặt gán ở scope tenant.
                mapping(READER_HUB, "access-hub-readonly",
                        Scope.tenant()),
                mapping(READER_HUB, "access-identity-admin",
                        Scope.tenant()),
                mapping(READER_DESIGN, "access-design",
                        Scope.tenant()),
                mapping(READER_DESIGN, "access-modeling",
                        Scope.tenant()),
                mapping(READER_WORK, "access-forms",
                        Scope.tenant()),
                mapping(INSPECTOR, "access-inspect",
                        Scope.tenant()),
                mapping(SLA_MANAGER, "access-slas",
                        Scope.tenant()),
                mapping(SLA_MANAGER, SLA_MANAGER,
                        Scope.tenant()));
    }

    private static RoleDefinition definition(String displayName,
                                             String description,
                                             String... permissions) {
        List<Grant> grants = java.util.Arrays.stream(permissions)
                .map(p -> new Grant(p, RbacModels.EFFECT_ALLOW,
                        Scope.tenant()))
                .sorted(Comparator.comparing(Grant::permission))
                .toList();
        return new RoleDefinition(displayName, description, grants);
    }

    private static GroupMapping mapping(String roleKey, String group,
                                        Scope scope) {
        return new GroupMapping(roleKey, group, scope);
    }
}
