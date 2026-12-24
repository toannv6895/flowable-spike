package com.example.spike.inspect.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.inspect.application.InspectAccessControl;
import com.example.spike.inspect.application.InspectRecordingService;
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
 * Recording test / Current Test API [docs record-test;
 * own-decision contract]. Writes use the Inspect write gate
 * (access-inspect/admin + write-enabled switch); reads use the
 * read gate. Another tenant's recording is 404.
 */
@RestController
public class InspectRecordingController {

    private final InspectAccessControl access;
    private final InspectRecordingService recordings;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InspectRecordingController(InspectAccessControl access,
            InspectRecordingService recordings) {
        this.access = access;
        this.recordings = recordings;
    }

    @PostMapping(ApiPaths.RECORDINGS)
    public Map<String, Object> start(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return recordings.start(
                access.requireWrite(user, tenant, groups),
                text(body, "type"), text(body, "definitionKey"),
                text(body, "instanceId"), text(body, "name"),
                variables(body));
    }

    @GetMapping(ApiPaths.RECORDINGS)
    public Map<String, Object> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return recordings.list(access.require(user, tenant, groups),
                page == null ? 0 : page,
                perPage == null ? 20 : perPage);
    }

    @GetMapping(ApiPaths.RECORDING)
    public Map<String, Object> detail(@PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return recordings.detail(
                access.require(user, tenant, groups), id);
    }

    @DeleteMapping(ApiPaths.RECORDING)
    public Map<String, Object> cancel(@PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return recordings.cancel(
                access.requireWrite(user, tenant, groups), id);
    }

    @PostMapping(ApiPaths.RECORDING_FINISH)
    public Map<String, Object> finish(@PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return recordings.finish(
                access.requireWrite(user, tenant, groups), id,
                text(body, "name"), text(body, "key"));
    }

    @PostMapping(ApiPaths.RECORDING_ACTIONS)
    public Map<String, Object> action(@PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return recordings.action(
                access.requireWrite(user, tenant, groups), id,
                text(body, "type"), text(body, "taskKey"),
                text(body, "activityId"), variables(body));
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
