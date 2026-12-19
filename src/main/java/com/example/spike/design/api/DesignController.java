package com.example.spike.design.api;

import java.util.List;
import java.util.Map;

import com.example.spike.design.application.AppPackageService;
import com.example.spike.design.application.DesignRegistryService;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.design.application.SequenceService;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Design shell registry API: workspaces, apps and models (list/create/get),
 * app package deploy/status/versions/rollback, the security-policy
 * registry, and the sequence registry (CRUD + runtime next-value). POST with an existing key creates a new version. Identity
 * headers stand in for OIDC; reads require access-design or
 * access-modeling, writes/deploys access-modeling-write (admin passes
 * both; no X-Groups is the dev/system caller — see
 * ModelingAccessControl). Everything is scoped to the caller's tenant
 * and other tenants see empty lists / 404.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DesignController {

    private final DesignRegistryService registry;
    private final AppPackageService packages;
    private final SecurityPolicyService securityPolicies;
    private final SequenceService sequences;
    private final ModelingAccessControl accessControl;
    private com.example.spike.identity.access.StepUpGuard stepUp;
    private com.example.spike.governance.application.GovernanceService governance;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setGovernance(
            com.example.spike.governance.application.GovernanceService governance) {
        this.governance = governance;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStepUp(com.example.spike.identity.access.StepUpGuard stepUp) {
        this.stepUp = stepUp;
    }

    public DesignController(DesignRegistryService registry,
                            AppPackageService packages,
                            SecurityPolicyService securityPolicies,
                            SequenceService sequences,
                            ModelingAccessControl accessControl) {
        this.registry = registry;
        this.packages = packages;
        this.securityPolicies = securityPolicies;
        this.sequences = sequences;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.WORKSPACES)
    public List<Map<String, Object>> listWorkspaces(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return registry.listWorkspaces(read(user, tenant, groups).effectiveTenant());
    }

    @PostMapping(ApiPaths.WORKSPACES)
    public Map<String, Object> saveWorkspace(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        return registry.saveWorkspace(write(user, tenant, groups).effectiveTenant(), body);
    }

    @GetMapping(ApiPaths.WORKSPACE)
    public Map<String, Object> getWorkspace(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return registry.getWorkspace(read(user, tenant, groups).effectiveTenant(), key);
    }

    @GetMapping(ApiPaths.APPS)
    public List<Map<String, Object>> listApps(
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return registry.listApps(read(user, tenant, groups).effectiveTenant(), workspaceKey);
    }

    @PostMapping(ApiPaths.APPS)
    public Map<String, Object> saveApp(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        return registry.saveApp(write(user, tenant, groups).effectiveTenant(), body);
    }

    @GetMapping(ApiPaths.APP)
    public Map<String, Object> getApp(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return registry.getApp(read(user, tenant, groups).effectiveTenant(), key);
    }

    @GetMapping(ApiPaths.MODELS)
    public List<Map<String, Object>> listModels(
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) String appKey,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String q,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = read(user, tenant, groups);
        if (governance != null && appKey != null && !appKey.isBlank()) {
            try {
                governance.requireAppPermission(identity, workspaceKey,
                        appKey,
                        com.example.spike.governance.domain
                                .GovernanceConstants.VIEW);
            } catch (com.example.spike.design.domain.DesignException e) {
                // Unknown app in this tenant: list stays empty (tenant
                // isolation), only a real app enforces view permission.
                if (e.getStatus() != 404) {
                    throw e;
                }
            }
        }
        return registry.listModels(identity.effectiveTenant(),
                workspaceKey, appKey, type, q);
    }

    @PostMapping(ApiPaths.MODELS)
    public Map<String, Object> saveModel(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = write(user, tenant, groups);
        if (governance != null && body != null
                && body.hasNonNull("appKey")) {
            governance.requireAppPermission(identity,
                    text(body, "workspaceKey"), text(body, "appKey"),
                    com.example.spike.governance.domain
                            .GovernanceConstants.EDIT);
        }
        return registry.saveModel(identity.effectiveTenant(), body,
                identity.effectiveUser());
    }

    @GetMapping(ApiPaths.MODEL)
    public Map<String, Object> getModel(
            @PathVariable String key,
            @RequestParam(required = false) String type,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return registry.getModel(read(user, tenant, groups).effectiveTenant(), key, type);
    }

    @PostMapping(ApiPaths.MODEL_STAR)
    public Map<String, Object> starModel(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = write(user, tenant, groups);
        return registry.setStarred(identity.effectiveTenant(),
                text(body, "type"), key,
                body != null && body.path("starred").asBoolean(false));
    }

    @PostMapping(ApiPaths.MODEL_LOCK)
    public Map<String, Object> lockModel(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = write(user, tenant, groups);
        return registry.setLocked(identity.effectiveTenant(),
                text(body, "type"), key, identity.effectiveUser(),
                identity.isAdmin() || identity.isDevMode(),
                body != null && body.path("locked").asBoolean(false));
    }

    // --- app package ---

    /** Packages and deploys every model of the app as one package version. */
    @PostMapping(ApiPaths.APP_PACKAGE_DEPLOY)
    public Map<String, Object> deployPackage(
            @PathVariable String appKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body,
            jakarta.servlet.http.HttpServletRequest request) {
        ModelingAccessControl.Identity identity = write(user, tenant, groups);
        if (stepUp != null) {
            stepUp.require(identity.effectiveTenant(), "deploy", request);
        }
        if (governance != null) {
            governance.requireAppPermission(identity,
                    text(body, "workspaceKey"), appKey,
                    com.example.spike.governance.domain
                            .GovernanceConstants.DEPLOY);
            if (governance.approvalRequired(identity.effectiveTenant(),
                    text(body, "workspaceKey"), appKey)) {
                throw new com.example.spike.design.domain.DesignException(
                        com.example.spike.governance.domain
                                .GovernanceConstants.ERR_APPROVAL_REQUIRED,
                        409, "Deployment approval is required for app '"
                        + appKey + "'; submit an approval request and "
                        + "deploy runs after another user approves");
            }
        }
        return packages.deploy(identity.effectiveTenant(), appKey,
                text(body, "workspaceKey"), identity.effectiveUser());
    }

    /** Latest deployed package status/manifest for the app. */
    @GetMapping(ApiPaths.APP_PACKAGE_STATUS)
    public Map<String, Object> packageStatus(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return packages.status(read(user, tenant, groups).effectiveTenant(),
                appKey, workspaceKey);
    }

    /** All package versions of the app, newest first. */
    @GetMapping(ApiPaths.APP_PACKAGE_VERSIONS)
    public List<Map<String, Object>> packageVersions(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return packages.versions(read(user, tenant, groups).effectiveTenant(),
                appKey, workspaceKey);
    }

    /** Rolls back to the previous (or given) package version's snapshots. */
    @PostMapping(ApiPaths.APP_PACKAGE_ROLLBACK)
    public Map<String, Object> rollbackPackage(
            @PathVariable String appKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        ModelingAccessControl.Identity identity = write(user, tenant, groups);
        Integer targetVersion = body != null && body.hasNonNull("version")
                ? body.get("version").asInt() : null;
        return packages.rollback(identity.effectiveTenant(), appKey,
                text(body, "workspaceKey"), targetVersion,
                identity.effectiveUser());
    }

    // --- security policies ---

    @GetMapping(ApiPaths.SECURITY_POLICIES)
    public List<SecurityPolicyService.Policy> listSecurityPolicies(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return securityPolicies.list(read(user, tenant, groups).effectiveTenant());
    }

    @PostMapping(ApiPaths.SECURITY_POLICIES)
    public SecurityPolicyService.Policy saveSecurityPolicy(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = write(user, tenant, groups);
        return securityPolicies.save(identity.effectiveTenant(), body,
                identity.effectiveUser());
    }

    @GetMapping(ApiPaths.SECURITY_POLICY)
    public SecurityPolicyService.Policy getSecurityPolicy(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return securityPolicies.getRequired(
                read(user, tenant, groups).effectiveTenant(), key);
    }

    /**
     * ABAC decision preview: {policyKey, action, resource:{owner,
     * assignee, candidateUsers, candidateGroups, participants, watchers,
     * initiator, variables, parent:{...}}} -> {allowed, policyKey,
     * action, reason}. With {permission:"task.document.create"} the
     * fine matrix permission is evaluated instead of the coarse
     * action. Audited like a real decision.
     */
    @PostMapping(ApiPaths.SECURITY_POLICY_EVALUATE)
    public com.example.spike.security.abac.AbacModels.Decision evaluateSecurityPolicy(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = read(user, tenant, groups);
        String policyKey = body != null && body.hasNonNull("policyKey")
                ? body.get("policyKey").asText() : null;
        String action = body != null && body.hasNonNull("action")
                ? body.get("action").asText() : "view";
        JsonNode resourceNode = body == null ? null : body.get("resource");
        var resource = resourceNode == null || !resourceNode.isObject()
                ? com.example.spike.security.abac.AbacModels.ResourceContext
                        .empty("preview", null)
                : new tools.jackson.databind.ObjectMapper()
                        .treeToValue(resourceNode,
                                com.example.spike.security.abac.AbacModels
                                        .ResourceContext.class);
        String permission = body != null && body.hasNonNull("permission")
                ? body.get("permission").asText() : null;
        if (permission != null && !permission.isBlank()) {
            return securityPolicies.evaluatePermission(
                    identity.effectiveTenant(), identity.userId(),
                    identity.groups(), policyKey, permission.trim(),
                    resource, true);
        }
        return securityPolicies.evaluate(identity.effectiveTenant(),
                identity.userId(), identity.groups(), policyKey,
                action, resource, true);
    }

    // --- sequences ---

    @GetMapping(ApiPaths.SEQUENCES)
    public List<SequenceService.Sequence> listSequences(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return sequences.list(read(user, tenant, groups).effectiveTenant());
    }

    @PostMapping(ApiPaths.SEQUENCES)
    public SequenceService.Sequence createSequence(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        return sequences.create(write(user, tenant, groups).effectiveTenant(), body);
    }

    @GetMapping(ApiPaths.SEQUENCE)
    public SequenceService.Sequence getSequence(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return sequences.getRequired(read(user, tenant, groups).effectiveTenant(), key);
    }

    @PutMapping(ApiPaths.SEQUENCE)
    public SequenceService.Sequence updateSequence(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        return sequences.update(write(user, tenant, groups).effectiveTenant(), key, body);
    }

    @DeleteMapping(ApiPaths.SEQUENCE)
    public Map<String, Object> deleteSequence(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return sequences.delete(write(user, tenant, groups).effectiveTenant(), key);
    }

    /**
     * Runtime allocation: next value(s) for tenant + key, concurrency
     * safe. Read gate (not write) so runtime callers can allocate
     * without design-write permission; body {count?} reserves a batch.
     */
    @PostMapping(ApiPaths.SEQUENCE_NEXT)
    public SequenceService.Allocation nextSequenceValue(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        String effectiveTenant = read(user, tenant, groups).effectiveTenant();
        int count = body != null && body.hasNonNull("count")
                ? body.get("count").asInt(1) : 1;
        return count == 1
                ? sequences.next(effectiveTenant, key)
                : sequences.nextBatch(effectiveTenant, key, count);
    }

    private ModelingAccessControl.Identity read(String user, String tenant,
                                                String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return identity;
    }

    private ModelingAccessControl.Identity write(String user, String tenant,
                                                 String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return identity;
    }

    private String text(JsonNode body, String field) {
        if (body == null || !body.hasNonNull(field)
                || !body.get(field).isString()) {
            return null;
        }
        String value = body.get(field).asText().trim();
        return value.isEmpty() ? null : value;
    }
}
