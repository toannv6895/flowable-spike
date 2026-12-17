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
 * One membership edge in the canonical read-model. Source-scoped so two
 * IdPs (or SCIM push + pull sync) can coexist; effective membership is
 * the union over active rows. Nested IdP groups are flattened at sync.
 */
@Entity
@Table(name = "identity_group_member",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "kind", "group_key", "user_id", "source"}),
        indexes = {
                @Index(name = "idx_identity_member_user",
                        columnList = "tenant_id,user_id"),
                @Index(name = "idx_identity_member_group",
                        columnList = "tenant_id,kind,group_key")})
public class GroupMember {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(nullable = false)
    private String kind = CanonicalGroup.KIND_GROUP;
    @Column(name = "group_key", nullable = false)
    private String groupKey;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(nullable = false)
    private String source;
    @Column(name = "last_sync_at")
    private Instant lastSyncAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind = v; }
    public String getGroupKey() { return groupKey; }
    public void setGroupKey(String v) { groupKey = v; }
    public String getUserId() { return userId; }
    public void setUserId(String v) { userId = v; }
    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public Instant getLastSyncAt() { return lastSyncAt; }
    public void setLastSyncAt(Instant v) { lastSyncAt = v; }
    public Instant getCreatedAt() { return createdAt; }
}
