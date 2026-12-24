package com.example.spike.dataobject.application;

import java.util.List;

import com.example.spike.dataobject.api.DataObjectAuditTrail;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogRepository;
import com.example.spike.kernel.context.CurrentUserContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Implementation of the {@link DataObjectAuditTrail} contract: maps
 * silo audit rows to the published {@link AuditEntry} view and mirrors
 * historical rows for the Hub backfill. Mirroring reloads the row by
 * id (one extra lookup per not-yet-mirrored row, bounded by the
 * caller's page) and refuses rows outside the given tenant.
 */
@Service
public class DataObjectAuditTrailService implements DataObjectAuditTrail {

    private final AuditLogRepository auditRepository;
    private final DataObjectAuditWriter auditWriter;
    private final CurrentUserContext userContext;
    private final LegacyApiTelemetryImpl telemetry;

    public DataObjectAuditTrailService(AuditLogRepository auditRepository,
                                       DataObjectAuditWriter auditWriter,
                                       CurrentUserContext userContext,
                                       LegacyApiTelemetryImpl telemetry) {
        this.auditRepository = auditRepository;
        this.auditWriter = auditWriter;
        this.userContext = userContext;
        this.telemetry = telemetry;
    }

    @Override
    public List<AuditEntry> recentAudit() {
        telemetry.record(userContext.tenantOrDefault(), "audit.recent",
                LegacyApiTelemetryImpl.currentConsumer(), "legacy", "ok");
        return auditRepository
                .findTop100ByTenantIdOrderByIdDesc(userContext.tenantOrDefault())
                .stream().map(DataObjectAuditTrailService::toEntry).toList();
    }

    @Override
    public List<Long> auditIdsAfter(String tenantId, long afterId, int pageSize) {
        return auditRepository
                .findByTenantIdAndIdGreaterThanOrderByIdAsc(
                        tenantId, afterId, PageRequest.of(0, pageSize))
                .stream().map(AuditLogEntity::getId).toList();
    }

    @Override
    public Long mirrorAuditById(String tenantId, long id, boolean backfill) {
        return auditRepository.findById(id)
                .filter(row -> row.getTenantId().equals(tenantId))
                .map(row -> auditWriter.mirror(row, backfill))
                .orElse(null);
    }

    private static AuditEntry toEntry(AuditLogEntity row) {
        return new AuditEntry(row.getId(), row.getTenantId(),
                row.getDefinitionKey(), row.getInstanceId(), row.getAction(),
                row.getActor(), row.getSummary(), row.getCreatedAt());
    }
}
