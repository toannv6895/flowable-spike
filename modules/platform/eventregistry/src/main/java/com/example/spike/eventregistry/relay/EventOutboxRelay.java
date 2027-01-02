package com.example.spike.eventregistry.relay;

import com.example.spike.kernel.concurrent.BoundedExecutors;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * At-least-once relay from {@code event_outbox}/{@code event_delivery}
 * to registered consumers (design 02 section 3; QA F1/F2/F8/F17).
 *
 * <p>Intent rows are written in the source transaction by the write
 * gate, so killing the process between commit and relay loses
 * nothing: any relay instance claims the pending deliveries after
 * restart. Killing it after a handler ran but before SENT is marked
 * causes a redelivery with the same {@code eventId}; consumers dedup
 * through {@link EventInbox} (internal effects) or the receiver-side
 * dedup key (Event Registry/external), per the F8 contract on
 * {@link EventDeliveryHandler}.
 *
 * <p>Many instances may run concurrently — claiming is one
 * SKIP LOCKED statement, no leader election. In-process, one
 * single-thread executor keeps passes from overlapping.
 */
@Component
public class EventOutboxRelay {

    private static final Logger LOG =
            LoggerFactory.getLogger(EventOutboxRelay.class);
    /** Drain rounds per pass, so per-aggregate chains progress. */
    static final int MAX_DRAIN_ROUNDS = 20;

    private final EventRelayProperties properties;
    private final EventDeliveryRepository repository;
    private final Map<String, EventDeliveryHandler> handlers;
    private final ExecutorService executor =
            BoundedExecutors.single("event-outbox-relay", 1024);
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicLong sentTotal = new AtomicLong();
    private final AtomicLong failedTotal = new AtomicLong();
    private final AtomicLong reclaimedTotal = new AtomicLong();
    private final AtomicLong crashLoopedTotal = new AtomicLong();

    public EventOutboxRelay(EventRelayProperties properties,
                            EventDeliveryRepository repository,
                            List<EventDeliveryHandler> handlers) {
        this.properties = properties;
        this.repository = repository;
        this.handlers = handlers.stream().collect(Collectors.toMap(
                EventDeliveryHandler::consumerKind, Function.identity()));
    }

    @Scheduled(fixedDelayString = "${spike.event-relay.poll-ms:1000}")
    public void trigger() {
        if (!properties.isEnabled()
                || !running.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                runOnce();
            } catch (RuntimeException e) {
                LOG.warn("Event outbox relay pass failed: {}",
                        e.getMessage());
            } finally {
                running.set(false);
            }
        });
    }

    /**
     * One relay pass: reclaim expired leases, then claim/dispatch
     * rounds until nothing is due or the drain cap hits. Also called
     * directly by tests and the kill/restart harness.
     *
     * @return number of deliveries marked SENT in this pass
     */
    public int runOnce() {
        EventDeliveryRepository.ReclaimResult reclaim =
                repository.reclaimExpiredLeases(
                        properties.getMaxAttempts());
        reclaimedTotal.addAndGet(reclaim.requeued());
        crashLoopedTotal.addAndGet(reclaim.crashLooped());
        if (reclaim.crashLooped() > 0) {
            LOG.warn("Event relay: {} deliver(ies) crash-looped into"
                    + " FAILED after {} attempts",
                    reclaim.crashLooped(), properties.getMaxAttempts());
        }
        int sent = 0;
        for (int round = 0; round < MAX_DRAIN_ROUNDS; round++) {
            List<DeliveryContext> claimed = repository.claimBatch(
                    properties.getInstanceId(),
                    Math.max(1, properties.getBatchSize()),
                    Math.max(1, properties.getLeaseSeconds()));
            if (claimed.isEmpty()) {
                break;
            }
            for (DeliveryContext delivery : claimed) {
                if (dispatch(delivery)) {
                    sent++;
                }
            }
        }
        return sent;
    }

    /** @return true when the delivery was marked SENT by this relay. */
    private boolean dispatch(DeliveryContext delivery) {
        EventDeliveryHandler handler = handlers.get(delivery.consumerKind());
        if (handler == null) {
            // No consumer registered for this kind: DLQ loudly, never
            // silently drop or spin. Ops replay after deploying one.
            boolean marked = repository.markFailed(delivery.deliveryId(),
                    properties.getInstanceId(),
                    "no handler registered for consumer kind "
                            + delivery.consumerKind());
            if (marked) {
                failedTotal.incrementAndGet();
            }
            return false;
        }
        try {
            handler.handle(delivery);
        } catch (DeliveryFailure.Permanent e) {
            if (repository.markFailed(delivery.deliveryId(),
                    properties.getInstanceId(), e.getMessage())) {
                failedTotal.incrementAndGet();
            }
            return false;
        } catch (RuntimeException e) {
            // Transient (declared or unclassified): backoff, or DLQ
            // when the claim-burned attempts are exhausted (F2).
            boolean exhausted =
                    delivery.attempt() >= properties.getMaxAttempts();
            boolean marked = repository.reschedule(delivery.deliveryId(),
                    properties.getInstanceId(), exhausted,
                    backoffSeconds(delivery.attempt(),
                            properties.getBackoffBaseSeconds(),
                            properties.getBackoffCapSeconds()),
                    e.getMessage());
            if (marked && exhausted) {
                failedTotal.incrementAndGet();
            }
            return false;
        }
        boolean marked = repository.markSent(delivery.deliveryId(),
                properties.getInstanceId());
        if (marked) {
            sentTotal.incrementAndGet();
        } else {
            // Lease lost while handling: the new owner redelivers;
            // consumer dedup on eventId absorbs the duplicate (F8).
            LOG.warn("Event relay lost lease for delivery {} event {}"
                    + " after handling; redelivery will dedup",
                    delivery.deliveryId(), delivery.eventId());
        }
        return marked;
    }

    /**
     * Exponential backoff with jitter: base, 2*base, 4*base, ...
     * capped, plus up to +20% jitter so a recovering consumer is not
     * hit by a synchronised retry wave.
     */
    static long backoffSeconds(int attempt, long baseSeconds,
                               long capSeconds) {
        long seconds = baseSeconds << Math.min(Math.max(attempt - 1, 0), 10);
        seconds = Math.min(seconds, capSeconds);
        long jitter = (long) (seconds * 0.2
                * ThreadLocalRandom.current().nextDouble());
        return seconds + jitter;
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    public long sentTotal() {
        return sentTotal.get();
    }

    public long failedTotal() {
        return failedTotal.get();
    }

    /** Ops snapshot: counters plus live queue shape. */
    public Map<String, Object> metrics() {
        return Map.of(
                "instanceId", properties.getInstanceId(),
                "sentTotal", sentTotal.get(),
                "failedTotal", failedTotal.get(),
                "reclaimedTotal", reclaimedTotal.get(),
                "crashLoopedTotal", crashLoopedTotal.get(),
                "byStatus", repository.countByStatus(),
                "oldestPendingAgeSeconds",
                repository.oldestPendingAgeSeconds());
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
