package com.example.spike.workspaceapp.api;

import java.util.Map;

import com.example.spike.workspaceapp.application.WorkspaceAppConfigService;
import com.example.spike.workspaceapp.application.WorkspaceAppRuntimeService;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Workspace App API.
 *
 * <p>Design config: {@code GET/PUT /api/design/apps/{appKey}/workspace-app}
 * (read/write permission like the rest of Design). Work runtime:
 * {@code GET /api/workspace-apps} (visible apps/pages + favorites +
 * homepage), {@code GET /api/workspace-apps/{appUrl}/pages/{pageUrl}}
 * (latest deployed page definition), favorite toggle and homepage
 * set/clear. Runtime visibility is governed by the Workspace App access
 * lists, not by Design permissions; identity headers stand in for
 * OIDC as elsewhere.
 */
@RestController
public class WorkspaceAppController {

    private final WorkspaceAppConfigService configService;
    private final WorkspaceAppRuntimeService runtimeService;
    private final ModelingAccessControl accessControl;

    public WorkspaceAppController(WorkspaceAppConfigService configService,
                             WorkspaceAppRuntimeService runtimeService,
                             ModelingAccessControl accessControl) {
        this.configService = configService;
        this.runtimeService = runtimeService;
        this.accessControl = accessControl;
    }

    // --- Design config ---

    @GetMapping(ApiPaths.CONFIG)
    public Map<String, Object> getConfig(
            @PathVariable String appKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return configService.getConfig(read(user, tenant, groups).effectiveTenant(), appKey);
    }

    @PutMapping(ApiPaths.CONFIG)
    public Map<String, Object> saveConfig(
            @PathVariable String appKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        return configService.saveConfig(write(user, tenant, groups).effectiveTenant(),
                appKey, body);
    }

    // --- Work runtime ---

    @GetMapping(ApiPaths.RUNTIME_BASE)
    public Map<String, Object> listWorkspaceApps(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        return runtimeService.listForUser(identity.effectiveTenant(),
                identity.effectiveUser(), identity.groups());
    }

    @GetMapping(ApiPaths.RUNTIME_BASE + ApiPaths.RUNTIME_PAGE)
    public Map<String, Object> resolvePage(
            @PathVariable String appUrl,
            @PathVariable String pageUrl,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        return runtimeService.resolvePage(identity.effectiveTenant(),
                identity.effectiveUser(), identity.groups(), appUrl, pageUrl);
    }

    @PostMapping(ApiPaths.RUNTIME_BASE + ApiPaths.RUNTIME_FAVORITE)
    public Map<String, Object> setFavorite(
            @PathVariable String appUrl,
            @PathVariable String pageUrl,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        Boolean favorite = body != null && body.hasNonNull(WorkspaceAppFields.FAVORITE)
                ? body.get(WorkspaceAppFields.FAVORITE).asBoolean() : null;
        return runtimeService.setFavorite(identity.effectiveTenant(),
                identity.effectiveUser(), identity.groups(), appUrl, pageUrl, favorite);
    }

    @PutMapping(ApiPaths.RUNTIME_BASE + ApiPaths.RUNTIME_HOMEPAGE)
    public Map<String, Object> setHomepage(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        String appUrl = body == null ? null
                : body.path(WorkspaceAppFields.APP_URL).asText(null);
        String pageUrl = body == null ? null
                : body.path(WorkspaceAppFields.PAGE_URL).asText(null);
        return runtimeService.setHomepage(identity.effectiveTenant(),
                identity.effectiveUser(), identity.groups(), appUrl, pageUrl);
    }

    @DeleteMapping(ApiPaths.RUNTIME_BASE + ApiPaths.RUNTIME_HOMEPAGE)
    public Map<String, Object> clearHomepage(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        return runtimeService.clearHomepage(identity.effectiveTenant(),
                identity.effectiveUser());
    }

    private ModelingAccessControl.Identity read(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return identity;
    }

    private ModelingAccessControl.Identity write(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return identity;
    }
}
