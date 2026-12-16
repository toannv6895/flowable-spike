package com.example.spike.design.api;

import java.util.List;
import java.util.Map;

import com.example.spike.design.application.DesignRegistryService;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Design shell registry API: workspaces, apps and models (list/create/get).
 * POST with an existing key creates a new version. Identity headers stand
 * in for OIDC; everything is scoped to the caller's tenant and other
 * tenants see empty lists / 404. Existing module APIs are untouched.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DesignController {

    private final DesignRegistryService registry;

    public DesignController(DesignRegistryService registry) {
        this.registry = registry;
    }

    @GetMapping(ApiPaths.WORKSPACES)
    public List<Map<String, Object>> listWorkspaces(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return registry.listWorkspaces(tenant);
    }

    @PostMapping(ApiPaths.WORKSPACES)
    public Map<String, Object> saveWorkspace(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestBody(required = false) JsonNode body) {
        return registry.saveWorkspace(tenant, body);
    }

    @GetMapping(ApiPaths.WORKSPACE)
    public Map<String, Object> getWorkspace(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return registry.getWorkspace(tenant, key);
    }

    @GetMapping(ApiPaths.APPS)
    public List<Map<String, Object>> listApps(
            @RequestParam(required = false) String workspaceKey,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return registry.listApps(tenant, workspaceKey);
    }

    @PostMapping(ApiPaths.APPS)
    public Map<String, Object> saveApp(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestBody(required = false) JsonNode body) {
        return registry.saveApp(tenant, body);
    }

    @GetMapping(ApiPaths.APP)
    public Map<String, Object> getApp(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return registry.getApp(tenant, key);
    }

    @GetMapping(ApiPaths.MODELS)
    public List<Map<String, Object>> listModels(
            @RequestParam(required = false) String workspaceKey,
            @RequestParam(required = false) String appKey,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String q,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return registry.listModels(tenant, workspaceKey, appKey, type, q);
    }

    @PostMapping(ApiPaths.MODELS)
    public Map<String, Object> saveModel(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestBody(required = false) JsonNode body) {
        return registry.saveModel(tenant, body);
    }

    @GetMapping(ApiPaths.MODEL)
    public Map<String, Object> getModel(
            @PathVariable String key,
            @RequestParam(required = false) String type,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return registry.getModel(tenant, key, type);
    }
}
