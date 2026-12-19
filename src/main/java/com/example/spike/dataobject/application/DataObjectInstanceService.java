package com.example.spike.dataobject.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.datadictionary.application.DataDictionaryService;
import com.example.spike.dataobject.domain.Actions;
import com.example.spike.dataobject.domain.DataObjectDefaults;
import com.example.spike.dataobject.domain.DataObjectDefinition;
import com.example.spike.dataobject.domain.DataObjectException;
import com.example.spike.dataobject.domain.DataObjectInstance;
import com.example.spike.dataobject.domain.ErrorCodes;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogRepository;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceRepository;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkEntity;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkRepository;
import com.example.spike.serviceregistry.application.CurrentUserContext;
import com.example.spike.serviceregistry.application.ServiceExecutionService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data object runtime: internal CRUD/search/lookup with dictionary validation,
 * service-backed delegation to the Service Registry, reference links and audit.
 */
@Service
public class DataObjectInstanceService {

    private final DataObjectDefinitionService definitionService;
    private final DataObjectInstanceRepository instanceRepository;
    private final ReferenceLinkRepository linkRepository;
    private final AuditLogRepository auditRepository;
    private final DataObjectAuditWriter auditWriter;
    private final DataDictionaryService dictionaryService;
    private final ServiceExecutionService serviceExecutionService;
    private final CurrentUserContext userContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataObjectInstanceService(DataObjectDefinitionService definitionService,
                                     DataObjectInstanceRepository instanceRepository,
                                     ReferenceLinkRepository linkRepository,
                                     AuditLogRepository auditRepository,
                                     DataObjectAuditWriter auditWriter,
                                     DataDictionaryService dictionaryService,
                                     ServiceExecutionService serviceExecutionService,
                                     CurrentUserContext userContext) {
        this.definitionService = definitionService;
        this.instanceRepository = instanceRepository;
        this.linkRepository = linkRepository;
        this.auditRepository = auditRepository;
        this.auditWriter = auditWriter;
        this.dictionaryService = dictionaryService;
        this.serviceExecutionService = serviceExecutionService;
        this.userContext = userContext;
    }

    @Transactional
    public DataObjectInstance create(String definitionKey, JsonNode data) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        validateData(tenant, definition, data);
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

    public DataObjectInstance get(String definitionKey, Long id) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        return toInstance(requireEntity(tenant, id));
    }

    public DataObjectInstance lookup(String definitionKey, String externalId) {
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

    public DataObjectInstance.Page search(String definitionKey, String query,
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
            all = instanceRepository.findByTenantIdAndDefinitionKeyOrderByIdAsc(tenant, definitionKey).stream()
                    .map(this::toInstance)
                    .filter(i -> matches(i, query, filters))
                    .toList();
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
    public List<DataObjectInstance> listAll(String definitionKey) {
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

    @Transactional
    public DataObjectInstance update(String definitionKey, Long id, JsonNode data) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        validateData(tenant, definition, data);
        if (definition.serviceBacked()) {
            Map<String, Object> inputs = new LinkedHashMap<>(toMap(data));
            inputs.put("id", id);
            JsonNode result = callService(definition, Actions.UPDATE, inputs);
            audit(tenant, definitionKey, id, Actions.UPDATE, "service-backed update");
            return serviceInstance(definition, result);
        }
        DataObjectInstanceEntity entity = requireEntity(tenant, id);
        entity.update(textField(data, definition.externalIdField()),
                textField(data, definition.lookupKeyField()), data.toString(), actor());
        instanceRepository.save(entity);
        audit(tenant, definitionKey, id, Actions.UPDATE, "updated " + entity.getExternalId());
        return toInstance(entity);
    }

    @Transactional
    public void delete(String definitionKey, Long id) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitionService.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        if (definition.serviceBacked()) {
            callService(definition, Actions.DELETE, Map.of("id", id));
            audit(tenant, definitionKey, id, Actions.DELETE, "service-backed delete");
            return;
        }
        DataObjectInstanceEntity entity = requireEntity(tenant, id);
        linkRepository.deleteByTenantIdAndInstanceId(tenant, id);
        instanceRepository.delete(entity);
        audit(tenant, definitionKey, id, Actions.DELETE, "deleted " + entity.getExternalId());
    }

    @Transactional
    public DataObjectInstance.IdentityLink addLink(Long instanceId, String linkType, String targetType, String targetId) {
        String tenant = userContext.tenantOrDefault();
        requireEntity(tenant, instanceId);
        ReferenceLinkEntity saved = linkRepository.save(new ReferenceLinkEntity(
                tenant, instanceId, linkType, targetType, targetId, actor()));
        return toLink(saved);
    }

    public List<DataObjectInstance.IdentityLink> links(Long instanceId) {
        String tenant = userContext.tenantOrDefault();
        return linkRepository.findByTenantIdAndInstanceIdOrderByIdAsc(tenant, instanceId).stream()
                .map(this::toLink).toList();
    }

    public List<AuditLogEntity> auditLog() {
        return auditRepository.findTop100ByTenantIdOrderByIdDesc(userContext.tenantOrDefault());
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

    private void validateData(String tenant, DataObjectDefinition definition, JsonNode data) {
        if (data == null || !data.isObject()) {
            throw new DataObjectException(ErrorCodes.INSTANCE_INVALID, 400, "Instance data must be a JSON object");
        }
        if (definition.dictionaryKey() != null && definition.typeName() != null) {
            dictionaryService.validateValueOrThrow(tenant, definition.dictionaryKey(), definition.typeName(), data);
        }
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

    private DataObjectInstanceEntity requireEntity(String tenant, Long id) {
        return instanceRepository.findByTenantIdAndId(tenant, id)
                .orElseThrow(() -> new DataObjectException(ErrorCodes.INSTANCE_NOT_FOUND, 404,
                        "Data object instance " + id + " not found"));
    }

    private DataObjectInstance toInstance(DataObjectInstanceEntity entity) {
        return new DataObjectInstance(entity.getId(), entity.getDefinitionKey(), entity.getTenantId(),
                entity.getExternalId(), entity.getBusinessKey(), parse(entity.getDataJson()), entity.getVersion(),
                entity.getCreatedAt(), entity.getUpdatedAt(), entity.getCreatedBy(), entity.getUpdatedBy(),
                links(entity.getId()));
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
