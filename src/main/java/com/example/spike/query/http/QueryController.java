package com.example.spike.query.http;

import com.example.spike.query.api.ApiPaths;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.query.application.QueryDefinitionService;
import com.example.spike.query.application.QueryDefinitionService.QueryModel;
import com.example.spike.query.application.QueryExecutionService;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.form.api.FormAccessService;

/**
 * Query model authoring (Design permission) plus the search execute
 * endpoints the page datatable calls (access-forms identity, like
 * Work): POST {parameters, page?, perPage?, sorts?} ->
 * {data, total, page, perPage, warnings}.
 */
@RestController
public class QueryController {

    private final QueryDefinitionService definitions;
    private final QueryExecutionService execution;
    private final ModelingAccessControl designAccess;
    private final FormAccessService workAccess;

    public QueryController(QueryDefinitionService definitions,
                           QueryExecutionService execution,
                           ModelingAccessControl designAccess,
                           FormAccessService workAccess) {
        this.definitions = definitions;
        this.execution = execution;
        this.designAccess = designAccess;
        this.workAccess = workAccess;
    }

    @GetMapping(ApiPaths.QUERY_MODELS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designRead(user, tenant, groups);
        return Map.of("items", definitions.listModels(tenantId).stream()
                .map(QueryController::view).toList());
    }

    @GetMapping(ApiPaths.QUERY_MODEL)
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

    @PutMapping(ApiPaths.QUERY_MODEL)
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

    @DeleteMapping(ApiPaths.QUERY_MODEL)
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

    @PostMapping(ApiPaths.QUERY_CASE_INSTANCES)
    public Map<String, Object> queryCaseInstances(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return execution.execute(identity.effectiveTenant(),
                identity.userId(), identity.groups(), key, false, body);
    }

    @PostMapping(ApiPaths.QUERY_WORK_INSTANCES)
    public Map<String, Object> queryWorkInstances(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return execution.execute(identity.effectiveTenant(),
                identity.userId(), identity.groups(), key, true, body);
    }

    static Map<String, Object> view(QueryModel model) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        view.put("content", model.content());
        for (String field : List.of("type", "subType", "sourceIndex",
                "parameters", "sortParameters", "templateFilter")) {
            JsonNode node = model.content() == null ? null
                    : model.content().get(field);
            view.put(field, node);
        }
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

    private FormAccessService.Identity workIdentity(String user,
                                                    String tenant,
                                                    String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        return identity;
    }
}
