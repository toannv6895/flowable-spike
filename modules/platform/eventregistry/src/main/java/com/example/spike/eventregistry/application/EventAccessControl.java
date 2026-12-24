package com.example.spike.eventregistry.application;

import java.util.Set;

import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.api.EventDefaults;
import com.example.spike.eventregistry.api.EventRegistryException;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Permission checks for the Channel/Event API. Identity must be an
 * authenticated principal bridged by the security layer (F-G5-01,
 * gd5-design.md §6); raw X-User/X-Tenant/X-Groups headers are a
 * dev-profile stand-in only. Event/mapping/runtime endpoints require
 * access-events, channel endpoints require access-channels. An empty
 * identity or missing tenant is never internal/system and never
 * falls back to a default tenant (P0 DL-P0-03): it gets 403.
 */
@Component
public class EventAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        /** Header-derived identity is never system (P0 DL-P0-03/04). */
        public boolean isSystem() {
            return false;
        }

        /** No default-tenant fallback: missing tenant is rejected. */
        public String effectiveTenant() {
            if (tenantId == null || tenantId.isBlank()) {
                throw new EventRegistryException(ErrorCodes.FORBIDDEN, 403,
                        "Authenticated tenant is required");
            }
            return tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        HeaderIdentity parsed = HeaderIdentity.parse(user, tenant,
                groupsHeader, HeaderIdentity.Policy.LEGACY_SET_OF);
        if (parsed.userId() == null || parsed.userId().isBlank()
                || parsed.tenantId() == null
                || parsed.tenantId().isBlank()) {
            throw new EventRegistryException(ErrorCodes.FORBIDDEN, 403,
                    "Authenticated user and tenant are required");
        }
        return new Identity(parsed.userId(), parsed.tenantId(),
                parsed.groups());
    }

    public void requireAccessEvents(Identity identity) {
        require(identity, EventDefaults.PERMISSION_ACCESS_EVENTS);
    }

    public void requireAccessChannels(Identity identity) {
        require(identity, EventDefaults.PERMISSION_ACCESS_CHANNELS);
    }

    private void require(Identity identity, String permission) {
        if (identity.groups() != null && identity.groups().contains(permission)) {
            return;
        }
        throw new EventRegistryException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + permission + " is required");
    }

}
