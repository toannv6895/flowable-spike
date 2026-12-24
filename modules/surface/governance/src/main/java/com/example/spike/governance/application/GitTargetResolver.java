package com.example.spike.governance.application;

import com.example.spike.design.api.DesignException;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Resolves the effective git target for an operation: the
 * environment row when {@code env} is given, the legacy policy
 * git fields when it is not (design 2026-12-24 §4.1). The two
 * are never synchronised — one source per operation, chosen by
 * the parameter, so the no-env differential stays byte-identical
 * to the legacy behaviour. Stored values are re-validated on
 * read-back (branch, base branch, provider, secret grammar) so
 * a row written directly to the DB cannot smuggle an unchecked
 * value into git argv or the provider API.
 */
@Component
public class GitTargetResolver {

    /** Effective git configuration for one operation. */
    record GitTarget(String envKey, String remoteUrl,
                     String branch, String baseBranch,
                     String provider, String secretRef,
                     boolean approvalRequired) {
    }

    private final GovernanceService governance;
    private final GovAppEnvironmentRepository environments;

    @Autowired
    public GitTargetResolver(
            GovernanceService governance,
            GovAppEnvironmentRepository environments) {
        this.governance = governance;
        this.environments = environments;
    }

    /** Fixture constructor: policy targets only. */
    GitTargetResolver(GovernanceService governance) {
        this.governance = governance;
        this.environments = null;
    }

    GitTarget resolve(String tenant, String workspace,
                      String appKey, String envKey) {
        if (envKey == null || envKey.isBlank()) {
            GovPolicyEntity policy = governance.policyEntity(
                    tenant, workspace, appKey);
            return new GitTarget(null, policy.getGitRemoteUrl(),
                    branchOrMain(policy.getGitBranch()),
                    branchOrMain(policy.getGitBaseBranch()),
                    GovernanceService.validateGitProvider(
                            policy.getGitProvider()),
                    GovernanceService.validateGitSecretRef(
                            policy.getGitSecretRef()),
                    policy.getApprovalRequired());
        }
        GovAppEnvironmentEntity env = environment(tenant,
                workspace, appKey, envKey);
        return new GitTarget(env.getEnvKey(),
                env.getGitRemoteUrl(),
                branchOrMain(env.getGitBranch()),
                branchOrMain(env.getGitBaseBranch()),
                GovernanceService.validateGitProvider(
                        env.getGitProvider()),
                GovernanceService.validateGitSecretRef(
                        env.getGitSecretRef()),
                env.isApprovalRequired() || env.isProduction());
    }

    GovAppEnvironmentEntity environment(String tenant,
                                        String workspace,
                                        String appKey,
                                        String envKey) {
        if (environments == null) {
            throw notFound();
        }
        return environments
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKey(
                        tenant, workspace, appKey, envKey)
                .orElseThrow(GitTargetResolver::notFound);
    }

    private static String branchOrMain(String branch) {
        return GovernanceService.validateBranch(
                branch == null || branch.isBlank()
                        ? "main" : branch);
    }

    private static DesignException notFound() {
        return new DesignException(
                GovernanceConstants.ERR_NOT_FOUND, 404,
                "Environment not found");
    }
}
