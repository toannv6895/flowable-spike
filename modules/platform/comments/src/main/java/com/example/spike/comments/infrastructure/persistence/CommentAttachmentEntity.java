package com.example.spike.comments.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * Attachment metadata plus bytes (DB-stored, bytea). The file name is
 * display metadata only — never a filesystem path — so there is no
 * path-traversal surface. Deletes are soft; bytes of a deleted
 * attachment are never served again.
 */
@Entity
@Table(name = "collab_comment_attachment", indexes = @Index(
        name = "idx_collab_comment_attachment_comment",
        columnList = "tenant_id, comment_id, id"))
public class CommentAttachmentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;
    @Column(name = "comment_id", nullable = false)
    private Long commentId;
    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;
    @Column(name = "content_type", nullable = false, length = 128)
    private String contentType;
    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;
    @Column(name = "content", nullable = false, columnDefinition = "bytea")
    private byte[] content;
    @Column(name = "uploaded_by", nullable = false, length = 128)
    private String uploadedBy;
    @Column(name = "deleted", nullable = false)
    private boolean deleted;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public CommentAttachmentEntity() {
    }

    public CommentAttachmentEntity(String tenantId, Long commentId,
                                   String fileName, String contentType,
                                   byte[] content, String uploadedBy,
                                   Instant createdAt) {
        this.tenantId = tenantId;
        this.commentId = commentId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.content = content;
        this.sizeBytes = content == null ? 0 : content.length;
        this.uploadedBy = uploadedBy;
        this.deleted = false;
        this.createdAt = createdAt;
    }

    public void softDelete() {
        this.deleted = true;
        this.content = new byte[0];
        this.sizeBytes = 0;
    }

    public Long getId() { return id; }
    public Long getCommentId() { return commentId; }
    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public byte[] getContent() { return content; }
    public String getUploadedBy() { return uploadedBy; }
    public boolean isDeleted() { return deleted; }
    public Instant getCreatedAt() { return createdAt; }
}
