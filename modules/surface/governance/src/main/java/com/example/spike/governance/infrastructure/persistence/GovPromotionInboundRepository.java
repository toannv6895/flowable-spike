package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovPromotionInboundRepository
        extends JpaRepository<GovPromotionInboundEntity, Long> {
    Optional<GovPromotionInboundEntity>
            findFirstByTenantIdAndIdempotencyKey(
                    String tenantId, String idempotencyKey);
    List<GovPromotionInboundEntity>
            findByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyOrderByIdDesc(
                    String tenantId, String workspaceKey,
                    String appKey, String envKey);
    Optional<GovPromotionInboundEntity>
            findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyAndId(
                    String tenantId, String workspaceKey,
                    String appKey, String envKey, Long id);
}
