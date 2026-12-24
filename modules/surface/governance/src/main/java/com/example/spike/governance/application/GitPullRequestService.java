package com.example.spike.governance.application;

import java.io.IOException;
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
 * Pull/merge-request orchestration shared by every provider
 * (GitHub PR, GitLab MR; design 2026-12-24 §4.3, D8): list,
 * get and idempotent create read live from the provider —
 * there is deliberately no PR table, the provider is the
 * source of truth. No merge/close/comment endpoint.
 *
 * <p>Fail-closed before any secret resolves: the provider id
 * must be a known dialect (anything else is a 400 unsupported,
 * never a fake success), the git remote host and the API host
 * must both be exact entries in the operator allowlist (same
 * source, {@code spike.governance.git-remote-allowed-hosts}),
 * the API URL passes {@code EgressGuard} OPERATOR with a
 * pinned target, and only then is the token resolved through
 * the bound secret port (tenant from the identity, purpose
 * {@code GOVERNANCE_GIT}, destination = exact API host:port)
 * and sent via the pinned {@link HttpTransport} (redirects
 * never followed by the transport). Provider error bodies are
 * never echoed into a response or audit row: status plus the
 * generic {@code GOVERNANCE_PROVIDER_FAILED} code only, so a
 * provider that reflects the token cannot leak it here.
 *
 * <p>Create is idempotent per (head, base): an already-open
 * request is returned with {@code existed:true}; a create
 * conflict (GitHub 422 / GitLab 409, the race where one
 * appeared between check and create) re-queries and returns
 * the existing one the same way.
 */
@Service
public class GitPullRequestService {

    static final String ERR_PROVIDER_FAILED =
            "GOVERNANCE_PROVIDER_FAILED";
    private static final int MAX_TITLE_LENGTH = 256;
    private static final int MAX_BODY_LENGTH = 8192;
    private static final int LIST_CAP = 50;
    private static final Map<String, GitPullRequestProvider>
            PROVIDERS = Map.of(
                    GitHubPullRequestProvider.ID,
                    new GitHubPullRequestProvider(),
                    GitLabMergeRequestProvider.ID,
                    new GitLabMergeRequestProvider());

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
    public GitPullRequestService(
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

    /** Live list, cap 50; NOT_CONFIGURED without a provider. */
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
                context.provider().listPath(context.repo(),
                        wanted, LIST_CAP),
                null, 200, false);
        List<Map<String, Object>> items = new ArrayList<>();
        if (list.isArray()) {
            list.forEach(pr -> {
                if (context.provider().acceptsListState(pr,
                        wanted)) {
                    items.add(context.provider().item(pr));
                }
            });
        }
        view.put("status", "OK");
        view.put("provider", context.provider().id());
        view.put("items", items);
        return view;
    }

    /** One live item; provider 404 is a 404 here. */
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
        if (number <= 0) {
            throw invalid("number must be positive");
        }
        JsonNode pr = call(context, tenant, "GET",
                context.provider().getPath(context.repo(),
                        number),
                null, 200, true);
        return context.provider().item(pr);
    }

    /**
     * Create a request for the target head branch, or return
     * the already-open one ({@code existed:true}, no
     * duplicate). {@code pushFirst} pushes through the normal
     * push path first (its own audit); a failed push creates
     * nothing. Title/body content is the caller's
     * responsibility — it is not scanned for secrets, and that
     * is stated, not implied.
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
                JsonNode created;
                try {
                    created = call(context, tenant, "POST",
                            context.provider().createPath(
                                    context.repo()),
                            mapper.writeValueAsString(
                                    context.provider()
                                            .createPayload(mapper,
                                                    title, prBody,
                                                    head, base,
                                                    draft)),
                            201, false);
                } catch (ProviderStatusException conflict) {
                    if (conflict.status != context.provider()
                            .conflictStatus()) {
                        throw providerFailed(context,
                                conflict.status);
                    }
                    Map<String, Object> raced = findOpen(context,
                            tenant, head, base);
                    if (raced == null) {
                        throw providerFailed(context,
                                conflict.status);
                    }
                    raced.put("existed", true);
                    auditCreate(tenant, identity, appKey, context,
                            raced, true);
                    return raced;
                }
                Map<String, Object> view =
                        context.provider().item(created);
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
                                + " provider="
                                + context.provider().id()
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
                "env=" + envLabel(context) + " provider="
                        + context.provider().id() + " pr="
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
                context.provider().findOpenPath(context.repo(),
                        head, base, LIST_CAP),
                null, 200, false);
        if (list.isArray()) {
            for (JsonNode pr : list) {
                if (context.provider().matchesOpen(pr, head,
                        base)) {
                    return context.provider().item(pr);
                }
            }
        }
        return null;
    }

    // --- provider plumbing ---

    private record Context(GitPullRequestProvider provider,
            GitTargetResolver.GitTarget target,
            GitPullRequestProvider.RepoRef repo) {
    }

    /** Raw provider status, body deliberately discarded. */
    private static final class ProviderStatusException
            extends RuntimeException {
        private final int status;

        private ProviderStatusException(int status) {
            super("provider status " + status);
            this.status = status;
        }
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
        return requireContext(tenant, target);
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
        return requireContext(tenant, target);
    }

    /**
     * Validate everything that must hold before a secret
     * resolves: known provider, https remote, git egress,
     * exact allowlist for git host and API host, secret
     * reference present. Egress pinning + resolution happen
     * per call.
     */
    private Context requireContext(String tenant,
            GitTargetResolver.GitTarget target) {
        GitPullRequestProvider provider =
                PROVIDERS.get(target.provider());
        if (provider == null) {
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
        GitPullRequestProvider.RepoRef repo;
        try {
            repo = provider.repoRef(validated);
        } catch (GitPullRequestProvider
                .InvalidCoordinateException e) {
            throw invalid(e.getMessage());
        }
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
        return new Context(provider, target, repo);
    }

    /**
     * One provider call: egress-check + pin first, resolve the
     * token second (bound to tenant/purpose/API destination),
     * send pinned third. A non-expected status raises
     * {@link ProviderStatusException} with the body discarded;
     * callers convert it, except the create-conflict race.
     */
    private JsonNode call(Context context, String tenant,
                          String method, String path, String body,
                          int expectedStatus,
                          boolean singleItem) {
        String url = context.repo().apiBase() + path;
        EgressTarget pinned;
        try {
            pinned = egress.check(url, EgressPolicy.operator(
                    governance.gitAllowedHostEntries(), true));
        } catch (EgressBlockedException e) {
            throw new DesignException(ERR_PROVIDER_FAILED, 502,
                    context.provider().noun()
                            + " API egress blocked");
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
        Map<String, String> headers = context.provider()
                .headers(credential.token(), body != null);
        HttpTransport.Response response;
        try {
            response = transport.send(pinned, method, headers,
                    body, Duration.ofSeconds(10),
                    Duration.ofSeconds(30));
        } catch (IOException e) {
            throw providerFailed(context, 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw providerFailed(context, 0);
        }
        if (response.status() == 404 && singleItem) {
            throw new DesignException(
                    GovernanceConstants.ERR_NOT_FOUND, 404,
                    context.provider().noun() + " not found");
        }
        if (response.status() != expectedStatus) {
            if ("POST".equals(method)) {
                throw new ProviderStatusException(
                        response.status());
            }
            throw providerFailed(context, response.status());
        }
        try {
            return mapper.readTree(response.body() == null
                    ? "{}" : response.body());
        } catch (RuntimeException e) {
            throw providerFailed(context, response.status());
        }
    }

    private static DesignException providerFailed(
            Context context, int status) {
        return new DesignException(ERR_PROVIDER_FAILED, 502,
                context.provider().noun()
                        + " provider call failed"
                        + (status > 0 ? " (provider status "
                                + status + ")" : ""));
    }

    private static DesignException invalid(String message) {
        return new DesignException(
                GovernanceConstants.ERR_INVALID, 400, message);
    }
}
