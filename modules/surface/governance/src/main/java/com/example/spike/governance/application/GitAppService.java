package com.example.spike.governance.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.audit.api.AuditDefaults;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.audit.api.AuditTrail;

/**
 * App-level git [own-decision]: each app owns a local bare repository
 * (real git via the git CLI) holding one JSON snapshot file per model
 * ({@code models/<type>/<key>.json}). Commit / history / commit diff /
 * restore-from-commit are real. A remote URL + branch + secret://
 * reference can be configured; push is attempted without ever storing
 * or printing a credential (local-path remotes work only under
 * {@code spike.governance.git-remote-allowed-dir}; an https remote
 * needing auth fails closed and reports BLOCKED — partial, see
 * docs/governance-status.md). Restore/pull deploy snapshots, so
 * they require DEPLOY and do not bypass approvalRequired.
 */
@Service
public class GitAppService {

    private final AppPackages packages;
    private final GovernanceService governance;
    private final AuditTrail audit;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path baseDir;

    public GitAppService(AppPackages packages,
                         GovernanceService governance,
                         AuditTrail audit,
                         @Value("${spike.governance.git-dir:"
                                 + "${java.io.tmpdir}"
                                 + "/flowable-governance-git}")
                         String gitDir) {
        this.packages = packages;
        this.governance = governance;
        this.audit = audit;
        this.baseDir = Path.of(gitDir);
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
        view.put("branch", branch(policy));
        view.put("remoteUrl", policy.getGitRemoteUrl());
        view.put("secretRef", policy.getGitSecretRef());
        view.put("head", Files.isDirectory(bare)
                ? gitQuiet(bare, "rev-parse", "--short",
                        "refs/heads/" + branch(policy)) : null);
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
                git(work, "-c", "user.name=" + identity.effectiveUser(),
                        "-c", "user.email=" + identity.effectiveUser()
                                + "@local",
                        "commit", "-m", message);
                git(work, "push", "origin",
                        "HEAD:" + branch(governance.policyEntity(tenant,
                                workspace, appKey)));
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
     * Push the bare repo to the configured remote. No credential is
     * stored, resolved into a URL, or printed: local-path remotes work,
     * https remotes needing auth report BLOCKED (partial seam).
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
        view.put("remoteUrl", remote);
        view.put("branch", branch(policy));
        if (remote == null) {
            view.put("status", "NOT_CONFIGURED");
            return view;
        }
        governance.validateRemoteUrl(remote);
        Path bare = bareRepo(identity, workspace, appKey);
        if (!Files.isDirectory(bare)
                || gitQuiet(bare, "rev-parse", "HEAD") == null) {
            view.put("status", "NO_COMMITS");
            return view;
        }
        try {
            String out = git(bare, "push", "--", remote,
                    "HEAD:refs/heads/" + branch(policy));
            view.put("status", "PUSHED");
            view.put("detail", out.isBlank() ? "ok" : out.trim());
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.push",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.SUCCESS, "remote configured, pushed");
        } catch (DesignException e) {
            view.put("status", "BLOCKED");
            view.put("detail", "Remote push failed without stored "
                    + "credentials (secretRef="
                    + policy.getGitSecretRef() + " is a reference only; "
                    + "https auth injection is not wired in sandbox): "
                    + firstLine(e.getMessage()));
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.push",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE, "blocked: remote push failed");
        }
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
            git(work, "fetch", "origin");
            git(work, "checkout", "-B", name, "origin/" + name);
        } else if (create) {
            if (hasHead) {
                git(work, "checkout", "-B", name);
                git(work, "push", "origin", "HEAD:" + name);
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
     * Pull the configured branch from the remote and apply it to the
     * app models (restore through owning modules). Local-path
     * remotes are real; https/ssh remotes report BLOCKED because no
     * credential is stored or injected (secret:// is a reference).
     * Non-fast-forward pulls report CONFLICT, never a fake merge.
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
        String branch = branch(policy);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("remoteUrl", remote);
        view.put("branch", branch);
        if (remote == null) {
            view.put("status", "NOT_CONFIGURED");
            return view;
        }
        governance.validateRemoteUrl(remote);
        if (remote.matches("(?i)^(https?|ssh|git)://.*")
                || remote.contains("@") && remote.contains(":")) {
            view.put("status", "BLOCKED");
            view.put("detail", "Remote pull needs credential "
                    + "injection for secretRef=" + policy.getGitSecretRef()
                    + " (reference only); https pull is not wired, "
                    + "local-path remotes pull for real");
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.pull",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE, "blocked: https pull");
            return view;
        }
        Path work = ensureWork(identity, workspace, appKey, branch);
        try {
            git(work, "fetch", "--", remote, branch);
        } catch (DesignException e) {
            view.put("status", "BLOCKED");
            view.put("detail", "Fetch from local-path remote failed: "
                    + firstLine(e.getMessage()));
            return view;
        }
        String fetched = gitQuiet(work, "rev-parse", "FETCH_HEAD");
        String head = gitQuiet(work, "rev-parse", "HEAD");
        if (fetched == null) {
            view.put("status", "BLOCKED");
            view.put("detail", "Remote branch '" + branch
                    + "' not found");
            return view;
        }
        if (fetched.equals(head)) {
            view.put("status", "UP_TO_DATE");
            view.put("commit", fetched.substring(0, 12));
            return view;
        }
        try {
            git(work, "-c", "user.name=" + identity.effectiveUser(),
                    "-c", "user.email=" + identity.effectiveUser()
                            + "@local",
                    "merge", "--ff-only", "FETCH_HEAD");
        } catch (DesignException e) {
            gitQuiet(work, "merge", "--abort");
            view.put("status", "CONFLICT");
            view.put("detail", "Pull is not fast-forward: "
                    + firstLine(e.getMessage()));
            audit.record(tenant, AuditDefaults.GOVERNANCE, "git.pull",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.FAILURE, "conflict: not fast-forward");
            return view;
        }
        git(work, "push", "origin", "HEAD:" + branch);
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
        return GovernanceService.validateBranch(
                policy.getGitBranch() == null
                        || policy.getGitBranch().isBlank() ? "main"
                        : policy.getGitBranch());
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
                git(baseDir, "init", "--bare", "-b", "main",
                        bare.toString());
            }
            if (!Files.isDirectory(work.resolve(".git"))) {
                deleteTree(work);
                git(baseDir, "clone", bare.toString(), work.toString());
            }
            // Align the work clone with the configured branch in the
            // bare repo (creating it locally when it has no ref yet).
            gitQuiet(work, "fetch", "origin");
            if (gitQuiet(work, "rev-parse", "--verify",
                    "refs/remotes/origin/" + branch) != null) {
                git(work, "checkout", "-B", branch,
                        "origin/" + branch);
                gitQuiet(work, "reset", "--hard",
                        "origin/" + branch);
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
        List<String> command = new ArrayList<>(List.of("git", "-C",
                dir.toString()));
        command.addAll(List.of(args));
        try {
            Files.createDirectories(dir);
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            String out = new String(process.getInputStream()
                    .readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw gitError("git timed out");
            }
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

    private String gitQuiet(Path dir, String... args) {
        try {
            String out = git(dir, args).trim();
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

    private DesignException gitError(String message) {
        return new DesignException(GovernanceConstants.ERR_INVALID, 500,
                "Git operation failed: " + firstLine(message));
    }
}
