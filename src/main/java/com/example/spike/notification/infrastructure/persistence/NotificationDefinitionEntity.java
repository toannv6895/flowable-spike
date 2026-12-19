package com.example.spike.notification.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One deployed notification model version. {@code contentJson} keeps
 * the observed shape verbatim; unknown fields round-trip. Delete is
 * soft so a removed seed is not re-seeded.
 */
@Entity
@Table(name = "notification_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "notification_key", "version"}))
public class NotificationDefinitionEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "notification_key", nullable = false)
    private String notificationKey;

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

    public NotificationDefinitionEntity() {
    }

    public NotificationDefinitionEntity(String id, String tenantId,
            String notificationKey, String name, int version,
            String contentJson, Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.notificationKey = notificationKey;
        this.name = name;
        this.version = version;
        this.contentJson = contentJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getNotificationKey() { return notificationKey; }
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
