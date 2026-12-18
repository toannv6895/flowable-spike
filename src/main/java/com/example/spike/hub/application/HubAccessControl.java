package com.example.spike.hub.application;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.domain.HubException;
import org.springframework.stereotype.Component;

/**
 * Hub gate: every {@code /api/hub/**} call needs {@code access-hub} or
 * {@code admin} in the caller's groups. Unlike the Work/Form modules
 * there is deliberately no empty-identity system bypass here
 * [own-decision]: Hub is an operator surface with destructive actions,
 * so an unauthenticated dev-header call is 403, not system.
 * {@code access-hub} does not widen Identity admin writes; that gate
 * stays {@code admin|access-identity-admin}.
 */
@Component
public class HubAccessControl {

    private final FormAccessControl accessControl;

    public HubAccessControl(FormAccessControl accessControl) {
        this.accessControl = accessControl;
    }

    public FormAccessControl.Identity require(String user, String tenant,
                                              String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        boolean allowed = identity.groups().stream()
                .anyMatch(HubConstants.PERMISSIONS::contains);
        if (!allowed) {
            throw HubException.forbidden();
        }
        return identity;
    }
}
