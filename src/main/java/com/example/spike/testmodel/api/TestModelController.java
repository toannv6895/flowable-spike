package com.example.spike.testmodel.api;

import java.util.List;
import java.util.Map;

import com.example.spike.design.application.AuthoringSupport;
import com.example.spike.testmodel.application.TestModelDefinitionService;
import com.example.spike.testmodel.application.TestModelRuntimeService;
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

/** Test model authoring (Design gate) + run (Design gate: tests execute on real engines and clean up their instances). */
@RestController
public class TestModelController {

    public static final String MODELS = "/api/platform-api/test-models";
    public static final String MODEL = MODELS + "/{key}";
    private static final List<String> FIELDS = List.of("description", "targetType", "targetKey", "tests");

    private final TestModelDefinitionService definitions;
    private final AuthoringSupport support;
    private final TestModelRuntimeService runtime;

    public TestModelController(TestModelDefinitionService definitions, AuthoringSupport support,
            TestModelRuntimeService runtime) {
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

    @PostMapping(MODEL + "/run")
    public Map<String, Object> run(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = support.designWrite(user, tenant, groups);
        var identity = support.work(user, tenant, groups);
        return runtime.run(tenantId, identity.userId(),
                identity.groups(), key);
    }
}
