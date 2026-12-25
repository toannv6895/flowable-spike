package com.example.spike.recordstore.api;

import java.util.Map;
import java.util.Set;

/**
 * Grant — đơn vị chính sách duy nhất của GĐ5 (gd5-design.md §1):
 * chủ thể × loại bản ghi × thao tác × predicate hàng × quyền trường
 * × quyền gọi hành động. Nhiều grant hợp (union) theo từng hàng;
 * không deny-rule ở v1.
 *
 * <p>{@code rowPredicate} là JSON AST dạng chuỗi (hình dạng đóng
 * băng ở gd5-design.md §3), {@code null}/rỗng = {@code {"op":"true"}}
 * (mọi hàng trong tenant). Lưu dạng chuỗi để API không phụ thuộc
 * thư viện JSON và hash chính sách ổn định; domain parse khi dùng.
 *
 * <p>Khớp chủ thể (hợp đồng cho lát B/C, cài ở
 * {@code DefaultDataAccessGate}):
 * <ul>
 *   <li>{@code GROUP}: {@code subjectKey} ∈ {@code actor.groups}.</li>
 *   <li>{@code USER}: {@code subjectKey} = {@code actor.userId}.</li>
 *   <li>{@code TENANT_ROLE}: vai trò tenant truyền qua claim nhóm,
 *       {@code subjectKey} ∈ {@code actor.groups} (phân biệt với
 *       GROUP ở ý nghĩa quản trị; khi IdP có claim role riêng chỉ
 *       đổi điểm khớp này).</li>
 *   <li>{@code AUTOMATION}: {@code actor.source} ∈
 *       {PROCESS, IMPORT, MIGRATION} và {@code subjectKey} =
 *       {@code actor.userId} (actor tự động hoá có tên tường minh).</li>
 *   <li>{@code AGENT}: {@code actor.source} = AGENT và
 *       {@code subjectKey} = {@code actor.userId}.</li>
 * </ul>
 * Chủ thể orgUnit/cây con của thiết kế gốc chưa vào v1 lát A: phạm
 * vi org biểu diễn qua thuộc tính chủ thể {@code orgUnit} trong
 * predicate; thêm SubjectKind mới là thay đổi hợp đồng có version.
 */
public record DataGrant(SubjectKind subjectKind, String subjectKey,
                        String typeKey, Set<Operation> operations,
                        String rowPredicate, FieldAccess fieldDefault,
                        Map<String, FieldAccess> fieldOverrides,
                        Set<String> actions, String source) {

    public enum SubjectKind { GROUP, USER, TENANT_ROLE, AUTOMATION, AGENT }

    public DataGrant {
        operations = operations == null ? Set.of() : Set.copyOf(operations);
        fieldDefault = fieldDefault == null ? FieldAccess.HIDDEN : fieldDefault;
        fieldOverrides = fieldOverrides == null
                ? Map.of() : Map.copyOf(fieldOverrides);
        actions = actions == null ? Set.of() : Set.copyOf(actions);
        rowPredicate = rowPredicate == null || rowPredicate.isBlank()
                ? null : rowPredicate.trim();
        // Dấu managed additive: null = grant admin tự tạo; khác null
        // là grant do cấu hình ngoài đồng bộ (ví dụ
        // workspace-app:<appKey>:<pageKey>) và chỉ nguồn đó mới
        // thay/gỡ được. Không tham gia quyết định cổng dữ liệu.
        source = source == null || source.isBlank() ? null
                : source.trim();
    }

    /** Constructor cũ: grant không mang dấu managed. */
    public DataGrant(SubjectKind subjectKind, String subjectKey,
                     String typeKey, Set<Operation> operations,
                     String rowPredicate, FieldAccess fieldDefault,
                     Map<String, FieldAccess> fieldOverrides,
                     Set<String> actions) {
        this(subjectKind, subjectKey, typeKey, operations, rowPredicate,
                fieldDefault, fieldOverrides, actions, null);
    }

    /** Quyền trường của grant này cho một trường (override thắng mặc định). */
    public FieldAccess accessFor(String field) {
        FieldAccess override = fieldOverrides.get(field);
        return override != null ? override : fieldDefault;
    }
}
