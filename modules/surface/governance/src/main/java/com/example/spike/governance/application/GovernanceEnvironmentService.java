package com.example.spike.governance.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovPromotionEntity;
import com.example.spike.governance.infrastructure.persistence.GovPromotionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Multi-environment registry + promotion in this deployment
 * (design 2026-12-24 §4.4, D9): each environment carries its
 * own git remote/branch/base/provider/secret reference and
 * approval rule; promotion restores a commit snapshot into
 * this deployment under the environment's approval gate and
 * records the outcome. Cross-instance promotion has two
 * channels: git PR merge + pull at the target instance, and
 * the direct package API (lát D, superseding D9 in part — the
 * git channel stays). This service owns the registry rows
 * both channels read; the direct send/receive lives in
 * {@link PromotionSenderService} /
 * {@link PromotionInboundService}.
 * {@code production=true} forces {@code approvalRequired} on
 * the server, whatever the caller sent.
 */
@Service
public class GovernanceEnvironmentService {

    private final GovernanceService governance;
    private final GitTargetResolver targets;
    private final GitAppService git;
    private final GitOperationClaim claim;
    private final GovAppEnvironmentRepository environments;
    private final GovPromotionRepository promotions;
    private final AuditTrail audit;
    private final PromotionTargetPolicy promotionTargets;

    @org.springframework.beans.factory.annotation.Autowired
    public GovernanceEnvironmentService(
            GovernanceService governance,
            GitTargetResolver targets, GitAppService git,
            GitOperationClaim claim,
            GovAppEnvironmentRepository environments,
            GovPromotionRepository promotions, AuditTrail audit,
            PromotionTargetPolicy promotionTargets) {
        this.governance = governance;
        this.targets = targets;
        this.git = git;
        this.claim = claim;
        this.environments = environments;
        this.promotions = promotions;
        this.audit = audit;
        this.promotionTargets = promotionTargets;
    }

    /** Fixture constructor: https-only promotion targets. */
    public GovernanceEnvironmentService(
            GovernanceService governance,
            GitTargetResolver targets, GitAppService git,
            GitOperationClaim claim,
            GovAppEnvironmentRepository environments,
            GovPromotionRepository promotions, AuditTrail audit) {
        this(governance, targets, git, claim, environments,
                promotions, audit,
                new PromotionTargetPolicy("", false));
    }

    public List<Map<String, Object>> list(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.VIEW);
        String workspace = governance.workspaceOf(
                identity.effectiveTenant(), workspaceKey, appKey);
        return environments
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByEnvKeyAsc(
                        identity.effectiveTenant(), workspace,
                        appKey)
                .stream().map(GovernanceEnvironmentService::view)
                .toList();
    }

    /** Upsert one environment with optimistic version check. */
    @Transactional
    public Map<String, Object> save(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, JsonNode body) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        validateEnvKey(envKey);
        String displayName = GovernanceService.textOrNull(body,
                "displayName");
        if (displayName != null && displayName.length() > 255) {
            throw invalid("displayName is too long");
        }
        String remote = GovernanceService.textOrNull(body,
                "gitRemoteUrl");
        String canonicalRemote = remote == null ? null
                : governance.validateRemoteUrl(remote, tenant)
                        .remote();
        String branch = branchOrNull(body, "gitBranch");
        String baseBranch = branchOrNull(body, "gitBaseBranch");
        String provider = GovernanceService.validateGitProvider(
                GovernanceService.textOrNull(body, "gitProvider"));
        String secretRef = GovernanceService
                .validateGitSecretRef(GovernanceService
                        .textOrNull(body, "gitSecretRef"));
        String targetBaseUrl = GovernanceService
                .textOrNull(body, "targetBaseUrl");
        String canonicalTarget = targetBaseUrl == null ? null
                : promotionTargets.validateBaseUrl(targetBaseUrl)
                        .baseUrl();
        String targetSecretRef = GovernanceService
                .validateSecretRef(GovernanceService
                        .textOrNull(body, "targetSecretRef"),
                        "targetSecretRef");
        if (canonicalTarget != null && targetSecretRef == null) {
            throw invalid("targetSecretRef is required when"
                    + " targetBaseUrl is set");
        }
        boolean inboundEnabled = body != null
                && body.path("inboundEnabled").asBoolean(false);
        String inboundSecretRef = GovernanceService
                .validateSecretRef(GovernanceService
                        .textOrNull(body, "inboundSecretRef"),
                        "inboundSecretRef");
        if (inboundEnabled && inboundSecretRef == null) {
            throw invalid("inboundSecretRef is required when"
                    + " inboundEnabled is true");
        }
        boolean production = body != null
                && body.path("production").asBoolean(false);
        boolean approvalRequired = production || (body != null
                && body.path("approvalRequired")
                        .asBoolean(false));
        Long expectedVersion = body == null
                || !body.path("expectedVersion").isNumber()
                        ? null
                        : body.path("expectedVersion").asLong();
        GovAppEnvironmentEntity row = environments
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKey(
                        tenant, workspace, appKey, envKey)
                .orElse(null);
        if (row == null) {
            if (expectedVersion != null && expectedVersion != 0) {
                throw conflict(envKey);
            }
            row = new GovAppEnvironmentEntity();
            row.setTenantId(tenant);
            row.setWorkspaceKey(workspace);
            row.setAppKey(appKey);
            row.setEnvKey(envKey);
            row.setVersion(1);
        } else {
            if (expectedVersion == null
                    || expectedVersion != row.getVersion()) {
                throw conflict(envKey);
            }
            row.setVersion(row.getVersion() + 1);
        }
        row.setDisplayName(displayName);
        row.setGitRemoteUrl(canonicalRemote);
        row.setGitBranch(branch);
        row.setGitBaseBranch(baseBranch);
        row.setGitProvider(provider);
        row.setGitSecretRef(secretRef);
        row.setTargetBaseUrl(canonicalTarget);
        row.setTargetSecretRef(targetSecretRef);
        row.setInboundEnabled(inboundEnabled);
        row.setInboundSecretRef(inboundSecretRef);
        row.setApprovalRequired(approvalRequired);
        row.setProduction(production);
        row.setUpdatedBy(identity.effectiveUser());
        row.setUpdatedAt(Instant.now());
        environments.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE,
                "environment.save", identity.effectiveUser(),
                "app", appKey, AuditDefaults.SUCCESS,
                "environment=" + envKey + " version="
                        + row.getVersion() + " production="
                        + production + " approvalRequired="
                        + approvalRequired + " directTarget="
                        + (canonicalTarget != null)
                        + " inboundEnabled=" + inboundEnabled);
        return view(row);
    }

    @Transactional
    public Map<String, Object> delete(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        GovAppEnvironmentEntity row = targets.environment(
                tenant, workspace, appKey, envKey);
        environments.delete(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE,
                "environment.delete", identity.effectiveUser(),
                "app", appKey, AuditDefaults.SUCCESS,
                "environment=" + envKey);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("envKey", envKey);
        view.put("deleted", true);
        return view;
    }

    /**
     * Promote a commit snapshot into this deployment under the
     * environment's approval gate. An approval-required
     * environment (production always is) refuses with 409
     * until the change goes through the existing approval
     * flow — promotion never bypasses it.
     */
    public Map<String, Object> promote(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, JsonNode body) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.DEPLOY);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        GovAppEnvironmentEntity env = targets.environment(
                tenant, workspace, appKey, envKey);
        String commit = GovernanceService.textOrNull(body,
                "commit");
        if (commit == null
                || !commit.matches("[0-9a-fA-F]{4,64}")) {
            throw invalid("commit is required");
        }
        String reason = GovernanceService.textOrNull(body,
                "reason");
        if (reason != null && reason.length() > 1024) {
            throw invalid("reason is too long (max 1024 chars)");
        }
        if (env.isApprovalRequired() || env.isProduction()) {
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    "environment.promote.denied",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.DENY,
                    "environment=" + envKey
                            + " approvalRequired=true");
            throw new DesignException(
                    GovernanceConstants.ERR_APPROVAL_REQUIRED,
                    409, "Deployment approval is required for "
                            + "environment '" + envKey
                            + "'; submit an approval request "
                            + "instead");
        }
        try (var held = claim.acquire(tenant, workspace,
                appKey)) {
            String snapshotHash = git.commitSnapshotHash(
                    identity, workspace, appKey, commit);
            Map<String, Object> restored = git.restoreCommit(
                    identity, workspace, appKey, commit, false);
            int restoredCount = ((List<?>) restored
                    .get("restored")).size();
            int failedCount = ((List<?>) restored
                    .get("failed")).size();
            String status = failedCount == 0 ? "SUCCESS"
                    : restoredCount == 0 ? "FAILED" : "PARTIAL";
            GovPromotionEntity row = new GovPromotionEntity();
            row.setTenantId(tenant);
            row.setWorkspaceKey(workspace);
            row.setAppKey(appKey);
            row.setEnvKey(envKey);
            row.setCommitSha(commit);
            row.setChannel("GIT");
            row.setSnapshotHash(snapshotHash);
            row.setStatus(status);
            row.setActor(identity.effectiveUser());
            row.setReason(reason);
            row.setCreatedAt(Instant.now());
            promotions.save(row);
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    "environment.promote",
                    identity.effectiveUser(), "app", appKey,
                    failedCount == 0 ? AuditDefaults.SUCCESS
                            : AuditDefaults.FAILURE,
                    "environment=" + envKey + " commit="
                            + commit + " status=" + status
                            + " restored=" + restoredCount
                            + " failed=" + failedCount);
            Map<String, Object> view = view(row);
            view.put("restored", restored.get("restored"));
            view.put("failed", restored.get("failed"));
            return view;
        }
    }

    /** Promotion history, newest first, cap 100. */
    public List<Map<String, Object>> promotions(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.VIEW);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        targets.environment(tenant, workspace, appKey, envKey);
        return promotions
                .findByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyOrderByIdDesc(
                        tenant, workspace, appKey, envKey)
                .stream().limit(100)
                .map(GovernanceEnvironmentService::view)
                .toList();
    }

    static String validateEnvKey(String envKey) {
        if (envKey == null
                || !envKey.matches("[a-z][a-z0-9-]{0,63}")) {
            throw invalid("environment key must be "
                    + "[a-z][a-z0-9-]{0,63}");
        }
        return envKey;
    }

    private static String branchOrNull(JsonNode body,
                                       String field) {
        String branch = GovernanceService.textOrNull(body,
                field);
        return branch == null ? null
                : GovernanceService.validateBranch(branch);
    }

    static Map<String, Object> view(
            GovAppEnvironmentEntity row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("envKey", row.getEnvKey());
        view.put("displayName", row.getDisplayName());
        view.put("gitRemoteUrl", GovernanceService
                .redactRemoteUrl(row.getGitRemoteUrl()));
        view.put("gitBranch", row.getGitBranch());
        view.put("gitBaseBranch", row.getGitBaseBranch());
        view.put("gitProvider", row.getGitProvider());
        view.put("gitSecretRef", row.getGitSecretRef());
        view.put("targetBaseUrl", GovernanceService
                .redactRemoteUrl(row.getTargetBaseUrl()));
        view.put("targetSecretRef", row.getTargetSecretRef());
        view.put("inboundEnabled", row.isInboundEnabled());
        view.put("inboundSecretRef", row.getInboundSecretRef());
        view.put("approvalRequired", row.isApprovalRequired());
        view.put("production", row.isProduction());
        view.put("version", row.getVersion());
        view.put("updatedBy", row.getUpdatedBy());
        view.put("updatedAt", String.valueOf(row.getUpdatedAt()));
        return view;
    }

    static Map<String, Object> view(GovPromotionEntity row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", row.getId());
        view.put("envKey", row.getEnvKey());
        view.put("commit", row.getCommitSha());
        view.put("snapshotHash", row.getSnapshotHash());
        view.put("status", row.getStatus());
        view.put("channel", row.getChannel() == null
                ? "GIT" : row.getChannel());
        view.put("targetBaseUrl", GovernanceService
                .redactRemoteUrl(row.getTargetBaseUrl()));
        view.put("packageHash", row.getPackageHash());
        view.put("remoteStatus", row.getRemoteStatus());
        view.put("actor", row.getActor());
        view.put("reason", row.getReason());
        view.put("createdAt", String.valueOf(row.getCreatedAt()));
        return view;
    }

    private static DesignException conflict(String envKey) {
        return new DesignException(
                GovernanceConstants.ERR_CONFLICT, 409,
                "Environment '" + envKey + "' was changed; "
                        + "reload and retry with its current "
                        + "version");
    }

    private static DesignException invalid(String message) {
        return new DesignException(
                GovernanceConstants.ERR_INVALID, 400, message);
    }
}
