package com.example.spike.governance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovApprovalCommentRepository;
import com.example.spike.governance.infrastructure.persistence.GovApprovalEntity;
import com.example.spike.governance.infrastructure.persistence.GovApprovalRepository;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.governance.infrastructure.persistence.GovPolicyRepository;
import com.example.spike.governance.infrastructure.persistence.GovRevisionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRoleEntity;
import com.example.spike.governance.infrastructure.persistence.GovRoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * P0 regressions (2026-12-23 hub/inspect/gov round): approval
 * drift-check, git restore/pull deploy gate, git remote/branch
 * validation. Unit level with fakes; HTTP flow stays in
 * GovernanceTest (app module).
 */
class GovernanceP0RegressionTest {

    private static final EngineAccess.Identity ALICE =
            new EngineAccess.Identity("alice", "tenant-a",
                    Set.of("access-modeling-write"));
    private static final EngineAccess.Identity BOB =
            new EngineAccess.Identity("bob", "tenant-a",
                    Set.of("access-modeling-write"));
    private static final EngineAccess.Identity CAROL =
            new EngineAccess.Identity("carol", "tenant-a",
                    Set.of("access-modeling-write"));

    @TempDir
    Path tmp;

    private final ObjectMapper mapper = new ObjectMapper();
    private FakePackages packages;
    private FakeAudit audit;
    private GovPolicyEntity policy;
    private GovApprovalEntity approval;
    private List<GovAssignmentEntity> assignments;
    private List<GovRoleEntity> roles;
    private GovernanceService governance;
    private GitAppService git;

    @BeforeEach
    void setUp() throws Exception {
        packages = new FakePackages();
        audit = new FakeAudit();
        policy = new GovPolicyEntity();
        policy.setTenantId("tenant-a");
        policy.setWorkspaceKey("ws");
        policy.setAppKey("appOne");
        policy.setGitBranch("main");
        assignments = new ArrayList<>();
        roles = new ArrayList<>();
        Path gitDir = tmp.resolve("git");
        Path allowed = tmp.resolve("remotes");
        Files.createDirectories(allowed);
        governance = new GovernanceService(packages,
                new StructuralDiff(),
                repo(GovRevisionRepository.class, Map.of(
                        "save", args -> args[0])),
                repo(GovPolicyRepository.class, Map.of(
                        "findFirstByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> Optional.of(policy),
                        "save", args -> args[0])),
                repo(GovApprovalRepository.class, Map.of(
                        "save", args -> {
                            approval = (GovApprovalEntity) args[0];
                            if (approval.getId() == null) {
                                setId(approval, 7L);
                            }
                            return approval;
                        },
                        "findFirstByTenantIdAndId",
                        args -> Optional.ofNullable(approval))),
                repo(GovApprovalCommentRepository.class, Map.of(
                        "countByTenantIdAndApprovalId", args -> 0L)),
                repo(GovRoleRepository.class, Map.of(
                        "findByTenantIdAndWorkspaceKeyAndAppKey"
                                + "OrderByRoleKeyAsc",
                        args -> roles)),
                repo(GovAssignmentRepository.class, Map.of(
                        "findByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> assignments)),
                audit, gitDir.toString(), allowed.toString());
        git = new GitAppService(packages, governance, audit,
                gitDir.toString());
    }

    @Test
    void approveAfterModelChangeIs409AndStaysPending() {
        Map<String, Object> submitted = governance.submitApproval(
                ALICE, "ws", "appOne", null);
        assertThat(submitted.get("snapshotHash")).isInstanceOf(
                String.class);
        packages.snapshot.put("name", "Changed after submit");

        assertThatThrownBy(() -> governance.decideApproval(
                BOB, 7L, true, null))
                .isInstanceOfSatisfying(DesignException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getErrorCode()).isEqualTo(
                            GovernanceConstants.ERR_SNAPSHOT_STALE);
                });
        assertThat(approval.getStatus()).isEqualTo(
                GovernanceConstants.PENDING);
        assertThat(approval.getDecidedBy()).isNull();
        assertThat(packages.deployCount).isZero();
        assertThat(audit.actions).contains("approval.stale-denied");

        // Reverting to the submitted content (bookkeeping version /
        // timestamp moved on) hashes equal again and deploys.
        packages.snapshot.put("name", "Case Seq");
        packages.snapshot.put("version", 9);
        packages.snapshot.put("updatedAt", "2026-12-23T20:00:00Z");
        Map<String, Object> decided = governance.decideApproval(
                BOB, 7L, true, null);
        assertThat(decided.get("status")).isEqualTo(
                GovernanceConstants.DEPLOYED);
        assertThat(decided.get("snapshotHash")).isEqualTo(
                submitted.get("snapshotHash"));
        assertThat(packages.deployCount).isEqualTo(1);
    }

    @Test
    void approveUnchangedDeploysAndRejectIgnoresDrift()
            throws Exception {
        governance.submitApproval(ALICE, "ws", "appOne", null);
        Map<String, Object> decided = governance.decideApproval(
                BOB, 7L, true, null);
        assertThat(decided.get("status")).isEqualTo(
                GovernanceConstants.DEPLOYED);
        assertThat(packages.deployCount).isEqualTo(1);

        governance.submitApproval(ALICE, "ws", "appOne", null);
        packages.snapshot.put("name", "Changed");
        Map<String, Object> rejected = governance.decideApproval(
                BOB, 7L, false,
                mapper.readTree("{\"reason\":\"not ready\"}"));
        assertThat(rejected.get("status")).isEqualTo(
                GovernanceConstants.REJECTED);
        assertThat(packages.deployCount).isEqualTo(1);
    }

    @Test
    void gitRestoreAndPullDoNotBypassApprovalOrDeploy()
            throws Exception {
        // approvalRequired on: even a full-permission caller is
        // stopped before any commit lookup / fetch / deploy.
        policy.setApprovalRequired(true);
        assertThatThrownBy(() -> git.restore(ALICE, "ws", "appOne",
                "abcd1234"))
                .isInstanceOfSatisfying(DesignException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getErrorCode()).isEqualTo(
                            GovernanceConstants.ERR_APPROVAL_REQUIRED);
                });
        assertThatThrownBy(() -> git.pullRemote(ALICE, "ws", "appOne"))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(409));
        assertThat(audit.actions).contains("git.restore.denied",
                "git.pull.denied");

        // Approval off but edit-only app role: DEPLOY is required.
        policy.setApprovalRequired(false);
        GovRoleEntity editor = new GovRoleEntity();
        editor.setRoleKey("editor");
        editor.setPermissions("view,edit");
        roles.add(editor);
        GovAssignmentEntity assignment = new GovAssignmentEntity();
        assignment.setRoleKey("editor");
        assignment.setSubjectType("user");
        assignment.setSubjectKey("carol");
        assignments.add(assignment);
        assertThatThrownBy(() -> git.restore(CAROL, "ws", "appOne",
                "abcd1234"))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(403));
        assertThatThrownBy(() -> git.pullRemote(CAROL, "ws", "appOne"))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(403));
        assertThat(packages.deployModelCount).isZero();
    }

    @Test
    void gitRemoteValidationBlocksExtAndOutsideLocalPaths()
            throws Exception {
        Path allowed = tmp.resolve("remotes");
        Path base = tmp.resolve("git");
        List<String> rejected = List.of(
                "ext::sh -c id",
                "ext::id",
                "fd::17",
                "file:///etc/passwd",
                "ftp://example.com/repo.git",
                "--upload-pack=touch /tmp/pwned",
                "../other-tenant/ws/app.git",
                "relative/repo.git",
                "/etc/repo.git",
                allowed.toString(),
                base.resolve("other-tenant/ws/app.git").toString(),
                "https://user:pass@example.com/repo.git");
        for (String remote : rejected) {
            assertThatThrownBy(() -> GovernanceService
                    .validateRemoteUrl(remote, allowed, base))
                    .as(remote)
                    .isInstanceOfSatisfying(DesignException.class,
                            e -> assertThat(e.getStatus())
                                    .isEqualTo(400));
        }
        // Symlink inside the allowed dir pointing outside it.
        Path outside = tmp.resolve("outside");
        Files.createDirectories(outside);
        Files.createSymbolicLink(allowed.resolve("link"), outside);
        assertThatThrownBy(() -> GovernanceService.validateRemoteUrl(
                allowed.resolve("link/repo.git").toString(),
                allowed, base))
                .isInstanceOf(DesignException.class);

        assertThat(GovernanceService.validateRemoteUrl(
                allowed.resolve("repo.git").toString(), allowed, base))
                .isEqualTo(allowed.resolve("repo.git").toString());
        assertThat(GovernanceService.validateRemoteUrl(
                "https://example.com/repo.git", allowed, base))
                .isEqualTo("https://example.com/repo.git");
        assertThat(GovernanceService.validateRemoteUrl(
                "git@example.com:org/repo.git", allowed, base))
                .isEqualTo("git@example.com:org/repo.git");
        assertThat(GovernanceService.validateRemoteUrl(
                "ssh://git@example.com/repo.git", allowed, base))
                .isEqualTo("ssh://git@example.com/repo.git");
        assertThat(GovernanceService.validateRemoteUrl(
                null, allowed, base)).isNull();
    }

    @Test
    void savePolicyValidatesRemoteAndBranch() throws Exception {
        assertThatThrownBy(() -> governance.savePolicy(ALICE, "ws",
                "appOne", mapper.readTree(
                        "{\"gitRemoteUrl\":\"ext::id\"}")))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(400));
        for (String branch : List.of("-evil", "a..b", "a//b", "a/.b",
                "a.", "a.lock", "a b", "a~1", "../evil", "")) {
            assertThatThrownBy(() -> GovernanceService
                    .validateBranch(branch))
                    .as(branch)
                    .isInstanceOf(DesignException.class);
        }
        assertThatThrownBy(() -> governance.savePolicy(ALICE, "ws",
                "appOne", mapper.readTree(
                        "{\"gitBranch\":\"-evil\"}")))
                .isInstanceOf(DesignException.class);
        Map<String, Object> saved = governance.savePolicy(ALICE,
                "ws", "appOne", mapper.readTree(
                        "{\"gitBranch\":\"feature/x-1.2\","
                                + "\"gitRemoteUrl\":\""
                                + tmp.resolve("remotes/repo.git")
                                + "\"}"));
        assertThat(saved.get("gitBranch")).isEqualTo("feature/x-1.2");
        assertThat(GovernanceService.validateBranch("release_1"))
                .isEqualTo("release_1");
    }

    private static void setId(Object entity, long id) {
        try {
            Field field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T repo(Class<T> type,
                              Map<String,
                                      Function<Object[], Object>>
                                      handlers) {
        return (T) Proxy.newProxyInstance(
                GovernanceP0RegressionTest.class.getClassLoader(),
                new Class<?>[] {type},
                (proxy, method, args) -> {
                    Function<Object[], Object> handler =
                            handlers.get(method.getName());
                    if (handler != null) {
                        return handler.apply(args == null
                                ? new Object[0] : args);
                    }
                    Class<?> result = method.getReturnType();
                    if (result == Optional.class) {
                        return Optional.empty();
                    }
                    if (List.class.isAssignableFrom(result)) {
                        return List.of();
                    }
                    if (result == long.class) {
                        return 0L;
                    }
                    if (result == int.class) {
                        return 0;
                    }
                    if (result == boolean.class) {
                        return false;
                    }
                    return null;
                });
    }

    private final class FakePackages implements AppPackages {
        private final ObjectNode snapshot = mapper.createObjectNode()
                .put("key", "caseSeq").put("name", "Case Seq")
                .put("start", 1).put("version", 1)
                .put("updatedAt", "2026-12-23T19:00:00Z");
        private int deployCount;
        private int deployModelCount;

        @Override
        public Map<String, Object> deploy(String tenantId,
                                          String appKey,
                                          String workspaceKey,
                                          String actor) {
            deployCount++;
            return Map.of("version", 3);
        }

        @Override
        public List<ModelRef> appModelRefs(String tenantId,
                                           String appKey,
                                           String workspaceKey) {
            return List.of(new ModelRef("sequence", "caseSeq",
                    "caseSeq", "Case Seq", 1, "ws", "appOne"));
        }

        @Override
        public String appWorkspace(String tenantId, String appKey,
                                   String workspaceKey) {
            return "ws";
        }

        @Override
        public JsonNode snapshotModel(String tenantId, String type,
                                      String refKey) {
            return snapshot.deepCopy();
        }

        @Override
        public Integer deployModelSnapshot(String tenantId,
                                           String type, String refKey,
                                           JsonNode snapshot,
                                           String actor) {
            deployModelCount++;
            return 1;
        }

        @Override
        public Map<String, JsonNode> deployedSnapshots(
                String tenantId, String appKey, String workspaceKey) {
            return Map.of();
        }
    }

    private static final class FakeAudit implements AuditTrail {
        private final List<String> actions = new ArrayList<>();

        @Override
        public Long record(AuditEvent event) {
            actions.add(event.action());
            return 1L;
        }

        @Override
        public Long record(String tenant, String category,
                           String action, String actor,
                           String resourceType, String resourceId,
                           String outcome, String detail) {
            actions.add(action);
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
                                Map<String, Object> payload,
                                String correlationId) {
            return 1L;
        }

        @Override
        public Set<Long> mirroredSourceIds(String tenantId,
                                           String source) {
            return Set.of();
        }
    }
}
