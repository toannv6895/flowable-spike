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

/**
 * One @mention of a tenant user in a comment, plus the notification
 * outcome: the email queue row it produced (if the user has an email)
 * and whether that email was sent, queued or failed. This row is also
 * the durable intent a future in-app inbox can read once real auth
 * lands.
 */
@Entity
@Table(name = "collab_comment_mention",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_collab_comment_mention",
                columnNames = {"tenant_id", "comment_id",
                        "mentioned_user_id"}),
        indexes = @Index(name = "idx_collab_comment_mention_user",
                columnList = "tenant_id, mentioned_user_id, id"))
public class CommentMentionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;
    @Column(name = "comment_id", nullable = false)
    private Long commentId;
    @Column(name = "mentioned_user_id", nullable = false, length = 128)
    private String mentionedUserId;
    @Column(name = "mentioned_by", nullable = false, length = 128)
    private String mentionedBy;
    @Column(name = "notification_status", nullable = false, length = 16)
    private String notificationStatus;
    @Column(name = "email_queue_id")
    private Long emailQueueId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public CommentMentionEntity() {
    }

    public CommentMentionEntity(String tenantId, Long commentId,
                                String mentionedUserId, String mentionedBy,
                                String notificationStatus, Long emailQueueId,
                                Instant createdAt) {
        this.tenantId = tenantId;
        this.commentId = commentId;
        this.mentionedUserId = mentionedUserId;
        this.mentionedBy = mentionedBy;
        this.notificationStatus = notificationStatus;
        this.emailQueueId = emailQueueId;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getCommentId() { return commentId; }
    public String getMentionedUserId() { return mentionedUserId; }
    public String getNotificationStatus() { return notificationStatus; }
    public Long getEmailQueueId() { return emailQueueId; }
}
