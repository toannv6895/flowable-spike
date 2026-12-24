package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovPromotionRepository
        extends JpaRepository<GovPromotionEntity, Long> {
    List<GovPromotionEntity>
            findByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyOrderByIdDesc(
                    String t, String w, String a, String env);
}
