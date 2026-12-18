package com.example.spike.content.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One content item: a file version or a folder. Folder is an item with
 * mimeType {@code inode/directory}; the tree hangs off
 * {@code parentFolderId}. A version chain shares {@code versionParentId}
 * (the first version's id); each new version is a new row. Bytes live in
 * the shared form-file storage (filesystem/S3) under {@code storageName};
 * legacy URL attachments carry {@code url} and no bytes.
 *
 * <p>Scope fields are inherited from the containing folder: Personal tree
 * = scopeType {@code user} + scopeId owner; Work scope folders =
 * {@code cmmn}/{@code bpmn}/{@code task} + the engine instance id (task
 * items also carry taskId/processInstanceId). Form-origin items sit in the
 * creator's Personal folder (system uploads have no parent); lazily
 * migrated legacy form files keep scope null and their old fileId.
 */
@Entity
@Table(name = "content_item")
public class ContentItemEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "mime_type")
    private String mimeType;

    @Column(name = "size", nullable = false)
    private long size;

    @Column(name = "parent_folder_id")
    private String parentFolderId;

    @Column(name = "folder", nullable = false)
    private boolean folder;

    /** System folder (Personal/Work/scope): no rename/move/delete. */
    @Column(name = "special", nullable = false)
    private boolean special;

    @Column(name = "scope_type")
    private String scopeType;

    @Column(name = "scope_id")
    private String scopeId;

    @Column(name = "task_id")
    private String taskId;

    @Column(name = "process_instance_id")
    private String processInstanceId;

    @Column(name = "definition_id")
    private String definitionId;

    @Column(name = "metadata_json", columnDefinition = "text")
    private String metadataJson;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "version_parent_id")
    private String versionParentId;

    @Column(name = "storage_name")
    private String storageName;

    /** library | form | task | legacy. */
    @Column(name = "origin")
    private String origin;

    /** Old form_file fileId / engine attachment id after lazy migration. */
    @Column(name = "legacy_id")
    private String legacyId;

    /** Legacy URL attachment target; no bytes are stored for these. */
    @Column(name = "url", length = 2000)
    private String url;

    @Column(name = "description", length = 2000)
    private String description;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_modified_by")
    private String lastModifiedBy;

    @Column(name = "last_modified_at", nullable = false)
    private Instant lastModifiedAt;

    /**
     * DOC-06: first time a successful form submission referenced this
     * file; null while the file is still "new" for the attachment
     * {@code allowDelete=newOnly} policy.
     */
    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "submitted_by")
    private String submittedBy;

    public ContentItemEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) { this.mimeType = mimeType; }
    public long getSize() { return size; }
    public void setSize(long size) { this.size = size; }
    public String getParentFolderId() { return parentFolderId; }
    public void setParentFolderId(String parentFolderId) { this.parentFolderId = parentFolderId; }
    public boolean isFolder() { return folder; }
    public void setFolder(boolean folder) { this.folder = folder; }
    public boolean isSpecial() { return special; }
    public void setSpecial(boolean special) { this.special = special; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String scopeType) { this.scopeType = scopeType; }
    public String getScopeId() { return scopeId; }
    public void setScopeId(String scopeId) { this.scopeId = scopeId; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String processInstanceId) { this.processInstanceId = processInstanceId; }
    public String getDefinitionId() { return definitionId; }
    public void setDefinitionId(String definitionId) { this.definitionId = definitionId; }
    public String getMetadataJson() { return metadataJson; }
    public void setMetadataJson(String metadataJson) { this.metadataJson = metadataJson; }
    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
    public String getVersionParentId() { return versionParentId; }
    public void setVersionParentId(String versionParentId) { this.versionParentId = versionParentId; }
    public String getStorageName() { return storageName; }
    public void setStorageName(String storageName) { this.storageName = storageName; }
    public String getOrigin() { return origin; }
    public void setOrigin(String origin) { this.origin = origin; }
    public String getLegacyId() { return legacyId; }
    public void setLegacyId(String legacyId) { this.legacyId = legacyId; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public String getLastModifiedBy() { return lastModifiedBy; }
    public void setLastModifiedBy(String lastModifiedBy) { this.lastModifiedBy = lastModifiedBy; }
    public Instant getLastModifiedAt() { return lastModifiedAt; }
    public void setLastModifiedAt(Instant lastModifiedAt) { this.lastModifiedAt = lastModifiedAt; }
    public Instant getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(Instant submittedAt) { this.submittedAt = submittedAt; }
    public String getSubmittedBy() { return submittedBy; }
    public void setSubmittedBy(String submittedBy) { this.submittedBy = submittedBy; }
}
