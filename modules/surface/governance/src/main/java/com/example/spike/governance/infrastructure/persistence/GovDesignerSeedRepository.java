package com.example.spike.governance.infrastructure.persistence;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovDesignerSeedRepository
        extends JpaRepository<GovDesignerSeedEntity, Long> {
    Optional<GovDesignerSeedEntity>
            findByTenantIdAndWorkspaceKeyAndAppKey(
                    String t, String w, String a);
}
