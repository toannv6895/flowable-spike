package com.example.spike.org.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Assignment of a user to a position (a user may hold several). */
@Entity
@Table(name = "org_user_position",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "user_id", "position_code"}),
        indexes = @Index(name = "idx_org_user_position_code", columnList = "tenant_id,position_code"))
public class UserPosition {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "position_code", nullable = false)
    private String positionCode;

    @Column(name = "org_unit_id")
    private Long orgUnitId;

    @Column(name = "primary_position", nullable = false)
    private boolean primaryPosition;

    @Column(nullable = false)
    private boolean active = true;

    /** Validity window (Batch4): null bound = open. */
    @Column(name = "valid_from") private Instant validFrom;
    @Column(name = "valid_to") private Instant validTo;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getPositionCode() { return positionCode; }
    public void setPositionCode(String positionCode) { this.positionCode = positionCode; }
    public Long getOrgUnitId() { return orgUnitId; }
    public void setOrgUnitId(Long orgUnitId) { this.orgUnitId = orgUnitId; }
    public boolean isPrimaryPosition() { return primaryPosition; }
    public void setPrimaryPosition(boolean primaryPosition) { this.primaryPosition = primaryPosition; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Instant getValidFrom() { return validFrom; }
    public void setValidFrom(Instant v) { validFrom = v; }
    public Instant getValidTo() { return validTo; }
    public void setValidTo(Instant v) { validTo = v; }
    /** Active flag and inside validity window at {@code now}. */
    public boolean activeAt(Instant now) {
        return active && (validFrom == null || !now.isBefore(validFrom))
                && (validTo == null || !now.isAfter(validTo));
    }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { this.updatedAt = Instant.now(); }
}
