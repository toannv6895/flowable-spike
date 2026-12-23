package com.example.spike.sla.application;

import java.util.List;

import com.example.spike.sla.api.SlaAuditTrail;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * SlaAuditTrail over the silo repository and audit writer, same query,
 * order and mirror semantics the hub backfill used before
 * (step 6c).
 */
@Service
public class SlaAuditTrailAdapter implements SlaAuditTrail {

    private final SlaAuditRepository repository;
    private final SlaAuditWriter writer;

    public SlaAuditTrailAdapter(SlaAuditRepository repository, SlaAuditWriter writer) {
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
                .stream().map(SlaAuditEntity::getId).toList();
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
