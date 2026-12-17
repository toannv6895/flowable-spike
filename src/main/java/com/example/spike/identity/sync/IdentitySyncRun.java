package com.example.spike.identity.sync;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Audit row for one sync run (scheduled/manual/event/scim/reconcile). */
@Entity
@Table(name = "identity_sync_run",
        indexes = @Index(name = "idx_identity_sync_run_tenant",
                columnList = "tenant_id,started_at"))
public class IdentitySyncRun {
    public static final String RUNNING = "RUNNING";
    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";
    public static final String ANOMALY_ABORTED = "ANOMALY_ABORTED";
    public static final String SKIPPED_LOCKED = "SKIPPED_LOCKED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(nullable = false)
    private String source;
    @Column(name = "trigger_type", nullable = false)
    private String triggerType;
    @Column(nullable = false)
    private String mode;
    @Column(nullable = false)
    private String status = RUNNING;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt = Instant.now();
    @Column(name = "finished_at")
    private Instant finishedAt;
    @Column(name = "users_seen", nullable = false)
    private int usersSeen;
    @Column(name = "groups_seen", nullable = false)
    private int groupsSeen;
    @Column(name = "members_seen", nullable = false)
    private int membersSeen;
    @Column(nullable = false)
    private int upserted;
    @Column(nullable = false)
    private int tombstoned;
    @Column(nullable = false)
    private int deprovisioned;
    @Column(length = 4000)
    private String warnings;
    @Column(length = 2000)
    private String error;

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String v) { triggerType = v; }
    public String getMode() { return mode; }
    public void setMode(String v) { mode = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant v) { startedAt = v; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant v) { finishedAt = v; }
    public int getUsersSeen() { return usersSeen; }
    public void setUsersSeen(int v) { usersSeen = v; }
    public int getGroupsSeen() { return groupsSeen; }
    public void setGroupsSeen(int v) { groupsSeen = v; }
    public int getMembersSeen() { return membersSeen; }
    public void setMembersSeen(int v) { membersSeen = v; }
    public int getUpserted() { return upserted; }
    public void setUpserted(int v) { upserted = v; }
    public int getTombstoned() { return tombstoned; }
    public void setTombstoned(int v) { tombstoned = v; }
    public int getDeprovisioned() { return deprovisioned; }
    public void setDeprovisioned(int v) { deprovisioned = v; }
    public String getWarnings() { return warnings; }
    public void setWarnings(String v) { warnings = v; }
    public String getError() { return error; }
    public void setError(String v) { error = v; }
}
