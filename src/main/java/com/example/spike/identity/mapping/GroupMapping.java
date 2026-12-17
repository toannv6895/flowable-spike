package com.example.spike.identity.mapping;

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
 * Stable IdP-object-id -> business group-key mapping (Entra group objectId
 * in particular: displayName is neither unique nor immutable, and the
 * groups claim / overage resolution carries objectIds). Rows are
 * auto-created on first sight with a canonical key (displayName when
 * unique in the tenant+source, else displayName#shortObjectId) and then
 * keep that key across renames; an admin may edit the key or disable the
 * mapping (disabled = group contributes no authority) in Design ->
 * Identity. {@code autoCreated=false} marks an admin-edited row.
 */
@Entity
@Table(name = "identity_group_mapping",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "source", "external_id"}),
        indexes = @Index(name = "idx_group_mapping_external",
                columnList = "source,external_id"))
public class GroupMapping {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(nullable = false)
    private String source;
    @Column(name = "external_id", nullable = false)
    private String externalId;
    @Column(name = "group_key", nullable = false)
    private String groupKey;
    @Column(name = "display_name")
    private String displayName;
    @Column(nullable = false)
    private boolean enabled = true;
    @Column(name = "auto_created", nullable = false)
    private boolean autoCreated = true;
    @Column(name = "updated_by")
    private String updatedBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String v) { externalId = v; }
    public String getGroupKey() { return groupKey; }
    public void setGroupKey(String v) { groupKey = v; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String v) { displayName = v; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public boolean isAutoCreated() { return autoCreated; }
    public void setAutoCreated(boolean v) { autoCreated = v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { updatedBy = v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt = Instant.now(); }
}
