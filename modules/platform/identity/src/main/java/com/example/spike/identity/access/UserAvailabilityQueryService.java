package com.example.spike.identity.access;

import java.time.Instant;
import java.util.List;

import com.example.spike.identity.api.UserAvailabilityQuery;
import org.springframework.stereotype.Service;

/**
 * {@link UserAvailabilityQuery} implementation (step 6a). Returns the
 * user's availability rows in startsAt order, exactly the repository
 * read org routing performed before; window/active predicates stay
 * with the routing caller.
 */
@Service
public class UserAvailabilityQueryService implements UserAvailabilityQuery {

    private final UserAvailabilityRepository availability;

    public UserAvailabilityQueryService(
            UserAvailabilityRepository availability) {
        this.availability = availability;
    }

    @Override
    public List<Availability> availabilities(String tenantId, String userId,
                                             Instant from, Instant to) {
        return availability
                .findByTenantIdAndUserIdOrderByStartsAtAsc(tenantId, userId)
                .stream()
                .map(a -> new Availability(a.getActive(),
                        a.getAutoDelegate(), a.getDelegateUserId(),
                        a.getStartsAt(), a.getEndsAt()))
                .toList();
    }
}
