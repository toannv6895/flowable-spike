package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovAssignmentRepository extends JpaRepository<GovAssignmentEntity, Long> {
    List<GovAssignmentEntity> findByTenantIdAndWorkspaceKeyAndAppKey(String t,String w,String a);
}
