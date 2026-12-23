package com.example.spike.sla.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HolidayCalendarRepository extends JpaRepository<HolidayCalendarEntity, Long> {
    Optional<HolidayCalendarEntity> findFirstByTenantIdAndCalendarKeyOrderByVersionDesc(String tenantId, String calendarKey);

    List<HolidayCalendarEntity> findByTenantIdOrderByCalendarKeyAscVersionDesc(String tenantId);

    void deleteByTenantIdAndCalendarKey(String tenantId, String calendarKey);
}
