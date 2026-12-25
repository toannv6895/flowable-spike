package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TypedContractPinRepository
        extends JpaRepository<TypedContractPinEntity, Long> {

    List<TypedContractPinEntity>
            findByTenantIdAndProviderTypeAndProviderKeyOrderByConsumerTypeAscConsumerKeyAsc(
                    String tenantId, String providerType,
                    String providerKey);

    Optional<TypedContractPinEntity>
            findByTenantIdAndConsumerTypeAndConsumerKeyAndProviderTypeAndProviderKey(
                    String tenantId, String consumerType,
                    String consumerKey, String providerType,
                    String providerKey);
}
