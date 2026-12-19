package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovRoleRepository extends JpaRepository<GovRoleEntity, Long> {
    List<GovRoleEntity> findByTenantIdAndWorkspaceKeyAndAppKeyOrderByRoleKeyAsc(String t,String w,String a);
    Optional<GovRoleEntity> findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(String t,String w,String a,String r);
}
