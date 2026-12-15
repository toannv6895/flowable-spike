package com.example.spike.eventregistry.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Audit row for one event instance flowing through a channel:
 * received (inbound), sent (outbound), duplicate, or failed in the pipeline.
 */
@Entity
@Table(name = "event_instance_audit")
public class EventAuditEntity {

    public static final String STATUS_RECEIVED = "RECEIVED";
    public static final String STATUS_SENT = "SENT";
    public static final String STATUS_DUPLICATE = "DUPLICATE";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_REJECTED = "REJECTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "event_key")
    private String eventKey;

    @Column(name = "channel_key")
    private String channelKey;

    @Column(nullable = false)
    private String direction;

    @Column(nullable = false)
    private String status;

    @Column(name = "correlation_values_json", length = 10000)
    private String correlationValuesJson;

    @Column(name = "payload_json", length = 100000)
    private String payloadJson;

    @Column(name = "dedup_key")
    private String dedupKey;

    @Column(nullable = false)
    private String source;

    @Column(name = "error_message", length = 4000)
    private String errorMessage;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public EventAuditEntity() {
    }

    public EventAuditEntity(String tenantId, String eventKey, String channelKey, String direction,
                            String status, String correlationValuesJson, String payloadJson,
                            String dedupKey, String source, String errorMessage) {
        this.tenantId = tenantId;
        this.eventKey = eventKey;
        this.channelKey = channelKey;
        this.direction = direction;
        this.status = status;
        this.correlationValuesJson = correlationValuesJson;
        this.payloadJson = payloadJson;
        this.dedupKey = dedupKey;
        this.source = source;
        this.errorMessage = errorMessage;
    }

    public Long getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getEventKey() {
        return eventKey;
    }

    public String getChannelKey() {
        return channelKey;
    }

    public String getDirection() {
        return direction;
    }

    public String getStatus() {
        return status;
    }

    public String getCorrelationValuesJson() {
        return correlationValuesJson;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public String getDedupKey() {
        return dedupKey;
    }

    public String getSource() {
        return source;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
