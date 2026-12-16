package com.example.spike.org.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DelegateRuleRepository extends JpaRepository<DelegateRule, Long> {
    List<DelegateRule> findByTenantIdOrderByIdAsc(String tenantId);
    Optional<DelegateRule> findByTenantIdAndId(String tenantId, Long id);
    List<DelegateRule> findByTenantIdAndDelegatorUserId(String tenantId, String delegatorUserId);
    List<DelegateRule> findByTenantIdAndDelegateUserId(String tenantId, String delegateUserId);
    boolean existsByTenantIdAndDelegatorUserId(String tenantId, String delegatorUserId);
    boolean existsByTenantIdAndDelegateUserId(String tenantId, String delegateUserId);
}
