package com.example.spike.eventregistry.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventAuditRepository extends JpaRepository<EventAuditEntity, Long> {
    List<EventAuditEntity> findTop100ByTenantIdOrderByIdDesc(String tenantId);

    /** Backfill paging: rows after the cursor, oldest first. */
    List<EventAuditEntity> findByTenantIdAndIdGreaterThanOrderByIdAsc(
            String tenantId, Long afterId, Pageable pageable);

    List<EventAuditEntity> findTop100ByTenantIdAndEventKeyOrderByIdDesc(String tenantId, String eventKey);

    Optional<EventAuditEntity> findFirstByTenantIdAndChannelKeyAndDedupKeyAndStatusInOrderByIdDesc(
            String tenantId, String channelKey, String dedupKey, List<String> statuses);
}
