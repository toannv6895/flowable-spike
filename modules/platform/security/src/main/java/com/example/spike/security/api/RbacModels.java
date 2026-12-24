package com.example.spike.security.api;

import java.time.Instant;
import java.util.List;

/**
 * RBAC nền (lát 1, own-decision theo research RBAC 2026-12-24):
 * permission dạng {@code module:resource:action} do code khai báo
 * trong registry, role tenant-scope version hoá
 * draft/publish/retire đóng băng hash, gán cho user/group, grant
 * allow/deny theo scope. Quyết định: scope hẹp thắng scope rộng,
 * trong cùng scope deny thắng allow, không khớp thì deny
 * (fail-closed). Hàng/trường vẫn thuộc data policy GĐ5, RBAC chỉ
 * quyết định được vào bề mặt nào.
 */
public final class RbacModels {

    private RbacModels() {
    }

    public static final String ADMIN_PERMISSION = "identity:role:admin";
    public static final String EFFECT_ALLOW = "allow";
    public static final String EFFECT_DENY = "deny";
    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_PUBLISHED = "published";
    public static final String STATUS_RETIRED = "retired";
    public static final String SUBJECT_USER = "user";
    public static final String SUBJECT_GROUP = "group";
    /** Scope rộng nhất: toàn tenant. */
    public static final String SCOPE_TENANT = "tenant";

    /** Một permission đã đăng ký; {@code key} là module:resource:action. */
    public record PermissionDef(String key, String description) {

        public String module() {
            return segment(0);
        }

        public String resource() {
            return segment(1);
        }

        public String action() {
            String[] parts = key == null ? new String[0]
                    : key.split(":", -1);
            return parts.length >= 3 ? parts[parts.length - 1] : "";
        }

        private String segment(int index) {
            String[] parts = key == null ? new String[0]
                    : key.split(":", -1);
            return parts.length >= 3 && index < parts.length
                    ? parts[index] : "";
        }
    }

    /**
     * Phạm vi áp dụng: {@code tenant} (key rỗng, rộng nhất) hoặc một
     * scope hẹp hơn như {@code workspace}/{@code app}/
     * {@code resourceType} kèm key. Đường scope của một yêu cầu đi
     * từ rộng tới hẹp; độ hẹp đo bằng vị trí khớp trên đường đó.
     */
    public record Scope(String type, String key) {

        public static Scope tenant() {
            return new Scope(SCOPE_TENANT, "");
        }

        public boolean tenantScope() {
            return SCOPE_TENANT.equals(type);
        }
    }

    /**
     * Một grant trong định nghĩa role. {@code permission} là khoá
     * registry hoặc mẫu có {@code *} ở segment resource/action
     * (module không được là {@code *}); mẫu phải khớp ít nhất một
     * permission đã đăng ký.
     */
    public record Grant(String permission, String effect, Scope scope) {

        public boolean denyEffect() {
            return EFFECT_DENY.equals(effect);
        }
    }

    /**
     * Nội dung version hoá của một role. {@code expectedVersion}
     * chỉ dùng khi ghi draft (chống lost-update, lệch thì 409),
     * không phải nội dung role và không vào content hash.
     */
    public record RoleDefinition(String displayName, String description,
                                 List<Grant> grants,
                                 Integer expectedVersion) {

        public RoleDefinition(String displayName, String description,
                              List<Grant> grants) {
            this(displayName, description, grants, null);
        }
    }

    /** Một version role đọc ra, kèm hash đóng băng khi publish. */
    public record RoleView(String tenantId, String roleKey, int version,
                           String status, String contentHash,
                           RoleDefinition definition, String createdBy,
                           String updatedBy, String publishedBy,
                           Instant createdAt, Instant updatedAt,
                           Instant publishedAt) {
    }

    /** Gán role cho user/group, có thể thu hẹp theo scope. */
    public record AssignmentView(long id, String tenantId, String roleKey,
                                 String subjectType, String subjectId,
                                 Scope scope, String createdBy,
                                 Instant createdAt) {
    }

    /**
     * Kết quả quyết định kèm grant thắng cuộc (null khi không grant
     * nào khớp) và giải thích từng bước cho màn hình mô phỏng.
     */
    public record Decision(boolean allowed, String permission,
                           String reason, String matchedRoleKey,
                           String matchedPermission, String matchedEffect,
                           Scope matchedScope, int specificity,
                           List<String> explanation) {
    }

    /**
     * So sánh shadow: quyết định RBAC mới đặt cạnh quyết định
     * enforce hiện tại. {@code effectiveAllowed} luôn là quyết định
     * cũ — shadow không bao giờ chặn hay mở thêm quyền.
     */
    public record ShadowResult(boolean legacyAllowed, boolean rbacAllowed,
                               boolean matched, boolean effectiveAllowed,
                               Decision rbacDecision) {
    }

    /** Một dòng nhật ký shadow differential. */
    public record ShadowDecisionView(long id, String tenantId,
                                     String userId, String permission,
                                     boolean legacyAllowed,
                                     boolean rbacAllowed, boolean matched,
                                     String reason, Instant createdAt) {
    }
}
