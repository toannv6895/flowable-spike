package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovApprovalCommentRepository
        extends JpaRepository<GovApprovalCommentEntity, Long> {
    List<GovApprovalCommentEntity>
            findByTenantIdAndApprovalIdOrderByIdAsc(String t, Long a);
    long countByTenantIdAndApprovalId(String t, Long a);
}
