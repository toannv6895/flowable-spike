package com.example.spike.dataobject.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.dataobject.api.DataObjectDefaults;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.ErrorCodes;
import com.example.spike.dataobject.domain.Actions;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.dataobject.infrastructure.persistence.LegacyInstanceMetaRepository;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapEntity;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapRepository;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkEntity;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkRepository;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Adapter dataobject → recordstore cho definition đã cắt chuyển
 * (trạng thái RECORD). API cũ không đổi mặt: id vẫn Long (qua ánh
 * xạ), data vẫn JSON number, version/createdAt gốc giữ nguyên qua
 * siêu dữ liệu, search/lookup giữ đúng ngữ nghĩa cũ (quét toàn bộ,
 * q là chuỗi con của JSON, filter so asText, thứ tự id tăng dần) —
 * cố ý không dùng truy vấn đẩy xuống DB của recordstore vì ngữ
 * nghĩa lọc cũ không thuộc allowlist trường/kiểu của API mới, đổi
 * sang sẽ là đổi hành vi im lặng. Hiệu năng search API cũ vốn đã là
 * quét toàn bộ; cổng E6 đo API mới.
 *
 * <p>Ghi chỉ vào recordstore. Bảng cũ không nhận ghi nghiệp vụ nào
 * ở trạng thái này; sổ sách adapter (ánh xạ id, siêu dữ liệu, bộ
 * cấp id, audit cũ, link) là ngoại lệ liệt kê trong gd1-devE.md.
 * Link tham chiếu ở lại bảng cũ khoá theo id cũ cả hai trạng thái.
 */
@Service
public class DataObjectRecordAdapter {

    private static final int SCAN_PAGE_SIZE = 200;
    private static final int MAX_SCAN_PAGES = 10_000;
    private static final int UPDATE_RETRIES = 3;
    static final String SYSTEM_ACTOR = "dataobject-internal";

    private final ObjectProvider<RecordStore> recordStoreProvider;
    private final MigrationMapRepository mapRepository;
    private final LegacyInstanceMetaRepository metaRepository;
    private final ReferenceLinkRepository linkRepository;
    private final LegacyIdAllocator idAllocator;
    private final RecordDataConverter converter;
    private final DataDictionaryService dictionaryService;
    private final DataObjectAuditWriter auditWriter;
    private final CurrentUserContext userContext;
    private final LegacyApiTelemetryImpl telemetry;

    public DataObjectRecordAdapter(ObjectProvider<RecordStore> recordStoreProvider,
                                   MigrationMapRepository mapRepository,
                                   LegacyInstanceMetaRepository metaRepository,
                                   ReferenceLinkRepository linkRepository,
                                   LegacyIdAllocator idAllocator,
                                   RecordDataConverter converter,
                                   DataDictionaryService dictionaryService,
                                   DataObjectAuditWriter auditWriter,
                                   CurrentUserContext userContext,
                                   LegacyApiTelemetryImpl telemetry) {
        this.recordStoreProvider = recordStoreProvider;
        this.mapRepository = mapRepository;
        this.metaRepository = metaRepository;
        this.linkRepository = linkRepository;
        this.idAllocator = idAllocator;
        this.converter = converter;
        this.dictionaryService = dictionaryService;
        this.auditWriter = auditWriter;
        this.userContext = userContext;
        this.telemetry = telemetry;
    }

    public boolean available() {
        return recordStoreProvider.getIfAvailable() != null;
    }

    RecordStore store() {
        RecordStore store = recordStoreProvider.getIfAvailable();
        if (store == null) {
            throw new DataObjectException(ErrorCodes.RECORD_STORE_UNAVAILABLE, 503,
                    "Record store is not available for migrated data objects");
        }
        return store;
    }

    /**
     * Actor phía record. Principal có mặt: giữ nguyên user/groups,
     * cộng nhóm tổng hợp nếu definition cũ mở cho cả tenant.
     * Principal vắng mặt chỉ đến từ gọi nội bộ/engine (REST luôn gắn
     * principal, kể cả anonymous): hành vi cũ là bỏ qua allowedGroups
     * trong tenant mặc định, adapter giữ đúng phạm vi đó bằng actor
     * hệ thống có tên + đúng allowedGroups của definition, và đếm
     * telemetry riêng — không mở rộng quyền, không giấu vết.
     */
    ActorContext actor(String tenantId, DataObjectDefinition definition) {
        CurrentUserContext.Principal principal = userContext.get();
        Set<String> groups = new HashSet<>();
        String userId;
        if (principal == null) {
            telemetry.recordSystemActorCall();
            userId = SYSTEM_ACTOR;
            groups.addAll(DefinitionConverter.recordAllowedGroups(definition));
        } else {
            userId = principal.userId() == null || principal.userId().isBlank()
                    ? DataObjectDefaults.ANONYMOUS_USER : principal.userId();
            if (principal.groups() != null) {
                groups.addAll(principal.groups());
            }
            if (definition.safeAllowedGroups().isEmpty()) {
                groups.add(DefinitionConverter.LEGACY_OPEN_GROUP);
            }
        }
        return new ActorContext(tenantId, userId, groups, ActorContext.Source.API);
    }

    /** Actor công cụ chuyển đổi: đặc quyền vận hành, caller cổng quyền. */
    ActorContext migrationActor(String tenantId, DataObjectDefinition definition,
                                String actorId) {
        Set<String> groups = new HashSet<>(
                DefinitionConverter.recordAllowedGroups(definition));
        String userId = actorId == null || actorId.isBlank() ? SYSTEM_ACTOR : actorId;
        return new ActorContext(tenantId, userId, groups,
                ActorContext.Source.MIGRATION);
    }

    Set<String> numericFields(String tenantId, DataObjectDefinition definition) {
        if (definition.dictionaryKey() == null || definition.typeName() == null) {
            return Set.of();
        }
        try {
            DataDictionaryDefinition dictionary = dictionaryService
                    .getRequired(tenantId, definition.dictionaryKey());
            DataDictionaryDefinition.TypeDef type = dictionary.type(definition.typeName());
            if (type == null) {
                return Set.of();
            }
            Set<String> numeric = new HashSet<>();
            type.safeFields().forEach(field -> {
                if (RecordDataConverter.NUMERIC_TYPE_REFS.contains(field.typeRef())) {
                    numeric.add(field.name());
                }
            });
            return numeric;
        } catch (RuntimeException e) {
            // Đọc phía cũ không cần dictionary; thiếu dictionary thì
            // số dạng chuỗi giữ nguyên dạng chuỗi (lệch đã ghi nhận),
            // ghi vẫn bị dictionary validation phía cũ chặn trước.
            return Set.of();
        }
    }

    public DataObjectInstance create(String tenantId, DataObjectDefinition definition,
                                     JsonNode data) {
        ActorContext actor = actor(tenantId, definition);
        RecordView created = call(() -> store().create(actor,
                new RecordCommands.CreateRecordCommand(definition.key(), null, null,
                        textField(data, definition.lookupKeyField()),
                        textField(data, definition.externalIdField()),
                        converter.toRecordData(data, numericFields(tenantId, definition)))));
        long legacyId = idAllocator.allocate(tenantId, definition.key(), created.id(),
                0, created.createdAt(), created.createdBy());
        audit(tenantId, definition.key(), legacyId, Actions.CREATE,
                "created " + created.externalId());
        return toInstance(tenantId, definition, created, legacyId);
    }

    public DataObjectInstance get(String tenantId, DataObjectDefinition definition,
                                  Long id) {
        return toInstance(tenantId, definition, requireRecord(tenantId, definition, id), id);
    }

    public DataObjectInstance lookup(String tenantId, DataObjectDefinition definition,
                                     String externalId) {
        // UpdateRecordCommand không mang business/external key và định
        // nghĩa record không đánh dấu trường nào là khoá đó, nên cột
        // external_id phía record có thể cũ hơn data sau update đổi
        // khoá. Adapter suy khoá từ data như phía cũ; unique phía
        // record trên khoá đã đổi là khoảng trống hợp đồng ghi trong
        // gd1-devE.md cho integrator/lát D.
        return scanAll(tenantId, definition, actor(tenantId, definition)).stream()
                .filter(view -> externalId != null && externalId.equals(
                        effectiveExternalId(tenantId, definition, view)))
                .min(Comparator.comparingLong(view -> legacyId(tenantId, definition, view)))
                .map(view -> toInstance(tenantId, definition, view,
                        legacyId(tenantId, definition, view)))
                .orElseThrow(() -> new DataObjectException(ErrorCodes.INSTANCE_NOT_FOUND, 404,
                        "No " + definition.key() + " instance with externalId " + externalId));
    }

    public DataObjectInstance.Page search(String tenantId, DataObjectDefinition definition,
                                          String query, Map<String, String> filters,
                                          int page, int size) {
        int pageSize = Math.min(Math.max(1, size), DataObjectDefaults.MAX_PAGE_SIZE);
        int pageIndex = Math.max(0, page);
        List<DataObjectInstance> all = listAll(tenantId, definition).stream()
                .filter(instance -> matches(instance, query, filters))
                .toList();
        int from = Math.min(pageIndex * pageSize, all.size());
        int to = Math.min(from + pageSize, all.size());
        return new DataObjectInstance.Page(all.subList(from, to), pageIndex, pageSize,
                all.size());
    }

    public List<DataObjectInstance> listAll(String tenantId,
                                            DataObjectDefinition definition) {
        return scanAll(tenantId, definition, actor(tenantId, definition)).stream()
                .map(view -> toInstance(tenantId, definition, view,
                        legacyId(tenantId, definition, view)))
                .sorted(Comparator.comparing(DataObjectInstance::id))
                .toList();
    }

    public DataObjectInstance update(String tenantId, DataObjectDefinition definition,
                                     Long id, JsonNode data) {
        ActorContext actor = actor(tenantId, definition);
        UUID recordId = requireMapping(tenantId, definition, id).getNewId();
        RecordStoreException lastConflict = null;
        for (int attempt = 0; attempt < UPDATE_RETRIES; attempt++) {
            RecordView current = call(() -> store().get(actor, definition.key(), recordId))
                    .filter(view -> view.deletedAt() == null)
                    .orElseThrow(() -> notFound(id));
            try {
                RecordView updated = store().update(actor,
                        new RecordCommands.UpdateRecordCommand(recordId,
                                current.rowVersion(),
                                converter.toRecordData(data,
                                        numericFields(tenantId, definition))));
                audit(tenantId, definition.key(), id, Actions.UPDATE,
                        "updated " + updated.externalId());
                return toInstance(tenantId, definition, updated, id);
            } catch (RecordStoreException e) {
                if (!com.example.spike.recordstore.api.ErrorCodes.VERSION_CONFLICT
                        .equals(e.errorCode())) {
                    throw mapError(e, id);
                }
                // API cũ là ghi-đè-không-kiểm-version; xung đột rowVersion
                // phía record được thử lại với bản mới nhất để giữ ngữ
                // nghĩa đó, thay vì phơi 409 mới ra API cũ.
                lastConflict = e;
            }
        }
        throw mapError(lastConflict, id);
    }

    /**
     * Version-conditional record update (QA Q2 S3): no retry onto
     * the fresh row — a version mismatch or a rowVersion conflict
     * is a 409, so a batch loser never overwrites the winner.
     */
    public DataObjectInstance updateExpected(String tenantId,
            DataObjectDefinition definition, Long id, JsonNode data,
            int expectedVersion) {
        ActorContext actor = actor(tenantId, definition);
        RecordView current = requireRecord(tenantId, definition, id);
        int currentVersion = toInstance(tenantId, definition, current, id)
                .version();
        if (currentVersion != expectedVersion) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        try {
            RecordView updated = store().update(actor,
                    new RecordCommands.UpdateRecordCommand(current.id(),
                            current.rowVersion(),
                            converter.toRecordData(data,
                                    numericFields(tenantId, definition))));
            audit(tenantId, definition.key(), id, Actions.UPDATE,
                    "updated " + updated.externalId());
            return toInstance(tenantId, definition, updated, id);
        } catch (RecordStoreException e) {
            if (com.example.spike.recordstore.api.ErrorCodes.VERSION_CONFLICT
                    .equals(e.errorCode())) {
                throw new DataObjectException(ErrorCodes.INSTANCE_INVALID,
                        409, "Data object instance " + id
                                + " was modified concurrently");
            }
            throw mapError(e, id);
        }
    }

    public void deleteExpected(String tenantId, DataObjectDefinition definition,
                               Long id, int expectedVersion) {
        ActorContext actor = actor(tenantId, definition);
        RecordView current = requireRecord(tenantId, definition, id);
        int currentVersion = toInstance(tenantId, definition, current, id)
                .version();
        if (currentVersion != expectedVersion) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        try {
            call(() -> store().delete(actor,
                    new RecordCommands.DeleteRecordCommand(current.id(),
                            current.rowVersion())));
        } catch (DataObjectException e) {
            if (e.getStatus() == 409) {
                throw e;
            }
            throw e;
        }
        audit(tenantId, definition.key(), id, Actions.DELETE,
                "deleted " + current.externalId());
    }

    public void delete(String tenantId, DataObjectDefinition definition, Long id) {
        ActorContext actor = actor(tenantId, definition);
        RecordView current = requireRecord(tenantId, definition, id);
        call(() -> store().delete(actor,
                new RecordCommands.DeleteRecordCommand(current.id(),
                        current.rowVersion())));
        // Link không xoá vật lý: rollback phải khôi phục được nguyên
        // trạng. Endpoint links che link của bản ghi đã xoá mềm để
        // mặt API cũ không đổi.
        audit(tenantId, definition.key(), id, Actions.DELETE,
                "deleted " + current.externalId());
    }

    /** Toàn bộ bản ghi sống của loại, qua phân trang cursor API mới. */
    List<RecordView> scanAll(String tenantId, DataObjectDefinition definition,
                             ActorContext actor) {
        List<RecordView> all = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < MAX_SCAN_PAGES; page++) {
            String currentCursor = cursor;
            RecordPage result = call(() -> store().query(actor, definition.key(),
                    new RecordQuery(null, List.of(), currentCursor, SCAN_PAGE_SIZE, null)));
            result.items().stream()
                    .filter(view -> view.deletedAt() == null)
                    .forEach(all::add);
            cursor = result.nextCursor();
            if (cursor == null || result.items().isEmpty()) {
                return all;
            }
        }
        throw new DataObjectException(ErrorCodes.RECORD_STORE_UNAVAILABLE, 503,
                "Record scan exceeded page limit for " + definition.key());
    }

    RecordView requireRecord(String tenantId, DataObjectDefinition definition, Long id) {
        UUID recordId = requireMapping(tenantId, definition, id).getNewId();
        return call(() -> store().get(actor(tenantId, definition),
                definition.key(), recordId))
                .filter(view -> view.deletedAt() == null)
                .orElseThrow(() -> notFound(id));
    }

    private MigrationMapEntity requireMapping(String tenantId,
                                              DataObjectDefinition definition, Long id) {
        // Khác phía cũ (tra theo tenant + id, bỏ qua definition): adapter
        // bắt buộc id thuộc đúng definition trong đường dẫn. Đây là sửa
        // rò chéo definition trong cùng tenant, chỉ ở trạng thái RECORD,
        // ghi trong bảng phân kỳ gd1-devE.md.
        return mapRepository.findByLegacyId(tenantId, definition.key(),
                        Long.toString(id))
                .orElseThrow(() -> notFound(id));
    }

    long legacyId(String tenantId, DataObjectDefinition definition, RecordView view) {
        return idAllocator.allocate(tenantId, definition.key(), view.id(), 0,
                view.createdAt(), view.createdBy());
    }

    DataObjectInstance toInstance(String tenantId, DataObjectDefinition definition,
                                  RecordView view, long legacyId) {
        var meta = metaRepository.findMeta(tenantId, definition.key(),
                Long.toString(legacyId));
        long version = view.rowVersion()
                + meta.map(m -> m.getVersionOffset()).orElse(0L);
        JsonNode legacyData = converter.toLegacyData(view.data(),
                numericFields(tenantId, definition));
        return new DataObjectInstance(legacyId, definition.key(), tenantId,
                firstText(textField(legacyData, definition.externalIdField()),
                        view.externalId()),
                firstText(textField(legacyData, definition.lookupKeyField()),
                        view.businessKey()),
                legacyData,
                (int) Math.min(version, Integer.MAX_VALUE),
                meta.map(m -> m.getCreatedAt()).filter(java.util.Objects::nonNull)
                        .orElse(view.createdAt()),
                view.updatedAt(),
                meta.map(m -> m.getCreatedBy()).filter(java.util.Objects::nonNull)
                        .orElse(view.createdBy()),
                view.updatedBy(),
                links(tenantId, legacyId));
    }

    String effectiveExternalId(String tenantId, DataObjectDefinition definition,
                               RecordView view) {
        JsonNode legacyData = converter.toLegacyData(view.data(),
                numericFields(tenantId, definition));
        return firstText(textField(legacyData, definition.externalIdField()),
                view.externalId());
    }

    String effectiveBusinessKey(String tenantId, DataObjectDefinition definition,
                                RecordView view) {
        JsonNode legacyData = converter.toLegacyData(view.data(),
                numericFields(tenantId, definition));
        return firstText(textField(legacyData, definition.lookupKeyField()),
                view.businessKey());
    }

    private String firstText(String preferred, String fallback) {
        return preferred != null ? preferred : fallback;
    }

    List<DataObjectInstance.IdentityLink> links(String tenantId, long legacyId) {
        return linkRepository.findByTenantIdAndInstanceIdOrderByIdAsc(tenantId, legacyId)
                .stream().map(DataObjectRecordAdapter::toLink).toList();
    }

    static DataObjectInstance.IdentityLink toLink(ReferenceLinkEntity entity) {
        return new DataObjectInstance.IdentityLink(entity.getLinkType(),
                entity.getTargetType(), entity.getTargetId(),
                entity.getCreatedBy(), entity.getCreatedAt());
    }

    private boolean matches(DataObjectInstance instance, String query,
                            Map<String, String> filters) {
        if (query != null && !query.isBlank()
                && !instance.data().toString().toLowerCase()
                        .contains(query.toLowerCase())) {
            return false;
        }
        for (Map.Entry<String, String> filter : filters.entrySet()) {
            JsonNode value = instance.data().get(filter.getKey());
            if (value == null || !filter.getValue().equals(value.asText())) {
                return false;
            }
        }
        return true;
    }

    private void audit(String tenantId, String definitionKey, Long instanceId,
                       String action, String summary) {
        try {
            auditWriter.record(new AuditLogEntity(tenantId, definitionKey,
                    instanceId, action, actorName(), summary));
        } catch (Exception ignored) {
            // audit không chặn nghiệp vụ, như phía cũ
        }
    }

    private String actorName() {
        CurrentUserContext.Principal principal = userContext.get();
        return principal == null ? DataObjectDefaults.ANONYMOUS_USER : principal.userId();
    }

    private String textField(JsonNode data, String field) {
        if (data == null || field == null) {
            return null;
        }
        JsonNode value = data.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private DataObjectException notFound(Long id) {
        return new DataObjectException(ErrorCodes.INSTANCE_NOT_FOUND, 404,
                "Data object instance " + id + " not found");
    }

    /** Dịch lỗi recordstore về mã/trạng thái API cũ đã có. */
    DataObjectException mapError(RecordStoreException e, Long id) {
        if (e == null) {
            return new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        return switch (e.errorCode()) {
            case com.example.spike.recordstore.api.ErrorCodes.NOT_FOUND -> notFound(id);
            case com.example.spike.recordstore.api.ErrorCodes.UNIQUE_VIOLATION ->
                    new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                            "Duplicate business or external key for data object instance");
            case com.example.spike.recordstore.api.ErrorCodes.REQUIRES_POSTGRES ->
                    new DataObjectException(ErrorCodes.RECORD_STORE_UNAVAILABLE, 503,
                            "Record store requires PostgreSQL");
            case com.example.spike.recordstore.api.ErrorCodes.VERSION_CONFLICT,
                    com.example.spike.recordstore.api.ErrorCodes
                            .ACTION_LOCK_CONFLICT ->
                    new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                            "Data object instance " + id
                                    + " was modified concurrently");
            default -> new DataObjectException(ErrorCodes.INSTANCE_INVALID, 400,
                    e.getMessage());
        };
    }

    private <T> T call(java.util.function.Supplier<T> operation) {
        try {
            return operation.get();
        } catch (RecordStoreException e) {
            throw mapError(e, null);
        }
    }
}
