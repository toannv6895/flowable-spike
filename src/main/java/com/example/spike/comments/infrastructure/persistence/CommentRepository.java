package com.example.spike.comments.infrastructure.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Every query is tenant-scoped: another tenant's row reads as absent. */
public interface CommentRepository extends JpaRepository<CommentEntity, Long> {

    Optional<CommentEntity> findByIdAndTenantId(Long id, String tenantId);

    List<CommentEntity> findByTenantIdAndScopeTypeAndScopeIdOrderByIdAsc(
            String tenantId, String scopeType, String scopeId,
            Pageable pageable);

    long countByTenantIdAndScopeTypeAndScopeId(
            String tenantId, String scopeType, String scopeId);

    List<CommentEntity>
            findByTenantIdAndScopeTypeAndScopeIdAndUpdatedAtAfterOrderByUpdatedAtAscIdAsc(
                    String tenantId, String scopeType, String scopeId,
                    Instant since, Pageable pageable);

    List<CommentEntity> findByTenantIdAndParentIdIn(
            String tenantId, Collection<Long> parentIds);
}
