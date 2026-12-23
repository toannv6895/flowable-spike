package com.example.spike.datadictionary.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.datadictionary.api.DictionaryDefaults;
import com.example.spike.datadictionary.api.ErrorCodes;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.datadictionary.infrastructure.persistence.DataDictionaryEntity;
import com.example.spike.datadictionary.infrastructure.persistence.DataDictionaryRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Application service of the Data Dictionary module: deploy/resolve/list/delete + value validation. */
@Service
public class DataDictionaryServiceImpl implements DataDictionaryService {

    private final DataDictionaryRepository repository;
    private final DictionaryDefinitionValidator definitionValidator;
    private final ValueValidator valueValidator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataDictionaryServiceImpl(DataDictionaryRepository repository, DictionaryDefinitionValidator definitionValidator,
                                 ValueValidator valueValidator) {
        this.repository = repository;
        this.definitionValidator = definitionValidator;
        this.valueValidator = valueValidator;
        seedSample();
    }

    @Transactional
    @Override
    public DataDictionaryDefinition deploy(DataDictionaryDefinition definition) {
        definitionValidator.validate(definition);
        String tenant = definition.effectiveTenant();
        int nextVersion = repository
                .findFirstByTenantIdAndDictionaryKeyOrderByVersionDesc(tenant, definition.key())
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        DataDictionaryDefinition versioned = definition.withVersion(nextVersion);
        repository.save(new DataDictionaryEntity(tenant, definition.key(), nextVersion, toJson(versioned)));
        return versioned;
    }

    @Override
    public DataDictionaryDefinition getRequired(String tenantId, String key) {
        return getRequired(tenantId, key, null);
    }

    @Override
    public DataDictionaryDefinition getRequired(String tenantId, String key, Integer version) {
        String tenant = tenantId == null || tenantId.isBlank() ? DictionaryDefaults.DEFAULT_TENANT : tenantId;
        var entity = version != null
                ? repository.findByTenantIdAndDictionaryKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndDictionaryKeyOrderByVersionDesc(tenant, key);
        return entity.map(e -> fromJson(e.getDefinitionJson()))
                .orElseThrow(() -> new DataDictionaryException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "Data dictionary " + key + " not found in tenant " + tenant));
    }

    @Override
    public List<DataDictionaryDefinition> list(String tenantId) {
        String tenant = tenantId == null || tenantId.isBlank() ? DictionaryDefaults.DEFAULT_TENANT : tenantId;
        Map<String, DataDictionaryDefinition> latest = new LinkedHashMap<>();
        repository.findByTenantId(tenant).stream()
                .sorted(Comparator.comparingInt(DataDictionaryEntity::getVersion))
                .forEach(e -> latest.put(e.getDictionaryKey(), fromJson(e.getDefinitionJson())));
        return List.copyOf(latest.values());
    }

    @Transactional
    @Override
    public void delete(String tenantId, String key) {
        String tenant = tenantId == null || tenantId.isBlank() ? DictionaryDefaults.DEFAULT_TENANT : tenantId;
        repository.deleteByTenantIdAndDictionaryKey(tenant, key);
    }

    @Override
    public List<String> validateValue(String tenantId, String dictionaryKey, String typeName, JsonNode value) {
        DataDictionaryDefinition definition = getRequired(tenantId, dictionaryKey);
        if (definition.type(typeName) == null && !TypeKinds.PRIMITIVES.contains(typeName)) {
            throw new DataDictionaryException(ErrorCodes.TYPE_NOT_FOUND, 404,
                    "Type " + typeName + " not found in dictionary " + dictionaryKey);
        }
        return valueValidator.validate(definition, typeName, value);
    }

    @Override
    public void validateValueOrThrow(String tenantId, String dictionaryKey, String typeName, JsonNode value) {
        DataDictionaryDefinition definition = getRequired(tenantId, dictionaryKey);
        valueValidator.validateOrThrow(definition, typeName, value);
    }

    private void seedSample() {
        try {
            getRequired(DictionaryDefaults.DEFAULT_TENANT, "customerDictionary");
        } catch (DataDictionaryException e) {
            deploy(sampleDictionary());
        }
    }

    private DataDictionaryDefinition sampleDictionary() {
        var field = new java.util.function.Function<Object[], DataDictionaryDefinition.FieldDef>() {
            @Override
            public DataDictionaryDefinition.FieldDef apply(Object[] a) {
                return new DataDictionaryDefinition.FieldDef((String) a[0], (String) a[1], (Boolean) a[2],
                        (String) a[3], Map.of("en", (String) a[0], "vi", (String) a[0]), (Integer) a[4]);
            }
        };
        return new DataDictionaryDefinition("customerDictionary", "Customer Dictionary",
                DictionaryDefaults.DEFAULT_TENANT, 0, List.of(
                new DataDictionaryDefinition.TypeDef("Customer", TypeKinds.OBJECT, List.of(
                        field.apply(new Object[]{"id", "string", true, "^C-\\d+$", 1}),
                        field.apply(new Object[]{"name", "string", true, null, 2}),
                        field.apply(new Object[]{"email", "string", false, "^[^@\\s]+@[^@\\s]+$", 3}),
                        field.apply(new Object[]{"risk", "RiskAssessment", false, null, 4}),
                        field.apply(new Object[]{"tags", "TagList", false, null, 5}),
                        field.apply(new Object[]{"documents", "DocumentList", false, null, 6})),
                        null, null, Map.of("en", "Customer", "vi", "Khách hàng")),
                new DataDictionaryDefinition.TypeDef("RiskAssessment", TypeKinds.OBJECT, List.of(
                        field.apply(new Object[]{"tier", "RiskTier", true, null, 1}),
                        field.apply(new Object[]{"score", "integer", false, null, 2})),
                        null, null, Map.of("en", "Risk assessment")),
                new DataDictionaryDefinition.TypeDef("RiskTier", TypeKinds.ENUM, List.of(), null,
                        List.of("LOW", "MEDIUM", "HIGH"), Map.of("en", "Risk tier")),
                new DataDictionaryDefinition.TypeDef("TagList", TypeKinds.ARRAY, List.of(), "string", null, Map.of()),
                new DataDictionaryDefinition.TypeDef("Document", TypeKinds.CONTENT_ITEM, List.of(), null, null, Map.of()),
                new DataDictionaryDefinition.TypeDef("DocumentList", TypeKinds.ARRAY, List.of(), "Document", null, Map.of())));
    }

    private String toJson(DataDictionaryDefinition definition) {
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (Exception e) {
            throw new DataDictionaryException(ErrorCodes.DEFINITION_CORRUPT, 500, "Cannot serialize dictionary: " + e.getMessage());
        }
    }

    private DataDictionaryDefinition fromJson(String json) {
        try {
            return objectMapper.readValue(json, DataDictionaryDefinition.class);
        } catch (Exception e) {
            throw new DataDictionaryException(ErrorCodes.DEFINITION_CORRUPT, 500, "Stored dictionary is corrupt: " + e.getMessage());
        }
    }
}
