package com.example.spike.governance.application;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressPolicy;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Minimal GitHub pull-request provider (design 2026-12-24
 * §4.3, D8): list/get/create read live from the provider —
 * there is deliberately no PR table, the provider is the
 * source of truth. No merge/close/comment endpoint.
 *
 * <p>Fail-closed before any secret resolves: provider must be
 * {@code GITHUB} (other values are a 400 unsupported, never a
 * fake success), the git remote host and the API host must both
 * be exact entries in the operator allowlist (same source,
 * {@code spike.governance.git-remote-allowed-hosts}), the API
 * URL passes {@code EgressGuard} OPERATOR with a pinned target,
 * and only then is the token resolved through the bound secret
 * port (purpose {@code GOVERNANCE_GIT}, destination = API host)
 * and sent as a Bearer header via the pinned
 * {@link HttpTransport} (redirects never followed by the
 * transport). Provider error bodies are never echoed into a
 * response or audit row: status plus the generic
 * {@code GOVERNANCE_PROVIDER_FAILED} code only.
 */
@Service
public class GitHubPullRequestClient {

    static final String PROVIDER = "GITHUB";
    static final String ERR_PROVIDER_FAILED =
            "GOVERNANCE_PROVIDER_FAILED";
    private static final int MAX_TITLE_LENGTH = 256;
    private static final int MAX_BODY_LENGTH = 8192;
    private static final int LIST_CAP = 50;

    /** Provider coordinates parsed from the https remote. */
    record RepoRef(String owner, String repo, String apiBase,
                   String apiHost, int apiPort) {
    }

    private final GovernanceService governance;
    private final GitTargetResolver targets;
    private final GitCredentialInjector injector;
    private final GitOperationClaim claim;
    private final GitAppService git;
    private final AuditTrail audit;
    private final EgressGuard egress;
    private final HttpTransport transport;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public GitHubPullRequestClient(
            GovernanceService governance,
            GitTargetResolver targets,
            GitCredentialInjector injector,
            GitOperationClaim claim, GitAppService git,
            AuditTrail audit, EgressGuard egress,
            HttpTransport transport) {
        this.governance = governance;
        this.targets = targets;
        this.injector = injector;
        this.claim = claim;
        this.git = git;
        this.audit = audit;
        this.egress = egress;
        this.transport = transport;
    }

    /** Live PR list, cap 50; NOT_CONFIGURED without a provider. */
    public Map<String, Object> list(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, String state) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.VIEW);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        String wanted = state == null || state.isBlank()
                ? "open" : state;
        if (!List.of("open", "closed", "all").contains(wanted)) {
            throw invalid("state must be open, closed or all");
        }
        Context context = context(tenant, workspace, appKey,
                envKey);
        Map<String, Object> view = new LinkedHashMap<>();
        if (context == null) {
            view.put("status", "NOT_CONFIGURED");
            view.put("items", List.of());
            return view;
        }
        JsonNode list = call(context, tenant, "GET",
                "/repos/" + context.repo().owner() + "/"
                        + context.repo().repo()
                        + "/pulls?state=" + wanted
                        + "&per_page=" + LIST_CAP, null, 200);
        List<Map<String, Object>> items = new ArrayList<>();
        if (list.isArray()) {
            list.forEach(pr -> items.add(item(pr)));
        }
        view.put("status", "OK");
        view.put("items", items);
        return view;
    }

    /** One live PR; provider 404 is a 404 here. */
    public Map<String, Object> get(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, int number) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.VIEW);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        Context context = requireContext(tenant, workspace,
                appKey, envKey);
        JsonNode pr = call(context, tenant, "GET",
                "/repos/" + context.repo().owner() + "/"
                        + context.repo().repo() + "/pulls/"
                        + number, null, 200);
        return item(pr);
    }

    /**
     * Create a PR for the target head branch, or return the
     * already-open one ({@code existed:true}, no duplicate).
     * {@code pushFirst} pushes through the normal push path
     * first (its own audit); a failed push creates nothing.
     * Title/body content is the caller's responsibility — it is
     * not scanned for secrets, and that is stated, not implied.
     */
    public Map<String, Object> create(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.DEPLOY);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        String envKey = GovernanceService.textOrNull(body, "env");
        String title = GovernanceService.textOrNull(body, "title");
        if (title == null || title.length() > MAX_TITLE_LENGTH) {
            throw invalid("title is required (max "
                    + MAX_TITLE_LENGTH + " chars)");
        }
        String prBody = GovernanceService.textOrNull(body, "body");
        if (prBody != null && prBody.length() > MAX_BODY_LENGTH) {
            throw invalid("body is too long (max "
                    + MAX_BODY_LENGTH + " chars)");
        }
        boolean draft = body != null
                && body.path("draft").asBoolean(false);
        boolean pushFirst = body != null
                && body.path("pushFirst").asBoolean(false);
        try (var held = claim.acquire(tenant, workspace,
                appKey)) {
            Context context = requireContext(tenant, workspace,
                    appKey, envKey);
            String head = context.target().branch();
            String base = context.target().baseBranch();
            if (head.equals(base)) {
                throw invalid("head and base branch must differ");
            }
            if (pushFirst) {
                Map<String, Object> pushed = git.pushRemote(
                        identity, workspaceKey, appKey, envKey);
                if (!"PUSHED".equals(pushed.get("status"))) {
                    Map<String, Object> view =
                            new LinkedHashMap<>();
                    view.put("status", pushed.get("status"));
                    view.put("push", pushed);
                    return view;
                }
            }
            try {
                Map<String, Object> existing = findOpen(context,
                        tenant, head, base);
                if (existing != null) {
                    existing.put("existed", true);
                    auditCreate(tenant, identity, appKey, context,
                            existing, true);
                    return existing;
                }
                var payload = mapper.createObjectNode();
                payload.put("title", title);
                payload.put("head", head);
                payload.put("base", base);
                payload.put("draft", draft);
                if (prBody != null) {
                    payload.put("body", prBody);
                }
                JsonNode created = call(context, tenant, "POST",
                        "/repos/" + context.repo().owner() + "/"
                                + context.repo().repo() + "/pulls",
                        mapper.writeValueAsString(payload), 201);
                Map<String, Object> view = item(created);
                view.put("existed", false);
                auditCreate(tenant, identity, appKey, context,
                        view, false);
                return view;
            } catch (DesignException e) {
                audit.record(tenant, AuditDefaults.GOVERNANCE,
                        "git.pr.create",
                        identity.effectiveUser(), "app", appKey,
                        AuditDefaults.FAILURE,
                        "env=" + envLabel(context)
                                + " head=" + head + " base="
                                + base + " code="
                                + e.getErrorCode());
                throw e;
            }
        }
    }

    private void auditCreate(String tenant,
                             EngineAccess.Identity identity,
                             String appKey, Context context,
                             Map<String, Object> pr,
                             boolean existed) {
        audit.record(tenant, AuditDefaults.GOVERNANCE,
                "git.pr.create", identity.effectiveUser(), "app",
                appKey, AuditDefaults.SUCCESS,
                "env=" + envLabel(context) + " pr="
                        + pr.get("number") + " head="
                        + pr.get("headBranch") + " base="
                        + pr.get("baseBranch") + " existed="
                        + existed);
    }

    private static String envLabel(Context context) {
        return context.target().envKey() == null ? "default"
                : context.target().envKey();
    }

    private Map<String, Object> findOpen(Context context,
                                         String tenant,
                                         String head,
                                         String base) {
        JsonNode list = call(context, tenant, "GET",
                "/repos/" + context.repo().owner() + "/"
                        + context.repo().repo()
                        + "/pulls?state=open&head="
                        + context.repo().owner() + ":" + head
                        + "&per_page=" + LIST_CAP, null, 200);
        if (list.isArray()) {
            for (JsonNode pr : list) {
                if (base.equals(pr.path("base").path("ref")
                        .asText())) {
                    return item(pr);
                }
            }
        }
        return null;
    }

    static Map<String, Object> item(JsonNode pr) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("number", pr.path("number").asInt());
        view.put("title", pr.path("title").asText(null));
        view.put("state", pr.path("state").asText(null));
        view.put("draft", pr.path("draft").asBoolean(false));
        view.put("headBranch",
                pr.path("head").path("ref").asText(null));
        view.put("baseBranch",
                pr.path("base").path("ref").asText(null));
        view.put("headSha",
                pr.path("head").path("sha").asText(null));
        view.put("url", pr.path("html_url").asText(null));
        view.put("createdAt",
                pr.path("created_at").asText(null));
        view.put("updatedAt",
                pr.path("updated_at").asText(null));
        return view;
    }

    // --- provider plumbing ---

    private record Context(
            GitTargetResolver.GitTarget target, RepoRef repo) {
    }

    /** Null when no provider is configured for the target. */
    private Context context(String tenant, String workspace,
                            String appKey, String envKey) {
        GitTargetResolver.GitTarget target = targets.resolve(
                tenant, workspace, appKey, envKey);
        if (target.provider() == null
                || "NONE".equals(target.provider())) {
            return null;
        }
        return requireContext(tenant, workspace, appKey, envKey,
                target);
    }

    private Context requireContext(String tenant,
                                   String workspace,
                                   String appKey, String envKey) {
        GitTargetResolver.GitTarget target = targets.resolve(
                tenant, workspace, appKey, envKey);
        if (target.provider() == null
                || "NONE".equals(target.provider())) {
            throw invalid("git provider is not configured for "
                    + "this app/environment");
        }
        return requireContext(tenant, workspace, appKey, envKey,
                target);
    }

    /**
     * Validate everything that must hold before a secret
     * resolves: provider, https remote, git egress, exact
     * allowlist for git host and API host, secret reference
     * present. Egress pinning + resolution happen per call.
     */
    private Context requireContext(
            String tenant, String workspace, String appKey,
            String envKey, GitTargetResolver.GitTarget target) {
        if (!PROVIDER.equals(target.provider())) {
            throw invalid("git provider '" + target.provider()
                    + "' is not supported");
        }
        if (target.remoteUrl() == null) {
            throw invalid("no git remote configured");
        }
        GovernanceService.ValidatedRemote validated =
                governance.validateRemoteUrl(target.remoteUrl(),
                        tenant);
        if (!validated.https()) {
            throw invalid("pull requests need an https git "
                    + "remote");
        }
        governance.checkHttpsEgress(validated);
        governance.requireAllowlistedHttps(validated);
        RepoRef repo = repoRef(validated);
        if (!governance.gitHostAllowlisted(repo.apiHost(),
                repo.apiPort())) {
            throw invalid("pull-request API host is not in the "
                    + "operator allowlist (spike.governance"
                    + ".git-remote-allowed-hosts)");
        }
        if (target.secretRef() == null) {
            throw invalid("pull requests need a gitSecretRef "
                    + "credential");
        }
        return new Context(target, repo);
    }

    /**
     * Owner/repo + API base from the validated remote:
     * github.com maps to api.github.com, any other allowlisted
     * host is GitHub Enterprise at {@code https://<host>/api/v3}.
     * Slug is exactly two strict segments; percent-encoding or
     * extra slashes are a 400, never a different API path.
     */
    static RepoRef repoRef(
            GovernanceService.ValidatedRemote validated) {
        URI uri = URI.create(validated.remote());
        String path = uri.getPath() == null ? "" : uri.getPath();
        String[] parts = path.split("/", -1);
        if (parts.length != 3 || parts[1].isBlank()
                || parts[2].isBlank() || path.contains("%")) {
            throw invalid("git remote path must be "
                    + "/<owner>/<repo> for pull requests");
        }
        String owner = parts[1];
        String repo = parts[2].endsWith(".git")
                ? parts[2].substring(0, parts[2].length() - 4)
                : parts[2];
        if (!owner.matches("[A-Za-z0-9][A-Za-z0-9-]*")
                || !repo.matches("[A-Za-z0-9][A-Za-z0-9._-]*")
                || repo.contains("..")) {
            throw invalid("git remote owner/repo is not a valid "
                    + "GitHub coordinate");
        }
        if ("github.com".equals(validated.host())
                && validated.port() == 443) {
            return new RepoRef(owner, repo,
                    "https://api.github.com", "api.github.com",
                    443);
        }
        String authority = validated.host().contains(":")
                ? "[" + validated.host() + "]" : validated.host();
        String base = "https://" + authority
                + (validated.port() == 443
                        ? "" : ":" + validated.port())
                + "/api/v3";
        return new RepoRef(owner, repo, base, validated.host(),
                validated.port());
    }

    /**
     * One provider call: egress-check + pin first, resolve the
     * token second, send pinned third. Any non-expected status
     * is the generic provider failure (404 stays 404 for get).
     */
    private JsonNode call(Context context, String tenant,
                          String method, String path, String body,
                          int expectedStatus) {
        String url = context.repo().apiBase() + path;
        EgressTarget pinned;
        try {
            pinned = egress.check(url, EgressPolicy.operator(
                    governance.gitAllowedHostEntries(), true));
        } catch (EgressBlockedException e) {
            throw new DesignException(ERR_PROVIDER_FAILED, 502,
                    "Pull-request API egress blocked");
        }
        GitCredentialInjector.Resolved credential =
                injector.resolve(tenant,
                        context.target().secretRef(),
                        context.repo().apiHost(),
                        context.repo().apiPort());
        if (!credential.ok()) {
            throw invalid(credential.blockedReason() == null
                    ? "pull requests need a gitSecretRef "
                            + "credential"
                    : credential.blockedReason());
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization",
                "Bearer " + credential.token());
        headers.put("Accept", "application/vnd.github+json");
        headers.put("X-GitHub-Api-Version", "2022-11-28");
        headers.put("User-Agent", "flowable-governance");
        if (body != null) {
            headers.put("Content-Type", "application/json");
        }
        HttpTransport.Response response;
        try {
            response = transport.send(pinned, method, headers,
                    body, Duration.ofSeconds(10),
                    Duration.ofSeconds(30));
        } catch (IOException e) {
            throw providerFailed(0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw providerFailed(0);
        }
        if (response.status() == 404
                && expectedStatus == 200
                && "GET".equals(method)
                && path.contains("/pulls/")) {
            throw new DesignException(
                    GovernanceConstants.ERR_NOT_FOUND, 404,
                    "Pull request not found");
        }
        if (response.status() != expectedStatus) {
            throw providerFailed(response.status());
        }
        try {
            return mapper.readTree(response.body() == null
                    ? "{}" : response.body());
        } catch (RuntimeException e) {
            throw providerFailed(response.status());
        }
    }

    private static DesignException providerFailed(int status) {
        return new DesignException(ERR_PROVIDER_FAILED, 502,
                "Pull-request provider call failed"
                        + (status > 0 ? " (provider status "
                                + status + ")" : ""));
    }

    private static DesignException invalid(String message) {
        return new DesignException(
                GovernanceConstants.ERR_INVALID, 400, message);
    }
}
