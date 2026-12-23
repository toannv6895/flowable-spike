package com.example.spike.hub.application;

import java.util.List;
import java.util.function.Function;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.dataobject.api.DataObjectAuditTrail;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.eventregistry.api.EventAuditTrail;
import com.example.spike.sla.api.SlaAuditTrail;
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

    private final EventAuditTrail eventAuditTrail;
    private final SlaAuditTrail slaAuditTrail;
    private final DataObjectAuditTrail dataObjectAuditTrail;
    private final AuditTrail auditTrail;

    public AuditSiloBackfillService(EventAuditTrail eventAuditTrail,
                                    SlaAuditTrail slaAuditTrail,
                                    DataObjectAuditTrail dataObjectAuditTrail,
                                    AuditTrail auditTrail) {
        this.eventAuditTrail = eventAuditTrail;
        this.slaAuditTrail = slaAuditTrail;
        this.dataObjectAuditTrail = dataObjectAuditTrail;
        this.auditTrail = auditTrail;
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
                        (afterId, pageSize) -> eventAuditTrail
                                .auditIdsAfter(tenant, afterId,
                                        pageSize),
                        id -> eventAuditTrail
                                .mirrorAuditById(tenant, id, true)),
                backfillSource(tenant, AuditMirror.SOURCE_SLA, limit,
                        (afterId, pageSize) -> slaAuditTrail
                                .auditIdsAfter(tenant, afterId,
                                        pageSize),
                        id -> slaAuditTrail
                                .mirrorAuditById(tenant, id, true)),
                backfillSource(tenant, AuditMirror.SOURCE_DATA_OBJECT,
                        limit,
                        (afterId, pageSize) -> dataObjectAuditTrail
                                .auditIdsAfter(tenant, afterId,
                                        pageSize),
                        id -> dataObjectAuditTrail
                                .mirrorAuditById(tenant, id, true))));
    }

    private SourceResult backfillSource(
            String tenant, String source, int limit,
            java.util.function.BiFunction<Long, Integer, List<Long>>
                    page,
            Function<Long, Long> mirror) {
        int scanned = 0;
        int created = 0;
        int skipped = 0;
        boolean exhausted = false;
        long afterId = 0L;
        java.util.Set<Long> mirrored =
                auditTrail.mirroredSourceIds(tenant, source);
        while (created < limit && scanned < MAX_SCANNED) {
            List<Long> rows = page.apply(afterId, PAGE_SIZE);
            if (rows.isEmpty()) {
                exhausted = true;
                break;
            }
            for (Long row : rows) {
                afterId = row;
                scanned++;
                if (mirrored.contains(afterId)) {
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

}
