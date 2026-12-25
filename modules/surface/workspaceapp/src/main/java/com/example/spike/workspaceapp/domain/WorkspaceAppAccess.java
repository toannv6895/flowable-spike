package com.example.spike.workspaceapp.domain;

import java.util.List;

/**
 * Quyền truy cập additive của Workspace App / trang đã gắn (hợp đồng
 * đóng băng 2026-12-25):
 * {@code {mode:"inherit"|"restricted", subjects:[{type:"user"|"group"|
 * "role",id}], scopes:[{type:"tenant"|"app"|"menu"|"page"|"org",key}],
 * rowAccess:[{typeKey,operations:["read"|"search"|"export"],
 * predicate:{AST RowPredicate}}]}}.
 *
 * <p>{@code inherit} ở cấp app = mọi user trong tenant (hành vi legacy
 * danh sách rỗng); ở cấp trang = theo quyền app. {@code restricted} =
 * chỉ chủ thể khai báo, vai trò RBAC còn hiệu lực, hoặc grant RBAC
 * allow tương ứng (xem {@code WorkspaceAppAccessPolicy}). Danh sách
 * legacy {@code usersAccess/groupsAccess/accessPermissions} vẫn được
 * ghi suy ra từ chủ thể user/group để rollback bản cũ không mất quyền
 * đã khai; chủ thể role không biểu diễn được ở legacy.
 *
 * <p>{@code predicate} giữ dạng chuỗi JSON AST (như
 * {@code DataGrant.rowPredicate} của recordstore) để domain không phụ
 * thuộc thư viện JSON và hash/so sánh ổn định.
 */
public record WorkspaceAppAccess(String mode, List<Subject> subjects,
                                 List<ScopeRef> scopes,
                                 List<RowAccess> rowAccess) {

    public static final String MODE_INHERIT = "inherit";
    public static final String MODE_RESTRICTED = "restricted";

    public static final String SUBJECT_USER = "user";
    public static final String SUBJECT_GROUP = "group";
    public static final String SUBJECT_ROLE = "role";

    public static final WorkspaceAppAccess INHERIT =
            new WorkspaceAppAccess(MODE_INHERIT, List.of(), List.of(),
                    List.of());

    /** Một chủ thể được khai báo trực tiếp trong cấu hình. */
    public record Subject(String type, String id) {
    }

    /** Phạm vi đồng bộ RBAC / đoạn đường scope khi quyết định. */
    public record ScopeRef(String type, String key) {
    }

    /** Quyền hàng đồng bộ sang chính sách dữ liệu khi lưu app. */
    public record RowAccess(String typeKey, List<String> operations,
                            String predicate) {
        public RowAccess {
            operations = operations == null ? List.of()
                    : List.copyOf(operations);
        }
    }

    public WorkspaceAppAccess {
        mode = MODE_RESTRICTED.equals(mode) ? MODE_RESTRICTED
                : MODE_INHERIT;
        subjects = subjects == null ? List.of() : List.copyOf(subjects);
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
        rowAccess = rowAccess == null ? List.of()
                : List.copyOf(rowAccess);
    }

    public boolean restricted() {
        return MODE_RESTRICTED.equals(mode);
    }

    /** Chủ thể user/group (phần biểu diễn được ở legacy + đồng bộ). */
    public List<Subject> syncSubjects() {
        return subjects.stream()
                .filter(s -> SUBJECT_USER.equals(s.type())
                        || SUBJECT_GROUP.equals(s.type()))
                .toList();
    }

    public List<String> legacyUsers() {
        return subjects.stream()
                .filter(s -> SUBJECT_USER.equals(s.type()))
                .map(Subject::id).toList();
    }

    public List<String> legacyGroups() {
        return subjects.stream()
                .filter(s -> SUBJECT_GROUP.equals(s.type()))
                .map(Subject::id).toList();
    }

    public boolean hasRowAccess() {
        return !rowAccess.isEmpty();
    }
}
