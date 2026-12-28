package com.example.spike.design.api;

import java.util.List;
import java.util.Map;

import com.example.spike.design.application.AppPackageService;
import com.example.spike.design.application.DesignRegistryService;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.design.application.SequenceService;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.kernel.http.ApiHeaders;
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
 * EngineAccess). Everything is scoped to the caller's tenant
 * and other tenants see empty lists / 404.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DesignController {

    private final DesignRegistryService registry;
    private final AppPackageService packages;
    private final SecurityPolicyService securityPolicies;
    private final SequenceService sequences;
    private final EngineAccess accessControl;
    private com.example.spike.identity.api.StepUpGuard stepUp;
    private com.example.spike.design.api.AppPermissionPort governance;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setGovernance(
            com.example.spike.design.api.AppPermissionPort governance) {
        this.governance = governance;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStepUp(com.example.spike.identity.api.StepUpGuard stepUp) {
        this.stepUp = stepUp;
    }

    public DesignController(DesignRegistryService registry,
                            AppPackageService packages,
                            SecurityPolicyService securityPolicies,
                            SequenceService sequences,
                            EngineAccess accessControl) {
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
        var identity = read(user, tenant, groups);
        List<Map<String, Object>> result = registry.listApps(
                identity.effectiveTenant(), workspaceKey);
        if (governance != null) {
            // Restricted apps do not leak through the app list either
            // (fail-closed on every verb, adv-2 class).
            result.removeIf(app -> !canViewApp(identity,
                    String.valueOf(app.get("workspaceKey")),
                    String.valueOf(app.get("key"))));
        }
        return result;
    }

    @PostMapping(ApiPaths.APPS)
    public Map<String, Object> saveApp(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = write(user, tenant, groups);
        if (governance != null && text(body, "key") != null) {
            // Renaming/moving an existing restricted app needs edit on
            // that app; creating a brand-new app stays a write-group act.
            try {
                Map<String, Object> existing = registry.getApp(
                        identity.effectiveTenant(), text(body, "key"));
                governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        String.valueOf(existing.get("workspaceKey")),
                        text(body, "key"),
                        com.example.spike.design.api.AppPermissionPort.EDIT);
            } catch (com.example.spike.design.api.DesignException e) {
                if (e.getStatus() != 404) {
                    throw e;
                }
            }
        }
        Map<String, Object> saved = registry.saveApp(
                identity.effectiveTenant(), body);
        if (governance != null) {
            // Explicit owner bootstrap (2026-12-23): a brand-new
            // app's creator becomes owner-admin; an existing app
            // (caller already passed EDIT above) is a no-op when it
            // already has assignments. Workspace comes from the
            // saved app, never from the request body.
            governance.bootstrapOwner(identity.effectiveTenant(),
                    identity.userId(), identity.groups(),
                    String.valueOf(saved.get("workspaceKey")),
                    String.valueOf(saved.get("key")), "app-create");
        }
        return saved;
    }

    @GetMapping(ApiPaths.APP)
    public Map<String, Object> getApp(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = read(user, tenant, groups);
        Map<String, Object> app = registry.getApp(
                identity.effectiveTenant(), key);
        if (governance != null) {
            governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                    String.valueOf(app.get("workspaceKey")), key,
                    com.example.spike.design.api.AppPermissionPort.VIEW);
        }
        return app;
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
                governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(), workspaceKey,
                        appKey,
                        com.example.spike.design.api.AppPermissionPort.VIEW);
            } catch (com.example.spike.design.api.DesignException e) {
                // Unknown app in this tenant: list stays empty (tenant
                // isolation), only a real app enforces view permission.
                if (e.getStatus() != 404) {
                    throw e;
                }
            }
        }
        List<Map<String, Object>> result = registry.listModels(
                identity.effectiveTenant(), workspaceKey, appKey, type, q);
        if (governance != null && (appKey == null || appKey.isBlank())) {
            // Fail-closed on every verb: a restricted app's models do
            // not leak through the unscoped list either.
            result.removeIf(model -> !canViewApp(identity,
                    String.valueOf(model.get("workspaceKey")),
                    String.valueOf(model.get("appKey"))));
        }
        return result;
    }

    @PostMapping(ApiPaths.MODELS)
    public Map<String, Object> saveModel(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = write(user, tenant, groups);
        if (governance != null) {
            // Effective app, defaults included: omitting appKey must not
            // bypass the edit gate for the default app.
            String appKey = text(body, "appKey");
            governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                    text(body, "workspaceKey"),
                    appKey == null
                            ? com.example.spike.design.domain.DesignDefaults
                                    .SEED_APP_KEY : appKey,
                    com.example.spike.design.api.AppPermissionPort.EDIT);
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
        var identity = read(user, tenant, groups);
        Map<String, Object> model = registry.getModel(
                identity.effectiveTenant(), key, type);
        requireModelPermission(identity, model,
                com.example.spike.design.api.AppPermissionPort.VIEW);
        return model;
    }

    @PostMapping(ApiPaths.MODEL_STAR)
    public Map<String, Object> starModel(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = write(user, tenant, groups);
        Map<String, Object> model = registry.getModel(
                identity.effectiveTenant(), key, text(body, "type"));
        requireModelPermission(identity, model,
                com.example.spike.design.api.AppPermissionPort.EDIT);
        return registry.setStarred(identity.effectiveTenant(),
                String.valueOf(model.get("type")), key,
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
        Map<String, Object> model = registry.getModel(
                identity.effectiveTenant(), key, text(body, "type"));
        requireModelPermission(identity, model,
                com.example.spike.design.api.AppPermissionPort.EDIT);
        return registry.setLocked(identity.effectiveTenant(),
                String.valueOf(model.get("type")), key,
                identity.effectiveUser(),
                identity.isAdmin(),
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
        EngineAccess.Identity identity;
        try {
            identity = write(user, tenant, groups);
            if (stepUp != null) {
                stepUp.require(identity.effectiveTenant(), "deploy",
                        request);
            }
            if (governance != null) {
                governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        text(body, "workspaceKey"), appKey,
                        com.example.spike.design.api.AppPermissionPort.DEPLOY);
                if (governance.approvalRequired(
                        identity.effectiveTenant(),
                        text(body, "workspaceKey"), appKey)) {
                    throw new com.example.spike.design.api.DesignException(
                            com.example.spike.design.api.AppPermissionPort.ERR_APPROVAL_REQUIRED,
                            409, "Deployment approval is required for "
                            + "app '" + appKey + "'; submit an approval "
                            + "request and deploy runs after another "
                            + "user approves");
                }
            }
        } catch (RuntimeException gate) {
            // R3: controller-gate rejection audits FAILURE once here;
            // service rejections audit in AppPackageService instead.
            auditGateRejection(user, tenant, appKey, "DEPLOY", gate);
            throw gate;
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
        var identity = read(user, tenant, groups);
        requirePackagePermission(identity, workspaceKey, appKey,
                com.example.spike.design.api.AppPermissionPort.VIEW);
        return packages.status(identity.effectiveTenant(),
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
        var identity = read(user, tenant, groups);
        requirePackagePermission(identity, workspaceKey, appKey,
                com.example.spike.design.api.AppPermissionPort.VIEW);
        return packages.versions(identity.effectiveTenant(),
                appKey, workspaceKey);
    }

    /** Rolls back to the previous (or given) package version's snapshots. */
    @PostMapping(ApiPaths.APP_PACKAGE_ROLLBACK)
    public Map<String, Object> rollbackPackage(
            @PathVariable String appKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body,
            jakarta.servlet.http.HttpServletRequest request) {
        EngineAccess.Identity identity;
        try {
            identity = write(user, tenant, groups);
            requirePackagePermission(identity, text(body, "workspaceKey"),
                    appKey, com.example.spike.design.api.AppPermissionPort.DEPLOY);
            // STEPUP R1: rollback deploys an old snapshot, the same
            // consequence class as deploy, so it carries the same
            // MFA gate (action rollback, aliased from deploy for
            // policies configured before the action existed).
            // Inside this try so a rejection audits FAILURE exactly
            // once via auditGateRejection, like deploy (R3).
            if (stepUp != null) {
                stepUp.require(identity.effectiveTenant(), "rollback",
                        request);
            }
        } catch (RuntimeException gate) {
            auditGateRejection(user, tenant, appKey, "ROLLBACK", gate);
            throw gate;
        }
        Integer targetVersion = body != null && body.hasNonNull("version")
                ? body.get("version").asInt() : null;
        return packages.rollback(identity.effectiveTenant(), appKey,
                text(body, "workspaceKey"), targetVersion,
                identity.effectiveUser());
    }

    /**
     * Exports the app package as a zip archive (DES-04): current
     * models, or one DEPLOYED package version with ?version=N.
     */
    @GetMapping(ApiPaths.APP_PACKAGE_EXPORT)
    public org.springframework.http.ResponseEntity<byte[]> exportPackage(
            @PathVariable String appKey,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) Integer version,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        EngineAccess.Identity identity;
        try {
            identity = read(user, tenant, groups);
            requirePackagePermission(identity, workspaceKey, appKey,
                    com.example.spike.design.api.AppPermissionPort.VIEW);
        } catch (RuntimeException gate) {
            auditGateRejection(user, tenant, appKey, "EXPORT", gate);
            throw gate;
        }
        var exported = packages.exportArchive(identity.effectiveTenant(),
                appKey, workspaceKey, version, identity.effectiveUser());
        return org.springframework.http.ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType
                        .parseMediaType("application/zip"))
                .header(org.springframework.http.HttpHeaders
                                .CONTENT_DISPOSITION,
                        "attachment; filename=\""
                                + exported.fileName() + "\"")
                .body(exported.content());
    }

    /**
     * Imports an app-package zip archive (DES-04) into the caller's
     * tenant, creating workspace/app/models as needed and deploying
     * the definitions as a new package version. Overwriting an
     * existing app needs overwrite=true; importing over an existing
     * app also needs edit+deploy permission on it and passes the
     * same approval/step-up gates as deploy.
     */
    @PostMapping(ApiPaths.APP_PACKAGE_IMPORT)
    public Map<String, Object> importPackage(
            @RequestParam("file") org.springframework.web.multipart
                    .MultipartFile file,
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false, defaultValue = "false")
                    boolean overwrite,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            jakarta.servlet.http.HttpServletRequest request)
            throws java.io.IOException {
        var identity = write(user, tenant, groups);
        if (stepUp != null) {
            stepUp.require(identity.effectiveTenant(), "deploy", request);
        }
        byte[] zipBytes = file.getBytes();
        Map<String, Object> imported = packages.importArchive(
                identity.effectiveTenant(),
                zipBytes, workspaceKey, overwrite,
                identity.effectiveUser(), target -> {
                    if (governance != null && target.appExists()) {
                        governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                                target.workspaceKey(), target.appKey(),
                                com.example.spike.design.api.AppPermissionPort.EDIT);
                        governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                                target.workspaceKey(), target.appKey(),
                                com.example.spike.design.api.AppPermissionPort.DEPLOY);
                        if (governance.approvalRequired(
                                identity.effectiveTenant(),
                                target.workspaceKey(), target.appKey())) {
                            throw new com.example.spike.design.api.DesignException(
                                    com.example.spike.design.api.AppPermissionPort.ERR_APPROVAL_REQUIRED,
                                    409, "Deployment approval is "
                                    + "required for app '"
                                    + target.appKey()
                                    + "'; import deploys definitions, "
                                    + "so it waits for approval like "
                                    + "deploy");
                        }
                    }
                });
        if (governance != null) {
            // Explicit owner bootstrap: importing a brand-new app
            // makes the importer owner-admin; overwriting an
            // existing app (EDIT+DEPLOY+approval gate above) is a
            // no-op when assignments already exist.
            governance.bootstrapOwner(identity.effectiveTenant(),
                    identity.userId(), identity.groups(),
                    String.valueOf(imported.get("workspaceKey")),
                    String.valueOf(imported.get("appKey")),
                    "app-import");
        }
        return imported;
    }

    /**
     * Undeploys the app package (EVT-05): removes the Workspace App
     * mounting and stores an UNDEPLOYED package version. Idempotent.
     */
    @PostMapping(ApiPaths.APP_PACKAGE_UNDEPLOY)
    public Map<String, Object> undeployPackage(
            @PathVariable String appKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body,
            jakarta.servlet.http.HttpServletRequest request) {
        EngineAccess.Identity identity;
        try {
            identity = write(user, tenant, groups);
            requirePackagePermission(identity, text(body, "workspaceKey"),
                    appKey, com.example.spike.design.api.AppPermissionPort.DEPLOY);
            if (stepUp != null) {
                stepUp.require(identity.effectiveTenant(), "deploy",
                        request);
            }
        } catch (RuntimeException gate) {
            auditGateRejection(user, tenant, appKey, "UNDEPLOY", gate);
            throw gate;
        }
        return packages.undeploy(identity.effectiveTenant(), appKey,
                text(body, "workspaceKey"), identity.effectiveUser());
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
    public com.example.spike.security.api.AbacModels.Decision evaluateSecurityPolicy(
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
                ? com.example.spike.security.api.AbacModels.ResourceContext
                        .empty("preview", null)
                : new tools.jackson.databind.ObjectMapper()
                        .treeToValue(resourceNode,
                                com.example.spike.security.api.AbacModels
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
        String scope = body != null && body.hasNonNull("scope")
                ? body.get("scope").asText() : null;
        return count == 1
                ? sequences.next(effectiveTenant, key, scope)
                : sequences.nextBatch(effectiveTenant, key, count,
                        scope);
    }

    private void requireModelPermission(
            EngineAccess.Identity identity,
            Map<String, Object> model, String permission) {
        if (governance == null) {
            return;
        }
        governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                String.valueOf(model.get("workspaceKey")),
                String.valueOf(model.get("appKey")), permission);
    }

    /** R3: one FAILURE audit for a deploy/rollback gate rejection. */
    private void auditGateRejection(String user, String tenant,
            String appKey, String action, RuntimeException gate) {
        try {
            var identity = accessControl.identity(user, tenant, null);
            packages.auditRejectedAttempt(identity.effectiveTenant(),
                    appKey, action, identity.effectiveUser(),
                    gate.getMessage());
        } catch (RuntimeException auditFailure) {
            gate.addSuppressed(auditFailure);
        }
    }

    private void requirePackagePermission(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String permission) {
        if (governance == null) {
            return;
        }
        try {
            governance.requireAppPermission(identity.effectiveTenant(),
                        identity.userId(), identity.groups(), workspaceKey,
                    appKey, permission);
        } catch (com.example.spike.design.api.DesignException e) {
            // Unknown app keeps its 404 from the package service.
            if (e.getStatus() != 404) {
                throw e;
            }
        }
    }

    private boolean canViewApp(EngineAccess.Identity identity,
                               String workspaceKey, String appKey) {
        try {
            // List filtering is not a denied access: probe without
            // writing a DENY audit row per hidden app. Unknown app
            // keeps the historical 404 -> visible semantics.
            return governance.hasAppPermission(
                    identity.effectiveTenant(), identity.userId(),
                    identity.groups(), workspaceKey, appKey,
                    com.example.spike.design.api.AppPermissionPort.VIEW);
        } catch (com.example.spike.design.api.DesignException e) {
            return e.getStatus() == 404;
        }
    }

    private EngineAccess.Identity read(String user, String tenant,
                                                String groups) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return identity;
    }

    private EngineAccess.Identity write(String user, String tenant,
                                                 String groups) {
        EngineAccess.Identity identity =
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
