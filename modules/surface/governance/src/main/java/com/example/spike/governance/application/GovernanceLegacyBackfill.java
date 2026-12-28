package com.example.spike.governance.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Legacy-owner reconciler (2026-12-23, governance fail-open
 * closure): apps created before explicit owner bootstrap existed
 * have no assignment and, under the fail-closed rule, would be
 * reachable only by global admins. At startup (after seed
 * runners) every app with no assignment is seeded an explicit
 * owner-admin assignment for the configured subject
 * ({@code spike.governance.legacy-app-owner}, default
 * {@code group:admin} — global admins already hold full access,
 * so the default grants nobody new rights; it only turns
 * "unconfigured = everyone" into "unconfigured = admin-held
 * until a real owner is assigned"). Each seed is audited
 * ({@code app.bootstrap.legacy-seed}, actor system).
 *
 * <p>Idempotent: apps with any assignment are untouched, so
 * running at every boot is safe and also backstops apps created
 * outside the API (direct DB, restore) or a crash between app
 * create and bootstrap. Disable with
 * {@code spike.governance.legacy-backfill.enabled=false}; apps
 * then stay fail-closed, never fail-open.
 */
@Component
public class GovernanceLegacyBackfill {

    private static final Logger LOG =
            LoggerFactory.getLogger(GovernanceLegacyBackfill.class);

    private final GovernanceService governance;
    private final boolean enabled;
    private final String legacyOwner;

    public GovernanceLegacyBackfill(
            GovernanceService governance,
            @Value("${spike.governance.legacy-backfill.enabled:true}")
            boolean enabled,
            @Value("${spike.governance.legacy-app-owner:group:admin}")
            String legacyOwner) {
        this.governance = governance;
        this.enabled = enabled;
        this.legacyOwner = legacyOwner;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        try {
            reconcile();
        } catch (RuntimeException failure) {
            // Never block startup on the reconciler: unseeded apps
            // stay fail-closed (global admin can still assign an
            // owner), and the next boot retries.
            LOG.warn("Governance legacy-owner backfill failed: {}",
                    failure.getMessage());
        }
    }

    /**
     * Seeds every unassigned app once. Returns how many apps this
     * call seeded (0 when disabled, misconfigured, or already
     * seeded).
     */
    public int reconcile() {
        if (!enabled) {
            LOG.info("Governance legacy-owner backfill disabled");
            return 0;
        }
        String[] owner = parseOwner(legacyOwner);
        if (owner == null) {
            LOG.error("Governance legacy-app-owner '{}' is not a "
                    + "valid user:<key>/group:<key> subject; "
                    + "backfill skipped, unassigned apps stay "
                    + "fail-closed", legacyOwner);
            return 0;
        }
        int seeded = 0;
        int scanned = 0;
        // var: no design import here (arch ratchet counts it);
        // the ref type stays behind GovernanceService.
        for (var app : governance.appRefs()) {
            scanned++;
            try {
                if (governance.seedLegacyOwner(app.tenantId(),
                        app.workspaceKey(), app.appKey(), owner[0],
                        owner[1])) {
                    seeded++;
                }
                // QA28-F-2 + SEC-3: default-workspace apps also
                // get explicit designer/viewer group assignments
                // so non-admin design/modeling/forms actors can
                // enter the app — seeded once per app behind a
                // gov_designer_seed marker, so an admin deleting
                // them opts out durably across restarts.
                governance.seedDesignerAssignments(app.tenantId(),
                        app.workspaceKey(), app.appKey());
            } catch (RuntimeException failure) {
                // Cross-node race (another node seeded first) is
                // success; anything else is logged per app and the
                // app stays fail-closed until the next boot.
                boolean ownerExists;
                try {
                    ownerExists = governance.hasAnyAssignment(
                            app.tenantId(), app.workspaceKey(),
                            app.appKey());
                } catch (RuntimeException checkFailure) {
                    ownerExists = false;
                }
                if (!ownerExists) {
                    LOG.warn("Governance legacy-owner seed failed "
                            + "for tenant={} workspace={} app={}: {}",
                            app.tenantId(), app.workspaceKey(),
                            app.appKey(), failure.getMessage());
                }
            }
        }
        LOG.info("Governance legacy-owner backfill: scanned={} "
                + "seeded={} owner={}:{}", scanned, seeded, owner[0],
                owner[1]);
        return seeded;
    }

    /**
     * Parses {@code user:<key>} / {@code group:<key>}. Rejects
     * blank keys and dangerous subjects that would match callers
     * with no real identity (system, the OIDC no-groups sentinel,
     * wildcards) — seeding those would reopen the fail-open hole
     * under a new name.
     */
    static String[] parseOwner(String configured) {
        if (configured == null) {
            return null;
        }
        String value = configured.trim();
        int colon = value.indexOf(':');
        if (colon <= 0 || colon == value.length() - 1) {
            return null;
        }
        String type = value.substring(0, colon).trim();
        String key = value.substring(colon + 1).trim();
        if (!"user".equals(type) && !"group".equals(type)) {
            return null;
        }
        if (key.isBlank() || "system".equals(key)
                || "__oidc_no_groups__".equals(key)
                || "*".equals(key)) {
            return null;
        }
        return new String[] {type, key};
    }
}
