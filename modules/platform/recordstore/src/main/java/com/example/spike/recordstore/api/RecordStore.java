package com.example.spike.recordstore.api;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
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

    Optional<RecordView> get(ActorContext actor, String typeKey, UUID id);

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
}
