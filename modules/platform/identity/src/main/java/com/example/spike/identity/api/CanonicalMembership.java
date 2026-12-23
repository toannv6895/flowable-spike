package com.example.spike.identity.api;

import java.util.List;
import java.util.Set;

/**
 * Read side of the canonical user/group/role read-model (step 6a
 * contract; implementation stays inside identity). Work candidate
 * matching, session groups and deploy validation union these
 * memberships with token/session claims, so an IdP group change takes
 * effect after one sync cycle without re-login.
 */
public interface CanonicalMembership {

    String KIND_GROUP = "GROUP";
    String KIND_ROLE = "ROLE";

    /** Active canonical group/role definition view. */
    record GroupView(String kind, String groupKey, String displayName,
                     String source, boolean active) {
    }

    Set<String> groupsForUser(String tenantId, String userId);

    Set<String> rolesForUser(String tenantId, String userId);

    /** Groups + roles: the effective authority set for a user. */
    Set<String> authoritiesForUser(String tenantId, String userId);

    List<String> membersOf(String tenantId, String kind, String groupKey);

    /** Active canonical group/role definition, or null. */
    GroupView findGroup(String tenantId, String kind, String groupKey);

    /** All active canonical group/role definitions of the tenant. */
    List<GroupView> listGroups(String tenantId);

    boolean groupExists(String tenantId, String groupKey);
}
