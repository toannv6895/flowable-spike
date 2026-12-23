package com.example.spike.sla.multilevel.persistence;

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
 * One pause interval. Reason code is a closed set; actor/note/approver
 * are audit fields. propagated_from_clock_id marks CASE -> current
 * STAGE propagation (one direction only, never reverse).
 */
@Entity
@Table(name = "sla_ml_pause", uniqueConstraints = {
        @UniqueConstraint(name = "uq_sla_ml_pause_open",
                columnNames = {"open_clock_key"})}, indexes = {
        @Index(name = "idx_sla_ml_pause_clock", columnList = "tenant_id,clock_id,id")})
public class MlPauseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "clock_id", nullable = false)
    private Long clockId;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(name = "note", length = 2000)
    private String note;

    @Column(name = "actor", length = 256)
    private String actor;

    @Column(name = "approver_id", length = 256)
    private String approverId;

    @Column(name = "propagated_from_clock_id")
    private Long propagatedFromClockId;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    /** clock_id while the pause is open, null once ended; the unique
     *  constraint makes "one open pause per clock" race-proof. */
    @Column(name = "open_clock_key")
    private Long openClockKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public MlPauseEntity() {
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId = v; }
    public Long getClockId() { return clockId; }
    public void setClockId(Long v) { this.clockId = v; }
    public String getReasonCode() { return reasonCode; }
    public void setReasonCode(String v) { this.reasonCode = v; }
    public String getNote() { return note; }
    public void setNote(String v) { this.note = v; }
    public String getActor() { return actor; }
    public void setActor(String v) { this.actor = v; }
    public String getApproverId() { return approverId; }
    public void setApproverId(String v) { this.approverId = v; }
    public Long getPropagatedFromClockId() { return propagatedFromClockId; }
    public void setPropagatedFromClockId(Long v) { this.propagatedFromClockId = v; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant v) { this.startedAt = v; }
    public Instant getEndedAt() { return endedAt; }
    public void setEndedAt(Instant v) { this.endedAt = v; }
    public Long getOpenClockKey() { return openClockKey; }
    public void setOpenClockKey(Long v) { this.openClockKey = v; }
    public Instant getCreatedAt() { return createdAt; }
}
