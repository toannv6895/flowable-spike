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

import com.example.spike.design.application.AppPackageService;
import com.example.spike.design.domain.DesignException;
import com.example.spike.governance.domain.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * App-level git [own-decision]: each app owns a local bare repository
 * (real git via the git CLI) holding one JSON snapshot file per model
 * ({@code models/<type>/<key>.json}). Commit / history / commit diff /
 * restore-from-commit are real. A remote URL + branch + secret://
 * reference can be configured; push is attempted without ever storing
 * or printing a credential (local-path remotes work; an https remote
 * needing auth fails closed and reports BLOCKED — partial, see
 * docs/governance-status.md).
 */
@Service
public class GitAppService {

    private final AppPackageService packages;
    private final GovernanceService governance;
    private final UnifiedAuditService audit;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path baseDir;

    public GitAppService(AppPackageService packages,
                         GovernanceService governance,
                         UnifiedAuditService audit,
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
            ModelingAccessControl.Identity identity, String workspaceKey,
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
                ? gitQuiet(bare, "rev-parse", "--short", "HEAD") : null);
        view.put("commits", Files.isDirectory(bare)
                ? history(identity, workspaceKey, appKey).size() : 0);
        return view;
    }

    /** Commit a snapshot of every app model into the bare repo. */
    public Map<String, Object> commit(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.EDIT);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        governance.captureAppRevisions(identity, workspaceKey, appKey,
                "git-commit");
        Path work = ensureWork(identity, workspace, appKey);
        try {
            Path modelsDir = work.resolve("models");
            deleteTree(modelsDir);
            Files.createDirectories(modelsDir);
            int files = 0;
            for (AppPackageService.ModelRef ref : packages.appModelRefs(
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
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        Path bare = bareRepo(identity, workspace, appKey);
        if (!Files.isDirectory(bare)
                || gitQuiet(bare, "rev-parse", "HEAD") == null) {
            return List.of();
        }
        String log = git(bare, "log", "--pretty=format:%H%x1f%an%x1f%ad%x1f%s",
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
            ModelingAccessControl.Identity identity, String workspaceKey,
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

    /** Restore model snapshots from a commit through owning modules. */
    public Map<String, Object> restore(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, String commit) {
        governance.requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.EDIT);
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
            ModelingAccessControl.Identity identity, String workspaceKey,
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
        GovernanceService.validateRemoteUrl(remote);
        Path bare = bareRepo(identity, workspace, appKey);
        if (!Files.isDirectory(bare)
                || gitQuiet(bare, "rev-parse", "HEAD") == null) {
            view.put("status", "NO_COMMITS");
            return view;
        }
        try {
            String out = git(bare, "push", remote,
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

    // --- git plumbing ---

    private String branch(GovPolicyEntity policy) {
        return policy.getGitBranch() == null
                || policy.getGitBranch().isBlank() ? "main"
                : policy.getGitBranch();
    }

    private Path bareRepo(ModelingAccessControl.Identity identity,
                          String workspace, String appKey) {
        return baseDir.resolve(safe(identity.effectiveTenant()))
                .resolve(safe(workspace)).resolve(safe(appKey) + ".git");
    }

    private Path ensureWork(ModelingAccessControl.Identity identity,
                            String workspace, String appKey) {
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
                git(work, "checkout", "-B", "main");
            } else {
                // Fast-forward the work clone to the bare head.
                gitQuiet(work, "fetch", "origin");
                gitQuiet(work, "reset", "--hard", "origin/main");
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
        return value == null ? "x"
                : value.replaceAll("[^A-Za-z0-9_.-]", "_");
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
