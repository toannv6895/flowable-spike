package com.example.spike.recordstore.api;

import java.util.Map;
import java.util.Set;

import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Cổng phân quyền dữ liệu duy nhất của GĐ5 (gd5-design.md §4): mọi
 * đường đọc/ghi/đếm/tổng hợp/tìm kiếm/xuất/sự kiện đi qua đây; store
 * không nhận predicate từ caller. Danh tính đầu vào phải là
 * {@link ActorContext} dựng từ principal đã xác thực — header tự
 * khai chỉ ở profile dev (quyết định F-G5-01, gd5-design.md §6).
 *
 * <p>Quy ước tích hợp lát B (đóng băng): {@code sqlPredicate} dùng
 * alias {@code r} cho {@code record_instance} ({@code r.data},
 * {@code r.tenant_id}…), {@code params} bind theo thứ tự dấu
 * {@code ?} xuất hiện; {@code hiddenFields} = ẩn ở mọi grant khớp,
 * {@code readableFieldsUniform} = đọc được ở mọi grant khớp (tập
 * duy nhất truy vấn được), {@code writableFieldsUniform} +
 * {@code writableFieldsForRow} là mặt ghi tường minh tương ứng.
 * {@code sqlPredicate} không bao giờ rỗng: không grant khớp thì
 * authorize ném lỗi (dưới đây), không trả predicate trống để caller
 * hiểu thành không hạn chế.
 */
public interface DataAccessGate {

    /** Alias mặc định của bảng {@code record_instance} trong SQL. */
    String DEFAULT_ALIAS = "r";

    /** Trường hệ thống luôn truy vấn được khi hàng thấy được. */
    Set<String> SYSTEM_QUERYABLE_FIELDS = Set.of(
            "id", "status", "createdAt", "updatedAt", "createdBy",
            "updatedBy", "rowVersion", "businessKey", "externalId",
            "lineNo");

    CompiledAccess authorize(ActorContext actor,
                             RecordTypeDefinition definition,
                             Operation operation);

    /**
     * Biên dịch quyền của actor trên một loại cho một thao tác.
     * Từ chối bằng {@link RecordStoreException}: mã
     * {@code RECORD_NOT_FOUND} ({@code ErrorCodes.NOT_FOUND}) khi
     * actor không có quyền loại nào (không phân biệt không tồn tại),
     * mã {@code ACCESS_FORBIDDEN} khi thấy loại (có grant thao tác
     * khác trên loại, hoặc thuộc allowedGroups legacy) nhưng thiếu
     * thao tác này. Ném mã {@code DATA_PREDICATE_INVALID} nếu chính
     * sách published chứa predicate không biên dịch được (không
     * lặng lẽ mở/đóng hàng).
     */
    default CompiledAccess authorize(ActorContext actor,
                                     RecordTypeDefinition definition,
                                     Operation operation,
                                     String tableAlias) {
        return authorize(actor, definition, operation);
    }

    /**
     * Hàng dữ liệu có khớp một grant không (mặt nạ theo hàng, kiểm
     * tạo/sửa trong phạm vi). Cần định nghĩa loại để ép kiểu giá
     * trị theo trường — grant đơn độc không đủ thông tin. Kiểm cả
     * chủ thể: grant không khớp actor thì false. Ngữ nghĩa null
     * fail-closed khớp SQL đã biên dịch (gd5-design.md §3).
     */
    default boolean rowMatches(ActorContext actor,
                       RecordTypeDefinition definition, DataGrant grant,
                       Map<String, Object> data) {
        return rowMatches(actor, grant, data);
    }

    /**
     * Bản rowMap cho bề mặt chiếu/hành động (lát C): {@code rowMap}
     * gồm trường dữ liệu + {@code id/typeKey/status/tenantId/
     * createdBy/updatedBy}, giá trị dạng lưu (decimal là chuỗi);
     * cổng tự ép kiểu và tra định nghĩa theo {@code typeKey} qua
     * lookup integrator cấp. Không có lookup/định nghĩa = false
     * (fail-closed), không ném.
     */
    default boolean rowMatches(ActorContext actor, DataGrant grant,
                               Map<String, Object> rowMap) {
        return false;
    }

    /** Như {@link #readableFieldsForRow(ActorContext,
     *  com.example.spike.recordmodel.api.RecordTypeDefinition,
     *  CompiledAccess, Map)} nhưng tra định nghĩa theo rowMap. */
    default Set<String> readableFieldsForRow(ActorContext actor,
                                             CompiledAccess compiled,
                                             Map<String, Object> rowMap) {
        return Set.of();
    }

    /**
     * Trường đọc được trên đúng hàng này: hợp các grant khớp hàng
     * trong {@code compiled}, đã áp ngoại lệ sensitive theo thao
     * tác. Hàng ngoài phạm vi trả tập rỗng.
     */
    default Set<String> readableFieldsForRow(ActorContext actor,
                                     RecordTypeDefinition definition,
                                     CompiledAccess compiled,
                                     Map<String, Object> data) {
        return readableFieldsForRow(actor, compiled, data);
    }

    /** Như {@link #readableFieldsForRow(ActorContext, CompiledAccess,
     *  Map)} cho quyền ghi (WRITE); mặc định là tập đồng nhất. */
    default Set<String> writableFieldsForRow(ActorContext actor,
                                             CompiledAccess compiled,
                                             Map<String, Object> rowMap) {
        return compiled == null ? Set.of()
                : compiled.writableFieldsUniform();
    }

    /** Như {@link #readableFieldsForRow} cho quyền ghi (WRITE). */
    default Set<String> writableFieldsForRow(ActorContext actor,
                                     RecordTypeDefinition definition,
                                     CompiledAccess compiled,
                                     Map<String, Object> data) {
        return compiled == null ? Set.of()
                : compiled.writableFieldsUniform();
    }

    /**
     * Chặn trường ẩn/không đồng nhất/sensitive ở mọi vị trí truy
     * vấn (filter/sort/groupBy/measure/facet/highlight/suggest).
     * Ném {@link RecordStoreException} mã
     * {@code DATA_FIELD_NOT_QUERYABLE} nêu tên trường, hoặc
     * {@code DATA_ACCESS_DENIED} khi {@code compiled} không allowed.
     * Trường sensitive: cấm với mọi actor ở SEARCH/EXPORT/AGGREGATE
     * và cấm với non-admin ở mọi thao tác (quyết định QA, gd5 §6);
     * admin chỉ lọc được sensitive ở READ.
     */
    void assertFieldQueryable(CompiledAccess compiled, String field);
}
