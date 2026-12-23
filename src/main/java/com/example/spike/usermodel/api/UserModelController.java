package com.example.spike.usermodel.api;

import java.util.List;
import java.util.Map;

import com.example.spike.design.application.AuthoringSupport;
import com.example.spike.usermodel.application.UserModelDefinitionService;
import com.example.spike.usermodel.application.UserModelRuntimeService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** User model authoring (Design gate) + resolve (Work gate). */
@RestController
public class UserModelController {

    public static final String MODELS = "/api/platform-api/user-models";
    public static final String MODEL = MODELS + "/{key}";
    private static final List<String> FIELDS = List.of("description", "initialState", "initialUserType",
            "memberGroups", "lookupGroups", "allowedFeatures",
            "forms", "actionPermissions", "actionHandlers",
            "initialValues", "restAccessibleVariables");

    private final UserModelDefinitionService definitions;
    private final AuthoringSupport support;
    private final UserModelRuntimeService runtime;

    public UserModelController(UserModelDefinitionService definitions, AuthoringSupport support,
            UserModelRuntimeService runtime) {
        this.definitions = definitions;
        this.support = support;
        this.runtime = runtime;
    }

    @GetMapping(MODELS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = support.designRead(user, tenant, groups);
        return Map.of("items", definitions.listModels(tenantId).stream()
                .map(model -> support.view(model, FIELDS)).toList());
    }

    @GetMapping(MODEL)
    public Map<String, Object> get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return support.view(definitions.getModel(
                support.designRead(user, tenant, groups), key), FIELDS);
    }

    @PutMapping(MODEL)
    public Map<String, Object> deploy(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return support.view(definitions.deployModel(
                support.designWrite(user, tenant, groups), key, body),
                FIELDS);
    }

    @DeleteMapping(MODEL)
    public ResponseEntity<Void> delete(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        definitions.deleteModel(
                support.designWrite(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(MODEL + "/resolve")
    public Map<String, Object> resolve(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = support.work(user, tenant, groups);
        String action = body == null ? null
                : body.path("action").asText(null);
        String userId = body == null ? identity.userId()
                : body.path("userId").asText(identity.userId());
        return runtime.resolve(identity.effectiveTenant(), key,
                userId, identity.groups(), action);
    }
}
