package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.RbacFeatureAccessService.ChangesRequest;
import com.example.spike.security.application.RbacFeatureAccessService.RoleChange;
import com.example.spike.security.application.RbacFeatureAccessService.SubjectChange;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Đường feature-centric trên H2 thật: projection published+draft
 * + wildcard + provenance, thay đổi role qua draft/publish/duyệt
 * hai người, gán trực tiếp qua role quản lý feat-*, preview với
 * group chuẩn và bypass legacy.
 */
class RbacFeatureAccessServiceTest {

    private JdbcRbacStore store;
    private RbacRoleService service;
    private RbacFeatureAccessService feature;
    private final List<String> auditEvents =
            new java.util.ArrayList<>();

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac-feat-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        store = new JdbcRbacStore(jdbc);
        PermissionRegistry registry = new PermissionRegistry(List.of());
        service = new RbacRoleService(store, registry, true);
        feature = new RbacFeatureAccessService(store, registry,
                service);
        var known = knownAll(Set.of("sales-team", "ops-team", "sla-team", "g2"));
        service.setMembership(known);
        feature.setMembership(known);
        feature.setAuditTrail(auditTrail());
    }

    private com.example.spike.audit.api.AuditTrail auditTrail() {
        return new com.example.spike.audit.api.AuditTrail() {
            @Override
            public Long record(AuditEvent event) {
                auditEvents.add(event.action() + " "
                        + event.resourceId() + " " + event.detail());
                return 1L;
            }

            @Override
            public Long record(String tenant, String category,
                               String action, String actor,
                               String resourceType, String resourceId,
                               String outcome, String detail) {
                auditEvents.add(action);
                return 1L;
            }

            @Override
            public Long recordScoped(ScopedAudit audit) {
                return 1L;
            }

            @Override
            public Long recordScoped(ScopedAuditBuilder builder) {
                return 1L;
            }

            @Override
            public Long recordAgent(String tenantId, String scopeType,
                                    String scopeId, String subScopeId,
                                    String subType, String content,
                                    String creatorId,
                                    java.util.Map<String, Object>
                                            payload,
                                    String correlationId) {
                return 1L;
            }

            @Override
            public Set<Long> mirroredSourceIds(String tenantId,
                                               String source) {
                return Set.of();
            }
        };
    }

    private static RoleDefinition definition(Grant... grants) {
        return new RoleDefinition("Vai trò kiểm thử", "",
                List.of(grants));
    }

    private static Grant grant(String permission, String effect) {
        return new Grant(permission, effect, Scope.tenant());
    }

    private void publishRole(String role, Grant... grants) {
        service.saveDraft("tenant-a", "admin-1", role,
                definition(grants));
        var outcome = service.publish("tenant-a", "admin-1", role);
        if (!outcome.published()) {
            service.approvePublish("tenant-a", "admin-2",
                    outcome.approval().id());
        }
    }

    private void assignGroup(String role, String group) {
        service.assign("tenant-a", "admin-1", Set.of("admin"), role,
                "group", group, Scope.tenant(), null, null);
    }

    private Instant expiry() {
        return Instant.now().plus(30, ChronoUnit.DAYS);
    }

    @Test
    void accessProjectionPublishedDraftWildcardAndProvenance() {
        publishRole("sales", grant("work:case:view", "allow"));
        // Draft chưa publish: effect draft khác published.
        service.saveDraft("tenant-a", "admin-1", "sales",
                definition(grant("work:case:view", "deny")));
        publishRole("wild-reader", grant("work:*:view", "allow"));
        publishRole("blocker", grant("work:case:view", "deny"));
        publishRole("admin", grant("work:*:*", "allow"));
        publishRole("unrelated", grant("work:task:view", "allow"));
        assignGroup("sales", "sales-team");
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "blocker", "user", "u-blocked", Scope.tenant(),
                expiry(), "kiểm thử");
        // Gán đã hết hạn không phải đường tới quyền.
        store.insertAssignment("tenant-a", "sales", "user",
                "u-expired", Scope.tenant(), "admin-1",
                Instant.now().minus(2, ChronoUnit.DAYS),
                Instant.now().minus(1, ChronoUnit.DAYS), "cũ");

        var access = feature.access("tenant-a", "work:case:view");
        assertThat(access.permission().key())
                .isEqualTo("work:case:view");
        assertThat(access.featRoleKey())
                .isEqualTo("feat-work-case-view");
        var byKey = new java.util.HashMap<String,
                RbacFeatureAccessService.RoleAccess>();
        access.roles().forEach(role -> byKey.put(role.roleKey(),
                role));
        assertThat(byKey.get("sales").publishedEffect())
                .isEqualTo("allow");
        assertThat(byKey.get("sales").draftEffect()).isEqualTo("deny");
        assertThat(byKey.get("sales").draftVersion()).isNotNull();
        assertThat(byKey.get("sales").assignmentCount()).isEqualTo(1);
        assertThat(byKey.get("sales").totalAssignmentCount())
                .isEqualTo(2);
        assertThat(byKey.get("sales").system()).isFalse();
        assertThat(byKey.get("wild-reader").publishedEffect())
                .isEqualTo("wildcard-allow");
        assertThat(byKey.get("wild-reader").patterns())
                .containsExactly("work:*:view");
        assertThat(byKey.get("blocker").publishedEffect())
                .isEqualTo("deny");
        assertThat(byKey.get("admin").publishedEffect())
                .isEqualTo("wildcard-allow");
        assertThat(byKey.get("admin").system()).isTrue();
        assertThat(byKey.get("unrelated").publishedEffect())
                .isEqualTo("none");

        assertThat(access.subjects())
                .extracting(s -> s.subjectType() + ":" + s.subjectId()
                        + ":" + s.effect())
                .containsExactly("group:sales-team:allow",
                        "user:u-blocked:deny");
        assertThat(access.subjects().get(0).direct()).isFalse();
        var salesTeam = access.subjects().get(0);
        assertThat(salesTeam.via()).hasSize(1);
        assertThat(salesTeam.via().get(0).roleKey())
                .isEqualTo("sales");
        assertThat(salesTeam.via().get(0).assignmentId()).isPositive();
        assertThat(salesTeam.directAssignmentId()).isNull();
        assertThat(salesTeam.directSelected()).isFalse();

        assertThatThrownBy(() -> feature.access("tenant-a",
                "work:case:fly")).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(404);
        // Tenant khác không thấy role/chủ thể của tenant-a.
        var cross = feature.access("tenant-b", "work:case:view");
        assertThat(cross.roles()).isEmpty();
        assertThat(cross.subjects()).isEmpty();
    }

    @Test
    void roleChangesPublishExactGrantAndLockWildcard() {
        publishRole("sales", grant("work:task:view", "allow"));
        assignGroup("sales", "sales-team");
        var result = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "work:case:view",
                new ChangesRequest("mở xem hồ sơ", null,
                        List.of(new RoleChange("sales", "allow")),
                        List.of()));
        assertThat(result.pendingApprovals()).isEmpty();
        assertThat(result.applied()).hasSize(1);
        assertThat(result.applied().get(0).resultingEffect())
                .isEqualTo("allow");
        assertThat(service.decide("tenant-a", "u1",
                Set.of("sales-team"), "work:case:view", List.of())
                .allowed()).isTrue();
        // Grant cũ của role được giữ nguyên.
        assertThat(service.decide("tenant-a", "u1",
                Set.of("sales-team"), "work:task:view", List.of())
                .allowed()).isTrue();
        assertThat(auditEvents).anyMatch(e -> e.startsWith(
                "rbac-permission.role-change work:case:view"));

        // Lặp lại cùng effect: unchanged, không publish version mới.
        int versions = service.listVersions("tenant-a", "sales")
                .size();
        var again = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "work:case:view",
                new ChangesRequest(null, null,
                        List.of(new RoleChange("sales", "allow")),
                        List.of()));
        assertThat(again.applied().get(0).unchanged()).isTrue();
        assertThat(service.listVersions("tenant-a", "sales"))
                .hasSize(versions);

        // Đưa về none: bỏ grant chính xác, quyền mất hiệu lực.
        feature.changes("tenant-a", "admin-1", Set.of("admin"),
                "work:case:view", new ChangesRequest(null, null,
                        List.of(new RoleChange("sales", "none")),
                        List.of()));
        assertThat(service.decide("tenant-a", "u1",
                Set.of("sales-team"), "work:case:view", List.of())
                .allowed()).isFalse();

        // Role hệ thống wildcard bị khoá, hướng màn hình vai trò.
        publishRole("admin", grant("work:*:*", "allow"));
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "work:case:view",
                new ChangesRequest(null, null,
                        List.of(new RoleChange("admin", "deny")),
                        List.of()))).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
        // Role thường wildcard deny: allow/none không đạt được
        // bằng grant chính xác nên 409, deny thì đạt được.
        publishRole("wild-block", grant("work:*:view", "deny"));
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "work:case:view",
                new ChangesRequest(null, null,
                        List.of(new RoleChange("wild-block",
                                "allow")),
                        List.of()))).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "work:case:view",
                new ChangesRequest(null, null,
                        List.of(new RoleChange("wild-block",
                                "none")),
                        List.of()))).isInstanceOf(RbacException.class);
        var denied = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "work:case:view",
                new ChangesRequest(null, null,
                        List.of(new RoleChange("wild-block", "deny")),
                        List.of()));
        assertThat(denied.applied().get(0).resultingEffect())
                .isEqualTo("deny");
    }

    @Test
    void sensitiveRoleChangePendingUntilSecondPersonApproves() {
        publishRole("ops", grant("hub:secret:read", "allow"));
        assignGroup("ops", "ops-team");
        var result = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "hub:secret:write",
                new ChangesRequest("cấp quản trị secret", null,
                        List.of(new RoleChange("ops", "allow")),
                        List.of()));
        assertThat(result.applied()).isEmpty();
        assertThat(result.pendingApprovals()).hasSize(1);
        // Chưa duyệt: chưa có hiệu lực.
        assertThat(service.decide("tenant-a", "u1", Set.of("ops-team"),
                "hub:secret:write", List.of()).allowed()).isFalse();
        service.approvePublish("tenant-a", "admin-2",
                result.pendingApprovals().get(0).approvalId());
        assertThat(service.decide("tenant-a", "u1", Set.of("ops-team"),
                "hub:secret:write", List.of()).allowed()).isTrue();
    }

    @Test
    void subjectChangesUseManagedFeatRoleWithReasonAndExpiry() {
        var result = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "sla:sla:view",
                new ChangesRequest("trực SLA tháng này", expiry(),
                        List.of(), List.of(
                                new SubjectChange("user", "u-sla",
                                        true),
                                new SubjectChange("group", "sla-team",
                                        true))));
        assertThat(result.pendingApprovals()).isEmpty();
        assertThat(result.applied()).hasSize(2);
        assertThat(result.featRoleKey()).isEqualTo("feat-sla-sla-view");
        // Role quản lý đúng một grant allow chính xác scope tenant.
        var feat = service.getRole("tenant-a", "feat-sla-sla-view",
                null);
        assertThat(feat.status()).isEqualTo("published");
        assertThat(feat.definition().grants()).containsExactly(
                grant("sla:sla:view", "allow"));
        assertThat(service.decide("tenant-a", "u-sla", Set.of(),
                "sla:sla:view", List.of()).allowed()).isTrue();
        assertThat(service.decide("tenant-a", "u-other",
                Set.of("sla-team"), "sla:sla:view", List.of())
                .allowed()).isTrue();

        var access = feature.access("tenant-a", "sla:sla:view");
        var featAccess = access.roles().stream()
                .filter(r -> r.roleKey().equals("feat-sla-sla-view"))
                .findFirst().orElseThrow();
        assertThat(featAccess.system()).isTrue();
        assertThat(featAccess.managed()).isTrue();
        assertThat(featAccess.assignmentCount()).isEqualTo(2);
        assertThat(access.subjects())
                .allSatisfy(subject -> {
                    assertThat(subject.directSelected()).isTrue();
                    assertThat(subject.directAssignmentId())
                            .isNotNull();
                    assertThat(subject.via().get(0).expiresAt())
                            .isNotNull();
                });

        // Nhóm thường, quyền thường: không lý do, không hạn.
        var groupPlain = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "sla:sla:view",
                new ChangesRequest(null, null, List.of(),
                        List.of(new SubjectChange("group", "g2",
                                true))));
        assertThat(groupPlain.pendingApprovals()).isEmpty();
        assertThat(service.decide("tenant-a", "u-g2",
                Set.of("g2"), "sla:sla:view", List.of())
                .allowed()).isTrue();
        // Gán tạm thời (có hạn) mà thiếu lý do bị chặn.
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "sla:sla:view",
                new ChangesRequest(null, expiry(), List.of(),
                        List.of(new SubjectChange("group",
                                "ops-team", true))))).isInstanceOf(
                RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
        // Cấp trực tiếp người dùng thiếu hạn bị chặn.
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "sla:sla:view",
                new ChangesRequest("lý do", null, List.of(),
                        List.of(new SubjectChange("user", "u-new",
                                true))))).isInstanceOf(
                RbacException.class);
        // Quyền nhạy cảm cho nhóm thiếu lý do/hạn bị chặn.
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "hub:secret:write",
                new ChangesRequest(null, null, List.of(),
                        List.of(new SubjectChange("group",
                                "ops-team", true))))).isInstanceOf(
                RbacException.class);

        // Bỏ chọn user: mất quyền trực tiếp, group giữ nguyên.
        var removed = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "sla:sla:view",
                new ChangesRequest("hết ca trực", null, List.of(),
                        List.of(new SubjectChange("user", "u-sla",
                                false))));
        assertThat(removed.applied().get(0).unchanged()).isFalse();
        assertThat(service.decide("tenant-a", "u-sla", Set.of(),
                "sla:sla:view", List.of()).allowed()).isFalse();
        assertThat(service.decide("tenant-a", "u-other",
                Set.of("sla-team"), "sla:sla:view", List.of())
                .allowed()).isTrue();
        // Sửa trực tiếp role quản lý qua roleChanges bị khoá.
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "sla:sla:view",
                new ChangesRequest(null, null,
                        List.of(new RoleChange("feat-sla-sla-view",
                                "none")),
                        List.of()))).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
    }

    @Test
    void sensitiveSubjectChangePendingAndNotAssigned() {
        var result = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "hub:secret:write",
                new ChangesRequest("xoay secret", expiry(), List.of(),
                        List.of(new SubjectChange("user", "u-ops",
                                true))));
        assertThat(result.applied()).isEmpty();
        assertThat(result.pendingApprovals()).hasSize(1);
        assertThat(result.pendingApprovals().get(0).type())
                .isEqualTo("subject");
        // Chưa duyệt publish role quản lý: không gán trước.
        assertThat(service.listAssignments("tenant-a",
                "feat-hub-secret-write")).isEmpty();
        assertThat(service.decide("tenant-a", "u-ops", Set.of(),
                "hub:secret:write", List.of()).allowed()).isFalse();

        service.approvePublish("tenant-a", "admin-2",
                result.pendingApprovals().get(0).approvalId());
        // Lát matrix: duyệt xong tự gán, không gửi lại.
        assertThat(service.listAssignments("tenant-a",
                "feat-hub-secret-write")).hasSize(1);
        assertThat(service.decide("tenant-a", "u-ops", Set.of(),
                "hub:secret:write", List.of()).allowed()).isTrue();
        assertThat(service.listPendingSubjectGrants("tenant-a",
                "applied")).hasSize(1);
        // Cấp tiếp cho chủ thể khác vẫn qua duyệt hai người dù
        // role quản lý đã publish.
        var second = feature.changes("tenant-a", "admin-1",
                Set.of("admin"), "hub:secret:write",
                new ChangesRequest("xoay secret 2", expiry(),
                        List.of(), List.of(new SubjectChange("user",
                                "u-ops-2", true))));
        assertThat(second.pendingApprovals()).hasSize(1);
        assertThat(service.decide("tenant-a", "u-ops-2", Set.of(),
                "hub:secret:write", List.of()).allowed()).isFalse();
        service.approvePublish("tenant-a", "admin-2",
                second.pendingApprovals().get(0).approvalId());
        assertThat(service.decide("tenant-a", "u-ops-2", Set.of(),
                "hub:secret:write", List.of()).allowed()).isTrue();
    }

    @Test
    void invalidBatchAppliesNothing() {
        publishRole("sales", grant("work:task:view", "allow"));
        assertThatThrownBy(() -> feature.changes("tenant-a",
                "admin-1", Set.of("admin"), "work:case:view",
                new ChangesRequest(null, expiry(),
                        List.of(new RoleChange("sales", "allow")),
                        List.of(new SubjectChange("user", "u1",
                                true))))).isInstanceOf(
                RbacException.class);
        assertThat(feature.access("tenant-a", "work:case:view")
                .roles().stream()
                .filter(r -> r.roleKey().equals("sales"))
                .findFirst().orElseThrow().publishedEffect())
                .isEqualTo("none");
    }

    @Test
    void previewResolvesCanonicalGroupsAndLegacyBypass() {
        publishRole("sales", grant("sla:sla:view", "allow"));
        assignGroup("sales", "sales-team");
        feature.setMembership(membershipOf(java.util.Map.of(
                "u1", Set.of("sales-team", "access-slas"),
                "u2", Set.of("admin"))));

        var viaGroup = feature.preview("tenant-a", "u1",
                "sla:sla:view");
        assertThat(viaGroup.groupsResolvedFlag()).isTrue();
        assertThat(viaGroup.groupsResolved())
                .containsExactly("access-slas", "sales-team");
        assertThat(viaGroup.groups())
                .containsExactly("access-slas", "sales-team");
        assertThat(viaGroup.decision().allowed()).isTrue();
        assertThat(viaGroup.decision().matchedRoleKey())
                .isEqualTo("sales");
        assertThat(viaGroup.legacyBypass()).isTrue();
        assertThat(viaGroup.effective()).isTrue();
        assertThat(viaGroup.note()).isNull();

        // access-slas không bypass permission ngoài SLA legacy.
        var noBypass = feature.preview("tenant-a", "u1",
                "work:case:view");
        assertThat(noBypass.decision().allowed()).isFalse();
        assertThat(noBypass.legacyBypass()).isFalse();
        assertThat(noBypass.legacyBypassGroups())
                .containsExactly("access-slas");
        assertThat(noBypass.effective()).isFalse();

        // admin legacy bypass mọi permission dù RBAC deny.
        var admin = feature.preview("tenant-a", "u2",
                "work:case:view");
        assertThat(admin.decision().allowed()).isFalse();
        assertThat(admin.legacyBypass()).isTrue();
        assertThat(admin.effective()).isTrue();
        assertThat(admin.effectiveAllowed()).isTrue();

        assertThatThrownBy(() -> feature.preview("tenant-a", "u1",
                "work:case:fly")).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
    }

    @Test
    void previewIdpAdminFromSeenAuthoritiesMatchesEnforce() {
        // Admin IdP thật: canonical catalog rỗng, authority
        // claims lần đăng nhập gần nhất có admin/access-hub.
        // Preview phải khớp enforce (legacy bypass), không báo
        // admin mất quyền như QA đo được.
        var base = membershipOf(java.util.Map.of());
        feature.setMembership(new CanonicalMembership() {
            @Override public Set<String> groupsForUser(
                    String t, String u) {
                return base.groupsForUser(t, u);
            }
            @Override public Set<String> rolesForUser(
                    String t, String u) {
                return base.rolesForUser(t, u);
            }
            @Override public Set<String> authoritiesForUser(
                    String t, String u) {
                return base.authoritiesForUser(t, u);
            }
            @Override public List<String> membersOf(
                    String t, String k, String g) {
                return base.membersOf(t, k, g);
            }
            @Override public GroupView findGroup(
                    String t, String k, String g) {
                return base.findGroup(t, k, g);
            }
            @Override public List<GroupView> listGroups(String t) {
                return base.listGroups(t);
            }
            @Override public boolean groupExists(
                    String t, String g) {
                return base.groupExists(t, g);
            }
            @Override public Set<String> seenAuthorities(
                    String t, String u) {
                return "admin1".equals(u)
                        ? Set.of("admin", "access-hub") : null;
            }
        });
        var preview = feature.preview("tenant-a", "admin1",
                "hub:permission:audit:read");
        assertThat(preview.groupsResolvedFlag()).isTrue();
        assertThat(preview.groups())
                .containsExactly("access-hub", "admin");
        assertThat(preview.legacyBypass()).isTrue();
        assertThat(preview.effective()).isTrue();
        // User chưa từng đăng nhập: ghi rõ giới hạn preview.
        var unseen = feature.preview("tenant-a", "never-seen",
                "hub:permission:audit:read");
        assertThat(unseen.effective()).isFalse();
        assertThat(unseen.note()).contains("chưa từng đăng nhập");
    }

    @Test
    void previewWithoutMembershipSaysGroupsUnresolved() {
        feature.changes("tenant-a", "admin-1", Set.of("admin"),
                "work:case:view",
                new ChangesRequest("xem hồ sơ", expiry(), List.of(),
                        List.of(new SubjectChange("user", "u-direct",
                                true))));
        // Không membership: chỉ xét gán trực tiếp, ghi rõ.
        feature.setMembership(null);
        var preview = feature.preview("tenant-a", "u-direct",
                "work:case:view");
        assertThat(preview.groupsResolvedFlag()).isFalse();
        assertThat(preview.groupsResolved()).isEmpty();
        assertThat(preview.groups()).isEmpty();
        assertThat(preview.note()).contains("Không resolve được");
        assertThat(preview.decision().allowed()).isTrue();
        assertThat(preview.legacyBypass()).isFalse();
    }

    private static CanonicalMembership membershipOf(
            java.util.Map<String, Set<String>> groupsByUser) {
        return new CanonicalMembership() {
            @Override
            public Set<String> groupsForUser(String tenantId,
                                             String userId) {
                return groupsByUser.getOrDefault(userId, Set.of());
            }

            @Override
            public Set<String> rolesForUser(String tenantId,
                                            String userId) {
                return Set.of();
            }

            @Override
            public Set<String> authoritiesForUser(String tenantId,
                                                  String userId) {
                return groupsForUser(tenantId, userId);
            }

            @Override
            public List<String> membersOf(String tenantId, String kind,
                                          String groupKey) {
                return List.of();
            }

            @Override
            public GroupView findGroup(String tenantId, String kind,
                                       String groupKey) {
                return null;
            }

            @Override
            public List<GroupView> listGroups(String tenantId) {
                return List.of();
            }

            @Override
            public boolean groupExists(String tenantId,
                                       String groupKey) {
                return true;
            }
        };
    }
    /** Canonical test double: mọi user đã thấy, group khai báo
     * là canonical (guard fail-closed vẫn qua đúng nguồn). */
    private static CanonicalMembership knownAll(
            java.util.Set<String> canonicalGroups) {
        return new CanonicalMembership() {
            @Override public java.util.Set<String> groupsForUser(
                    String t, String u) {
                return canonicalGroups;
            }
            @Override public java.util.Set<String> rolesForUser(
                    String t, String u) {
                return java.util.Set.of();
            }
            @Override public java.util.Set<String>
                    authoritiesForUser(String t, String u) {
                return canonicalGroups;
            }
            @Override public java.util.List<String> membersOf(
                    String t, String k, String g) {
                return g.equals("admin")
                        || g.startsWith("access-")
                        ? java.util.List.of("admin-1", "admin-2")
                        : java.util.List.of();
            }
            @Override public GroupView findGroup(
                    String t, String k, String g) {
                return canonicalGroups.contains(g)
                        ? new GroupView(k, g, g, "test", true)
                        : null;
            }
            @Override public java.util.List<GroupView> listGroups(
                    String t) {
                return canonicalGroups.stream().map(g ->
                        new GroupView("GROUP", g, g, "test", true))
                        .toList();
            }
            @Override public boolean groupExists(
                    String t, String g) {
                return true;
            }
            @Override public java.util.Set<String> seenAuthorities(
                    String t, String u) {
                return java.util.Set.of();
            }
        };
    }

}
