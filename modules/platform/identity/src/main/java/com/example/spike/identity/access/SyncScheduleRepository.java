package com.example.spike.identity.access;

import java.util.List; import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface SyncScheduleRepository extends JpaRepository<SyncScheduleConfig,Long> { Optional<SyncScheduleConfig> findByTenantId(String t); List<SyncScheduleConfig> findByEnabledTrue(); }
