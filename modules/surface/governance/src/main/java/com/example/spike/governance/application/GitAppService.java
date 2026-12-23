package com.example.spike.governance.application;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.audit.api.AuditDefaults;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.audit.api.AuditTrail;

/**
 * App-level git [own-decision]: each app owns a local bare repository
 * (real git via the git CLI) holding one JSON snapshot file per model
 * ({@code models/<type>/<key>.json}). Commit / history / commit diff /
 * restore-from-commit are real. A remote + branch + secret://
 * reference can be configured. Only https remotes (operator host
 * allowlist in production, egress-checked at push/pull) and, when
 * the operator enables it, local-path remotes under
 * {@code <git-remote-allowed-dir>/<tenantId>/} exist; http/ssh/git/
 * scp-like transports are rejected at save and BLOCKED at execute
 * for legacy policies, without spawning git. No credential is
 * stored, resolved into a URL, or printed: an https remote needing
 * auth reports BLOCKED (credential injection not wired — partial,
 * see docs/governance-status.md). Restore/pull deploy snapshots,
 * so they require DEPLOY and do not bypass approvalRequired.
 */
@Service
public class GitAppService {

    private final AppPackages packages;
    private final GovernanceService governance;
    private final AuditTrail audit;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path baseDir;
    private final String gitExecutable;
    private final long gitTimeoutSeconds;
    /** Spawn counter seam: blocked policies must never spawn git. */
    private final AtomicInteger gitSpawnCount = new AtomicInteger();

    @Autowired
    public GitAppService(AppPackages packages,
                         GovernanceService governance,
                         AuditTrail audit,
                         @Value("${spike.governance.git-dir:"
                                 + "${java.io.tmpdir}"
                                 + "/flowable-governance-git}")
                         String gitDir) {
        this(packages, governance, audit, gitDir, "git", 60);
    }

    GitAppService(AppPackages packages,
                  GovernanceService governance,
                  AuditTrail audit, String gitDir,
                  String gitExecutable, long gitTimeoutSeconds) {
        this.packages = packages;
        this.governance = governance;
        this.audit = audit;
        this.baseDir = Path.of(gitDir);
        this.gitExecutable = gitExecutable;
        this.gitTimeoutSeconds = gitTimeoutSeconds;
    }

    int gitSpawnCount() {
        return gitSpawnCount.get();
    }

    public Map<String, Object> status(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        GovPolicyEntity policy = governance.policyEntity(
                identity.effectiveTenant(), workspace, appKey);
        Path bare = bareRepo(identity, workspace, appKey);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("appKey", appKey);
        view.put("workspaceKey", workspace);
        view.put("initialized", Files.isDirectory(bare));
        view.put("branch", rawBranch(policy));
        view.put("remoteUrl", GovernanceService.redactRemoteUrl(
                policy.getGitRemoteUrl()));
        view.put("secretRef", policy.getGitSecretRef());
        view.put("head", Files.isDirectory(bare)
                ? gitQuiet(bare, "rev-parse", "--short",
                        "refs/heads/" + rawBranch(policy)) : null);
        view.put("commits", Files.isDirectory(bare)
                ? history(identity, workspaceKey, appKey).size() : 0);
        return view;
    }

    /** Commit a snapshot of every app model into the bare repo. */
    public Map<String, Object> commit(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.EDIT);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        governance.captureAppRevisions(identity, workspaceKey, appKey,
                "git-commit");
        Path work = ensureWork(identity, workspace, appKey,
                branch(governance.policyEntity(tenant, workspace,
                        appKey)));
        try {
            Path modelsDir = work.resolve("models");
            deleteTree(modelsDir);
            Files.createDirectories(modelsDir);
            int files = 0;
            for (AppPackages.ModelRef ref : packages.appModelRefs(
                    tenant, appKey, workspaceKey)) {
                JsonNode snapshot;
                try {
                    snapshot = packages.snapshotModel(tenant, ref.type(),
                            ref.refKey());
                } catch (RuntimeException e) {
                    continue;
                }
                Path file = modelsDir.resolve(ref.type())
                        .resolve(safe(ref.key()) + ".json");
                Files.createDirectories(file.getParent());
                var envelope = mapper.createObjectNode();
                envelope.put("type", ref.type());
                envelope.put("key", ref.key());
                envelope.put("refKey", ref.refKey());
                envelope.put("name", ref.name());
                envelope.set("snapshot", snapshot);
                Files.writeString(file, mapper.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(envelope),
                        StandardCharsets.UTF_8);
                files++;
            }
            var appJson = mapper.createObjectNode();
            appJson.put("appKey", appKey);
            appJson.put("workspaceKey", workspace);
            Files.writeString(work.resolve("app.json"),
                    mapper.writerWithDefaultPrettyPrinter()
                            .writeValueAsString(appJson),
                    StandardCharsets.UTF_8);
            git(work, "add", "-A");
            String message = GovernanceService.textOrNull(body, "message");
            if (message == null) {
                message = "Snapshot " + appKey;
            }
            String dirty = git(work, "status", "--porcelain");
            boolean unchanged = dirty.isBlank()
                    && gitQuiet(work, "rev-parse", "HEAD") != null;
            if (!unchanged) {
                git(work, "-c", "user.name=" + gitIdentity(
                                identity.effectiveUser()),
                        "-c", "user.email=" + gitIdentity(
                                identity.effectiveUser()) + "@local",
                        "commit", "-m", message);
                git(work, true, "push", receivePackArg(), "origin",
                        "HEAD:refs/heads/" + branch(governance
                                .policyEntity(tenant, workspace,
                                        appKey)));
            }
            String hash = git(work, "rev-parse", "HEAD").trim();
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.commit",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.SUCCESS, "commit="
                            + hash.substring(0, 12) + " files=" + files
                            + " unchanged=" + unchanged);
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("commit", hash.substring(0, 12));
            view.put("message", message);
            view.put("files", files);
            view.put("unchanged", unchanged);
            view.put("branch", branch(governance.policyEntity(tenant,
                    workspace, appKey)));
            return view;
        } catch (IOException e) {
            throw gitError(e.getMessage());
        }
    }

    public List<Map<String, Object>> history(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        Path bare = bareRepo(identity, workspace, appKey);
        String branch = branch(governance.policyEntity(
                identity.effectiveTenant(), workspace, appKey));
        String ref = gitQuiet(bare, "rev-parse", "--verify",
                "refs/heads/" + branch) != null
                ? "refs/heads/" + branch : "HEAD";
        if (!Files.isDirectory(bare)
                || gitQuiet(bare, "rev-parse", ref) == null) {
            return List.of();
        }
        String log = git(bare, "log", ref,
                "--pretty=format:%H%x1f%an%x1f%ad%x1f%s",
                "--date=iso-strict", "-n", "100");
        List<Map<String, Object>> result = new ArrayList<>();
        for (String line : log.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.split("\u001f", 4);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("commit", parts[0].substring(0,
                    Math.min(12, parts[0].length())));
            row.put("author", parts.length > 1 ? parts[1] : null);
            row.put("date", parts.length > 2 ? parts[2] : null);
            row.put("message", parts.length > 3 ? parts[3] : null);
            result.add(row);
        }
        return result;
    }

    /** Name-status + unified patch (truncated) for one commit. */
    public Map<String, Object> commitDiff(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String commit) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        Path bare = bareRepo(identity, workspace, appKey);
        requireCommit(bare, commit);
        String names = git(bare, "show", "--name-status",
                "--pretty=format:%H%n%an%n%ad%n%s", "--date=iso-strict",
                commit);
        String patch = git(bare, "show", "--pretty=format:", commit);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("commit", commit);
        List<Map<String, Object>> files = new ArrayList<>();
        String[] lines = names.split("\n");
        view.put("message", lines.length > 3 ? lines[3] : null);
        for (int i = 4; i < lines.length; i++) {
            String[] parts = lines[i].split("\t");
            if (parts.length >= 2) {
                Map<String, Object> file = new LinkedHashMap<>();
                file.put("status", parts[0]);
                file.put("path", parts[parts.length - 1]);
                files.add(file);
            }
        }
        view.put("files", files);
        view.put("patch", patch.length() > 20000
                ? patch.substring(0, 20000) + "\n…" : patch);
        view.put("patchTruncated", patch.length() > 20000);
        return view;
    }

    /**
     * Restore/pull deploy model snapshots, so they pass the same
     * gate as a direct deploy: DEPLOY permission, and no bypass
     * when the app policy requires deployment approval (the change
     * must go through an approval request instead).
     */
    private void requireDeployGate(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String action) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.DEPLOY);
        if (governance.approvalRequired(identity.effectiveTenant(),
                workspaceKey, appKey)) {
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE,
                    "git." + action + ".denied",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.DENY, "approvalRequired=true");
            throw new DesignException(
                    GovernanceConstants.ERR_APPROVAL_REQUIRED, 409,
                    "Deployment approval is required for app '"
                    + appKey + "'; git " + action + " deploys model "
                    + "snapshots, so submit an approval request "
                    + "instead");
        }
    }

    /** Restore model snapshots from a commit through owning modules. */
    public Map<String, Object> restore(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String commit) {
        requireDeployGate(identity, workspaceKey, appKey, "restore");
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        Path bare = bareRepo(identity, workspace, appKey);
        requireCommit(bare, commit);
        String listing = git(bare, "ls-tree", "-r", "--name-only",
                commit);
        List<Map<String, Object>> restored = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (String path : listing.split("\n")) {
            if (!path.startsWith("models/") || !path.endsWith(".json")) {
                continue;
            }
            try {
                String content = git(bare, "show", commit + ":" + path);
                JsonNode envelope = mapper.readTree(content);
                String type = envelope.path("type").asText();
                String key = envelope.path("key").asText();
                String refKey = envelope.path("refKey").asText(key);
                Integer version = packages.deployModelSnapshot(tenant,
                        type, refKey, envelope.get("snapshot"),
                        identity.effectiveUser());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("type", type);
                row.put("key", key);
                row.put("deployedVersion", version);
                restored.add(row);
            } catch (Exception e) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("path", path);
                row.put("error", String.valueOf(e.getMessage()));
                failed.add(row);
            }
        }
        governance.captureAppRevisions(identity, workspaceKey, appKey,
                "git-restore");
        audit.record(tenant, AuditDefaults.GOVERNANCE, "git.restore",
                identity.effectiveUser(), "app", appKey,
                failed.isEmpty() ? AuditDefaults.SUCCESS
                        : AuditDefaults.FAILURE,
                "commit=" + commit + " restored=" + restored.size()
                        + " failed=" + failed.size());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("commit", commit);
        view.put("restored", restored);
        view.put("failed", failed);
        return view;
    }

    /**
     * Push the bare repo to the configured remote. The stored
     * policy is re-validated (transport, branch, https egress)
     * before any git process spawns: a legacy policy that is no
     * longer valid reports BLOCKED with a DENY audit and git never
     * runs. No credential is stored, resolved into a URL, or
     * printed; https auth injection is not wired, so an https push
     * that needs auth fails closed as BLOCKED.
     */
    public Map<String, Object> pushRemote(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.DEPLOY);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        GovPolicyEntity policy = governance.policyEntity(tenant,
                workspace, appKey);
        String remote = policy.getGitRemoteUrl();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("remoteUrl", GovernanceService.redactRemoteUrl(
                remote));
        view.put("branch", rawBranch(policy));
        if (remote == null) {
            view.put("status", "NOT_CONFIGURED");
            return view;
        }
        GovernanceService.ValidatedRemote validated;
        String branch;
        try {
            branch = branch(policy);
            validated = governance.validateRemoteUrl(remote, tenant);
            if (validated.https()) {
                governance.checkHttpsEgress(validated);
            }
        } catch (DesignException e) {
            return blocked(view, tenant, identity, appKey, "push",
                    e.getMessage());
        }
        view.put("branch", branch);
        Path bare = bareRepo(identity, workspace, appKey);
        if (!Files.isDirectory(bare)
                || gitQuiet(bare, "rev-parse", "HEAD") == null) {
            view.put("status", "NO_COMMITS");
            return view;
        }
        try {
            String out = validated.https()
                    ? git(bare, false, "push", "--",
                            validated.remote(),
                            "HEAD:refs/heads/" + branch)
                    : git(bare, true, "push", receivePackArg(),
                            "--", validated.remote(),
                            "HEAD:refs/heads/" + branch);
            view.put("status", "PUSHED");
            view.put("detail", out.isBlank() ? "ok"
                    : sanitizeDetail(out, remote));
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.push",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.SUCCESS, "remote configured, pushed");
        } catch (DesignException e) {
            view.put("status", "BLOCKED");
            view.put("detail", "Remote push failed without stored "
                    + "credentials (https auth injection is not "
                    + "wired): " + sanitizeDetail(e.getMessage(),
                            remote));
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.push",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE, "blocked: remote push failed");
        }
        return view;
    }

    /** BLOCKED + DENY audit, git never spawned for this policy. */
    private Map<String, Object> blocked(Map<String, Object> view,
                                        String tenant,
                                        EngineAccess.Identity identity,
                                        String appKey, String action,
                                        String reason) {
        view.put("status", "BLOCKED");
        view.put("detail", firstLine(reason));
        audit.record(tenant, AuditDefaults.GOVERNANCE,
                "git." + action + ".denied",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.DENY, "blocked: " + firstLine(reason));
        return view;
    }

    /** Branch list from the bare repo; current = configured branch. */
    public Map<String, Object> branches(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        GovPolicyEntity policy = governance.policyEntity(
                identity.effectiveTenant(), workspace, appKey);
        String current = branch(policy);
        Path bare = bareRepo(identity, workspace, appKey);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (Files.isDirectory(bare)) {
            String refs = gitQuiet(bare, "for-each-ref",
                    "--format=%(refname:short)%09%(objectname:short)",
                    "refs/heads");
            if (refs != null) {
                for (String line : refs.split("\n")) {
                    if (line.isBlank()) {
                        continue;
                    }
                    String[] parts = line.split("\t", 2);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("name", parts[0].trim());
                    row.put("head", parts.length > 1
                            ? parts[1].trim() : null);
                    row.put("current", parts[0].trim().equals(current));
                    rows.add(row);
                }
            }
        }
        if (rows.stream().noneMatch(r -> current.equals(r.get("name")))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", current);
            row.put("head", null);
            row.put("current", true);
            rows.add(0, row);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("current", current);
        view.put("branches", rows);
        return view;
    }

    /**
     * Switch (or create with {@code create:true}) the app git branch.
     * The work clone checks the branch out and the policy branch is
     * persisted, so later commits land on it. Model snapshots are not
     * rewritten by switching alone; pull/restore applies a commit.
     */
    public Map<String, Object> switchBranch(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.EDIT);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        String name = GovernanceService.textOrNull(body, "name");
        boolean create = body != null
                && body.path("create").asBoolean(false);
        GovernanceService.validateBranch(name);
        GovPolicyEntity policy = governance.policyEntity(tenant,
                workspace, appKey);
        Path work = ensureWork(identity, workspace, appKey,
                branch(policy));
        Path bare = bareRepo(identity, workspace, appKey);
        boolean exists = gitQuiet(bare, "rev-parse", "--verify",
                "refs/heads/" + name) != null;
        boolean hasHead = gitQuiet(work, "rev-parse", "HEAD") != null;
        if (exists) {
            git(work, true, "fetch", uploadPackArg(), "origin");
            git(work, "checkout", "-B", name,
                    "refs/remotes/origin/" + name);
        } else if (create) {
            if (hasHead) {
                git(work, "checkout", "-B", name);
                git(work, true, "push", receivePackArg(), "origin",
                        "HEAD:refs/heads/" + name);
            } else {
                git(work, "checkout", "-B", name);
            }
        } else {
            throw new DesignException(GovernanceConstants.ERR_NOT_FOUND,
                    404, "Branch '" + name + "' not found");
        }
        governance.setGitBranch(tenant, workspace, appKey, name,
                identity.effectiveUser());
        return branches(identity, workspaceKey, appKey);
    }

    /**
     * Pull the configured branch from the remote and apply it to
     * the app models (restore through owning modules). The stored
     * policy is re-validated before any git process spawns (see
     * push). Local-path remotes are real; https remotes report
     * BLOCKED because no credential is stored or injected
     * (secret:// is a reference). Non-fast-forward pulls report
     * CONFLICT, never a fake merge.
     */
    public Map<String, Object> pullRemote(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        // Gate before any fetch/merge: pull ends in a restore.
        requireDeployGate(identity, workspaceKey, appKey, "pull");
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        GovPolicyEntity policy = governance.policyEntity(tenant,
                workspace, appKey);
        String remote = policy.getGitRemoteUrl();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("remoteUrl", GovernanceService.redactRemoteUrl(
                remote));
        view.put("branch", rawBranch(policy));
        if (remote == null) {
            view.put("status", "NOT_CONFIGURED");
            return view;
        }
        GovernanceService.ValidatedRemote validated;
        String branch;
        try {
            branch = branch(policy);
            validated = governance.validateRemoteUrl(remote, tenant);
            if (validated.https()) {
                governance.checkHttpsEgress(validated);
            }
        } catch (DesignException e) {
            return blocked(view, tenant, identity, appKey, "pull",
                    e.getMessage());
        }
        view.put("branch", branch);
        if (validated.https()) {
            view.put("status", "BLOCKED");
            view.put("detail", "Remote pull needs credential "
                    + "injection (secretRef is a reference only); "
                    + "https pull is not wired, local-path remotes "
                    + "pull for real");
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.pull",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE, "blocked: https pull");
            return view;
        }
        Path work = ensureWork(identity, workspace, appKey, branch);
        try {
            git(work, true, "fetch", uploadPackArg(), "--",
                    validated.remote(), "refs/heads/" + branch);
        } catch (DesignException e) {
            view.put("status", "BLOCKED");
            view.put("detail", "Fetch from local-path remote failed: "
                    + sanitizeDetail(e.getMessage(), remote));
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.pull",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE, "blocked: fetch failed");
            return view;
        }
        String fetched = gitQuiet(work, "rev-parse", "FETCH_HEAD");
        String head = gitQuiet(work, "rev-parse", "HEAD");
        if (fetched == null) {
            view.put("status", "BLOCKED");
            view.put("detail", "Remote branch '" + branch
                    + "' not found");
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.pull",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE,
                    "blocked: remote branch not found");
            return view;
        }
        if (fetched.equals(head)) {
            view.put("status", "UP_TO_DATE");
            view.put("commit", fetched.substring(0, 12));
            return view;
        }
        try {
            git(work, "-c", "user.name=" + gitIdentity(
                            identity.effectiveUser()),
                    "-c", "user.email=" + gitIdentity(
                            identity.effectiveUser()) + "@local",
                    "merge", "--ff-only", "FETCH_HEAD");
        } catch (DesignException e) {
            gitQuiet(work, "merge", "--abort");
            view.put("status", "CONFLICT");
            view.put("detail", "Pull is not fast-forward: "
                    + sanitizeDetail(e.getMessage(), remote));
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.pull",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE, "conflict: not fast-forward");
            return view;
        }
        git(work, true, "push", receivePackArg(), "origin",
                "HEAD:refs/heads/" + branch);
        String hash = git(work, "rev-parse", "HEAD").trim();
        Map<String, Object> restored = restore(identity, workspaceKey,
                appKey, hash.substring(0, 12));
        view.put("status", "PULLED");
        view.put("commit", hash.substring(0, 12));
        view.put("restored", ((List<?>) restored.get("restored")).size());
        view.put("failed", ((List<?>) restored.get("failed")).size());
        audit.record(tenant, AuditDefaults.GOVERNANCE, "git.pull",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS, "commit="
                        + hash.substring(0, 12) + " branch=" + branch);
        return view;
    }

    // --- git plumbing ---

    private String branch(GovPolicyEntity policy) {
        // Validate on read-back too: a branch stored before
        // validation existed (or written directly to the DB) must
        // never reach git argv/refspecs unchecked.
        return GovernanceService.validateBranch(rawBranch(policy));
    }

    private String rawBranch(GovPolicyEntity policy) {
        return policy.getGitBranch() == null
                || policy.getGitBranch().isBlank() ? "main"
                : policy.getGitBranch();
    }

    /** Identity values go into {@code -c user.name=...} argv. */
    private static String gitIdentity(String user) {
        String cleaned = user == null ? "user"
                : user.replaceAll("[\r\n\u0000-\u001f\u007f]", "")
                        .trim();
        return cleaned.isBlank() ? "user" : cleaned;
    }

    private Path bareRepo(EngineAccess.Identity identity,
                          String workspace, String appKey) {
        return baseDir.resolve(safe(identity.effectiveTenant()))
                .resolve(safe(workspace)).resolve(safe(appKey) + ".git");
    }

    private Path ensureWork(EngineAccess.Identity identity,
                            String workspace, String appKey,
                            String branch) {
        Path bare = bareRepo(identity, workspace, appKey);
        Path work = bare.resolveSibling(safe(appKey) + "-work");
        try {
            Files.createDirectories(bare.getParent());
            if (!Files.isDirectory(bare)) {
                git(baseDir, "init", "--bare", "-b", "main", "--",
                        bare.toString());
            }
            if (!Files.isDirectory(work.resolve(".git"))) {
                deleteTree(work);
                git(baseDir, true, "clone", uploadPackArg(), "--",
                        bare.toString(), work.toString());
            }
            // Align the work clone with the configured branch in the
            // bare repo (creating it locally when it has no ref yet).
            gitQuiet(work, true, "fetch", uploadPackArg(),
                        "origin");
            if (gitQuiet(work, "rev-parse", "--verify",
                    "refs/remotes/origin/" + branch) != null) {
                git(work, "checkout", "-B", branch,
                        "refs/remotes/origin/" + branch);
                gitQuiet(work, "reset", "--hard",
                        "refs/remotes/origin/" + branch);
            } else {
                gitQuiet(work, "checkout", "-B", branch);
            }
            return work;
        } catch (IOException e) {
            throw gitError(e.getMessage());
        }
    }

    private void requireCommit(Path bare, String commit) {
        if (commit == null || !commit.matches("[0-9a-fA-F]{4,40}")
                || !Files.isDirectory(bare)
                || gitQuiet(bare, "cat-file", "-e",
                        commit + "^{commit}") == null) {
            throw new DesignException(
                    GovernanceConstants.ERR_NOT_FOUND, 404,
                    "Commit not found");
        }
    }

    private String git(Path dir, String... args) {
        return git(dir, false, args);
    }

    /**
     * The single git process runner. Hardening, all fail-closed:
     * argv list (no shell); {@code protocol.allow=never} with only
     * https always allowed and file only when this call is a
     * validated local remote or our own bare-repo origin;
     * ext/fd/ssh/git/http explicitly never (a repo-local
     * {@code protocol.ext.allow} would otherwise beat the general
     * command-line rule); credential helper reset, hooks/fsmonitor/
     * pager/ssh-command/proxy neutralised, redirects not followed;
     * environment scrubbed of every inherited {@code GIT_*} (config
     * injection, ssh command, askpass) with a private HOME and no
     * system/global config, so {@code insteadOf} rewrites and
     * credential helpers from operator/global config cannot change
     * which URL git actually calls; stdin closed, terminal prompt
     * off; output drained on a side thread with a 64 KiB cap while
     * the timeout really fires (reading to EOF first would make a
     * hung git hang the request forever).
     */
    private String git(Path dir, boolean allowFileProtocol,
                       String... args) {
        if (isRemoteOperation(args)) {
            requireCleanRepoConfig(dir);
        }
        List<String> command = new ArrayList<>();
        command.add(gitExecutable);
        command.add("-C");
        command.add(dir.toString());
        command.addAll(List.of(
                "-c", "protocol.allow=never",
                "-c", "protocol.https.allow=always",
                "-c", "protocol.file.allow="
                        + (allowFileProtocol ? "always" : "never"),
                "-c", "protocol.ext.allow=never",
                "-c", "protocol.fd.allow=never",
                "-c", "protocol.ssh.allow=never",
                "-c", "protocol.git.allow=never",
                "-c", "protocol.http.allow=never",
                "-c", "credential.helper=",
                "-c", "core.hooksPath=" + emptyHooksDir(),
                "-c", "core.fsmonitor=",
                "-c", "core.pager=cat",
                "-c", "core.sshCommand=",
                "-c", "core.gitProxy=",
                "-c", "http.proxy=",
                "-c", "https.proxy=",
                "-c", "http.followRedirects=false"));
        command.addAll(List.of(args));
        try {
            Files.createDirectories(dir);
            ProcessBuilder builder = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectInput(new File("/dev/null"));
            scrubEnvironment(builder.environment());
            gitSpawnCount.incrementAndGet();
            Process process = builder.start();
            ByteArrayOutputStream captured =
                    new ByteArrayOutputStream();
            Thread drain = new Thread(() -> drain(
                    process.getInputStream(), captured),
                    "governance-git-output");
            drain.setDaemon(true);
            drain.start();
            if (!process.waitFor(gitTimeoutSeconds,
                    TimeUnit.SECONDS)) {
                process.destroy();
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(5, TimeUnit.SECONDS);
                }
                drain.join(1000);
                throw gitError("git timed out after "
                        + gitTimeoutSeconds + "s");
            }
            drain.join(5000);
            String out = captured.toString(StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                throw gitError(out.trim());
            }
            return out;
        } catch (IOException e) {
            throw gitError("git CLI unavailable: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw gitError("git interrupted");
        }
    }

    /** Drain fully (no pipe deadlock) but keep only the cap. */
    private static void drain(InputStream in,
                              ByteArrayOutputStream captured) {
        byte[] buffer = new byte[8192];
        try {
            int read;
            while ((read = in.read(buffer)) >= 0) {
                synchronized (captured) {
                    int room = 65536 - captured.size();
                    if (room > 0) {
                        captured.write(buffer, 0,
                                Math.min(room, read));
                    }
                }
            }
        } catch (IOException ignored) {
            // Process destroyed on timeout; output is best-effort.
        }
    }

    private void scrubEnvironment(Map<String, String> env) {
        env.keySet().removeIf(key -> key.startsWith("GIT_")
                || key.equals("SSH_ASKPASS")
                || key.equals("SSH_AUTH_SOCK"));
        Path home = baseDir.resolve(".git-home");
        try {
            Files.createDirectories(home.resolve(".config"));
        } catch (IOException ignored) {
            // HOME below still points at the private dir.
        }
        env.put("HOME", home.toString());
        env.put("XDG_CONFIG_HOME", home.resolve(".config").toString());
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        env.put("GIT_CONFIG_SYSTEM", "/dev/null");
        env.put("GIT_CONFIG_GLOBAL", "/dev/null");
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_ASKPASS", "");
        env.put("SSH_ASKPASS", "");
    }

    /**
     * Local transport runs receive/upload-pack in the destination
     * repo, whose hooks would otherwise execute as the server
     * user. Pinning an empty hooksPath in that subprocess keeps a
     * planted repo in the allowed dir from running code on push
     * or pull. Constant argv built by us; the path is shell-quoted
     * because the local transport runs it through a shell.
     */
    private String receivePackArg() {
        return "--receive-pack=git -c core.hooksPath="
                + shellQuote(emptyHooksDir().toString())
                + " receive-pack";
    }

    private String uploadPackArg() {
        return "--upload-pack=git -c core.hooksPath="
                + shellQuote(emptyHooksDir().toString())
                + " upload-pack";
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private Path emptyHooksDir() {
        Path hooks = baseDir.resolve(".git-home").resolve("hooks");
        try {
            Files.createDirectories(hooks);
        } catch (IOException ignored) {
            // Missing dir also means no hooks run.
        }
        return hooks;
    }

    private static boolean isRemoteOperation(String... args) {
        for (String arg : args) {
            if (arg.equals("push") || arg.equals("fetch")
                    || arg.equals("clone")) {
                return true;
            }
            if (!arg.equals("-c") && !arg.contains("=")) {
                return false;
            }
        }
        return false;
    }

    /**
     * A pre-planted bare/work repo config must not rewrite the
     * validated remote ({@code url.*.insteadOf}), pull in more
     * config ({@code include.*}), or run a proxy command. Those
     * keys are multi-valued or read before command-line overrides,
     * so presence fails closed instead of trying to override them.
     * Listing config keys executes nothing.
     */
    private void requireCleanRepoConfig(Path dir) {
        boolean repo = Files.isRegularFile(dir.resolve("config"))
                || Files.isRegularFile(
                        dir.resolve(".git").resolve("config"));
        if (!repo) {
            return;
        }
        String keys;
        try {
            keys = gitRaw(dir, "config", "--local", "--list",
                    "--name-only");
        } catch (DesignException e) {
            return;
        }
        for (String key : keys.split("\n")) {
            String name = key.trim().toLowerCase(
                    java.util.Locale.ROOT);
            if (name.matches("url\\..*\\.(insteadof|pushinsteadof)")
                    || name.startsWith("include.")
                    || name.startsWith("includeif.")
                    || name.equals("core.gitproxy")) {
                throw gitError("git repository config contains a "
                        + "forbidden key: " + name);
            }
        }
    }

    /** Config listing through the same hardened runner, no rescan. */
    private String gitRaw(Path dir, String... args) {
        // Temporarily route through git() with a non-remote
        // subcommand ("config"), which skips requireCleanRepoConfig.
        return git(dir, false, args);
    }

    private String gitQuiet(Path dir, String... args) {
        return gitQuiet(dir, false, args);
    }

    private String gitQuiet(Path dir, boolean allowFileProtocol,
                            String... args) {
        try {
            String out = git(dir, allowFileProtocol, args).trim();
            return out.isEmpty() ? "" : out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void deleteTree(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort cleanup of generated snapshot files
                }
            });
        }
    }

    private static String safe(String value) {
        String cleaned = value == null ? "x"
                : value.replaceAll("[^A-Za-z0-9_.-]", "_");
        // "." / ".." would escape the governance repo root.
        return cleaned.isBlank() || cleaned.equals(".")
                || cleaned.equals("..") ? "x" : cleaned;
    }

    private static String firstLine(String value) {
        if (value == null) {
            return "";
        }
        String line = value.lines().findFirst().orElse("");
        return line.length() > 200 ? line.substring(0, 200) : line;
    }

    /**
     * First line only, with the remote URL and any query string
     * stripped: git errors echo the URL they called, and a legacy
     * remote may carry a token in userinfo/query.
     */
    private static String sanitizeDetail(String value,
                                         String remote) {
        String line = firstLine(value);
        if (remote != null && !remote.isBlank()) {
            line = line.replace(remote,
                    GovernanceService.redactRemoteUrl(remote));
        }
        line = line.replaceAll("(?i)(https://[^/\\s?#]+)"
                + "[^\\s?#]*\\?\\S*", "$1/...");
        return line.length() > 200 ? line.substring(0, 200) : line;
    }

    private DesignException gitError(String message) {
        return new DesignException(GovernanceConstants.ERR_INVALID, 500,
                "Git operation failed: " + firstLine(message));
    }
}
