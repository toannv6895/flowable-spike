package com.example.spike.dataobject.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectDefaults;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.ErrorCodes;
import com.example.spike.dataobject.api.StorageTypes;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectDefinitionEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectDefinitionRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Data object definition management: deploy with versioning, resolve, list, delete. */
@Service
public class DataObjectDefinitionServiceImpl implements DataObjectDefinitionService {

    private final DataObjectDefinitionRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataObjectDefinitionServiceImpl(DataObjectDefinitionRepository repository) {
        this.repository = repository;
        seedSample();
    }

    @Transactional
    @Override
    public DataObjectDefinition deploy(DataObjectDefinition definition) {
        validate(definition);
        String tenant = definition.effectiveTenant();
        int nextVersion = repository
                .findFirstByTenantIdAndDefinitionKeyOrderByVersionDesc(tenant, definition.key())
                .map(e -> e.getVersion() + 1).orElse(1);
        DataObjectDefinition versioned = definition.withVersion(nextVersion);
        repository.save(new DataObjectDefinitionEntity(tenant, definition.key(), nextVersion, toJson(versioned)));
        return versioned;
    }

    @Override
    public DataObjectDefinition getRequired(String tenantId, String key) {
        String tenant = tenant(tenantId);
        return repository.findFirstByTenantIdAndDefinitionKeyOrderByVersionDesc(tenant, key)
                .map(e -> fromJson(e.getDefinitionJson()))
                .orElseThrow(() -> new DataObjectException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "Data object definition " + key + " not found in tenant " + tenant));
    }

    @Override
    public List<DataObjectDefinition> list(String tenantId) {
        Map<String, DataObjectDefinition> latest = new LinkedHashMap<>();
        repository.findByTenantId(tenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(DataObjectDefinitionEntity::getVersion))
                .forEach(e -> latest.put(e.getDefinitionKey(), fromJson(e.getDefinitionJson())));
        return List.copyOf(latest.values());
    }

    @Transactional
    @Override
    public void delete(String tenantId, String key) {
        repository.deleteByTenantIdAndDefinitionKey(tenant(tenantId), key);
    }

    private void validate(DataObjectDefinition definition) {
        if (definition == null || definition.key() == null || definition.key().isBlank()) {
            throw new DataObjectException(ErrorCodes.DEFINITION_INVALID, 400, "Definition key is required");
        }
        if (definition.serviceBacked()
                && (definition.serviceKey() == null || definition.serviceKey().isBlank())) {
            throw new DataObjectException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Service-backed data object needs serviceKey");
        }
        if (!StorageTypes.INTERNAL.equals(definition.effectiveStorageType())
                && !StorageTypes.SERVICE.equals(definition.effectiveStorageType())) {
            throw new DataObjectException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Unsupported storage type " + definition.storageType());
        }
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? DataObjectDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSample() {
        try {
            getRequired(DataObjectDefaults.DEFAULT_TENANT, "customer");
        } catch (DataObjectException e) {
            deploy(new DataObjectDefinition("customer", "Customer", DataObjectDefaults.DEFAULT_TENANT, 0,
                    "customerDictionary", "Customer", StorageTypes.INTERNAL, null, Map.of(),
                    "id", "id", List.of(), List.of(
                    new DataObjectDefinition.FieldMapping("id", "id"),
                    new DataObjectDefinition.FieldMapping("name", "name"))));
        }
    }

    private String toJson(DataObjectDefinition definition) {
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (Exception e) {
            throw new DataObjectException(ErrorCodes.DEFINITION_CORRUPT, 500, "Cannot serialize definition: " + e.getMessage());
        }
    }

    private DataObjectDefinition fromJson(String json) {
        try {
            return objectMapper.readValue(json, DataObjectDefinition.class);
        } catch (Exception e) {
            throw new DataObjectException(ErrorCodes.DEFINITION_CORRUPT, 500, "Stored definition is corrupt: " + e.getMessage());
        }
    }
}
