package com.example.spike.identity.directory.scim;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** SCIM-provisioned group; members are business user ids (userName). */
@Entity
@Table(name = "identity_scim_group",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "display_name"}))
public class ScimGroup {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "external_id")
    private String externalId;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "identity_scim_group_member",
            joinColumns = @JoinColumn(name = "group_id"))
    @Column(name = "user_id", nullable = false)
    private Set<String> memberUserIds = new LinkedHashSet<>();

    @Column(name = "scim_extension_json", length = 20000)
    private String scimExtensionJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; }
    public Set<String> getMemberUserIds() { return memberUserIds; }
    public void setMemberUserIds(Set<String> memberUserIds) {
        this.memberUserIds = memberUserIds == null ? new LinkedHashSet<>() : new LinkedHashSet<>(memberUserIds);
    }
    public String getScimExtensionJson() { return scimExtensionJson; }
    public void setScimExtensionJson(String v) { scimExtensionJson = v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { this.updatedAt = Instant.now(); }
}
