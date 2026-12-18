package com.example.spike.action.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One deployed action model version. {@code contentJson} keeps the
 * observed Enterprise shape verbatim (key/name/botKey/signalName/
 * form/icon/global/scopeType/channels/mapped/permission fields/config/
 * i18n); unknown fields round-trip. Delete is soft so a removed seed
 * is not re-seeded.
 */
@Entity
@Table(name = "action_definition", uniqueConstraints = @UniqueConstraint(
        columnNames = {"tenant_id", "action_key", "version"}))
public class ActionDefinitionEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "action_key", nullable = false)
    private String actionKey;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "version", nullable = false)
    private int version;

    @Lob
    @Column(name = "content_json", nullable = false)
    private String contentJson;

    @Column(name = "deleted", nullable = false)
    private boolean deleted;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public ActionDefinitionEntity() {
    }

    public ActionDefinitionEntity(String id, String tenantId,
                                  String actionKey, String name,
                                  int version, String contentJson,
                                  Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.actionKey = actionKey;
        this.name = name;
        this.version = version;
        this.contentJson = contentJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getActionKey() { return actionKey; }
    public String getName() { return name; }
    public int getVersion() { return version; }
    public String getContentJson() { return contentJson; }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
