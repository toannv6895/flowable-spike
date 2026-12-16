package com.example.spike.eventregistry.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.EventRegistryException;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.domain.ValidationProblem;
import com.example.spike.eventregistry.engine.EngineDeployer;
import com.example.spike.eventregistry.engine.InternalChannelRegistrar;
import com.example.spike.eventregistry.infrastructure.persistence.EventDefinitionEntity;
import com.example.spike.eventregistry.infrastructure.persistence.EventDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned event definition management (EVT-01). Deploying stores a new
 * version for tenant/key (latest version wins for the pipeline) and deploys
 * the generated .event JSON into the OSS Event Registry engine.
 */
@Service
public class EventDefinitionService {

    private final EventDefinitionRepository repository;
    private final DefinitionValidators validators;
    private final DefinitionJsonCodec codec;
    private final EngineDeployer engineDeployer;

    public EventDefinitionService(EventDefinitionRepository repository,
                                  DefinitionValidators validators,
                                  DefinitionJsonCodec codec,
                                  EngineDeployer engineDeployer,
                                  InternalChannelRegistrar channelRegistrar) {
        this.repository = repository;
        this.validators = validators;
        this.codec = codec;
        this.engineDeployer = engineDeployer;
        // Dependency only: internal/rest channel types must be registered
        // with the engine before seed definitions deploy.
        if (channelRegistrar == null) {
            throw new IllegalStateException("channel registrar missing");
        }
        seedSamples();
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return validators.validateEvent(codec.fromNode(content, EventDefinition.class));
    }

    @Transactional
    public EventDefinition deploy(String tenantId, JsonNode content) {
        return deploy(tenantId, codec.fromNode(content, EventDefinition.class));
    }

    @Transactional
    public EventDefinition deploy(String tenantId, EventDefinition definition) {
        List<ValidationProblem> problems = validators.validateEvent(definition);
        if (!problems.isEmpty()) {
            throw new EventRegistryException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Event definition is invalid", problems);
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? definition.effectiveTenant() : tenantId;
        int nextVersion = repository
                .findFirstByTenantIdAndEventKeyOrderByVersionDesc(tenant, definition.key())
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        EventDefinition versioned = definition.withVersionAndEngine(tenant, nextVersion, null, null);
        EngineDeployer.DeployResult result = engineDeployer.deployEvent(versioned);
        EventDefinition deployed = versioned.withVersionAndEngine(tenant, nextVersion,
                result.engineStatus(), result.engineDeploymentId());
        repository.save(new EventDefinitionEntity(tenant, definition.key(), nextVersion,
                codec.toJson(deployed), result.engineDeploymentId()));
        return deployed;
    }

    public EventDefinition getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        var entity = version != null
                ? repository.findByTenantIdAndEventKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndEventKeyOrderByVersionDesc(tenant, key);
        return entity.map(e -> codec.fromJson(e.getDefinitionJson(), EventDefinition.class))
                .orElseThrow(() -> new EventRegistryException(ErrorCodes.EVENT_NOT_FOUND, 404,
                        "Event definition " + key + " not found in tenant " + tenant));
    }

    public List<EventDefinition> list(String tenantId) {
        Map<String, EventDefinition> latest = new LinkedHashMap<>();
        repository.findByTenantIdOrderByEventKeyAscVersionDesc(effectiveTenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(EventDefinitionEntity::getVersion))
                .forEach(e -> latest.put(e.getEventKey(),
                        codec.fromJson(e.getDefinitionJson(), EventDefinition.class)));
        return List.copyOf(latest.values());
    }

    public List<EventDefinition> versions(String tenantId, String key) {
        List<EventDefinition> versions = repository
                .findByTenantIdAndEventKeyOrderByVersionDesc(effectiveTenant(tenantId), key).stream()
                .map(e -> codec.fromJson(e.getDefinitionJson(), EventDefinition.class))
                .toList();
        if (versions.isEmpty()) {
            throw new EventRegistryException(ErrorCodes.EVENT_NOT_FOUND, 404,
                    "Event definition " + key + " not found");
        }
        return versions;
    }

    /** Deletes all versions and undeploys their engine deployments. */
    @Transactional
    public void delete(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        repository.findByTenantIdAndEventKeyOrderByVersionDesc(tenant, key)
                .forEach(e -> engineDeployer.undeploy(e.getEngineDeploymentId()));
        repository.deleteByTenantIdAndEventKey(tenant, key);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? EventDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSamples() {
        if (repository.findFirstByTenantIdAndEventKeyOrderByVersionDesc(
                EventDefaults.DEFAULT_TENANT, "loanApproved").isPresent()) {
            return;
        }
        deploy(EventDefaults.DEFAULT_TENANT, new EventDefinition("loanApproved", "Loan approved",
                "Published when a loan application is approved", EventDefaults.DEFAULT_TENANT, null,
                List.of(
                        new PayloadField("loanId", "string", false, true, false, null, false),
                        new PayloadField("approvedBy", "string", false, false, false, null, false),
                        new PayloadField("amount", "double", false, false, false, null, false),
                        new PayloadField("source", "string", true, false, false, null, false)),
                null, null));
        deploy(EventDefaults.DEFAULT_TENANT, new EventDefinition("loanDisbursed", "Loan disbursed",
                "Published when the approved loan amount is disbursed",
                EventDefaults.DEFAULT_TENANT, null,
                List.of(
                        new PayloadField("loanId", "string", false, true, false, null, false),
                        new PayloadField("disbursedAmount", "double", false, false, false, null, false)),
                null, null));
        deploy(EventDefaults.DEFAULT_TENANT, new EventDefinition("orderPlaced", "Order placed",
                "Published when a customer places an order", EventDefaults.DEFAULT_TENANT, null,
                List.of(
                        new PayloadField("orderId", "string", false, true, false, null, false),
                        new PayloadField("customerId", "string", false, false, false, null, false),
                        new PayloadField("total", "double", false, false, false, null, false),
                        new PayloadField("currency", "string", false, false, false, null, false)),
                null, null));
    }
}
