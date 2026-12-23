package com.example.spike.org.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.example.spike.org.api.OrgModels.ResolveView;
import com.example.spike.org.api.OrgModels.UserView;
import com.example.spike.org.api.OrgProfileSync.ProfileData;
import com.example.spike.org.api.OrgProfileSync.UnitData;
import com.example.spike.org.api.OrgProfileSync.UserPositionData;

/**
 * Org directory + routing read contract for assignment/sla/security/
 * form/notification/identity (step 6a). No entity or repository type
 * crosses this boundary; routing semantics (delegation, authority,
 * manager chain) are the existing org routing rules, unchanged.
 */
public interface OrgDirectory {

    /** Routing rule/scope vocabulary of {@link #resolve} (values are
     *  the OrgDefaults constants, re-exported on the contract). */
    String RULE_ASSIGNEE_MANAGER = OrgDefaults.RULE_ASSIGNEE_MANAGER;
    String RULE_ORG_UNIT_MANAGER = OrgDefaults.RULE_ORG_UNIT_MANAGER;
    String RULE_POSITION = OrgDefaults.RULE_POSITION;
    String RULE_AUTHORITY = OrgDefaults.RULE_AUTHORITY;
    java.util.Set<String> RULES = OrgDefaults.RULES;
    String SCOPE_ASSIGNMENT = OrgDefaults.SCOPE_ASSIGNMENT;
    String SCOPE_APPROVAL = OrgDefaults.SCOPE_APPROVAL;

    record PositionData(Long id, String tenantId, String code, String name,
                        Long orgUnitId, int level, BigDecimal authorityLimit,
                        String currency, boolean active, String description,
                        Instant createdAt, Instant updatedAt) {
    }

    /** Full routing resolution outcome, with its audit trace. */
    record Resolution(String userId, String rule, boolean fallback,
                      String audit, String originalUserId,
                      boolean delegateApplied, BigDecimal limit,
                      Integer level) {
        public ResolveView toView(String requestedUserId, String positionCode,
                                  BigDecimal amount) {
            return new ResolveView(userId, rule, fallback, audit,
                    requestedUserId, originalUserId, delegateApplied,
                    positionCode, amount, limit, level);
        }
    }

    UnitData unitByCode(String tenantId, String code);

    UnitData unitById(String tenantId, Long id);

    /** All units of the tenant, sortOrder then name ascending. */
    List<UnitData> unitsOrdered(String tenantId);

    List<UnitData> unitsByParent(String tenantId, Long parentId);

    PositionData positionByCode(String tenantId, String code);

    /** All positions of the tenant, level then code ascending. */
    List<PositionData> positionsOrdered(String tenantId);

    ProfileData profileByUserId(String tenantId, String userId);

    /** All profiles of the tenant, userId ascending. */
    List<ProfileData> profilesOrdered(String tenantId);

    List<ProfileData> profilesByUnit(String tenantId, Long orgUnitId);

    List<UserPositionData> userPositionsByUser(String tenantId, String userId);

    Resolution resolve(String tenantId, String rule, String userId,
                       String positionCode, BigDecimal amount);

    String delegatedUser(String tenantId, String userId, String scope);

    BigDecimal effectiveAuthorityLimit(String tenantId, String userId);

    boolean isActiveUser(String tenantId, String userId);

    List<String> positionHolders(String tenantId, String positionCode);

    List<String> managerChain(String tenantId, String userId);

    String emailOf(String tenantId, String userId);

    List<UserView> listUsers(String tenantId);

    UserView getUser(String tenantId, String idOrUserId);
}
