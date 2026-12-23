package com.example.spike.identity.sync;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Canonical group/role read-model row. {@code groupKey} is the stable
 * business key models reference (candidateGroups, allowedGroups);
 * {@code externalId} is the IdP object id mapped to it. Kind GROUP is a
 * work queue, ROLE is a permission bundle — never merged.
 */
@Entity
@Table(name = "identity_group_def",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "kind", "group_key"}),
        indexes = @Index(name = "idx_identity_group_source",
                columnList = "tenant_id,source,active"))
public class CanonicalGroup {
    public static final String KIND_GROUP = "GROUP";
    public static final String KIND_ROLE = "ROLE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(nullable = false)
    private String kind = KIND_GROUP;
    @Column(name = "group_key", nullable = false)
    private String groupKey;
    @Column(name = "external_id")
    private String externalId;
    @Column
    private String source;
    @Column(name = "display_name", nullable = false)
    private String displayName;
    @Column(nullable = false)
    private boolean active = true;
    @Column(name = "last_sync_at")
    private Instant lastSyncAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind = v; }
    public String getGroupKey() { return groupKey; }
    public void setGroupKey(String v) { groupKey = v; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String v) { externalId = v; }
    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String v) { displayName = v; }
    public boolean isActive() { return active; }
    public void setActive(boolean v) { active = v; }
    public Instant getLastSyncAt() { return lastSyncAt; }
    public void setLastSyncAt(Instant v) { lastSyncAt = v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt = Instant.now(); }
}
