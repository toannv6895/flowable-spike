package com.example.spike.recordstore.application;

import com.example.spike.engineshared.api.RecordActionPort;
import com.example.spike.engineshared.api.RecordFieldPort;
import com.example.spike.engineshared.api.RecordPortException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Impl platform của driven port lát B2 (ADR-0009): service task
 * BPMN/CMMN chạy hành động khai báo đã publish và DMN input nạp
 * field bản ghi, đều qua executor/store core generic hiện có —
 * movement/rollup đi qua bước khai báo của hành động.
 *
 * <p>Danh tính: mô hình đã deploy trong tenant là uỷ quyền thiết
 * kế của tenant đó (như các delegate platform hiện có chạy không
 * theo người dùng cuối); actor hệ thống có tên, nguồn PROCESS,
 * tenant lấy từ execution/case và không bao giờ chéo tenant.
 * Nhóm admin tenant để executor áp đúng định nghĩa đã publish;
 * hành động/bản ghi tenant khác vẫn không tồn tại với actor này.
 * Thu hẹp theo service identity riêng từng mô hình là carry-over
 * đã ghi ở ADR-0009.
 */
@Component
public class RecordPortAdapter implements RecordActionPort,
        RecordFieldPort {

    private static final String ADMIN_GROUP = "admin";
    private static final Set<String> SYSTEM_FIELDS = Set.of(
            "id", "status", "businessKey", "externalId",
            "rowVersion", "createdBy", "updatedBy");

    private final DataActionDefinitionService actions;
    private final RecordStore store;

    public RecordPortAdapter(DataActionDefinitionService actions,
                             RecordStore store) {
        this.actions = actions;
        this.store = store;
    }

    @Override
    public RecordActionPort.Result execute(
            RecordActionPort.Command command) {
        if (command == null || blank(command.tenantId())
                || blank(command.actionKey())
                || blank(command.idempotencyKey())) {
            throw new RecordPortException(
                    RecordPortException.ACTION_INVALID,
                    "Record action requires tenant, actionKey "
                            + "and idempotency key");
        }
        ActorContext actor = actor(command.tenantId(),
                "system:record-action");
        DataActionResult result;
        try {
            result = actions.execute(actor, command.actionKey(),
                    new DataActionDefinitionService.ExecuteRequest(
                            command.targetRecordId(), null,
                            command.safeInput(), null),
                    command.idempotencyKey());
        } catch (RecordStoreException e) {
            throw translate(e);
        }
        return new RecordActionPort.Result(
                String.valueOf(result.executionId()),
                result.actionKey(), result.actionVersion(),
                result.replayed(),
                result.target() == null ? null
                        : result.target().typeKey(),
                result.target() == null ? null
                        : String.valueOf(result.target().id()),
                ids(result.created()), ids(result.updated()),
                ids(result.deleted()));
    }

    @Override
    public Object loadField(String tenantId, String typeKey,
                            UUID recordId, String fieldKey) {
        if (blank(tenantId) || blank(typeKey)
                || recordId == null || blank(fieldKey)) {
            throw new RecordPortException(
                    RecordPortException.FIELD_INVALID,
                    "Record field binding requires tenant, "
                            + "typeKey, recordId and field");
        }
        ActorContext actor = actor(tenantId,
                "system:record-field");
        RecordView record;
        try {
            record = store.get(actor, typeKey, recordId)
                    .orElseThrow(() -> new RecordPortException(
                            RecordPortException.RECORD_NOT_FOUND,
                            "Record not found"));
        } catch (RecordStoreException e) {
            throw translate(e);
        }
        if (SYSTEM_FIELDS.contains(fieldKey)) {
            return switch (fieldKey) {
                case "id" -> String.valueOf(record.id());
                case "status" -> record.status();
                case "businessKey" -> record.businessKey();
                case "externalId" -> record.externalId();
                case "rowVersion" -> record.rowVersion();
                case "createdBy" -> record.createdBy();
                default -> record.updatedBy();
            };
        }
        RecordTypeDefinition definition = store
                .definition(actor, typeKey).orElse(null);
        if (definition == null
                || definition.field(fieldKey) == null) {
            throw new RecordPortException(
                    RecordPortException.FIELD_INVALID,
                    "Field '" + fieldKey + "' is not declared "
                            + "on record type '" + typeKey + "'");
        }
        return record.data() == null ? null
                : record.data().get(fieldKey);
    }

    private ActorContext actor(String tenantId, String userId) {
        return new ActorContext(tenantId.trim(), userId,
                Set.of(ADMIN_GROUP), ActorContext.Source.PROCESS);
    }

    private RecordPortException translate(
            RecordStoreException e) {
        String code = switch (e.errorCode()) {
            case ErrorCodes.ACTION_NOT_FOUND ->
                    RecordPortException.ACTION_NOT_FOUND;
            case ErrorCodes.NOT_FOUND ->
                    RecordPortException.RECORD_NOT_FOUND;
            default -> e.errorCode();
        };
        return new RecordPortException(code, e.getMessage(), e);
    }

    private List<String> ids(
            List<DataActionResult.RecordRef> refs) {
        return refs == null ? List.of()
                : refs.stream()
                        .map(ref -> String.valueOf(ref.id()))
                        .toList();
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
