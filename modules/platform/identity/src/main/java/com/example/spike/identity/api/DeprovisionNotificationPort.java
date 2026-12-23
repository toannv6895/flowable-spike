package com.example.spike.identity.api;

import java.util.List;

/**
 * Synchronous deprovision-notification port (step 8a, cluster A):
 * identity asks for one rendered email to be enqueued without
 * depending on the notification module, which keeps owning the
 * queue. The adapter in notification delegates to
 * {@code NotificationDelivery.enqueueRendered} with exactly the
 * arguments identity used before the port existed (cc empty,
 * bodyType null, source {@code "identity-deprovision"}, no
 * case/process instance).
 *
 * <p>Semantics are deliberately unchanged and synchronous: the
 * call returns only after the enqueue attempt, a
 * {@link RuntimeException} from the queue propagates to the
 * caller (identity catches it and reports 0 notified), and the
 * notified count stays the caller's {@code emails.size()} on
 * success. No event/outbox: that would change the enqueue
 * timing and the returned count. Identity injects this port via
 * {@code ObjectProvider}, so an absent bean still means
 * "notify nobody", exactly as before.
 */
public interface DeprovisionNotificationPort {

    void enqueue(String tenantId, List<String> to, String subject,
                 String body);
}
