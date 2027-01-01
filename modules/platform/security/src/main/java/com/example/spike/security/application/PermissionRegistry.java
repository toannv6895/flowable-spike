package com.example.spike.security.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.example.spike.security.api.PermissionContribution;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.domain.RbacDecisionEngine;

/**
 * Registry permission: catalog nền khai báo tại đây (gồm nguyên
 * văn các permission hub đang enforce) cộng đóng góp của từng
 * module qua {@link PermissionContribution}. Admin không tự chế
 * chuỗi: grant chỉ hợp lệ khi khớp ít nhất một khoá đã đăng ký.
 * Catalog nền là own-decision của lát 1; module chuyển sang tự
 * đăng ký dần ở các lát sau mà không đổi hợp đồng.
 */
@Component
public class PermissionRegistry {

    private static final Pattern SEGMENT =
            Pattern.compile("[a-z][a-z0-9-]*");

    /**
     * Hành động luôn nhạy cảm (own-decision lát 2): quản trị, xoá,
     * xuất dữ liệu, duyệt, phát hành, dựng lại, bổ sung ngược.
     * Permission nhạy cảm kéo theo step-up + duyệt hai người khi
     * publish + SoD động; module đăng ký permission mới với các
     * hành động này tự động được bảo vệ, không cần khai thêm.
     */
    private static final Set<String> SENSITIVE_ACTIONS = Set.of(
            "admin", "delete", "export", "approve", "publish",
            "rebuild", "backfill");

    /** Nhạy cảm tường minh ngoài luật hành động ở trên. */
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "hub:secret:write", "hub:oauth:write",
            "inspect:instance:update", "inspect:variable:update",
            "identity:user:update", "identity:group:update",
            // Data Source registry (ADR-0013): unmasking a
            // sensitive field is sensitive even though the action
            // verb is not in SENSITIVE_ACTIONS.
            "datasource:field:unmask");

    private final List<PermissionDef> permissions;
    private final Map<String, PermissionDef> byKey;

    public PermissionRegistry(
            List<PermissionContribution> contributions) {
        Map<String, PermissionDef> merged = new LinkedHashMap<>();
        for (PermissionDef def : builtInCatalog()) {
            merged.put(def.key(), withSensitivity(def));
        }
        if (contributions != null) {
            for (PermissionContribution contribution : contributions) {
                if (contribution == null
                        || contribution.permissions() == null) {
                    continue;
                }
                for (PermissionDef def : contribution.permissions()) {
                    if (def != null && isConcreteKey(def.key())) {
                        merged.putIfAbsent(def.key(),
                                withSensitivity(def));
                    }
                }
            }
        }
        this.byKey = Map.copyOf(merged);
        this.permissions = merged.values().stream()
                .sorted(Comparator.comparing(PermissionDef::key))
                .toList();
    }

    public List<PermissionDef> permissions() {
        return permissions;
    }

    public boolean isRegistered(String permission) {
        return permission != null && byKey.containsKey(permission);
    }

    /** Định nghĩa của một permission đã đăng ký, nếu có. */
    public java.util.Optional<PermissionDef> find(String permission) {
        return permission == null ? java.util.Optional.empty()
                : java.util.Optional.ofNullable(byKey.get(permission));
    }

    /** Permission cụ thể có nhạy cảm không (chưa đăng ký: false). */
    public boolean isSensitive(String permission) {
        PermissionDef def = permission == null ? null
                : byKey.get(permission);
        return def != null && def.sensitive();
    }

    /**
     * Mẫu grant có chạm permission nhạy cảm nào đã đăng ký không
     * (mẫu wildcard bao phủ cả permission nhạy cảm thì tính là
     * nhạy cảm — fail-closed cho step-up/duyệt hai người).
     */
    public boolean isSensitiveGrant(String pattern) {
        if (pattern == null) {
            return false;
        }
        return permissions.stream().anyMatch(def -> def.sensitive()
                && RbacDecisionEngine.permissionMatches(pattern,
                        def.key()));
    }

    /** Luật nhạy cảm dùng chung cho catalog nền + đóng góp module. */
    public static boolean sensitiveKey(String key) {
        if (key == null) {
            return false;
        }
        if (SENSITIVE_KEYS.contains(key)) {
            return true;
        }
        String[] parts = key.split(":", -1);
        // Hành động là segment cuối: khoá Hub 4 segment
        // (hub:instance:work:delete) cũng nhạy cảm như khoá 3
        // segment; trước lát matrix luật chỉ xét khoá 3 segment
        // nên delete 4 segment lọt khỏi step-up/duyệt hai người.
        return (parts.length == 3 || parts.length == 4)
                && SENSITIVE_ACTIONS.contains(
                        parts[parts.length - 1]);
    }

    private static PermissionDef withSensitivity(PermissionDef def) {
        boolean sensitive = def.sensitive() || sensitiveKey(def.key());
        return sensitive == def.sensitive() ? def
                : new PermissionDef(def.key(), def.description(), true);
    }

    /**
     * Mẫu grant hợp lệ: ba segment, module không phải {@code *},
     * resource/action là segment thường hoặc {@code *}, và mẫu
     * khớp ít nhất một permission đã đăng ký.
     */
    public boolean isGrantablePattern(String pattern) {
        if (pattern == null) {
            return false;
        }
        String[] parts = pattern.split(":", -1);
        if ((parts.length != 3 && parts.length != 4)
                || !SEGMENT.matcher(parts[0]).matches()) {
            return false;
        }
        for (int i = 1; i < parts.length; i++) {
            if (!"*".equals(parts[i])
                    && !SEGMENT.matcher(parts[i]).matches()) {
                return false;
            }
        }
        return permissions.stream().anyMatch(def ->
                RbacDecisionEngine.permissionMatches(pattern, def.key()));
    }

    public static boolean isConcreteKey(String key) {
        if (key == null) {
            return false;
        }
        String[] parts = key.split(":", -1);
        if (parts.length != 3 && parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (!SEGMENT.matcher(part).matches()) {
                return false;
            }
        }
        return true;
    }

    private static List<PermissionDef> builtInCatalog() {
        return List.of(
                // Hub: nguyên văn permission đang enforce hiện tại.
                def("hub:access:read", "Vào Hub (đọc)"),
                def("hub:access:write", "Vận hành Hub (ghi)"),
                def("hub:role:read", "Xem vai trò Hub"),
                def("hub:role:write", "Quản trị vai trò Hub"),
                def("hub:environment:read", "Xem môi trường"),
                def("hub:environment:write", "Quản trị môi trường"),
                def("hub:job:read", "Xem job vận hành"),
                def("hub:job:execute", "Chạy job vận hành"),
                def("hub:job:delete", "Xoá job vận hành"),
                def("hub:job:reschedule", "Đổi lịch job"),
                def("hub:job:retry", "Chạy lại job lỗi"),
                def("hub:job:move", "Chuyển job"),
                def("hub:deployment:delete", "Xoá deployment"),
                def("hub:definition:read", "Xem định nghĩa Hub"),
                def("hub:definition:update", "Sửa định nghĩa Hub"),
                def("hub:instance:work:read", "Xem instance Hub"),
                def("hub:instance:work:suspend",
                        "Tạm dừng instance"),
                def("hub:instance:work:activate",
                        "Kích hoạt instance"),
                def("hub:instance:work:terminate",
                        "Kết thúc instance"),
                def("hub:instance:work:delete", "Xoá instance"),
                def("hub:instance:work:migrate",
                        "Di trú instance"),
                def("hub:instance:housekeeping:read",
                        "Xem dọn dẹp Hub"),
                def("hub:instance:housekeeping:update",
                        "Cấu hình dọn dẹp Hub"),
                def("hub:instance:housekeeping:execute",
                        "Chạy dọn dẹp Hub"),
                def("hub:permission:audit:read",
                        "Xem kiểm toán Hub"),
                def("hub:permission:audit:write",
                        "Quản trị kiểm toán Hub (retention/legal"
                                + " hold/erasure)"),
                def("hub:tenant-variable:read",
                        "Xem biến tenant"),
                def("hub:tenant-variable:write",
                        "Sửa biến tenant"),
                def("hub:incident:read", "Xem sự cố Hub"),
                def("hub:batch:read", "Xem lô Hub"),
                def("hub:system:read", "Xem hệ thống Hub"),
                def("hub:deployment:read", "Xem deployment"),
                def("hub:content:read", "Xem nội dung Hub"),
                def("hub:content:delete", "Xoá nội dung Hub"),
                def("hub:index:read", "Xem trạng thái chỉ mục"),
                def("hub:index:rebuild", "Dựng lại chỉ mục"),
                def("hub:identity:read", "Xem danh tính trong Hub"),
                def("hub:audit:backfill", "Bổ sung audit còn thiếu"),
                def("hub:log:read", "Xem log vận hành"),
                def("hub:oauth:read", "Xem OAuth client"),
                def("hub:oauth:write", "Quản trị OAuth client"),
                def("hub:secret:read", "Xem metadata secret"),
                def("hub:secret:write", "Quản trị secret tenant"),
                // Identity / quản trị vai trò.
                def("identity:role:view", "Xem vai trò và quyền"),
                def("identity:role:admin", "Quản trị vai trò và gán quyền"),
                def("identity:user:view", "Xem người dùng"),
                def("identity:org:view", "Xem cơ cấu tổ chức"),
                def("identity:user:update", "Sửa người dùng"),
                def("identity:group:view", "Xem nhóm"),
                def("identity:group:update", "Sửa nhóm"),
                def("identity:provider:admin", "Quản trị nhà cung cấp danh tính"),
                // Design.
                def("design:workspace:view", "Xem workspace thiết kế"),
                def("design:workspace:create", "Tạo workspace thiết kế"),
                def("design:workspace:update", "Sửa workspace thiết kế"),
                def("design:workspace:delete", "Xoá workspace thiết kế"),
                def("design:app:view", "Xem ứng dụng thiết kế"),
                def("design:app:create", "Tạo ứng dụng thiết kế"),
                def("design:app:update", "Sửa ứng dụng thiết kế"),
                def("design:app:delete", "Xoá ứng dụng thiết kế"),
                def("design:model:view", "Xem mô hình"),
                def("design:event:view", "Xem sự kiện"),
                def("design:event:update", "Sửa sự kiện"),
                def("design:event:delete", "Xoá sự kiện"),
                def("design:channel:view", "Xem kênh"),
                def("design:channel:update", "Sửa kênh"),
                def("design:channel:delete", "Xoá kênh"),
                def("design:model:create", "Tạo mô hình"),
                def("design:model:update", "Sửa mô hình"),
                def("design:model:delete", "Xoá mô hình"),
                def("design:model:publish", "Phát hành mô hình"),
                // Owning-module quan tri (service registry, data
                // object/dictionary, master data): access-design
                // legacy quan tri duoc cac module nay ma khong co
                // quyen sua mo hinh modeling.
                def("design:owning:view", "Xem module quản trị"),
                def("design:owning:update", "Quản trị module"),
                def("design:owning:delete", "Xoá trong module quản trị"),
                def("design:report:view", "Xem trước báo cáo"),
                def("design:report:export", "Xuất/in báo cáo"),
                // Report template render (/api/report-templates):
                // view = preview dữ liệu thật, update = preview
                // nháp với rows mẫu, export = in/xuất file.
                def("report:report:view", "Xem trước báo cáo"),
                def("report:report:update", "Thiết kế báo cáo"),
                def("report:report:export", "Xuất/in báo cáo"),
                // Graph du lieu generic (/api/data-graphs, ADR-0013):
                // publish la hanh dong nhay cam theo luat registry.
                def("datagraph:graph:view", "Xem graph dữ liệu"),
                def("datagraph:graph:create", "Tạo graph dữ liệu"),
                def("datagraph:graph:update",
                        "Sửa node/version graph dữ liệu"),
                def("datagraph:graph:publish",
                        "Phát hành version graph dữ liệu"),
                def("datagraph:node:view-sensitive",
                        "Xem node graph nhạy cảm"),
                // Work.
                def("work:case:view", "Xem hồ sơ"),
                def("work:case:create", "Tạo hồ sơ"),
                def("work:case:update", "Sửa hồ sơ"),
                def("work:case:delete", "Xoá hồ sơ"),
                def("work:task:view", "Xem việc"),
                def("work:task:update", "Sửa việc"),
                def("work:task:assign", "Phân công việc"),
                def("work:task:complete", "Hoàn thành việc"),
                def("work:task:delete", "Xoá việc"),
                def("work:document:view", "Xem tài liệu"),
                def("work:document:create", "Thêm tài liệu"),
                def("work:document:delete", "Xoá tài liệu"),
                // Inspect.
                def("inspect:instance:view", "Xem instance đang chạy"),
                def("inspect:instance:update", "Can thiệp instance"),
                def("inspect:instance:delete", "Xoá instance"),
                def("inspect:variable:update", "Sửa biến instance"),
                // Governance.
                def("governance:app:view", "Xem quản trị ứng dụng"),
                def("governance:app:approve", "Duyệt phát hành ứng dụng"),
                def("governance:policy:view", "Xem chính sách quản trị"),
                def("governance:policy:admin", "Quản trị chính sách"),
                def("governance:git:view", "Xem Git của ứng dụng"),
                def("governance:git:update", "Thao tác Git của ứng dụng"),
                // Audit + dữ liệu + tổng quan.
                def("audit:log:view", "Xem nhật ký kiểm toán"),
                def("audit:log:export", "Xuất nhật ký kiểm toán"),
                def("data:record:view", "Xem bản ghi dữ liệu"),
                def("data:record:create", "Tạo bản ghi dữ liệu"),
                def("data:record:update", "Sửa bản ghi dữ liệu"),
                def("data:record:delete", "Xoá bản ghi dữ liệu"),
                def("data:record:export", "Xuất bản ghi dữ liệu"),
                // Data Source registry (ADR-0013).
                def("datasource:source:view", "Xem nguồn dữ liệu"),
                def("datasource:field:unmask",
                        "Xem giá trị trường nhạy cảm chưa che"),
                def("dashboard:dashboard:view", "Xem tổng quan"),
                def("dashboard:dashboard:create", "Tạo tổng quan"),
                def("dashboard:dashboard:update", "Sửa tổng quan"),
                def("dashboard:dashboard:delete", "Xoá tổng quan"),
                def("sla:sla:view", "Xem SLA"),
                def("sla:sla:update", "Sửa SLA"),
                def("sla:sla:delete", "Xoá SLA"));
    }

    private static PermissionDef def(String key, String description) {
        return new PermissionDef(key, description);
    }
}
