package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: UserAvailability. */
@Entity @Table(name="org_user_availability")
public class UserAvailability {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="user_id", nullable=false)
    private String userId;
    @Column(name="delegate_user_id")
    private String delegateUserId;
    @Column(name="starts_at", nullable=false)
    private Instant startsAt;
    @Column(name="ends_at", nullable=false)
    private Instant endsAt;
    @Column(name="reason")
    private String reason;
    @Column(name="auto_delegate", nullable=false)
    private Boolean autoDelegate;
    @Column(name="active", nullable=false)
    private Boolean active;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public String getUserId() { return userId; }
    public void setUserId(String v) { userId=v; }
    public String getDelegateUserId() { return delegateUserId; }
    public void setDelegateUserId(String v) { delegateUserId=v; }
    public Instant getStartsAt() { return startsAt; }
    public void setStartsAt(Instant v) { startsAt=v; }
    public Instant getEndsAt() { return endsAt; }
    public void setEndsAt(Instant v) { endsAt=v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason=v; }
    public Boolean getAutoDelegate() { return autoDelegate; }
    public void setAutoDelegate(Boolean v) { autoDelegate=v; }
    public Boolean getActive() { return active; }
    public void setActive(Boolean v) { active=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
