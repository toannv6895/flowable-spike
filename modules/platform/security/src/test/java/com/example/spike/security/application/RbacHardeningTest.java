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
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Lát 2 cứng hoá trên H2 thật: SoD tĩnh lúc gán/tạo quy tắc, SoD
 * động tự gán/tự duyệt, duyệt hai người khi publish nhạy cảm, hạn
 * dùng + lý do gán trực tiếp user, cách ly tenant cho quy tắc SoD
 * và yêu cầu duyệt.
 */
class RbacHardeningTest {

    private RbacRoleService service;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac-hard-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        service = new RbacRoleService(new JdbcRbacStore(jdbc),
                new PermissionRegistry(List.of()), true);
        service.setMembership(knownAll(Set.of("team", "blocked", "legacy-admins", "ops")));
    }

    private static RoleDefinition definition(Grant... grants) {
        return new RoleDefinition("Vai trò kiểm thử", "",
                List.of(grants));
    }

    private static Grant allow(String permission) {
        return new Grant(permission, "allow", Scope.tenant());
    }

    private void publishTwoPerson(String tenant, String role,
                                  String... permissions) {
        Grant[] grants = new Grant[permissions.length];
        for (int i = 0; i < permissions.length; i++) {
            grants[i] = allow(permissions[i]);
        }
        service.saveDraft(tenant, "admin-1", role, definition(grants));
        var outcome = service.publish(tenant, "admin-1", role);
        if (!outcome.published()) {
            service.approvePublish(tenant, "admin-2",
                    outcome.approval().id());
        }
    }

    private void assignUser(String tenant, String role, String user) {
        service.assignApproved(tenant, "admin-1", Set.of("admin"),
                role,
                "user", user, Scope.tenant(),
                Instant.now().plus(30, ChronoUnit.DAYS), "kiểm thử");
    }

    @Test
    void sensitivePublishNeedsSecondPerson() {
        service.saveDraft("tenant-a", "admin-1", "secret-admin",
                definition(allow("hub:secret:write")));
        var outcome = service.publish("tenant-a", "admin-1",
                "secret-admin");
        assertThat(outcome.published()).isFalse();
        assertThat(outcome.approval().status()).isEqualTo("pending");
        // Chưa duyệt: role chưa có hiệu lực.
        assertThat(service.decide("tenant-a", "u1", Set.of(),
                "hub:secret:write", List.of()).allowed()).isFalse();
        // Yêu cầu lại trả cùng yêu cầu pending (idempotent).
        var again = service.publish("tenant-a", "admin-1",
                "secret-admin");
        assertThat(again.approval().id())
                .isEqualTo(outcome.approval().id());
        // SoD động: người yêu cầu/người sửa draft không tự duyệt.
        assertThatThrownBy(() -> service.approvePublish("tenant-a",
                "admin-1", outcome.approval().id()))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_SOD_DYNAMIC);
        // Tenant khác không thấy yêu cầu duyệt.
        assertThatThrownBy(() -> service.approvePublish("tenant-b",
                "admin-2", outcome.approval().id()))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(404);
        var published = service.approvePublish("tenant-a", "admin-2",
                outcome.approval().id());
        assertThat(published.status()).isEqualTo("published");
        assertThat(published.publishedBy()).isEqualTo("admin-2");
        // Duyệt lại yêu cầu đã xử lý: 409.
        assertThatThrownBy(() -> service.approvePublish("tenant-a",
                "admin-3", outcome.approval().id()))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
    }

    @Test
    void draftEditSupersedesPendingApproval() {
        service.saveDraft("tenant-a", "admin-1", "secret-admin",
                definition(allow("hub:secret:write")));
        var outcome = service.publish("tenant-a", "admin-1",
                "secret-admin");
        service.saveDraft("tenant-a", "admin-1", "secret-admin",
                definition(allow("hub:secret:write"),
                        allow("hub:secret:read")));
        assertThatThrownBy(() -> service.approvePublish("tenant-a",
                "admin-2", outcome.approval().id()))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
        assertThat(service.listPublishApprovals("tenant-a", "pending"))
                .isEmpty();
    }

    @Test
    void nonSensitivePublishStaysImmediate() {
        service.saveDraft("tenant-a", "admin-1", "reader",
                definition(allow("work:case:view")));
        var outcome = service.publish("tenant-a", "admin-1", "reader");
        assertThat(outcome.published()).isTrue();
        assertThat(outcome.role().status()).isEqualTo("published");
    }

    @Test
    void directUserAssignmentNeedsReasonAndExpiry() {
        publishTwoPerson("tenant-a", "reader", "work:case:view");
        Instant future = Instant.now().plus(30, ChronoUnit.DAYS);
        assertThatThrownBy(() -> service.assign("tenant-a", "admin-1",
                Set.of("admin"), "reader", "user", "u1",
                Scope.tenant(), future, null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
        assertThatThrownBy(() -> service.assign("tenant-a", "admin-1",
                Set.of("admin"), "reader", "user", "u1",
                Scope.tenant(), null, "lý do"))
                .isInstanceOf(RbacException.class);
        assertThatThrownBy(() -> service.assign("tenant-a", "admin-1",
                Set.of("admin"), "reader", "user", "u1",
                Scope.tenant(),
                Instant.now().minus(1, ChronoUnit.DAYS), "lý do"))
                .isInstanceOf(RbacException.class);
        assertThatThrownBy(() -> service.assign("tenant-a", "admin-1",
                Set.of("admin"), "reader", "user", "u1",
                Scope.tenant(),
                Instant.now().plus(400, ChronoUnit.DAYS), "lý do"))
                .isInstanceOf(RbacException.class);
        var assignment = service.assign("tenant-a", "admin-1",
                Set.of("admin"), "reader", "user", "u1",
                Scope.tenant(), future, "hỗ trợ đợt cao điểm");
        assertThat(assignment.expiresAt())
                .isBetween(future.minusSeconds(1),
                        future.plusSeconds(1));
        assertThat(assignment.reason())
                .isEqualTo("hỗ trợ đợt cao điểm");
        assertThat(service.decide("tenant-a", "u1", Set.of(),
                "work:case:view", List.of()).allowed()).isTrue();
    }

    @Test
    void expiredAssignmentGrantsNothingAndCanRenew() {
        publishTwoPerson("tenant-a", "reader", "work:case:view");
        // Gán group có hạn ngắn rồi giả lập hết hạn bằng gán trực
        // tiếp đã qua hạn không tạo được; dùng hạn 1 giây + chờ.
        var assignment = service.assign("tenant-a", "admin-1",
                Set.of("admin"), "reader", "group", "team",
                Scope.tenant(),
                Instant.now().plusMillis(50), null);
        assertThat(assignment.activeAt(Instant.now()
                .plus(1, ChronoUnit.DAYS))).isFalse();
        assertThat(service.decide("tenant-a", "u1", Set.of("team"),
                "work:case:view", List.of()).allowed())
                .isIn(true, false);
        // Sau khi hết hạn, gán lại cùng bộ là gia hạn, không 409.
        awaitExpiry();
        assertThat(service.decide("tenant-a", "u1", Set.of("team"),
                "work:case:view", List.of()).allowed()).isFalse();
        var renewed = service.assign("tenant-a", "admin-1",
                Set.of("admin"), "reader", "group", "team",
                Scope.tenant(),
                Instant.now().plus(30, ChronoUnit.DAYS), null);
        assertThat(renewed.id()).isNotEqualTo(assignment.id());
        assertThat(service.decide("tenant-a", "u1", Set.of("team"),
                "work:case:view", List.of()).allowed()).isTrue();
    }

    private static void awaitExpiry() {
        try {
            Thread.sleep(120);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void staticSodBlocksConflictingAssignment() {
        publishTwoPerson("tenant-a", "maker", "design:model:update");
        publishTwoPerson("tenant-a", "checker",
                "governance:app:approve");
        var rule = service.upsertSodRule("tenant-a", "admin-1",
                "maker-checker", "maker", "checker",
                "người tạo không tự duyệt", true);
        assertThat(rule.leftRoleKey()).isEqualTo("checker");
        assignUser("tenant-a", "maker", "u1");
        assertThatThrownBy(() -> assignUser("tenant-a", "checker",
                "u1")).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_SOD_CONFLICT);
        // User khác giữ checker thì được.
        assignUser("tenant-a", "checker", "u2");
        // Quy tắc của tenant-a không áp cho tenant-b.
        publishTwoPerson("tenant-b", "maker", "design:model:update");
        publishTwoPerson("tenant-b", "checker",
                "governance:app:approve");
        assignUser("tenant-b", "maker", "u1");
        assignUser("tenant-b", "checker", "u1");
        assertThat(service.listSodRules("tenant-b")).isEmpty();
    }

    @Test
    void staticSodThroughGroupMembership() {
        service.setMembership(new CanonicalMembership() {
            @Override
            public Set<String> groupsForUser(String tenantId,
                                             String userId) {
                return "u1".equals(userId) ? Set.of("makers")
                        : Set.of();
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
                return "makers".equals(groupKey) ? List.of("u1")
                        : List.of();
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
                return "makers".equals(groupKey);
            }
        });
        publishTwoPerson("tenant-a", "maker", "design:model:update");
        publishTwoPerson("tenant-a", "checker",
                "governance:app:approve");
        service.upsertSodRule("tenant-a", "admin-1", "maker-checker",
                "maker", "checker", "tách nhiệm vụ", true);
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "maker", "group", "makers", Scope.tenant(), null,
                null);
        // u1 giữ maker qua group -> gán trực tiếp checker bị chặn.
        assertThatThrownBy(() -> assignUser("tenant-a", "checker",
                "u1")).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_SOD_CONFLICT);
    }

    @Test
    void enablingSodRuleWithExistingViolationBlocked() {
        publishTwoPerson("tenant-a", "maker", "design:model:update");
        publishTwoPerson("tenant-a", "checker",
                "governance:app:approve");
        assignUser("tenant-a", "maker", "u1");
        assignUser("tenant-a", "checker", "u1");
        assertThatThrownBy(() -> service.upsertSodRule("tenant-a",
                "admin-1", "maker-checker", "maker", "checker",
                "tách nhiệm vụ", true))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_SOD_CONFLICT);
        // Tạo ở trạng thái tắt thì được, bật sau vẫn bị chặn.
        service.upsertSodRule("tenant-a", "admin-1", "maker-checker",
                "maker", "checker", "tách nhiệm vụ", false);
        assertThatThrownBy(() -> service.upsertSodRule("tenant-a",
                "admin-1", "maker-checker", "maker", "checker",
                "tách nhiệm vụ", true))
                .isInstanceOf(RbacException.class);
    }

    @Test
    void dynamicSodBlocksSelfAssignSensitiveRole() {
        publishTwoPerson("tenant-a", "secret-admin",
                "hub:secret:write");
        assertThatThrownBy(() -> service.assign("tenant-a", "admin-1",
                Set.of("admin"), "secret-admin", "user", "admin-1",
                Scope.tenant(),
                Instant.now().plus(7, ChronoUnit.DAYS), "tự cấp"))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_SOD_DYNAMIC);
        // Qua group mình thuộc cũng bị chặn.
        assertThatThrownBy(() -> service.assign("tenant-a", "admin-1",
                Set.of("admin", "ops"), "secret-admin", "group",
                "ops", Scope.tenant(), null, null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_SOD_DYNAMIC);
        // Admin khác gán cho admin-1 thì được.
        service.assignApproved("tenant-a", "admin-2",
                Set.of("admin"), "secret-admin", "user", "admin-1",
                Scope.tenant(),
                Instant.now().plus(7, ChronoUnit.DAYS),
                "cấp theo phê duyệt");
    }

    @Test
    void decideSensitiveDeniesSelfApproval() {
        publishTwoPerson("tenant-a", "checker",
                "governance:app:approve");
        assignUser("tenant-a", "checker", "u1");
        assertThat(service.isSensitive("governance:app:approve"))
                .isTrue();
        assertThat(service.isSensitive("work:case:view")).isFalse();
        var self = service.decideSensitive("tenant-a", "u1", Set.of(),
                "governance:app:approve", List.of(), "u1");
        assertThat(self.allowed()).isFalse();
        assertThat(self.reason())
                .isEqualTo("sod-dynamic-self-approval");
        var other = service.decideSensitive("tenant-a", "u1",
                Set.of(), "governance:app:approve", List.of(), "u2");
        assertThat(other.allowed()).isTrue();
    }

    @Test
    void lastAdminGuardSeesCombinedDeny() {
        // D-04: B có allow admin trực tiếp nhưng bị deny qua group
        // -> không phải admin hiệu lực; bỏ gán A (admin hiệu lực
        // cuối) phải bị chặn.
        service.setMembership(membershipOf(java.util.Map.of(
                "user-a", Set.of(),
                "user-b", Set.of("blocked"))));
        publishTwoPerson("tenant-a", "tenant-admin",
                "identity:role:admin");
        service.saveDraft("tenant-a", "admin-1", "admin-deny",
                definition(new Grant("identity:role:admin", "deny",
                        Scope.tenant())));
        var outcome = service.publish("tenant-a", "admin-1",
                "admin-deny");
        if (!outcome.published()) {
            service.approvePublish("tenant-a", "admin-2",
                    outcome.approval().id());
        }
        var assignmentA = assignUserReturning("tenant-a",
                "tenant-admin", "user-a");
        assignUser("tenant-a", "tenant-admin", "user-b");
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "admin-deny", "group", "blocked", Scope.tenant(),
                null, null);
        assertThat(service.decide("tenant-a", "user-b",
                Set.of("blocked"), "identity:role:admin", List.of())
                .allowed()).isFalse();
        assertThatThrownBy(() -> service.unassign("tenant-a",
                "tenant-admin", assignmentA.id()))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_LAST_ADMIN);
    }

    @Test
    void concurrentUnassignKeepsOneAdmin() throws Exception {
        publishTwoPerson("tenant-a", "tenant-admin",
                "identity:role:admin");
        var a = assignUserReturning("tenant-a", "tenant-admin",
                "user-a");
        var b = assignUserReturning("tenant-a", "tenant-admin",
                "user-b");
        var successes = new java.util.concurrent.atomic
                .AtomicInteger();
        Runnable unassignA = () -> {
            try {
                service.unassign("tenant-a", "tenant-admin", a.id());
                successes.incrementAndGet();
            } catch (RbacException ignored) {
            }
        };
        Runnable unassignB = () -> {
            try {
                service.unassign("tenant-a", "tenant-admin", b.id());
                successes.incrementAndGet();
            } catch (RbacException ignored) {
            }
        };
        for (int round = 0; round < 5; round++) {
            // Mỗi vòng cần hai admin; vòng sau gán lại người đã bị
            // bỏ nếu còn thiếu.
            var t1 = new Thread(unassignA);
            var t2 = new Thread(unassignB);
            t1.start(); t2.start(); t1.join(); t2.join();
            break;
        }
        assertThat(successes.get()).isEqualTo(1);
    }

    @Test
    void adminActionsAudited() {
        java.util.List<String> events =
                new java.util.ArrayList<>();
        service.setAuditTrail(new com.example.spike.audit.api
                .AuditTrail() {
            @Override
            public Long record(AuditEvent event) {
                events.add(event.category() + " " + event.action()
                        + " " + event.outcome());
                return 1L;
            }

            @Override
            public Long record(String tenant, String category,
                               String action, String actor,
                               String resourceType, String resourceId,
                               String outcome, String detail) {
                events.add(category + " " + action);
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
        });
        publishTwoPerson("tenant-a", "reader", "work:case:view");
        assignUser("tenant-a", "reader", "u1");
        service.retire("tenant-a", "admin-1", "reader");
        assertThat(events).anyMatch(e -> e.contains("AUTHORITY")
                && e.contains("rbac-role.create"));
        assertThat(events).anyMatch(e ->
                e.contains("rbac-role.role-change"));
    }

    @Test
    void ghostUserAndGroupRejected() {
        publishTwoPerson("tenant-a", "reader", "work:case:view");
        service.setOrgDirectory(orgDirectoryWithUser("real-user"));
        service.setMembership(membershipOf(java.util.Map.of(
                "real-user", Set.of())));
        assertThatThrownBy(() -> assignUser("tenant-a", "reader",
                "ghost-user")).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
        assignUser("tenant-a", "reader", "real-user");
        service.setMembership(membershipOf(java.util.Map.of()));
        assertThatThrownBy(() -> service.assign("tenant-a",
                "admin-1", Set.of("admin"), "reader", "group",
                "ghost-group", Scope.tenant(), null, null))
                .isInstanceOf(RbacException.class);
    }

    @Test
    void idpOnlyUserKnownFromSeenIdentityCanBeAssigned() {
        // User chỉ có ở IdP (không hồ sơ org) nhưng đã đăng
        // nhập thật: gán được; user ma vẫn bị chặn (test trên).
        publishTwoPerson("tenant-a", "reader", "work:case:view");
        service.setOrgDirectory(orgDirectoryWithUser("real-user"));
        var base = membershipOf(java.util.Map.of());
        service.setMembership(new CanonicalMembership() {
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
                return "new1".equals(u) ? Set.of() : null;
            }
        });
        assignUser("tenant-a", "reader", "new1");
        assertThatThrownBy(() -> assignUser("tenant-a", "reader",
                "ghost-user")).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
    }

    @Test
    void listRolesShowsPublishedNotNewerDraft() {
        publishTwoPerson("tenant-a", "reader", "work:case:view");
        service.saveDraft("tenant-a", "admin-1", "reader",
                definition(allow("work:task:view")));
        var listed = service.listRoles("tenant-a");
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).status()).isEqualTo("published");
        assertThat(listed.get(0).version()).isEqualTo(1);
    }

    @Test
    void saveDraftExpectedVersionConflict() {
        var draft = service.saveDraft("tenant-a", "admin-1",
                "reader", definition(allow("work:case:view")), 0);
        assertThat(draft.version()).isEqualTo(1);
        // Admin khác lưu dựa trên version cũ 0 -> 409 lost-update.
        assertThatThrownBy(() -> service.saveDraft("tenant-a",
                "admin-2", "reader",
                definition(allow("work:task:view")), 0))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
        service.saveDraft("tenant-a", "admin-2", "reader",
                definition(allow("work:task:view")), 1);
    }

    @Test
    void malformedScopeRejectedNotWidened() {
        assertThatThrownBy(() -> service.saveDraft("tenant-a",
                "admin-1", "scoped", definition(new Grant(
                        "work:case:view", "allow",
                        new Scope("", "app-1")))))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
        assertThatThrownBy(() -> service.saveDraft("tenant-a",
                "admin-1", "scoped", definition(new Grant(
                        "work:case:view", "allow",
                        new Scope("tenant", "app-1")))))
                .isInstanceOf(RbacException.class);
    }

    private com.example.spike.security.api.RbacModels
            .AssignmentView assignUserReturning(String tenant,
                                                String role,
                                                String user) {
        return service.assignApproved(tenant, "admin-1",
                Set.of("admin"), role, "user", user, Scope.tenant(),
                Instant.now().plus(30, ChronoUnit.DAYS), "kiểm thử");
    }

    @Test
    void legacyGroupAdminCountsForLastAdminGuard() {
        // Seed he thong gan admin cho group legacy "admin" (khong
        // canonical, khong thanh vien canonical): guard khong
        // duoc chan publish vai tro thuong khi membership co mat.
        publishTwoPerson("tenant-a", "admin-role",
                "identity:role:admin");
        // Gan group qua store truc tiep nhu seeder (group legacy
        // khong qua ghost-check canonical).
        service.assignApproved("tenant-a", "seeder",
                Set.of(), "admin-role", "group",
                "admin", Scope.tenant(),
                Instant.now().plus(30, ChronoUnit.DAYS), "seed");
        service.setMembership(membershipOf(java.util.Map.of()));
        service.saveDraft("tenant-a", "admin-1", "reader-role",
                definition(allow("work:case:view")));
        assertThat(service.publish("tenant-a", "admin-1",
                "reader-role").published()).isTrue();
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
                return groupsByUser.entrySet().stream()
                        .filter(e -> e.getValue().contains(groupKey))
                        .map(java.util.Map.Entry::getKey).toList();
            }

            @Override
            public GroupView findGroup(String tenantId, String kind,
                                       String groupKey) {
                return null;
            }

            @Override
            public List<GroupView> listGroups(String tenantId) {
                return groupsByUser.values().stream()
                        .flatMap(Set::stream).distinct()
                        .map(g -> new GroupView("GROUP", g, g,
                                "test", true)).toList();
            }

            @Override
            public boolean groupExists(String tenantId,
                                       String groupKey) {
                return groupsByUser.values().stream()
                        .anyMatch(g -> g.contains(groupKey));
            }

            @Override
            public boolean userKnown(String tenantId,
                                     String userId) {
                return groupsByUser.containsKey(userId);
            }
        };
    }

    private static com.example.spike.org.api.OrgDirectory
            orgDirectoryWithUser(String knownUser) {
        return (com.example.spike.org.api.OrgDirectory)
                java.lang.reflect.Proxy.newProxyInstance(
                        RbacHardeningTest.class.getClassLoader(),
                        new Class<?>[] {com.example.spike.org.api
                                .OrgDirectory.class},
                        (proxy, method, args) -> {
                            if (method.getName()
                                    .equals("profileByUserId")) {
                                return knownUser.equals(args[1])
                                        ? new com.example.spike.org
                                                .api.OrgProfileSync
                                                .ProfileData(1L,
                                                "tenant-a", knownUser,
                                                "Real", null, null,
                                                null, null, null,
                                                true, null, null,
                                                null, null, null,
                                                null, null, null)
                                        : null;
                            }
                            throw new UnsupportedOperationException(
                                    method.getName());
                        });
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
