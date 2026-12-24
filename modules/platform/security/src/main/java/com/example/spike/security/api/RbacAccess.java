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
}
