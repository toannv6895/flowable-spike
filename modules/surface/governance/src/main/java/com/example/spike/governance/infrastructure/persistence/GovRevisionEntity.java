package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "gov_revision")
public class GovRevisionEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="workspace_key")
    private String workspaceKey;
    @Column(name="app_key")
    private String appKey;
    @Column(name="model_type")
    private String modelType;
    @Column(name="model_key")
    private String modelKey;
    @Column(name="ref_key")
    private String refKey;
    @Column(name="seq")
    private int seq;
    @Column(name="registry_version")
    private Integer registryVersion;
    @Column(name="definition_version")
    private Integer definitionVersion;
    @Column(name="content_json", length=2000000)
    private String contentJson;
    @Column(name="content_hash")
    private String contentHash;
    @Column(name="actor")
    private String actor;
    @Column(name="source")
    private String source;
    @Column(name="created_at")
    private Instant createdAt;
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public String getModelType() { return modelType; }
    public void setModelType(String v) { this.modelType=v; }
    public String getModelKey() { return modelKey; }
    public void setModelKey(String v) { this.modelKey=v; }
    public String getRefKey() { return refKey; }
    public void setRefKey(String v) { this.refKey=v; }
    public int getSeq() { return seq; }
    public void setSeq(int v) { this.seq=v; }
    public Integer getRegistryVersion() { return registryVersion; }
    public void setRegistryVersion(Integer v) { this.registryVersion=v; }
    public Integer getDefinitionVersion() { return definitionVersion; }
    public void setDefinitionVersion(Integer v) { this.definitionVersion=v; }
    public String getContentJson() { return contentJson; }
    public void setContentJson(String v) { this.contentJson=v; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String v) { this.contentHash=v; }
    public String getActor() { return actor; }
    public void setActor(String v) { this.actor=v; }
    public String getSource() { return source; }
    public void setSource(String v) { this.source=v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
}
