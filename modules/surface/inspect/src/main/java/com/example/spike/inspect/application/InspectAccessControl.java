package com.example.spike.inspect.application;

import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Inspect gate [own-decision, INS-06]: read needs access-inspect,
 * access-design or admin. Like Hub there is no empty-identity
 * system bypass: Inspect exposes every instance's variables, so an
 * unauthenticated dev-header call is 403.
 *
 * <p>Writes are fail-closed on two independent conditions, both
 * required (architect 2026-12-23, lat 4):
 * <ol>
 *   <li>environment switch {@code spike.inspect.write-enabled},
 *       code default {@code false}. The app turns it on only in the
 *       dev profile (the default profile used by local H2 dev/test,
 *       so existing tests keep working unchanged); under the
 *       postgres/production profile it stays off unless the operator
 *       explicitly sets INSPECT_WRITE_ENABLED=true. Inspect is a
 *       debug surface the vendor docs say is not for production
 *       [docs], so production must opt in, never opt out.</li>
 *   <li>caller permission access-inspect or admin; access-design
 *       alone is read-only and can no longer mutate variables,
 *       trigger events or run tests on live instances.</li>
 * </ol>
 * Evaluate stays on the read gate (read-only allowlist), but
 * sensitive variables are masked in detail and are not addressable
 * from evaluate either, so read access cannot exfiltrate them.
 */
@Component
public class InspectAccessControl {

    private final HeaderAccessService accessControl;
    private final boolean writeEnabled;

    public InspectAccessControl(HeaderAccessService accessControl,
            @Value("${" + InspectConstants.WRITE_ENABLED_PROPERTY
                    + ":false}") boolean writeEnabled) {
        this.accessControl = accessControl;
        this.writeEnabled = writeEnabled;
    }

    /** Read gate: access-inspect, access-design or admin. */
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

    /**
     * Write gate: read gate first (same 403 for no-access callers),
     * then the environment switch, then write permission. The
     * switch is checked before permission so a disabled environment
     * answers identically for every read-authorized caller.
     */
    public HeaderAccessService.Identity requireWrite(String user,
            String tenant, String groups) {
        var identity = require(user, tenant, groups);
        if (!writeEnabled) {
            throw InspectException.writeDisabled();
        }
        boolean allowed = identity.groups().stream()
                .anyMatch(InspectConstants.WRITE_PERMISSIONS::contains);
        if (!allowed) {
            throw InspectException.writeForbidden();
        }
        return identity;
    }

    /** Whether mutating Inspect verbs are enabled in this env. */
    public boolean writeEnabled() {
        return writeEnabled;
    }
}
