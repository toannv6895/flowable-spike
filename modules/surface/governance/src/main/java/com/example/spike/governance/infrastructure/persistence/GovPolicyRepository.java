package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovPolicyRepository extends JpaRepository<GovPolicyEntity, Long> {
    Optional<GovPolicyEntity> findFirstByTenantIdAndWorkspaceKeyAndAppKey(String t,String w,String a);
}
