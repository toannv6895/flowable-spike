package com.example.spike.design.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DesignSequenceAllocationRepository
        extends JpaRepository<DesignSequenceAllocationEntity, Long> {
    List<DesignSequenceAllocationEntity>
            findTop50ByTenantIdAndSequenceKeyOrderByIdDesc(
                    String tenantId, String sequenceKey);

    long countByTenantIdAndSequenceKey(String tenantId,
                                       String sequenceKey);
}
