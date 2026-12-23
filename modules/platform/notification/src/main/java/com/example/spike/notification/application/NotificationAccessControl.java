package com.example.spike.notification.application;

import java.util.Set;

import com.example.spike.notification.api.NotificationException;
import com.example.spike.notification.domain.ErrorCodes;
import com.example.spike.notification.domain.NotificationDefaults;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Identity resolution for the Notification API from the same
 * X-User/X-Tenant/X-Groups headers the other modules use (OIDC stand-in).
 * There is no dedicated notification permission yet: any declared user
 * may read its own tenant's queue, but a caller with no declared user
 * is never an internal/system dev caller (P0 DL-P0-03/11) and is
 * rejected 403 {@code NOTIFICATION_FORBIDDEN} on every non-public
 * endpoint. Tenant isolation is enforced on every lookup. The
 * approval-link action/status endpoints are public by design (the
 * token is the credential) and do not use this gate.
 */
@Component
public class NotificationAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank()
                    ? NotificationDefaults.DEFAULT_TENANT : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        HeaderIdentity parsed = HeaderIdentity.parse(user, tenant,
                groupsHeader, HeaderIdentity.Policy.LEGACY_SET_OF);
        return new Identity(parsed.userId(), parsed.tenantId(),
                parsed.groups());
    }

    /** Non-public endpoints require a declared user (P0 DL-P0-11). */
    public void requireDeclaredUser(Identity identity) {
        if (identity.userId() == null || identity.userId().isBlank()) {
            throw new NotificationException(ErrorCodes.FORBIDDEN, 403,
                    "A declared user is required");
        }
    }

}
