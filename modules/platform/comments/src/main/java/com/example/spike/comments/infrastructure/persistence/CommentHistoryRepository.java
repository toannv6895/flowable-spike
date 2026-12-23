package com.example.spike.comments.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CommentHistoryRepository
        extends JpaRepository<CommentHistoryEntity, Long> {

    List<CommentHistoryEntity>
            findByTenantIdAndCommentIdOrderByVersionAsc(
                    String tenantId, Long commentId);
}
