package com.example.spike.dataobject.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Link from a data object instance to a process/case instance or identity (DO-08). */
@Entity
@Table(name = "do_reference_link")
public class ReferenceLinkEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "instance_id", nullable = false)
    private Long instanceId;

    @Column(name = "link_type", nullable = false)
    private String linkType;

    @Column(name = "target_type", nullable = false)
    private String targetType;

    @Column(name = "target_id", nullable = false)
    private String targetId;

    private String createdBy;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public ReferenceLinkEntity() {
    }

    public ReferenceLinkEntity(String tenantId, Long instanceId, String linkType,
                               String targetType, String targetId, String createdBy) {
        this.tenantId = tenantId;
        this.instanceId = instanceId;
        this.linkType = linkType;
        this.targetType = targetType;
        this.targetId = targetId;
        this.createdBy = createdBy;
    }

    public Long getInstanceId() { return instanceId; }
    public String getLinkType() { return linkType; }
    public String getTargetType() { return targetType; }
    public String getTargetId() { return targetId; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
