package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Indexed case/process/task read-model row (Flyway V9). */
@Entity
// Unique key mirrors Flyway V9: the dev/test profile runs with
// Flyway off and Hibernate owning DDL, so without the constraint
// here concurrent upserts (live refresh vs rebuild) insert
// duplicate rows and the single-result finder then fails the
// rebuild with "Query did not return a unique result".
@Table(name = "work_index_item", uniqueConstraints =
        @UniqueConstraint(name = "uq_work_index_item",
                columnNames = {"tenant_id", "item_type", "item_id"}))
public class WorkIndexItemEntity {
    @Id
    @Column(name = "id", nullable = false)
    private String id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "item_type", nullable = false)
    private String itemType;
    @Column(name = "item_id", nullable = false)
    private String itemId;
    @Column(name = "definition_key")
    private String definitionKey;
    @Column(name = "definition_name")
    private String definitionName;
    @Column(name = "name", length = 2000)
    private String name;
    @Column(name = "business_key")
    private String businessKey;
    @Column(name = "business_status")
    private String businessStatus;
    @Column(name = "state")
    private String state;
    @Column(name = "status", nullable = false)
    private String status;
    @Column(name = "assignee")
    private String assignee;
    @Column(name = "owner")
    private String owner;
    @Column(name = "started_by")
    private String startedBy;
    @Column(name = "parent_id")
    private String parentId;
    @Column(name = "scope_type")
    private String scopeType;
    @Column(name = "candidate_users_json", columnDefinition = "text")
    private String candidateUsersJson;
    @Column(name = "candidate_groups_json", columnDefinition = "text")
    private String candidateGroupsJson;
    @Column(name = "participants_json", columnDefinition = "text")
    private String participantsJson;
    @Column(name = "watchers_json", columnDefinition = "text")
    private String watchersJson;
    @Column(name = "policy_keys_json", columnDefinition = "text")
    private String policyKeysJson;
    @Column(name = "variables_json", columnDefinition = "text")
    private String variablesJson;
    @Column(name = "search_text", columnDefinition = "text")
    private String searchText;
    @Column(name = "start_time")
    private Instant startTime;
    @Column(name = "end_time")
    private Instant endTime;
    @Column(name = "due_date")
    private Instant dueDate;
    @Column(name = "completed", nullable = false)
    private boolean completed;
    @Column(name = "deleted", nullable = false)
    private boolean deleted;
    @Column(name = "indexed_at", nullable = false)
    private Instant indexedAt;

    public WorkIndexItemEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getItemType() { return itemType; }
    public void setItemType(String itemType) { this.itemType = itemType; }
    public String getItemId() { return itemId; }
    public void setItemId(String itemId) { this.itemId = itemId; }
    public String getDefinitionKey() { return definitionKey; }
    public void setDefinitionKey(String definitionKey) { this.definitionKey = definitionKey; }
    public String getDefinitionName() { return definitionName; }
    public void setDefinitionName(String definitionName) { this.definitionName = definitionName; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getBusinessKey() { return businessKey; }
    public void setBusinessKey(String businessKey) { this.businessKey = businessKey; }
    public String getBusinessStatus() { return businessStatus; }
    public void setBusinessStatus(String businessStatus) { this.businessStatus = businessStatus; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getAssignee() { return assignee; }
    public void setAssignee(String assignee) { this.assignee = assignee; }
    public String getOwner() { return owner; }
    public void setOwner(String owner) { this.owner = owner; }
    public String getStartedBy() { return startedBy; }
    public void setStartedBy(String startedBy) { this.startedBy = startedBy; }
    public String getParentId() { return parentId; }
    public void setParentId(String parentId) { this.parentId = parentId; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String scopeType) { this.scopeType = scopeType; }
    public String getCandidateUsersJson() { return candidateUsersJson; }
    public void setCandidateUsersJson(String candidateUsersJson) { this.candidateUsersJson = candidateUsersJson; }
    public String getCandidateGroupsJson() { return candidateGroupsJson; }
    public void setCandidateGroupsJson(String candidateGroupsJson) { this.candidateGroupsJson = candidateGroupsJson; }
    public String getParticipantsJson() { return participantsJson; }
    public void setParticipantsJson(String participantsJson) { this.participantsJson = participantsJson; }
    public String getWatchersJson() { return watchersJson; }
    public void setWatchersJson(String watchersJson) { this.watchersJson = watchersJson; }
    public String getPolicyKeysJson() { return policyKeysJson; }
    public void setPolicyKeysJson(String policyKeysJson) { this.policyKeysJson = policyKeysJson; }
    public String getVariablesJson() { return variablesJson; }
    public void setVariablesJson(String variablesJson) { this.variablesJson = variablesJson; }
    public String getSearchText() { return searchText; }
    public void setSearchText(String searchText) { this.searchText = searchText; }
    public Instant getStartTime() { return startTime; }
    public void setStartTime(Instant startTime) { this.startTime = startTime; }
    public Instant getEndTime() { return endTime; }
    public void setEndTime(Instant endTime) { this.endTime = endTime; }
    public Instant getDueDate() { return dueDate; }
    public void setDueDate(Instant dueDate) { this.dueDate = dueDate; }
    public boolean isCompleted() { return completed; }
    public void setCompleted(boolean completed) { this.completed = completed; }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }
    public Instant getIndexedAt() { return indexedAt; }
    public void setIndexedAt(Instant indexedAt) { this.indexedAt = indexedAt; }
}
