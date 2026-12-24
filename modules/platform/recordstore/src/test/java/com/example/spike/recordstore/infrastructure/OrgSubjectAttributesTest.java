package com.example.spike.recordstore.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.org.api.OrgDirectory;
import com.example.spike.org.api.OrgModels.UserView;
import com.example.spike.org.api.OrgProfileSync.ProfileData;
import com.example.spike.org.api.OrgProfileSync.UnitData;
import com.example.spike.org.api.OrgProfileSync.UserPositionData;
import com.example.spike.recordstore.api.ActorContext;

/**
 * SubjectAttributes thật từ org/identity: orgUnit/managerId từ hồ
 * sơ org, region/employeeId từ SCIM extension; thiếu/inactive/lỗi
 * đều vắng thuộc tính (fail-closed cho data policy GĐ5), không tra
 * chéo tenant.
 */
class OrgSubjectAttributesTest {

    private static ActorContext actor(String tenant, String user) {
        return new ActorContext(tenant, user, Set.of("staff"),
                ActorContext.Source.UI);
    }

    private static ProfileData profile(boolean active,
                                       String extensionJson) {
        return new ProfileData(1L, "tenant-a", "u1", "User One",
                "u1@example.test", 10L, "manager-1", null, null,
                active, "ext-1", "scim", "Sales", "Staff",
                Instant.now(), extensionJson, Instant.now(),
                Instant.now());
    }

    private static OrgDirectory org(ProfileData profile,
                                    UnitData unit) {
        return new OrgDirectory() {
            @Override
            public UnitData unitByCode(String tenantId, String code) {
                return null;
            }

            @Override
            public UnitData unitById(String tenantId, Long id) {
                return "tenant-a".equals(tenantId) ? unit : null;
            }

            @Override
            public List<UnitData> unitsOrdered(String tenantId) {
                return List.of();
            }

            @Override
            public List<UnitData> unitsByParent(String tenantId,
                                                Long parentId) {
                return List.of();
            }

            @Override
            public PositionData positionByCode(String tenantId,
                                               String code) {
                return null;
            }

            @Override
            public List<PositionData> positionsOrdered(
                    String tenantId) {
                return List.of();
            }

            @Override
            public ProfileData profileByUserId(String tenantId,
                                               String userId) {
                return "tenant-a".equals(tenantId)
                        && "u1".equals(userId) ? profile : null;
            }

            @Override
            public List<ProfileData> profilesOrdered(String tenantId) {
                return List.of();
            }

            @Override
            public List<ProfileData> profilesByUnit(String tenantId,
                                                    Long orgUnitId) {
                return List.of();
            }

            @Override
            public List<UserPositionData> userPositionsByUser(
                    String tenantId, String userId) {
                return List.of();
            }

            @Override
            public Resolution resolve(String tenantId, String rule,
                                      String userId,
                                      String positionCode,
                                      BigDecimal amount) {
                return null;
            }

            @Override
            public String delegatedUser(String tenantId, String userId,
                                        String scope) {
                return null;
            }

            @Override
            public BigDecimal effectiveAuthorityLimit(String tenantId,
                                                      String userId) {
                return null;
            }

            @Override
            public boolean isActiveUser(String tenantId,
                                        String userId) {
                return false;
            }

            @Override
            public List<String> positionHolders(String tenantId,
                                                String positionCode) {
                return List.of();
            }

            @Override
            public List<String> managerChain(String tenantId,
                                             String userId) {
                return List.of();
            }

            @Override
            public String emailOf(String tenantId, String userId) {
                return null;
            }

            @Override
            public List<UserView> listUsers(String tenantId) {
                return List.of();
            }

            @Override
            public UserView getUser(String tenantId,
                                    String idOrUserId) {
                return null;
            }
        };
    }

    private static UnitData unit(boolean active) {
        return new UnitData(10L, "tenant-a", "SALES-HN", "Sales HN",
                null, "manager-1", "branch", active, 1, "",
                null, null);
    }

    @Test
    void realAttributesFromOrgAndScimExtension() {
        String extension = "{\"urn:example:extension\":"
                + "{\"region\":\"HN\",\"employeeId\":\"NV-001\"}}";
        var provider = new OrgSubjectAttributes(
                org(profile(true, extension), unit(true)));
        var attributes = provider.attributes(actor("tenant-a", "u1"));
        assertThat(attributes).containsEntry("orgUnit", "SALES-HN")
                .containsEntry("managerId", "manager-1")
                .containsEntry("region", "HN")
                .containsEntry("employeeId", "NV-001");
    }

    @Test
    void missingOrInactiveFailsClosed() {
        // Không hồ sơ (user lạ / tenant khác): rỗng.
        var provider = new OrgSubjectAttributes(
                org(profile(true, null), unit(true)));
        assertThat(provider.attributes(actor("tenant-a", "ghost")))
                .isEmpty();
        assertThat(provider.attributes(actor("tenant-b", "u1")))
                .isEmpty();
        // Hồ sơ inactive: rỗng kể cả khi có thuộc tính.
        var inactive = new OrgSubjectAttributes(org(
                profile(false, "{\"region\":\"HN\"}"), unit(true)));
        assertThat(inactive.attributes(actor("tenant-a", "u1")))
                .isEmpty();
        // Đơn vị inactive: orgUnit vắng, thuộc tính khác vẫn có.
        var unitOff = new OrgSubjectAttributes(org(
                profile(true, "{\"employeeNumber\":\"NV-002\"}"),
                unit(false)));
        var attributes = unitOff.attributes(actor("tenant-a", "u1"));
        assertThat(attributes).doesNotContainKey("orgUnit")
                .containsEntry("employeeId", "NV-002")
                .doesNotContainKey("region");
        // JSON hỏng: chỉ còn thuộc tính org, không ném lỗi.
        var broken = new OrgSubjectAttributes(
                org(profile(true, "{not-json"), unit(true)));
        assertThat(broken.attributes(actor("tenant-a", "u1")))
                .containsEntry("orgUnit", "SALES-HN")
                .doesNotContainKey("region")
                .doesNotContainKey("employeeId");
    }
}
