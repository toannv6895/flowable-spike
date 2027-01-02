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
import com.example.spike.dataobject.api.InstanceEgressScope;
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
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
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
            DataObjectInstance created;
            if (routing.record()) {
                checkAllowed(routing.definition());
                JsonNode prepared = validateData(routing.tenant(),
                        routing.definition(), data, null);
                created = recordAdapter.create(routing.tenant(),
                        routing.definition(), prepared);
            } else {
                created = legacyCreate(definitionKey, data);
            }
            return maskIfEgress(routing, created);
        });
    }

    @Override
    public DataObjectInstance get(String definitionKey, Long id) {
        return routed("instance.get", definitionKey, false, routing -> {
            DataObjectInstance found;
            if (routing.record()) {
                checkAllowed(routing.definition());
                found = recordAdapter.get(routing.tenant(),
                        routing.definition(), id);
            } else {
                found = legacyGet(definitionKey, id);
            }
            return maskIfEgress(routing, found);
        });
    }

    @Override
    public DataObjectInstance lookup(String definitionKey, String externalId) {
        return routed("instance.lookup", definitionKey, false, routing -> {
            checkAllowed(routing.definition());
            if (egressMasked()) {
                // QA Q2 vong 4: externalId suy tu truong taint thi
                // lookup dung/sai gia tri la oracle doan-xac-nhan
                // (200/404) du response da mask. Non-steward nhan
                // 404 dong nhat nhu khong ton tai, steward binh
                // thuong; allowedGroups 403 o tren giu nguyen.
                Taint taint = taintFor(routing.tenant(),
                        routing.definition());
                String externalField = effectiveExternalIdField(
                        routing.definition());
                if (taint.maskAll() || (externalField != null
                        && taint.masked().contains(externalField))) {
                    throw new DataObjectException(
                            ErrorCodes.INSTANCE_NOT_FOUND, 404,
                            "No " + definitionKey
                                    + " instance with externalId "
                                    + externalId);
                }
            }
            DataObjectInstance found;
            if (routing.record()) {
                found = recordAdapter.lookup(routing.tenant(),
                        routing.definition(), externalId);
            } else {
                found = legacyLookup(definitionKey, externalId);
            }
            return maskIfEgress(routing, found);
        });
    }

    /** Truong suy ra externalId: khai tuong minh, service-backed
     *  khong khai thi mac dinh "externalId" (legacyLookup), con lai
     *  external_id luon null nen khong co oracle. */
    private static String effectiveExternalIdField(
            DataObjectDefinition definition) {
        if (definition.externalIdField() != null) {
            return definition.externalIdField();
        }
        return definition.serviceBacked() ? "externalId" : null;
    }

    @Override
    public DataObjectInstance.Page search(String definitionKey, String query,
                                          Map<String, String> filters, int page,
                                          int size) {
        return routed("instance.search", definitionKey, false, routing -> {
            if (egressMasked()) {
                Taint taint = taintFor(routing.tenant(),
                        routing.definition());
                if (taint.maskAll() || !taint.masked().isEmpty()) {
                    return egressSearch(routing, definitionKey, query,
                            filters, page, size, taint);
                }
            }
            DataObjectInstance.Page result;
            if (routing.record()) {
                checkAllowed(routing.definition());
                result = recordAdapter.search(routing.tenant(),
                        routing.definition(), query, filters, page, size);
            } else {
                result = legacySearch(definitionKey, query, filters, page,
                        size);
            }
            return maskPageIfEgress(routing, result);
        });
    }

    @Override
    public List<DataObjectInstance> listAll(String definitionKey) {
        return routed("instance.listAll", definitionKey, false, routing -> {
            List<DataObjectInstance> all;
            if (routing.record()) {
                checkAllowed(routing.definition());
                all = recordAdapter.listAll(routing.tenant(),
                        routing.definition());
            } else {
                all = legacyListAll(definitionKey);
            }
            if (!egressMasked()) {
                return all;
            }
            Taint taint = taintFor(routing.tenant(), routing.definition());
            return all.stream()
                    .map(instance -> maskInstance(routing.definition(),
                            taint, instance))
                    .toList();
        });
    }

    @Override
    public <T> T guardedWrite(java.util.Set<String> changedFields,
                              java.util.function.Supplier<T> body) {
        return InstanceEgressScope.guardedWrite(changedFields, body);
    }

    @Override
    public BatchResolvePolicy batchResolvePolicy(String definitionKey) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition =
                definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        if (steward()) {
            return new BatchResolvePolicy(true, false,
                    java.util.Set.of(),
                    effectiveExternalIdField(definition),
                    definition.lookupKeyField());
        }
        Taint taint = taintFor(tenant, definition);
        return new BatchResolvePolicy(false, taint.maskAll(),
                taint.masked(), effectiveExternalIdField(definition),
                definition.lookupKeyField());
    }

    @Transactional
    @Override
    public DataObjectInstance update(String definitionKey, Long id, JsonNode data) {
        return routed("instance.update", definitionKey, true, routing -> {
            JsonNode effective = preserveTaintedOnUpdate(routing, id, data);
            DataObjectInstance updated;
            if (routing.record()) {
                checkAllowed(routing.definition());
                JsonNode prepared = validateData(routing.tenant(),
                        routing.definition(), effective, id);
                updated = recordAdapter.update(routing.tenant(),
                        routing.definition(), id, prepared);
            } else {
                updated = legacyUpdate(definitionKey, id, effective);
            }
            return maskIfEgress(routing, updated);
        });
    }

    @Transactional
    @Override
    public DataObjectInstance updateExpected(String definitionKey, Long id,
                                             JsonNode data,
                                             int expectedVersion) {
        return routed("instance.updateExpected", definitionKey, true,
                routing -> {
                    JsonNode effective = preserveTaintedOnUpdate(routing,
                            id, data);
                    DataObjectInstance updated;
                    if (routing.record()) {
                        checkAllowed(routing.definition());
                        JsonNode prepared = validateData(routing.tenant(),
                                routing.definition(), effective, id);
                        updated = recordAdapter.updateExpected(
                                routing.tenant(), routing.definition(), id,
                                prepared, expectedVersion);
                    } else {
                        updated = legacyUpdateExpected(definitionKey, id,
                                effective, expectedVersion);
                    }
                    return maskIfEgress(routing, updated);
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
                    pageIndex, pageSize, null);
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



    // ---------- QA Q2 vong 3: egress mask sensitive/taint ----------

    static final String UNMASK_GROUP = "data-steward";
    static final String MASK = "***";

    /** masked = truong taint; maskAll = dictionary khai nhung khong
     *  giai duoc (fail-closed); visibleFields = field khong mask. */
    private record Taint(java.util.Set<String> masked, boolean maskAll,
                         List<String> visibleFields) {
    }

    @Override
    public java.util.Set<String> taintedFieldNames(
            String tenantId, DataObjectDefinition definition,
            java.util.Set<String> groups) {
        if (groups != null && groups.contains(UNMASK_GROUP)) {
            return java.util.Set.of();
        }
        Taint taint = taintFor(tenantId, definition);
        return taint.maskAll() ? null : taint.masked();
    }

    private boolean steward() {
        var principal = userContext.get();
        return principal != null && principal.groups() != null
                && principal.groups().contains(UNMASK_GROUP);
    }

    private boolean egressMasked() {
        return InstanceEgressScope.active() && !steward();
    }

    private Taint taintFor(String tenant, DataObjectDefinition definition) {
        if (definition.dictionaryKey() == null
                || definition.dictionaryKey().isBlank()
                || definition.typeName() == null
                || definition.typeName().isBlank()) {
            return new Taint(java.util.Set.of(), false, List.of());
        }
        try {
            var dictionary = dictionaryService.getRequired(tenant,
                    definition.dictionaryKey());
            var type = dictionary.type(definition.typeName());
            if (type == null) {
                return new Taint(java.util.Set.of(), true, List.of());
            }
            java.util.Set<String> masked = type.taintedFieldNames(dictionary);
            List<String> visible = type.safeFields().stream()
                    .map(field -> field.name())
                    .filter(name -> name != null && !masked.contains(name))
                    .toList();
            return new Taint(masked, false, visible);
        } catch (RuntimeException e) {
            // Dictionary khai trong definition nhung khong doc duoc:
            // khong chung minh duoc field nao sach -> mask tat ca
            // (fail-closed), steward van thay day du.
            LOG.warn("egress mask fail-closed {}/{}: {}", tenant,
                    definition.key(), e.getMessage());
            return new Taint(java.util.Set.of(), true, List.of());
        }
    }

    private DataObjectInstance maskIfEgress(Routing routing,
                                            DataObjectInstance instance) {
        if (!egressMasked() || instance == null) {
            return instance;
        }
        return maskInstance(routing.definition(),
                taintFor(routing.tenant(), routing.definition()), instance);
    }

    private DataObjectInstance.Page maskPageIfEgress(
            Routing routing, DataObjectInstance.Page page) {
        if (!egressMasked() || page == null) {
            return page;
        }
        Taint taint = taintFor(routing.tenant(), routing.definition());
        return new DataObjectInstance.Page(
                page.items().stream()
                        .map(instance -> maskInstance(routing.definition(),
                                taint, instance))
                        .toList(),
                page.page(), page.size(), page.total());
    }

    private DataObjectInstance maskInstance(DataObjectDefinition definition,
                                            Taint taint,
                                            DataObjectInstance instance) {
        if (instance == null
                || (!taint.maskAll() && taint.masked().isEmpty())) {
            return instance;
        }
        String externalId = instance.externalId();
        String externalField = effectiveExternalIdField(definition);
        if (externalId != null && (taint.maskAll()
                || (externalField != null
                        && taint.masked().contains(externalField)))) {
            externalId = MASK;
        }
        String businessKey = instance.businessKey();
        if (businessKey != null && (taint.maskAll()
                || taint.masked().contains(definition.lookupKeyField()))) {
            businessKey = MASK;
        }
        return new DataObjectInstance(instance.id(),
                instance.definitionKey(), instance.tenantId(), externalId,
                businessKey, maskData(instance.data(), taint),
                instance.version(), instance.createdAt(),
                instance.updatedAt(), instance.createdBy(),
                instance.updatedBy(), instance.identityLinks());
    }

    /** Mask de quy: moi khoa trung ten truong taint o bat ky do sau
     *  nao (object long nhau/mang) deu thanh ***. */
    private JsonNode maskData(JsonNode data, Taint taint) {
        if (data == null) {
            return null;
        }
        if (data.isObject()) {
            ObjectNode copy = objectMapper.createObjectNode();
            data.properties().forEach(entry -> {
                if (taint.maskAll()
                        || taint.masked().contains(entry.getKey())) {
                    copy.put(entry.getKey(), MASK);
                } else {
                    copy.set(entry.getKey(),
                            maskData(entry.getValue(), taint));
                }
            });
            return copy;
        }
        if (data.isArray()) {
            ArrayNode copy = objectMapper.createArrayNode();
            data.forEach(item -> copy.add(maskData(item, taint)));
            return copy;
        }
        return data;
    }

    /**
     * Search egress non-steward khi co truong taint: filter tren
     * truong mask bi chan (oracle), keyword chi khop tren du lieu da
     * mask/field khong mask, ket qua mask. Cross-tenant/allowedGroups
     * giu nguyen qua checkAllowed + getRequired o routed().
     */
    private DataObjectInstance.Page egressSearch(
            Routing routing, String definitionKey, String query,
            Map<String, String> filters, int page, int size, Taint taint) {
        checkAllowed(routing.definition());
        if (filters != null) {
            for (String field : filters.keySet()) {
                String root = field.split("\\.")[0];
                if (taint.maskAll() || taint.masked().contains(root)) {
                    throw new DataObjectException(
                            ErrorCodes.INSTANCE_INVALID, 400,
                            "Field " + root + " is masked and cannot be "
                                    + "used as a search filter");
                }
            }
        }
        int pageSize = Math.min(Math.max(1, size),
                DataObjectDefaults.MAX_PAGE_SIZE);
        int pageIndex = Math.max(0, page);
        boolean keyword = query != null && !query.isBlank();
        if (taint.maskAll() && keyword) {
            return new DataObjectInstance.Page(List.of(), pageIndex,
                    pageSize, 0);
        }
        if (!keyword) {
            DataObjectInstance.Page result = routing.record()
                    ? recordAdapter.search(routing.tenant(),
                            routing.definition(), query, filters, page, size)
                    : legacySearch(definitionKey, query, filters, page,
                            size);
            return maskPage(routing.definition(), taint, result);
        }
        if (!routing.record() && !routing.definition().serviceBacked()) {
            DataObjectInstance.Page result = legacySearchSql(
                    routing.tenant(), definitionKey, query, filters,
                    pageIndex, pageSize, taint.visibleFields());
            return maskPage(routing.definition(), taint, result);
        }
        // RECORD/service-backed: adapter quet toan bo trong bo nho,
        // khop keyword tren ban da mask de khong thanh oracle.
        List<DataObjectInstance> raw = routing.record()
                ? recordAdapter.listAll(routing.tenant(),
                        routing.definition())
                : legacyListAll(definitionKey);
        List<DataObjectInstance> matched = raw.stream()
                .map(instance -> maskInstance(routing.definition(), taint,
                        instance))
                .filter(instance -> matches(instance, query,
                        filters == null ? Map.of() : filters))
                .toList();
        int from = Math.min(pageIndex * pageSize, matched.size());
        int to = Math.min(from + pageSize, matched.size());
        return new DataObjectInstance.Page(matched.subList(from, to),
                pageIndex, pageSize, matched.size());
    }

    private DataObjectInstance.Page maskPage(DataObjectDefinition definition,
                                             Taint taint,
                                             DataObjectInstance.Page page) {
        return new DataObjectInstance.Page(
                page.items().stream()
                        .map(instance -> maskInstance(definition, taint,
                                instance))
                        .toList(),
                page.page(), page.size(), page.total());
    }

    /**
     * Blind-write guard (QA Q2 vong 3+4): write huong nguoi dung cua
     * non-steward khong duoc cham truong sensitive/taint ngoai bo
     * sot (omit) hoac echo "***" (giu gia tri dang luu). Dat gia
     * tri khac, ke ca null/0/bang gia tri dang luu, bi chan 400 va
     * khong ghi gi (bang gia tri dang luu cung la oracle doan-xac-
     * nhan neu cho qua). Egress REST: moi truong trong payload la
     * tuong minh. Batch/master-detail (guardedWrite): chi
     * changedFields la tuong minh, truong merge nguyen trang tu ban
     * luu khong bi coi la cham. Steward va duong noi bo (process
     * task) giu nguyen ngu nghia ghi de toan bo. Service-backed
     * khong co ban doi chieu de preserve nen cham tuong minh truong
     * taint, ke ca echo "***", bi chan 400 ro rang thay vi ghi de.
     */
    private JsonNode preserveTaintedOnUpdate(Routing routing, Long id,
                                             JsonNode data) {
        java.util.Set<String> guarded =
                InstanceEgressScope.guardedChangedFields();
        boolean egress = egressMasked();
        if (steward() || (!egress && guarded == null)
                || data == null || !data.isObject()) {
            return data;
        }
        // null = moi truong payload tuong minh (egress REST).
        java.util.Set<String> explicit = egress ? null : guarded;
        Taint taint = taintFor(routing.tenant(), routing.definition());
        if (!taint.maskAll() && taint.masked().isEmpty()) {
            return data;
        }
        if (routing.definition().serviceBacked()) {
            checkAllowed(routing.definition());
            java.util.Set<String> fields = new java.util.HashSet<>();
            if (taint.maskAll()) {
                data.propertyNames().forEach(fields::add);
            } else {
                fields.addAll(taint.masked());
            }
            for (String field : fields) {
                if (data.has(field) && (explicit == null
                        || explicit.contains(field))) {
                    throw blindWrite(field);
                }
            }
            return data;
        }
        JsonNode existing;
        if (routing.record()) {
            checkAllowed(routing.definition());
            existing = recordAdapter.get(routing.tenant(),
                    routing.definition(), id).data();
        } else {
            existing = parse(requireEntity(routing.tenant(),
                    routing.definition().key(), id).getDataJson());
            checkAllowed(routing.definition());
        }
        if (existing == null || !existing.isObject()) {
            return data;
        }
        ObjectNode merged = (ObjectNode) data.deepCopy();
        java.util.Set<String> fields = new java.util.HashSet<>();
        if (taint.maskAll()) {
            existing.properties().forEach(e -> fields.add(e.getKey()));
            merged.properties().forEach(e -> fields.add(e.getKey()));
        } else {
            fields.addAll(taint.masked());
        }
        for (String field : fields) {
            JsonNode incoming = merged.get(field);
            boolean echoMask = incoming != null && incoming.isString()
                    && MASK.equals(incoming.asString());
            if (incoming == null || echoMask) {
                if (existing.has(field)) {
                    merged.set(field, existing.get(field).deepCopy());
                } else {
                    merged.remove(field);
                }
            } else if (explicit == null || explicit.contains(field)) {
                throw blindWrite(field);
            }
            // Batch merge nguyen trang truong taint (khong nam trong
            // changedFields): giu nguyen gia tri dang luu.
        }
        return merged;
    }

    private DataObjectException blindWrite(String field) {
        return new DataObjectException(ErrorCodes.INSTANCE_INVALID, 400,
                "Field " + field + " is sensitive and cannot be "
                        + "changed by a non-steward caller; omit it or "
                        + "send \"***\" to keep the stored value");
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
            Map<String, String> filters, int pageIndex, int pageSize,
            List<String> keywordFields) {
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
            // QA Q2 vong 3: egress non-steward keyword chi quet field
            // khong mask (keywordFields), khong quet data_json tho lam
            // oracle gia tri sensitive. null = duong noi bo cu.
            if (keywordFields == null) {
                where.append(" AND LOWER(data_json) LIKE ? ESCAPE '\\'");
            } else if (keywordFields.isEmpty()) {
                where.append(" AND 1 = 0");
            } else {
                StringBuilder concat = new StringBuilder();
                for (String field : keywordFields) {
                    if (!field.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                        continue;
                    }
                    if (!concat.isEmpty()) {
                        concat.append(" || ' ' || ");
                    }
                    concat.append("COALESCE(")
                            .append(constraints.jsonExpr(field))
                            .append(", '')");
                }
                if (concat.isEmpty()) {
                    where.append(" AND 1 = 0");
                } else {
                    where.append(" AND LOWER(").append(concat)
                            .append(") LIKE ? ESCAPE '\\'");
                }
            }
            if (where.toString().contains("LIKE ?")) {
                params.add("%" + query.toLowerCase(java.util.Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_") + "%");
            }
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
