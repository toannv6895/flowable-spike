package com.example.spike.security.api;

import java.util.List;
import java.util.Map;

/**
 * Cổng cấp quyền bề mặt (RBAC) cho group của gói template khi cài
 * (HR fix A 2026-12-24): gói khai báo tường minh trong
 * {@code surface-access.json} group nào cần permission bề mặt nào
 * để vào được Work/bản ghi/báo cáo; cài template là thao tác của
 * admin tenant nên việc cấp role + assignment cho group đó là một
 * phần của lần cài, xem trước được ở preview, không để người thiết
 * kế nối tay RBAC sau khi cài.
 *
 * <p>Port thuộc {@code security.api} (chủ RBAC; đặt ở
 * recordstore.api sẽ tạo vòng recordstore → recordmodel →
 * datadictionary → security → recordstore), impl trong
 * {@code security.application}: tạo role
 * riêng cho (template, group) với đúng tập permission khai báo,
 * gán cho group ở scope tenant, idempotent, không ghi đè role
 * admin đã sửa (trùng mã khác nội dung = {@link State#CONFLICT}).
 * Permission phải đã đăng ký trong registry, không wildcard,
 * không permission quản trị — impl từ chối fail-closed ngoài
 * allowlist bề mặt người dùng cuối. ABAC dữ liệu (grant theo loại/
 * hàng/trường) vẫn là lớp quyết định trên từng bản ghi; cổng này
 * chỉ mở bề mặt.
 */
public interface TemplateSurfaceAccessPort {

    /** Trạng thái một khai báo bề mặt so với tenant đích. */
    enum State {
        /** Chưa có role/assignment; cài sẽ tạo + gán. */
        CREATE,
        /** Role đúng nội dung gói nhưng chưa gán group; cài sẽ gán. */
        MERGE,
        /** Đã có đúng role + assignment; cài lại không đổi gì. */
        ALREADY_INSTALLED,
        /** Role trùng mã khác nội dung hoặc permission không hợp lệ. */
        CONFLICT
    }

    /**
     * Một khai báo trong gói: {@code group} là group tenant nhận
     * quyền, {@code labels} nhãn hiển thị của role sinh ra,
     * {@code permissions} tập permission bề mặt cụ thể (không mẫu).
     */
    record SurfaceGrant(String templateKey, String group,
                 Map<String, String> labels,
                 List<String> permissions) {

        public SurfaceGrant {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            permissions = permissions == null ? List.of()
                    : List.copyOf(permissions);
        }
    }

    /** Xem trạng thái, không ghi. */
    State state(String tenantId, SurfaceGrant grant);

    /**
     * Tạo role (nếu chưa có) + gán group, idempotent. Trả
     * {@link State#CREATE} khi có tạo/gán mới,
     * {@link State#ALREADY_INSTALLED} khi đã đủ,
     * {@link State#CONFLICT} khi role trùng mã khác nội dung
     * (không ghi đè). Permission không hợp lệ ném lỗi của module
     * sở hữu RBAC.
     */
    State ensure(String tenantId, String actor, SurfaceGrant grant);
}
