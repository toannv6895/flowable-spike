package com.example.spike.dataobject.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.dataobject.domain.Actions;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectMigrationService;
import com.example.spike.dataobject.api.DataObjectMigrationService.CutoverState;
import com.example.spike.dataobject.api.DataObjectDefaults;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.ErrorCodes;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceRepository;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkEntity;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapRepository;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkRepository;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data object runtime: internal CRUD/search/lookup with dictionary validation,
 * service-backed delegation to the Service Registry, reference links and audit.
 *
 * <p>GĐ1 lát E: mỗi thao tác định tuyến theo cờ sở hữu ghi của
 * (tenant, definition). LEGACY và service-backed chạy đúng đường cũ
 * không đổi; RECORD đi qua {@link DataObjectRecordAdapter}; đang
 * MIGRATING/ROLLING_BACK thì ghi bị chặn tường minh. Mọi lời gọi
 * được đếm telemetry API cũ theo consumer/chủ ghi/kết quả.
 */
@Service
public class DataObjectInstanceServiceImpl implements DataObjectInstanceService {

    private final DataObjectDefinitionService definitionService;
    private final DataObjectInstanceRepository instanceRepository;
    private final ReferenceLinkRepository linkRepository;
    private final DataObjectAuditWriter auditWriter;
    private final DataDictionaryService dictionaryService;
    private final ServiceExecutionService serviceExecutionService;
    private final CurrentUserContext userContext;
    private final DataObjectRecordAdapter recordAdapter;
    private final CutoverStateService cutoverState;
    private final LegacyApiTelemetryImpl telemetry;
    private final MigrationMapRepository mapRepository;
    private final DictionaryConstraintEnforcer constraints;
    private final org.springframework.beans.factory.ObjectProvider<
            DataObjectMigrationService> migrationService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.transaction.PlatformTransactionManager txManager;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(DataObjectInstanceServiceImpl.class);

    @org.springframework.beans.factory.annotation.Value(
            "${spike.dataobject.auto-cutover-empty:true}")
    private boolean autoCutoverEmpty = true;

    public DataObjectInstanceServiceImpl(DataObjectDefinitionService definitionService,
                                     DataObjectInstanceRepository instanceRepository,
                                     ReferenceLinkRepository linkRepository,
                                     DataObjectAuditWriter auditWriter,
                                     DataDictionaryService dictionaryService,
                                     ServiceExecutionService serviceExecutionService,
                                     CurrentUserContext userContext,
                                     DataObjectRecordAdapter recordAdapter,
                                     CutoverStateService cutoverState,
                                     LegacyApiTelemetryImpl telemetry,
                                     MigrationMapRepository mapRepository,
                                     DictionaryConstraintEnforcer constraints,
                                     org.springframework.beans.factory.ObjectProvider<
                                             DataObjectMigrationService> migrationService,
                                     org.springframework.jdbc.core.JdbcTemplate jdbc,
                                     org.springframework.transaction.PlatformTransactionManager txManager) {
        this.definitionService = definitionService;
        this.instanceRepository = instanceRepository;
        this.linkRepository = linkRepository;
        this.auditWriter = auditWriter;
        this.dictionaryService = dictionaryService;
        this.serviceExecutionService = serviceExecutionService;
        this.userContext = userContext;
        this.recordAdapter = recordAdapter;
        this.cutoverState = cutoverState;
        this.telemetry = telemetry;
        this.mapRepository = mapRepository;
        this.constraints = constraints;
        this.migrationService = migrationService;
        this.jdbc = jdbc;
        this.txManager = txManager;
    }

    /** Định tuyến + telemetry + hàng rào ghi cho một thao tác. */
    private record Routing(String tenant, DataObjectDefinition definition,
                           CutoverState state) {
        boolean record() {
            return state == CutoverState.RECORD;
        }
    }

    private <T> T routed(String operation, String definitionKey, boolean write,
                         java.util.function.Function<Routing, T> body) {
        String tenant = userContext.tenantOrDefault();
        String consumer = LegacyApiTelemetryImpl.currentConsumer();
        java.util.concurrent.atomic.AtomicReference<String> owner =
                new java.util.concurrent.atomic.AtomicReference<>("legacy");
        if (write) {
            maybeAutoCutover(tenant, definitionKey);
        }
        java.util.function.Supplier<T> work = () -> {
            DataObjectDefinition definition =
                    definitionService.getRequired(tenant, definitionKey);
            CutoverState state = null;
            if (definition.serviceBacked()) {
                owner.set("service");
            } else {
                state = cutoverState.state(tenant, definitionKey);
                owner.set(state.name().toLowerCase(java.util.Locale.ROOT));
                if (write && (state == CutoverState.MIGRATING
                        || state == CutoverState.ROLLING_BACK)) {
                    throw new DataObjectException(ErrorCodes.MIGRATION_IN_PROGRESS,
                            409, "Data object " + definitionKey
                                    + " is being migrated; writes are paused");
                }
            }
            return body.apply(new Routing(tenant, definition, state));
        };
        try {
            T result = write
                    ? cutoverState.withWriteFence(tenant, definitionKey, work)
                    : work.get();
            telemetry.record(tenant, operation, consumer, owner.get(), "ok");
            return result;
        } catch (DataObjectException e) {
            telemetry.record(tenant, operation, consumer, owner.get(),
                    e.getErrorCode());
            throw e;
        } catch (RuntimeException e) {
            telemetry.record(tenant, operation, consumer, owner.get(), "error");
            throw e;
        }
    }

    /**
     * Q2 A2 dual-path cut: a definition with no cutover flag and zero
     * legacy rows (measured count) is cut over to RECORD on first
     * write via the migration tool (publish + flag), so new data has
     * exactly one owner. Definitions with legacy data stay LEGACY
     * until an operator applies cutover after a clean dry-run
     * (REST ops surface); never cut blind. Failure stays LEGACY and
     * is logged, not silent.
     */
    private void maybeAutoCutover(String tenant, String definitionKey) {
        if (!autoCutoverEmpty || !recordAdapter.available()) {
            return;
        }
        // Own transaction: a failed publish must not mark the caller
        // write transaction rollback-only.
        var template = new org.springframework.transaction.support.TransactionTemplate(txManager);
        template.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            template.executeWithoutResult(status -> doAutoCutover(tenant, definitionKey));
        } catch (org.springframework.transaction.UnexpectedRollbackException e) {
            LOG.warn("auto-cutover {} {} rolled back; aborting to LEGACY",
                    tenant, definitionKey);
            template.executeWithoutResult(status -> {
                try {
                    if (cutoverState.state(tenant, definitionKey)
                            == CutoverState.MIGRATING) {
                        migrationService.getIfAvailable()
                                .abort(tenant, definitionKey, actor());
                    }
                } catch (RuntimeException abortFailure) {
                    LOG.warn("auto-cutover abort failed for {}/{}: {}",
                            tenant, definitionKey, abortFailure.getMessage());
                }
            });
        }
    }

    private void doAutoCutover(String tenant, String definitionKey) {
        try {
            DataObjectDefinition definition =
                    definitionService.getRequired(tenant, definitionKey);
            if (definition.serviceBacked()
                    || cutoverState.hasFlag(tenant, definitionKey)
                    || instanceRepository.countByTenantIdAndDefinitionKey(
                            tenant, definitionKey) > 0) {
                return;
            }
            DataObjectMigrationService migration =
                    migrationService.getIfAvailable();
            if (migration == null) {
                return;
            }
            var report = migration.apply(tenant, definitionKey, actor(), false);
            LOG.info("auto-cutover {} {} -> {} ({})", tenant, definitionKey,
                    report.state(), report.message());
            if (report.state() != CutoverState.RECORD) {
                migration.abort(tenant, definitionKey, actor());
                LOG.warn("auto-cutover {} {} aborted back to LEGACY",
                        tenant, definitionKey);
            }
        } catch (RuntimeException e) {
            LOG.warn("auto-cutover failed for {}/{}; staying LEGACY: {}",
                    tenant, definitionKey, e.getMessage());
            // Never leave the definition stuck in MIGRATING: abort
            // back to LEGACY so writes keep working on the old owner.
            try {
                if (cutoverState.state(tenant, definitionKey)
                        == CutoverState.MIGRATING) {
                    migrationService.getIfAvailable()
                            .abort(tenant, definitionKey, actor());
                }
            } catch (RuntimeException abortFailure) {
                LOG.warn("auto-cutover abort failed for {}/{}: {}",
                        tenant, definitionKey, abortFailure.getMessage());
            }
        }
    }

    @Transactional
    @Override
    public DataObjectInstance create(String definitionKey, JsonNode data) {
        return routed("instance.create", definitionKey, true, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                JsonNode prepared = validateData(routing.tenant(),
                        routing.definition(), data, null);
                return recordAdapter.create(routing.tenant(), routing.definition(),
                        prepared);
            }
            return legacyCreate(definitionKey, data);
        });
    }

    @Override
    public DataObjectInstance get(String definitionKey, Long id) {
        return routed("instance.get", definitionKey, false, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                return recordAdapter.get(routing.tenant(), routing.definition(), id);
            }
            return legacyGet(definitionKey, id);
        });
    }

    @Override
    public DataObjectInstance lookup(String definitionKey, String externalId) {
        return routed("instance.lookup", definitionKey, false, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                return recordAdapter.lookup(routing.tenant(), routing.definition(),
                        externalId);
            }
            return legacyLookup(definitionKey, externalId);
        });
    }

    @Override
    public DataObjectInstance.Page search(String definitionKey, String query,
                                          Map<String, String> filters, int page,
                                          int size) {
        return routed("instance.search", definitionKey, false, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                return recordAdapter.search(routing.tenant(), routing.definition(),
                        query, filters, page, size);
            }
            return legacySearch(definitionKey, query, filters, page, size);
        });
    }

    @Override
    public List<DataObjectInstance> listAll(String definitionKey) {
        return routed("instance.listAll", definitionKey, false, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                return recordAdapter.listAll(routing.tenant(), routing.definition());
            }
            return legacyListAll(definitionKey);
        });
    }

    @Transactional
    @Override
    public DataObjectInstance update(String definitionKey, Long id, JsonNode data) {
        return routed("instance.update", definitionKey, true, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                JsonNode prepared = validateData(routing.tenant(),
                        routing.definition(), data, id);
                return recordAdapter.update(routing.tenant(), routing.definition(),
                        id, prepared);
            }
            return legacyUpdate(definitionKey, id, data);
        });
    }

    @Transactional
    @Override
    public DataObjectInstance updateExpected(String definitionKey, Long id,
                                             JsonNode data,
                                             int expectedVersion) {
        return routed("instance.updateExpected", definitionKey, true,
                routing -> {
                    if (routing.record()) {
                        checkAllowed(routing.definition());
                        JsonNode prepared = validateData(routing.tenant(),
                                routing.definition(), data, id);
                        return recordAdapter.updateExpected(routing.tenant(),
                                routing.definition(), id, prepared,
                                expectedVersion);
                    }
                    return legacyUpdateExpected(definitionKey, id, data,
                            expectedVersion);
                });
    }

    @Transactional
    @Override
    public void deleteExpected(String definitionKey, Long id,
                               int expectedVersion) {
        routed("instance.deleteExpected", definitionKey, true, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                recordAdapter.deleteExpected(routing.tenant(),
                        routing.definition(), id, expectedVersion);
            } else {
                legacyDeleteExpected(definitionKey, id, expectedVersion);
            }
            return null;
        });
    }

    @Transactional
    @Override
    public void delete(String definitionKey, Long id) {
        routed("instance.delete", definitionKey, true, routing -> {
            if (routing.record()) {
                checkAllowed(routing.definition());
                recordAdapter.delete(routing.tenant(), routing.definition(), id);
            } else {
                legacyDelete(definitionKey, id);
            }
            return null;
        });
    }

    @Transactional
    @Override
    public DataObjectInstance.IdentityLink addLink(Long instanceId, String linkType,
                                                   String targetType,
                                                   String targetId) {
        String tenant = userContext.tenantOrDefault();
        String consumer = LegacyApiTelemetryImpl.currentConsumer();
        var mapping = mapRepository.findByTenantAndLegacyId(tenant,
                Long.toString(instanceId));
        String owner = "legacy";
        try {
            DataObjectInstance.IdentityLink result;
            if (!mapping.isEmpty()) {
                String definitionKey = mapping.get(0).getId().getDefinitionKey();
                CutoverState state = cutoverState.state(tenant, definitionKey);
                owner = state.name().toLowerCase(java.util.Locale.ROOT);
                if (state == CutoverState.MIGRATING
                        || state == CutoverState.ROLLING_BACK) {
                    throw new DataObjectException(ErrorCodes.MIGRATION_IN_PROGRESS,
                            409, "Data object " + definitionKey
                                    + " is being migrated; writes are paused");
                }
                if (state == CutoverState.RECORD) {
                    DataObjectDefinition definition =
                            definitionService.getRequired(tenant, definitionKey);
                    result = cutoverState.withWriteFence(tenant, definitionKey, () -> {
                        recordAdapter.requireRecord(tenant, definition, instanceId);
                        return toLink(linkRepository.save(new ReferenceLinkEntity(
                                tenant, instanceId, linkType, targetType, targetId,
                                actor())));
                    });
                    telemetry.record(tenant, "link.add", consumer, owner, "ok");
                    return result;
                }
            }
            result = legacyAddLink(instanceId, linkType, targetType, targetId);
            telemetry.record(tenant, "link.add", consumer, owner, "ok");
            return result;
        } catch (DataObjectException e) {
            telemetry.record(tenant, "link.add", consumer, owner, e.getErrorCode());
            throw e;
        } catch (RuntimeException e) {
            telemetry.record(tenant, "link.add", consumer, owner, "error");
            throw e;
        }
    }

    @Override
    public List<DataObjectInstance.IdentityLink> links(Long instanceId) {
        String tenant = userContext.tenantOrDefault();
        String consumer = LegacyApiTelemetryImpl.currentConsumer();
        var mapping = mapRepository.findByTenantAndLegacyId(tenant,
                Long.toString(instanceId));
        String owner = "legacy";
        try {
            List<DataObjectInstance.IdentityLink> result;
            if (!mapping.isEmpty()) {
                String definitionKey = mapping.get(0).getId().getDefinitionKey();
                CutoverState state = cutoverState.state(tenant, definitionKey);
                owner = state.name().toLowerCase(java.util.Locale.ROOT);
                if (state == CutoverState.RECORD) {
                    // Link của bản ghi đã xoá mềm bị che như phía cũ
                    // (xoá phía cũ xoá cả link), dù hàng link còn giữ
                    // cho rollback.
                    DataObjectDefinition definition =
                            definitionService.getRequired(tenant, definitionKey);
                    try {
                        recordAdapter.requireRecord(tenant, definition, instanceId);
                        result = legacyLinks(instanceId);
                    } catch (DataObjectException e) {
                        if (!ErrorCodes.INSTANCE_NOT_FOUND.equals(e.getErrorCode())) {
                            throw e;
                        }
                        result = List.of();
                    }
                    telemetry.record(tenant, "link.list", consumer, owner, "ok");
                    return result;
                }
            }
            result = legacyLinks(instanceId);
            telemetry.record(tenant, "link.list", consumer, owner, "ok");
            return result;
        } catch (DataObjectException e) {
            telemetry.record(tenant, "link.list", consumer, owner, e.getErrorCode());
            throw e;
        } catch (RuntimeException e) {
            telemetry.record(tenant, "link.list", consumer, owner, "error");
            throw e;
        }
    }

    private DataObjectInstance legacyCreate(String definitionKey, JsonNode data) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        data = validateData(tenant, definition, data, null);
        if (definition.serviceBacked()) {
            JsonNode result = callService(definition, Actions.CREATE, toMap(data));
            audit(tenant, definitionKey, null, Actions.CREATE, "service-backed create");
            return serviceInstance(definition, result);
        }
        DataObjectInstanceEntity entity = instanceRepository.save(new DataObjectInstanceEntity(
                tenant, definitionKey, textField(data, definition.externalIdField()),
                textField(data, definition.lookupKeyField()), data.toString(), actor()));
        audit(tenant, definitionKey, entity.getId(), Actions.CREATE, "created " + entity.getExternalId());
        return toInstance(entity);
    }

    private DataObjectInstance legacyGet(String definitionKey, Long id) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        return toInstance(requireEntity(tenant, definitionKey, id));
    }

    private DataObjectInstance legacyLookup(String definitionKey, String externalId) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        if (definition.serviceBacked()) {
            String field = definition.externalIdField() == null ? "externalId" : definition.externalIdField();
            JsonNode result = callService(definition, Actions.LOOKUP, Map.of(field, externalId));
            return serviceInstance(definition, result);
        }
        return instanceRepository.findByTenantIdAndDefinitionKeyAndExternalId(tenant, definitionKey, externalId)
                .map(this::toInstance)
                .orElseThrow(() -> new DataObjectException(ErrorCodes.INSTANCE_NOT_FOUND, 404,
                        "No " + definitionKey + " instance with externalId " + externalId));
    }

    private DataObjectInstance.Page legacySearch(String definitionKey, String query,
                                          Map<String, String> filters, int page, int size) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        int pageSize = Math.min(Math.max(1, size), DataObjectDefaults.MAX_PAGE_SIZE);
        int pageIndex = Math.max(0, page);
        List<DataObjectInstance> all;
        if (definition.serviceBacked()) {
            Map<String, Object> inputs = new LinkedHashMap<>();
            if (query != null && !query.isBlank()) inputs.put("q", query);
            inputs.putAll(filters);
            JsonNode result = callService(definition, Actions.SEARCH, inputs);
            all = serviceItems(definition, result);
        } else {
            // Q2: filter/keyword/page in the database, not in memory.
            return legacySearchSql(tenant, definitionKey, query, filters,
                    pageIndex, pageSize);
        }
        int from = Math.min(pageIndex * pageSize, all.size());
        int to = Math.min(from + pageSize, all.size());
        return new DataObjectInstance.Page(all.subList(from, to), pageIndex, pageSize, all.size());
    }

    /**
     * Every instance of a definition in the caller's tenant, oldest first,
     * for server-side filtering/sorting callers (form query table) that need
     * the full set rather than one search page. Same definition existence,
     * allowedGroups and service-backed delegation as {@link #search}; the
     * caller is responsible for bounding what it returns to clients.
     */
    private List<DataObjectInstance> legacyListAll(String definitionKey) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        if (definition.serviceBacked()) {
            JsonNode result = callService(definition, Actions.SEARCH, Map.of());
            return serviceItems(definition, result);
        }
        return instanceRepository
                .findByTenantIdAndDefinitionKeyOrderByIdAsc(tenant, definitionKey).stream()
                .map(this::toInstance)
                .toList();
    }

    private DataObjectInstance legacyUpdate(String definitionKey, Long id, JsonNode data) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        data = validateData(tenant, definition, data, id);
        if (definition.serviceBacked()) {
            Map<String, Object> inputs = new LinkedHashMap<>(toMap(data));
            inputs.put("id", id);
            JsonNode result = callService(definition, Actions.UPDATE, inputs);
            audit(tenant, definitionKey, id, Actions.UPDATE, "service-backed update");
            return serviceInstance(definition, result);
        }
        DataObjectInstanceEntity entity = requireEntity(tenant, definitionKey, id);
        entity.update(textField(data, definition.externalIdField()),
                textField(data, definition.lookupKeyField()), data.toString(), actor());
        try {
            instanceRepository.saveAndFlush(entity);
        } catch (org.springframework.orm.ObjectOptimisticLockingFailureException
                | jakarta.persistence.OptimisticLockException e) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        audit(tenant, definitionKey, id, Actions.UPDATE, "updated " + entity.getExternalId());
        return toInstance(entity);
    }

    /**
     * Version-conditional legacy update: the managed entity's
     * version must equal the caller's expected version, and the
     * flush is a JPA @Version conditional UPDATE (WHERE version =
     * loaded), so a concurrent commit between planning and flush
     * loses with 409 instead of silently overwriting (lost update).
     */
    private DataObjectInstance legacyUpdateExpected(String definitionKey,
            Long id, JsonNode data, int expectedVersion) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        data = validateData(tenant, definition, data, id);
        if (definition.serviceBacked()) {
            // External service owns its rows; no version column to
            // condition on. Documented partial: check-then-write.
            return legacyUpdate(definitionKey, id, data);
        }
        DataObjectInstanceEntity entity = requireEntity(tenant, definitionKey, id);
        if (entity.getVersion() != expectedVersion) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        entity.update(textField(data, definition.externalIdField()),
                textField(data, definition.lookupKeyField()), data.toString(), actor());
        try {
            instanceRepository.saveAndFlush(entity);
        } catch (org.springframework.orm.ObjectOptimisticLockingFailureException
                | jakarta.persistence.OptimisticLockException e) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        audit(tenant, definitionKey, id, Actions.UPDATE, "updated " + entity.getExternalId());
        return toInstance(entity);
    }

    private void legacyDeleteExpected(String definitionKey, Long id,
                                      int expectedVersion) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        if (definition.serviceBacked()) {
            legacyDelete(definitionKey, id);
            return;
        }
        DataObjectInstanceEntity entity = requireEntity(tenant, definitionKey, id);
        if (entity.getVersion() != expectedVersion) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        java.util.List<String> deletedKeys = new ArrayList<>();
        deletedKeys.add(String.valueOf(id));
        if (entity.getExternalId() != null) {
            deletedKeys.add(entity.getExternalId());
        }
        if (entity.getBusinessKey() != null) {
            deletedKeys.add(entity.getBusinessKey());
        }
        constraints.beforeDelete(tenant, definition, deletedKeys);
        linkRepository.deleteByTenantIdAndInstanceId(tenant, id);
        instanceRepository.delete(entity);
        try {
            instanceRepository.flush();
        } catch (org.springframework.orm.ObjectOptimisticLockingFailureException
                | jakarta.persistence.OptimisticLockException e) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 409,
                    "Data object instance " + id + " was modified concurrently");
        }
        audit(tenant, definitionKey, id, Actions.DELETE, "deleted " + entity.getExternalId());
    }

    private void legacyDelete(String definitionKey, Long id) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        if (definition.serviceBacked()) {
            callService(definition, Actions.DELETE, Map.of("id", id));
            audit(tenant, definitionKey, id, Actions.DELETE, "service-backed delete");
            return;
        }
        DataObjectInstanceEntity entity = requireEntity(tenant, definitionKey, id);
        java.util.List<String> deletedKeys = new ArrayList<>();
        deletedKeys.add(String.valueOf(id));
        if (entity.getExternalId() != null) {
            deletedKeys.add(entity.getExternalId());
        }
        if (entity.getBusinessKey() != null) {
            deletedKeys.add(entity.getBusinessKey());
        }
        constraints.beforeDelete(tenant, definition, deletedKeys);
        linkRepository.deleteByTenantIdAndInstanceId(tenant, id);
        instanceRepository.delete(entity);
        audit(tenant, definitionKey, id, Actions.DELETE, "deleted " + entity.getExternalId());
    }

    private DataObjectInstance.IdentityLink legacyAddLink(Long instanceId, String linkType, String targetType, String targetId) {
        String tenant = userContext.tenantOrDefault();
        instanceRepository.findByTenantIdAndId(tenant, instanceId)
                .orElseThrow(() -> new DataObjectException(
                        ErrorCodes.INSTANCE_NOT_FOUND, 404,
                        "Data object instance " + instanceId + " not found"));
        ReferenceLinkEntity saved = linkRepository.save(new ReferenceLinkEntity(
                tenant, instanceId, linkType, targetType, targetId, actor()));
        return toLink(saved);
    }

    private List<DataObjectInstance.IdentityLink> legacyLinks(Long instanceId) {
        String tenant = userContext.tenantOrDefault();
        return linkRepository.findByTenantIdAndInstanceIdOrderByIdAsc(tenant, instanceId).stream()
                .map(this::toLink).toList();
    }


    // ---------- internals ----------

    private void checkAllowed(DataObjectDefinition definition) {
        CurrentUserContext.Principal principal = userContext.get();
        if (principal == null || definition.safeAllowedGroups().isEmpty()) {
            return;
        }
        boolean allowed = definition.safeAllowedGroups().stream().anyMatch(principal.groups()::contains);
        if (!allowed) {
            throw new DataObjectException(ErrorCodes.FORBIDDEN, 403,
                    "User " + principal.userId() + " is not in an allowed group for data object " + definition.key());
        }
    }

    private JsonNode validateData(String tenant, DataObjectDefinition definition,
                                  JsonNode data, Long excludeId) {
        if (data == null || !data.isObject()) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 400, "Instance data must be a JSON object");
        }
        JsonNode prepared = constraints.prepare(tenant, definition, data, excludeId);
        if (definition.dictionaryKey() != null && definition.typeName() != null) {
            dictionaryService.validateValueOrThrow(tenant, definition.dictionaryKey(), definition.typeName(), prepared);
        }
        return prepared;
    }

    private JsonNode callService(DataObjectDefinition definition, String action, Map<String, Object> inputs) {
        String operation = definition.operationFor(action);
        if (operation == null || operation.isBlank()) {
            throw new DataObjectException(ErrorCodes.OPERATION_NOT_CONFIGURED, 400,
                    "Data object " + definition.key() + " has no operation configured for action " + action);
        }
        return serviceExecutionService.executeRaw(definition.serviceKey(), operation, inputs);
    }

    private List<DataObjectInstance> serviceItems(DataObjectDefinition definition, JsonNode result) {
        List<DataObjectInstance> items = new ArrayList<>();
        JsonNode array = result != null && result.has("items") && result.get("items").isArray()
                ? result.get("items") : result;
        if (array != null && array.isArray()) {
            array.forEach(node -> items.add(serviceInstance(definition, node)));
        } else if (array != null && array.isObject()) {
            items.add(serviceInstance(definition, array));
        }
        return items;
    }

    private DataObjectInstance serviceInstance(DataObjectDefinition definition, JsonNode data) {
        return new DataObjectInstance(null, definition.key(), definition.effectiveTenant(),
                textField(data, definition.externalIdField()), textField(data, definition.lookupKeyField()),
                data, definition.version(), Instant.now(), Instant.now(), actor(), actor(), List.of());
    }

    private DataObjectInstance.Page legacySearchSql(
            String tenant, String definitionKey, String query,
            Map<String, String> filters, int pageIndex, int pageSize) {
        StringBuilder where = new StringBuilder(
                " WHERE tenant_id = ? AND definition_key = ?");
        java.util.List<Object> params = new ArrayList<>(
                java.util.List.of(tenant, definitionKey));
        if (filters != null) {
            for (var filter : filters.entrySet()) {
                if (!filter.getKey().matches(
                        "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")) {
                    throw new DataObjectException(ErrorCodes.INSTANCE_INVALID,
                            400, "Invalid search filter field "
                                    + filter.getKey());
                }
                where.append(" AND ").append(constraints.jsonExpr(filter.getKey()))
                        .append(" = ?");
                params.add(filter.getValue());
            }
        }
        if (query != null && !query.isBlank()) {
            where.append(" AND LOWER(data_json) LIKE ? ESCAPE '\\'");
            params.add("%" + query.toLowerCase(java.util.Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%")
                    .replace("_", "\\_") + "%");
        }
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM do_instance" + where, Long.class,
                params.toArray());
        java.util.List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageSize);
        pageParams.add(pageIndex * pageSize);
        var entities = jdbc.query(
                "SELECT id FROM do_instance" + where
                        + " ORDER BY id ASC LIMIT ? OFFSET ?",
                (rs, i) -> rs.getLong(1), pageParams.toArray());
        java.util.List<DataObjectInstance> items = entities.stream()
                .map(id -> toInstance(requireEntity(tenant, definitionKey, id)))
                .toList();
        return new DataObjectInstance.Page(items, pageIndex, pageSize,
                total == null ? 0 : total);
    }

    private boolean matches(DataObjectInstance instance, String query, Map<String, String> filters) {
        if (query != null && !query.isBlank()
                && !instance.data().toString().toLowerCase().contains(query.toLowerCase())) {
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

    private DataObjectInstanceEntity requireEntity(String tenant,
                                                   String definitionKey, Long id) {
        // Q2: id must belong to the definition in the path (was
        // tenant+id only, leaking across definitions in a tenant).
        return instanceRepository.findByTenantIdAndDefinitionKeyAndId(
                        tenant, definitionKey, id)
                .orElseThrow(() -> new DataObjectException(ErrorCodes.INSTANCE_NOT_FOUND, 404,
                        "Data object instance " + id + " not found"));
    }

    private DataObjectInstance toInstance(DataObjectInstanceEntity entity) {
        return new DataObjectInstance(entity.getId(), entity.getDefinitionKey(), entity.getTenantId(),
                entity.getExternalId(), entity.getBusinessKey(), parse(entity.getDataJson()), entity.getVersion(),
                entity.getCreatedAt(), entity.getUpdatedAt(), entity.getCreatedBy(), entity.getUpdatedBy(),
                legacyLinks(entity.getId()));
    }

    private DataObjectInstance.IdentityLink toLink(ReferenceLinkEntity entity) {
        return new DataObjectInstance.IdentityLink(entity.getLinkType(), entity.getTargetType(),
                entity.getTargetId(), entity.getCreatedBy(), entity.getCreatedAt());
    }

    private void audit(String tenant, String definitionKey, Long instanceId, String action, String summary) {
        try {
            // Dual-write: silo row + unified/Quickwit mirror.
            auditWriter.record(new AuditLogEntity(tenant, definitionKey, instanceId, action, actor(), summary));
        } catch (Exception ignored) {
            // audit must never break the business operation
        }
    }

    private String actor() {
        CurrentUserContext.Principal principal = userContext.get();
        return principal == null ? DataObjectDefaults.ANONYMOUS_USER : principal.userId();
    }

    private String textField(JsonNode data, String field) {
        if (data == null || field == null) return null;
        JsonNode value = data.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private Map<String, Object> toMap(JsonNode data) {
        return objectMapper.convertValue(data, new TypeReference<>() {
        });
    }

    private JsonNode parse(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new DataObjectException(ErrorCodes.DEFINITION_CORRUPT, 500, "Stored instance data is corrupt");
        }
    }
}
