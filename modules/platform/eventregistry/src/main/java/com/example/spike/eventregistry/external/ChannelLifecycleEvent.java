package com.example.spike.eventregistry.external;

import com.example.spike.eventregistry.domain.ChannelDefinition;

/**
 * Published by ChannelDefinitionService after a channel version is deployed
 * or a channel is deleted, so inbound pollers/routes (SQS/Email/Camel) can
 * follow the latest-version lifecycle without a circular dependency.
 */
public record ChannelLifecycleEvent(String tenantId, String channelKey,
                                    ChannelDefinition definition, boolean deleted) {

    public static ChannelLifecycleEvent deployed(ChannelDefinition definition) {
        return new ChannelLifecycleEvent(definition.effectiveTenant(), definition.key(),
                definition, false);
    }

    public static ChannelLifecycleEvent deleted(String tenantId, String channelKey) {
        return new ChannelLifecycleEvent(tenantId, channelKey, null, true);
    }
}
