package com.example.spike.comments.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CommentReactionRepository
        extends JpaRepository<CommentReactionEntity, Long> {

    Optional<CommentReactionEntity>
            findByTenantIdAndCommentIdAndUserIdAndEmoji(
                    String tenantId, Long commentId, String userId,
                    String emoji);

    List<CommentReactionEntity> findByTenantIdAndCommentIdOrderByIdAsc(
            String tenantId, Long commentId);

    List<CommentReactionEntity> findByTenantIdAndCommentIdInOrderByIdAsc(
            String tenantId, Collection<Long> commentIds);
}
