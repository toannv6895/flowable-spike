package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Persistent SLA timer; survives restart, claimed before firing. */
@Entity
@Table(name = "sla_timer", indexes = @Index(name = "idx_sla_timer_due", columnList = "status,fire_at"))
public class SlaTimerEntity {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_FIRED = "FIRED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sla_instance_id", nullable = false)
    private Long slaInstanceId;

    @Column(nullable = false)
    private String kind;

    @Column(name = "step_id")
    private String stepId;

    @Column(name = "fire_at", nullable = false)
    private Instant fireAt;

    @Column(nullable = false)
    private String status = STATUS_PENDING;

    public SlaTimerEntity() {
    }

    public SlaTimerEntity(Long slaInstanceId, String kind, String stepId, Instant fireAt) {
        this.slaInstanceId = slaInstanceId;
        this.kind = kind;
        this.stepId = stepId;
        this.fireAt = fireAt;
    }

    public Long getId() { return id; }
    public Long getSlaInstanceId() { return slaInstanceId; }
    public String getKind() { return kind; }
    public String getStepId() { return stepId; }
    public Instant getFireAt() { return fireAt; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
