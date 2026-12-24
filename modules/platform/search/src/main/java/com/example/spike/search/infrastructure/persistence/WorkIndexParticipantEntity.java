package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Candidate/participant/watcher relation of an indexed item (V9). */
@Entity
// Unique key mirrors Flyway V9: the dev/test profile runs with
// Flyway off and Hibernate owning DDL, so without the constraint
// here concurrent upserts (live refresh vs rebuild) insert
// duplicate rows and the single-result finder then fails the
// rebuild with "Query did not return a unique result".
@Table(name = "work_index_participant", uniqueConstraints =
        @UniqueConstraint(name = "uq_work_index_participant",
                columnNames = {"tenant_id", "item_type", "item_id", "relation", "principal"}))
public class WorkIndexParticipantEntity {
    @Id
    @Column(name = "id", nullable = false)
    private String id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "item_type", nullable = false)
    private String itemType;
    @Column(name = "item_id", nullable = false)
    private String itemId;
    @Column(name = "relation", nullable = false)
    private String relation;
    @Column(name = "principal", nullable = false)
    private String principal;

    public WorkIndexParticipantEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getItemType() { return itemType; }
    public void setItemType(String itemType) { this.itemType = itemType; }
    public String getItemId() { return itemId; }
    public void setItemId(String itemId) { this.itemId = itemId; }
    public String getRelation() { return relation; }
    public void setRelation(String relation) { this.relation = relation; }
    public String getPrincipal() { return principal; }
    public void setPrincipal(String principal) { this.principal = principal; }
}
