package com.example.spike.dataobject.application;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectMigrationService;
import com.example.spike.dataobject.api.ErrorCodes;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectDefinitionRepository;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceRepository;
import com.example.spike.dataobject.infrastructure.persistence.LegacyInstanceMetaEntity;
import com.example.spike.dataobject.infrastructure.persistence.LegacyInstanceMetaRepository;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapEntity;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapRepository;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Công cụ chuyển đổi dataobject → record core. Xem hợp đồng
 * {@link DataObjectMigrationService} cho nguyên tắc một chủ ghi,
 * không dual-write, rollback mất mát bằng 0.
 *
 * <p>Sao chép là upsert theo ánh xạ id ghi-trước: chạy lại sau sự cố,
 * cắt chuyển lại sau rollback, đều hội tụ thay vì nhân bản. Mọi
 * biến đổi giá trị đều đếm trong báo cáo; bản ghi bẩn không bị ép
 * kiểu im lặng và không dừng ở lỗi đầu tiên.
 */
@Service
public class DataObjectMigrationServiceImpl implements DataObjectMigrationService {

    private static final int BATCH_SIZE = 500;
    private static final int DIRTY_REPORT_CAP = 200;

    private final DataObjectDefinitionRepository definitionRepository;
    private final DataObjectInstanceRepository instanceRepository;
    private final MigrationMapRepository mapRepository;
    private final LegacyInstanceMetaRepository metaRepository;
    private final DataDictionaryService dictionaryService;
    private final DefinitionConverter definitionConverter;
    private final RecordDataConverter dataConverter;
    private final DataObjectRecordAdapter adapter;
    private final CutoverStateService cutoverState;
    private final ObjectProvider<RecordDefinitionService> recordDefinitions;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataObjectMigrationServiceImpl(
            DataObjectDefinitionRepository definitionRepository,
            DataObjectInstanceRepository instanceRepository,
            MigrationMapRepository mapRepository,
            LegacyInstanceMetaRepository metaRepository,
            DataDictionaryService dictionaryService,
            DefinitionConverter definitionConverter,
            RecordDataConverter dataConverter,
            DataObjectRecordAdapter adapter,
            CutoverStateService cutoverState,
            ObjectProvider<RecordDefinitionService> recordDefinitions,
            JdbcTemplate jdbcTemplate) {
        this.definitionRepository = definitionRepository;
        this.instanceRepository = instanceRepository;
        this.mapRepository = mapRepository;
        this.metaRepository = metaRepository;
        this.dictionaryService = dictionaryService;
        this.definitionConverter = definitionConverter;
        this.dataConverter = dataConverter;
        this.adapter = adapter;
        this.cutoverState = cutoverState;
        this.recordDefinitions = recordDefinitions;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public CutoverState state(String tenantId, String definitionKey) {
        return cutoverState.state(tenantId, definitionKey);
    }

    /** Kết quả quét phía cũ dùng chung cho dry-run/apply/verify. */
    private record LegacyScan(DataObjectDefinition definition,
                              DefinitionConverter.Result converted,
                              long totalCount, Set<Long> dirtyIds,
                              List<DirtyInstance> dirty, long dirtyTotal,
                              List<String> warnings,
                              Map<String, Long> transformations,
                              String cleanChecksum, long cleanCount,
                              Map<Long, String> checksumById) {
    }

    /**
     * Checksum excluding derived (computed/default) fields: the
     * record store recomputes them on copy, legacy rows may lack or
     * stale them, so including them made every excludeDirty apply
     * with a computed field checksum-mismatch and brick in
     * MIGRATING (QA Q2).
     */
    private String checksumLegacy(JsonNode data, LegacyScan scan) {
        return checksumLegacy(data, scan.converted());
    }

    private String checksumLegacy(JsonNode data,
                                  DefinitionConverter.Result converted) {
        if (data == null || !data.isObject()
                || converted.derivedFields().isEmpty()) {
            return dataConverter.checksum(data, converted.numericFields());
        }
        var copy = (tools.jackson.databind.node.ObjectNode) data.deepCopy();
        converted.derivedFields().forEach(copy::remove);
        return dataConverter.checksum(copy, converted.numericFields());
    }

    private String checksumRecord(Map<String, Object> data, LegacyScan scan) {
        JsonNode legacy = dataConverter.toLegacyData(data,
                scan.converted().numericFields());
        return checksumLegacy(legacy, scan);
    }

    @Override
    public MigrationReport dryRun(String tenantId, String definitionKey) {
        LegacyScan scan = scanLegacy(tenantId, definitionKey);
        List<String> warnings = new ArrayList<>(scan.warnings());
        if (scan.definition().serviceBacked()) {
            warnings.add("SERVICE_BACKED: storage is an external service; "
                    + "cutover does not apply, owner stays the service");
        }
        return report(tenantId, definitionKey, state(tenantId, definitionKey), true,
                scan, 0, 0, warnings, null, false, List.of(),
                scan.dirtyTotal() == 0
                        ? "Dry run clean: ready to apply"
                        : "Dry run found " + scan.dirtyTotal()
                                + " dirty instance(s); apply is blocked unless "
                                + "excludeDirty is set explicitly");
    }

    @Override
    public MigrationReport apply(String tenantId, String definitionKey,
                                 String actorId, boolean excludeDirty) {
        CutoverState current = state(tenantId, definitionKey);
        if (current == CutoverState.RECORD) {
            return verify(tenantId, definitionKey);
        }
        if (current == CutoverState.ROLLING_BACK) {
            // Escape hatch: abandon the rollback (record stays the
            // single writer) and report the verified state instead
            // of bricking writes in ROLLING_BACK.
            abort(tenantId, definitionKey, actorId);
            return verify(tenantId, definitionKey);
        }
        LegacyScan scan = scanLegacy(tenantId, definitionKey);
        if (scan.definition().serviceBacked()) {
            throw new DataObjectException(ErrorCodes.MIGRATION_STATE_CONFLICT, 409,
                    "Data object " + definitionKey
                            + " is service-backed and cannot be migrated");
        }
        if (scan.dirtyTotal() > 0 && !excludeDirty) {
            return report(tenantId, definitionKey, current, false, scan, 0, 0,
                    scan.warnings(), null, false, List.of(),
                    "Apply blocked: " + scan.dirtyTotal()
                            + " dirty instance(s); fix them or rerun with "
                            + "excludeDirty to leave them behind in the legacy table");
        }
        RecordDefinitionService definitions = recordDefinitions.getIfAvailable();
        if (definitions == null || !adapter.available()) {
            throw new DataObjectException(ErrorCodes.RECORD_STORE_UNAVAILABLE, 503,
                    "Record core is not available; cutover not started");
        }
        if (current == CutoverState.LEGACY) {
            cutoverState.transition(tenantId, definitionKey,
                    CutoverState.MIGRATING, actorId);
        }

        List<String> warnings = new ArrayList<>(scan.warnings());
        try {
            publishDefinition(tenantId, scan, definitions, actorId, warnings);
        } catch (RecordModelException e) {
            return report(tenantId, definitionKey, CutoverState.MIGRATING, false,
                    scan, 0, 0, warnings, null, false, excludedIds(scan, excludeDirty),
                    "Definition publish rejected (" + e.errorCode() + "): "
                            + e.getMessage() + " " + e.details()
                            + "; state stays MIGRATING, "
                            + "fix and rerun apply or abort");
        }

        ActorContext actor = adapter.migrationActor(tenantId, scan.definition(), actorId);
        List<DirtyInstance> failures = new ArrayList<>();
        long migrated = copyToRecord(tenantId, scan, actor, failures);
        if (!failures.isEmpty()) {
            List<DirtyInstance> dirty = new ArrayList<>(scan.dirty());
            dirty.addAll(failures);
            return new MigrationReport(tenantId, definitionKey,
                    CutoverState.MIGRATING, false, scan.totalCount(), migrated,
                    migrated, cap(dirty), scan.dirtyTotal() + failures.size(),
                    warnings, scan.transformations(), scan.cleanChecksum(), null,
                    false, excludedIds(scan, excludeDirty),
                    failures.size() + " instance(s) failed to copy; state stays "
                            + "MIGRATING, rerun apply to resume or abort");
        }

        String recordChecksum = recordChecksum(tenantId, scan, actor, warnings);
        boolean match = scan.cleanChecksum().equals(recordChecksum);
        if (!match) {
            return report(tenantId, definitionKey, CutoverState.MIGRATING, false,
                    scan, migrated, migrated, warnings, recordChecksum, false,
                    excludedIds(scan, excludeDirty),
                    "Checksum mismatch after copy; state stays MIGRATING, "
                            + "run verify to locate divergence or abort");
        }
        cutoverState.transition(tenantId, definitionKey, CutoverState.RECORD, actorId);
        cutoverState.markCutover(tenantId, definitionKey, recordChecksum, migrated,
                actorId);
        return report(tenantId, definitionKey, CutoverState.RECORD, false, scan,
                migrated, migrated, warnings, recordChecksum, true,
                excludedIds(scan, excludeDirty),
                "Cutover complete: record store is the single writer, legacy "
                        + "table kept read-only for rollback");
    }

    @Override
    public MigrationReport rollback(String tenantId, String definitionKey,
                                    String actorId) {
        CutoverState current = state(tenantId, definitionKey);
        if (current == CutoverState.LEGACY) {
            return dryRun(tenantId, definitionKey);
        }
        if (current == CutoverState.MIGRATING) {
            // Rollback of an unfinished cutover is an abort: legacy
            // becomes the single writer again, copied records are
            // orphaned, writes unpause (QA Q2 bricked MIGRATING).
            return abort(tenantId, definitionKey, actorId);
        }
        if (!adapter.available()) {
            throw new DataObjectException(ErrorCodes.RECORD_STORE_UNAVAILABLE, 503,
                    "Record store is not available; rollback not started");
        }
        LegacyScan scan = scanLegacy(tenantId, definitionKey);
        if (current == CutoverState.RECORD) {
            cutoverState.transition(tenantId, definitionKey,
                    CutoverState.ROLLING_BACK, actorId);
        }
        ActorContext actor = adapter.migrationActor(tenantId, scan.definition(), actorId);
        List<RecordView> live = adapter.scanAll(tenantId, scan.definition(), actor);
        Set<UUID> liveIds = new HashSet<>();
        RecordDataConverter.ChecksumAccumulator recordSums =
                new RecordDataConverter.ChecksumAccumulator();
        List<Map.Entry<Long, RecordView>> byLegacyId = new ArrayList<>();
        for (RecordView view : live) {
            liveIds.add(view.id());
            long legacyId = adapter.legacyId(tenantId, scan.definition(), view);
            byLegacyId.add(Map.entry(legacyId, view));
        }
        byLegacyId.sort(Map.Entry.comparingByKey());
        for (Map.Entry<Long, RecordView> entry : byLegacyId) {
            writeBackToLegacy(tenantId, scan, entry.getKey(), entry.getValue());
            recordSums.add(entry.getKey(),
                    checksumRecord(entry.getValue().data(), scan));
        }
        // Bản ghi đã xoá mềm phía record thành xoá hàng phía cũ.
        // Ánh xạ không có bản ghi sống chỉ sinh ra từ xoá sau cắt
        // chuyển: bản ghi bẩn bị loại trừ chưa từng có ánh xạ.
        for (MigrationMapEntity mapping
                : mapRepository.findByDefinition(tenantId, definitionKey)) {
            if (!liveIds.contains(mapping.getNewId())) {
                instanceRepository.findByTenantIdAndId(tenantId, mapping.legacyId())
                        .ifPresent(instanceRepository::delete);
            }
        }
        LegacyScan after = scanLegacy(tenantId, definitionKey);
        // Dirty rows excluded at cutover never left the legacy table;
        // their presence after rollback is the expected restore, not
        // divergence. Match on the clean subset checksum.
        boolean match = after.cleanChecksum().equals(recordSums.aggregate());
        List<Long> excluded = after.dirtyIds().stream().sorted().toList();
        if (!match) {
            return report(tenantId, definitionKey, CutoverState.ROLLING_BACK, false,
                    after, live.size(), live.size(), after.warnings(),
                    recordSums.aggregate(), false, excluded,
                    "Rollback checksum mismatch; state stays ROLLING_BACK, "
                            + "rerun rollback to resume or abort to RECORD");
        }
        advanceLegacyIdSequence();
        cutoverState.transition(tenantId, definitionKey, CutoverState.LEGACY, actorId);
        return report(tenantId, definitionKey, CutoverState.LEGACY, false, after,
                live.size(), live.size(), after.warnings(),
                recordSums.aggregate(), true, excluded,
                "Rollback complete: legacy table is the single writer again "
                        + "(including " + excluded.size() + " excluded dirty "
                        + "row(s)), record data retained for a future cutover");
    }

    @Override
    public MigrationReport abort(String tenantId, String definitionKey,
                                 String actorId) {
        CutoverState current = state(tenantId, definitionKey);
        if (current == CutoverState.ROLLING_BACK) {
            cutoverState.transition(tenantId, definitionKey,
                    CutoverState.RECORD, actorId);
            MigrationReport report = verify(tenantId, definitionKey);
            return new MigrationReport(report.tenantId(),
                    report.definitionKey(), CutoverState.RECORD, false,
                    report.legacyCount(), report.recordCount(),
                    report.migratedCount(), report.dirty(),
                    report.dirtyTotal(), report.warnings(),
                    report.transformations(), report.legacyChecksum(),
                    report.recordChecksum(), report.checksumMatch(),
                    report.excludedLegacyIds(),
                    "Rollback aborted: record store is the single writer "
                            + "again; rerun rollback to copy back");
        }
        if (current != CutoverState.MIGRATING) {
            throw conflict(definitionKey, current);
        }
        cutoverState.transition(tenantId, definitionKey, CutoverState.LEGACY, actorId);
        MigrationReport report = dryRun(tenantId, definitionKey);
        return new MigrationReport(report.tenantId(), report.definitionKey(),
                CutoverState.LEGACY, false, report.legacyCount(),
                report.recordCount(), report.migratedCount(), report.dirty(),
                report.dirtyTotal(), report.warnings(), report.transformations(),
                report.legacyChecksum(), report.recordChecksum(),
                report.checksumMatch(), report.excludedLegacyIds(),
                "Cutover aborted: legacy table is the single writer; copied "
                        + "records are orphaned without an owner and id mapping "
                        + "is kept so a later apply resumes in place");
    }

    @Override
    public MigrationReport verify(String tenantId, String definitionKey) {
        LegacyScan scan = scanLegacy(tenantId, definitionKey);
        List<String> warnings = new ArrayList<>(scan.warnings());
        List<DirtyInstance> divergence = new ArrayList<>();
        if (!adapter.available()) {
            warnings.add("RECORD_STORE_UNAVAILABLE: dual-read compare skipped");
            return report(tenantId, definitionKey, state(tenantId, definitionKey),
                    false, scan, 0, 0, warnings, null, false, List.of(),
                    "Verify incomplete: record store unavailable");
        }
        ActorContext actor = adapter.migrationActor(tenantId, scan.definition(), null);
        List<RecordView> live;
        try {
            live = adapter.scanAll(tenantId, scan.definition(), actor);
        } catch (RuntimeException e) {
            warnings.add("RECORD_DEFINITION_NOT_PUBLISHED: " + e.getMessage());
            return report(tenantId, definitionKey, state(tenantId, definitionKey),
                    false, scan, 0, 0, warnings, null, false, List.of(),
                    "Verify incomplete: record definition not published yet");
        }
        Map<UUID, RecordView> liveById = new HashMap<>();
        live.forEach(view -> liveById.put(view.id(), view));
        Map<Long, MigrationMapEntity> mappingByLegacyId = new HashMap<>();
        mapRepository.findByDefinition(tenantId, definitionKey)
                .forEach(m -> mappingByLegacyId.put(m.legacyId(), m));

        RecordDataConverter.ChecksumAccumulator recordSums =
                new RecordDataConverter.ChecksumAccumulator();
        List<Map.Entry<Long, RecordView>> mapped = new ArrayList<>();
        for (MigrationMapEntity mapping : mappingByLegacyId.values()) {
            RecordView view = liveById.get(mapping.getNewId());
            if (view != null) {
                mapped.add(Map.entry(mapping.legacyId(), view));
            }
        }
        mapped.sort(Map.Entry.comparingByKey());
        Set<Long> mappedLegacyIds = new HashSet<>();
        for (Map.Entry<Long, RecordView> entry : mapped) {
            mappedLegacyIds.add(entry.getKey());
            String recordSum = checksumRecord(entry.getValue().data(), scan);
            recordSums.add(entry.getKey(), recordSum);
            String legacySum = scan.checksumById().get(entry.getKey());
            if (legacySum == null) {
                divergence.add(new DirtyInstance(entry.getKey(),
                        "MISSING_IN_LEGACY",
                        "record exists but legacy row is absent or unparseable"));
            } else if (!legacySum.equals(recordSum)) {
                divergence.add(new DirtyInstance(entry.getKey(), "CHECKSUM_DIFF",
                        "legacy and record data diverge"));
            }
        }
        for (Long legacyId : scan.checksumById().keySet()) {
            if (!mappedLegacyIds.contains(legacyId)
                    && !scan.dirtyIds().contains(legacyId)) {
                divergence.add(new DirtyInstance(legacyId, "MISSING_IN_RECORD",
                        "legacy row has no live mapped record"));
            }
        }
        long extra = live.stream()
                .filter(view -> mappingByLegacyId.values().stream()
                        .noneMatch(m -> m.getNewId().equals(view.id())))
                .count();
        if (extra > 0) {
            warnings.add("EXTRA_IN_RECORD: " + extra
                    + " record(s) without legacy mapping (created via new API); "
                    + "adapter allocates legacy ids when surfacing them");
        }
        boolean match = divergence.isEmpty()
                && scan.cleanChecksum().equals(recordSums.aggregate());
        List<DirtyInstance> dirty = new ArrayList<>(scan.dirty());
        dirty.addAll(divergence);
        return new MigrationReport(tenantId, definitionKey,
                state(tenantId, definitionKey), false, scan.totalCount(),
                live.size(), mapped.size(), cap(dirty),
                scan.dirtyTotal() + divergence.size(), warnings,
                scan.transformations(), scan.cleanChecksum(),
                recordSums.aggregate(), match,
                scan.dirtyIds().stream().sorted().toList(),
                match ? "Dual-read verify clean: both sides agree"
                        + (scan.dirtyTotal() > 0
                                ? " (" + scan.dirtyTotal()
                                        + " dirty row(s) excluded in legacy)"
                                : "")
                        : state(tenantId, definitionKey) == CutoverState.RECORD
                                ? "Dual-read verify divergence in RECORD state "
                                        + "is writes since cutover against the "
                                        + "legacy snapshot; see dirty list"
                                : "Dual-read verify found divergence; "
                                        + "see dirty list");
    }

    // ---------- internals ----------

    private LegacyScan scanLegacy(String tenantId, String definitionKey) {
        DataObjectDefinition definition = requireDefinition(tenantId, definitionKey);
        DataDictionaryDefinition dictionary = resolveDictionary(tenantId, definition);
        DefinitionConverter.Result converted =
                definitionConverter.convert(definition, dictionary);
        List<String> warnings = new ArrayList<>(converted.warnings());
        List<DirtyInstance> dirty = new ArrayList<>();
        Set<Long> dirtyIds = new HashSet<>();
        Map<String, Long> transformations = new LinkedHashMap<>();
        Map<Long, String> checksumById = new LinkedHashMap<>();
        RecordDataConverter.ChecksumAccumulator cleanSums =
                new RecordDataConverter.ChecksumAccumulator();
        Map<String, Long> seenExternal = new HashMap<>();
        Map<String, Long> seenBusiness = new HashMap<>();
        Map<String, Map<String, Long>> seenUnique = new HashMap<>();
        long total = 0;
        long afterId = 0;
        boolean validationUnavailableWarned = false;

        while (true) {
            List<DataObjectInstanceEntity> batch = instanceRepository
                    .findByTenantIdAndDefinitionKeyAndIdGreaterThanOrderByIdAsc(
                            tenantId, definitionKey, afterId,
                            PageRequest.of(0, BATCH_SIZE));
            if (batch.isEmpty()) {
                break;
            }
            for (DataObjectInstanceEntity entity : batch) {
                total++;
                afterId = entity.getId();
                List<DirtyInstance> problems = new ArrayList<>();
                JsonNode data = parseData(entity, problems);
                if (data != null) {
                    if (!data.isObject()) {
                        problems.add(new DirtyInstance(entity.getId(), "NOT_OBJECT",
                                "instance data is not a JSON object"));
                        data = null;
                    }
                }
                if (data != null) {
                    if (definition.dictionaryKey() != null
                            && definition.typeName() != null && dictionary != null) {
                        try {
                            List<String> errors = dictionaryService.validateValue(
                                    tenantId, definition.dictionaryKey(),
                                    definition.typeName(), data);
                            if (!errors.isEmpty()) {
                                problems.add(new DirtyInstance(entity.getId(),
                                        "DICTIONARY_VALIDATION",
                                        String.join("; ", errors)));
                            }
                        } catch (RuntimeException e) {
                            if (!validationUnavailableWarned) {
                                warnings.add("VALIDATION_UNAVAILABLE: " + e.getMessage());
                                validationUnavailableWarned = true;
                            }
                        }
                    }
                    dataConverter.countTransformations(data,
                            converted.numericFields(), transformations);
                    if (!converted.knownFields().isEmpty()) {
                        data.properties().forEach(entry -> {
                            if (!converted.knownFields().contains(entry.getKey())) {
                                transformations.merge(
                                        "unknownFieldKept:" + entry.getKey(), 1L,
                                        Long::sum);
                            }
                        });
                    }
                    checksumById.put(entity.getId(),
                            checksumLegacy(data, converted));
                    // Unique-field duplicates are dirty (first row
                    // wins): copying them would fail on the record
                    // unique constraint mid-apply and brick the
                    // definition in MIGRATING (QA Q2 excludeDirty).
                    for (String uniqueField : converted.uniqueFields()) {
                        JsonNode value = data.get(uniqueField);
                        if (value == null || value.isNull()) {
                            continue;
                        }
                        Map<String, Long> seen = seenUnique.computeIfAbsent(
                                uniqueField, k -> new HashMap<>());
                        Long first = seen.putIfAbsent(value.toString(),
                                entity.getId());
                        if (first != null) {
                            problems.add(new DirtyInstance(entity.getId(),
                                    "DUPLICATE_UNIQUE",
                                    // QA Q2 vong 3: khong nhung gia tri
                                    // unique vao report (truong unique co
                                    // the la sensitive/taint).
                                    uniqueField
                                            + " value already used by instance "
                                            + first));
                        }
                    }
                }
                if (entity.getExternalId() != null
                        && seenExternal.putIfAbsent(entity.getExternalId(),
                                entity.getId()) != null) {
                    problems.add(new DirtyInstance(entity.getId(),
                            "DUPLICATE_EXTERNAL_ID",
                            "externalId '" + entity.getExternalId()
                                    + "' already used by instance "
                                    + seenExternal.get(entity.getExternalId())));
                }
                if (entity.getBusinessKey() != null
                        && seenBusiness.putIfAbsent(entity.getBusinessKey(),
                                entity.getId()) != null) {
                    problems.add(new DirtyInstance(entity.getId(),
                            "DUPLICATE_BUSINESS_KEY",
                            "businessKey '" + entity.getBusinessKey()
                                    + "' already used by instance "
                                    + seenBusiness.get(entity.getBusinessKey())));
                }
                if (problems.isEmpty()) {
                    cleanSums.add(entity.getId(), checksumById.get(entity.getId()));
                } else {
                    dirtyIds.add(entity.getId());
                    dirty.addAll(problems);
                }
            }
        }
        long dirtyTotal = dirtyIds.size();
        return new LegacyScan(definition, converted, total, dirtyIds, cap(dirty),
                dirtyTotal, warnings, transformations, cleanSums.aggregate(),
                cleanSums.count(), checksumById);
    }

    private JsonNode parseData(DataObjectInstanceEntity entity,
                               List<DirtyInstance> problems) {
        try {
            return objectMapper.readTree(entity.getDataJson());
        } catch (Exception e) {
            problems.add(new DirtyInstance(entity.getId(), "INVALID_JSON",
                    "stored data_json does not parse"));
            return null;
        }
    }

    private void publishDefinition(String tenantId, LegacyScan scan,
                                   RecordDefinitionService definitions,
                                   String actorId, List<String> warnings) {
        RecordTypeDefinition converted = scan.converted().definition();
        var existing = definitions.published(tenantId, converted.typeKey());
        if (existing.isPresent() && equivalent(existing.get(), converted)) {
            warnings.add("DEFINITION_ALREADY_PUBLISHED: equivalent record "
                    + "definition v" + existing.get().version() + " reused");
            return;
        }
        definitions.saveDraft(tenantId, actorId, converted);
        var compatibility = definitions.validate(tenantId, converted.typeKey());
        compatibility.warnings().forEach(w -> warnings.add("DEFINITION: " + w));
        if (!compatibility.compatible()) {
            throw new RecordModelException(
                    com.example.spike.recordmodel.api.ErrorCodes.DEFINITION_BREAKING_CHANGE,
                    "breaking changes " + compatibility.breakingChanges()
                            + " with " + compatibility.instanceCount()
                            + " existing instance(s)");
        }
        definitions.publish(tenantId, actorId, converted.typeKey());
    }

    private boolean equivalent(RecordTypeDefinition existing,
                               RecordTypeDefinition converted) {
        return existing.safeFields().equals(converted.safeFields())
                && existing.allowedGroups().equals(converted.allowedGroups())
                && java.util.Objects.equals(existing.dictionaryKey(),
                        converted.dictionaryKey());
    }

    private long copyToRecord(String tenantId, LegacyScan scan, ActorContext actor,
                              List<DirtyInstance> failures) {
        long migrated = 0;
        long afterId = 0;
        String definitionKey = scan.definition().key();
        while (true) {
            List<DataObjectInstanceEntity> batch = instanceRepository
                    .findByTenantIdAndDefinitionKeyAndIdGreaterThanOrderByIdAsc(
                            tenantId, definitionKey, afterId,
                            PageRequest.of(0, BATCH_SIZE));
            if (batch.isEmpty()) {
                break;
            }
            for (DataObjectInstanceEntity entity : batch) {
                afterId = entity.getId();
                if (scan.dirtyIds().contains(entity.getId())) {
                    continue;
                }
                try {
                    upsertRecord(tenantId, scan, actor, entity);
                    migrated++;
                } catch (RecordStoreException e) {
                    failures.add(new DirtyInstance(entity.getId(), "COPY_FAILED",
                            e.errorCode() + ": " + e.getMessage()));
                }
            }
        }
        return migrated;
    }

    private void upsertRecord(String tenantId, LegacyScan scan, ActorContext actor,
                              DataObjectInstanceEntity entity) {
        String definitionKey = scan.definition().key();
        JsonNode data;
        try {
            data = objectMapper.readTree(entity.getDataJson());
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Clean instance data does not parse: " + entity.getId(), e);
        }
        Map<String, Object> recordData = dataConverter.toRecordData(
                data, scan.converted().numericFields());
        scan.converted().derivedFields().forEach(recordData::remove);
        MigrationMapEntity mapping = mapRepository
                .findByLegacyId(tenantId, definitionKey, Long.toString(entity.getId()))
                .orElseGet(() -> mapRepository.save(new MigrationMapEntity(
                        tenantId, definitionKey, entity.getId(), UUID.randomUUID())));
        RecordView view = adapter.store()
                .get(actor, definitionKey, mapping.getNewId()).orElse(null);
        if (view == null) {
            view = adapter.store().create(actor, new RecordCommands.CreateRecordCommand(
                    definitionKey, mapping.getNewId(), null, entity.getBusinessKey(),
                    entity.getExternalId(), recordData));
        } else {
            if (view.deletedAt() != null) {
                view = adapter.store().restore(actor,
                        new RecordCommands.RestoreRecordCommand(view.id()));
            }
            String existingSum = checksumRecord(view.data(), scan);
            if (!existingSum.equals(scan.checksumById().get(entity.getId()))) {
                view = adapter.store().update(actor,
                        new RecordCommands.UpdateRecordCommand(view.id(),
                                view.rowVersion(), recordData));
            }
        }
        long offset = entity.getVersion() - view.rowVersion();
        metaRepository.findMeta(tenantId, definitionKey, Long.toString(entity.getId()))
                .ifPresentOrElse(meta -> {
                    meta.recalculate(offset, entity.getCreatedAt(), entity.getCreatedBy());
                    metaRepository.save(meta);
                }, () -> metaRepository.save(new LegacyInstanceMetaEntity(
                        tenantId, definitionKey, entity.getId(), offset,
                        entity.getCreatedAt(), entity.getCreatedBy())));
    }

    private String recordChecksum(String tenantId, LegacyScan scan,
                                  ActorContext actor, List<String> warnings) {
        List<RecordView> live = adapter.scanAll(tenantId, scan.definition(), actor);
        Map<UUID, RecordView> liveById = new HashMap<>();
        live.forEach(view -> liveById.put(view.id(), view));
        List<Map.Entry<Long, RecordView>> mapped = new ArrayList<>();
        for (MigrationMapEntity mapping
                : mapRepository.findByDefinition(tenantId, scan.definition().key())) {
            RecordView view = liveById.get(mapping.getNewId());
            if (view != null && !scan.dirtyIds().contains(mapping.legacyId())) {
                mapped.add(Map.entry(mapping.legacyId(), view));
            }
        }
        mapped.sort(Map.Entry.comparingByKey());
        RecordDataConverter.ChecksumAccumulator sums =
                new RecordDataConverter.ChecksumAccumulator();
        mapped.forEach(entry -> sums.add(entry.getKey(),
                checksumRecord(entry.getValue().data(), scan)));
        long extra = live.size() - mapped.size();
        if (extra > 0) {
            warnings.add("EXTRA_IN_RECORD: " + extra
                    + " record(s) not part of this migration");
        }
        return sums.aggregate();
    }

    /**
     * Rollback inserts rows with explicit legacy ids; advance the
     * identity sequence past them or the next legacy create collides
     * on the primary key (QA Q2 write-after-rollback 500).
     */
    private void advanceLegacyIdSequence() {
        try {
            String product = jdbcTemplate.execute(
                    (java.sql.Connection c) -> c.getMetaData()
                            .getDatabaseProductName());
            if (product != null && product.toLowerCase(
                    java.util.Locale.ROOT).contains("postgres")) {
                jdbcTemplate.execute("SELECT setval(pg_get_serial_sequence("
                        + "'do_instance', 'id'), (SELECT COALESCE(MAX(id), 1) "
                        + "FROM do_instance))");
            }
        } catch (RuntimeException ignored) {
            // Non-PostgreSQL stores manage identity differently.
        }
    }

    private void writeBackToLegacy(String tenantId, LegacyScan scan, long legacyId,
                                   RecordView view) {
        String definitionKey = scan.definition().key();
        JsonNode legacyData = dataConverter.toLegacyData(
                view.data(), scan.converted().numericFields());
        var meta = metaRepository.findMeta(tenantId, definitionKey,
                Long.toString(legacyId));
        long version = view.rowVersion()
                + meta.map(LegacyInstanceMetaEntity::getVersionOffset).orElse(0L);
        var createdAt = meta.map(LegacyInstanceMetaEntity::getCreatedAt)
                .filter(java.util.Objects::nonNull).orElse(view.createdAt());
        var createdBy = meta.map(LegacyInstanceMetaEntity::getCreatedBy)
                .filter(java.util.Objects::nonNull).orElse(view.createdBy());
        String externalId = adapter.effectiveExternalId(tenantId, scan.definition(), view);
        String businessKey = adapter.effectiveBusinessKey(tenantId, scan.definition(), view);
        var existing = instanceRepository.findByTenantIdAndId(tenantId, legacyId);
        if (existing.isPresent()) {
            // Native update: rollback restores the exact version; the
            // JPA @Version increment must not bump it (Q2 S3).
            jdbcTemplate.update("update do_instance set external_id = ?, "
                            + "business_key = ?, data_json = ?, version = ?, "
                            + "created_at = ?, updated_at = ?, created_by = ?, "
                            + "updated_by = ? where tenant_id = ? and id = ?",
                    externalId, businessKey, legacyData.toString(),
                    (int) Math.min(version, Integer.MAX_VALUE),
                    Timestamp.from(createdAt), Timestamp.from(view.updatedAt()),
                    createdBy, view.updatedBy(), tenantId, legacyId);
        } else {
            // Chèn đúng id đã cấp: identity "generated by default" của
            // cả PostgreSQL lẫn H2 nhận id tường minh qua SQL thường.
            jdbcTemplate.update("insert into do_instance (id, tenant_id, "
                            + "definition_key, external_id, business_key, data_json, "
                            + "version, created_at, updated_at, created_by, updated_by) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    legacyId, tenantId, definitionKey, externalId, businessKey,
                    legacyData.toString(),
                    (int) Math.min(version, Integer.MAX_VALUE),
                    Timestamp.from(createdAt), Timestamp.from(view.updatedAt()),
                    createdBy, view.updatedBy());
        }
    }

    private DataObjectDefinition requireDefinition(String tenantId, String key) {
        return definitionRepository
                .findFirstByTenantIdAndDefinitionKeyOrderByVersionDesc(tenantId, key)
                .map(entity -> {
                    try {
                        return objectMapper.readValue(entity.getDefinitionJson(),
                                DataObjectDefinition.class);
                    } catch (Exception e) {
                        throw new DataObjectException(ErrorCodes.DEFINITION_CORRUPT,
                                500, "Stored definition is corrupt: " + e.getMessage());
                    }
                })
                .orElseThrow(() -> new DataObjectException(
                        ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "Data object definition " + key
                                + " not found in tenant " + tenantId));
    }

    private DataDictionaryDefinition resolveDictionary(String tenantId,
                                                       DataObjectDefinition definition) {
        if (definition.dictionaryKey() == null) {
            return null;
        }
        try {
            return dictionaryService.getRequired(tenantId, definition.dictionaryKey());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private List<Long> excludedIds(LegacyScan scan, boolean excludeDirty) {
        return excludeDirty ? scan.dirtyIds().stream().sorted().toList() : List.of();
    }

    private List<DirtyInstance> cap(List<DirtyInstance> dirty) {
        return dirty.size() <= DIRTY_REPORT_CAP
                ? List.copyOf(dirty)
                : List.copyOf(dirty.subList(0, DIRTY_REPORT_CAP));
    }

    private DataObjectException conflict(String definitionKey, CutoverState state) {
        return new DataObjectException(ErrorCodes.MIGRATION_STATE_CONFLICT, 409,
                "Data object " + definitionKey + " is in state " + state
                        + " and cannot perform this migration operation");
    }

    private MigrationReport report(String tenantId, String definitionKey,
                                   CutoverState state, boolean dryRun,
                                   LegacyScan scan, long recordCount,
                                   long migratedCount, List<String> warnings,
                                   String recordChecksum, boolean checksumMatch,
                                   List<Long> excluded, String message) {
        return new MigrationReport(tenantId, definitionKey, state, dryRun,
                scan.totalCount(), recordCount, migratedCount, scan.dirty(),
                scan.dirtyTotal(), List.copyOf(warnings), scan.transformations(),
                scan.cleanChecksum(), recordChecksum, checksumMatch, excluded,
                message);
    }
}
