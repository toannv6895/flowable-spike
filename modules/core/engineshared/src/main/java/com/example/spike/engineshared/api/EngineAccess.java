package com.example.spike.engineshared.api;

import java.util.Set;

/**
 * Identity resolution and permission gate of the engine-definition
 * core (step 7b inbound closure, contract freeze). Home is
 * {@code engineshared.api} since the step 7d physical split.
 *
 * <p>Semantics are exactly the former {@code ModelingAccessControl}:
 * the read, case-read and write gates use the permission sets named
 * by the {@link EngineDefaults} constants (admin passes every gate).
 * No groups grants nothing. Deny throws {@link EngineException}
 * 403 with the frozen message; the two empty-identity gate families
 * elsewhere in the system are not affected by this contract.
 */
public interface EngineAccess {

    record Identity(String userId, String tenantId, Set<String> groups) {
        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank()
                    ? EngineDefaults.DEFAULT_TENANT : tenantId;
        }

        /** Caller for ownership checks (e.g. edit locks): no X-User means 'system'. */
        public String effectiveUser() {
            return userId == null || userId.isBlank()
                    ? EngineDefaults.SYSTEM_USER : userId;
        }

        /**
         * Header-derived identity is never dev/system (P0 DL-P0-03/04):
         * no groups grants nothing and bypasses nothing. Kept returning
         * {@code false} for signature compatibility (step 7 contract
         * freeze, semantics changed by the P0 decision log); removing
         * the method is phase 2.
         */
        public boolean isDevMode() {
            return false;
        }

        public boolean isAdmin() {
            return groups != null
                    && groups.contains(EngineDefaults.PERMISSION_ADMIN);
        }
    }

    Identity identity(String user, String tenant, String groupsHeader);

    /** Read gate (see {@link EngineDefaults} permission constants). */
    void requireRead(Identity identity);

    /** Case-view gate: work/inspect/write/admin permissions. */
    void requireCaseRead(Identity identity);

    /** Write/deploy gate (see {@link EngineDefaults}). */
    void requireWrite(Identity identity);
}
