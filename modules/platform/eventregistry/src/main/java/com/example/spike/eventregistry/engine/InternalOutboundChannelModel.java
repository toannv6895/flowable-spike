package com.example.spike.eventregistry.engine;

import org.flowable.eventregistry.model.OutboundChannelModel;

/** Engine channel model for our internal/REST outbound channels. */
public class InternalOutboundChannelModel extends OutboundChannelModel {

    protected String destination;

    public String getDestination() {
        return destination;
    }

    public void setDestination(String destination) {
        this.destination = destination;
    }
}
