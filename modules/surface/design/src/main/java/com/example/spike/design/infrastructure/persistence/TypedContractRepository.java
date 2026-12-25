package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TypedContractRepository
        extends JpaRepository<TypedContractEntity, Long> {

    Optional<TypedContractEntity>
            findFirstByTenantIdAndModelTypeAndModelKeyOrderByContractVersionDesc(
                    String tenantId, String modelType, String modelKey);

    Optional<TypedContractEntity>
            findByTenantIdAndModelTypeAndModelKeyAndContractVersion(
                    String tenantId, String modelType, String modelKey,
                    int contractVersion);

    List<TypedContractEntity>
            findByTenantIdAndModelTypeAndModelKeyOrderByContractVersionAsc(
                    String tenantId, String modelType, String modelKey);
}
