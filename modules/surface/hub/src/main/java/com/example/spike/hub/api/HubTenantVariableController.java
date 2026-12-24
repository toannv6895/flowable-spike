package com.example.spike.hub.api;

import java.util.Map;

import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.application.HubTenantVariableService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hub Tenant Variables [docs]. Read gate
 * {@code hub:tenant-variable:read} (reader included), write gate
 * {@code hub:tenant-variable:write} (operator/custom write only,
 * reader never writes). Sensitive values are write-only.
 */
@RestController
public class HubTenantVariableController {

    private final HubAccessControl access;
    private final HubTenantVariableService variables;

    public HubTenantVariableController(
            HubAccessControl access,
            HubTenantVariableService variables) {
        this.access = access;
        this.variables = variables;
    }

    @GetMapping(ApiPaths.TENANT_VARIABLES)
    public Map<String, Object> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_TENANT_VARIABLE_READ);
        return variables.list(identity, q, page, perPage);
    }

    @GetMapping(ApiPaths.TENANT_VARIABLE)
    public Map<String, Object> get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_TENANT_VARIABLE_READ);
        return variables.get(identity, key);
    }

    @PutMapping(ApiPaths.TENANT_VARIABLE)
    public Map<String, Object> put(
            @PathVariable String key,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_TENANT_VARIABLE_WRITE);
        Object sensitive = body == null ? null : body.get("sensitive");
        return variables.put(identity, key,
                body == null ? null : body.get("value"),
                sensitive instanceof Boolean b ? b : null);
    }

    @DeleteMapping(ApiPaths.TENANT_VARIABLE)
    public Map<String, Object> delete(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_TENANT_VARIABLE_WRITE);
        return variables.delete(identity, key);
    }
}
