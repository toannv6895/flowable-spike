package com.example.spike.inspect.application;

import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Inspect gate [own-decision]: access-inspect, access-design or
 * admin. Like Hub there is no empty-identity system bypass:
 * Inspect exposes every instance's variables and can mutate them,
 * so an unauthenticated dev-header call is 403.
 */
@Component
public class InspectAccessControl {

    private final HeaderAccessService accessControl;

    public InspectAccessControl(HeaderAccessService accessControl) {
        this.accessControl = accessControl;
    }

    public HeaderAccessService.Identity require(String user, String tenant,
                                              String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        boolean allowed = identity.groups().stream()
                .anyMatch(InspectConstants.PERMISSIONS::contains);
        if (!allowed) {
            throw InspectException.forbidden();
        }
        return identity;
    }
}
