package com.example.spike.eventregistry.relay;

import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Relay tuning (design 02 section 3). Disabled by default: the relay
 * only starts draining once the outbox write gate (Dev A slice) and
 * consumer registrations exist, so merging this slice cannot change
 * runtime behaviour on its own. Enable with
 * {@code spike.event-relay.enabled=true}.
 */
@Component
@ConfigurationProperties(prefix = "spike.event-relay")
public class EventRelayProperties {

    private boolean enabled;
    private long pollMs = 1000;
    private int batchSize = 50;
    /** Claim lease; handlers must finish well inside it. */
    private int leaseSeconds = 60;
    /** Claims per delivery before FAILED/DLQ (attempts burn at claim, F2). */
    private int maxAttempts = 8;
    private long backoffBaseSeconds = 5;
    private long backoffCapSeconds = 300;
    /** Stable per-process identity written to claimed_by. */
    private String instanceId = "relay-" + UUID.randomUUID();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getPollMs() {
        return pollMs;
    }

    public void setPollMs(long pollMs) {
        this.pollMs = pollMs;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getLeaseSeconds() {
        return leaseSeconds;
    }

    public void setLeaseSeconds(int leaseSeconds) {
        this.leaseSeconds = leaseSeconds;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public long getBackoffBaseSeconds() {
        return backoffBaseSeconds;
    }

    public void setBackoffBaseSeconds(long backoffBaseSeconds) {
        this.backoffBaseSeconds = backoffBaseSeconds;
    }

    public long getBackoffCapSeconds() {
        return backoffCapSeconds;
    }

    public void setBackoffCapSeconds(long backoffCapSeconds) {
        this.backoffCapSeconds = backoffCapSeconds;
    }

    public String getInstanceId() {
        return instanceId;
    }

    public void setInstanceId(String instanceId) {
        this.instanceId = instanceId;
    }
}
