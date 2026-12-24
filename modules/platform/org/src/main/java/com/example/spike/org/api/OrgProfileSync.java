package com.example.spike.org.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Profile write + sync-read contract for identity synchronisation
 * (step 6a; allowlist {org, identity}). The adapter carries no
 * transaction annotation: the transaction owner is the caller,
 * exactly as when identity wrote the profile table directly
 * (sync engine: one repository save per transaction; SCIM: class
 * transaction; directory/dept-mapping: method transaction; SAML JIT:
 * optional bean, no transaction). {@code saveProfile} applies every
 * DTO field, touches and saves; saving the same DTO twice yields the
 * same row (tenant+userId), and a repeated tombstone changes nothing
 * further. There is deliberately no unit/position/delegate write
 * method: identity never wrote those tables.
 */
public interface OrgProfileSync {

    /**
     * Immutable profile row. {@code managerUserId} is the raw
     * IdP-owned manager; {@link #effectiveManagerUserId()} applies the
     * local override exactly as the entity getter did.
     */
    record ProfileData(Long id, String tenantId, String userId,
                       String displayName, String email, Long orgUnitId,
                       String managerUserId, String managerOverrideUserId,
                       Instant managerOverrideExpiresAt, boolean active,
                       String externalId, String source, String department,
                       String jobTitle, Instant lastSyncAt,
                       String scimExtensionJson, Instant createdAt,
                       Instant updatedAt, String employeeId) {

        /** Constructor cũ không employeeId (overlay mã nhân viên). */
        public ProfileData(Long id, String tenantId, String userId,
                           String displayName, String email, Long orgUnitId,
                           String managerUserId, String managerOverrideUserId,
                           Instant managerOverrideExpiresAt, boolean active,
                           String externalId, String source, String department,
                           String jobTitle, Instant lastSyncAt,
                           String scimExtensionJson, Instant createdAt,
                           Instant updatedAt) {
            this(id, tenantId, userId, displayName, email, orgUnitId,
                    managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, null);
        }

        /** New unsaved profile with entity defaults (active=true). */
        public static ProfileData newProfile(String tenantId, String userId) {
            return new ProfileData(null, tenantId, userId, null, null, null,
                    null, null, null, true, null, null, null, null, null,
                    null, null, null, null);
        }

        /** Override-aware manager, mirroring the entity getter. */
        public String effectiveManagerUserId() {
            if (managerOverrideUserId != null
                    && !managerOverrideUserId.isBlank()
                    && (managerOverrideExpiresAt == null
                            || managerOverrideExpiresAt.isAfter(Instant.now()))) {
                return managerOverrideUserId;
            }
            return managerUserId;
        }

        public ProfileData withDisplayName(String v) {
            return new ProfileData(id, tenantId, userId, v, email, orgUnitId,
                    managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, employeeId);
        }

        public ProfileData withEmail(String v) {
            return new ProfileData(id, tenantId, userId, displayName, v,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, employeeId);
        }

        public ProfileData withOrgUnitId(Long v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    v, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, employeeId);
        }

        public ProfileData withManagerUserId(String v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, v, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, employeeId);
        }

        public ProfileData withActive(boolean v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, v, externalId, source,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, employeeId);
        }

        public ProfileData withExternalId(String v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, v, source, department,
                    jobTitle, lastSyncAt, scimExtensionJson, createdAt,
                    updatedAt, employeeId);
        }

        public ProfileData withSource(String v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, v,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, employeeId);
        }

        public ProfileData withDepartment(String v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source, v,
                    jobTitle, lastSyncAt, scimExtensionJson, createdAt,
                    updatedAt, employeeId);
        }

        public ProfileData withJobTitle(String v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, v, lastSyncAt, scimExtensionJson, createdAt,
                    updatedAt, employeeId);
        }

        public ProfileData withLastSyncAt(Instant v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, v, scimExtensionJson, createdAt,
                    updatedAt, employeeId);
        }

        public ProfileData withEmployeeId(String v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, lastSyncAt, scimExtensionJson,
                    createdAt, updatedAt, v);
        }

        public ProfileData withScimExtensionJson(String v) {
            return new ProfileData(id, tenantId, userId, displayName, email,
                    orgUnitId, managerUserId, managerOverrideUserId,
                    managerOverrideExpiresAt, active, externalId, source,
                    department, jobTitle, lastSyncAt, v, createdAt,
                    updatedAt, employeeId);
        }
    }

    record UnitData(Long id, String tenantId, String code, String name,
                    Long parentId, String managerUserId, String type,
                    boolean active, Integer sortOrder, String description,
                    Instant validFrom, Instant validTo) {
    }

    record DelegateRuleData(Long id, String tenantId, String delegatorUserId,
                            String delegateUserId, String scope, String reason,
                            Instant startsAt, Instant endsAt, boolean active) {
        /** Enabled and inside the time window at {@code now}. */
        public boolean activeAt(Instant now) {
            return active
                    && (startsAt == null || !now.isBefore(startsAt))
                    && (endsAt == null || !now.isAfter(endsAt));
        }
    }

    record UserPositionData(Long id, String tenantId, String userId,
                            String positionCode, Long orgUnitId,
                            boolean primaryPosition, boolean active,
                            Instant validFrom, Instant validTo) {
        /** Active flag and inside validity window at {@code now}. */
        public boolean activeAt(Instant now) {
            return active && (validFrom == null || !now.isBefore(validFrom))
                    && (validTo == null || !now.isAfter(validTo));
        }
    }

    Optional<ProfileData> profileByUserId(String tenantId, String userId);

    Optional<ProfileData> profileByExternalId(String tenantId, String externalId);

    Optional<ProfileData> profileById(String tenantId, Long id);

    List<ProfileData> profilesBySource(String tenantId, String source);

    /** All profiles of the tenant, userId ascending. */
    List<ProfileData> profilesOrdered(String tenantId);

    /**
     * Applies every DTO field to the row identified by id (within the
     * DTO tenant) or tenant+userId, touches and saves, and returns
     * the saved DTO.
     */
    ProfileData saveProfile(ProfileData profile);

    Optional<UnitData> unitByCode(String tenantId, String code);

    /** All units of the tenant, sortOrder then name ascending. */
    List<UnitData> unitsOrdered(String tenantId);

    /** Delegator + delegate reference count (deprovision check). */
    long delegateRefCount(String tenantId, String userId);

    long positionRefCount(String tenantId, String userId);

    List<DelegateRuleData> delegateRulesFor(String tenantId,
                                            String delegatorUserId);

    List<UserPositionData> userPositionsAll(String tenantId);

    List<UserPositionData> userPositionsByPositionCode(String tenantId,
                                                       String positionCode);
}
