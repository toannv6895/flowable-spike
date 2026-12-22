package com.example.spike.sla.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.domain.ValidationProblem;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionEntity;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned SLA definition management (SLA-01/SLA-07).
 *
 * <p>The {@code loanApplicationSLA} sample seed materialises lazily
 * per tenant on first access (list, or a read of the seed key
 * itself), like every other module's {@code ensureSeed(tenant)}: the
 * seed loanCase references that key, so seeding it only in the
 * default tenant left a fresh tenant's loanCase validate/deploy
 * blocked 422 on a dangling SLA reference (EXP-W5-5 residual).
 * Seeding is insert-only: an existing version (seed or user edit)
 * is never overwritten, and a custom key in another tenant still
 * reads as 404.
 */
@Service
public class SlaDefinitionService {

    /** Serialises first-access seeding per tenant in this JVM (the
     *  same JVM-local limitation TenantDeployLock documents); without
     *  it two concurrent first accesses race the unique
     *  (tenant,key,version) constraint and one fails. */
    private static final ConcurrentHashMap<String, Object> SEED_LOCKS =
            new ConcurrentHashMap<>();

    private final SlaDefinitionRepository repository;
    private final SlaAuditWriter auditWriter;
    private final SlaDefinitionValidator validator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Self proxy so seeding runs in its own write transaction even
     *  when the caller is a read-only read; null in hand-built tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ObjectProvider<SlaDefinitionService> selfProvider;

    public SlaDefinitionService(SlaDefinitionRepository repository, SlaAuditWriter auditWriter,
                                SlaDefinitionValidator validator) {
        this.repository = repository;
        this.auditWriter = auditWriter;
        this.validator = validator;
        seedSample();
    }

    /**
     * Materialises the loanApplicationSLA seed in {@code tenantId}
     * when absent. Fast path is one existence read; the insert runs
     * under a per-tenant lock in a REQUIRES_NEW transaction so a
     * read-only caller still gets a committed seed it can then read,
     * and concurrent first accesses cannot race the version
     * constraint.
     */
    public void ensureSeed(String tenantId) {
        if (repository == null) {
            return;
        }
        String tenant = effectiveTenant(tenantId);
        if (seedPresent(tenant)) {
            return;
        }
        synchronized (SEED_LOCKS.computeIfAbsent(tenant,
                ignored -> new Object())) {
            SlaDefinitionService self = selfProvider == null
                    ? null : selfProvider.getIfAvailable();
            if (self != null && self != this) {
                self.seedTx(tenant);
            } else {
                seedTx(tenant);
            }
        }
    }

    /** Insert-only seed write; existing versions are left untouched. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void seedTx(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        if (seedPresent(tenant)) {
            return;
        }
        SlaDefinition sample = seedDefinition(tenant);
        repository.save(new SlaDefinitionEntity(tenant, sample.key(), 1,
                toJson(sample)));
    }

    private boolean seedPresent(String tenant) {
        return repository
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                        tenant, SlaDefaults.SEED_SLA_KEY)
                .isPresent();
    }

    private void ensureSeedIfRequested(String tenant, String key) {
        if (SlaDefaults.SEED_SLA_KEY.equals(key)) {
            ensureSeed(tenant);
        }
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
        auditWriter.record(new SlaAuditEntity(tenant, null, AuditEventTypes.DEFINITION_DEPLOYED, actor,
                definition.key() + " v" + nextVersion));
        return versioned;
    }

    public SlaDefinition getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        ensureSeedIfRequested(tenant, key);
        var entity = version != null
                ? repository.findByTenantIdAndSlaKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(tenant, key);
        return entity.map(e -> fromJson(e.getDefinitionJson()))
                .orElseThrow(() -> new SlaException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "SLA definition " + key + " not found in tenant " + tenant));
    }

    public List<SlaDefinition> list(String tenantId) {
        ensureSeed(tenantId);
        Map<String, SlaDefinition> latest = new LinkedHashMap<>();
        repository.findByTenantIdOrderBySlaKeyAscVersionDesc(effectiveTenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(SlaDefinitionEntity::getVersion))
                .forEach(e -> latest.put(e.getSlaKey(), fromJson(e.getDefinitionJson())));
        return List.copyOf(latest.values());
    }

    public List<SlaDefinition> versions(String tenantId, String key) {
        ensureSeedIfRequested(effectiveTenant(tenantId), key);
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
            auditWriter.record(new SlaAuditEntity(tenant, null,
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
        if (seedPresent(SlaDefaults.DEFAULT_TENANT)) {
            return;
        }
        SlaDefinition sample = seedDefinition(SlaDefaults.DEFAULT_TENANT);
        repository.save(new SlaDefinitionEntity(SlaDefaults.DEFAULT_TENANT, sample.key(), 1, toJson(sample)));
    }

    /** One seed definition source for startup + per-tenant ensure. */
    private SlaDefinition seedDefinition(String tenant) {
        return new SlaDefinition(SlaDefaults.SEED_SLA_KEY,
                "Loan Application SLA", "",
                tenant, 1, "completion", "24_7", null, null, null, null,
                "4", null, "hour", null, null, null, false, false,
                List.of(), null,
                List.of(), List.of(), List.of(), List.of());
    }
}
