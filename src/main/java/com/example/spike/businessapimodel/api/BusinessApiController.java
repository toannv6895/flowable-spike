package com.example.spike.businessapimodel.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.design.application.AuthoringSupport;
import com.example.spike.businessapimodel.application.BusinessApiDefinitionService;
import com.example.spike.businessapimodel.application.BusinessApiRuntimeService;
import com.example.spike.kernel.http.ApiHeaders;
import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Business API authoring (Design gate) + invoke (Work gate):
 * by endpoint key for Design test-runs, and by the endpoint's own
 * method+path under {@code /api/business-api/{apiKey}/**}. The
 * endpoint responseStatus becomes the HTTP status.
 */
@RestController
public class BusinessApiController {

    public static final String MODELS =
            "/api/platform-api/business-api-models";
    public static final String MODEL = MODELS + "/{key}";
    private static final List<String> FIELDS =
            List.of("description", "endpoints");

    private final BusinessApiDefinitionService definitions;
    private final BusinessApiRuntimeService runtime;
    private final AuthoringSupport support;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BusinessApiController(
            BusinessApiDefinitionService definitions,
            BusinessApiRuntimeService runtime,
            AuthoringSupport support) {
        this.definitions = definitions;
        this.runtime = runtime;
        this.support = support;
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
        return Map.of("items", definitions.listModels(tenantId)
                .stream().map(model -> support.view(model, FIELDS))
                .toList());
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

    @PostMapping(MODEL + "/invoke/{endpointKey}")
    public ResponseEntity<Map<String, Object>> invokeByKey(
            @PathVariable String key,
            @PathVariable String endpointKey,
            @RequestBody(required = false) JsonNode body,
            HttpServletRequest request,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = support.work(user, tenant, groups);
        var result = runtime.invokeByKey(identity.effectiveTenant(),
                identity.userId(), identity.groups(), key, endpointKey,
                bodyMap(body), queryMap(request), headerMap(request));
        return ResponseEntity.status(
                HttpStatus.valueOf(result.status())).body(result.body());
    }

    @RequestMapping("/api/business-api/{apiKey}/**")
    public ResponseEntity<Map<String, Object>> invokeByRoute(
            @PathVariable String apiKey,
            @RequestBody(required = false) JsonNode body,
            HttpServletRequest request,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = support.work(user, tenant, groups);
        String uri = request.getRequestURI();
        String prefix = "/api/business-api/" + apiKey;
        String path = uri.length() > prefix.length()
                ? uri.substring(prefix.length()) : "/";
        var result = runtime.invokeByRoute(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), apiKey, request.getMethod(), path,
                bodyMap(body), queryMap(request), headerMap(request));
        return ResponseEntity.status(
                HttpStatus.valueOf(result.status())).body(result.body());
    }

    private Map<String, Object> bodyMap(JsonNode body) {
        if (body == null || !body.isObject()) {
            return Map.of();
        }
        JsonNode nested = body.get("body");
        JsonNode source = nested != null && nested.isObject()
                ? nested : body;
        return objectMapper.convertValue(source, Map.class);
    }

    private Map<String, String> queryMap(HttpServletRequest request) {
        Map<String, String> query = new LinkedHashMap<>();
        request.getParameterMap().forEach((name, values) -> {
            if (values.length > 0) {
                query.put(name, values[0]);
            }
        });
        return query;
    }

    private Map<String, String> headerMap(HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        request.getHeaderNames().asIterator().forEachRemaining(
                name -> headers.put(name, request.getHeader(name)));
        return headers;
    }
}
