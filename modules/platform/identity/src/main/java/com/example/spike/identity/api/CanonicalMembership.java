package com.example.spike.identity.api;

import java.util.List;
import java.util.Set;

/**
 * Read side of the canonical user/group/role read-model (step 6a
 * contract; implementation stays inside identity). Work candidate
 * matching, session groups and deploy validation union these
 * memberships with token/session claims, so an IdP group change takes
 * effect after one sync cycle without re-login.
 */
public interface CanonicalMembership {

    String KIND_GROUP = "GROUP";
    String KIND_ROLE = "ROLE";

    /** Active canonical group/role definition view. */
    record GroupView(String kind, String groupKey, String displayName,
                     String source, boolean active) {
    }

    Set<String> groupsForUser(String tenantId, String userId);

    Set<String> rolesForUser(String tenantId, String userId);

    /** Groups + roles: the effective authority set for a user. */
    Set<String> authoritiesForUser(String tenantId, String userId);

    List<String> membersOf(String tenantId, String kind, String groupKey);

    /** Active canonical group/role definition, or null. */
    GroupView findGroup(String tenantId, String kind, String groupKey);

    /** All active canonical group/role definitions of the tenant. */
    List<GroupView> listGroups(String tenantId);

    boolean groupExists(String tenantId, String groupKey);

    /** Như findGroup nhưng gồm cả định nghĩa inactive. */
    default GroupView findGroupIncludingInactive(String tenantId,
                                                 String kind,
                                                 String groupKey) {
        return findGroup(tenantId, kind, groupKey);
    }

    /**
     * Đảm bảo định nghĩa group canonical active tồn tại (cài
     * template khai group bề mặt: claim group chỉ có hiệu lực
     * RBAC khi là group canonical). Chưa có thì tạo nguồn
     * {@code template}; đã có active thì giữ nguyên; đã có nhưng
     * inactive thì trả false (không tự kích hoạt lại group admin
     * đã tắt). Mặc định false cho test double cũ.
     */
    default boolean ensureGroup(String tenantId, String groupKey,
                                String displayName) {
        return groupExists(tenantId, groupKey);
    }

    /**
     * Ghi nhận một danh tính IdP thật vừa xác thực thành công
     * (JWT/BFF session): user + authority từ claims đã qua kiểm
     * chứng. Đây là nguồn để preview khớp enforce và để gán
     * quyền cho user chỉ có ở IdP (không có hồ sơ org seed);
     * không tự tạo group canonical hay mở thêm quyền enforce.
     * Mặc định no-op cho test double/implementation cũ.
     */
    default void recordSeenIdentity(String tenantId, String userId,
                                    java.util.Collection<String> authorities) {
    }

    /**
     * Authority claims lần xác thực gần nhất của user, hoặc
     * {@code null} nếu chưa từng thấy user này đăng nhập.
     */
    default Set<String> seenAuthorities(String tenantId,
                                        String userId) {
        return null;
    }

    /**
     * User có thật trong tenant không: đã từng xác thực qua IdP
     * hoặc là thành viên membership chuẩn. Dùng chặn gán cho
     * user ma mà không đòi hồ sơ org.
     */
    /** User IdP đã xác thực trong tenant (picker canonical). */
    default java.util.List<String> seenUsers(String tenantId) {
        return java.util.List.of();
    }

    default boolean userKnown(String tenantId, String userId) {
        Set<String> seen = seenAuthorities(tenantId, userId);
        if (seen != null) {
            return true;
        }
        Set<String> authorities = authoritiesForUser(tenantId, userId);
        return authorities != null && !authorities.isEmpty();
    }
}
