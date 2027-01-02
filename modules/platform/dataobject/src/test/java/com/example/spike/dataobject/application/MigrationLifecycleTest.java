package com.example.spike.dataobject.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectMigrationService.CutoverState;
import com.example.spike.dataobject.api.DataObjectMigrationService.MigrationReport;
import com.example.spike.dataobject.api.StorageTypes;
import com.example.spike.dataobject.infrastructure.persistence.CutoverFlagEntity;
import com.example.spike.dataobject.infrastructure.persistence.CutoverFlagRepository;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectDefinitionEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectDefinitionRepository;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceRepository;
import com.example.spike.dataobject.infrastructure.persistence.LegacyIdCounterEntity;
import com.example.spike.dataobject.infrastructure.persistence.LegacyIdCounterRepository;
import com.example.spike.dataobject.infrastructure.persistence.LegacyInstanceMetaEntity;
import com.example.spike.dataobject.infrastructure.persistence.LegacyInstanceMetaRepository;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapEntity;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapRepository;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkRepository;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordmodel.api.CompatibilityReport;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Vòng đời cắt chuyển với fake recordstore/recordmodel trong bộ nhớ
 * (lát C/D chưa có impl): chạy khô phân loại bẩn, apply bị chặn khi
 * bẩn, cắt chuyển checksum khớp, adapter phục vụ API cũ, rollback
 * khôi phục mất mát bằng 0 kể cả tạo/sửa/xoá sau cắt chuyển.
 */
class MigrationLifecycleTest {

    private static final String TENANT = "t1";
    private static final String KEY = "order";

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<DataObjectInstanceEntity> legacyRows = new ArrayList<>();
    private final List<MigrationMapEntity> mappings = new ArrayList<>();
    private final List<LegacyInstanceMetaEntity> metas = new ArrayList<>();
    private final Map<String, CutoverFlagEntity> flags = new HashMap<>();
    private LegacyIdCounterEntity counter;

    private FakeRecordStore store;
    private DataObjectRecordAdapter adapter;
    private DataObjectMigrationServiceImpl migration;
    private DataObjectDefinition definition;

    @BeforeEach
    void setUp() throws Exception {
        definition = new DataObjectDefinition(KEY, "Order", TENANT, 1,
                "dict", "Order", StorageTypes.INTERNAL, null, Map.of(),
                "code", "code", List.of("sales"), List.of());
        var dictionary = new DataDictionaryDefinition("dict", "Dict", TENANT, 1,
                List.of(new DataDictionaryDefinition.TypeDef("Order",
                        TypeKinds.OBJECT,
                        List.of(
                                new DataDictionaryDefinition.FieldDef("code",
                                        "string", true, null, Map.of(), 1),
                                new DataDictionaryDefinition.FieldDef("amount",
                                        "decimal", false, null, Map.of(), 2)),
                        null, null, Map.of())));

        DataDictionaryService dictionaryService = mock(DataDictionaryService.class);
        when(dictionaryService.getRequired(TENANT, "dict")).thenReturn(dictionary);
        when(dictionaryService.validateValue(eq(TENANT), eq("dict"), eq("Order"),
                any())).thenReturn(List.of());

        DataObjectDefinitionRepository definitionRepo =
                mock(DataObjectDefinitionRepository.class);
        when(definitionRepo.findFirstByTenantIdAndDefinitionKeyOrderByVersionDesc(
                TENANT, KEY)).thenReturn(Optional.of(new DataObjectDefinitionEntity(
                        TENANT, KEY, 1, mapper.writeValueAsString(definition))));

        DataObjectInstanceRepository instanceRepo =
                mock(DataObjectInstanceRepository.class);
        when(instanceRepo.findByTenantIdAndDefinitionKeyAndIdGreaterThanOrderByIdAsc(
                eq(TENANT), eq(KEY), anyLong(), any())).thenAnswer(inv -> {
                    long after = inv.getArgument(2);
                    return legacyRows.stream()
                            .filter(row -> row.getId() > after)
                            .sorted(java.util.Comparator.comparing(
                                    DataObjectInstanceEntity::getId))
                            .limit(500).toList();
                });
        when(instanceRepo.findByTenantIdAndId(eq(TENANT), anyLong()))
                .thenAnswer(inv -> legacyRows.stream()
                        .filter(row -> row.getId().equals(inv.getArgument(1)))
                        .findFirst());
        when(instanceRepo.save(any(DataObjectInstanceEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(instanceRepo.maxId()).thenAnswer(inv -> legacyRows.stream()
                .mapToLong(DataObjectInstanceEntity::getId).max().orElse(0));
        org.mockito.Mockito.doAnswer(inv -> {
            legacyRows.remove(inv.getArgument(0));
            return null;
        }).when(instanceRepo).delete(any(DataObjectInstanceEntity.class));

        MigrationMapRepository mapRepo = mock(MigrationMapRepository.class);
        when(mapRepo.save(any(MigrationMapEntity.class))).thenAnswer(inv -> {
            MigrationMapEntity entity = inv.getArgument(0);
            mappings.removeIf(m -> m.getId().equals(entity.getId()));
            mappings.add(entity);
            return entity;
        });
        when(mapRepo.findByDefinition(TENANT, KEY))
                .thenAnswer(inv -> List.copyOf(mappings));
        when(mapRepo.findByLegacyId(eq(TENANT), eq(KEY), anyString()))
                .thenAnswer(inv -> mappings.stream()
                        .filter(m -> m.getId().getOldId().equals(inv.getArgument(2)))
                        .findFirst());
        when(mapRepo.findByNewId(eq(TENANT), eq(KEY), any(UUID.class)))
                .thenAnswer(inv -> mappings.stream()
                        .filter(m -> m.getNewId().equals(inv.getArgument(2)))
                        .findFirst());
        when(mapRepo.findByTenantAndLegacyId(eq(TENANT), anyString()))
                .thenAnswer(inv -> mappings.stream()
                        .filter(m -> m.getId().getOldId().equals(inv.getArgument(1)))
                        .toList());

        LegacyInstanceMetaRepository metaRepo =
                mock(LegacyInstanceMetaRepository.class);
        when(metaRepo.save(any(LegacyInstanceMetaEntity.class))).thenAnswer(inv -> {
            LegacyInstanceMetaEntity entity = inv.getArgument(0);
            metas.removeIf(m -> m.getId().equals(entity.getId()));
            metas.add(entity);
            return entity;
        });
        when(metaRepo.findMeta(eq(TENANT), eq(KEY), anyString()))
                .thenAnswer(inv -> metas.stream()
                        .filter(m -> m.getId().getOldId().equals(inv.getArgument(2)))
                        .findFirst());

        LegacyIdCounterRepository counterRepo =
                mock(LegacyIdCounterRepository.class);
        when(counterRepo.findForUpdate(1L))
                .thenAnswer(inv -> Optional.ofNullable(counter));
        when(counterRepo.save(any(LegacyIdCounterEntity.class))).thenAnswer(inv -> {
            counter = inv.getArgument(0);
            return counter;
        });

        CutoverFlagRepository flagRepo = mock(CutoverFlagRepository.class);
        when(flagRepo.findFlag(TENANT, KEY))
                .thenAnswer(inv -> Optional.ofNullable(flags.get(KEY)));
        when(flagRepo.findFlagForUpdate(TENANT, KEY))
                .thenAnswer(inv -> Optional.ofNullable(flags.get(KEY)));
        when(flagRepo.save(any(CutoverFlagEntity.class))).thenAnswer(inv -> {
            CutoverFlagEntity entity = inv.getArgument(0);
            flags.put(KEY, entity);
            return entity;
        });

        ReferenceLinkRepository linkRepo = mock(ReferenceLinkRepository.class);
        when(linkRepo.findByTenantIdAndInstanceIdOrderByIdAsc(eq(TENANT), anyLong()))
                .thenReturn(List.of());

        store = new FakeRecordStore();
        CurrentUserContext userContext = new CurrentUserContext();
        userContext.set(new CurrentUserContext.Principal(
                "alice", TENANT, Set.of("sales")));
        LegacyApiTelemetryImpl telemetry = new LegacyApiTelemetryImpl();
        RecordDataConverter converter = new RecordDataConverter();
        LegacyIdAllocator allocator = new LegacyIdAllocator(
                counterRepo, mapRepo, metaRepo, instanceRepo);
        adapter = new DataObjectRecordAdapter(provider(store), mapRepo, metaRepo,
                linkRepo, allocator, converter, dictionaryService,
                mock(DataObjectAuditWriter.class), userContext, telemetry);
        CutoverStateService cutover = new CutoverStateService(flagRepo);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            // Varargs: Mockito trải từng đối số, không gói thành mảng.
            Object[] args = java.util.Arrays.copyOfRange(
                    inv.getArguments(), 1, inv.getArguments().length);
            if (sql.startsWith("update do_instance")) {
                // Q2 S3 native exact-version restore.
                DataObjectInstanceEntity row = new DataObjectInstanceEntity(
                        TENANT, KEY, (String) args[0], (String) args[1],
                        (String) args[2], (String) args[6]);
                setField(row, "id", args[9]);
                setField(row, "version", args[3]);
                legacyRows.removeIf(r -> r.getId().equals(args[9]));
                legacyRows.add(row);
                return 1;
            }
            DataObjectInstanceEntity row = new DataObjectInstanceEntity(
                    TENANT, KEY, (String) args[3], (String) args[4],
                    (String) args[5], (String) args[9]);
            setField(row, "id", args[0]);
            setField(row, "version", args[6]);
            legacyRows.add(row);
            return 1;
        });
        migration = new DataObjectMigrationServiceImpl(definitionRepo, instanceRepo,
                mapRepo, metaRepo, dictionaryService, new DefinitionConverter(),
                converter, adapter, cutover,
                provider(new FakeRecordDefinitionService()), jdbc);
    }

    @Test
    void dryRunBlocksApplyOnDirtyThenCutoverAdapterAndRollback() throws Exception {
        legacyRows.add(row(1, "A-1", "{\"code\":\"A-1\",\"amount\":10.50}", 3));
        legacyRows.add(row(2, "A-2", "{\"code\":\"A-2\",\"amount\":20}", 1));
        legacyRows.add(row(3, "A-2", "{\"code\":\"A-2\",\"amount\":99}", 1));

        MigrationReport dry = migration.dryRun(TENANT, KEY);
        assertThat(dry.dirtyTotal()).isEqualTo(1);
        assertThat(dry.dirty()).anyMatch(d -> d.errorClass()
                .equals("DUPLICATE_EXTERNAL_ID") && d.legacyId() == 3);
        assertThat(dry.transformations())
                .containsEntry("numberToDecimalString:amount", 3L);
        assertThat(migration.state(TENANT, KEY)).isEqualTo(CutoverState.LEGACY);

        MigrationReport blocked = migration.apply(TENANT, KEY, "admin", false);
        assertThat(blocked.state()).isEqualTo(CutoverState.LEGACY);
        assertThat(store.records).isEmpty();

        legacyRows.removeIf(row -> row.getId() == 3);
        MigrationReport applied = migration.apply(TENANT, KEY, "admin", false);
        assertThat(applied.state()).isEqualTo(CutoverState.RECORD);
        assertThat(applied.checksumMatch()).isTrue();
        assertThat(applied.migratedCount()).isEqualTo(2);
        // Bảng cũ không bị ghi nghiệp vụ khi cắt chuyển.
        assertThat(legacyRows).hasSize(2);

        // Adapter giữ mặt API cũ: id Long, number, version gốc.
        var first = adapter.get(TENANT, definition, 1L);
        assertThat(first.data().get("amount").isNumber()).isTrue();
        assertThat(first.version()).isEqualTo(3);
        assertThat(adapter.lookup(TENANT, definition, "A-2").id()).isEqualTo(2L);
        assertThat(adapter.search(TENANT, definition, "a-1", Map.of(), 0, 20)
                .total()).isEqualTo(1);

        // Ghi sau cắt chuyển chỉ vào recordstore.
        var created = adapter.create(TENANT, definition,
                mapper.readTree("{\"code\":\"A-3\",\"amount\":30}"));
        assertThat(created.id()).isGreaterThan(2L);
        assertThat(legacyRows).hasSize(2);
        adapter.update(TENANT, definition, 1L,
                mapper.readTree("{\"code\":\"A-1\",\"amount\":11}"));
        adapter.delete(TENANT, definition, 2L);

        MigrationReport rolledBack = migration.rollback(TENANT, KEY, "admin");
        assertThat(rolledBack.state()).isEqualTo(CutoverState.LEGACY);
        assertThat(rolledBack.checksumMatch()).isTrue();
        // Mất mát bằng 0: tạo mới có hàng cũ, sửa ghi đè, xoá thành xoá.
        assertThat(legacyRows).extracting(DataObjectInstanceEntity::getExternalId)
                .containsExactlyInAnyOrder("A-1", "A-3");
        assertThat(legacyRows.stream()
                .filter(row -> "A-1".equals(row.getExternalId()))
                .findFirst().orElseThrow().getDataJson()).contains("11");
    }

    /** QA Q2 seeded: excludeDirty completes, rollback restores all. */
    @Test
    void excludeDirtyCompletesAndRollbackRestoresExcluded() throws Exception {
        legacyRows.add(row(1, "A-1", "{\"code\":\"A-1\",\"amount\":10}", 1));
        legacyRows.add(row(2, "A-2", "{\"code\":\"A-2\",\"amount\":20}", 1));
        legacyRows.add(row(3, "A-2", "{\"code\":\"A-2\",\"amount\":99}", 1));

        MigrationReport applied = migration.apply(TENANT, KEY, "admin", true);
        assertThat(applied.state()).isEqualTo(CutoverState.RECORD);
        assertThat(applied.migratedCount()).isEqualTo(2);
        assertThat(applied.excludedLegacyIds()).containsExactly(3L);
        assertThat(migration.verify(TENANT, KEY).checksumMatch()).isTrue();

        MigrationReport rolledBack = migration.rollback(TENANT, KEY, "admin");
        assertThat(rolledBack.state()).isEqualTo(CutoverState.LEGACY);
        assertThat(rolledBack.checksumMatch()).isTrue();
        assertThat(rolledBack.excludedLegacyIds()).containsExactly(3L);
        assertThat(legacyRows).hasSize(3);
    }

    /** QA Q2 seeded: rollback from MIGRATING aborts, never bricks. */
    @Test
    void rollbackFromMigratingAbortsToLegacy() throws Exception {
        legacyRows.add(row(1, "A-1", "{\"code\":\"A-1\",\"amount\":10}", 1));
        flags.put(KEY, new CutoverFlagEntity(TENANT, KEY, "MIGRATING"));
        assertThat(migration.state(TENANT, KEY))
                .isEqualTo(CutoverState.MIGRATING);
        MigrationReport rolledBack = migration.rollback(TENANT, KEY, "admin");
        assertThat(rolledBack.state()).isEqualTo(CutoverState.LEGACY);
        assertThat(migration.state(TENANT, KEY)).isEqualTo(CutoverState.LEGACY);
        // and apply can run again from the escaped state
        assertThat(migration.apply(TENANT, KEY, "admin", false).state())
                .isEqualTo(CutoverState.RECORD);
    }

    private DataObjectInstanceEntity row(long id, String code, String data,
                                         int version) throws Exception {
        DataObjectInstanceEntity row = new DataObjectInstanceEntity(
                TENANT, KEY, code, code, data, "alice");
        setField(row, "id", id);
        setField(row, "version", version);
        return row;
    }

    private static void setField(Object target, String name, Object value)
            throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return bean;
            }

            @Override
            public T getObject() {
                return bean;
            }

            @Override
            public T getIfAvailable() {
                return bean;
            }

            @Override
            public T getIfUnique() {
                return bean;
            }

            @Override
            public Iterator<T> iterator() {
                return List.of(bean).iterator();
            }
        };
    }

    /** Fake RecordStore đúng hợp đồng đóng băng, đủ cho lát E. */
    static final class FakeRecordStore implements RecordStore {
        final Map<UUID, RecordView> records = new LinkedHashMap<>();

        @Override
        public Optional<RecordTypeDefinition> definition(ActorContext actor,
                                                         String typeKey) {
            return Optional.empty();
        }

        @Override
        public RecordView create(ActorContext actor,
                                 RecordCommands.CreateRecordCommand command) {
            UUID id = command.clientId() == null
                    ? UUID.randomUUID() : command.clientId();
            RecordView existing = records.get(id);
            if (existing != null) {
                if (existing.data().equals(command.data())) {
                    return existing;
                }
                throw new RecordStoreException("RECORD_VERSION_CONFLICT",
                        "client id replay with different payload");
            }
            Instant now = Instant.now();
            RecordView view = new RecordView(id, actor.tenantId(), command.typeKey(),
                    1, command.parentId(), null, command.businessKey(),
                    command.externalId(), "active", command.data(), 1,
                    now, actor.userId(), now, actor.userId(), null);
            records.put(id, view);
            return view;
        }

        @Override
        public RecordView update(ActorContext actor,
                                 RecordCommands.UpdateRecordCommand command) {
            RecordView current = records.get(command.id());
            if (current == null || current.rowVersion() != command.rowVersion()) {
                throw new RecordStoreException("RECORD_VERSION_CONFLICT",
                        "row version mismatch");
            }
            RecordView view = copy(current, command.data(),
                    current.rowVersion() + 1, null);
            records.put(view.id(), view);
            return view;
        }

        @Override
        public RecordView delete(ActorContext actor,
                                 RecordCommands.DeleteRecordCommand command) {
            RecordView current = records.get(command.id());
            RecordView view = copy(current, current.data(),
                    current.rowVersion() + 1, Instant.now());
            records.put(view.id(), view);
            return view;
        }

        @Override
        public RecordView transition(ActorContext actor,
                                     RecordCommands.TransitionRecordCommand command) {
            throw new UnsupportedOperationException("transition");
        }

        @Override
        public RecordView restore(ActorContext actor,
                                  RecordCommands.RestoreRecordCommand command) {
            RecordView current = records.get(command.id());
            RecordView view = copy(current, current.data(),
                    current.rowVersion() + 1, null);
            records.put(view.id(), view);
            return view;
        }

        private RecordView copy(RecordView current, Map<String, Object> data,
                                long rowVersion, Instant deletedAt) {
            return new RecordView(current.id(), current.tenantId(),
                    current.typeKey(), current.typeVersion(), current.parentId(),
                    current.lineNo(), current.businessKey(), current.externalId(),
                    current.status(), data, rowVersion, current.createdAt(),
                    current.createdBy(), Instant.now(), "alice", deletedAt);
        }

        @Override
        public Optional<RecordView> get(ActorContext actor, String typeKey,
                                        UUID id) {
            return Optional.ofNullable(records.get(id));
        }

        @Override
        public Optional<RecordView> getForUpdate(ActorContext actor,
                                                 String typeKey, UUID id) {
            return get(actor, typeKey, id);
        }

        @Override
        public RecordPage query(ActorContext actor, String typeKey,
                                RecordQuery query) {
            List<RecordView> live = records.values().stream()
                    .filter(view -> view.deletedAt() == null).toList();
            int offset = query.cursor() == null
                    ? 0 : Integer.parseInt(query.cursor());
            int to = Math.min(offset + query.limit(), live.size());
            String next = to < live.size() ? Integer.toString(to) : null;
            return new RecordPage(live.subList(offset, to), next, live.size());
        }

        @Override
        public AggregateQuery.AggregateResult aggregate(ActorContext actor,
                                                        String typeKey,
                                                        AggregateQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordPage children(ActorContext actor, UUID parentId,
                                   String childField, RecordQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<UUID> relations(ActorContext actor, UUID fromId,
                                    String relationKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void replaceRelations(ActorContext actor, UUID fromId,
                                     String relationKey, List<UUID> toIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ChangeLogEntry> history(ActorContext actor, UUID recordId,
                                            int limit) {
            throw new UnsupportedOperationException();
        }
    }

    static final class FakeRecordDefinitionService
            implements RecordDefinitionService {
        private RecordTypeDefinition draft;
        private RecordTypeDefinition published;

        @Override
        public RecordTypeDefinition saveDraft(String tenantId, String userId,
                                              RecordTypeDefinition draft) {
            this.draft = draft;
            return draft;
        }

        @Override
        public Optional<RecordTypeDefinition> draft(String tenantId,
                                                    String typeKey) {
            return Optional.ofNullable(draft);
        }

        @Override
        public Optional<RecordTypeDefinition> published(String tenantId,
                                                        String typeKey) {
            return Optional.ofNullable(published);
        }

        @Override
        public Optional<RecordTypeDefinition> publishedVersion(String tenantId,
                                                               String typeKey,
                                                               int version) {
            return Optional.ofNullable(published);
        }

        @Override
        public List<RecordTypeDefinition> versions(String tenantId, String typeKey) {
            return published == null ? List.of() : List.of(published);
        }

        @Override
        public CompatibilityReport validate(String tenantId, String typeKey) {
            return new CompatibilityReport(true, List.of(), List.of(), List.of(), 0);
        }

        @Override
        public RecordTypeDefinition publish(String tenantId, String userId,
                                            String typeKey) {
            published = new RecordTypeDefinition(draft.tenantId(), draft.typeKey(),
                    1, RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                    draft.dictionaryKey(), draft.fields(), draft.allowedGroups(),
                    draft.initialStatus(), "hash", draft.labels());
            return published;
        }
    }
}
