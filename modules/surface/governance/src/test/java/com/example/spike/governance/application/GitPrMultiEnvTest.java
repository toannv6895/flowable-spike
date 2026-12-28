package com.example.spike.governance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.function.Function;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovApprovalCommentRepository;
import com.example.spike.governance.infrastructure.persistence.GovApprovalRepository;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovDesignerSeedRepository;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.governance.infrastructure.persistence.GovPolicyRepository;
import com.example.spike.governance.infrastructure.persistence.GovPromotionEntity;
import com.example.spike.governance.infrastructure.persistence.GovPromotionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRevisionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRoleEntity;
import com.example.spike.governance.infrastructure.persistence.GovRoleRepository;
import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Git PR/multi-env slice-2 pins (design 2026-12-24 §4/§7):
 * credential only for allowlisted host:port resolved through
 * the bound port after egress/allowlist checks, token only in
 * the askpass child environment (never argv/response/audit),
 * anonymous push differential, live PR create/existed without
 * a PR table, environment optimistic version + production
 * approval, promotion record, claim conflict.
 */
class GitPrMultiEnvTest {

    private static final EngineAccess.Identity ALICE =
            new EngineAccess.Identity("alice", "tenant-a",
                    Set.of("access-modeling-write"));
    private static final String TOKEN = "fixture-token-123";

    @TempDir
    Path tmp;

    private final ObjectMapper mapper = new ObjectMapper();
    private FakePackages packages;
    private FakeAudit audit;
    private GovPolicyEntity policy;
    private List<GovAssignmentEntity> assignments;
    private List<GovRoleEntity> roles;
    private Map<String, GovAppEnvironmentEntity> envRows;
    private List<GovPromotionEntity> promotionRows;
    private CountingSecrets secrets;
    private GovernanceService governance;
    private GitAppService git;
    private GitTargetResolver targets;
    private GitOperationClaim claim;
    private FakeTransport transport;
    private GitPullRequestService pullRequests;
    private GovernanceEnvironmentService environments;
    private Path gitDir;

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
        envRows = new HashMap<>();
        promotionRows = new ArrayList<>();
        secrets = new CountingSecrets();
        gitDir = tmp.resolve("git");
        governance = makeGovernance("github.com,api.github.com");
        targets = new GitTargetResolver(governance, envRepo());
        claim = new GitOperationClaim();
        git = new GitAppService(packages, governance, audit,
                new GitCredentialInjector(secrets), claim,
                targets, gitDir.toString(), "git", 60);
        transport = new FakeTransport();
        pullRequests = new GitPullRequestService(governance,
                targets, new GitCredentialInjector(secrets),
                claim, git, audit, egressGuard(), transport);
        environments = new GovernanceEnvironmentService(
                governance, targets, git, claim, envRepo(),
                promotionRepo(), audit);
        governance.bootstrapOwner(ALICE, "ws", "appOne",
                "app-create");
    }

    private GovernanceService makeGovernance(String allowlist)
            throws Exception {
        return makeGovernance(allowlist,
                host -> new InetAddress[] {
                        InetAddress.getByName("93.184.216.34") });
    }

    private GovernanceService makeGovernance(String allowlist,
            GovernanceService.GitHostResolver resolver)
            throws Exception {
        Path allowed = tmp.resolve("remotes");
        Files.createDirectories(allowed);
        return new GovernanceService(packages,
                new StructuralDiff(),
                repo(GovRevisionRepository.class, Map.of(
                        "save", args -> args[0])),
                repo(GovPolicyRepository.class, Map.of(
                        "findFirstByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> Optional.of(policy),
                        "save", args -> args[0])),
                repo(GovApprovalRepository.class, Map.of(
                        "save", args -> args[0])),
                repo(GovApprovalCommentRepository.class, Map.of(
                        "countByTenantIdAndApprovalId",
                        args -> 0L)),
                repo(GovRoleRepository.class, Map.of(
                        "findByTenantIdAndWorkspaceKeyAndAppKey"
                                + "OrderByRoleKeyAsc",
                        args -> new ArrayList<>(roles),
                        "findFirstByTenantIdAndWorkspaceKeyAndAppKey"
                                + "AndRoleKey",
                        args -> roles.stream()
                                .filter(r -> r.getRoleKey()
                                        .equals(args[3]))
                                .findFirst(),
                        "save", args -> {
                            GovRoleEntity role =
                                    (GovRoleEntity) args[0];
                            if (!roles.contains(role)) {
                                roles.add(role);
                            }
                            return role;
                        })),
                repo(GovAssignmentRepository.class, Map.of(
                        "findByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> new ArrayList<>(assignments),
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
                        })),
                repo(GovDesignerSeedRepository.class, Map.of()),
                audit, gitDir.toString(), allowed.toString(),
                allowlist, false, false, resolver,
                "group:admin");
    }

    private GovAppEnvironmentRepository envRepo() {
        return repo(GovAppEnvironmentRepository.class, Map.of(
                "findByTenantIdAndWorkspaceKeyAndAppKeyOrderByEnvKeyAsc",
                args -> new ArrayList<>(envRows.values()),
                "findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKey",
                args -> Optional.ofNullable(
                        envRows.get((String) args[3])),
                "save", args -> {
                    GovAppEnvironmentEntity row =
                            (GovAppEnvironmentEntity) args[0];
                    envRows.put(row.getEnvKey(), row);
                    return row;
                },
                "delete", args -> {
                    envRows.remove(((GovAppEnvironmentEntity)
                            args[0]).getEnvKey());
                    return null;
                }));
    }

    private GovPromotionRepository promotionRepo() {
        return repo(GovPromotionRepository.class, Map.of(
                "findByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyOrderByIdDesc",
                args -> promotionRows.stream()
                        .filter(r -> r.getEnvKey()
                                .equals(args[3]))
                        .toList(),
                "save", args -> {
                    GovPromotionEntity row =
                            (GovPromotionEntity) args[0];
                    promotionRows.add(0, row);
                    return row;
                }));
    }

    private static EgressGuard egressGuard() {
        return new EgressGuard(
                host -> List.of(InetAddress.getByName(
                        "93.184.216.34")),
                List.of(), List.of(), true);
    }

    private void httpsPolicy(String branch) {
        policy.setGitRemoteUrl(
                "https://github.com/org/repo.git");
        policy.setGitBranch(branch);
        policy.setGitBaseBranch("main");
        policy.setGitProvider("GITHUB");
        policy.setGitSecretRef("secret://tenant/git-token");
    }

    @Test
    void httpsPushAskpassTokenLeakProbe() throws Exception {
        httpsPolicy("feature");
        Path bare = gitDir.resolve(
                "tenant-a/ws/appOne.git");
        Files.createDirectories(bare);
        Path capture = tmp.resolve("fake-git-capture.txt");
        Path fake = tmp.resolve("fake-git.sh");
        Files.writeString(fake, "#!/bin/sh\n"
                + "echo \"ARGS:$*\" >> " + capture + "\n"
                + "for a in \"$@\"; do\n"
                + "  if [ \"$a\" = \"rev-parse\" ]; then"
                + " echo abc123; exit 0; fi\n"
                + "done\n"
                + "echo \"USER:$($GIT_ASKPASS \"Username for"
                + " 'https://github.com/org/repo.git':\")\""
                + " >> " + capture + "\n"
                + "echo \"PASS:$($GIT_ASKPASS \"Password for"
                + " 'https://x-access-token@github.com"
                + "/org/repo.git':\")\" >> " + capture + "\n"
                + "echo \"OTHER:$($GIT_ASKPASS \"Password for"
                + " 'https://x-access-token@evil.example"
                + "/org/repo.git':\")\" >> " + capture + "\n"
                + "echo \"leaked $SPIKE_GIT_TOKEN\"\n");
        fake.toFile().setExecutable(true);
        GitAppService fakeGit = new GitAppService(packages,
                governance, audit,
                new GitCredentialInjector(secrets), claim,
                targets, gitDir.toString(), fake.toString(), 5);
        Map<String, Object> pushed = fakeGit.pushRemote(ALICE,
                "ws", "appOne");
        assertThat(pushed.get("status")).isEqualTo("PUSHED");
        assertThat(String.valueOf(pushed.get("detail")))
                .doesNotContain(TOKEN);
        String seen = Files.readString(capture);
        assertThat(seen).contains("USER:x-access-token",
                "PASS:" + TOKEN, "OTHER:\n",
                "credential.useHttpPath=true",
                "http.followRedirects=false",
                "http.sslVerify=true",
                "http.curloptResolve=github.com:443:"
                        + "93.184.216.34",
                "protocol.ext.allow=never");
        // Inherited resolve entries reset before the pin.
        String argsLine = seen.lines()
                .filter(l -> l.startsWith("ARGS:")
                        && l.contains("push"))
                .findFirst().orElseThrow();
        assertThat(argsLine.indexOf("http.curloptResolve= "))
                .isGreaterThanOrEqualTo(0)
                .isLessThan(argsLine.indexOf(
                        "http.curloptResolve=github.com"));
        assertThat(seen.lines()
                .filter(l -> l.startsWith("ARGS:"))
                .toList().toString()).doesNotContain(TOKEN);
        assertThat(audit.details.toString())
                .doesNotContain(TOKEN);
        assertThat(secrets.contexts).hasSize(1);
        assertThat(secrets.contexts.get(0).purpose())
                .isEqualTo(SecretContext.Purpose.GOVERNANCE_GIT);
        assertThat(secrets.contexts.get(0).destination()
                .toString()).isEqualTo("https://github.com:443");
    }

    @Test
    void hostOutsideAllowlistBlockedBeforeResolveOrSpawn() {
        policy.setGitRemoteUrl(
                "https://evil.example/org/repo.git");
        policy.setGitBranch("feature");
        policy.setGitSecretRef("secret://tenant/git-token");
        int spawns = git.gitSpawnCount();
        Map<String, Object> pushed = git.pushRemote(ALICE,
                "ws", "appOne");
        assertThat(pushed.get("status")).isEqualTo("BLOCKED");
        assertThat(secrets.calls).isZero();
        assertThat(git.gitSpawnCount()).isEqualTo(spawns);
    }

    @Test
    void rebindingPushPinsFirstAnswerOnly() throws Exception {
        httpsPolicy("feature");
        java.util.concurrent.atomic.AtomicInteger resolves =
                new java.util.concurrent.atomic.AtomicInteger();
        GovernanceService rebound = makeGovernance(
                "github.com,api.github.com", host -> resolves
                        .incrementAndGet() == 1
                        ? new InetAddress[] { InetAddress
                                .getByName("93.184.216.34") }
                        : new InetAddress[] { InetAddress
                                .getByName("169.254.169.254") });
        GitTargetResolver reboundTargets =
                new GitTargetResolver(rebound, envRepo());
        Path bare = gitDir.resolve("tenant-a/ws/appOne.git");
        Files.createDirectories(bare);
        Path capture = tmp.resolve("rebind-capture.txt");
        Path fake = tmp.resolve("fake-git-rebind.sh");
        Files.writeString(fake, "#!/bin/sh\n"
                + "echo \"ARGS:$*\" >> " + capture + "\n"
                + "for a in \"$@\"; do if [ \"$a\" ="
                + " \"rev-parse\" ]; then echo abc123;"
                + " exit 0; fi; done\n"
                + "echo ok\n");
        fake.toFile().setExecutable(true);
        GitAppService reboundGit = new GitAppService(packages,
                rebound, audit,
                new GitCredentialInjector(secrets), claim,
                reboundTargets, gitDir.toString(),
                fake.toString(), 5);
        Map<String, Object> pushed = reboundGit.pushRemote(
                ALICE, "ws", "appOne");
        assertThat(pushed.get("status")).isEqualTo("PUSHED");
        assertThat(resolves).hasValue(1);
        String seen = Files.readString(capture);
        assertThat(seen).contains(
                "http.curloptResolve=github.com:443:"
                        + "93.184.216.34");
        assertThat(seen).doesNotContain("169.254.169.254",
                TOKEN);
    }

    @Test
    void mixedMetadataAnswerBlockedBeforeSecretOrSpawn()
            throws Exception {
        httpsPolicy("feature");
        GovernanceService mixed = makeGovernance(
                "github.com,api.github.com",
                host -> new InetAddress[] {
                        InetAddress.getByName("93.184.216.34"),
                        InetAddress.getByName(
                                "169.254.169.254") });
        GitAppService mixedGit = new GitAppService(packages,
                mixed, audit, new GitCredentialInjector(secrets),
                claim, new GitTargetResolver(mixed, envRepo()),
                gitDir.toString(), "git", 5);
        int spawns = mixedGit.gitSpawnCount();
        Map<String, Object> pushed = mixedGit.pushRemote(ALICE,
                "ws", "appOne");
        assertThat(pushed.get("status")).isEqualTo("BLOCKED");
        assertThat(secrets.calls).isZero();
        assertThat(mixedGit.gitSpawnCount()).isEqualTo(spawns);
    }

    @Test
    void expiredPinBlocksPushBeforeGitConnects()
            throws Exception {
        httpsPolicy("feature");
        java.time.Instant t0 = java.time.Instant.parse(
                "2026-12-24T00:00:00Z");
        java.util.concurrent.atomic.AtomicInteger clockCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        governance.gitClock(() -> clockCalls.incrementAndGet()
                == 1 ? t0 : t0.plusSeconds(121));
        Path bare = gitDir.resolve("tenant-a/ws/appOne.git");
        Files.createDirectories(bare);
        Path capture = tmp.resolve("expired-capture.txt");
        Path fake = tmp.resolve("fake-git-expired.sh");
        Files.writeString(fake, "#!/bin/sh\n"
                + "echo \"ARGS:$*\" >> " + capture + "\n"
                + "for a in \"$@\"; do if [ \"$a\" ="
                + " \"rev-parse\" ]; then echo abc123;"
                + " exit 0; fi; done\n"
                + "echo ok\n");
        fake.toFile().setExecutable(true);
        GitAppService fakeGit = new GitAppService(packages,
                governance, audit,
                new GitCredentialInjector(secrets), claim,
                targets, gitDir.toString(), fake.toString(), 5);
        Map<String, Object> pushed = fakeGit.pushRemote(ALICE,
                "ws", "appOne");
        assertThat(pushed.get("status")).isEqualTo("BLOCKED");
        assertThat(String.valueOf(pushed.get("detail")))
                .contains("DNS pin expired")
                .doesNotContain(TOKEN);
        // The push itself never spawned (only the local
        // rev-parse probe ran); the resolved token was never
        // handed to a connecting git child.
        assertThat(Files.readString(capture))
                .doesNotContain(" push ", TOKEN);
    }

    @Test
    void anonymousPushKeepsLegacyAndMissingSecretBlocks()
            throws Exception {
        httpsPolicy("feature");
        policy.setGitSecretRef(null);
        Path bare = gitDir.resolve("tenant-a/ws/appOne.git");
        Files.createDirectories(bare);
        Path fake = tmp.resolve("fake-git-anon.sh");
        Files.writeString(fake, "#!/bin/sh\n"
                + "for a in \"$@\"; do if [ \"$a\" ="
                + " \"rev-parse\" ]; then echo abc123;"
                + " exit 0; fi; done\n"
                + "echo \"ASKPASS:[$GIT_ASKPASS]\"\n");
        fake.toFile().setExecutable(true);
        GitAppService fakeGit = new GitAppService(packages,
                governance, audit,
                new GitCredentialInjector(secrets), claim,
                targets, gitDir.toString(), fake.toString(), 5);
        Map<String, Object> pushed = fakeGit.pushRemote(ALICE,
                "ws", "appOne");
        assertThat(pushed.get("status")).isEqualTo("PUSHED");
        assertThat(String.valueOf(pushed.get("detail")))
                .contains("ASKPASS:[]");
        assertThat(secrets.calls).isZero();

        policy.setGitSecretRef("secret://tenant/missing");
        int spawns = fakeGit.gitSpawnCount();
        Map<String, Object> blocked = fakeGit.pushRemote(ALICE,
                "ws", "appOne");
        assertThat(blocked.get("status")).isEqualTo("BLOCKED");
        assertThat(fakeGit.gitSpawnCount()).isEqualTo(spawns);
    }

    @Test
    void extTransportAndSecretGrammarStayFailClosed()
            throws Exception {
        policy.setGitRemoteUrl("ext::sh -c id");
        policy.setGitBranch("main");
        int spawns = git.gitSpawnCount();
        assertThat(git.pushRemote(ALICE, "ws", "appOne")
                .get("status")).isEqualTo("BLOCKED");
        assertThat(git.gitSpawnCount()).isEqualTo(spawns);
        for (String ref : List.of("secret://git.token",
                "secret://env/FOO", "secret://tenant/a..b",
                "plain")) {
            assertThatThrownBy(() -> governance.savePolicy(
                    ALICE, "ws", "appOne", mapper.readTree(
                            "{\"gitSecretRef\":\"" + ref
                                    + "\"}")))
                    .as(ref).isInstanceOf(DesignException.class);
        }
        Map<String, Object> saved = governance.savePolicy(
                ALICE, "ws", "appOne", mapper.readTree(
                        "{\"gitSecretRef\":"
                                + "\"secret://tenant/git.token\"}"));
        assertThat(saved.get("gitSecretRef"))
                .isEqualTo("secret://tenant/git.token");
        assertThatThrownBy(() -> governance.savePolicy(ALICE,
                "ws", "appOne", mapper.readTree(
                        "{\"gitProvider\":\"BITBUCKET\"}")))
                .isInstanceOf(DesignException.class);
        Map<String, Object> gitlab = governance.savePolicy(
                ALICE, "ws", "appOne", mapper.readTree(
                        "{\"gitProvider\":\"gitlab\"}"));
        assertThat(gitlab.get("gitProvider"))
                .isEqualTo("GITLAB");
        governance.savePolicy(ALICE, "ws", "appOne",
                mapper.readTree(
                        "{\"gitProvider\":\"NONE\"}"));
    }

    @Test
    void pullHttpsCredentialedFetchesAndRestores()
            throws Exception {
        // Real commit in the app bare repo, then a remote bare
        // repo one commit ahead; a fake git wrapper rewrites
        // only the https fetch to the local remote after
        // recording argv + askpass answers.
        Map<String, Object> committed = git.commit(ALICE, "ws",
                "appOne", mapper.readTree(
                        "{\"message\":\"one\"}"));
        String first = (String) committed.get("commit");
        Path bare = gitDir.resolve("tenant-a/ws/appOne.git");
        Path remote = tmp.resolve("remote.git");
        runGit(tmp, "clone", "--bare", bare.toString(),
                remote.toString());
        Path remoteWork = tmp.resolve("remote-work");
        runGit(tmp, "clone", remote.toString(),
                remoteWork.toString());
        Path model = remoteWork.resolve(
                "models/sequence/caseSeq.json");
        String content = Files.readString(model)
                .replace("\"start\" : 1", "\"start\" : 2")
                .replace("\"start\":1", "\"start\":2")
                .replace("\"start\" : 1", "\"start\" : 2");
        Files.writeString(model, content);
        runGit(remoteWork, "-c", "user.name=t", "-c",
                "user.email=t@local", "commit", "-am", "two");
        runGit(remoteWork, "push", "origin", "HEAD:main");
        assertThat(first).isNotBlank();

        httpsPolicy("main");
        Path capture = tmp.resolve("pull-capture.txt");
        Path fake = tmp.resolve("fake-git.py");
        Files.writeString(fake, "#!/usr/bin/env python3\n"
                + "import os, subprocess, sys\n"
                + "args = sys.argv[1:]\n"
                + "if 'fetch' in args and any(a.startswith("
                + "'https://') for a in args):\n"
                + "    with open('" + capture + "', 'a') as f:\n"
                + "        f.write('ARGS:' + ' '.join(args)"
                + " + '\\n')\n"
                + "        ask = os.environ['GIT_ASKPASS']\n"
                + "        ans = subprocess.run([ask,"
                + " \"Password for 'https://x-access-token"
                + "@github.com/org/repo.git':\"],"
                + " capture_output=True, text=True).stdout\n"
                + "        f.write('PASS:' + ans + '\\n')\n"
                + "    args = [a.replace('protocol.file.allow"
                + "=never', 'protocol.file.allow=always')"
                + " if not a.startswith('https://')"
                + " else '" + remote + "' for a in args]\n"
                + "os.execvp('git', ['git'] + args)\n");
        fake.toFile().setExecutable(true);
        GitAppService pullGit = new GitAppService(packages,
                governance, audit,
                new GitCredentialInjector(secrets), claim,
                targets, gitDir.toString(), fake.toString(),
                30);
        int deployedBefore = packages.deployModelCount;
        Map<String, Object> pulled = pullGit.pullRemote(ALICE,
                "ws", "appOne");
        assertThat(pulled.get("status"))
                .as(String.valueOf(pulled))
                .isEqualTo("PULLED");
        assertThat(packages.deployModelCount)
                .isGreaterThan(deployedBefore);
        String seen = Files.readString(capture);
        assertThat(seen).contains("PASS:" + TOKEN);
        assertThat(seen.lines()
                .filter(l -> l.startsWith("ARGS:"))
                .toList().toString()).doesNotContain(TOKEN);
        assertThat(audit.details.toString())
                .doesNotContain(TOKEN);
    }

    @Test
    void pullRequestCreateExistedAndLiveList()
            throws Exception {
        httpsPolicy("feature");
        String prJson = "{\"number\":7,\"title\":\"T\","
                + "\"state\":\"open\",\"draft\":false,"
                + "\"head\":{\"ref\":\"feature\",\"sha\":\"abc\"},"
                + "\"base\":{\"ref\":\"main\"},"
                + "\"html_url\":\"https://github.com/org/repo"
                + "/pull/7\",\"created_at\":\"2026-12-24T00:00:00Z\","
                + "\"updated_at\":\"2026-12-24T00:00:00Z\"}";
        transport.script.add(new HttpTransport.Response(200,
                "[]"));
        transport.script.add(new HttpTransport.Response(201,
                prJson));
        Map<String, Object> created = pullRequests.create(
                ALICE, "ws", "appOne", mapper.readTree(
                        "{\"title\":\"T\"}"));
        assertThat(created.get("number")).isEqualTo(7);
        assertThat(created.get("existed")).isEqualTo(false);
        assertThat(transport.requests).hasSize(2);
        assertThat(transport.requests.get(1).url())
                .isEqualTo("https://api.github.com/repos/org"
                        + "/repo/pulls");
        assertThat(transport.requests.get(1).headers()
                .get("Authorization"))
                .isEqualTo("Bearer " + TOKEN);
        assertThat(audit.details.toString())
                .doesNotContain(TOKEN);

        transport.script.add(new HttpTransport.Response(200,
                "[" + prJson + "]"));
        Map<String, Object> existed = pullRequests.create(
                ALICE, "ws", "appOne", mapper.readTree(
                        "{\"title\":\"T\"}"));
        assertThat(existed.get("existed")).isEqualTo(true);
        assertThat(transport.requests).hasSize(3);
        assertThat(transport.requests.get(2).method())
                .isEqualTo("GET");

        transport.script.add(new HttpTransport.Response(200,
                "[" + prJson + "]"));
        Map<String, Object> list = pullRequests.list(ALICE,
                "ws", "appOne", null, "open");
        assertThat(list.get("status")).isEqualTo("OK");
        assertThat((List<?>) list.get("items")).hasSize(1);

        policy.setGitProvider(null);
        Map<String, Object> notConfigured = pullRequests.list(
                ALICE, "ws", "appOne", null, null);
        assertThat(notConfigured.get("status"))
                .isEqualTo("NOT_CONFIGURED");
        assertThat((List<?>) notConfigured.get("items"))
                .isEmpty();
    }

    @Test
    void pullRequestApiHostOutsideAllowlistBlocksBeforeResolve()
            throws Exception {
        httpsPolicy("feature");
        GovernanceService narrow = makeGovernance("github.com");
        GitTargetResolver narrowTargets =
                new GitTargetResolver(narrow, envRepo());
        GitPullRequestService client =
                new GitPullRequestService(narrow,
                        narrowTargets,
                        new GitCredentialInjector(secrets),
                        claim, git, audit, egressGuard(),
                        transport);
        // Owner assignment was bootstrapped on the first
        // governance instance over the same assignment list.
        assertThatThrownBy(() -> client.create(ALICE, "ws",
                "appOne", mapper.readTree("{\"title\":\"T\"}")))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("allowlist");
        assertThat(secrets.calls).isZero();
        assertThat(transport.requests).isEmpty();
    }

// --- GitLab MR (provider abstraction slice) ---

    private GitPullRequestService gitlabService(String allowlist)
            throws Exception {
        GovernanceService gov = makeGovernance(allowlist);
        return new GitPullRequestService(gov,
                new GitTargetResolver(gov, envRepo()),
                new GitCredentialInjector(secrets), claim, git,
                audit, egressGuard(), transport);
    }

    private void gitlabPolicy(String remote) {
        policy.setGitRemoteUrl(remote);
        policy.setGitBranch("feature");
        policy.setGitBaseBranch("main");
        policy.setGitProvider("GITLAB");
        policy.setGitSecretRef("secret://tenant/git-token");
    }

    private static String mrJson(int iid, String state) {
        return "{\"iid\":" + iid + ",\"title\":\"T\",\"state\":\""
                + state + "\",\"draft\":false,"
                + "\"source_branch\":\"feature\","
                + "\"target_branch\":\"main\",\"sha\":\"abc\","
                + "\"web_url\":\"https://gitlab.com/group/sub"
                + "/project/-/merge_requests/" + iid + "\","
                + "\"created_at\":\"2026-12-24T00:00:00Z\","
                + "\"updated_at\":\"2026-12-24T00:00:00Z\"}";
    }

    @Test
    void gitlabCreateExistedListGetNestedGroupDraft()
            throws Exception {
        gitlabPolicy(
                "https://gitlab.com/group/sub/project.git");
        GitPullRequestService service =
                gitlabService("gitlab.com");
        transport.script.add(new HttpTransport.Response(200,
                "[]"));
        transport.script.add(new HttpTransport.Response(201,
                mrJson(9, "opened")));
        Map<String, Object> created = service.create(ALICE,
                "ws", "appOne", mapper.readTree(
                        "{\"title\":\"T\",\"body\":\"B\","
                                + "\"draft\":true}"));
        assertThat(created.get("provider")).isEqualTo("GITLAB");
        assertThat(created.get("number")).isEqualTo(9);
        assertThat(created.get("state")).isEqualTo("open");
        assertThat(created.get("existed")).isEqualTo(false);
        assertThat(transport.requests.get(0).url()).isEqualTo(
                "https://gitlab.com/api/v4/projects/"
                        + "group%2Fsub%2Fproject/merge_requests"
                        + "?state=opened&source_branch=feature"
                        + "&target_branch=main&per_page=50");
        var post = transport.requests.get(1);
        assertThat(post.method()).isEqualTo("POST");
        assertThat(post.headers().get("Authorization"))
                .isEqualTo("Bearer " + TOKEN);
        assertThat(post.body()).contains(
                "\"source_branch\":\"feature\"",
                "\"target_branch\":\"main\"",
                "\"title\":\"Draft: T\"",
                "\"description\":\"B\"");
        // Secret binding: exact tenant/purpose/destination.
        SecretContext bound = secrets.contexts.get(
                secrets.contexts.size() - 1);
        assertThat(bound.tenantId()).isEqualTo("tenant-a");
        assertThat(bound.purpose()).isEqualTo(
                SecretContext.Purpose.GOVERNANCE_GIT);
        assertThat(bound.destination().toString())
                .isEqualTo("https://gitlab.com:443");
        assertThat(audit.details.toString())
                .doesNotContain(TOKEN)
                .contains("provider=GITLAB");

        transport.script.add(new HttpTransport.Response(200,
                "[" + mrJson(9, "opened") + "]"));
        Map<String, Object> existed = service.create(ALICE,
                "ws", "appOne", mapper.readTree(
                        "{\"title\":\"T\"}"));
        assertThat(existed.get("existed")).isEqualTo(true);
        assertThat(transport.requests).hasSize(3);

        transport.script.add(new HttpTransport.Response(200,
                "[" + mrJson(9, "opened") + ","
                        + mrJson(8, "merged") + "]"));
        Map<String, Object> list = service.list(ALICE, "ws",
                "appOne", null, "closed");
        assertThat(list.get("provider")).isEqualTo("GITLAB");
        List<?> items = (List<?>) list.get("items");
        assertThat(items).hasSize(1);
        Map<?, ?> merged = (Map<?, ?>) items.get(0);
        assertThat(merged.get("state")).isEqualTo("closed");
        assertThat(merged.get("merged")).isEqualTo(true);
        assertThat(transport.requests.get(3).url())
                .contains("state=all");

        transport.script.add(new HttpTransport.Response(200,
                mrJson(9, "opened")));
        Map<String, Object> got = service.get(ALICE, "ws",
                "appOne", null, 9);
        assertThat(got.get("number")).isEqualTo(9);
        assertThat(transport.requests.get(4).url())
                .endsWith("/merge_requests/9");

        transport.script.add(new HttpTransport.Response(404,
                "{\"message\":\"404 Not found\"}"));
        assertThatThrownBy(() -> service.get(ALICE, "ws",
                "appOne", null, 404))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("Merge request not found");
    }

    @Test
    void gitlabConflictRaceReturnsExistedAndErrorNoTokenLeak()
            throws Exception {
        gitlabPolicy("https://gitlab.com/group/project.git");
        GitPullRequestService service =
                gitlabService("gitlab.com");
        transport.script.add(new HttpTransport.Response(200,
                "[]"));
        transport.script.add(new HttpTransport.Response(409,
                "{\"message\":\"already exists\"}"));
        transport.script.add(new HttpTransport.Response(200,
                "[" + mrJson(5, "opened") + "]"));
        Map<String, Object> raced = service.create(ALICE, "ws",
                "appOne", mapper.readTree("{\"title\":\"T\"}"));
        assertThat(raced.get("existed")).isEqualTo(true);
        assertThat(raced.get("number")).isEqualTo(5);

        // Provider reflecting the token in its error body must
        // not leak it into the exception or the audit row.
        transport.script.add(new HttpTransport.Response(200,
                "[]"));
        transport.script.add(new HttpTransport.Response(500,
                "{\"message\":\"bad token " + TOKEN + "\"}"));
        assertThatThrownBy(() -> service.create(ALICE, "ws",
                "appOne", mapper.readTree("{\"title\":\"T\"}")))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("provider status 500")
                .matches(e -> !e.getMessage().contains(TOKEN));
        assertThat(audit.details.toString())
                .doesNotContain(TOKEN);
    }

    @Test
    void gitlabHostAllowlistCrossTenantAndBindingDestination()
            throws Exception {
        gitlabPolicy("https://gitlab.com/group/project.git");
        // Default governance allowlist is github-only: the
        // GitLab host is blocked before any secret resolves.
        assertThatThrownBy(() -> pullRequests.list(ALICE, "ws",
                "appOne", null, "open"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("allowlist");
        assertThat(secrets.calls).isZero();
        assertThat(transport.requests).isEmpty();

        GitPullRequestService service =
                gitlabService("gitlab.com,gitlab.example.com");
        // Cross-tenant identity: forbidden, nothing resolves,
        // nothing is sent.
        var otherTenant = new EngineAccess.Identity("mallory",
                "tenant-b", Set.of("access-modeling-write"));
        assertThatThrownBy(() -> service.list(otherTenant,
                "ws", "appOne", null, "open"))
                .isInstanceOf(DesignException.class);
        assertThat(secrets.calls).isZero();
        assertThat(transport.requests).isEmpty();

        // Binding destination mismatch: the operator binding
        // exists only for gitlab.com; aiming the same secret
        // reference at another allowlisted host fails closed
        // and the token never reaches the transport.
        BoundSecretPort boundOnly = (context, ref) -> {
            if ("tenant-a".equals(context.tenantId())
                    && context.purpose() == SecretContext
                            .Purpose.GOVERNANCE_GIT
                    && "https://gitlab.com:443".equals(
                            context.destination().toString())
                    && "secret://tenant/git-token".equals(ref)) {
                return new BoundSecretPort.ResolvedSecret(
                        TOKEN, "tenant:1");
            }
            throw new BoundSecretPort.SecretNotFoundException();
        };
        GovernanceService gov = makeGovernance(
                "gitlab.com,gitlab.example.com");
        GitPullRequestService boundService =
                new GitPullRequestService(gov,
                        new GitTargetResolver(gov, envRepo()),
                        new GitCredentialInjector(boundOnly),
                        claim, git, audit, egressGuard(),
                        transport);
        gitlabPolicy(
                "https://gitlab.example.com/group/project.git");
        assertThatThrownBy(() -> boundService.list(ALICE, "ws",
                "appOne", null, "open"))
                .isInstanceOf(DesignException.class)
                .matches(e -> !e.getMessage().contains(TOKEN));
        assertThat(transport.requests).isEmpty();
        assertThat(audit.details.toString())
                .doesNotContain(TOKEN);
    }

    @Test
    void gitlabSelfManagedPortAndInvalidCoordinate()
            throws Exception {
        gitlabPolicy("https://gitlab.example.com:8443/group"
                + "/project.git");
        GitPullRequestService service =
                gitlabService("gitlab.example.com:8443");
        transport.script.add(new HttpTransport.Response(200,
                "[]"));
        Map<String, Object> list = service.list(ALICE, "ws",
                "appOne", null, "open");
        assertThat(list.get("status")).isEqualTo("OK");
        assertThat(transport.requests.get(0).url()).isEqualTo(
                "https://gitlab.example.com:8443/api/v4"
                        + "/projects/group%2Fproject"
                        + "/merge_requests?state=opened"
                        + "&per_page=50&order_by=created_at"
                        + "&sort=desc");
        SecretContext bound = secrets.contexts.get(
                secrets.contexts.size() - 1);
        assertThat(bound.destination().toString()).isEqualTo(
                "https://gitlab.example.com:8443");

        int callsBefore = secrets.calls;
        gitlabPolicy("https://gitlab.example.com:8443/onlyone");
        assertThatThrownBy(() -> service.list(ALICE, "ws",
                "appOne", null, "open"))
                .isInstanceOf(DesignException.class);
        gitlabPolicy("https://gitlab.example.com:8443/group"
                + "/%2e%2e/project.git");
        assertThatThrownBy(() -> service.list(ALICE, "ws",
                "appOne", null, "open"))
                .isInstanceOf(DesignException.class);
        assertThat(secrets.calls).isEqualTo(callsBefore);
    }

    @Test
    void environmentVersionProductionApprovalAndPromote()
            throws Exception {
        Map<String, Object> staging = environments.save(ALICE,
                "ws", "appOne", "staging", mapper.readTree(
                        "{\"displayName\":\"Staging\","
                                + "\"gitBranch\":\"main\","
                                + "\"approvalRequired\":false}"));
        assertThat(staging.get("version")).isEqualTo(1L);
        Map<String, Object> updated = environments.save(ALICE,
                "ws", "appOne", "staging", mapper.readTree(
                        "{\"gitBranch\":\"main\","
                                + "\"expectedVersion\":1}"));
        assertThat(updated.get("version")).isEqualTo(2L);
        assertThatThrownBy(() -> environments.save(ALICE, "ws",
                "appOne", "staging", mapper.readTree(
                        "{\"expectedVersion\":1}")))
                .isInstanceOf(DesignException.class);

        Map<String, Object> prod = environments.save(ALICE,
                "ws", "appOne", "prod", mapper.readTree(
                        "{\"production\":true,"
                                + "\"approvalRequired\":false}"));
        assertThat(prod.get("approvalRequired")).isEqualTo(true);
        Map<String, Object> committed = git.commit(ALICE, "ws",
                "appOne", mapper.readTree(
                        "{\"message\":\"snap\"}"));
        String commit = (String) committed.get("commit");
        assertThatThrownBy(() -> environments.promote(ALICE,
                "ws", "appOne", "prod", mapper.readTree(
                        "{\"commit\":\"" + commit + "\"}")))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("approval");
        Map<String, Object> promoted = environments.promote(
                ALICE, "ws", "appOne", "staging",
                mapper.readTree("{\"commit\":\"" + commit
                        + "\",\"reason\":\"ship\"}"));
        assertThat(promoted.get("status")).isEqualTo("SUCCESS");
        assertThat(promoted.get("snapshotHash")).isNotNull();
        assertThat(environments.promotions(ALICE, "ws",
                "appOne", "staging")).hasSize(1);
        assertThat(audit.actions)
                .contains("environment.promote");
    }

    @Test
    void claimConflictAcrossThreadsAndRelease()
            throws Exception {
        try (var held = claim.acquire("tenant-a", "ws",
                "appOne")) {
            var executor = Executors.newSingleThreadExecutor();
            try {
                var future = executor.submit(() -> {
                    try (var other = claim.acquire("tenant-a",
                            "ws", "appOne")) {
                        return "acquired";
                    } catch (DesignException e) {
                        return "conflict:" + e.getErrorCode();
                    }
                });
                assertThat(future.get())
                        .startsWith("conflict:");
            } finally {
                executor.shutdownNow();
            }
        }
        try (var held = claim.acquire("tenant-a", "ws",
                "appOne")) {
            assertThat(held).isNotNull();
        }
    }

    private void runGit(Path dir, String... args)
            throws Exception {
        List<String> command = new ArrayList<>(
                List.of("git", "-C", dir.toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true).start();
        String out = new String(process.getInputStream()
                .readAllBytes());
        assertThat(process.waitFor()).as(out).isZero();
    }

    @SuppressWarnings("unchecked")
    private static <T> T repo(Class<T> type,
                              Map<String,
                                      Function<Object[], Object>>
                                      handlers) {
        return (T) Proxy.newProxyInstance(
                GitPrMultiEnvTest.class.getClassLoader(),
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
                    if (result == boolean.class) {
                        return false;
                    }
                    return null;
                });
    }

    private static final class CountingSecrets
            implements BoundSecretPort {
        private int calls;
        private final List<SecretContext> contexts =
                new ArrayList<>();

        @Override
        public ResolvedSecret resolveBound(SecretContext context,
                                           String secretRef) {
            calls++;
            contexts.add(context);
            if ("secret://tenant/git-token".equals(secretRef)) {
                return new ResolvedSecret(TOKEN, "tenant:1");
            }
            throw new RuntimeException("SECRET_NOT_FOUND");
        }
    }

    private static final class FakeTransport
            implements HttpTransport {
        private record Request(String method, String url,
                               Map<String, String> headers,
                               String body) {
        }

        private final List<Request> requests = new ArrayList<>();
        private final List<Response> script = new ArrayList<>();

        @Override
        public Response send(String method, String url,
                             Map<String, String> headers,
                             String body) {
            requests.add(new Request(method, url, headers,
                    body));
            return script.remove(0);
        }
    }

    private final class FakePackages implements AppPackages {
        private final ObjectNode snapshot = mapper
                .createObjectNode().put("key", "caseSeq")
                .put("name", "Case Seq").put("start", 1)
                .put("version", 1);
        private int deployModelCount;

        @Override
        public Map<String, Object> deploy(String tenantId,
                                          String appKey,
                                          String workspaceKey,
                                          String actor) {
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
        public JsonNode snapshotModel(String tenantId,
                                      String type,
                                      String refKey) {
            return snapshot.deepCopy();
        }

        @Override
        public Integer deployModelSnapshot(String tenantId,
                                           String type,
                                           String refKey,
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
            return List.of(new AppRef("tenant-a", "ws",
                    "appOne"));
        }
    }

    private static final class FakeAudit implements AuditTrail {
        private final List<String> actions = new ArrayList<>();
        private final List<String> details = new ArrayList<>();

        @Override
        public Long record(AuditEvent event) {
            actions.add(event.action());
            details.add(event.detail());
            return 1L;
        }

        @Override
        public Long record(String tenant, String category,
                           String action, String actor,
                           String resourceType,
                           String resourceId, String outcome,
                           String detail) {
            actions.add(action);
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
        public Long recordAgent(String tenantId,
                                String scopeType,
                                String scopeId,
                                String subScopeId,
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
