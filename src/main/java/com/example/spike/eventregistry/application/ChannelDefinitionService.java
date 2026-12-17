package com.example.spike.eventregistry.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.domain.EventRegistryException;
import com.example.spike.eventregistry.domain.ValidationProblem;
import com.example.spike.eventregistry.engine.EngineDeployer;
import com.example.spike.eventregistry.engine.InternalChannelRegistrar;
import com.example.spike.eventregistry.external.ChannelLifecycleEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.example.spike.eventregistry.infrastructure.persistence.ChannelDefinitionEntity;
import com.example.spike.eventregistry.infrastructure.persistence.ChannelDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned channel definition management (EVT-02/EVT-03). Internal and
 * enabled broker channels deploy to the OSS engine (live listener/producer
 * for brokers); disabled broker channels are stored with generated
 * .channel JSON (CONFIG_ONLY). Deploying a new version undeploys the
 * previous engine deployment so only the latest listener stays registered.
 */
@Service
public class ChannelDefinitionService {

    private final ChannelDefinitionRepository repository;
    private final DefinitionValidators validators;
    private final DefinitionJsonCodec codec;
    private final EngineDeployer engineDeployer;
    private final ApplicationEventPublisher eventPublisher;

    public ChannelDefinitionService(ChannelDefinitionRepository repository,
                                    DefinitionValidators validators,
                                    DefinitionJsonCodec codec,
                                    EngineDeployer engineDeployer,
                                  InternalChannelRegistrar channelRegistrar,
                                  ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.validators = validators;
        this.codec = codec;
        this.engineDeployer = engineDeployer;
        this.eventPublisher = eventPublisher;
        // Dependency only: internal/rest channel types must be registered
        // with the engine before seed definitions deploy.
        if (channelRegistrar == null) {
            throw new IllegalStateException("channel registrar missing");
        }
        seedSamples();
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return validators.validateChannel(codec.fromNode(content, ChannelDefinition.class));
    }

    @Transactional
    public ChannelDefinition deploy(String tenantId, JsonNode content) {
        return deploy(tenantId, codec.fromNode(content, ChannelDefinition.class));
    }

    @Transactional
    public ChannelDefinition deploy(String tenantId, ChannelDefinition definition) {
        List<ValidationProblem> problems = validators.validateChannel(definition);
        if (!problems.isEmpty()) {
            throw new EventRegistryException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Channel definition is invalid", problems);
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? definition.effectiveTenant() : tenantId;
        var previous = repository
                .findFirstByTenantIdAndChannelKeyOrderByVersionDesc(tenant, definition.key());
        int nextVersion = previous.map(e -> e.getVersion() + 1).orElse(1);
        ChannelDefinition versioned = definition.withVersionAndEngine(tenant, nextVersion, null, null);
        // Latest-version semantics: listener endpoints are keyed by channel
        // key, so the previous deployment must be undeployed BEFORE the new
        // one registers, otherwise undeploying it would stop the new
        // listener. If the new deploy then fails, the channel is stored
        // FAILED/CONFIG_ONLY and can simply be redeployed.
        previous.ifPresent(old -> engineDeployer.undeploy(old.getEngineDeploymentId()));
        EngineDeployer.DeployResult result = engineDeployer.deployChannel(versioned);
        ChannelDefinition deployed = versioned.withVersionAndEngine(tenant, nextVersion,
                result.engineStatus(), result.engineDeploymentId());
        repository.save(new ChannelDefinitionEntity(tenant, definition.key(), nextVersion,
                codec.toJson(deployed), result.engineDeploymentId()));
        // Inbound external pollers/routes follow the latest version.
        eventPublisher.publishEvent(ChannelLifecycleEvent.deployed(deployed));
        return deployed;
    }

    public ChannelDefinition getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        var entity = version != null
                ? repository.findByTenantIdAndChannelKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndChannelKeyOrderByVersionDesc(tenant, key);
        return entity.map(e -> codec.fromJson(e.getDefinitionJson(), ChannelDefinition.class))
                .orElseThrow(() -> new EventRegistryException(ErrorCodes.CHANNEL_NOT_FOUND, 404,
                        "Channel definition " + key + " not found in tenant " + tenant));
    }

    public List<ChannelDefinition> list(String tenantId) {
        Map<String, ChannelDefinition> latest = new LinkedHashMap<>();
        repository.findByTenantIdOrderByChannelKeyAscVersionDesc(effectiveTenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(ChannelDefinitionEntity::getVersion))
                .forEach(e -> latest.put(e.getChannelKey(),
                        codec.fromJson(e.getDefinitionJson(), ChannelDefinition.class)));
        return List.copyOf(latest.values());
    }

    public List<ChannelDefinition> versions(String tenantId, String key) {
        List<ChannelDefinition> versions = repository
                .findByTenantIdAndChannelKeyOrderByVersionDesc(effectiveTenant(tenantId), key).stream()
                .map(e -> codec.fromJson(e.getDefinitionJson(), ChannelDefinition.class))
                .toList();
        if (versions.isEmpty()) {
            throw new EventRegistryException(ErrorCodes.CHANNEL_NOT_FOUND, 404,
                    "Channel definition " + key + " not found");
        }
        return versions;
    }

    @Transactional
    public void delete(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        repository.findByTenantIdAndChannelKeyOrderByVersionDesc(tenant, key)
                .forEach(e -> engineDeployer.undeploy(e.getEngineDeploymentId()));
        repository.deleteByTenantIdAndChannelKey(tenant, key);
        eventPublisher.publishEvent(ChannelLifecycleEvent.deleted(tenant, key));
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? EventDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSamples() {
        if (repository.findFirstByTenantIdAndChannelKeyOrderByVersionDesc(
                EventDefaults.DEFAULT_TENANT, "loanInternalInbound").isPresent()) {
            return;
        }
        deploy(EventDefaults.DEFAULT_TENANT, new ChannelDefinition(
                "loanInternalInbound", "Loan internal inbound", "Internal channel for loan events",
                EventDefaults.DEFAULT_TENANT, null, ChannelTypes.INBOUND, ChannelTypes.INTERNAL,
                "loanApproved", null, ChannelTypes.FORMAT_JSON,
                ChannelTypes.DETECT_FIXED, "loanApproved",
                ChannelTypes.DETECT_FIXED, EventDefaults.DEFAULT_TENANT,
                List.of(), ChannelTypes.AUTH_NONE, null, null, Map.of(), null, null));
        deploy(EventDefaults.DEFAULT_TENANT, new ChannelDefinition(
                "loanInternalOutbound", "Loan internal outbound", "Internal channel processes publish to",
                EventDefaults.DEFAULT_TENANT, null, ChannelTypes.OUTBOUND, ChannelTypes.INTERNAL,
                "loanApproved", null, ChannelTypes.FORMAT_JSON,
                null, null, null, null,
                List.of(), ChannelTypes.AUTH_NONE, null, null, Map.of(), null, null));
        deploy(EventDefaults.DEFAULT_TENANT, new ChannelDefinition(
                "orderWebhookInbound", "Order webhook inbound", "REST webhook receiving order events",
                EventDefaults.DEFAULT_TENANT, null, ChannelTypes.INBOUND, ChannelTypes.REST,
                "orderPlaced", null, ChannelTypes.FORMAT_JSON,
                ChannelTypes.DETECT_JSON_FIELD, "eventKey",
                ChannelTypes.DETECT_FIXED, EventDefaults.DEFAULT_TENANT,
                List.of(), ChannelTypes.AUTH_API_KEY, "secret://order-webhook-key", "X-Api-Key",
                Map.of(), null, null));
        deploy(EventDefaults.DEFAULT_TENANT, new ChannelDefinition(
                "loanWebhookOutbound", "Loan webhook outbound", "REST webhook sending loan events",
                EventDefaults.DEFAULT_TENANT, null, ChannelTypes.OUTBOUND, ChannelTypes.REST,
                "loanApproved", null, ChannelTypes.FORMAT_JSON,
                null, null, null, null,
                List.of(), ChannelTypes.AUTH_HMAC, "secret://loan-webhook-signing", "X-Signature",
                Map.of("url", "http://localhost:18099/loan-events", "method", "POST"), null, null));
        deploy(EventDefaults.DEFAULT_TENANT, new ChannelDefinition(
                "orderKafkaInbound", "Order Kafka inbound", "Kafka orders channel (live when kafka broker enabled)",
                EventDefaults.DEFAULT_TENANT, null, ChannelTypes.INBOUND, ChannelTypes.KAFKA,
                "orderPlaced", "orders", ChannelTypes.FORMAT_JSON,
                ChannelTypes.DETECT_FIXED, "orderPlaced",
                ChannelTypes.DETECT_FIXED, EventDefaults.DEFAULT_TENANT,
                List.of(), ChannelTypes.AUTH_NONE, null, null,
                // Bootstrap/credentials are server-side configuration
                // (spike.eventregistry.kafka.*), not channel model options.
                Map.of("groupId", "spike-orders", "concurrency", "2"), null, null));
    }
}
