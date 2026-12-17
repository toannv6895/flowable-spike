package com.example.spike.identity.sync;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface GroupMemberRepository extends JpaRepository<GroupMember, Long> {
    List<GroupMember> findByTenantIdAndUserId(String tenantId, String userId);
    List<GroupMember> findByTenantIdAndKindAndGroupKey(
            String tenantId, String kind, String groupKey);
    List<GroupMember> findByTenantIdAndSource(String tenantId, String source);
    void deleteByTenantIdAndSourceAndKind(String tenantId, String source, String kind);
    long countByTenantId(String tenantId);
}
