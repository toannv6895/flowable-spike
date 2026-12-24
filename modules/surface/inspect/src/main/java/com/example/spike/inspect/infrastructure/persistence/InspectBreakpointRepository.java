package com.example.spike.inspect.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InspectBreakpointRepository
        extends JpaRepository<InspectBreakpointEntity, String> {

    List<InspectBreakpointEntity> findByTenantIdAndScopeTypeAndScopeId(
            String tenantId, String scopeType, String scopeId);

    Optional<InspectBreakpointEntity>
            findByTenantIdAndScopeTypeAndScopeIdAndActivityId(
                    String tenantId, String scopeType, String scopeId,
                    String activityId);

    Optional<InspectBreakpointEntity>
            findByTenantIdAndScopeTypeAndScopeIdAndActivityIdAndPosition(
                    String tenantId, String scopeType, String scopeId,
                    String activityId, String position);

    void deleteByTenantIdAndScopeTypeAndScopeIdAndActivityId(
            String tenantId, String scopeType, String scopeId,
            String activityId);

    void deleteByTenantIdAndScopeTypeAndScopeIdAndActivityIdAndPosition(
            String tenantId, String scopeType, String scopeId,
            String activityId, String position);
}
