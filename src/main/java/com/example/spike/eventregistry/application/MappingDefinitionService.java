package com.example.spike.eventregistry.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.domain.EventRegistryException;
import com.example.spike.eventregistry.domain.MappingDefinition;
import com.example.spike.eventregistry.domain.ValidationProblem;
import com.example.spike.eventregistry.infrastructure.persistence.MappingDefinitionEntity;
import com.example.spike.eventregistry.infrastructure.persistence.MappingDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Versioned BPMN/CMMN event mapping management (EVT-04). */
@Service
public class MappingDefinitionService {

    private final MappingDefinitionRepository repository;
    private final DefinitionValidators validators;
    private final DefinitionJsonCodec codec;

    public MappingDefinitionService(MappingDefinitionRepository repository,
                                    DefinitionValidators validators,
                                    DefinitionJsonCodec codec) {
        this.repository = repository;
        this.validators = validators;
        this.codec = codec;
        seedSamples();
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return validators.validateMapping(codec.fromNode(content, MappingDefinition.class));
    }

    @Transactional
    public MappingDefinition deploy(String tenantId, JsonNode content) {
        return deploy(tenantId, codec.fromNode(content, MappingDefinition.class));
    }

    @Transactional
    public MappingDefinition deploy(String tenantId, MappingDefinition definition) {
        List<ValidationProblem> problems = validators.validateMapping(definition);
        if (!problems.isEmpty()) {
            throw new EventRegistryException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Mapping definition is invalid", problems);
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? definition.effectiveTenant() : tenantId;
        int nextVersion = repository
                .findFirstByTenantIdAndMappingKeyOrderByVersionDesc(tenant, definition.key())
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        MappingDefinition versioned = definition.withVersion(tenant, nextVersion);
        repository.save(new MappingDefinitionEntity(tenant, definition.key(), nextVersion,
                codec.toJson(versioned)));
        return versioned;
    }

    public MappingDefinition getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        var entity = version != null
                ? repository.findByTenantIdAndMappingKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndMappingKeyOrderByVersionDesc(tenant, key);
        return entity.map(e -> codec.fromJson(e.getDefinitionJson(), MappingDefinition.class))
                .orElseThrow(() -> new EventRegistryException(ErrorCodes.MAPPING_NOT_FOUND, 404,
                        "Mapping definition " + key + " not found in tenant " + tenant));
    }

    public List<MappingDefinition> list(String tenantId) {
        Map<String, MappingDefinition> latest = new LinkedHashMap<>();
        repository.findByTenantIdOrderByMappingKeyAscVersionDesc(effectiveTenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(MappingDefinitionEntity::getVersion))
                .forEach(e -> latest.put(e.getMappingKey(),
                        codec.fromJson(e.getDefinitionJson(), MappingDefinition.class)));
        return List.copyOf(latest.values());
    }

    public List<MappingDefinition> versions(String tenantId, String key) {
        List<MappingDefinition> versions = repository
                .findByTenantIdAndMappingKeyOrderByVersionDesc(effectiveTenant(tenantId), key).stream()
                .map(e -> codec.fromJson(e.getDefinitionJson(), MappingDefinition.class))
                .toList();
        if (versions.isEmpty()) {
            throw new EventRegistryException(ErrorCodes.MAPPING_NOT_FOUND, 404,
                    "Mapping definition " + key + " not found");
        }
        return versions;
    }

    @Transactional
    public void delete(String tenantId, String key) {
        repository.deleteByTenantIdAndMappingKey(effectiveTenant(tenantId), key);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? EventDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSamples() {
        if (repository.findFirstByTenantIdAndMappingKeyOrderByVersionDesc(
                EventDefaults.DEFAULT_TENANT, "loanStartMapping").isPresent()) {
            return;
        }
        deploy(EventDefaults.DEFAULT_TENANT, new MappingDefinition(
                "loanStartMapping", "Loan process start mapping", EventDefaults.DEFAULT_TENANT, null,
                MappingDefinition.SCOPE_BPMN_START, "loanApproved", "loanInternalInbound",
                List.of(
                        new MappingDefinition.MappingEntry("loanId", "loanId", "in", null, "string"),
                        new MappingDefinition.MappingEntry("approvedBy", "approvedBy", "in", null, "string"),
                        new MappingDefinition.MappingEntry("amount", "loanAmount", "in", null, "double"))));
        deploy(EventDefaults.DEFAULT_TENANT, new MappingDefinition(
                "loanBoundaryMapping", "Loan disbursed boundary mapping",
                EventDefaults.DEFAULT_TENANT, null,
                MappingDefinition.SCOPE_BPMN_BOUNDARY, "loanDisbursed", "loanInternalInbound",
                List.of(
                        new MappingDefinition.MappingEntry("loanId", "loanId", "correlation",
                                "${loanId}", "string"),
                        new MappingDefinition.MappingEntry("disbursedAmount", "disbursedAmount",
                                "in", null, "double"))));
        deploy(EventDefaults.DEFAULT_TENANT, new MappingDefinition(
                "loanSendMapping", "Loan approved send mapping", EventDefaults.DEFAULT_TENANT, null,
                MappingDefinition.SCOPE_BPMN_SEND, "loanApproved", "loanInternalOutbound",
                List.of(
                        new MappingDefinition.MappingEntry("loanId", "loanId", "out", null, "string"),
                        new MappingDefinition.MappingEntry("approvedBy", "approvedBy", "out", null, "string"),
                        new MappingDefinition.MappingEntry("amount", "loanAmount", "out", null, "double"))));
        deploy(EventDefaults.DEFAULT_TENANT, new MappingDefinition(
                "loanCaseListenerMapping", "Loan case listener mapping",
                EventDefaults.DEFAULT_TENANT, null,
                MappingDefinition.SCOPE_CMMN_LISTENER, "loanApproved", "loanInternalInbound",
                List.of(
                        new MappingDefinition.MappingEntry("loanId", "loanId", "correlation",
                                "${loanId}", "string"),
                        new MappingDefinition.MappingEntry("approvedBy", "approvedBy", "in", null, "string"))));
    }
}
