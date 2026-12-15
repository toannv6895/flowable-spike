package com.example.spike.form.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Metadata of one uploaded form file. The bytes live on the filesystem under
 * the configured directory ({@code spike.form.files.directory}) in a file
 * named by {@code storageName}; this row carries tenant/actor for isolation
 * and audit. A form submission keeps the fileId in its variables.
 */
@Entity
@Table(name = "form_file")
public class FormFileEntity {

    @Id
    @Column(name = "file_id", nullable = false)
    private String fileId;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(nullable = false)
    private String name;

    @Column(name = "content_type")
    private String contentType;

    @Column(nullable = false)
    private long size;

    @Column(name = "storage_name", nullable = false)
    private String storageName;

    @Column(nullable = false)
    private String actor;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public FormFileEntity() {
    }

    public FormFileEntity(String fileId, String tenantId, String name, String contentType, long size,
                          String storageName, String actor, Instant createdAt) {
        this.fileId = fileId;
        this.tenantId = tenantId;
        this.name = name;
        this.contentType = contentType;
        this.size = size;
        this.storageName = storageName;
        this.actor = actor;
        this.createdAt = createdAt;
    }

    public String getFileId() {
        return fileId;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSize() {
        return size;
    }

    public String getStorageName() {
        return storageName;
    }

    public String getActor() {
        return actor;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
