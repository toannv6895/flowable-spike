package com.example.spike.sla.application;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.api.SlaException;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Permission checks for the SLA API. Identity comes from the same headers the
 * other modules use (X-User/X-Tenant/X-Groups standing in for OIDC).
 * Management endpoints require the access-slas permission, carried as a group
 * named "access-slas". An empty identity is never internal/system
 * (P0 DL-P0-03): it gets exactly the 403 a declared caller without the
 * permission gets. In-process system callers (timer/scheduler) do not
 * pass through this HTTP gate.
 */
@Component
public class SlaAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        /** Header-derived identity is never system (P0 DL-P0-03/04). */
        public boolean isSystem() {
            return false;
        }

        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        HeaderIdentity parsed = HeaderIdentity.parse(user, tenant,
                groupsHeader, HeaderIdentity.Policy.LEGACY_SET_OF);
        // RBAC allow (sla:sla:*) bổ sung group access-slas qua
        // request attribute của interceptor; hợp nhất tại đây để
        // cổng module nhận diện như group legacy.
        return new Identity(parsed.userId(), parsed.tenantId(),
                HeaderIdentity.augmentedGroups(parsed.groups()));
    }

    public void requireAccessSlas(Identity identity) {
        if (identity.groups() != null
                && identity.groups().contains(SlaDefaults.PERMISSION_ACCESS_SLAS)) {
            return;
        }
        throw new SlaException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + SlaDefaults.PERMISSION_ACCESS_SLAS + " is required");
    }

    /**
     * Canonical principal for separation-of-duties comparisons
     * (F-5-12): the one place in this module that decides whether two
     * actor strings are the same person, so no call site compares raw
     * header strings again.
     *
     * <p>Interim defensive canonicalisation while identity is still a
     * header stand-in and no IdP-issued stable subject exists: strip
     * surrounding whitespace, NFC-normalise (an NFD spelling of the
     * same name is the same principal), then case-fold with
     * {@link Locale#ROOT} plus the {@code ß -> ss} fold that plain
     * lower-casing misses. A missing/blank actor is the system
     * principal, the same value the controllers record for a call
     * with no user header, so system can never approve its own
     * request by omitting the header. The stored audit strings are
     * never rewritten; canonicalisation applies only at comparison
     * points. When a real IdP subject lands, this function is the
     * single seam to replace with that subject.
     *
     * <p>Accepted cost, by design: if a future IdP treats user ids as
     * case-sensitive, two distinct users differing only by case,
     * surrounding whitespace or Unicode composition are treated as
     * one principal here and the second is refused as approver
     * (fail-closed for SoD) rather than letting a case variant
     * self-approve.
     */
    public static String canonicalPrincipal(String actor) {
        if (actor == null || actor.isBlank()) {
            return SlaDefaults.SYSTEM_ACTOR;
        }
        String folded = Normalizer.normalize(actor.strip(),
                        Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT)
                .replace("ß", "ss");
        return folded.isEmpty() ? SlaDefaults.SYSTEM_ACTOR : folded;
    }

    /** True when both actor strings denote the same principal. */
    public static boolean samePrincipal(String first, String second) {
        return canonicalPrincipal(first)
                .equals(canonicalPrincipal(second));
    }

}
