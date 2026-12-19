package com.example.spike.history.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HousekeepingConfigRepository
        extends JpaRepository<HousekeepingConfigEntity, String> {
    List<HousekeepingConfigEntity> findByScheduleEnabledTrue();
}
