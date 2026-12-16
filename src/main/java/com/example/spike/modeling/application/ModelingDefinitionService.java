package com.example.spike.modeling.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionEntity;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned, tenant-scoped store for modeling definitions. Every save
 * inserts a new version (drafts may be invalid; validation is a separate
 * endpoint), reads return the latest version per key, and another tenant's
 * definition is indistinguishable from a missing one (404).
 */
@Service
public class ModelingDefinitionService {

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");

    private final ModelingDefinitionRepository repository;
    private final ModelingJsonCodec codec;

    public ModelingDefinitionService(ModelingDefinitionRepository repository,
                                     ModelingJsonCodec codec) {
        this.repository = repository;
        this.codec = codec;
    }

    @Transactional
    public ModelingDefinition save(String tenantId, String type, String key, String name,
                                   JsonNode content, String xml) {
        requireSupportedType(type);
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400,
                    "key must match " + KEY_PATTERN.pattern());
        }
        if (name == null || name.isBlank()) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400, "name is required");
        }
        int version = repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        ModelingDefinitionEntity saved = repository.save(new ModelingDefinitionEntity(
                tenantId, type, key, name, version, codec.toJson(content), xml, Instant.now()));
        return view(saved);
    }

    /** Latest version per key in the tenant, optionally filtered by type. */
    @Transactional(readOnly = true)
    public List<ModelingDefinition> list(String tenantId, String type) {
        List<ModelingDefinitionEntity> rows = type == null || type.isBlank()
                ? repository.findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(tenantId)
                : repository.findByTenantIdAndModelTypeOrderByDefinitionKeyAscVersionDesc(
                        tenantId, requireSupportedType(type));
        Map<String, ModelingDefinition> latest = new LinkedHashMap<>();
        for (ModelingDefinitionEntity row : rows) {
            latest.putIfAbsent(row.getModelType() + "/" + row.getDefinitionKey(), view(row));
        }
        return new ArrayList<>(latest.values());
    }

    @Transactional(readOnly = true)
    public ModelingDefinition getRequired(String tenantId, String type, String key) {
        requireSupportedType(type);
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .map(this::view)
                .orElseThrow(() -> new ModelingException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "No " + type + " definition '" + key + "' in this tenant"));
    }

    @Transactional(readOnly = true)
    public boolean exists(String tenantId, String type, String key) {
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .isPresent();
    }

    public String requireSupportedType(String type) {
        if (!ModelingTypes.isSupported(type)) {
            throw new ModelingException(ErrorCodes.TYPE_UNSUPPORTED, 400,
                    "type must be one of " + ModelingTypes.ALL);
        }
        return type;
    }

    private ModelingDefinition view(ModelingDefinitionEntity entity) {
        return new ModelingDefinition(entity.getModelType(), entity.getDefinitionKey(),
                entity.getName(), entity.getVersion(), entity.getTenantId(),
                codec.fromJson(entity.getContentJson()), entity.getXml(), entity.getUpdatedAt());
    }
}
