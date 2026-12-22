package com.example.spike.comments.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CommentAttachmentRepository
        extends JpaRepository<CommentAttachmentEntity, Long> {

    Optional<CommentAttachmentEntity> findByIdAndTenantIdAndCommentId(
            Long id, String tenantId, Long commentId);

    List<CommentAttachmentEntity>
            findByTenantIdAndCommentIdAndDeletedFalseOrderByIdAsc(
                    String tenantId, Long commentId);

    List<CommentAttachmentEntity>
            findByTenantIdAndCommentIdInAndDeletedFalseOrderByIdAsc(
                    String tenantId, Collection<Long> commentIds);

    long countByTenantIdAndCommentIdAndDeletedFalse(
            String tenantId, Long commentId);
}
