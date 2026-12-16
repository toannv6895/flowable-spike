package com.example.spike.eventregistry.engine;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.domain.EventDefinition;
import org.flowable.eventregistry.api.EventRepositoryService;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Deploys generated .event/.channel JSON into the OSS Event Registry engine.
 * Event definitions always deploy (correlation subscriptions depend on them).
 * Internal channels deploy when the engine accepts them; otherwise our
 * runtime drives the inbound pipeline programmatically (INTERNAL_RUNTIME).
 * Broker channels deploy to the engine (live listener/producer via the OSS
 * Spring processors) only when the broker is enabled server-side; otherwise
 * they stay CONFIG_ONLY so claiming a live listener would be false. Their
 * generated JSON is still exportable either way.
 */
@Component
public class EngineDeployer {

    private static final Logger LOG = LoggerFactory.getLogger(EngineDeployer.class);

    public record DeployResult(String engineStatus, String engineDeploymentId, String detail) {
    }

    private final EventRepositoryService eventRepositoryService;
    private final EngineJsonGenerator jsonGenerator;
    private final BrokerProperties brokerProperties;
    private final ObjectProvider<RabbitAdmin> rabbitAdmin;

    public EngineDeployer(EventRepositoryService eventRepositoryService,
                          EngineJsonGenerator jsonGenerator,
                          BrokerProperties brokerProperties,
                          ObjectProvider<RabbitAdmin> rabbitAdmin) {
        this.eventRepositoryService = eventRepositoryService;
        this.jsonGenerator = jsonGenerator;
        this.brokerProperties = brokerProperties;
        this.rabbitAdmin = rabbitAdmin;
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
        if (ChannelTypes.EXTERNAL.contains(definition.type())) {
            return deployExternal(definition);
        }
        boolean broker = ChannelTypes.BROKER.contains(definition.type());
        if (broker && !brokerProperties.isEnabled(definition.type())) {
            return new DeployResult(EventDefaults.ENGINE_CONFIG_ONLY, null,
                    "Broker " + definition.type() + " is disabled server-side; set "
                            + brokerProperties.enableProperty(definition.type())
                            + "=true and restart for a live listener/producer. "
                            + "Definition and generated .channel JSON are stored only");
        }
        if (ChannelTypes.RABBITMQ.equals(definition.type())) {
            declareRabbitTopology(definition);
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
            if (broker) {
                LOG.warn("Broker channel {} failed to deploy to engine: {}",
                        definition.key(), e.getMessage());
                return new DeployResult(EventDefaults.ENGINE_FAILED, null, e.getMessage());
            }
            LOG.info("Channel {} not accepted as engine channel definition ({}); "
                    + "runtime will drive the pipeline programmatically",
                    definition.key(), e.getMessage());
            return new DeployResult(EventDefaults.ENGINE_INTERNAL_RUNTIME, null, e.getMessage());
        }
    }

    /**
     * EVT-06/07 external channels (SQS/SNS/Email/Camel) are not OSS engine
     * channel types: they run in our adapter runtime (poller/sender) when
     * enabled server-side, otherwise CONFIG_ONLY. Camel FTP/SFTP/Azure
     * components are config-only in this subset even when Camel is enabled.
     * Generated .channel JSON stays exportable either way.
     */
    private DeployResult deployExternal(ChannelDefinition definition) {
        if (ChannelTypes.CAMEL.equals(definition.type())
                && ChannelTypes.CAMEL_CONFIG_ONLY_COMPONENTS
                        .contains(definition.option("component"))) {
            return new DeployResult(EventDefaults.ENGINE_CONFIG_ONLY, null,
                    "Camel component " + definition.option("component")
                            + " is config-only in this subset (File/SQL run for real); "
                            + "no live listener/producer is claimed");
        }
        if (!brokerProperties.isEnabled(definition.type())) {
            return new DeployResult(EventDefaults.ENGINE_CONFIG_ONLY, null,
                    "Channel type " + definition.type() + " is disabled server-side; set "
                            + brokerProperties.enableProperty(definition.type())
                            + "=true and restart for a live adapter. "
                            + "Definition and generated .channel JSON are stored only");
        }
        return new DeployResult(EventDefaults.ENGINE_EXTERNAL_RUNTIME, null,
                "Served by the external adapter runtime (poller/sender), "
                        + "not deployed into the OSS Event Registry engine");
    }

    /**
     * Declares RabbitMQ queues/exchange/binding for a channel when the
     * broker is reachable. Inbound queues are also auto-declared by the
     * listener container (admin bean in the channel JSON); outbound
     * exchange + optional queue binding are declared here. Failures are
     * logged, not fatal: the listener container keeps retrying.
     */
    private void declareRabbitTopology(ChannelDefinition definition) {
        RabbitAdmin admin = rabbitAdmin.getIfAvailable();
        if (admin == null) {
            return;
        }
        boolean durable = !"false".equalsIgnoreCase(definition.option("durable"));
        try {
            if (definition.isInbound()) {
                for (String queue : definition.destination().split(",")) {
                    if (!queue.isBlank()) {
                        admin.declareQueue(new Queue(queue.trim(), durable));
                    }
                }
                return;
            }
            String exchange = definition.option("exchange");
            String routingKey = definition.option("routingKey") == null
                    ? definition.destination() : definition.option("routingKey");
            String declareQueue = definition.option("declareQueue");
            if (declareQueue != null) {
                admin.declareQueue(new Queue(declareQueue, durable));
            }
            if (exchange != null && !exchange.isBlank()) {
                String type = definition.option("exchangeType") == null
                        ? "direct" : definition.option("exchangeType");
                var declaredExchange = switch (type) {
                    case "topic" -> new TopicExchange(exchange, durable, false);
                    case "fanout" -> new FanoutExchange(exchange, durable, false);
                    default -> new DirectExchange(exchange, durable, false);
                };
                admin.declareExchange(declaredExchange);
                if (declareQueue != null) {
                    admin.declareBinding(BindingBuilder.bind(new Queue(declareQueue, durable))
                            .to(declaredExchange).with(routingKey).noargs());
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("RabbitMQ topology declaration for {} failed (broker may be down): {}",
                    definition.key(), e.getMessage());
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
