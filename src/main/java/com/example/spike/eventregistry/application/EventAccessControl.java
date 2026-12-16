package com.example.spike.eventregistry.application;

import java.util.Set;

import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.domain.EventDefaults;
import com.example.spike.eventregistry.domain.EventRegistryException;
import org.springframework.stereotype.Component;

/**
 * Permission checks for the Channel/Event API. Identity comes from the same
 * X-User/X-Tenant/X-Groups headers the other modules use (OIDC stand-in).
 * Event/mapping/runtime endpoints require access-events, channel endpoints
 * require access-channels; no identity headers at all means internal/system,
 * matching SlaAccessControl semantics.
 */
@Component
public class EventAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        public boolean isSystem() {
            return userId == null && tenantId == null && (groups == null || groups.isEmpty());
        }

        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank()
                    ? EventDefaults.DEFAULT_TENANT : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : Set.of(groupsHeader.split("\\s*,\\s*"));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    public void requireAccessEvents(Identity identity) {
        require(identity, EventDefaults.PERMISSION_ACCESS_EVENTS);
    }

    public void requireAccessChannels(Identity identity) {
        require(identity, EventDefaults.PERMISSION_ACCESS_CHANNELS);
    }

    private void require(Identity identity, String permission) {
        if (identity.isSystem() || identity.groups().contains(permission)) {
            return;
        }
        throw new EventRegistryException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + permission + " is required");
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
