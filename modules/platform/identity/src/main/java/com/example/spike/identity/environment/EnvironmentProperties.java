package com.example.spike.identity.environment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Deployment-environment host routing switches (own-decision,
 * 2026-12-24; Hub/Inspect demo 404/403 so no observed parity).
 *
 * <p>{@code host-routing=auto} (default): routing activates as soon
 * as one enabled environment is registered, and from then on an
 * unknown host fails closed. {@code on} fails closed even with an
 * empty registry. {@code off} is the operator emergency bypass and
 * must never be the production setting once environments exist.
 */
@Component
@ConfigurationProperties(prefix = "spike.environment")
public class EnvironmentProperties {

    public static final String ROUTING_AUTO = "auto";
    public static final String ROUTING_ON = "on";
    public static final String ROUTING_OFF = "off";

    private String hostRouting = ROUTING_AUTO;

    public String getHostRouting() {
        return hostRouting;
    }

    public void setHostRouting(String hostRouting) {
        this.hostRouting = hostRouting;
    }

    public boolean routingForcedOn() {
        return ROUTING_ON.equalsIgnoreCase(trim(hostRouting));
    }

    public boolean routingForcedOff() {
        return ROUTING_OFF.equalsIgnoreCase(trim(hostRouting));
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
