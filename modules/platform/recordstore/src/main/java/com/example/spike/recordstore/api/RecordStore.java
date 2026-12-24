package com.example.spike.recordstore.api;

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
