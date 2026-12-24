package com.example.spike.inspect.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One Inspect recording (Current Test) [docs record-test concept;
 * own-decision storage]: a test-run instance plus the ordered steps
 * captured from Inspect write verbs, materialised into a test model
 * on finish. Steps are a JSON array of
 * {seq,action,payload,at,actor}; sensitive values entered by the
 * actor are stored for replay but masked on every read surface and
 * in audit (see InspectRecordingService).
 */
@Entity
@Table(name = "inspect_recording")
public class InspectRecordingEntity {

    @Id
    @Column(name = "id", length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 255)
    private String tenantId;

    @Column(name = "type", nullable = false, length = 32)
    private String type;

    @Column(name = "instance_id", nullable = false, length = 255)
    private String instanceId;

    @Column(name = "definition_key", nullable = false, length = 255)
    private String definitionKey;

    @Column(name = "name", length = 255)
    private String name;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "steps", nullable = false)
    private String steps;

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "test_model_key", length = 255)
    private String testModelKey;

    public InspectRecordingEntity() {
    }

    public InspectRecordingEntity(String id, String tenantId,
            String type, String instanceId, String definitionKey,
            String name, String status, String steps,
            String createdBy, Instant createdAt) {
        this.id = id;
        this.tenantId = tenantId;
        this.type = type;
        this.instanceId = instanceId;
        this.definitionKey = definitionKey;
        this.name = name;
        this.status = status;
        this.steps = steps;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getType() { return type; }
    public String getInstanceId() { return instanceId; }
    public String getDefinitionKey() { return definitionKey; }
    public String getName() { return name; }
    public String getStatus() { return status; }
    public String getSteps() { return steps; }
    public void setSteps(String steps) { this.steps = steps; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
    public void setStatus(String status) { this.status = status; }
    public String getTestModelKey() { return testModelKey; }
    public void setTestModelKey(String testModelKey) {
        this.testModelKey = testModelKey;
    }
}
