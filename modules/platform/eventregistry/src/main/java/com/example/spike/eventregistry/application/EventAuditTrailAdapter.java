package com.example.spike.eventregistry.application;

import java.util.List;

import com.example.spike.eventregistry.api.EventAuditTrail;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditEntity;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * EventAuditTrail over the silo repository and audit writer, same query,
 * order and mirror semantics the hub backfill used before
 * (step 6c).
 */
@Service
public class EventAuditTrailAdapter implements EventAuditTrail {

    private final EventAuditRepository repository;
    private final EventAuditWriter writer;

    public EventAuditTrailAdapter(EventAuditRepository repository, EventAuditWriter writer) {
        this.repository = repository;
        this.writer = writer;
    }

    @Override
    public List<Long> auditIdsAfter(String tenantId, long afterId,
                                    int pageSize) {
        return repository
                .findByTenantIdAndIdGreaterThanOrderByIdAsc(
                        tenantId, afterId,
                        PageRequest.of(0, pageSize))
                .stream().map(EventAuditEntity::getId).toList();
    }

    @Override
    public Long mirrorAuditById(String tenantId, long id,
                                boolean backfill) {
        return repository.findById(id)
                .filter(row -> tenantId.equals(row.getTenantId()))
                .map(row -> writer.mirror(row, backfill))
                .orElse(null);
    }
}
