package com.example.spike.eventregistry.engine;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.domain.EventDefinition;
import org.flowable.eventregistry.api.EventRepositoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Deploys generated .event/.channel JSON into the OSS Event Registry engine.
 * Event definitions always deploy (correlation subscriptions depend on them).
 * Internal channels deploy when the engine accepts them; otherwise our
 * runtime drives the inbound pipeline programmatically (INTERNAL_RUNTIME).
 * Broker/REST channels stay CONFIG_ONLY in this slice: no broker adapter is
 * on the classpath and sandbox networking blocks real brokers, so claiming
 * a live listener would be false. Their generated JSON is still exportable.
 */
@Component
public class EngineDeployer {

    private static final Logger LOG = LoggerFactory.getLogger(EngineDeployer.class);

    public record DeployResult(String engineStatus, String engineDeploymentId, String detail) {
    }

    private final EventRepositoryService eventRepositoryService;
    private final EngineJsonGenerator jsonGenerator;

    public EngineDeployer(EventRepositoryService eventRepositoryService,
                          EngineJsonGenerator jsonGenerator) {
        this.eventRepositoryService = eventRepositoryService;
        this.jsonGenerator = jsonGenerator;
    }

    public DeployResult deployEvent(EventDefinition definition) {
        try {
            var deployment = eventRepositoryService.createDeployment()
                    .name("event-" + definition.key() + "-v" + definition.version())
                    .tenantId(definition.effectiveTenant())
                    .addEventDefinition(definition.key() + ".event",
                            jsonGenerator.eventJson(definition))
                    .deploy();
            return new DeployResult(EventDefaults.ENGINE_DEPLOYED, deployment.getId(), null);
        } catch (RuntimeException e) {
            LOG.warn("Event definition {} failed to deploy to engine: {}",
                    definition.key(), e.getMessage());
            return new DeployResult(EventDefaults.ENGINE_FAILED, null, e.getMessage());
        }
    }

    public DeployResult deployChannel(ChannelDefinition definition) {
        if (ChannelTypes.BROKER.contains(definition.type())) {
            return new DeployResult(EventDefaults.ENGINE_CONFIG_ONLY, null,
                    "No live " + definition.type() + " adapter in this deployment; "
                            + "definition and generated .channel JSON are stored only");
        }
        try {
            var deployment = eventRepositoryService.createDeployment()
                    .name("channel-" + definition.key() + "-v" + definition.version())
                    .tenantId(definition.effectiveTenant())
                    .addChannelDefinition(definition.key() + ".channel",
                            jsonGenerator.channelJson(definition))
                    .deploy();
            return new DeployResult(EventDefaults.ENGINE_DEPLOYED, deployment.getId(), null);
        } catch (RuntimeException e) {
            LOG.info("Channel {} not accepted as engine channel definition ({}); "
                    + "runtime will drive the pipeline programmatically",
                    definition.key(), e.getMessage());
            return new DeployResult(EventDefaults.ENGINE_INTERNAL_RUNTIME, null, e.getMessage());
        }
    }

    /** Undeploy one engine deployment; missing deployments are ignored. */
    public void undeploy(String engineDeploymentId) {
        if (engineDeploymentId == null || engineDeploymentId.isBlank()) {
            return;
        }
        try {
            eventRepositoryService.deleteDeployment(engineDeploymentId);
        } catch (RuntimeException e) {
            LOG.warn("Engine deployment {} could not be deleted: {}",
                    engineDeploymentId, e.getMessage());
        }
    }
}
