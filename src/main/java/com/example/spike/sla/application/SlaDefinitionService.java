package com.example.spike.sla.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.domain.ValidationProblem;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionEntity;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Versioned SLA definition management (SLA-01/SLA-07). */
@Service
public class SlaDefinitionService {

    private final SlaDefinitionRepository repository;
    private final SlaAuditRepository auditRepository;
    private final SlaDefinitionValidator validator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SlaDefinitionService(SlaDefinitionRepository repository, SlaAuditRepository auditRepository,
                                SlaDefinitionValidator validator) {
        this.repository = repository;
        this.auditRepository = auditRepository;
        this.validator = validator;
        seedSample();
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return validator.validate(content);
    }

    public List<ValidationProblem> validate(String tenantId, JsonNode content) {
        return validator.validate(tenantId, content);
    }

    @Transactional
    public SlaDefinition deploy(String tenantId, JsonNode content, String actor) {
        List<ValidationProblem> problems = validator.validate(tenantId, content);
        if (!problems.isEmpty()) {
            throw new SlaException(ErrorCodes.DEFINITION_INVALID, 400,
                    "SLA definition is invalid", problems);
        }
        SlaDefinition definition = fromNode(content);
        String tenant = tenantId == null || tenantId.isBlank() ? definition.effectiveTenant() : tenantId;
        int nextVersion = repository
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(tenant, definition.key())
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        SlaDefinition versioned = new SlaDefinition(definition.key(), definition.name(),
                definition.description(), tenant, nextVersion, definition.slaType(),
                definition.businessCalendarType(), definition.businessCalendarValue(),
                definition.workingWeekIntervals(), definition.holidayCalendarKey(), definition.timezone(),
                definition.completionDueDateValue(), definition.completionDueDateExpression(),
                definition.completionDueDateTimeUnit(), definition.inProgressStartDueDateValue(),
                definition.inProgressStartDueDateExpression(), definition.inProgressStartDueDateTimeUnit(),
                definition.inProgressStartOnClaim(), definition.suspendAllowed(),
                definition.suspendAllowedRoles(), definition.suspendTimeLimitConfig(),
                definition.initializationDefinitions(), definition.assignmentDefinitions(),
                definition.escalationDefinitions(), definition.completionDefinitions());
        repository.save(new SlaDefinitionEntity(tenant, definition.key(), nextVersion, toJson(versioned)));
        auditRepository.save(new SlaAuditEntity(tenant, null, AuditEventTypes.DEFINITION_DEPLOYED, actor,
                definition.key() + " v" + nextVersion));
        return versioned;
    }

    public SlaDefinition getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        var entity = version != null
                ? repository.findByTenantIdAndSlaKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(tenant, key);
        return entity.map(e -> fromJson(e.getDefinitionJson()))
                .orElseThrow(() -> new SlaException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "SLA definition " + key + " not found in tenant " + tenant));
    }

    public List<SlaDefinition> list(String tenantId) {
        Map<String, SlaDefinition> latest = new LinkedHashMap<>();
        repository.findByTenantIdOrderBySlaKeyAscVersionDesc(effectiveTenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(SlaDefinitionEntity::getVersion))
                .forEach(e -> latest.put(e.getSlaKey(), fromJson(e.getDefinitionJson())));
        return List.copyOf(latest.values());
    }

    public List<SlaDefinition> versions(String tenantId, String key) {
        List<SlaDefinition> versions = repository
                .findByTenantIdAndSlaKeyOrderByVersionDesc(effectiveTenant(tenantId), key).stream()
                .map(e -> fromJson(e.getDefinitionJson()))
                .toList();
        if (versions.isEmpty()) {
            throw new SlaException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                    "SLA definition " + key + " not found");
        }
        return versions;
    }

    @Transactional
    public void delete(String tenantId, String key, String actor) {
        String tenant = effectiveTenant(tenantId);
        boolean existed = repository
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(tenant, key).isPresent();
        repository.deleteByTenantIdAndSlaKey(tenant, key);
        if (existed) {
            auditRepository.save(new SlaAuditEntity(tenant, null,
                    AuditEventTypes.DEFINITION_DELETED, actor, key));
        }
    }

    public SlaDefinition fromJson(String json) {
        try {
            return objectMapper.readValue(json, SlaDefinition.class);
        } catch (Exception e) {
            throw new SlaException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored SLA definition cannot be parsed: " + e.getMessage());
        }
    }

    public String toJson(SlaDefinition definition) {
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (Exception e) {
            throw new SlaException(ErrorCodes.DEFINITION_INVALID, 500,
                    "SLA definition cannot be serialized: " + e.getMessage());
        }
    }

    private SlaDefinition fromNode(JsonNode content) {
        try {
            return objectMapper.treeToValue(content, SlaDefinition.class);
        } catch (Exception e) {
            throw new SlaException(ErrorCodes.DEFINITION_INVALID, 400,
                    "SLA definition cannot be parsed: " + e.getMessage());
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSample() {
        if (repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                SlaDefaults.DEFAULT_TENANT, "loanApplicationSLA").isPresent()) {
            return;
        }
        SlaDefinition sample = new SlaDefinition("loanApplicationSLA", "Loan Application SLA", "",
                SlaDefaults.DEFAULT_TENANT, 1, "completion", "24_7", null, null, null, null,
                "4", null, "hour", null, null, null, false, false, List.of(), null,
                List.of(), List.of(), List.of(), List.of());
        repository.save(new SlaDefinitionEntity(SlaDefaults.DEFAULT_TENANT, sample.key(), 1, toJson(sample)));
    }
}
