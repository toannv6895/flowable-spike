package com.example.spike.serviceregistry.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "sr_execution_log")
public class ExecutionLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String tenantId;
    private String serviceKey;
    private String operationKey;
    private int definitionVersion;
    private String status;        // SUCCESS | ERROR
    private String errorCode;
    private long durationMs;

    @Column(length = 2000)
    private String summary;       // never contains secrets

    private Instant createdAt = Instant.now();

    public ExecutionLogEntity() {
    }

    public ExecutionLogEntity(String tenantId, String serviceKey, String operationKey, int definitionVersion,
                              String status, String errorCode, long durationMs, String summary) {
        this.tenantId = tenantId;
        this.serviceKey = serviceKey;
        this.operationKey = operationKey;
        this.definitionVersion = definitionVersion;
        this.status = status;
        this.errorCode = errorCode;
        this.durationMs = durationMs;
        this.summary = summary;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getServiceKey() { return serviceKey; }
    public String getOperationKey() { return operationKey; }
    public int getDefinitionVersion() { return definitionVersion; }
    public String getStatus() { return status; }
    public String getErrorCode() { return errorCode; }
    public long getDurationMs() { return durationMs; }
    public String getSummary() { return summary; }
    public Instant getCreatedAt() { return createdAt; }
}
