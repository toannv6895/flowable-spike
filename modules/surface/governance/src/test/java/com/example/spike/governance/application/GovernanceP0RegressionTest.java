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
                audit, tmp.resolve("git").toString(),
                tmp.resolve("remotes").toString(), allowedHosts,
                production, false, resolver);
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
        private final List<String> outcomes = new ArrayList<>();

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
