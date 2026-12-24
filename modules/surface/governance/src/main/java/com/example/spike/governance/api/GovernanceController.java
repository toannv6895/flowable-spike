package com.example.spike.governance.api;

import java.util.List;
import java.util.Map;

import com.example.spike.governance.application.GitAppService;
import com.example.spike.governance.application.GitHubPullRequestClient;
import com.example.spike.governance.application.GovernanceEnvironmentService;
import com.example.spike.governance.application.PromotionInboundService;
import com.example.spike.governance.application.PromotionSenderService;
import com.example.spike.governance.application.GovernanceService;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Governance API under /api/design/governance: revision diff,
 * deployment approval, app git, custom roles, app policy. Global
 * design read/write gates apply first, then per-app permissions
 * (when assignments exist); tenant scope is the caller's tenant, so
 * another tenant's app is 404.
 */
@RestController
@RequestMapping("/api/design/governance")
public class GovernanceController {

    private final GovernanceService governance;
    private final GitAppService git;
    private final GitHubPullRequestClient pullRequests;
    private final GovernanceEnvironmentService environments;
    private final PromotionSenderService promotionSender;
    private final PromotionInboundService promotionInbound;
    private final EngineAccess accessControl;

    public GovernanceController(
            GovernanceService governance, GitAppService git,
            GitHubPullRequestClient pullRequests,
            GovernanceEnvironmentService environments,
            PromotionSenderService promotionSender,
            PromotionInboundService promotionInbound,
            EngineAccess accessControl) {
        this.governance = governance;
        this.git = git;
        this.pullRequests = pullRequests;
        this.environments = environments;
        this.promotionSender = promotionSender;
        this.promotionInbound = promotionInbound;
        this.accessControl = accessControl;
    }

    @GetMapping("/apps/{appKey}/policy")
    public Map<String, Object> policy(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.policy(read(user, tenant, groups),
                workspaceKey, appKey);
    }

    @PutMapping("/apps/{appKey}/policy")
    public Map<String, Object> savePolicy(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return governance.savePolicy(write(user, tenant, groups),
                workspaceKey, appKey, body);
    }

    // --- revision diff ---

    @GetMapping("/apps/{appKey}/models/{type}/{key}/revisions")
    public List<Map<String, Object>> revisions(
            @PathVariable String appKey, @PathVariable String type,
            @PathVariable String key,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.revisionHistory(read(user, tenant, groups),
                workspaceKey, appKey, type, key);
    }

    @PostMapping("/apps/{appKey}/models/{type}/{key}/revisions")
    public Map<String, Object> capture(
            @PathVariable String appKey, @PathVariable String type,
            @PathVariable String key,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.captureRevision(write(user, tenant, groups),
                workspaceKey, appKey, type, key);
    }

    @GetMapping("/apps/{appKey}/models/{type}/{key}/diff")
    public Map<String, Object> diff(
            @PathVariable String appKey, @PathVariable String type,
            @PathVariable String key,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) Integer from,
            @RequestParam(required = false) Integer to,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.revisionDiff(read(user, tenant, groups),
                workspaceKey, appKey, type, key, from, to);
    }

    // --- deployment approval ---

    @PostMapping("/apps/{appKey}/approvals")
    public Map<String, Object> submit(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return governance.submitApproval(write(user, tenant, groups),
                workspaceKey, appKey, body);
    }

    @GetMapping("/apps/{appKey}/approvals")
    public List<Map<String, Object>> approvals(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) String scope,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.listApprovals(read(user, tenant, groups),
                workspaceKey, appKey, scope);
    }

    @GetMapping("/approvals/{id}")
    public Map<String, Object> approval(
            @PathVariable Long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.getApproval(read(user, tenant, groups), id);
    }

    @GetMapping("/approvals/{id}/comments")
    public List<Map<String, Object>> comments(
            @PathVariable Long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.listComments(read(user, tenant, groups), id);
    }

    @PostMapping("/approvals/{id}/comments")
    public Map<String, Object> addComment(
            @PathVariable Long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return governance.addComment(write(user, tenant, groups), id,
                body);
    }

    @PostMapping("/approvals/{id}/approve")
    public Map<String, Object> approve(
            @PathVariable Long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return governance.decideApproval(write(user, tenant, groups),
                id, true, body);
    }

    @PostMapping("/approvals/{id}/reject")
    public Map<String, Object> reject(
            @PathVariable Long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return governance.decideApproval(write(user, tenant, groups),
                id, false, body);
    }

    // --- app git ---

    @GetMapping("/apps/{appKey}/git")
    public Map<String, Object> gitStatus(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return git.status(read(user, tenant, groups), workspaceKey,
                appKey);
    }

    @PostMapping("/apps/{appKey}/git/commit")
    public Map<String, Object> gitCommit(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return git.commit(write(user, tenant, groups), workspaceKey,
                appKey, body);
    }

    @GetMapping("/apps/{appKey}/git/history")
    public List<Map<String, Object>> gitHistory(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return git.history(read(user, tenant, groups), workspaceKey,
                appKey);
    }

    @GetMapping("/apps/{appKey}/git/commits/{commit}/diff")
    public Map<String, Object> gitDiff(
            @PathVariable String appKey, @PathVariable String commit,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return git.commitDiff(read(user, tenant, groups), workspaceKey,
                appKey, commit);
    }

    @PostMapping("/apps/{appKey}/git/commits/{commit}/restore")
    public Map<String, Object> gitRestore(
            @PathVariable String appKey, @PathVariable String commit,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return git.restore(write(user, tenant, groups), workspaceKey,
                appKey, commit);
    }

    @PostMapping("/apps/{appKey}/git/push")
    public Map<String, Object> gitPush(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) String env,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return git.pushRemote(write(user, tenant, groups),
                workspaceKey, appKey, env);
    }

    @GetMapping("/apps/{appKey}/git/branches")
    public Map<String, Object> gitBranches(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return git.branches(read(user, tenant, groups), workspaceKey,
                appKey);
    }

    @PostMapping("/apps/{appKey}/git/branches")
    public Map<String, Object> gitSwitchBranch(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return git.switchBranch(write(user, tenant, groups),
                workspaceKey, appKey, body);
    }

    @PostMapping("/apps/{appKey}/git/pull")
    public Map<String, Object> gitPull(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) String env,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return git.pullRemote(write(user, tenant, groups),
                workspaceKey, appKey, env);
    }

    // --- git pull requests (GitHub minimal, design §5.4) ---

    @PostMapping("/apps/{appKey}/git/pull-requests")
    public ResponseEntity<Map<String, Object>>
            gitPullRequestCreate(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        Map<String, Object> created = pullRequests.create(
                write(user, tenant, groups), workspaceKey,
                appKey, body);
        boolean existed = Boolean.TRUE.equals(
                created.get("existed"));
        return ResponseEntity.status(existed ? 200 : 201)
                .body(created);
    }

    @GetMapping("/apps/{appKey}/git/pull-requests")
    public Map<String, Object> gitPullRequests(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) String env,
            @RequestParam(required = false) String state,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return pullRequests.list(read(user, tenant, groups),
                workspaceKey, appKey, env, state);
    }

    @GetMapping("/apps/{appKey}/git/pull-requests/{number}")
    public Map<String, Object> gitPullRequestStatus(
            @PathVariable String appKey,
            @PathVariable int number,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) String env,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return pullRequests.get(read(user, tenant, groups),
                workspaceKey, appKey, env, number);
    }

    // --- multi-env registry + promotion (design §5.4) ---

    @GetMapping("/apps/{appKey}/environments")
    public List<Map<String, Object>> environments(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return environments.list(read(user, tenant, groups),
                workspaceKey, appKey);
    }

    @PutMapping("/apps/{appKey}/environments/{envKey}")
    public Map<String, Object> environmentSave(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return environments.save(write(user, tenant, groups),
                workspaceKey, appKey, envKey, body);
    }

    @DeleteMapping("/apps/{appKey}/environments/{envKey}")
    public Map<String, Object> environmentDelete(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return environments.delete(write(user, tenant, groups),
                workspaceKey, appKey, envKey);
    }

    @PostMapping("/apps/{appKey}/environments/{envKey}/promote")
    public Map<String, Object> environmentPromote(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return environments.promote(write(user, tenant, groups),
                workspaceKey, appKey, envKey, body);
    }

    @GetMapping("/apps/{appKey}/environments/{envKey}/promotions")
    public List<Map<String, Object>> environmentPromotions(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return environments.promotions(
                read(user, tenant, groups), workspaceKey, appKey,
                envKey);
    }

    // --- cross-instance promotion, direct channel (lát D) ---

    @PostMapping("/apps/{appKey}/environments/{envKey}"
            + "/promote-direct")
    public Map<String, Object> environmentPromoteDirect(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return promotionSender.promoteDirect(
                write(user, tenant, groups), workspaceKey, appKey,
                envKey, body);
    }

    /**
     * Machine endpoint for packages from another instance: no
     * user identity; authentication is the environment's
     * inbound secret (Bearer + HMAC, five-minute window) and
     * fails closed with one generic 401. Listed in
     * spike.identity.oidc.public-paths for that reason.
     */
    @PostMapping("/inbound/promotions")
    public ResponseEntity<Map<String, Object>> inboundPromotion(
            @RequestHeader(value = "Authorization",
                    required = false) String authorization,
            @RequestHeader(value = "X-Promotion-Timestamp",
                    required = false) String timestamp,
            @RequestHeader(value = "X-Promotion-Signature",
                    required = false) String signature,
            @RequestHeader(value = "Idempotency-Key",
                    required = false) String idempotencyKey,
            @RequestBody(required = false) String rawBody) {
        var result = promotionInbound.receive(authorization,
                timestamp, signature, idempotencyKey, rawBody);
        return ResponseEntity.status(result.httpStatus())
                .body(result.view());
    }

    @GetMapping("/apps/{appKey}/environments/{envKey}/inbound")
    public List<Map<String, Object>> environmentInbound(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return promotionInbound.list(
                read(user, tenant, groups), workspaceKey, appKey,
                envKey);
    }

    @PostMapping("/apps/{appKey}/environments/{envKey}"
            + "/inbound/{id}/approve")
    public Map<String, Object> environmentInboundApprove(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @PathVariable Long id,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return promotionInbound.approve(
                write(user, tenant, groups), workspaceKey, appKey,
                envKey, id, body);
    }

    @PostMapping("/apps/{appKey}/environments/{envKey}"
            + "/inbound/{id}/reject")
    public Map<String, Object> environmentInboundReject(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @PathVariable Long id,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return promotionInbound.reject(
                write(user, tenant, groups), workspaceKey, appKey,
                envKey, id, body);
    }

    @PostMapping("/apps/{appKey}/environments/{envKey}"
            + "/inbound/{id}/rollback")
    public Map<String, Object> environmentInboundRollback(
            @PathVariable String appKey,
            @PathVariable String envKey,
            @PathVariable Long id,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return promotionInbound.rollback(
                write(user, tenant, groups), workspaceKey, appKey,
                envKey, id, body);
    }

    // --- custom roles ---

    @GetMapping("/apps/{appKey}/roles")
    public Map<String, Object> roles(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.listRoles(read(user, tenant, groups),
                workspaceKey, appKey);
    }

    @PostMapping("/apps/{appKey}/roles")
    public Map<String, Object> saveRole(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return governance.saveRole(write(user, tenant, groups),
                workspaceKey, appKey, body);
    }

    @PostMapping("/apps/{appKey}/roles/assignments")
    public Map<String, Object> assign(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        return governance.assignRole(write(user, tenant, groups),
                workspaceKey, appKey, body);
    }

    @DeleteMapping("/apps/{appKey}/roles/{roleKey}")
    public Map<String, Object> deleteRole(
            @PathVariable String appKey, @PathVariable String roleKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return governance.deleteRole(write(user, tenant, groups),
                workspaceKey, appKey, roleKey);
    }

    private EngineAccess.Identity read(String user,
                                                String tenant,
                                                String groups) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return identity;
    }

    private EngineAccess.Identity write(String user,
                                                 String tenant,
                                                 String groups) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return identity;
    }
}
