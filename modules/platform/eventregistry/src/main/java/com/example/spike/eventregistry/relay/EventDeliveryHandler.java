package com.example.spike.eventregistry.relay;

/**
 * Consumer SPI for the GD4 relay: one handler per
 * {@code consumer_kind}. Delivery is at-least-once — the same
 * {@code eventId} can arrive again after a crash between handling and
 * marking SENT, after lease expiry, or on ops replay.
 *
 * <p>Dedup contract per kind (QA F8 — state where dedup lives, never
 * promise exactly-once the mechanism cannot prove):
 * <ul>
 *   <li>Internal DB-effect consumers (automation, projection) must run
 *       their effect through {@link EventInbox#processOnce} so the
 *       inbox row commits in the same transaction as the effect:
 *       exactly-once effect, redelivery is a no-op.</li>
 *   <li>Event Registry delivery passes {@code dedupKey = eventId} and
 *       is inbox-wrapped, but the engine/external hop is outside the
 *       inbox transaction: at-least-once to the engine/receiver, which
 *       must dedup on {@code eventId}. This is declared, not hidden.</li>
 *   <li>External calls never retry blindly from the relay; their
 *       journal/UNKNOWN protocol owns resend decisions (design 03).</li>
 * </ul>
 *
 * <p>Handlers must finish well within the relay lease (default 60s);
 * a handler that outlives its lease may run concurrently with its own
 * redelivery, which the dedup contract above must absorb.
 */
public interface EventDeliveryHandler {

    /** The {@code consumer_kind} this handler serves. */
    String consumerKind();

    /**
     * Handle one delivery. Return normally on success (including
     * "already processed" dedup hits); throw
     * {@link DeliveryFailure.Transient} or
     * {@link DeliveryFailure.Permanent} to classify failure.
     */
    void handle(DeliveryContext delivery);
}
