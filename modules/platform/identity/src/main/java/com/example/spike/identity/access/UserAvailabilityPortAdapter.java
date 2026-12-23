package com.example.spike.identity.access;

import java.time.Instant;
import java.util.List;

import com.example.spike.identity.api.UserAvailabilityQuery;
import com.example.spike.org.api.UserAvailabilityPort;
import org.springframework.stereotype.Component;

/**
 * Adapter for org routing's {@link UserAvailabilityPort} (step 8a-3):
 * delegates to identity's own availability query and maps rows
 * field-for-field, so org routing sees exactly the rows, order and
 * predicates it saw through the direct identity contract before.
 */
@Component
public class UserAvailabilityPortAdapter implements UserAvailabilityPort {

    private final UserAvailabilityQuery query;

    public UserAvailabilityPortAdapter(UserAvailabilityQuery query) {
        this.query = query;
    }

    @Override
    public List<Availability> availabilities(String tenantId,
                                             String userId,
                                             Instant from, Instant to) {
        return query.availabilities(tenantId, userId, from, to).stream()
                .map(a -> new Availability(a.active(), a.autoDelegate(),
                        a.delegateUserId(), a.startsAt(), a.endsAt()))
                .toList();
    }
}
