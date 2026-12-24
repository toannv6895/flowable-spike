package com.example.spike.org.application;

import java.util.List;
import java.util.Optional;

import com.example.spike.org.api.OrgProfileSync;
import com.example.spike.org.infrastructure.persistence.DelegateRule;
import com.example.spike.org.infrastructure.persistence.DelegateRuleRepository;
import com.example.spike.org.infrastructure.persistence.OrgUnit;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.UserPosition;
import com.example.spike.org.infrastructure.persistence.UserPositionRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.springframework.stereotype.Service;

/**
 * {@link OrgProfileSync} adapter (step 6a). Deliberately carries no
 * transaction annotation: the caller owns the transaction, exactly
 * as when identity accessed the profile table directly.
 */
@Service
public class OrgProfileSyncAdapter implements OrgProfileSync {

    private final UserProfileRepository profiles;
    private final OrgUnitRepository units;
    private final DelegateRuleRepository delegates;
    private final UserPositionRepository userPositions;

    public OrgProfileSyncAdapter(UserProfileRepository profiles,
                                 OrgUnitRepository units,
                                 DelegateRuleRepository delegates,
                                 UserPositionRepository userPositions) {
        this.profiles = profiles;
        this.units = units;
        this.delegates = delegates;
        this.userPositions = userPositions;
    }

    static ProfileData toData(UserProfile p) {
        return new ProfileData(p.getId(), p.getTenantId(), p.getUserId(),
                p.getDisplayName(), p.getEmail(), p.getOrgUnitId(),
                p.getIdpManagerUserId(), p.getManagerOverrideUserId(),
                p.getManagerOverrideExpiresAt(), p.isActive(),
                p.getExternalId(), p.getSource(), p.getDepartment(),
                p.getJobTitle(), p.getLastSyncAt(), p.getScimExtensionJson(),
                p.getCreatedAt(), p.getUpdatedAt(), p.getEmployeeId());
    }

    static UnitData toData(OrgUnit u) {
        return new UnitData(u.getId(), u.getTenantId(), u.getCode(),
                u.getName(), u.getParentId(), u.getManagerUserId(),
                u.getType(), u.isActive(), u.getSortOrder(),
                u.getDescription(), u.getValidFrom(), u.getValidTo());
    }

    static UserPositionData toData(UserPosition up) {
        return new UserPositionData(up.getId(), up.getTenantId(),
                up.getUserId(), up.getPositionCode(), up.getOrgUnitId(),
                up.isPrimaryPosition(), up.isActive(), up.getValidFrom(),
                up.getValidTo());
    }

    @Override
    public Optional<ProfileData> profileByUserId(String tenantId,
                                                 String userId) {
        return profiles.findByTenantIdAndUserId(tenantId, userId)
                .map(OrgProfileSyncAdapter::toData);
    }

    @Override
    public Optional<ProfileData> profileByExternalId(String tenantId,
                                                     String externalId) {
        return profiles.findByTenantIdAndExternalId(tenantId, externalId)
                .map(OrgProfileSyncAdapter::toData);
    }

    @Override
    public Optional<ProfileData> profileById(String tenantId, Long id) {
        return profiles.findByTenantIdAndId(tenantId, id)
                .map(OrgProfileSyncAdapter::toData);
    }

    @Override
    public List<ProfileData> profilesBySource(String tenantId, String source) {
        return profiles.findByTenantIdAndSource(tenantId, source).stream()
                .map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public List<ProfileData> profilesOrdered(String tenantId) {
        return profiles.findByTenantIdOrderByUserIdAsc(tenantId).stream()
                .map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public ProfileData saveProfile(ProfileData data) {
        UserProfile profile = (data.id() != null
                ? profiles.findByTenantIdAndId(data.tenantId(), data.id())
                : profiles.findByTenantIdAndUserId(data.tenantId(),
                        data.userId()))
                .orElseGet(UserProfile::new);
        profile.setTenantId(data.tenantId());
        profile.setUserId(data.userId());
        profile.setDisplayName(data.displayName());
        profile.setEmail(data.email());
        profile.setOrgUnitId(data.orgUnitId());
        profile.setManagerUserId(data.managerUserId());
        profile.setManagerOverrideUserId(data.managerOverrideUserId());
        profile.setManagerOverrideExpiresAt(data.managerOverrideExpiresAt());
        profile.setActive(data.active());
        profile.setExternalId(data.externalId());
        profile.setSource(data.source());
        profile.setDepartment(data.department());
        profile.setJobTitle(data.jobTitle());
        profile.setLastSyncAt(data.lastSyncAt());
        profile.setScimExtensionJson(data.scimExtensionJson());
        // employeeId là overlay tổ chức: DTO đồng bộ không mang
        // giá trị thì giữ nguyên mã đã gán tay, không xoá lặng.
        if (data.employeeId() != null
                && !data.employeeId().isBlank()) {
            profile.setEmployeeId(data.employeeId().trim());
        }
        profile.touch();
        return toData(profiles.save(profile));
    }

    @Override
    public Optional<UnitData> unitByCode(String tenantId, String code) {
        return units.findByTenantIdAndCode(tenantId, code)
                .map(OrgProfileSyncAdapter::toData);
    }

    @Override
    public List<UnitData> unitsOrdered(String tenantId) {
        return units.findByTenantIdOrderBySortOrderAscNameAsc(tenantId)
                .stream().map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public long delegateRefCount(String tenantId, String userId) {
        return delegates.findByTenantIdAndDelegatorUserId(tenantId, userId)
                .size()
                + delegates.findByTenantIdAndDelegateUserId(tenantId, userId)
                        .size();
    }

    @Override
    public long positionRefCount(String tenantId, String userId) {
        return userPositions.findByTenantIdAndUserId(tenantId, userId).size();
    }

    @Override
    public List<DelegateRuleData> delegateRulesFor(String tenantId,
                                                   String delegatorUserId) {
        return delegates
                .findByTenantIdAndDelegatorUserId(tenantId, delegatorUserId)
                .stream().map(OrgProfileSyncAdapter::toData).toList();
    }

    private static DelegateRuleData toData(DelegateRule d) {
        return new DelegateRuleData(d.getId(), d.getTenantId(),
                d.getDelegatorUserId(), d.getDelegateUserId(), d.getScope(),
                d.getReason(), d.getStartsAt(), d.getEndsAt(), d.isActive());
    }

    @Override
    public List<UserPositionData> userPositionsAll(String tenantId) {
        return userPositions.findByTenantId(tenantId).stream()
                .map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public List<UserPositionData> userPositionsByPositionCode(
            String tenantId, String positionCode) {
        return userPositions
                .findByTenantIdAndPositionCode(tenantId, positionCode)
                .stream().map(OrgProfileSyncAdapter::toData).toList();
    }
}
