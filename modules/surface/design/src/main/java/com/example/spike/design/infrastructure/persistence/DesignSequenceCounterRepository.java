package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DesignSequenceCounterRepository
        extends JpaRepository<DesignSequenceCounterEntity, Long> {
    Optional<DesignSequenceCounterEntity>
            findBySequenceIdAndScopeKeyAndPeriodKey(
                    Long sequenceId, String scopeKey, String periodKey);

    List<DesignSequenceCounterEntity>
            findBySequenceIdOrderByScopeKeyAscPeriodKeyAsc(
                    Long sequenceId);

    void deleteBySequenceId(Long sequenceId);
}
