package com.example.spike.notification.http;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.notification.api.NotificationRuntime;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.notification.application.NotificationDefinitionService;
import com.example.spike.notification.application.NotificationDefinitionService.NotificationModel;
import com.example.spike.notification.application.NotificationRuntimeService;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Notification model authoring (Design gate) + preview/test-send.
 * Preview renders without queueing; test-send queues through the
 * shared email queue (QUEUED while SMTP is off, never a real send
 * from the editor beyond the configured platform SMTP).
 */
@RestController
public class NotificationModelController {

    public static final String MODELS =
            "/api/platform-api/notification-models";
    public static final String MODEL = MODELS + "/{key}";

    private final NotificationDefinitionService definitions;
    private final NotificationRuntimeService runtime;
    private final EngineAccess designAccess;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public NotificationModelController(
            NotificationDefinitionService definitions,
            NotificationRuntimeService runtime,
            EngineAccess designAccess) {
        this.definitions = definitions;
        this.runtime = runtime;
        this.designAccess = designAccess;
    }

    @GetMapping(MODELS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designRead(user, tenant, groups);
        return Map.of("items", definitions.listModels(tenantId).stream()
                .map(NotificationModelController::view).toList());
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
        return view(definitions.getModel(
                designRead(user, tenant, groups), key));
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
        return view(definitions.deployModel(
                designWrite(user, tenant, groups), key, body));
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
        definitions.deleteModel(designWrite(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(MODEL + "/preview")
    public Map<String, Object> preview(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designRead(user, tenant, groups);
        return outcomes(runtime.preview(tenantId, key,
                context(tenantId, body)));
    }

    @PostMapping(MODEL + "/test-send")
    public Map<String, Object> testSend(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designWrite(user, tenant, groups);
        return outcomes(runtime.testSend(tenantId, key,
                context(tenantId, body)));
    }

    private Map<String, Object> outcomes(
            List<NotificationRuntime.Outcome> outcomes) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (var outcome : outcomes) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("event", outcome.event());
            item.put("customEventKey", outcome.customEventKey());
            item.put("recipients", outcome.recipients());
            item.put("title", outcome.title());
            item.put("body", outcome.body());
            item.put("status", outcome.status());
            item.put("queueId", outcome.queueId());
            item.put("reason", outcome.reason());
            items.add(item);
        }
        return Map.of("items", items);
    }

    @SuppressWarnings("unchecked")
    private NotificationRuntime.Context context(String tenant,
                                                       JsonNode body) {
        Map<String, Object> variables = new LinkedHashMap<>();
        if (body != null && body.get("variables") != null
                && body.get("variables").isObject()) {
            variables.putAll(objectMapper.convertValue(
                    body.get("variables"), Map.class));
        }
        if (body != null && body.get("parameters") != null
                && body.get("parameters").isObject()) {
            variables.putAll(objectMapper.convertValue(
                    body.get("parameters"), Map.class));
        }
        return NotificationRuntime.Context
                .builder(tenant, text(body, "event"))
                .customEventKey(text(body, "customEventKey"))
                .variables(variables)
                .taskAssignee(text(body, "taskAssignee"))
                .taskOwner(text(body, "taskOwner"))
                .candidateUsers(strings(body, "candidateUsers"))
                .candidateGroups(strings(body, "candidateGroups"))
                .participants(strings(body, "participants"))
                .watchers(strings(body, "watchers"))
                .initiator(text(body, "initiator"))
                .instanceOwner(text(body, "instanceOwner"))
                .instanceAssignee(text(body, "instanceAssignee"))
                .linkedUser(text(body, "linkedUser"))
                .caseInstanceId(text(body, "caseInstanceId"))
                .processInstanceId(text(body, "processInstanceId"))
                .taskId(text(body, "taskId"))
                .build();
    }

    static Map<String, Object> view(NotificationModel model) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        view.put("content", model.content());
        for (String field : List.of("description", "inputParameters",
                "entries", "links")) {
            JsonNode node = model.content() == null ? null
                    : model.content().get(field);
            view.put(field, node);
        }
        return view;
    }

    private String text(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isString()
                && !node.asText().isBlank() ? node.asText().trim() : null;
    }

    private List<String> strings(JsonNode body, String field) {
        List<String> values = new ArrayList<>();
        JsonNode node = body == null ? null : body.get(field);
        if (node != null && node.isArray()) {
            node.forEach(item -> {
                if (item.isString()) {
                    values.add(item.asText());
                }
            });
        }
        return values;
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
}
