package com.example.spike.identity.api;

import java.util.List;

/**
 * Canonical group/role member user ids in repository order (step 6a
 * contract replacing direct GroupMemberRepository reads outside
 * identity; no distinct/sort is applied, exactly as the repository
 * read it replaces).
 */
public interface GroupMembers {

    String KIND_GROUP = CanonicalMembership.KIND_GROUP;
    String KIND_ROLE = CanonicalMembership.KIND_ROLE;

    List<String> members(String tenantId, String kind, String groupKey);
}
