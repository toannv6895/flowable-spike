package com.example.spike.security.api;

import java.util.List;
import java.util.Set;

import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowResult;

/**
 * Cổng quyết định RBAC cho các bề mặt enforce/mô phỏng. Mặc định
 * hệ thống chạy shadow: {@link #shadowCompare} ghi chênh lệch so
 * với enforce hiện tại và trả nguyên quyết định cũ, không phá
 * hành vi đang chạy. Bật enforce theo module là lát sau, sau một
 * chu kỳ shadow sạch.
 */
public interface RbacAccess {

    /** Toàn bộ permission đã đăng ký, sắp xếp theo khoá. */
    List<PermissionDef> permissions();

    /**
     * Quyết định cho một user (kèm group của họ) trên một
     * permission cụ thể; {@code scopePath} đi từ rộng tới hẹp
     * (không cần chứa scope tenant). Permission chưa đăng ký hoặc
     * sai định dạng cho deny fail-closed, không ném lỗi.
     */
    Decision decide(String tenantId, String userId, Set<String> groups,
                    String permission, List<Scope> scopePath);

    /**
     * Chạy quyết định RBAC song song với enforce hiện tại, ghi
     * nhật ký differential (kể cả khi khớp) và trả quyết định cũ
     * làm hiệu lực. Lỗi ghi nhật ký không được phá đường chính.
     */
    ShadowResult shadowCompare(String tenantId, String userId,
                               Set<String> groups, String permission,
                               List<Scope> scopePath,
                               boolean legacyAllowed);

    /**
     * Ghi một quyết định differential đã tính ở cổng bề mặt (lát
     * 2) vào nhật ký shadow. Lỗi ghi không phá đường chính; tắt
     * shadow thì không ghi.
     */
    void recordDecision(String tenantId, String userId,
                        String permission, boolean legacyAllowed,
                        boolean rbacAllowed, String reason);
    /** Chủ thể user/group của một đồng bộ managed (không phải role). */
    record ManagedSubject(String type, String id) {
    }

    /**
     * Đồng bộ managed access: một role quản lý bởi nguồn ngoài
     * (ví dụ cấu hình Workspace App) cùng tập gán user/group mong
     * muốn. {@code source} là dấu managed ghi vào lý do gán và mô tả
     * role; chỉ gán mang dấu này mới bị gỡ khi không còn khai báo,
     * gán admin tự tạo không bị đụng. Grant phải là allow không
     * nhạy cảm — đồng bộ managed không được vòng qua duyệt hai
     * người của quyền nhạy cảm.
     */
    record ManagedAccessSync(String source, String roleKey,
                             String displayName,
                             List<RbacModels.Grant> grants,
                             List<ManagedSubject> subjects,
                             List<RbacModels.Scope> assignmentScopes) {
    }

    /** Kết quả đồng bộ managed: số gán thêm/gỡ trong lần này. */
    record ManagedSyncResult(String roleKey, int assignmentsAdded,
                             int assignmentsRemoved) {
    }

    /**
     * Materialize role + gán managed idempotent trong transaction
     * của caller. Mặc định không hỗ trợ: caller phải coi là lỗi rõ,
     * không đồng bộ lặng.
     */
    /**
     * Bảo đảm role hệ thống + mapping group của tenant đã seed
     * (idempotent). Bề mặt enforce ngoài RbacSurfaceGate phải gọi
     * trước decide, nếu không tenant chưa từng mở bề mặt RBAC nào
     * sẽ deny cả admin. Mặc định không làm gì (test double).
     */
    default void ensureSeeded(String tenantId) {
    }

    default ManagedSyncResult syncManagedAccess(
            String tenantId, String actor, ManagedAccessSync sync) {
        throw new UnsupportedOperationException(
                "managed access sync is not available");
    }

    /**
     * User (trực tiếp hoặc qua group) có gán còn hiệu lực tới role
     * này ở scope khớp đường scope yêu cầu không; role phải có bản
     * published. Dùng cho chủ thể role khai trong cấu hình ngoài
     * RBAC — đánh giá động, không sửa role của admin.
     */
    default boolean hasActiveRoleAssignment(
            String tenantId, String userId, Set<String> groups,
            String roleKey, List<RbacModels.Scope> scopePath) {
        return false;
    }

    /**
     * Ghi audit một lần từ chối truy cập bề mặt (deny) qua cổng
     * audit sẵn có của security; mặc định không ghi. Caller chỉ gọi
     * ở đường truy cập tường minh (deep-link), không gọi khi lọc
     * danh sách, để tránh spam audit.
     */
    default void recordAccessDeny(String tenantId, String userId,
                                  String permission, String reason) {
    }

    /** Permission có thuộc nhóm nhạy cảm (step-up/SoD) không. */
    default boolean isSensitive(String permission) {
        return false;
    }

    /**
     * Quyết định cho hành động nhạy cảm kèm SoD động: người thực
     * hiện không được là người tạo/yêu cầu phía bên kia
     * ({@code counterpartUserId}, ví dụ người tạo hồ sơ/yêu cầu
     * duyệt) khi permission nhạy cảm — tự duyệt việc của mình bị
     * deny {@code sod-dynamic-self-approval} kể cả khi role cho
     * phép. Cổng enforce từng module gọi cổng này thay cho
     * {@link #decide} ở hành động nhạy cảm có phía đối tác.
     */
    default Decision decideSensitive(String tenantId, String userId,
                                     Set<String> groups,
                                     String permission,
                                     List<Scope> scopePath,
                                     String counterpartUserId) {
        return decide(tenantId, userId, groups, permission, scopePath);
    }
}
