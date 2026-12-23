package com.example.spike.org.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * Time-boxed delegation: work routed to {@code delegatorUserId} goes to
 * {@code delegateUserId} while the rule is enabled and {@code now} is inside
 * [startsAt, endsAt] (a null bound is open). Scope ALL covers approval and
 * assignment routing alike.
 */
@Entity
@Table(name = "org_delegate_rule",
        indexes = @Index(name = "idx_org_delegate_from", columnList = "tenant_id,delegator_user_id"))
public class DelegateRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "delegator_user_id", nullable = false)
    private String delegatorUserId;

    @Column(name = "delegate_user_id", nullable = false)
    private String delegateUserId;

    @Column(nullable = false)
    private String scope;

    @Column(length = 2000)
    private String reason;

    @Column(name = "starts_at")
    private Instant startsAt;

    @Column(name = "ends_at")
    private Instant endsAt;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    /** Enabled and inside the time window at {@code now}. */
    public boolean activeAt(Instant now) {
        return active
                && (startsAt == null || !now.isBefore(startsAt))
                && (endsAt == null || !now.isAfter(endsAt));
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getDelegatorUserId() { return delegatorUserId; }
    public void setDelegatorUserId(String delegatorUserId) { this.delegatorUserId = delegatorUserId; }
    public String getDelegateUserId() { return delegateUserId; }
    public void setDelegateUserId(String delegateUserId) { this.delegateUserId = delegateUserId; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public Instant getStartsAt() { return startsAt; }
    public void setStartsAt(Instant startsAt) { this.startsAt = startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public void setEndsAt(Instant endsAt) { this.endsAt = endsAt; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { this.updatedAt = Instant.now(); }
}
