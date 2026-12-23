package com.example.spike.org.application;

import java.math.BigDecimal;
import java.util.List;

import com.example.spike.org.api.OrgDirectory;
import com.example.spike.org.api.OrgModels.UserView;
import com.example.spike.org.api.OrgProfileSync.ProfileData;
import com.example.spike.org.api.OrgProfileSync.UnitData;
import com.example.spike.org.api.OrgProfileSync.UserPositionData;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.Position;
import com.example.spike.org.infrastructure.persistence.PositionRepository;
import com.example.spike.org.infrastructure.persistence.UserPositionRepository;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.springframework.stereotype.Service;

/**
 * {@link OrgDirectory} adapter (step 6a): directory reads delegate to
 * the repositories exactly as external callers read them before;
 * routing delegates to {@link OrgRoutingService} and user views to
 * {@link OrgDirectoryService}, preserving their transaction
 * boundaries. The adapter itself carries no transaction annotation.
 */
@Service
public class OrgDirectoryAdapter implements OrgDirectory {

    private final OrgUnitRepository units;
    private final PositionRepository positions;
    private final UserProfileRepository users;
    private final UserPositionRepository userPositions;
    private final OrgRoutingService routing;
    private final OrgDirectoryService directory;

    public OrgDirectoryAdapter(OrgUnitRepository units,
                               PositionRepository positions,
                               UserProfileRepository users,
                               UserPositionRepository userPositions,
                               OrgRoutingService routing,
                               OrgDirectoryService directory) {
        this.units = units;
        this.positions = positions;
        this.users = users;
        this.userPositions = userPositions;
        this.routing = routing;
        this.directory = directory;
    }

    private static PositionData toData(Position p) {
        return new PositionData(p.getId(), p.getTenantId(), p.getCode(),
                p.getName(), p.getOrgUnitId(), p.getLevel(),
                p.getAuthorityLimit(), p.getCurrency(), p.isActive(),
                p.getDescription(), p.getCreatedAt(), p.getUpdatedAt());
    }

    @Override
    public UnitData unitByCode(String tenantId, String code) {
        return units.findByTenantIdAndCode(tenantId, code)
                .map(OrgProfileSyncAdapter::toData).orElse(null);
    }

    @Override
    public UnitData unitById(String tenantId, Long id) {
        return units.findByTenantIdAndId(tenantId, id)
                .map(OrgProfileSyncAdapter::toData).orElse(null);
    }

    @Override
    public List<UnitData> unitsOrdered(String tenantId) {
        return units.findByTenantIdOrderBySortOrderAscNameAsc(tenantId)
                .stream().map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public List<UnitData> unitsByParent(String tenantId, Long parentId) {
        return units.findByTenantIdAndParentId(tenantId, parentId).stream()
                .map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public PositionData positionByCode(String tenantId, String code) {
        return positions.findByTenantIdAndCode(tenantId, code)
                .map(OrgDirectoryAdapter::toData).orElse(null);
    }

    @Override
    public List<PositionData> positionsOrdered(String tenantId) {
        return positions.findByTenantIdOrderByLevelAscCodeAsc(tenantId)
                .stream().map(OrgDirectoryAdapter::toData).toList();
    }

    @Override
    public ProfileData profileByUserId(String tenantId, String userId) {
        return users.findByTenantIdAndUserId(tenantId, userId)
                .map(OrgProfileSyncAdapter::toData).orElse(null);
    }

    @Override
    public List<ProfileData> profilesOrdered(String tenantId) {
        return users.findByTenantIdOrderByUserIdAsc(tenantId).stream()
                .map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public List<ProfileData> profilesByUnit(String tenantId, Long orgUnitId) {
        return users.findByTenantIdAndOrgUnitId(tenantId, orgUnitId).stream()
                .map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public List<UserPositionData> userPositionsByUser(String tenantId,
                                                      String userId) {
        return userPositions.findByTenantIdAndUserId(tenantId, userId)
                .stream().map(OrgProfileSyncAdapter::toData).toList();
    }

    @Override
    public Resolution resolve(String tenantId, String rule, String userId,
                              String positionCode, BigDecimal amount) {
        return routing.resolve(tenantId, rule, userId, positionCode, amount);
    }

    @Override
    public String delegatedUser(String tenantId, String userId, String scope) {
        return routing.delegatedUser(tenantId, userId, scope);
    }

    @Override
    public BigDecimal effectiveAuthorityLimit(String tenantId, String userId) {
        return routing.effectiveAuthorityLimit(tenantId, userId);
    }

    @Override
    public boolean isActiveUser(String tenantId, String userId) {
        return routing.isActiveUser(tenantId, userId);
    }

    @Override
    public List<String> positionHolders(String tenantId, String positionCode) {
        return routing.positionHolders(tenantId, positionCode);
    }

    @Override
    public List<String> managerChain(String tenantId, String userId) {
        return routing.managerChain(tenantId, userId);
    }

    @Override
    public String emailOf(String tenantId, String userId) {
        return routing.emailOf(tenantId, userId);
    }

    @Override
    public List<UserView> listUsers(String tenantId) {
        return directory.listUsers(tenantId);
    }

    @Override
    public UserView getUser(String tenantId, String idOrUserId) {
        return directory.getUser(tenantId, idOrUserId);
    }
}
