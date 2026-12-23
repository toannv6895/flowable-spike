package com.example.spike.org.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A job position with an approval authority limit. {@code level} orders
 * positions for authority routing (higher level, higher limit); when levels
 * tie the limit decides.
 */
@Entity
@Table(name = "org_position",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "code"}))
public class Position {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Column(name = "org_unit_id")
    private Long orgUnitId;

    @Column(name = "position_level", nullable = false)
    private int level;

    @Column(name = "authority_limit", precision = 19, scale = 2)
    private BigDecimal authorityLimit;

    @Column
    private String currency;

    @Column(nullable = false)
    private boolean active = true;

    @Column(length = 2000)
    private String description;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Long getOrgUnitId() { return orgUnitId; }
    public void setOrgUnitId(Long orgUnitId) { this.orgUnitId = orgUnitId; }
    public int getLevel() { return level; }
    public void setLevel(int level) { this.level = level; }
    public BigDecimal getAuthorityLimit() { return authorityLimit; }
    public void setAuthorityLimit(BigDecimal authorityLimit) { this.authorityLimit = authorityLimit; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { this.updatedAt = Instant.now(); }
}
