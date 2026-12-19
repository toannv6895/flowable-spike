package com.example.spike.dashboardcomponent.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.dashboardcomponent.application.DashboardComponentDataService;
import com.example.spike.dashboardcomponent.application.DashboardComponentDefinitionService;
import com.example.spike.dashboardcomponent.application.DashboardComponentDefinitionService.ComponentModel;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dashboard component authoring (Design gate) + runtime catalog and
 * data query (Work/access-forms gate, like the observed catalog).
 * Preview in the editor calls the same query endpoint with the
 * unsaved configuration merged over the saved definition.
 */
@RestController
public class DashboardComponentController {

    private final DashboardComponentDefinitionService definitions;
    private final DashboardComponentDataService data;
    private final ModelingAccessControl designAccess;
    private final FormAccessControl workAccess;

    public DashboardComponentController(
            DashboardComponentDefinitionService definitions,
            DashboardComponentDataService data,
            ModelingAccessControl designAccess,
            FormAccessControl workAccess) {
        this.definitions = definitions;
        this.data = data;
        this.designAccess = designAccess;
        this.workAccess = workAccess;
    }

    @GetMapping(ApiPaths.MODELS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designRead(user, tenant, groups);
        return Map.of("items", definitions.listModels(tenantId).stream()
                .map(DashboardComponentController::view).toList());
    }

    @GetMapping(ApiPaths.MODEL)
    public Map<String, Object> get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return view(definitions.getModel(
                designRead(user, tenant, groups), key));
    }

    @PutMapping(ApiPaths.MODEL)
    public Map<String, Object> deploy(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return view(definitions.deployModel(
                designWrite(user, tenant, groups), key, body));
    }

    @DeleteMapping(ApiPaths.MODEL)
    public ResponseEntity<Void> delete(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        definitions.deleteModel(designWrite(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    /** Runtime catalog for Work dashboards [observed path]. */
    @GetMapping(ApiPaths.CATALOG)
    public Map<String, Object> catalog(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return Map.of("items",
                definitions.listModels(identity.effectiveTenant())
                        .stream()
                        .map(DashboardComponentController::catalogView)
                        .toList());
    }

    @GetMapping(ApiPaths.CATALOG_ITEM)
    public Map<String, Object> catalogItem(
            @PathVariable String key,
            @RequestParam(required = false) Integer version,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return catalogView(definitions.getModel(
                identity.effectiveTenant(), key, version));
    }

    @PostMapping(ApiPaths.CATALOG_QUERY)
    public Map<String, Object> query(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        Integer pinned = body != null && body.hasNonNull("pinnedVersion")
                ? body.get("pinnedVersion").asInt() : null;
        return data.query(identity.effectiveTenant(), identity.userId(),
                identity.groups(), key, pinned, body);
    }

    static Map<String, Object> view(ComponentModel model) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        view.put("content", model.content());
        for (String field : List.of("description", "type", "subType",
                "category", "inputParameters", "queryModel",
                "configuration", "options", "queryResultMapping",
                "previewData", "source")) {
            JsonNode node = model.content() == null ? null
                    : model.content().get(field);
            view.put(field, node);
        }
        return view;
    }

    /** Catalog entry: definition key/type for the Work picker. */
    static Map<String, Object> catalogView(ComponentModel model) {
        Map<String, Object> view = view(model);
        view.put("componentDefinitionKey", model.key());
        return view;
    }

    private String designRead(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireRead(identity);
        return identity.effectiveTenant();
    }

    private String designWrite(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireWrite(identity);
        return identity.effectiveTenant();
    }

    private FormAccessControl.Identity workIdentity(String user,
                                                    String tenant,
                                                    String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        return identity;
    }
}
