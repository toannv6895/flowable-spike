package com.example.spike.comments.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * One collaborative comment on a TASK, CASE or PROCESS scope.
 * {@code version} is the business version clients send back as
 * expectedVersion (starts at 1); {@code lockVersion} is the JPA
 * optimistic lock that turns a concurrent write into a conflict
 * instead of a silent overwrite. Deletes are soft: the row stays as a
 * tombstone so reply threads keep their shape.
 */
@Entity
@Table(name = "collab_comment", indexes = {
        @Index(name = "idx_collab_comment_scope",
                columnList = "tenant_id, scope_type, scope_id, id"),
        @Index(name = "idx_collab_comment_parent",
                columnList = "tenant_id, parent_id"),
        @Index(name = "idx_collab_comment_updated",
                columnList = "tenant_id, scope_type, scope_id, updated_at")})
public class CommentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;
    @Column(name = "scope_type", nullable = false, length = 16)
    private String scopeType;
    @Column(name = "scope_id", nullable = false, length = 128)
    private String scopeId;
    @Column(name = "parent_id")
    private Long parentId;
    @Column(name = "depth", nullable = false)
    private int depth;
    @Column(name = "author_id", nullable = false, length = 128)
    private String authorId;
    /** Plain text: the legacy body, or the extract of bodyHtml. */
    @Column(name = "body", nullable = false, length = 4000)
    private String body;
    /** Sanitized rich-text HTML; null for plain-text comments. */
    @Column(name = "body_html", length = 20000)
    private String bodyHtml;
    @Column(name = "version", nullable = false)
    private long version;
    @Version
    @Column(name = "lock_version")
    private Long lockVersion;
    @Column(name = "deleted", nullable = false)
    private boolean deleted;
    @Column(name = "deleted_by", length = 128)
    private String deletedBy;
    @Column(name = "deleted_at")
    private Instant deletedAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public CommentEntity() {
    }

    public CommentEntity(String tenantId, String scopeType, String scopeId,
                         Long parentId, int depth, String authorId,
                         String body, String bodyHtml, Instant now) {
        this.tenantId = tenantId;
        this.scopeType = scopeType;
        this.scopeId = scopeId;
        this.parentId = parentId;
        this.depth = depth;
        this.authorId = authorId;
        this.body = body;
        this.bodyHtml = bodyHtml;
        this.version = 1;
        this.deleted = false;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void edit(String newBody, String newBodyHtml, Instant now) {
        this.body = newBody;
        this.bodyHtml = newBodyHtml;
        this.version++;
        this.updatedAt = now;
    }

    public void softDelete(String deletedBy, Instant now) {
        this.deleted = true;
        this.deletedBy = deletedBy;
        this.deletedAt = now;
        this.version++;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getScopeType() { return scopeType; }
    public String getScopeId() { return scopeId; }
    public Long getParentId() { return parentId; }
    public int getDepth() { return depth; }
    public String getAuthorId() { return authorId; }
    public String getBody() { return body; }
    public String getBodyHtml() { return bodyHtml; }
    public long getVersion() { return version; }
    public boolean isDeleted() { return deleted; }
    public String getDeletedBy() { return deletedBy; }
    public Instant getDeletedAt() { return deletedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
