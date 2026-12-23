package com.example.spike.inspect.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.inspect.application.InspectAccessControl;
import com.example.spike.inspect.application.InspectInstanceService;
import com.example.spike.inspect.application.InspectTestService;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Inspect operator API. Reads require access-inspect, access-design
 * or admin (403 otherwise, including an empty dev-header identity).
 * Writes additionally need the fail-closed environment switch
 * spike.inspect.write-enabled (off in production unless explicitly
 * enabled) and access-inspect/admin; access-design is read-only.
 * Another tenant's instance is 404; writes are audited (category
 * INSPECT). Contract: docs/inspect-status.md.
 */
@RestController
public class InspectController {

    private final InspectAccessControl access;
    private final InspectInstanceService instances;
    private final InspectTestService tests;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InspectController(InspectAccessControl access,
            InspectInstanceService instances, InspectTestService tests) {
        this.access = access;
        this.instances = instances;
        this.tests = tests;
    }

    @GetMapping(ApiPaths.INSTANCES)
    public Map<String, Object> list(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.list(access.require(user, tenant, groups),
                type, q, page == null ? 0 : page,
                size == null ? 20 : size);
    }

    @GetMapping(ApiPaths.INSTANCE)
    public Map<String, Object> detail(@PathVariable String type,
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.detail(access.require(user, tenant, groups),
                type, id);
    }

    @DeleteMapping(ApiPaths.INSTANCE)
    public Map<String, Object> deleteTestInstance(
            @PathVariable String type, @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.deleteTestInstance(
                access.requireWrite(user, tenant, groups), type, id);
    }

    @PostMapping(ApiPaths.VARIABLES)
    public Map<String, Object> setVariable(@PathVariable String type,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        Object value = body == null || body.get("value") == null
                ? null
                : objectMapper.convertValue(body.get("value"),
                        Object.class);
        return instances.setVariable(
                access.requireWrite(user, tenant, groups), type, id,
                text(body, "name"), value);
    }

    @DeleteMapping(ApiPaths.VARIABLE)
    public Map<String, Object> deleteVariable(
            @PathVariable String type, @PathVariable String id,
            @PathVariable String name,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.deleteVariable(
                access.requireWrite(user, tenant, groups), type, id, name);
    }

    @PostMapping(ApiPaths.EVALUATE)
    public Map<String, Object> evaluate(@PathVariable String type,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.evaluateExpression(
                access.require(user, tenant, groups), type, id,
                text(body, "expression"));
    }

    @PostMapping(ApiPaths.TRIGGER)
    public Map<String, Object> trigger(@PathVariable String type,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.trigger(access.requireWrite(user, tenant, groups),
                type, id, text(body, "kind"), text(body, "name"),
                text(body, "executionId"), text(body, "jobId"),
                variables(body));
    }

    @PostMapping(ApiPaths.STEP)
    public Map<String, Object> step(@PathVariable String type,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.step(access.requireWrite(user, tenant, groups),
                type, id, text(body, "action"), text(body, "jobId"));
    }

    @PostMapping(ApiPaths.BREAKPOINTS)
    public Map<String, Object> addBreakpoint(@PathVariable String type,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.addBreakpoint(
                access.requireWrite(user, tenant, groups), type, id,
                text(body, "activityId"));
    }

    @DeleteMapping(ApiPaths.BREAKPOINT)
    public Map<String, Object> removeBreakpoint(
            @PathVariable String type, @PathVariable String id,
            @PathVariable String activityId,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.removeBreakpoint(
                access.requireWrite(user, tenant, groups), type, id,
                activityId);
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public Map<String, Object> definitions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return tests.definitions(access.require(user, tenant, groups));
    }

    @PostMapping(ApiPaths.TEST_RUNS)
    public Map<String, Object> startTestRun(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return tests.startTestRun(access.requireWrite(user, tenant, groups),
                text(body, "type"), text(body, "definitionKey"),
                variables(body));
    }

    @GetMapping(ApiPaths.TEST_MODELS)
    public Map<String, Object> testModels(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return tests.testModels(access.require(user, tenant, groups));
    }

    @PostMapping(ApiPaths.TEST_MODEL_RUN)
    public Map<String, Object> runTestModel(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return tests.runTestModel(access.requireWrite(user, tenant, groups),
                key);
    }

    private Map<String, Object> variables(JsonNode body) {
        if (body == null || body.get("variables") == null
                || !body.get("variables").isObject()) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        body.get("variables").properties().forEach(entry -> values.put(
                entry.getKey(), objectMapper.convertValue(
                        entry.getValue(), Object.class)));
        return values;
    }

    private static String text(JsonNode body, String field) {
        if (body == null || body.get(field) == null
                || body.get(field).isNull()) {
            return null;
        }
        String value = body.get(field).asText();
        return value == null || value.isBlank() ? null : value;
    }
}
