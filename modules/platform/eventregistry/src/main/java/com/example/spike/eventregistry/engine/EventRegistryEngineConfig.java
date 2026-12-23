package com.example.spike.eventregistry.engine;

import tools.jackson.databind.ObjectMapper;
import org.flowable.eventregistry.api.EventRegistry;
import org.flowable.eventregistry.api.EventRepositoryService;
import org.flowable.eventregistry.impl.EventRegistryEngineConfiguration;
import org.flowable.eventregistry.impl.pipeline.InboundChannelModelProcessor;
import org.flowable.eventregistry.impl.pipeline.OutboundChannelModelProcessor;
import org.flowable.eventregistry.model.ChannelModel;
import org.flowable.eventregistry.model.InboundChannelModel;
import org.flowable.eventregistry.model.OutboundChannelModel;

/**
 * Channel model processors for internal/rest types: they build the standard
 * deserializer -> key/tenant detection -> payload extraction pipeline.
 * Registration with the engine happens in InternalChannelRegistrar.
 */
public final class EventRegistryEngineConfig {

    private EventRegistryEngineConfig() {
    }

    /** Inbound processor for internal/rest channels: standard JSON/XML pipeline. */
    public static class InternalInboundProcessor extends InboundChannelModelProcessor {

        InternalInboundProcessor(EventRegistryEngineConfiguration configuration,
                                 ObjectMapper objectMapper) {
            super(configuration, objectMapper);
        }

        @Override
        public boolean canProcess(ChannelModel channelModel) {
            return channelModel instanceof InternalInboundChannelModel;
        }

        @Override
        public boolean canProcessIfChannelModelAlreadyRegistered(ChannelModel channelModel) {
            return canProcess(channelModel);
        }

        @Override
        public void registerChannelModel(ChannelModel channelModel, String tenantId,
                                         EventRegistry eventRegistry,
                                         EventRepositoryService eventRepositoryService,
                                         boolean isNewDeployment) {
            registerChannelModel((InboundChannelModel) channelModel,
                    eventRepositoryService, isNewDeployment);
        }

        /** Fresh pipeline for a copied model whose detection differs from the deployed one. */
        public org.flowable.eventregistry.api.InboundEventProcessingPipeline pipelineFor(
                InboundChannelModel channelModel,
                EventRepositoryService eventRepositoryService) {
            return createJsonEventProcessingPipeline(channelModel, eventRepositoryService);
        }
    }

    /** Outbound processor for internal/rest channels: standard serializer pipeline. */
    public static class InternalOutboundProcessor extends OutboundChannelModelProcessor {

        InternalOutboundProcessor(ObjectMapper objectMapper) {
            super(objectMapper);
        }

        @Override
        public boolean canProcess(ChannelModel channelModel) {
            return channelModel instanceof InternalOutboundChannelModel;
        }

        @Override
        public boolean canProcessIfChannelModelAlreadyRegistered(ChannelModel channelModel) {
            return canProcess(channelModel);
        }

        @Override
        public void registerChannelModel(ChannelModel channelModel, String tenantId,
                                         EventRegistry eventRegistry,
                                         EventRepositoryService eventRepositoryService,
                                         boolean isNewDeployment) {
            registerChannelModel((OutboundChannelModel) channelModel);
        }
    }
}
