package com.example.spike.eventregistry.engine;

import org.flowable.eventregistry.model.InboundChannelModel;

/**
 * Engine channel model for our internal/REST inbound channels. Registered
 * with the OSS ChannelJsonConverter so .channel JSON with type
 * internal/rest deploys into the Event Registry engine like JMS/Kafka do.
 */
public class InternalInboundChannelModel extends InboundChannelModel {

    protected String destination;

    public String getDestination() {
        return destination;
    }

    public void setDestination(String destination) {
        this.destination = destination;
    }
}
