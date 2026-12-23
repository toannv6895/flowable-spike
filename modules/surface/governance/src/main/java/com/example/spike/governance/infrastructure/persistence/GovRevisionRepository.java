package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovRevisionRepository extends JpaRepository<GovRevisionEntity, Long> {
    List<GovRevisionEntity> findByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(String t,String w,String a,String ty,String k);
    Optional<GovRevisionEntity> findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(String t,String w,String a,String ty,String k);
}
