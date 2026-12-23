package com.example.spike.audit.application;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.audit.api.AuditDefaults;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.AuditOutboxEntity;
import com.example.spike.audit.infrastructure.QuickwitConstants;

/**
 * Hub status view of the audit index: configuration switches,
 * Quickwit reachability/latency, published doc count (whole index —
 * Quickwit has no per-tenant count; the number is operational, not
 * tenant data), and the caller's tenant outbox backlog. The base URL
 * and any credential are never exposed.
 */
@Service
public class AuditIndexStatusService {

    private final QuickwitProperties properties;
    private final QuickwitClient client;
    private final AuditOutboxRepository outboxRepository;

    public AuditIndexStatusService(QuickwitProperties properties,
                                   QuickwitClient client,
                                   AuditOutboxRepository outboxRepository) {
        this.properties = properties;
        this.client = client;
        this.outboxRepository = outboxRepository;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> status(String tenantId) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("enabled", properties.isEnabled());
        status.put("captureEnabled", properties.isCaptureEnabled());
        status.put("relayEnabled", properties.isRelayEnabled());
        // UI disables the rebuild button on this instead of
        // offering a queue nothing drains (wave1b runtime-3).
        status.put("rebuildAvailable", properties.isEnabled()
                && properties.isRelayEnabled());

        boolean reachable = false;
        Long latencyMs = null;
        Long indexDocCount = null;
        if (properties.isEnabled()) {
            long started = System.nanoTime();
            reachable = client.health();
            latencyMs = Duration.ofNanos(System.nanoTime() - started)
                    .toMillis();
            if (reachable) {
                try {
                    long count = client.describeDocCount();
                    indexDocCount = count < 0 ? null : count;
                } catch (RuntimeException e) {
                    indexDocCount = null;
                }
            }
        }
        status.put("reachable", reachable);
        status.put("latencyMs", latencyMs);
        status.put("indexDocCount", indexDocCount);

        Map<String, Object> outbox = new LinkedHashMap<>();
        outbox.put("pending", outboxRepository.countByTenantIdAndStatus(
                tenant, QuickwitConstants.PENDING));
        outbox.put("sending", outboxRepository.countByTenantIdAndStatus(
                tenant, QuickwitConstants.SENDING));
        outbox.put("failed", outboxRepository.countByTenantIdAndStatus(
                tenant, QuickwitConstants.FAILED));
        Instant oldestPending = outboxRepository
                .findFirstByTenantIdAndStatusOrderByCreatedAtAsc(
                        tenant, QuickwitConstants.PENDING)
                .map(AuditOutboxEntity::getCreatedAt).orElse(null);
        Instant lastSent = outboxRepository
                .findFirstByTenantIdAndStatusOrderBySentAtDesc(
                        tenant, QuickwitConstants.SENT)
                .map(AuditOutboxEntity::getSentAt).orElse(null);
        outbox.put("oldestPendingAt",
                oldestPending == null ? null : oldestPending.toString());
        outbox.put("lastSentAt",
                lastSent == null ? null : lastSent.toString());
        outbox.put("lagSeconds", oldestPending == null ? 0
                : Math.max(0, Duration.between(oldestPending,
                        Instant.now()).getSeconds()));
        status.put("outbox", outbox);
        return status;
    }
}
