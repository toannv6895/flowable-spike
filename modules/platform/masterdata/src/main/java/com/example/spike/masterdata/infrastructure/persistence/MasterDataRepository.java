package com.example.spike.masterdata.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MasterDataRepository extends JpaRepository<MasterDataEntity, Long> {
    Optional<MasterDataEntity> findFirstByTenantIdAndCollectionKeyOrderByVersionDesc(String tenantId, String collectionKey);
    List<MasterDataEntity> findByTenantId(String tenantId);
    void deleteByTenantIdAndCollectionKey(String tenantId, String collectionKey);
}
