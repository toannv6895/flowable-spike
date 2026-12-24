package com.example.spike.recordstore.api;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Kho bản ghi generic. Mọi thao tác nhận {@link ActorContext} tường
 * minh và đi qua một cổng phân quyền duy nhất: fail-closed tenant +
 * loại (allowedGroups rỗng = chỉ admin tenant), tenant khác trả
 * không-tìm-thấy thống nhất, reference/aggregate không vượt quyền
 * loại đích, lỗi unique không làm oracle tồn tại (cổng E4).
 * Profile không phải postgres nhận stub ném
 * {@code RECORD_STORE_REQUIRES_POSTGRES}.
 */
public interface RecordStore {

    /** Định nghĩa published mà actor được đọc; định nghĩa cũng là dữ liệu. */
    Optional<RecordTypeDefinition> definition(ActorContext actor, String typeKey);

    RecordView create(ActorContext actor,
                      RecordCommands.CreateRecordCommand command);

    /**
     * Tạo kèm cờ replay idempotent theo clientId. Trùng clientId
     * đồng thời: đúng một lần tạo thật, các lần còn lại replay
     * cùng bản ghi (không lỗi unique); clientId của tenant/loại
     * khác trả NOT_FOUND thống nhất, không lộ tồn tại.
     */
    default RecordCommands.CreateOutcome createOutcome(
            ActorContext actor,
            RecordCommands.CreateRecordCommand command) {
        return new RecordCommands.CreateOutcome(create(actor, command),
                false);
    }

    RecordView update(ActorContext actor,
                      RecordCommands.UpdateRecordCommand command);

    RecordView delete(ActorContext actor,
                      RecordCommands.DeleteRecordCommand command);

    RecordView restore(ActorContext actor,
                       RecordCommands.RestoreRecordCommand command);

    /** Chuyển trạng thái theo cạnh máy trạng thái đã khai (GĐ2). */
    RecordView transition(ActorContext actor,
                          RecordCommands.TransitionRecordCommand command);

    /** Gọi trực tiếp từ API: cạnh actionOnly bị chặn, chỉ hành động chạy được. */
    default RecordView transitionDirect(ActorContext actor,
            RecordCommands.TransitionRecordCommand command) {
        return transition(actor, command);
    }

    Optional<RecordView> get(ActorContext actor, String typeKey, UUID id);

    /** Thao tác dữ liệu hiệu lực của actor trên loại (ẩn nút ghi UI). */
    default List<String> myOperations(ActorContext actor, String typeKey) {
        return List.of();
    }

    /**
     * Đọc + khoá hàng ({@code SELECT ... FOR UPDATE}) trong giao
     * dịch của caller (R0): executor khoá đích trước assert/hiệu
     * ứng để trạng thái kiểm tra không đổi giữa chừng. Ngoài giao
     * dịch ngoài, khoá chỉ giữ tới hết lệnh này.
     */
    Optional<RecordView> getForUpdate(ActorContext actor, String typeKey,
                                      UUID id);

    /**
     * Khoá nhiều đích một lượt chống deadlock (GĐ2-B): khử trùng,
     * sắp id tăng dần, {@code SELECT ... FOR UPDATE} một câu với
     * predicate tenant trong SQL (không khoá hàng tenant khác rồi
     * mới lọc). Trả các bản ghi khoá được theo thứ tự id tăng dần;
     * id không tồn tại/tenant khác/đã xoá mềm/ngoài quyền loại
     * vắng mặt trong kết quả (caller so số lượng và trả NOT_FOUND
     * thống nhất, không oracle tồn tại). Mọi đường ghi nhiều đích
     * phải khoá qua đây trước khi ghi để thứ tự khoá toàn cục
     * không tạo vòng chờ; khoá giữ tới hết giao dịch của caller.
     */
    default List<RecordView> lockAll(ActorContext actor,
                                     Collection<UUID> ids) {
        throw new UnsupportedOperationException(
                "lockAll cần kho bản ghi PostgreSQL");
    }

    RecordPage query(ActorContext actor, String typeKey, RecordQuery query);

    AggregateQuery.AggregateResult aggregate(ActorContext actor, String typeKey,
                                             AggregateQuery query);

    RecordPage children(ActorContext actor, UUID parentId, String childField,
                        RecordQuery query);

    List<UUID> relations(ActorContext actor, UUID fromId, String relationKey);

    void replaceRelations(ActorContext actor, UUID fromId, String relationKey,
                          List<UUID> toIds);

    List<ChangeLogEntry> history(ActorContext actor, UUID recordId, int limit);

    // ---- GĐ3: biến động / đảo ngược / đối soát / rollup ----

    /**
     * Ghi biến động đa đích/đa trường nguyên tử trong giao dịch của
     * caller (executor) hoặc giao dịch riêng: tiền-khoá hàng đích +
     * hàng số dư theo thứ tự chuẩn hoá, guard/biên kiểm dưới khoá,
     * cập nhật có điều kiện + CHECK DB, gương cùng giao dịch.
     */
    default List<MovementApi.MovementResult> appendMovements(
            ActorContext actor,
            List<MovementApi.AppendCommand> commands) {
        throw new UnsupportedOperationException(
                "appendMovements cần kho bản ghi PostgreSQL");
    }

    /** Đảo ngược toàn tập biến động của chứng từ nguồn, nguyên tử. */
    default List<MovementApi.MovementResult> reverseMovementsOf(
            ActorContext actor, MovementApi.ReverseCommand command) {
        throw new UnsupportedOperationException(
                "reverseMovementsOf cần kho bản ghi PostgreSQL");
    }

    /** Đảo một dòng biến động đơn lẻ (điều chỉnh tay có kiểm soát). */
    default MovementApi.MovementResult reverseMovement(
            ActorContext actor, UUID movementId, String reason,
            boolean guardOverride) {
        throw new UnsupportedOperationException(
                "reverseMovement cần kho bản ghi PostgreSQL");
    }

    /** Lịch sử biến động một đích, seq giảm dần, cursor keyset. */
    default List<MovementApi.MovementEntry> movements(
            ActorContext actor, String typeKey, UUID targetId,
            String fieldKey, Long beforeSeq, int limit) {
        throw new UnsupportedOperationException(
                "movements cần kho bản ghi PostgreSQL");
    }

    /** Số dư + tổng delta + gương của mọi trường biến động một đích. */
    default List<MovementApi.BalanceView> balances(
            ActorContext actor, String typeKey, UUID targetId) {
        throw new UnsupportedOperationException(
                "balances cần kho bản ghi PostgreSQL");
    }

    /**
     * Đối soát một (loại, trường): tổng delta vs balance_state vs
     * gương + chuỗi before/after (biến động), hoặc tính lại từ
     * nguồn vs rollup_state vs gương (rollup, tự sửa kèm finding).
     * Chỉ admin tenant.
     */
    default MovementApi.ReconciliationRun reconcile(
            ActorContext actor, MovementApi.ScopeKind scopeKind,
            String typeKey, String fieldKey) {
        throw new UnsupportedOperationException(
                "reconcile cần kho bản ghi PostgreSQL");
    }

    /** Sửa một finding biến động theo đường người vận hành chọn. */
    default MovementApi.Finding repairFinding(
            ActorContext actor, UUID findingId,
            MovementApi.RepairResolution resolution, String reason) {
        throw new UnsupportedOperationException(
                "repairFinding cần kho bản ghi PostgreSQL");
    }

    /** Giải thích rollup: nguồn đóng góp + giá trị từng nguồn. */
    default MovementApi.RollupExplanation rollupSources(
            ActorContext actor, String typeKey, UUID targetId,
            String fieldKey, int limit) {
        throw new UnsupportedOperationException(
                "rollupSources cần kho bản ghi PostgreSQL");
    }

    /**
     * Giá trị duy nhất đã tồn tại trong DB, chỉ trả tập con của
     * {@code values} caller đưa vào (preview nhập Excel kiểm trùng
     * trước confirm). {@code fieldName} là trường {@code unique}
     * vô hướng hoặc khoá hệ thống {@code businessKey}/
     * {@code externalId}. Unique áp theo (tenant, loại) nên kiểm
     * không lọc predicate hàng — trùng với bản ghi ngoài phạm vi
     * vẫn làm confirm lỗi, preview phải báo trước như confirm;
     * caller phải đã authorize CREATE/UPDATE trên loại. Bản ghi
     * có businessKey trong {@code excludeBusinessKeys} bị loại
     * (chế độ cập nhật: trùng với chính bản ghi đang sửa là hợp
     * lệ). Mặc định rỗng cho stub/không-PostgreSQL.
     */
    default Set<Object> existingUniqueValues(ActorContext actor,
            String typeKey, String fieldName,
            Collection<?> values,
            Collection<String> excludeBusinessKeys) {
        return Set.of();
    }

    /** Tra đích theo business_key trong tenant; ngoài quyền = rỗng. */
    default Optional<RecordView> findByBusinessKey(
            ActorContext actor, String typeKey, String businessKey) {
        throw new UnsupportedOperationException(
                "findByBusinessKey cần kho bản ghi PostgreSQL");
    }

    /**
     * Tiền-khoá advisory các khoá create-or-get theo thứ tự chuẩn
     * hoá trước pha khoá hàng (chống deadlock trộn đích theo khoá
     * với đích có sẵn). Chỉ khoá trong giao dịch hiện tại, không
     * tạo bản ghi.
     */
    default void lockBusinessKeys(ActorContext actor,
            java.util.List<MovementApi.CreateOrGetCommand> commands) {
    }

    /** Đích create-or-get theo business_key, đua tạo phân xử bằng khoá. */
    default RecordView createOrGetByBusinessKey(
            ActorContext actor, MovementApi.CreateOrGetCommand command) {
        throw new UnsupportedOperationException(
                "createOrGetByBusinessKey cần kho bản ghi PostgreSQL");
    }
}
