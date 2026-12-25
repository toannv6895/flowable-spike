package com.example.spike.security.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.Scope;

/**
 * Persona (P1, own-decision theo mẫu impersonation của Keycloak:
 * least-privilege, audit mọi lần dùng, từ chối đích giữ quyền
 * admin mà người gọi không có — bài học CVE leo quyền qua
 * impersonate admin). Persona là binding đặt tên gồm user/group/
 * role/scope/tenant + thuộc tính ngữ cảnh, dùng để xem trước
 * (preview) và thử như người dùng (test-as-user) ở chế độ chỉ
 * đọc: không tạo phiên đăng nhập thật, không ghi dữ liệu nghiệp
 * vụ, mọi lần test đều audit kèm actor thật.
 *
 * <p>Tenant luôn là tenant của người gọi (persona lưu theo
 * tenant, tenant khác trả 404); trường tenant trong binding chỉ
 * để hiển thị ngữ cảnh và phải khớp tenant người gọi khi ghi.
 * Group/role trong persona là giả định mô phỏng (hypothetical):
 * preview không giao với membership chuẩn của user, nhưng role
 * chỉ lấy bản published đang hiệu lực như engine quyết định.
 */
public final class PersonaModels {

    private PersonaModels() {
    }

    /** Permission admin không được leo qua test-as-user. */
    public static final List<String> ADMIN_PERMISSIONS = List.of(
            RbacModels.ADMIN_PERMISSION, "hub:role:write");

    /** Nội dung binding của một persona (version hoá, có hash). */
    public record PersonaBinding(String displayName, String description,
                                 String userId, List<String> groups,
                                 List<String> roleKeys, Scope scope,
                                 Map<String, String> context,
                                 Integer expectedVersion) {

        public PersonaBinding(String displayName, String description,
                              String userId, List<String> groups,
                              List<String> roleKeys, Scope scope,
                              Map<String, String> context) {
            this(displayName, description, userId, groups, roleKeys,
                    scope, context, null);
        }
    }

    /** Một version persona đọc ra. */
    public record PersonaView(String tenantId, String personaKey,
                              int version, String contentHash,
                              PersonaBinding binding, String createdBy,
                              String updatedBy, Instant createdAt,
                              Instant updatedAt) {
    }

    /**
     * Ngữ cảnh xem trước: chủ thể hiệu lực, permission hiệu lực
     * trên đường scope của persona, bề mặt (module) nhìn thấy,
     * quyết định cho từng permission được hỏi. {@code readOnly}
     * luôn true; {@code hypothetical} ghi rõ group/role là giả
     * định mô phỏng, không phải membership thật.
     */
    public record PersonaPreview(String tenantId, String personaKey,
                                 int version, String actor,
                                 String userId, List<String> groups,
                                 List<String> roleKeys, Scope scope,
                                 Map<String, String> context,
                                 List<String> effectivePermissions,
                                 List<String> visibleModules,
                                 List<Decision> decisions,
                                 boolean readOnly,
                                 boolean hypothetical,
                                 Instant generatedAt) {
    }

    /**
     * Kết quả test-as-user: như preview nhưng kèm hạn dùng ngắn
     * của ngữ cảnh thử và cờ admin-guard; không cấp token/phiên.
     */
    public record TestAsUserResult(PersonaPreview preview,
                                   Instant expiresAt,
                                   boolean adminPersona) {
    }

    /** Chênh lệch giữa hai persona (hoặc hai version). */
    public record PersonaDiff(String leftKey, int leftVersion,
                              String rightKey, int rightVersion,
                              List<String> groupsAdded,
                              List<String> groupsRemoved,
                              List<String> rolesAdded,
                              List<String> rolesRemoved,
                              List<String> permissionsAdded,
                              List<String> permissionsRemoved,
                              boolean userChanged, boolean scopeChanged,
                              List<String> contextChangedKeys) {
    }
}
