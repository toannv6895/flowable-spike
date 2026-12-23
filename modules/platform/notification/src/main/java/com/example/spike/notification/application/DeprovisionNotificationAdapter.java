package com.example.spike.notification.application;

import java.util.List;

import com.example.spike.identity.api.DeprovisionNotificationPort;
import com.example.spike.notification.api.NotificationDelivery;
import org.springframework.stereotype.Component;

/**
 * Adapter for identity's {@link DeprovisionNotificationPort}
 * (step 8a, cluster A): pure synchronous delegation to
 * {@link NotificationDelivery#enqueueRendered} with the exact
 * argument tuple identity passed before the port existed
 * (cc {@code List.of()}, bodyType null, source
 * {@code "identity-deprovision"}, case/process instance null).
 * No catch, no retry, no transaction annotation of its own —
 * the delegate's attributes and failure behaviour apply, and a
 * {@link RuntimeException} propagates to identity's existing
 * catch that reports 0 notified.
 */
@Component
public class DeprovisionNotificationAdapter
        implements DeprovisionNotificationPort {

    private final NotificationDelivery notifications;

    public DeprovisionNotificationAdapter(
            NotificationDelivery notifications) {
        this.notifications = notifications;
    }

    @Override
    public void enqueue(String tenantId, List<String> to,
                        String subject, String body) {
        notifications.enqueueRendered(tenantId, to, List.of(),
                subject, body, null, "identity-deprovision",
                null, null);
    }
}
