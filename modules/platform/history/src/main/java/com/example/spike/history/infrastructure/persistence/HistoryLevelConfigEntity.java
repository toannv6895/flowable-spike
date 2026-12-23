package com.example.spike.history.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Per-model history level [docs]. Applied at deploy as the engine
 * {@code historyLevel} extension element on the BPMN process /
 * CMMN plan model stage; the engine honours it when
 * enableProcess/CaseDefinitionHistoryLevel is on (wired in
 * HistoryEngineConfig).
 */
@Entity
@Table(name = "history_level_config",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "model_type", "model_key"}))
public class HistoryLevelConfigEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    /** bpmn | cmmn. */
    @Column(name = "model_type", nullable = false)
    private String modelType;

    @Column(name = "model_key", nullable = false)
    private String modelKey;

    /** none | instance | task | activity | audit | full. */
    @Column(name = "history_level", nullable = false)
    private String historyLevel;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public HistoryLevelConfigEntity() {
    }

    public String getId() { return id; }
    public void setId(String v) { id = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getModelType() { return modelType; }
    public void setModelType(String v) { modelType = v; }
    public String getModelKey() { return modelKey; }
    public void setModelKey(String v) { modelKey = v; }
    public String getHistoryLevel() { return historyLevel; }
    public void setHistoryLevel(String v) { historyLevel = v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { updatedBy = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { updatedAt = v; }
}
