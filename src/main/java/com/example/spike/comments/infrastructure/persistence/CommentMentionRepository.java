package com.example.spike.comments.infrastructure.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CommentMentionRepository
        extends JpaRepository<CommentMentionEntity, Long> {

    List<CommentMentionEntity> findByTenantIdAndCommentIdOrderByIdAsc(
            String tenantId, Long commentId);

    List<CommentMentionEntity> findByTenantIdAndCommentIdInOrderByIdAsc(
            String tenantId, Collection<Long> commentIds);
}
