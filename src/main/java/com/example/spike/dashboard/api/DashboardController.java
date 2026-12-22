package com.example.spike.dashboard.api;

import java.util.*;
import com.example.spike.dashboard.application.DashboardService;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.domain.FormDefaults;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.example.spike.page.domain.PageDataQuery;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/dashboards")
public class DashboardController {
    private final DashboardService service;
    private final FormAccessControl access;

    public DashboardController(DashboardService service, FormAccessControl access) {
        this.service = service; this.access = access;
    }

    @GetMapping
    public List<JsonNode> list(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireCaller(user, tenant, groups);
        return service.list(id.effectiveTenant(), user(id), id.groups());
    }

    @PostMapping
    public JsonNode create(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var id = requireCaller(user, tenant, groups);
        return service.create(id.effectiveTenant(), user(id), body);
    }

    @PutMapping("/{key}")
    public JsonNode update(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var id = requireCaller(user, tenant, groups);
        return service.update(id.effectiveTenant(), user(id), id.groups(), key, body);
    }

    @PostMapping("/{key}/duplicate")
    public JsonNode duplicate(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireCaller(user, tenant, groups);
        return service.duplicate(id.effectiveTenant(), user(id), id.groups(), key);
    }

    @DeleteMapping("/{key}")
    public ResponseEntity<Void> delete(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireCaller(user, tenant, groups);
        service.delete(id.effectiveTenant(), user(id), id.groups(), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{key}/widgets/{widgetId}/data")
    public Map<String, Object> widgetData(@PathVariable String key, @PathVariable String widgetId,
            @RequestParam Map<String, String> params,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireCaller(user, tenant, groups);
        var query = PageDataQuery.of(params.get("page"), params.get("perPage"),
                params.get("orderBy"), params.get("orderDir"), params.get("keyword"),
                params, params.get("sorts"));
        return service.widgetData(id.effectiveTenant(), user(id), id.groups(), key, widgetId, query);
    }

    @PostMapping("/{key}/components/{widgetId}/query")
    public Map<String, Object> componentData(@PathVariable String key,
            @PathVariable String widgetId,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireCaller(user, tenant, groups);
        return service.componentData(id.effectiveTenant(), user(id),
                id.groups(), key, widgetId, body);
    }

    private String user(FormAccessControl.Identity id) {
        return id.userId() == null ? "anonymous" : id.userId();
    }

    /**
     * W4-DRS-1 (wave4): dashboards are personal/shared Work surfaces;
     * an explicit no-group caller (or no user at all) fails closed on
     * every verb, like search/reports. Any real group may use its own
     * dashboards; ownership/share rules stay in DashboardService.
     */
    private FormAccessControl.Identity requireCaller(String user,
            String tenant, String groups) {
        var id = access.identity(user, tenant, groups);
        boolean noGroups = id.groups().size() == 1
                && id.groups().contains("__oidc_no_groups__");
        if (id.userId() == null || noGroups) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    FormDefaults.FORBIDDEN_MESSAGE);
        }
        return id;
    }
}
