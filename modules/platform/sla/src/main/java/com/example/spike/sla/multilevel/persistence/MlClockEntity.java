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
import jakarta.persistence.Version;

/**
 * One run of one multilevel SLA clock. Re-entry into the same
 * subject/level/scope opens a new row with run_number+1; rows are never
 * deleted and history lives in {@link MlEventEntity} (append-only).
 * Milestones (goal_at/deadline_at) are committed instants computed with
 * the existing BusinessCalendarEngine; pause/resume and approved
 * overrides shift deadline_at explicitly with audit, never silently.
 * regulator_deadline_at is never shifted by pause.
 */
@Entity
@Table(name = "sla_ml_clock", uniqueConstraints = {
        @UniqueConstraint(name = "uq_sla_ml_clock_active",
                columnNames = {"active_key"})}, indexes = {
        @Index(name = "idx_sla_ml_clock_subject",
                columnList = "tenant_id,subject_id,clock_level,scope_key,run_number"),
        @Index(name = "idx_sla_ml_clock_tenant_state",
                columnList = "tenant_id,state"),
        @Index(name = "idx_sla_ml_clock_escalation_scan",
                columnList = "state,last_escalation_scan_at,id")})
public class MlClockEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "subject_id", nullable = false, length = 256)
    private String subjectId;

    @Column(name = "parent_subject_id", length = 256)
    private String parentSubjectId;

    @Column(name = "root_subject_id", length = 256)
    private String rootSubjectId;

    @Column(name = "clock_level", nullable = false, length = 32)
    private String level;

    @Column(name = "scope_key", nullable = false, length = 256)
    private String scopeKey;

    @Column(name = "task_id", length = 256)
    private String taskId;

    @Column(name = "run_number", nullable = false)
    private int runNumber;

    @Column(name = "state", nullable = false, length = 32)
    private String state;

    @Column(name = "anchor_type", nullable = false, length = 16)
    private String anchorType;

    @Column(name = "anchor_subject_id", length = 256)
    private String anchorSubjectId;

    /** Instant the milestones are measured from (anchor start). */
    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    /** When this run actually entered (differs under PARENT/ROOT anchor). */
    @Column(name = "entered_at", nullable = false)
    private Instant enteredAt;

    @Column(name = "first_start_at", nullable = false)
    private Instant firstStartAt;

    @Column(name = "goal_minutes")
    private Long goalMinutes;

    @Column(name = "deadline_minutes", nullable = false)
    private long deadlineMinutes;

    @Column(name = "passed_interval_minutes")
    private Long passedIntervalMinutes;

    @Column(name = "passed_max_repeats")
    private Integer passedMaxRepeats;

    @Column(name = "goal_at")
    private Instant goalAt;

    @Column(name = "deadline_at", nullable = false)
    private Instant deadlineAt;

    @Column(name = "regulator_deadline_at")
    private Instant regulatorDeadlineAt;

    @Column(name = "calendar_preset", nullable = false, length = 64)
    private String calendarPreset;

    @Column(name = "timezone", nullable = false, length = 64)
    private String timezone;

    @Column(name = "holiday_calendar_key", length = 128)
    private String holidayCalendarKey;

    @Column(name = "initial_urgency", nullable = false)
    private int initialUrgency;

    @Column(name = "urgency", nullable = false)
    private int urgency;

    @Column(name = "recipient", length = 256)
    private String recipient;

    /** True while a STEP clock overrides this PROCESS clock (same task). */
    @Column(name = "overridden", nullable = false)
    private boolean overridden;

    @Column(name = "reopen_count", nullable = false)
    private int reopenCount;

    /** Business seconds carried over from before a close/reopen cycle. */
    @Column(name = "carried_business_seconds", nullable = false)
    private long carriedBusinessSeconds;

    /** Approved deadline extensions, accumulated (survives reopen). */
    @Column(name = "override_extension_business_minutes", nullable = false)
    private long overrideExtensionBusinessMinutes;

    @Column(name = "nudge_count", nullable = false)
    private int nudgeCount;

    @Column(name = "supplement_count", nullable = false)
    private int supplementCount;

    @Column(name = "csat_score")
    private Integer csatScore;

    @Column(name = "csat_comment", length = 2000)
    private String csatComment;

    @Column(name = "closed_at")
    private Instant closedAt;

    /** JPA optimistic lock; mutations may also pass expectedVersion. */
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    /**
     * Non-null exactly while the run is active (RUNNING/PAUSED):
     * tenant|subject|level|scope. The unique constraint makes
     * "one active run per scope" hold under concurrent creates;
     * nulls (closed runs) never collide.
     */
    @Column(name = "active_key", length = 1024)
    private String activeKey;

    /** Milestones whose urgency boost was already applied (comma list);
     *  a reminder window must never re-boost the same milestone. */
    @Column(name = "boosted_milestones", length = 512)
    private String boostedMilestones;

    /**
     * Escalation scheduler claim lease (S4): non-null while one node
     * holds this clock for evaluation; an expired lease may be taken
     * over, so a node dying mid-scan never wedges the clock.
     */
    @Column(name = "escalation_claimed_until")
    private Instant escalationClaimedUntil;

    /**
     * Last scheduler evaluation attempt (S4). The due query orders by
     * this ascending, nulls first, so clocks rotate round-robin
     * instead of the lowest ids monopolising every scan (a due clock
     * stays due until it closes).
     */
    @Column(name = "last_escalation_scan_at")
    private Instant lastEscalationScanAt;

    @Column(name = "created_by", length = 256)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public MlClockEntity() {
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId = v; }
    public String getSubjectId() { return subjectId; }
    public void setSubjectId(String v) { this.subjectId = v; }
    public String getParentSubjectId() { return parentSubjectId; }
    public void setParentSubjectId(String v) { this.parentSubjectId = v; }
    public String getRootSubjectId() { return rootSubjectId; }
    public void setRootSubjectId(String v) { this.rootSubjectId = v; }
    public String getLevel() { return level; }
    public void setLevel(String v) { this.level = v; }
    public String getScopeKey() { return scopeKey; }
    public void setScopeKey(String v) { this.scopeKey = v; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String v) { this.taskId = v; }
    public int getRunNumber() { return runNumber; }
    public void setRunNumber(int v) { this.runNumber = v; }
    public String getState() { return state; }
    public void setState(String v) { this.state = v; }
    public String getAnchorType() { return anchorType; }
    public void setAnchorType(String v) { this.anchorType = v; }
    public String getAnchorSubjectId() { return anchorSubjectId; }
    public void setAnchorSubjectId(String v) { this.anchorSubjectId = v; }
    public Instant getStartAt() { return startAt; }
    public void setStartAt(Instant v) { this.startAt = v; }
    public Instant getEnteredAt() { return enteredAt; }
    public void setEnteredAt(Instant v) { this.enteredAt = v; }
    public Instant getFirstStartAt() { return firstStartAt; }
    public void setFirstStartAt(Instant v) { this.firstStartAt = v; }
    public Long getGoalMinutes() { return goalMinutes; }
    public void setGoalMinutes(Long v) { this.goalMinutes = v; }
    public long getDeadlineMinutes() { return deadlineMinutes; }
    public void setDeadlineMinutes(long v) { this.deadlineMinutes = v; }
    public Long getPassedIntervalMinutes() { return passedIntervalMinutes; }
    public void setPassedIntervalMinutes(Long v) { this.passedIntervalMinutes = v; }
    public Integer getPassedMaxRepeats() { return passedMaxRepeats; }
    public void setPassedMaxRepeats(Integer v) { this.passedMaxRepeats = v; }
    public Instant getGoalAt() { return goalAt; }
    public void setGoalAt(Instant v) { this.goalAt = v; }
    public Instant getDeadlineAt() { return deadlineAt; }
    public void setDeadlineAt(Instant v) { this.deadlineAt = v; }
    public Instant getRegulatorDeadlineAt() { return regulatorDeadlineAt; }
    public void setRegulatorDeadlineAt(Instant v) { this.regulatorDeadlineAt = v; }
    public String getCalendarPreset() { return calendarPreset; }
    public void setCalendarPreset(String v) { this.calendarPreset = v; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String v) { this.timezone = v; }
    public String getHolidayCalendarKey() { return holidayCalendarKey; }
    public void setHolidayCalendarKey(String v) { this.holidayCalendarKey = v; }
    public int getInitialUrgency() { return initialUrgency; }
    public void setInitialUrgency(int v) { this.initialUrgency = v; }
    public int getUrgency() { return urgency; }
    public void setUrgency(int v) { this.urgency = v; }
    public String getRecipient() { return recipient; }
    public void setRecipient(String v) { this.recipient = v; }
    public boolean isOverridden() { return overridden; }
    public void setOverridden(boolean v) { this.overridden = v; }
    public int getReopenCount() { return reopenCount; }
    public void setReopenCount(int v) { this.reopenCount = v; }
    public long getCarriedBusinessSeconds() { return carriedBusinessSeconds; }
    public void setCarriedBusinessSeconds(long v) { this.carriedBusinessSeconds = v; }
    public long getOverrideExtensionBusinessMinutes() { return overrideExtensionBusinessMinutes; }
    public void setOverrideExtensionBusinessMinutes(long v) { this.overrideExtensionBusinessMinutes = v; }
    public int getNudgeCount() { return nudgeCount; }
    public void setNudgeCount(int v) { this.nudgeCount = v; }
    public int getSupplementCount() { return supplementCount; }
    public void setSupplementCount(int v) { this.supplementCount = v; }
    public Integer getCsatScore() { return csatScore; }
    public void setCsatScore(Integer v) { this.csatScore = v; }
    public String getCsatComment() { return csatComment; }
    public void setCsatComment(String v) { this.csatComment = v; }
    public Instant getClosedAt() { return closedAt; }
    public void setClosedAt(Instant v) { this.closedAt = v; }
    public long getVersion() { return version; }
    public String getActiveKey() { return activeKey; }
    public void setActiveKey(String v) { this.activeKey = v; }
    public String getBoostedMilestones() { return boostedMilestones; }
    public void setBoostedMilestones(String v) { this.boostedMilestones = v; }
    public Instant getEscalationClaimedUntil() { return escalationClaimedUntil; }
    public void setEscalationClaimedUntil(Instant v) { this.escalationClaimedUntil = v; }
    public Instant getLastEscalationScanAt() { return lastEscalationScanAt; }
    public void setLastEscalationScanAt(Instant v) { this.lastEscalationScanAt = v; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String v) { this.createdBy = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt = v; }
}
