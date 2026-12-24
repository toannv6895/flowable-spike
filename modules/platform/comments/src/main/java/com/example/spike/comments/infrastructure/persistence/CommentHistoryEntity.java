package com.example.spike.comments.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** The body a comment had before one edit, with who replaced it and when. */
@Entity
@Table(name = "collab_comment_history", indexes = @Index(
        name = "idx_collab_comment_history_comment",
        columnList = "tenant_id, comment_id, version"))
public class CommentHistoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;
    @Column(name = "comment_id", nullable = false)
    private Long commentId;
    /** Business version the stored body belonged to. */
    @Column(name = "version", nullable = false)
    private long version;
    @Column(name = "body", nullable = false, length = 4000)
    private String body;
    /** Sanitized HTML the replaced version carried; null if plain. */
    @Column(name = "body_html", length = 20000)
    private String bodyHtml;
    @Column(name = "edited_by", nullable = false, length = 128)
    private String editedBy;
    @Column(name = "edited_at", nullable = false)
    private Instant editedAt;

    public CommentHistoryEntity() {
    }

    public CommentHistoryEntity(String tenantId, Long commentId, long version,
                                String body, String bodyHtml,
                                String editedBy,
                                Instant editedAt) {
        this.tenantId = tenantId;
        this.commentId = commentId;
        this.version = version;
        this.body = body;
        this.bodyHtml = bodyHtml;
        this.editedBy = editedBy;
        this.editedAt = editedAt;
    }

    public Long getCommentId() { return commentId; }
    public long getVersion() { return version; }
    public String getBody() { return body; }
    public String getBodyHtml() { return bodyHtml; }
    public String getEditedBy() { return editedBy; }
    public Instant getEditedAt() { return editedAt; }
}
