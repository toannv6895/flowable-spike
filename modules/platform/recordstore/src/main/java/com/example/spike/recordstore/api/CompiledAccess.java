package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Set;

/**
 * Kết quả biên dịch phân quyền cho một (actor, loại, thao tác) —
 * đầu ra duy nhất của cổng GĐ5 (gd5-design.md §4). Caller gắn
 * {@code sqlPredicate} vào WHERE cùng tenant/loại/deleted và bind
 * {@code params} theo thứ tự; caller không tự thêm/bỏ predicate.
 *
 * <ul>
 *   <li>{@code allowed} luôn true ở kết quả trả về: thiếu quyền
 *       loại/thao tác thì {@code authorize} ném NOT_FOUND/
 *       ACCESS_FORBIDDEN, không trả predicate rỗng/FALSE cho caller
 *       tự hiểu. Trường giữ để bề mặt kiểm phòng thủ.</li>
 *   <li>{@code readableFieldsUniform}: trường đọc được trên MỌI
 *       hàng actor thấy được (giao của các grant khớp) — tập duy
 *       nhất được phép xuất hiện trong filter/sort/groupBy/measure/
 *       facet/highlight.</li>
 *   <li>{@code partialFields}: đọc được trên một số hàng (mặt nạ
 *       theo hàng qua {@code readableFieldsForRow}); cấm dùng trong
 *       truy vấn (oracle).</li>
 *   <li>{@code hiddenFields}: không grant khớp nào cho đọc.</li>
 *   <li>{@code sensitiveFields}: trường sensitive + taint suy diễn;
 *       chỉ EXPORT loại chúng khỏi mọi tập đọc kể cả admin.
 *       SEARCH/AGGREGATE/READ giữ chúng khi grant cho đọc đồng
 *       nhất; thiếu quyền thì chúng nằm ở partial/hidden và cấm
 *       truy vấn như trường ẩn thường.</li>
 *   <li>{@code policyVersion=0} + {@code policyKey="legacy:allowedGroups"}:
 *       chưa có chính sách published, grant tổng hợp từ
 *       {@code allowedGroups} (gd5-design.md §5).</li>
 * </ul>
 * Alias bảng trong {@code sqlPredicate} là alias truyền cho
 * {@code authorize} (mặc định {@code r}).
 */
public record CompiledAccess(boolean allowed, Operation operation,
                             String sqlPredicate, List<Object> params,
                             Set<String> readableFieldsUniform,
                             Set<String> writableFieldsUniform,
                             Set<String> partialFields,
                             Set<String> hiddenFields,
                             Set<String> sensitiveFields,
                             List<DataGrant> matchedGrants,
                             Set<String> allowedActions,
                             boolean adminBypass,
                             String policyKey, int policyVersion) {

    public CompiledAccess {
        sqlPredicate = sqlPredicate == null || sqlPredicate.isBlank()
                ? "FALSE" : sqlPredicate;
        params = params == null ? List.of() : List.copyOf(params);
        readableFieldsUniform = copy(readableFieldsUniform);
        writableFieldsUniform = copy(writableFieldsUniform);
        partialFields = copy(partialFields);
        hiddenFields = copy(hiddenFields);
        sensitiveFields = copy(sensitiveFields);
        matchedGrants = matchedGrants == null
                ? List.of() : List.copyOf(matchedGrants);
        allowedActions = copy(allowedActions);
    }

    /** Constructor rút gọn cho fixture/test và fallback legacy. */
    public CompiledAccess(String sqlPredicate, List<Object> params,
                          Set<String> readableFieldsUniform,
                          Set<String> hiddenFields,
                          List<DataGrant> matchedGrants,
                          long policyVersion, boolean adminBypass) {
        this(true, Operation.READ, sqlPredicate, params,
                readableFieldsUniform, readableFieldsUniform, Set.of(),
                hiddenFields, Set.of(), matchedGrants, Set.of(),
                adminBypass, null, (int) policyVersion);
    }

    /** Alias hợp đồng lát C: grant khớp chủ thể+loại+thao tác. */
    public List<DataGrant> grants() {
        return matchedGrants;
    }

    /** Alias hợp đồng lát C. */
    public boolean admin() {
        return adminBypass;
    }

    private static Set<String> copy(Set<String> set) {
        return set == null ? Set.of() : Set.copyOf(set);
    }
}
