package com.example.spike.content.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ContentRenditionRepository
        extends JpaRepository<ContentRenditionEntity, String> {

    Optional<ContentRenditionEntity> findByTenantIdAndContentItemIdAndKind(
            String tenantId, String contentItemId, String kind);

    List<ContentRenditionEntity> findByTenantIdAndContentItemIdIn(
            String tenantId, Collection<String> contentItemIds);
}
