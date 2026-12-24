package com.example.spike.eventregistry.relay;

import java.time.Instant;
import java.util.UUID;

/**
 * One claimed delivery handed to a {@link EventDeliveryHandler}: the
 * frozen envelope from {@code event_outbox} (design 01 section 1) plus
 * delivery bookkeeping. {@code eventId} is stable across every
 * redelivery/replay and is the consumer dedup key; {@code attempt} is
 * the claim count including this claim (QA F2: attempts burn at claim
 * time, so a handler that kills the JVM still consumes an attempt).
 */
public record DeliveryContext(
        UUID deliveryId,
        UUID eventId,
        String tenantId,
        String consumerKey,
        String consumerKind,
        String eventType,
        int schemaVersion,
        String aggregateTypeKey,
        UUID aggregateId,
        Long aggregateVersion,
        UUID executionId,
        UUID causationId,
        UUID correlationId,
        int depth,
        String actorId,
        String actorSource,
        String payloadJson,
        String payloadHash,
        Instant occurredAt,
        int attempt) {
}
