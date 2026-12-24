package com.example.spike.hub.application;

import java.util.Collection;

import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.api.HubException;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub gate. Permission model [docs: Flowable Hub access control]:
 * a fine-grained capability is {@code hub:<area>:<type>:<action>}
 * (e.g. {@code hub:instance:work:terminate},
 * {@code hub:instance:housekeeping:execute},
 * {@code hub:permission:audit:read}); a {@code *} segment wildcards
 * that level ({@code hub:job:*}, {@code hub:*}). Granting any action
 * on an area/type also grants its {@code read} [docs]. Built-in
 * roles map onto the existing groups [own-decision]:
 * {@code access-hub}/{@code admin} = Cluster Operator (every Hub
 * action), {@code access-hub-readonly} = Cluster Reader (every Hub
 * read, no write). Fine-grained permissions ride in the caller's
 * groups (IdP group claim / identity admin), so a custom role is
 * just a group carrying the permission strings it needs — no flat
 * {@code access-hub} required.
 *
 * <p>Unlike the Work/Form modules there is deliberately no
 * empty-identity system bypass here: Hub is an operator surface
 * with destructive actions, so an unauthenticated dev-header call
 * is 403, not system. Hub permissions do not widen Identity admin
 * writes; that gate stays {@code admin|access-identity-admin}.
 */
@Component
public class HubAccessControl {

    /** Permission strings, docs-shaped (hub:area:type:action). */
    public static final String PERM_INSTANCE_READ =
            "hub:instance:work:read";
    public static final String PERM_JOB_READ = "hub:job:read";
    public static final String PERM_DEPLOYMENT_READ =
            "hub:deployment:read";
    public static final String PERM_CONTENT_READ = "hub:content:read";
    public static final String PERM_INDEX_READ = "hub:index:read";
    public static final String PERM_INDEX_REBUILD =
            "hub:index:rebuild";
    public static final String PERM_IDENTITY_READ =
            "hub:identity:read";
    public static final String PERM_AUDIT_READ =
            "hub:permission:audit:read";
    public static final String PERM_AUDIT_BACKFILL =
            "hub:audit:backfill";
    public static final String PERM_LOG_READ = "hub:log:read";
    public static final String PERM_HOUSEKEEPING_READ =
            "hub:instance:housekeeping:read";
    public static final String PERM_HOUSEKEEPING_UPDATE =
            "hub:instance:housekeeping:update";
    public static final String PERM_HOUSEKEEPING_EXECUTE =
            "hub:instance:housekeeping:execute";
    // Parity 2026-12-24 [docs areas, own-decision strings]: reader
    // reads every area below, operator writes tenant variables, a
    // custom role sees only the area/panel it was granted.
    public static final String PERM_TENANT_VARIABLE_READ =
            "hub:tenant-variable:read";
    public static final String PERM_TENANT_VARIABLE_WRITE =
            "hub:tenant-variable:write";
    public static final String PERM_INCIDENT_READ =
            "hub:incident:read";
    public static final String PERM_BATCH_READ = "hub:batch:read";
    public static final String PERM_SYSTEM_READ = "hub:system:read";

    /** hub:panel:<panel>:read; unknown panels map to a permission
     * nobody holds so only operator/reader reach the 404. */
    public static String panelRead(String panel) {
        return "hub:panel:" + actionToken(panel) + ":read";
    }

    /** Per-action permissions: hub:instance:work:<action> etc.
     * Unknown action tokens map to a permission nobody holds, so
     * only the operator reaches the service's own 400. */
    public static String instanceAction(String action) {
        return "hub:instance:work:" + actionToken(action);
    }

    public static String jobAction(String action) {
        return "hub:job:" + actionToken(action);
    }

    public static String definitionAction(String action) {
        return "hub:definition:" + actionToken(action);
    }

    private static String actionToken(String action) {
        return action != null && action.matches("[a-z][a-z-]*")
                ? action : "invalid";
    }

    private static final String PREFIX = "hub:";
    private static final String ACTION_READ = "read";
    private static final String WILDCARD = "*";

    private final HeaderAccessService accessControl;

    public HubAccessControl(HeaderAccessService accessControl) {
        this.accessControl = accessControl;
    }

    /** Operator or reader (Inspect and other flat surfaces keep
     * their pre-fine-grained gate; a single hub:* permission does
     * not widen them). */
    public HeaderAccessService.Identity require(String user, String tenant,
                                              String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!isOperator(identity) && !isReader(identity)) {
            throw HubException.forbidden();
        }
        return identity;
    }

    /** Any Hub access at all (overview counts): operator, reader,
     * or any fine-grained hub:* permission. */
    public HeaderAccessService.Identity requireAnyHub(String user,
                                                    String tenant,
                                                    String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        boolean allowed = isOperator(identity) || isReader(identity)
                || identity.groups().stream()
                        .anyMatch(HubAccessControl::isFineGrained);
        if (!allowed) {
            throw HubException.forbidden();
        }
        return identity;
    }

    /** Read gate for one area: operator/reader, the exact read
     * permission, a wildcard covering it, or any action on the same
     * area/type (granting an action grants View [docs]). */
    public HeaderAccessService.Identity require(String user, String tenant,
                                              String groups,
                                              String permission) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!canRead(identity.groups(), permission)) {
            throw HubException.forbidden();
        }
        return identity;
    }

    /** Write gate for one action: operator, or the exact/wildcard
     * fine-grained permission. The read-only role never writes. */
    public HeaderAccessService.Identity requireWrite(String user,
                                                   String tenant,
                                                   String groups,
                                                   String permission) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!canWrite(identity.groups(), permission)) {
            throw HubException.forbidden();
        }
        return identity;
    }

    /** Legacy flat write gate (operator only); prefer the
     * permission-scoped overload so custom roles can act. */
    public HeaderAccessService.Identity requireWrite(String user,
                                                   String tenant,
                                                   String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!isOperator(identity)) {
            throw HubException.forbidden();
        }
        return identity;
    }

    public static boolean canRead(Collection<String> groups, String permission) {
        if (groups.stream().anyMatch(HubConstants.PERMISSIONS::contains)
                || groups.contains(
                        HubConstants.PERMISSION_HUB_READONLY)) {
            return true;
        }
        return groups.stream().filter(HubAccessControl::isFineGrained)
                .anyMatch(granted -> covers(granted, permission)
                        || sameAreaType(granted, permission));
    }

    public static boolean canWrite(Collection<String> groups, String permission) {
        if (groups.stream().anyMatch(HubConstants.PERMISSIONS::contains)) {
            return true;
        }
        return groups.stream().filter(HubAccessControl::isFineGrained)
                .anyMatch(granted -> covers(granted, permission));
    }

    private static boolean isOperator(
            HeaderAccessService.Identity identity) {
        return identity.groups().stream()
                .anyMatch(HubConstants.PERMISSIONS::contains);
    }

    private static boolean isReader(
            HeaderAccessService.Identity identity) {
        return identity.groups().contains(
                HubConstants.PERMISSION_HUB_READONLY);
    }

    private static boolean isFineGrained(String group) {
        return group != null && group.startsWith(PREFIX)
                && group.length() > PREFIX.length();
    }

    /** granted covers required segment-wise; {@code *} wildcards a
     * level and a trailing {@code *} covers the rest. */
    private static boolean covers(String granted, String required) {
        String[] grant = granted.split(":");
        String[] need = required.split(":");
        for (int i = 0; i < need.length; i++) {
            if (i >= grant.length) {
                return false;
            }
            if (WILDCARD.equals(grant[i])) {
                // Trailing wildcard covers the remaining levels.
                if (i == grant.length - 1) {
                    return true;
                }
                continue;
            }
            if (!grant[i].equals(need[i])) {
                return false;
            }
        }
        return grant.length <= need.length
                || WILDCARD.equals(grant[need.length]);
    }

    /** Same area (and type when both carry one): any granted action
     * implies read of that area/type [docs]. */
    private static boolean sameAreaType(String granted, String required) {
        String[] grant = granted.split(":");
        String[] need = required.split(":");
        if (!ACTION_READ.equals(need[need.length - 1])) {
            return false;
        }
        // Compare every segment before the action; a wildcard
        // segment matches anything.
        for (int i = 0; i < need.length - 1; i++) {
            if (i >= grant.length) {
                return false;
            }
            if (!WILDCARD.equals(grant[i])
                    && !grant[i].equals(need[i])) {
                return false;
            }
        }
        return true;
    }
}
