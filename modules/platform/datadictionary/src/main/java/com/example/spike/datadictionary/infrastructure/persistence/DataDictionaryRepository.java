package com.example.spike.datadictionary.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DataDictionaryRepository extends JpaRepository<DataDictionaryEntity, Long> {
    Optional<DataDictionaryEntity> findFirstByTenantIdAndDictionaryKeyOrderByVersionDesc(String tenantId, String dictionaryKey);
    Optional<DataDictionaryEntity> findByTenantIdAndDictionaryKeyAndVersion(String tenantId, String dictionaryKey, int version);
    List<DataDictionaryEntity> findByTenantId(String tenantId);
    void deleteByTenantIdAndDictionaryKey(String tenantId, String dictionaryKey);
}
