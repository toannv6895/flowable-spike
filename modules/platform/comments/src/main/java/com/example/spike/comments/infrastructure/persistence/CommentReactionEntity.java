package com.example.spike.comments.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** One user's one emoji on one comment; toggling removes the row. */
@Entity
@Table(name = "collab_comment_reaction",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_collab_comment_reaction",
                columnNames = {"tenant_id", "comment_id", "user_id", "emoji"}),
        indexes = @Index(name = "idx_collab_comment_reaction_comment",
                columnList = "tenant_id, comment_id"))
public class CommentReactionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;
    @Column(name = "comment_id", nullable = false)
    private Long commentId;
    @Column(name = "user_id", nullable = false, length = 128)
    private String userId;
    @Column(name = "emoji", nullable = false, length = 16)
    private String emoji;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public CommentReactionEntity() {
    }

    public CommentReactionEntity(String tenantId, Long commentId,
                                 String userId, String emoji,
                                 Instant createdAt) {
        this.tenantId = tenantId;
        this.commentId = commentId;
        this.userId = userId;
        this.emoji = emoji;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getCommentId() { return commentId; }
    public String getUserId() { return userId; }
    public String getEmoji() { return emoji; }
}
