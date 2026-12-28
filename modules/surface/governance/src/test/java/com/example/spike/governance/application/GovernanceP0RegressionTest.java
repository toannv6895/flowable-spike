package com.example.spike.governance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.net.InetAddress;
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
import com.example.spike.governance.infrastructure.persistence.GovDesignerSeedEntity;
import com.example.spike.governance.infrastructure.persistence.GovDesignerSeedRepository;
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
 *
 * <p>2026-12-23 governance fail-open closure: fixtures no longer
 * rely on "no assignment = all permissions". setUp bootstraps
 * alice as owner-admin explicitly and assigns bob an approver
 * role — the same shape production apps now have from creation.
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
    private List<GovDesignerSeedEntity> designerSeeds;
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
        designerSeeds = new ArrayList<>();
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
                        args -> roles.stream()
                                .filter(r -> r.getTenantId()
                                                .equals(args[0])
                                        && r.getWorkspaceKey()
                                                .equals(args[1])
                                        && r.getAppKey()
                                                .equals(args[2]))
                                .toList(),
                        "findFirstByTenantIdAndWorkspaceKeyAndAppKey"
                                + "AndRoleKey",
                        args -> roles.stream()
                                .filter(r -> r.getTenantId()
                                                .equals(args[0])
                                        && r.getWorkspaceKey()
                                                .equals(args[1])
                                        && r.getAppKey()
                                                .equals(args[2])
                                        && r.getRoleKey()
                                                .equals(args[3]))
                                .findFirst(),
                        "save", args -> {
                            GovRoleEntity role =
                                    (GovRoleEntity) args[0];
                            if (!roles.contains(role)) {
                                roles.add(role);
                            }
                            return role;
                        },
                        "delete", args -> {
                            roles.remove(args[0]);
                            return null;
                        })),
                repo(GovAssignmentRepository.class, Map.of(
                        "findByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> assignments.stream()
                                .filter(a -> a.getTenantId()
                                                .equals(args[0])
                                        && a.getWorkspaceKey()
                                                .equals(args[1])
                                        && a.getAppKey()
                                                .equals(args[2]))
                                .toList(),
                        "save", args -> {
                            GovAssignmentEntity a =
                                    (GovAssignmentEntity) args[0];
                            if (!assignments.contains(a)) {
                                assignments.add(a);
                            }
                            return a;
                        },
                        "saveAndFlush", args -> {
                            GovAssignmentEntity a =
                                    (GovAssignmentEntity) args[0];
                            if (!assignments.contains(a)) {
                                assignments.add(a);
                            }
                            return a;
                        },
                        "delete", args -> {
                            assignments.remove(args[0]);
                            return null;
                        })),
                repo(GovDesignerSeedRepository.class, Map.of(
                        "findByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> designerSeeds.stream()
                                .filter(m -> m.getTenantId()
                                                .equals(args[0])
                                        && m.getWorkspaceKey()
                                                .equals(args[1])
                                        && m.getAppKey()
                                                .equals(args[2]))
                                .findFirst(),
                        "saveAndFlush", args -> {
                            GovDesignerSeedEntity m =
                                    (GovDesignerSeedEntity) args[0];
                            if (!designerSeeds.contains(m)) {
                                designerSeeds.add(m);
                            }
                            return m;
                        })),
                audit, gitDir.toString(), allowed.toString(),
                "group:admin");
        git = new GitAppService(packages, governance, audit,
                gitDir.toString());
        // Explicit owner bootstrap (alice) + approver assignment
        // (bob): no test may rely on unassigned = all permissions.
        governance.bootstrapOwner(ALICE, "ws", "appOne",
                "app-create");
        governance.saveRole(ALICE, "ws", "appOne", mapper.readTree(
                "{\"key\":\"approver\",\"name\":\"Approver\","
                + "\"permissions\":[\"view\",\"approve\"]}"));
        governance.assignRole(ALICE, "ws", "appOne", mapper.readTree(
                "{\"roleKey\":\"approver\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"bob\"}"));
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
        editor.setTenantId("tenant-a");
        editor.setWorkspaceKey("ws");
        editor.setAppKey("appOne");
        editor.setRoleKey("editor");
        editor.setPermissions("view,edit");
        roles.add(editor);
        GovAssignmentEntity assignment = new GovAssignmentEntity();
        assignment.setTenantId("tenant-a");
        assignment.setWorkspaceKey("ws");
        assignment.setAppKey("appOne");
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
                "http://example.com/repo.git",
                "http://169.254.169.254/latest/meta-data/",
                "git://127.0.0.1/repo.git",
                "ssh://git@example.com/repo.git",
                "ssh://git@-oProxyCommand=id/repo.git",
                "git@example.com:org/repo.git",
                "git@-oProxyCommand=id:repo.git",
                "--upload-pack=touch /tmp/pwned",
                "../other-tenant/ws/app.git",
                "relative/repo.git",
                "/etc/repo.git",
                allowed.toString(),
                allowed.resolve("repo.git").toString(),
                allowed.resolve("tenant-b/repo.git").toString(),
                base.resolve("tenant-a/ws/app.git").toString(),
                "https://user:pass@example.com/repo.git",
                "https://token@example.com/repo.git",
                "https://example.com/repo.git?token=secret",
                "https://example.com/repo.git#frag",
                "https://-oProxyCommand=id/repo.git",
                "https://example.com:0/repo.git",
                "https://example.com:99999/repo.git",
                "https://exa_mple.com/repo.git",
                "https:///repo.git",
                "https://example.com\\@evil.example/repo.git",
                "https://[fe80::1%25eth0]/repo.git");
        for (String remote : rejected) {
            assertThatThrownBy(() -> GovernanceService
                    .validateRemoteUrl(remote, "tenant-a", allowed,
                            base, false, false))
                    .as(remote)
                    .isInstanceOfSatisfying(DesignException.class,
                            e -> assertThat(e.getStatus())
                                    .isEqualTo(400));
        }
        // Local-path remotes off by default (no allowed dir).
        assertThatThrownBy(() -> GovernanceService.validateRemoteUrl(
                allowed.resolve("tenant-a/repo.git").toString(),
                "tenant-a", null, base, false, false))
                .isInstanceOf(DesignException.class);
        // Local-path in production needs the explicit operator flag.
        assertThatThrownBy(() -> GovernanceService.validateRemoteUrl(
                allowed.resolve("tenant-a/repo.git").toString(),
                "tenant-a", allowed, base, true, false))
                .isInstanceOf(DesignException.class);
        // Symlink inside the tenant dir pointing outside it.
        Path tenantDir = allowed.resolve("tenant-a");
        Files.createDirectories(tenantDir);
        Path outside = tmp.resolve("outside");
        Files.createDirectories(outside);
        Files.createSymbolicLink(tenantDir.resolve("link"), outside);
        assertThatThrownBy(() -> GovernanceService.validateRemoteUrl(
                tenantDir.resolve("link/repo.git").toString(),
                "tenant-a", allowed, base, false, false))
                .isInstanceOf(DesignException.class);

        assertThat(GovernanceService.validateRemoteUrl(
                tenantDir.resolve("repo.git").toString(), "tenant-a",
                allowed, base, false, false).remote())
                .isEqualTo(tenantDir.resolve("repo.git").toString());
        assertThat(GovernanceService.validateRemoteUrl(
                tenantDir.resolve("repo.git").toString(), "tenant-a",
                allowed, base, true, true).https()).isFalse();
        var https = GovernanceService.validateRemoteUrl(
                "https://Example.COM./org/repo.git", "tenant-a",
                allowed, base, false, false);
        assertThat(https.https()).isTrue();
        assertThat(https.host()).isEqualTo("example.com");
        assertThat(https.port()).isEqualTo(443);
    }

    @Test
    void savePolicyValidatesRemoteAndBranch() throws Exception {
        assertThatThrownBy(() -> governance.savePolicy(ALICE, "ws",
                "appOne", mapper.readTree(
                        "{\"gitRemoteUrl\":\"ext::id\"}")))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(400));
        for (String branch : List.of("-evil", "--upload-pack=id",
                "a..b", "a//b", "a/.b", "a.", "a.lock", "a/b.lock/c",
                "a b", "a~1", "../evil", "", "HEAD",
                "refs/heads/main", "refs/tags/x")) {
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
                                + tmp.resolve("remotes/tenant-a/repo.git")
                                + "\"}"));
        assertThat(saved.get("gitBranch")).isEqualTo("feature/x-1.2");
        assertThat(GovernanceService.validateBranch("release_1"))
                .isEqualTo("release_1");
    }

    @Test
    void httpsEgressResolveCheckAndAllowlist() throws Exception {
        Map<String, InetAddress[]> dns = Map.of(
                "public.example", new InetAddress[] {
                        InetAddress.getByName("93.184.216.34")},
                "private.example", new InetAddress[] {
                        InetAddress.getByName("10.0.0.5")},
                "mixed.example", new InetAddress[] {
                        InetAddress.getByName("93.184.216.34"),
                        InetAddress.getByName("127.0.0.1")},
                "metadata.example", new InetAddress[] {
                        InetAddress.getByName("169.254.169.254")});
        GovernanceService.GitHostResolver resolver = host -> {
            InetAddress[] found = dns.get(host);
            if (found == null) {
                throw new java.net.UnknownHostException(host);
            }
            return found;
        };
        // Dev, no allowlist: public passes, non-public blocked.
        GovernanceService dev = governanceWith("", false, resolver);
        dev.checkHttpsEgress(https("https://public.example/r.git"));
        for (String host : List.of("private.example",
                "mixed.example", "metadata.example",
                "metadata.google.internal")) {
            assertThatThrownBy(() -> dev.checkHttpsEgress(
                    https("https://" + host + "/r.git")))
                    .as(host).isInstanceOf(DesignException.class);
        }
        assertThatThrownBy(() -> dev.checkHttpsEgress(
                https("https://169.254.169.254/r.git")))
                .isInstanceOf(DesignException.class);
        assertThatThrownBy(() -> dev.checkHttpsEgress(
                https("https://127.0.0.1/r.git")))
                .isInstanceOf(DesignException.class);
        // Allowlisted private passes; metadata never does.
        GovernanceService allow = governanceWith(
                "private.example,metadata.example", false, resolver);
        allow.checkHttpsEgress(https("https://private.example/r.git"));
        assertThatThrownBy(() -> allow.checkHttpsEgress(
                https("https://metadata.example/r.git")))
                .isInstanceOf(DesignException.class);
        // Host-only allowlist entry matches port 443 only.
        assertThatThrownBy(() -> allow.checkHttpsEgress(
                https("https://private.example:8443/r.git")))
                .isInstanceOf(DesignException.class);
        // Production: empty allowlist blocks even public hosts.
        GovernanceService prod = governanceWith("", true, resolver);
        assertThatThrownBy(() -> prod.checkHttpsEgress(
                https("https://public.example/r.git")))
                .isInstanceOf(DesignException.class);
        GovernanceService prodAllow = governanceWith(
                "public.example:443", true, resolver);
        prodAllow.checkHttpsEgress(
                https("https://public.example/r.git"));
    }

    private GovernanceService.ValidatedRemote https(String url) {
        return GovernanceService.validateRemoteUrl(url, "tenant-a",
                null, tmp.resolve("git"), false, false);
    }

    private GovernanceService governanceWith(
            String allowedHosts, boolean production,
            GovernanceService.GitHostResolver resolver) {
        return new GovernanceService(packages, new StructuralDiff(),
                repo(GovRevisionRepository.class, Map.of()),
                repo(GovPolicyRepository.class, Map.of(
                        "findFirstByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> Optional.of(policy),
                        "save", args -> args[0])),
                repo(GovApprovalRepository.class, Map.of()),
                repo(GovApprovalCommentRepository.class, Map.of()),
                repo(GovRoleRepository.class, Map.of()),
                repo(GovAssignmentRepository.class, Map.of()),
                repo(GovDesignerSeedRepository.class, Map.of()),
                audit, tmp.resolve("git").toString(),
                tmp.resolve("remotes").toString(), allowedHosts,
                production, false, resolver, "group:admin");
    }

    @Test
    void legacyInvalidPolicyBlockedWithoutSpawningGit() {
        List<String[]> cases = List.of(
                new String[] {"ext::sh -c id", "main"},
                new String[] {"fd::17", "main"},
                new String[] {"http://169.254.169.254/", "main"},
                new String[] {"ssh://git@10.0.0.1/repo.git", "main"},
                new String[] {"git@10.0.0.1:repo.git", "main"},
                new String[] {"https://token@example.com/r.git",
                        "main"},
                new String[] {tmp.resolve(
                        "remotes/tenant-b/repo.git").toString(),
                        "main"},
                new String[] {"https://example.com/r.git", "-evil"},
                new String[] {"https://example.com/r.git",
                        "--upload-pack=id"});
        for (String[] testCase : cases) {
            policy.setGitRemoteUrl(testCase[0]);
            policy.setGitBranch(testCase[1]);
            audit.outcomes.clear();
            Map<String, Object> pushed = git.pushRemote(ALICE, "ws",
                    "appOne");
            Map<String, Object> pulled = git.pullRemote(ALICE, "ws",
                    "appOne");
            assertThat(pushed.get("status")).as(testCase[0])
                    .isEqualTo("BLOCKED");
            assertThat(pulled.get("status")).as(testCase[0])
                    .isEqualTo("BLOCKED");
            assertThat(audit.outcomes).as(testCase[0])
                    .contains("git.push.denied:DENY",
                            "git.pull.denied:DENY");
        }
        assertThat(git.gitSpawnCount()).isZero();
    }

    @Test
    void localPushPullRealAndRemoteHooksDoNotRun() throws Exception {
        Path remote = tmp.resolve("remotes/tenant-a/remote.git");
        Files.createDirectories(remote.getParent());
        runGit(null, "init", "--bare", "-b", "main",
                remote.toString());
        Path marker = tmp.resolve("hook-marker");
        Path hook = remote.resolve("hooks/post-receive");
        Files.writeString(hook, "#!/bin/sh\ntouch " + marker + "\n");
        hook.toFile().setExecutable(true);
        git.commit(ALICE, "ws", "appOne", null);
        policy.setGitRemoteUrl(remote.toString());
        policy.setGitBranch("main");
        Map<String, Object> pushed = git.pushRemote(ALICE, "ws",
                "appOne");
        assertThat(pushed.get("status")).isEqualTo("PUSHED");
        assertThat(marker).doesNotExist();
        Map<String, Object> pulled = git.pullRemote(ALICE, "ws",
                "appOne");
        assertThat(pulled.get("status")).isEqualTo("UP_TO_DATE");
        assertThat(marker).doesNotExist();
    }

    @Test
    void poisonedRepoConfigInsteadOfBlocked() throws Exception {
        Path remote = tmp.resolve("remotes/tenant-a/remote.git");
        Files.createDirectories(remote.getParent());
        runGit(null, "init", "--bare", "-b", "main",
                remote.toString());
        git.commit(ALICE, "ws", "appOne", null);
        policy.setGitRemoteUrl(remote.toString());
        policy.setGitBranch("main");
        Path marker = tmp.resolve("instead-marker");
        Path bare = tmp.resolve("git/tenant-a/ws/appOne.git");
        Files.writeString(bare.resolve("config"),
                Files.readString(bare.resolve("config"))
                        + "[url \"ext::sh -c touch " + marker
                        + "\"]\n\tinsteadOf = " + remote + "\n");
        Map<String, Object> pushed = git.pushRemote(ALICE, "ws",
                "appOne");
        assertThat(pushed.get("status")).isEqualTo("BLOCKED");
        assertThat(marker).doesNotExist();
    }

    @Test
    void gitProcessHardeningAndRealTimeout() throws Exception {
        Path capture = tmp.resolve("fake-git-capture.txt");
        Path fake = tmp.resolve("fake-git.sh");
        Files.writeString(fake, "#!/bin/sh\n"
                + "{ echo \"ARGS:$*\"; env | grep -E "
                + "'^(GIT_|SSH_)' | sort; } > " + capture + "\n"
                + "echo main\\tabc123\n");
        fake.toFile().setExecutable(true);
        Files.createDirectories(
                tmp.resolve("git/tenant-a/ws/appOne.git"));
        GitAppService fakeGit = new GitAppService(packages,
                governance, audit, tmp.resolve("git").toString(),
                fake.toString(), 5);
        fakeGit.branches(ALICE, "ws", "appOne");
        String seen = Files.readString(capture);
        assertThat(seen).contains("protocol.allow=never",
                "protocol.https.allow=always",
                "protocol.file.allow=never",
                "protocol.ext.allow=never",
                "protocol.ssh.allow=never",
                "credential.helper=",
                "core.hooksPath=",
                "core.fsmonitor=",
                "http.followRedirects=false",
                "GIT_TERMINAL_PROMPT=0",
                "GIT_CONFIG_NOSYSTEM=1",
                "GIT_CONFIG_GLOBAL=/dev/null");
        assertThat(seen).doesNotContain("GIT_SSH_COMMAND",
                "GIT_CONFIG_COUNT", "SSH_AUTH_SOCK");

        Path slow = tmp.resolve("slow-git.sh");
        Files.writeString(slow, "#!/bin/sh\nsleep 10\n");
        slow.toFile().setExecutable(true);
        GitAppService slowGit = new GitAppService(packages,
                governance, audit, tmp.resolve("git").toString(),
                slow.toString(), 1);
        long started = System.nanoTime();
        slowGit.branches(ALICE, "ws", "appOne");
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(elapsedMs).isLessThan(5000);
    }

    @Test
    void gitSecretRefGrammarAndRemoteRedaction() throws Exception {
        for (String ref : List.of("plain-value",
                "secret://env/FOO", "secret://vault/a/b",
                "secret://aws/name", "secret://git/token",
                "secret://", "secret://a b")) {
            assertThatThrownBy(() -> governance.savePolicy(ALICE,
                    "ws", "appOne", mapper.readTree(
                            "{\"gitSecretRef\":\"" + ref + "\"}")))
                    .as(ref).isInstanceOf(DesignException.class);
        }
        Map<String, Object> saved = governance.savePolicy(ALICE,
                "ws", "appOne", mapper.readTree(
                        "{\"gitSecretRef\":\"secret://git-token\"}"));
        assertThat(saved.get("gitSecretRef"))
                .isEqualTo("secret://git-token");
        policy.setGitRemoteUrl(
                "https://token@example.com/repo.git?token=secret");
        Map<String, Object> view = governance.policy(ALICE, "ws",
                "appOne");
        assertThat(view.get("gitRemoteUrl"))
                .isEqualTo("https://example.com/repo.git");
        assertThat(git.status(ALICE, "ws", "appOne")
                .get("remoteUrl"))
                .isEqualTo("https://example.com/repo.git");
    }

    private void runGit(Path dir, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git"));
        if (dir != null) {
            command.add("-C");
            command.add(dir.toString());
        }
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true).start();
        String out = new String(process.getInputStream()
                .readAllBytes(), java.nio.charset.StandardCharsets
                        .UTF_8);
        assertThat(process.waitFor()).as(out).isEqualTo(0);
    }

    // --- 2026-12-23 governance fail-open closure ---

    private void clearAssignments() {
        assignments.clear();
        roles.clear();
        designerSeeds.clear();
        audit.actions.clear();
        audit.outcomes.clear();
        audit.details.clear();
    }

    @Test
    void unassignedAppGrantsNothingExceptGlobalAdmin() {
        clearAssignments();
        var write = new EngineAccess.Identity("dave", "tenant-a",
                Set.of("access-modeling-write"));
        var read = new EngineAccess.Identity("erin", "tenant-a",
                Set.of("access-design"));
        var emptyGroups = new EngineAccess.Identity("frank",
                "tenant-a", Set.of());
        var nullGroups = new EngineAccess.Identity("gina",
                "tenant-a", null);
        var globalAdmin = new EngineAccess.Identity("root",
                "tenant-a", Set.of("admin"));
        for (var actor : List.of(write, read, emptyGroups,
                nullGroups)) {
            assertThat(governance.appPermissions(actor, "ws",
                    "appOne")).as(actor.userId()).isEmpty();
            assertThat(governance.hasAppPermission(actor, "ws",
                    "appOne", GovernanceConstants.VIEW)).isFalse();
        }
        assertThat(governance.appPermissions(globalAdmin, "ws",
                "appOne"))
                .containsExactlyInAnyOrderElementsOf(
                        GovernanceConstants.PERMISSIONS);
        // Direct access: 403 + audited DENY. List probe: no audit.
        int auditsBefore = audit.actions.size();
        assertThat(governance.hasAppPermission(write, "ws", "appOne",
                GovernanceConstants.VIEW)).isFalse();
        assertThat(audit.actions).hasSize(auditsBefore);
        assertThatThrownBy(() -> governance.requireAppPermission(
                write, "ws", "appOne", GovernanceConstants.VIEW))
                .isInstanceOfSatisfying(DesignException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getErrorCode()).isEqualTo(
                            GovernanceConstants.ERR_FORBIDDEN);
                });
        assertThat(audit.actions)
                .contains("app-permission.denied");
        assertThat(audit.outcomes).anyMatch(o -> o.endsWith(":DENY"));
    }

    @Test
    void seedDesignerAssignmentsDefaultWorkspaceOnly() {
        // QA28-F-2: default-workspace app gets explicit
        // designer (view+edit) / viewer (view) group assignments;
        // other workspaces stay assignment-only. FakePackages
        // resolves appWorkspace to the passed workspace.
        clearAssignments();
        assertThat(governance.seedDesignerAssignments("tenant-a",
                "ws", "appOne")).isFalse();
        assertThat(assignments).isEmpty();
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isTrue();
        var designer = new EngineAccess.Identity("dave",
                "tenant-a", Set.of("access-design",
                        "access-modeling-write", "access-forms"));
        assertThat(governance.appPermissions(designer,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .containsExactlyInAnyOrder(
                        GovernanceConstants.VIEW,
                        GovernanceConstants.EDIT);
        var viewer = new EngineAccess.Identity("erin", "tenant-a",
                Set.of("access-forms"));
        assertThat(governance.appPermissions(viewer,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .containsExactly(GovernanceConstants.VIEW);
        var outsider = new EngineAccess.Identity("frank",
                "tenant-a", Set.of("access-work"));
        assertThat(governance.appPermissions(outsider,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isEmpty();
        // Idempotent: second seed creates nothing new.
        int size = assignments.size();
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(assignments).hasSize(size);
        assertThat(audit.actions).contains(
                GovernanceConstants.AUDIT_SEED_DESIGNER);
    }

    @Test
    void seedDesignerAssignmentsOptOutSurvivesBackfill() {
        // SEC-3 repro: admin deletes the seed roles/assignments,
        // the next boot backfill must not resurrect them.
        clearAssignments();
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isTrue();
        assertThat(assignments).hasSize(4);
        // Admin opt-out: delete both seed roles (deleteRole also
        // removes their assignments).
        var root = new EngineAccess.Identity("root", "tenant-a",
                Set.of("admin"));
        governance.deleteRole(root,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne",
                GovernanceConstants.ROLE_APP_DESIGNER);
        governance.deleteRole(root,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne",
                GovernanceConstants.ROLE_APP_VIEWER);
        assertThat(assignments).isEmpty();
        assertThat(audit.actions).contains(
                GovernanceConstants.AUDIT_SEED_DESIGNER_OPT_OUT);
        // Next boot / backfill pass: no resurrection, ever.
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(assignments).isEmpty();
        assertThat(designerSeeds).hasSize(1);
    }

    @Test
    void seedDesignerAssignmentsPartialDeleteNotToppedUp() {
        // Admin removes only the viewer seed; designer stays and
        // the viewer seed must not come back on the next boot.
        clearAssignments();
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isTrue();
        var root = new EngineAccess.Identity("root", "tenant-a",
                Set.of("admin"));
        governance.deleteRole(root,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne",
                GovernanceConstants.ROLE_APP_VIEWER);
        assertThat(assignments).hasSize(1);
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(assignments).hasSize(1);
        assertThat(assignments.get(0).getSubjectKey())
                .isEqualTo("access-modeling-write");
        var viewer = new EngineAccess.Identity("erin", "tenant-a",
                Set.of("access-forms"));
        assertThat(governance.appPermissions(viewer,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isEmpty();
    }

    @Test
    void seedDesignerAssignmentsAdoptsExistingSeed() {
        // DB seeded before SEC-3 (no marker), admin already
        // deleted 3 of 4 seed assignments pre-fix: adopt as
        // already-seeded, top up nothing, later delete durable.
        clearAssignments();
        GovRoleEntity designer = new GovRoleEntity();
        designer.setTenantId("tenant-a");
        designer.setWorkspaceKey(
                GovernanceConstants.DEFAULT_WORKSPACE);
        designer.setAppKey("appOne");
        designer.setRoleKey(GovernanceConstants.ROLE_APP_DESIGNER);
        designer.setPermissions("view,edit");
        roles.add(designer);
        GovAssignmentEntity seed = new GovAssignmentEntity();
        seed.setTenantId("tenant-a");
        seed.setWorkspaceKey(GovernanceConstants.DEFAULT_WORKSPACE);
        seed.setAppKey("appOne");
        seed.setRoleKey(GovernanceConstants.ROLE_APP_DESIGNER);
        seed.setSubjectType("group");
        seed.setSubjectKey("access-modeling-write");
        assignments.add(seed);
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(assignments).hasSize(1);
        assertThat(designerSeeds).hasSize(1);
        assertThat(designerSeeds.get(0).getSource()).isEqualTo(
                GovernanceConstants.SEED_SOURCE_ADOPTED);
        var root = new EngineAccess.Identity("root", "tenant-a",
                Set.of("admin"));
        governance.deleteRole(root,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne",
                GovernanceConstants.ROLE_APP_DESIGNER);
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(assignments).isEmpty();
    }

    @Test
    void seedDesignerAssignmentsOptOutIsPerTenantApp() {
        // Opt-out in tenant-a must not block the one-time seed
        // of a new tenant/app, and vice versa.
        clearAssignments();
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isTrue();
        var root = new EngineAccess.Identity("root", "tenant-a",
                Set.of("admin"));
        governance.deleteRole(root,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne",
                GovernanceConstants.ROLE_APP_DESIGNER);
        governance.deleteRole(root,
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne",
                GovernanceConstants.ROLE_APP_VIEWER);
        // New tenant seeds exactly once.
        assertThat(governance.seedDesignerAssignments("tenant-b",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isTrue();
        assertThat(governance.seedDesignerAssignments("tenant-b",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(assignments.stream()
                .filter(a -> "tenant-b".equals(a.getTenantId()))
                .count()).isEqualTo(4);
        // New app in the opted-out tenant also seeds once.
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appTwo"))
                .isTrue();
        // Opted-out app stays opted out.
        assertThat(governance.seedDesignerAssignments("tenant-a",
                GovernanceConstants.DEFAULT_WORKSPACE, "appOne"))
                .isFalse();
        assertThat(assignments.stream()
                .filter(a -> "tenant-a".equals(a.getTenantId())
                        && "appOne".equals(a.getAppKey()))
                .count()).isZero();
        assertThat(designerSeeds).hasSize(3);
    }

    @Test
    void bootstrapOwnerIsExplicitIdempotentAndRaceSafe()
            throws Exception {
        clearAssignments();
        assertThat(governance.bootstrapOwner(ALICE, "ws", "appOne",
                "app-create")).isTrue();
        assertThat(governance.bootstrapOwner(ALICE, "ws", "appOne",
                "app-create")).isFalse();
        assertThat(governance.bootstrapOwner(BOB, "ws", "appOne",
                "app-create")).isFalse();
        assertThat(assignments).hasSize(1);
        assertThat(assignments.get(0).getSubjectKey())
                .isEqualTo("alice");
        assertThat(governance.appPermissions(ALICE, "ws", "appOne"))
                .containsExactlyInAnyOrderElementsOf(
                        GovernanceConstants.PERMISSIONS);
        assertThat(governance.appPermissions(BOB, "ws", "appOne"))
                .isEmpty();
        assertThat(audit.actions.stream()
                .filter(GovernanceConstants.AUDIT_BOOTSTRAP_OWNER
                        ::equals).count()).isEqualTo(1);

        // Race: concurrent first-creates -> exactly one owner.
        clearAssignments();
        int threads = 8;
        var pool = java.util.concurrent.Executors
                .newFixedThreadPool(threads);
        var latch = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<Boolean>> futures =
                new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String user = "racer" + i;
            futures.add(pool.submit(() -> {
                latch.await();
                return governance.bootstrapOwner(
                        new EngineAccess.Identity(user, "tenant-a",
                                Set.of("access-modeling-write")),
                        "ws", "appOne", "app-create");
            }));
        }
        latch.countDown();
        int winners = 0;
        for (var future : futures) {
            if (future.get()) {
                winners++;
            }
        }
        pool.shutdown();
        assertThat(winners).isEqualTo(1);
        assertThat(assignments).hasSize(1);
        assertThat(audit.actions.stream()
                .filter(GovernanceConstants.AUDIT_BOOTSTRAP_OWNER
                        ::equals).count()).isEqualTo(1);
    }

    @Test
    void assignRoleNoLongerSelfGrantsAdmin() throws Exception {
        // alice is owner from setUp; assigning viewer to carol must
        // not add any other assignment (old implicit bootstrap).
        governance.saveRole(ALICE, "ws", "appOne", mapper.readTree(
                "{\"key\":\"viewer\",\"permissions\":[\"view\"]}"));
        governance.assignRole(ALICE, "ws", "appOne", mapper.readTree(
                "{\"roleKey\":\"viewer\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"carol\"}"));
        assertThat(assignments.stream()
                .map(a -> a.getSubjectType() + ":"
                        + a.getSubjectKey() + "@" + a.getRoleKey()))
                .containsExactlyInAnyOrder("user:alice@appAdmin",
                        "user:bob@approver", "user:carol@viewer");
        // Global admin assigning does not self-assign either.
        var root = new EngineAccess.Identity("root", "tenant-a",
                Set.of("admin"));
        governance.assignRole(root, "ws", "appOne", mapper.readTree(
                "{\"roleKey\":\"viewer\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"dave\"}"));
        assertThat(assignments.stream()
                .map(GovAssignmentEntity::getSubjectKey))
                .doesNotContain("root");
        // Unassigned write user cannot assign (no first-touch win).
        var mallory = new EngineAccess.Identity("mallory",
                "tenant-a", Set.of("access-modeling-write"));
        assertThatThrownBy(() -> governance.assignRole(mallory, "ws",
                "appOne", mapper.readTree(
                        "{\"roleKey\":\"viewer\","
                        + "\"subjectType\":\"user\","
                        + "\"subjectKey\":\"mallory\"}")))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(403));
    }

    @Test
    void lastAdminCannotBeDeletedOrDowngraded() throws Exception {
        var root = new EngineAccess.Identity("root", "tenant-a",
                Set.of("admin"));
        // alice holds the only admin assignment (appAdmin).
        assertThatThrownBy(() -> governance.deleteRole(ALICE, "ws",
                "appOne", "appAdmin"))
                .isInstanceOfSatisfying(DesignException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getErrorCode()).isEqualTo(
                            GovernanceConstants.ERR_CONFLICT);
                });
        // Global admin is bound by the same guard.
        assertThatThrownBy(() -> governance.deleteRole(root, "ws",
                "appOne", "appAdmin"))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(409));
        // Downgrading the sole admin role is blocked too.
        assertThatThrownBy(() -> governance.saveRole(ALICE, "ws",
                "appOne", mapper.readTree(
                        "{\"key\":\"appAdmin\",\"permissions\":"
                        + "[\"view\"]}")))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(409));
        assertThat(audit.actions).contains("role.delete",
                "role.save");
        assertThat(audit.outcomes).anyMatch(o -> o.endsWith(":DENY"));
        // A second admin source unblocks downgrade/delete of the
        // first; the new last admin is then protected in turn.
        governance.saveRole(ALICE, "ws", "appOne", mapper.readTree(
                "{\"key\":\"owner2\",\"permissions\":[\"admin\"]}"));
        governance.assignRole(ALICE, "ws", "appOne", mapper.readTree(
                "{\"roleKey\":\"owner2\",\"subjectType\":\"group\","
                + "\"subjectKey\":\"app-owners\"}"));
        governance.saveRole(ALICE, "ws", "appOne", mapper.readTree(
                "{\"key\":\"appAdmin\",\"permissions\":[\"view\"]}"));
        // alice just downgraded her own role to view-only, so the
        // last-admin probe runs as global admin (still 409).
        assertThatThrownBy(() -> governance.deleteRole(root, "ws",
                "appOne", "owner2"))
                .isInstanceOfSatisfying(DesignException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(409));
        governance.deleteRole(root, "ws", "appOne", "appAdmin");
        assertThat(roles.stream().map(GovRoleEntity::getRoleKey))
                .doesNotContain("appAdmin");
    }

    @Test
    void legacySeedIsIdempotentAndConfigurable() {
        clearAssignments();
        var backfill = new GovernanceLegacyBackfill(governance, true, "group:admin");
        assertThat(backfill.reconcile()).isEqualTo(1);
        assertThat(assignments).hasSize(1);
        assertThat(assignments.get(0).getSubjectType())
                .isEqualTo("group");
        assertThat(assignments.get(0).getSubjectKey())
                .isEqualTo("admin");
        assertThat(assignments.get(0).getRoleKey())
                .isEqualTo(GovernanceConstants.ROLE_APP_ADMIN);
        assertThat(audit.actions.stream()
                .filter(GovernanceConstants.AUDIT_LEGACY_SEED
                        ::equals).count()).isEqualTo(1);
        // Second run: no duplicate, no extra audit.
        assertThat(backfill.reconcile()).isEqualTo(0);
        assertThat(assignments).hasSize(1);
        assertThat(audit.actions.stream()
                .filter(GovernanceConstants.AUDIT_LEGACY_SEED
                        ::equals).count()).isEqualTo(1);

        // Configured user owner.
        clearAssignments();
        assertThat(new GovernanceLegacyBackfill(governance,
                true, "user:alice").reconcile()).isEqualTo(1);
        assertThat(assignments.get(0).getSubjectType())
                .isEqualTo("user");
        assertThat(assignments.get(0).getSubjectKey())
                .isEqualTo("alice");

        // Dangerous / invalid owners seed nothing (fail-closed).
        for (String bad : List.of("user:system",
                "group:__oidc_no_groups__", "group:*", "alice",
                "user:", "role:admin")) {
            clearAssignments();
            assertThat(new GovernanceLegacyBackfill(governance,
                    true, bad).reconcile())
                    .as(bad).isEqualTo(0);
            assertThat(assignments).as(bad).isEmpty();
        }
        // Disabled: nothing seeded.
        clearAssignments();
        assertThat(new GovernanceLegacyBackfill(governance,
                false, "group:admin").reconcile()).isEqualTo(0);
        assertThat(assignments).isEmpty();
    }

    @Test
    void bootstrapConfiguredOwnerSeedsAdminNotFirstActor() {
        // QA security fix 2026-12-23: default-app materialisation
        // must not make the first actor owner. Configured owner
        // (group:admin by default) is seeded instead, audited
        // source=default-app; the touching actor gains nothing.
        clearAssignments();
        assertThat(governance.bootstrapConfiguredOwner("tenant-a",
                "ws", "appOne", "default-app")).isTrue();
        assertThat(assignments).hasSize(1);
        assertThat(assignments.get(0).getSubjectType())
                .isEqualTo("group");
        assertThat(assignments.get(0).getSubjectKey())
                .isEqualTo("admin");
        assertThat(assignments.get(0).getRoleKey())
                .isEqualTo(GovernanceConstants.ROLE_APP_ADMIN);
        assertThat(governance.appPermissions(ALICE, "ws", "appOne"))
                .isEmpty();
        assertThat(audit.actions).containsExactly(
                GovernanceConstants.AUDIT_BOOTSTRAP_OWNER);
        assertThat(audit.details.get(0))
                .contains("source=default-app")
                .contains("owner=group:admin");
        // Idempotent: second touch seeds nothing, audits nothing.
        assertThat(governance.bootstrapConfiguredOwner("tenant-a",
                "ws", "appOne", "default-app")).isFalse();
        assertThat(assignments).hasSize(1);
        assertThat(audit.actions).hasSize(1);
    }

    @Test
    void registryOnlyModelReadsEmptyHistoryAndDiffNot404() {
        // UI9C: seed/registry-only model (no definition saved yet)
        // made revisions+diff 404 and the diff tab rendered empty
        // selects. Reads now return the empty state; explicit
        // capture still 404s because there is nothing to capture.
        packages.snapshotMissing = true;
        assertThat(governance.revisionHistory(ALICE, "ws", "appOne",
                "sequence", "caseSeq")).isEmpty();
        Map<String, Object> diff = governance.revisionDiff(ALICE,
                "ws", "appOne", "sequence", "caseSeq", null, null);
        assertThat(diff.get("from")).isNull();
        assertThat(diff.get("to")).isNull();
        assertThat(diff.get("total")).isEqualTo(0);
        assertThat((List<?>) diff.get("changes")).isEmpty();
        assertThatThrownBy(() -> governance.captureRevision(ALICE,
                "ws", "appOne", "sequence", "caseSeq"))
                .isInstanceOfSatisfying(DesignException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404));
        // A model outside the app is still a real 404 on reads.
        assertThatThrownBy(() -> governance.revisionHistory(ALICE,
                "ws", "appOne", "sequence", "missing"))
                .isInstanceOfSatisfying(DesignException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404));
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
        private boolean snapshotMissing;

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
            return workspaceKey == null || workspaceKey.isBlank()
                    ? "ws" : workspaceKey;
        }

        @Override
        public JsonNode snapshotModel(String tenantId, String type,
                                      String refKey) {
            if (snapshotMissing) {
                throw new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Model " + type + "/" + refKey + " not found");
            }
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
                String tenantId, String appKey,
                String workspaceKey) {
            return Map.of();
        }

        @Override
        public List<AppRef> listAppRefs() {
            return List.of(new AppRef("tenant-a", "ws", "appOne"));
        }
    }

    private static final class FakeAudit implements AuditTrail {
        private final List<String> actions = new ArrayList<>();
        private final List<String> outcomes = new ArrayList<>();
        private final List<String> details = new ArrayList<>();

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
            outcomes.add(action + ":" + outcome);
            details.add(detail);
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
