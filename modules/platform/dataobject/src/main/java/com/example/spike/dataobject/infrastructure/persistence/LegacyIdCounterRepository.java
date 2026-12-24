package com.example.spike.dataobject.infrastructure.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LegacyIdCounterRepository
        extends JpaRepository<LegacyIdCounterEntity, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from LegacyIdCounterEntity c where c.id = :id")
    Optional<LegacyIdCounterEntity> findForUpdate(@Param("id") Long id);
}
