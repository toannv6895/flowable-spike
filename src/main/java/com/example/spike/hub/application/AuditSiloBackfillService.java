package com.example.spike.hub.application;

import java.util.List;
import java.util.function.Function;

import com.example.spike.auditmirror.AuditMirror;
import com.example.spike.dataobject.application.DataObjectAuditWriter;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogRepository;
import com.example.spike.eventregistry.application.EventAuditWriter;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditEntity;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditRepository;
import com.example.spike.platform.audit.UnifiedAuditEntity;
import com.example.spike.platform.audit.UnifiedAuditRepository;
import com.example.spike.sla.application.SlaAuditWriter;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

/**
 * Backfills historical silo audit rows (event registry, SLA, data
 * object — written before dual-write existed) into the unified audit
 * trail, which also queues them for the Quickwit projection through
 * the transactional outbox.
 *
 * <p>Idempotent: every mirrored row carries
 * {@code source=<silo>#<id>;} at the head of its detail (live
 * dual-write included), and a silo row whose marker already exists
 * for the tenant is skipped, so re-running creates no duplicates.
 * Bounded: at most {@code limitPerSource} new rows per source per
 * run; scanning pages by id cursor past already-mirrored rows, so
 * repeated runs keep making progress until {@code exhausted} is true.
 * Mirrored rows get the backfill time as their unified timestamp
 * (the unified writer stamps now); the original silo time is kept in
 * the detail as {@code originalAt=...}.
 */
@Service
public class AuditSiloBackfillService {

    public static final int DEFAULT_LIMIT = 500;
    public static final int MAX_LIMIT = 5000;
    private static final int PAGE_SIZE = 500;
    /** Safety bound on rows examined per source per run. */
    private static final int MAX_SCANNED = 50000;

    public record SourceResult(String source, int scanned, int created,
                               int skipped, boolean exhausted) {
    }

    public record Result(String tenantId, List<SourceResult> sources) {
        public int created() {
            return sources.stream().mapToInt(SourceResult::created).sum();
        }
    }

    private final EventAuditRepository eventRepository;
    private final SlaAuditRepository slaRepository;
    private final AuditLogRepository dataObjectRepository;
    private final EventAuditWriter eventWriter;
    private final SlaAuditWriter slaWriter;
    private final DataObjectAuditWriter dataObjectWriter;
    private final UnifiedAuditRepository unifiedRepository;

    public AuditSiloBackfillService(EventAuditRepository eventRepository,
                                    SlaAuditRepository slaRepository,
                                    AuditLogRepository dataObjectRepository,
                                    EventAuditWriter eventWriter,
                                    SlaAuditWriter slaWriter,
                                    DataObjectAuditWriter dataObjectWriter,
                                    UnifiedAuditRepository unifiedRepository) {
        this.eventRepository = eventRepository;
        this.slaRepository = slaRepository;
        this.dataObjectRepository = dataObjectRepository;
        this.eventWriter = eventWriter;
        this.slaWriter = slaWriter;
        this.dataObjectWriter = dataObjectWriter;
        this.unifiedRepository = unifiedRepository;
    }

    /**
     * Runs one bounded backfill pass for the tenant. Synchronized so
     * two concurrent calls in this instance cannot double-mirror;
     * across instances the marker check still makes sequential runs
     * idempotent (a simultaneous cross-instance run could duplicate —
     * run it from one operator action).
     */
    public synchronized Result backfill(String tenantId, int limitPerSource) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId.trim();
        int limit = limitPerSource <= 0 ? DEFAULT_LIMIT
                : Math.min(limitPerSource, MAX_LIMIT);
        return new Result(tenant, List.of(
                backfillSource(tenant, AuditMirror.SOURCE_EVENT, limit,
                        (afterId, page) -> eventRepository
                                .findByTenantIdAndIdGreaterThanOrderByIdAsc(
                                        tenant, afterId, page),
                        EventAuditEntity::getId,
                        row -> eventWriter.mirror(row, true)),
                backfillSource(tenant, AuditMirror.SOURCE_SLA, limit,
                        (afterId, page) -> slaRepository
                                .findByTenantIdAndIdGreaterThanOrderByIdAsc(
                                        tenant, afterId, page),
                        SlaAuditEntity::getId,
                        row -> slaWriter.mirror(row, true)),
                backfillSource(tenant, AuditMirror.SOURCE_DATA_OBJECT,
                        limit,
                        (afterId, page) -> dataObjectRepository
                                .findByTenantIdAndIdGreaterThanOrderByIdAsc(
                                        tenant, afterId, page),
                        AuditLogEntity::getId,
                        row -> dataObjectWriter.mirror(row, true))));
    }

    private <T> SourceResult backfillSource(
            String tenant, String source, int limit,
            java.util.function.BiFunction<Long, PageRequest, List<T>> page,
            Function<T, Long> idOf, Function<T, Long> mirror) {
        int scanned = 0;
        int created = 0;
        int skipped = 0;
        boolean exhausted = false;
        long afterId = 0L;
        while (created < limit && scanned < MAX_SCANNED) {
            List<T> rows = page.apply(afterId, PageRequest.of(0, PAGE_SIZE));
            if (rows.isEmpty()) {
                exhausted = true;
                break;
            }
            for (T row : rows) {
                afterId = idOf.apply(row);
                scanned++;
                if (alreadyMirrored(tenant, source, afterId)) {
                    skipped++;
                    continue;
                }
                if (mirror.apply(row) != null) {
                    created++;
                } else {
                    // Unified write failed (logged there); count as
                    // skipped so a later run retries this row.
                    skipped++;
                }
                if (created >= limit) {
                    break;
                }
            }
            if (rows.size() < PAGE_SIZE) {
                exhausted = created < limit;
                break;
            }
        }
        return new SourceResult(source, scanned, created, skipped,
                exhausted);
    }

    private boolean alreadyMirrored(String tenant, String source,
                                    Long siloRowId) {
        String marker = AuditMirror.sourceMarker(source, siloRowId);
        Specification<UnifiedAuditEntity> spec = (root, query, cb) -> cb.and(
                cb.equal(root.get("tenantId"), tenant),
                cb.like(root.get("detail"), "%" + marker + "%"));
        return unifiedRepository.count(spec) > 0;
    }
}
