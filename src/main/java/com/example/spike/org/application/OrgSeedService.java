package com.example.spike.org.application;

import java.time.Duration;
import java.time.Instant;

import com.example.spike.org.domain.OrgDefaults;
import com.example.spike.org.infrastructure.persistence.DelegateRule;
import com.example.spike.org.infrastructure.persistence.DelegateRuleRepository;
import com.example.spike.org.infrastructure.persistence.OrgUnit;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.Position;
import com.example.spike.org.infrastructure.persistence.PositionRepository;
import com.example.spike.org.infrastructure.persistence.UserPosition;
import com.example.spike.org.infrastructure.persistence.UserPositionRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seeds the default tenant with a loan organisation: branch &gt; credit
 * department, officer/manager/director positions with authority limits
 * (100M / 500M / 5B VND), users officer1 -&gt; manager1 -&gt; director1, and
 * an active delegate rule manager1 -&gt; director1 (manager on leave, from
 * one day before first seed to seven days after). Idempotent per row: only
 * missing rows are created, so user edits survive restarts. Never fails
 * startup.
 */
@Service
public class OrgSeedService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OrgSeedService.class);
    private static final String TENANT = OrgDefaults.DEFAULT_TENANT;

    private final OrgUnitRepository units;
    private final PositionRepository positions;
    private final UserProfileRepository users;
    private final UserPositionRepository userPositions;
    private final DelegateRuleRepository delegates;

    public OrgSeedService(OrgUnitRepository units, PositionRepository positions,
                          UserProfileRepository users, UserPositionRepository userPositions,
                          DelegateRuleRepository delegates) {
        this.units = units;
        this.positions = positions;
        this.users = users;
        this.userPositions = userPositions;
        this.delegates = delegates;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        try {
            seed();
        } catch (RuntimeException e) {
            log.warn("Org seed failed: {}", e.getMessage(), e);
        }
    }

    private void seed() {
        OrgUnit branch = unit(OrgDefaults.SEED_UNIT_BRANCH, "Chi nhánh",
                OrgDefaults.UNIT_TYPE_BRANCH, null, OrgDefaults.SEED_USER_DIRECTOR, 1);
        OrgUnit credit = unit(OrgDefaults.SEED_UNIT_CREDIT, "Phòng tín dụng",
                OrgDefaults.UNIT_TYPE_DEPARTMENT, branch.getId(),
                OrgDefaults.SEED_USER_MANAGER, 1);

        position(OrgDefaults.SEED_POSITION_OFFICER, "Chuyên viên tín dụng", credit.getId(), 1,
                OrgDefaults.SEED_LIMIT_OFFICER);
        position(OrgDefaults.SEED_POSITION_MANAGER, "Trưởng phòng tín dụng", credit.getId(), 2,
                OrgDefaults.SEED_LIMIT_MANAGER);
        position(OrgDefaults.SEED_POSITION_DIRECTOR, "Giám đốc chi nhánh", branch.getId(), 3,
                OrgDefaults.SEED_LIMIT_DIRECTOR);

        user(OrgDefaults.SEED_USER_DIRECTOR, "Branch Director 1", branch.getId(), null,
                OrgDefaults.SEED_POSITION_DIRECTOR);
        user(OrgDefaults.SEED_USER_MANAGER, "Credit Manager 1", credit.getId(),
                OrgDefaults.SEED_USER_DIRECTOR, OrgDefaults.SEED_POSITION_MANAGER);
        user(OrgDefaults.SEED_USER_OFFICER, "Credit Officer 1", credit.getId(),
                OrgDefaults.SEED_USER_MANAGER, OrgDefaults.SEED_POSITION_OFFICER);

        delegate();
    }

    private OrgUnit unit(String code, String name, String type, Long parentId,
                         String managerUserId, int sortOrder) {
        return units.findByTenantIdAndCode(TENANT, code).orElseGet(() -> {
            OrgUnit unit = new OrgUnit();
            unit.setTenantId(TENANT);
            unit.setCode(code);
            unit.setName(name);
            unit.setType(type);
            unit.setParentId(parentId);
            unit.setManagerUserId(managerUserId);
            unit.setSortOrder(sortOrder);
            unit.setActive(true);
            return units.save(unit);
        });
    }

    private void position(String code, String name, Long orgUnitId, int level,
                          java.math.BigDecimal limit) {
        if (positions.findByTenantIdAndCode(TENANT, code).isPresent()) {
            return;
        }
        Position position = new Position();
        position.setTenantId(TENANT);
        position.setCode(code);
        position.setName(name);
        position.setOrgUnitId(orgUnitId);
        position.setLevel(level);
        position.setAuthorityLimit(limit);
        position.setCurrency(OrgDefaults.DEFAULT_CURRENCY);
        position.setActive(true);
        positions.save(position);
    }

    private void user(String userId, String displayName, Long orgUnitId, String managerUserId,
                      String positionCode) {
        if (users.findByTenantIdAndUserId(TENANT, userId).isEmpty()) {
            UserProfile user = new UserProfile();
            user.setTenantId(TENANT);
            user.setUserId(userId);
            user.setDisplayName(displayName);
            user.setEmail(userId + "@example.com");
            user.setOrgUnitId(orgUnitId);
            user.setManagerUserId(managerUserId);
            user.setActive(true);
            users.save(user);
        }
        boolean assigned = userPositions.findByTenantIdAndUserId(TENANT, userId).stream()
                .anyMatch(a -> positionCode.equals(a.getPositionCode()));
        if (!assigned) {
            UserPosition assignment = new UserPosition();
            assignment.setTenantId(TENANT);
            assignment.setUserId(userId);
            assignment.setPositionCode(positionCode);
            assignment.setOrgUnitId(orgUnitId);
            assignment.setPrimaryPosition(true);
            assignment.setActive(true);
            userPositions.save(assignment);
        }
    }

    private void delegate() {
        boolean exists = delegates.findByTenantIdAndDelegatorUserId(
                TENANT, OrgDefaults.SEED_USER_MANAGER).stream()
                .anyMatch(r -> OrgDefaults.SEED_USER_DIRECTOR.equals(r.getDelegateUserId()));
        if (exists) {
            return;
        }
        Instant now = Instant.now();
        DelegateRule rule = new DelegateRule();
        rule.setTenantId(TENANT);
        rule.setDelegatorUserId(OrgDefaults.SEED_USER_MANAGER);
        rule.setDelegateUserId(OrgDefaults.SEED_USER_DIRECTOR);
        rule.setScope(OrgDefaults.SCOPE_ALL);
        rule.setReason("Manager on leave (seed)");
        rule.setStartsAt(now.minus(Duration.ofDays(1)));
        rule.setEndsAt(now.plus(Duration.ofDays(7)));
        rule.setActive(true);
        delegates.save(rule);
    }
}
