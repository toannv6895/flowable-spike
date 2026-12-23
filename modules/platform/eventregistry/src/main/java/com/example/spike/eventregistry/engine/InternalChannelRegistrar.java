package com.example.spike.eventregistry.engine;

import com.example.spike.eventregistry.domain.ChannelTypes;
import tools.jackson.databind.ObjectMapper;
import org.flowable.eventregistry.api.EventRepositoryService;
import org.flowable.eventregistry.impl.EventRegistryEngineConfiguration;
import org.flowable.eventregistry.impl.EventRegistryEngines;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Registers internal/rest channel types with the OSS Event Registry engine
 * (converter model classes + pipeline processors). Runs in the constructor
 * after the engine beans exist; definition services depend on this bean so
 * seed channels deploy only after registration. An
 * EngineConfigurationConfigurer was tried first and is not applied to the
 * event registry engine in this Boot setup (verified by test).
 */
@Component
public class InternalChannelRegistrar {

    private static final Logger LOG = LoggerFactory.getLogger(InternalChannelRegistrar.class);

    private final EventRegistryEngineConfig.InternalInboundProcessor inboundProcessor;

    public InternalChannelRegistrar(
            ObjectProvider<EventRegistryEngineConfiguration> configurationProvider,
            EventRepositoryService eventRepositoryService) {
        EventRegistryEngineConfiguration configuration = configurationProvider.getIfAvailable();
        if (configuration == null && EventRegistryEngines.getDefaultEventRegistryEngine() != null) {
            configuration = EventRegistryEngines.getDefaultEventRegistryEngine()
                    .getEventRegistryEngineConfiguration();
        }
        if (configuration == null) {
            throw new IllegalStateException(
                    "Event Registry engine configuration is not available");
        }
        var converter = configuration.getChannelJsonConverter();
        converter.addInboundChannelModelClass(ChannelTypes.INTERNAL,
                InternalInboundChannelModel.class);
        converter.addOutboundChannelModelClass(ChannelTypes.INTERNAL,
                InternalOutboundChannelModel.class);
        converter.addInboundChannelModelClass(ChannelTypes.REST,
                InternalInboundChannelModel.class);
        converter.addOutboundChannelModelClass(ChannelTypes.REST,
                InternalOutboundChannelModel.class);
        ObjectMapper objectMapper = new ObjectMapper();
        this.inboundProcessor = new EventRegistryEngineConfig.InternalInboundProcessor(
                configuration, objectMapper);
        configuration.addChannelModelProcessor(inboundProcessor);
        configuration.addChannelModelProcessor(
                new EventRegistryEngineConfig.InternalOutboundProcessor(objectMapper));
        LOG.info("Registered internal/rest channel types with the Event Registry engine");
    }

    public EventRegistryEngineConfig.InternalInboundProcessor inboundProcessor() {
        return inboundProcessor;
    }
}
