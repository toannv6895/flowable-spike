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
    // Role phụ lát ẩn-theo-quyền 2026-12-24: role RIÊNG (không
    // sửa định nghĩa role cũ) để tenant đã seed vẫn nhận được —
    // seeder không ghi đè role đã tồn tại, nhưng tạo role mới và
    // bổ sung mapping group còn thiếu.
    public static final String IDENTITY_ADMIN = "identity-admin";
    public static final String EVENT_MANAGER = "event-manager";
    public static final String CHANNEL_MANAGER = "channel-manager";
    public static final String DASHBOARD_USER = "dashboard-user";
    public static final String DASHBOARD_READER =
            "dashboard-reader";
    public static final String DATA_RECORD_USER =
            "data-record-user";
    public static final String DATA_RECORD_READER =
            "data-record-reader";
    public static final String DOCUMENT_USER = "document-user";
    public static final String DIRECTORY_READER =
            "directory-reader";
    public static final String ORG_READER = "org-reader";
    public static final String SCHEDULE_MANAGER = "schedule-manager";
    public static final String VIEWER = "viewer";
    // Marketplace mẫu có sẵn (2026-12-25): role RIÊNG để tenant đã
    // seed vẫn nhận permission mới qua mapping group cũ.
    public static final String TEMPLATE_ADMIN = "template-admin";
    public static final String TEMPLATE_DESIGNER =
            "template-designer";
    public static final String TEMPLATE_VIEWER = "template-viewer";
    public static final String OWNING_MANAGER = "owning-manager";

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
                        "audit:*:*", "data:*:*", "dashboard:*:*", "sla:*:*",
                        "report:*:*", "allocation:*:*",
                        "datagraph:*:*", "schedule:*:*",
                        "ledger:*:*", "marketplace:*:*")),
                new SystemRole(MODELER, definition("Người thiết kế",
                        "Thiết kế và phát hành mô hình, ứng dụng",
                        "design:*:*", "report:*:*", "datagraph:*:*")),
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
                        "design:report:view", "report:report:view",
                        "datagraph:graph:view",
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
                        "audit:log:export", "sla:sla:view")),
                new SystemRole(READER_HUB,
                        definition("Người đọc Hub",
                                "Chỉ đọc Hub (access-hub-readonly)",
                                "hub:access:read", "hub:job:read",
                                "hub:deployment:read",
                                "hub:content:read",
                                "hub:identity:read", "hub:log:read",
                                "hub:incident:read", "hub:batch:read",
                                "hub:system:read",
                                "hub:tenant-variable:read",
                                "hub:instance:work:read",
                                "hub:instance:housekeeping:read",
                                "hub:permission:audit:read")),
                new SystemRole(READER_DESIGN,
                        definition("Người đọc thiết kế",
                                "Chỉ đọc Design (access-design)",
                                "design:workspace:view",
                                "design:app:view",
                                "design:model:view",
                                "datagraph:graph:view")),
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
                new SystemRole(SCHEDULE_MANAGER,
                        definition("Quản trị lịch trình",
                                "Xem và quản trị lịch trình/lịch giờ làm việc (access-schedules)",
                                "schedule:*:*")),
                new SystemRole(INSPECTOR,
                        definition("Người kiểm tra",
                                "Inspect đọc/ghi (access-inspect)",
                                "inspect:*:*")),
                new SystemRole(IDENTITY_ADMIN,
                        definition("Quản trị danh tính",
                                "IdP/org admin "
                                        + "(access-identity-admin)",
                                "identity:provider:admin",
                                "identity:user:view",
                                "identity:user:update",
                                "identity:group:view",
                                "identity:group:update",
                                "identity:role:view",
                                "identity:org:view",
                                "hub:permission:audit:write",
                                "audit:log:export")),
                new SystemRole(EVENT_MANAGER,
                        definition("Quản trị sự kiện",
                                "Event/mapping/runtime "
                                        + "(access-events)",
                                "design:event:view",
                                "design:event:update",
                                "design:event:delete")),
                new SystemRole(CHANNEL_MANAGER,
                        definition("Quản trị kênh",
                                "Channel (access-channels)",
                                "design:channel:view",
                                "design:channel:update",
                                "design:channel:delete")),
                new SystemRole(DASHBOARD_USER,
                        definition("Người dùng tổng quan",
                                "Dashboard cá nhân/chia sẻ như "
                                        + "gate cũ (mọi group thật)",
                                "dashboard:dashboard:view",
                                "dashboard:dashboard:create",
                                "dashboard:dashboard:update",
                                "dashboard:dashboard:delete")),
                new SystemRole(DASHBOARD_READER,
                        definition("Người đọc tổng quan",
                                "Chỉ xem dashboard (readonly)",
                                "dashboard:dashboard:view")),
                new SystemRole(DATA_RECORD_USER,
                        definition("Người dùng bản ghi",
                                "Bản ghi + xuất như access-forms "
                                        + "cũ; ABAC dữ liệu vẫn áp",
                                "data:record:view",
                                "data:record:create",
                                "data:record:update",
                                "data:record:delete",
                                "data:record:export")),
                new SystemRole(DATA_RECORD_READER,
                        definition("Người đọc bản ghi",
                                "Chỉ xem bản ghi, không xuất",
                                "data:record:view")),
                new SystemRole(DOCUMENT_USER,
                        definition("Người dùng tài liệu",
                                "Tài liệu như access-forms cũ; "
                                        + "ACL từng mục vẫn áp",
                                "work:document:view",
                                "work:document:create",
                                "work:document:delete")),
                new SystemRole(DIRECTORY_READER,
                        definition("Người đọc danh bạ",
                                "Danh bạ user/group như "
                                        + "access-forms cũ",
                                "identity:user:view",
                                "identity:group:view",
                                "identity:org:view")),
                new SystemRole(TEMPLATE_ADMIN, definition(
                        "Quản trị mẫu có sẵn",
                        "Xem, xem trước, cài/nâng cấp/hoàn tác mẫu",
                        "marketplace:template:view",
                        "marketplace:template:preview",
                        "marketplace:template:install")),
                new SystemRole(TEMPLATE_DESIGNER, definition(
                        "Thiết kế mẫu có sẵn",
                        "Xem và xem trước mẫu, không cài",
                        "marketplace:template:view",
                        "marketplace:template:preview")),
                new SystemRole(TEMPLATE_VIEWER, definition(
                        "Người xem mẫu có sẵn",
                        "Chỉ xem danh mục mẫu",
                        "marketplace:template:view")),
                new SystemRole(ORG_READER,
                        definition("Người đọc tổ chức",
                                "Chỉ xem cơ cấu tổ chức",
                                "identity:org:view")),
                new SystemRole(OWNING_MANAGER,
                        definition("Quản trị module",
                                "Service/data/dictionary/master-data "
                                        + "như access-design cũ",
                                "design:owning:view",
                                "design:owning:update",
                                "design:owning:delete")),
                new SystemRole(VIEWER,
                        definition("Người xem (chỉ đọc)",
                                "Chỉ xem nghiệp vụ; không tạo/sửa/xoá"
                                        + "/hoàn thành/xuất",
                                "dashboard:dashboard:view",
                                "data:record:view",
                                "identity:org:view",
                                "report:report:view",
                                "work:case:view",
                                "work:document:view",
                                "work:task:view")));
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
                        Scope.tenant()),
                mapping(SCHEDULE_MANAGER, "access-schedules",
                        Scope.tenant()),
                mapping(SCHEDULE_MANAGER, SCHEDULE_MANAGER,
                        Scope.tenant()),
                // Lát ẩn-theo-quyền: mapping group cũ cho các API
                // ngoài tiền tố bề mặt (search/dashboard/records/
                // identity-admin/event/channel/org/directory).
                mapping(IDENTITY_ADMIN, "access-identity-admin",
                        Scope.tenant()),
                mapping(EVENT_MANAGER, "access-events",
                        Scope.tenant()),
                mapping(CHANNEL_MANAGER, "access-channels",
                        Scope.tenant()),
                mapping(DASHBOARD_USER, "approvers",
                        Scope.tenant()),
                mapping(DASHBOARD_USER, "access-forms",
                        Scope.tenant()),
                mapping(DATA_RECORD_USER, "access-forms",
                        Scope.tenant()),
                mapping(DATA_RECORD_USER, "approvers",
                        Scope.tenant()),
                mapping(DATA_RECORD_USER,
                        "access-modeling-write", Scope.tenant()),
                mapping(DATA_RECORD_READER, "access-design",
                        Scope.tenant()),
                mapping(DOCUMENT_USER, "access-forms",
                        Scope.tenant()),
                mapping(DIRECTORY_READER, "access-forms",
                        Scope.tenant()),
                mapping(DIRECTORY_READER,
                        "access-modeling-write", Scope.tenant()),
                mapping(ORG_READER, "access-forms",
                        Scope.tenant()),
                mapping(ORG_READER, "access-design",
                        Scope.tenant()),
                mapping(ORG_READER, "access-modeling-write",
                        Scope.tenant()),
                mapping(ORG_READER, "approvers", Scope.tenant()),
                mapping(ORG_READER, "access-inspect",
                        Scope.tenant()),
                mapping(ORG_READER, "access-hub", Scope.tenant()),
                mapping(ORG_READER, "access-hub-readonly",
                        Scope.tenant()),
                mapping(ORG_READER, "access-slas",
                        Scope.tenant()),
                // Group riêng, không gộp vào access-forms cũ.
                mapping(OWNING_MANAGER, "access-design",
                        Scope.tenant()),
                mapping(VIEWER, "access-viewer", Scope.tenant()),
                mapping(VIEWER, VIEWER, Scope.tenant()),
                mapping(TEMPLATE_ADMIN, "admin", Scope.tenant()),
                // Không map group literal "designer": claim group
                // đó không canonical trong directory nên bị bỏ qua
                // khi decide (chống claim giả); designer thật dùng
                // access-modeling-write.
                mapping(TEMPLATE_DESIGNER, "access-modeling-write",
                        Scope.tenant()),
                mapping(TEMPLATE_VIEWER, "access-design",
                        Scope.tenant()),
                mapping(TEMPLATE_VIEWER, "access-modeling",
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
