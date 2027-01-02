package com.example.spike.eventregistry.relay;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.kernel.error.ApiException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Tenant-scoped ops surface for deliveries: replay and skip
 * (design 01 section 5, 02 section 3.5; QA F1/F3/F12).
 *
 * <p>Check order is frozen (F12): tenant + existence first — a
 * cross-tenant id is indistinguishable from a missing one
 * ({@code DELIVERY_NOT_FOUND} 404) — permission checks belong to the
 * caller before this service, never leaking existence through a 403.
 *
 * <p>Replay is per-kind (F3): {@code externalCall} deliveries are
 * never replayed directly (that would re-POST an effect the journal
 * may already have confirmed); they go through journal
 * reconciliation instead. Automation/processSignal replays are safe
 * but may be absorbed by the consumer inbox — the result says so
 * instead of claiming work ran.
 */
@Service
public class EventDeliveryOpsService {

    private static final Logger LOG =
            LoggerFactory.getLogger(EventDeliveryOpsService.class);

    public static final String DELIVERY_NOT_FOUND = "DELIVERY_NOT_FOUND";
    public static final String REPLAY_FORBIDDEN_KIND =
            "REPLAY_FORBIDDEN_KIND";
    public static final String DELIVERY_STATE_CONFLICT =
            "DELIVERY_STATE_CONFLICT";

    /** Replay outcome, honest about inbox absorption (F3). */
    public record ReplayResult(UUID deliveryId, String consumerKind,
                               boolean mayBeDedupedByInbox) {
    }

    private final EventDeliveryRepository repository;
    private final AuditTrail auditTrail;
    private final ObjectProvider<EventOutboxRelay> relayProvider;

    @Autowired
    public EventDeliveryOpsService(EventDeliveryRepository repository,
                                   AuditTrail auditTrail,
                                   ObjectProvider<EventOutboxRelay>
                                           relayProvider) {
        this.repository = repository;
        this.auditTrail = auditTrail;
        this.relayProvider = relayProvider;
    }

    /** Test constructor: no unified audit sink. */
    public EventDeliveryOpsService(EventDeliveryRepository repository) {
        this(repository, null, null);
    }

    /** Pause this tenant only; other tenants keep flowing (Q5). */
    public void pause(String tenantId, String actorId, String reason) {
        repository.setPaused(tenantId, true, actorId, reason);
        LOG.info("Event relay pause tenant={} actor={} reason={}",
                tenantId, actorId, reason);
        audit(tenantId, "event.relay.pause", actorId, tenantId,
                "reason=" + reason);
    }

    public void resume(String tenantId, String actorId, String reason) {
        repository.setPaused(tenantId, false, actorId, reason);
        LOG.info("Event relay resume tenant={} actor={} reason={}",
                tenantId, actorId, reason);
        audit(tenantId, "event.relay.resume", actorId, tenantId,
                "reason=" + reason);
    }

    /** Real DB numbers for the caller tenant plus instance counters. */
    public Map<String, Object> status(String tenantId) {
        Map<String, Object> status = new LinkedHashMap<>();
        EventOutboxRelay relay = relayProvider == null ? null
                : relayProvider.getIfAvailable();
        status.put("enabled", relay != null && relay.isEnabled());
        status.put("paused", repository.isPaused(tenantId));
        status.put("tenantId", tenantId);
        Map<String, Long> byStatus = repository.countByStatus(tenantId);
        status.put("byStatus", byStatus);
        status.put("pending",
                byStatus.getOrDefault(RelayConstants.PENDING, 0L));
        status.put("failed",
                byStatus.getOrDefault(RelayConstants.FAILED, 0L));
        status.put("delivered",
                byStatus.getOrDefault(RelayConstants.SENT, 0L));
        status.put("oldestPendingAgeSeconds",
                repository.oldestPendingAgeSeconds(tenantId));
        if (relay != null) {
            status.put("instanceSentTotal", relay.sentTotal());
            status.put("instanceFailedTotal", relay.failedTotal());
        }
        return status;
    }

    /** DLQ/ops list for one tenant (Q5); never cross-tenant. */
    public List<EventDeliveryRepository.DeliveryRow> listDeliveries(
            String tenantId, String status, int limit) {
        String effective = status == null || status.isBlank()
                ? RelayConstants.FAILED : status.trim().toUpperCase();
        return repository.listByStatus(tenantId, effective, limit);
    }

    private void audit(String tenantId, String action, String actorId,
                       String resourceId, String detail) {
        if (auditTrail == null) {
            return;
        }
        auditTrail.record(AuditTrail.AuditEvent.user(tenantId,
                AuditDefaults.SYNC, action, actorId, "event-delivery",
                resourceId, AuditDefaults.SUCCESS, detail));
    }

    public ReplayResult replay(String tenantId, UUID deliveryId,
                               String actorId, String reason) {
        EventDeliveryRepository.DeliveryRow row = required(tenantId,
                deliveryId);
        if (RelayConstants.KIND_EXTERNAL_CALL.equals(row.consumerKind())) {
            throw new ApiException(REPLAY_FORBIDDEN_KIND, 409,
                    "externalCall deliveries are not replayed directly;"
                            + " reconcile through the external call"
                            + " journal");
        }
        if (!repository.replay(tenantId, deliveryId)) {
            throw new ApiException(DELIVERY_STATE_CONFLICT, 409,
                    "Delivery " + deliveryId + " is " + row.status()
                            + "; only FAILED or SENT can be replayed");
        }
        LOG.info("Event delivery replay tenant={} delivery={} kind={}"
                + " actor={} reason={}", tenantId, deliveryId,
                row.consumerKind(), actorId, reason);
        audit(tenantId, "event.delivery.replay", actorId,
                deliveryId.toString(),
                "kind=" + row.consumerKind() + ";reason=" + reason);
        boolean mayDedup = RelayConstants.KIND_AUTOMATION
                .equals(row.consumerKind())
                || RelayConstants.KIND_PROCESS_SIGNAL
                        .equals(row.consumerKind());
        return new ReplayResult(deliveryId, row.consumerKind(), mayDedup);
    }

    /**
     * Skip a poison delivery with a reason: unblocks its record's
     * per-aggregate queue (F1). A human decision, logged with actor.
     */
    public void skip(String tenantId, UUID deliveryId, String actorId,
                     String reason) {
        EventDeliveryRepository.DeliveryRow row = required(tenantId,
                deliveryId);
        if (reason == null || reason.isBlank()) {
            throw new ApiException(DELIVERY_STATE_CONFLICT, 422,
                    "Skipping a delivery requires a reason");
        }
        if (!repository.skip(tenantId, deliveryId, reason)) {
            throw new ApiException(DELIVERY_STATE_CONFLICT, 409,
                    "Delivery " + deliveryId + " is " + row.status()
                            + "; only PENDING or FAILED can be skipped");
        }
        LOG.info("Event delivery skip tenant={} delivery={} kind={}"
                + " actor={} reason={}", tenantId, deliveryId,
                row.consumerKind(), actorId, reason);
        audit(tenantId, "event.delivery.skip", actorId,
                deliveryId.toString(),
                "kind=" + row.consumerKind() + ";reason=" + reason);
    }

    private EventDeliveryRepository.DeliveryRow required(String tenantId,
                                                         UUID deliveryId) {
        return repository.findDelivery(tenantId, deliveryId)
                .orElseThrow(() -> new ApiException(DELIVERY_NOT_FOUND,
                        404, "Delivery not found"));
    }
}
