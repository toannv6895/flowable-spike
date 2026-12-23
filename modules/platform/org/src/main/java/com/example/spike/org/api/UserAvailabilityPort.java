package com.example.spike.org.api;

import java.time.Instant;
import java.util.List;

/**
 * Driven port for out-of-office availability rows org routing needs
 * (step 8a-3, design section 2.1 #8: cuts the org -&gt; identity
 * edge). The adapter lives in identity and delegates to its
 * availability query; rows come back in startsAt order and the
 * routing caller applies the active/auto-delegate and time-window
 * predicates exactly as before. The setter in org routing stays
 * optional: with no adapter bean, delegation falls back to delegate
 * rules only.
 */
public interface UserAvailabilityPort {

    record Availability(Boolean active, Boolean autoDelegate,
                        String delegateUserId, Instant startsAt,
                        Instant endsAt) {
    }

    List<Availability> availabilities(String tenantId, String userId,
                                      Instant from, Instant to);
}
