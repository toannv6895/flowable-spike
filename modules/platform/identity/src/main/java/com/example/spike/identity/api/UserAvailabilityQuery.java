package com.example.spike.identity.api;

import java.time.Instant;
import java.util.List;

/**
 * Out-of-office availability rows for org routing (step 6a contract;
 * implementation stays inside identity). Rows are returned in
 * startsAt order; the routing caller applies the active/auto-delegate
 * and time-window predicates exactly as before.
 */
public interface UserAvailabilityQuery {

    record Availability(Boolean active, Boolean autoDelegate,
                        String delegateUserId, Instant startsAt,
                        Instant endsAt) {
    }

    List<Availability> availabilities(String tenantId, String userId,
                                      Instant from, Instant to);
}
