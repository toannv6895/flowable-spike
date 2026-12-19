package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovApprovalRepository extends JpaRepository<GovApprovalEntity, Long> {
    List<GovApprovalEntity> findByTenantIdAndWorkspaceKeyAndAppKeyOrderByIdDesc(String t,String w,String a);
    Optional<GovApprovalEntity> findFirstByTenantIdAndId(String t,Long id);
}
