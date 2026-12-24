package com.example.spike.hub.api;

import java.util.Map;

import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.application.HubOpsService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Incidents / Batches / System Info / global search [docs areas].
 * Each area has its own read permission; search requires any Hub
 * access and then filters sections by permission.
 */
@RestController
public class HubOpsController {

    private final HubAccessControl access;
    private final HubOpsService ops;

    public HubOpsController(HubAccessControl access,
                            HubOpsService ops) {
        this.access = access;
        this.ops = ops;
    }

    @GetMapping(ApiPaths.INCIDENTS)
    public Map<String, Object> incidents(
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
                HubAccessControl.PERM_INCIDENT_READ);
        return ops.incidents(identity, q, page, perPage);
    }

    @GetMapping(ApiPaths.BATCHES)
    public Map<String, Object> batches(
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
                HubAccessControl.PERM_BATCH_READ);
        return ops.batches(identity, q, page, perPage);
    }

    @GetMapping(ApiPaths.SYSTEM_INFO)
    public Map<String, Object> systemInfo(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_SYSTEM_READ);
        return ops.systemInfo(identity);
    }

    @GetMapping(ApiPaths.SEARCH)
    public Map<String, Object> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return ops.search(identity, q, limit);
    }
}
