package com.example.spike.content.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * DOC-08 rendition cache row: one generated rendition (thumbnail PNG or
 * PDF) per content item + kind. Every content version is its own
 * {@code content_item} row, so keying the cache by item id means a new
 * version never reuses the previous version's rendition — it generates
 * lazily on first request. Bytes live in the shared form-file storage
 * (filesystem/S3) under {@code storageName}, like content item bytes.
 */
@Entity
@Table(name = "content_rendition", uniqueConstraints = @UniqueConstraint(
        name = "uk_content_rendition_item_kind",
        columnNames = {"tenant_id", "content_item_id", "kind"}))
public class ContentRenditionEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "content_item_id", nullable = false)
    private String contentItemId;

    /** thumbnail | pdf (ContentConstants.RENDITION_*). */
    @Column(name = "kind", nullable = false, length = 32)
    private String kind;

    @Column(name = "storage_name", nullable = false)
    private String storageName;

    @Column(name = "mime_type", nullable = false)
    private String mimeType;

    @Column(name = "size", nullable = false)
    private long size;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public ContentRenditionEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getContentItemId() { return contentItemId; }
    public void setContentItemId(String contentItemId) {
        this.contentItemId = contentItemId;
    }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getStorageName() { return storageName; }
    public void setStorageName(String storageName) {
        this.storageName = storageName;
    }
    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) { this.mimeType = mimeType; }
    public long getSize() { return size; }
    public void setSize(long size) { this.size = size; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
