package com.example.spike.decisionservice.api;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.decisionservice.application.DecisionServiceDefinitionService;
import com.example.spike.decisionservice.application.DecisionServiceDefinitionService.DecisionServiceModel;
import com.example.spike.decisionservice.application.DecisionAuditScopeVerifier;
import com.example.spike.decisionservice.application.DecisionServiceExecutionService;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.history.application.DecisionAuditRecorder;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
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
 * Decision service authoring (Design gate) + evaluate (Work gate).
 * The observed DMN REST execute-decision-service exists on the demo
 * (403 for the demo user); locally {@code /evaluate} and its
 * {@code /execute} alias run the orchestration and return outputs +
 * steps.
 */
@RestController
public class DecisionServiceController {

    public static final String MODELS =
            "/api/platform-api/decision-service-models";
    public static final String MODEL = MODELS + "/{key}";

    private final DecisionServiceDefinitionService definitions;
    private final DecisionServiceExecutionService execution;
    private final DecisionAuditScopeVerifier scopeVerifier;
    private final ModelingAccessControl designAccess;
    private final FormAccessControl workAccess;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DecisionServiceController(
            DecisionServiceDefinitionService definitions,
            DecisionServiceExecutionService execution,
            DecisionAuditScopeVerifier scopeVerifier,
            ModelingAccessControl designAccess,
            FormAccessControl workAccess) {
        this.definitions = definitions;
        this.execution = execution;
        this.scopeVerifier = scopeVerifier;
        this.designAccess = designAccess;
        this.workAccess = workAccess;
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
                .map(DecisionServiceController::view).toList());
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

    @PostMapping({MODEL + "/evaluate", MODEL + "/execute"})
    public Map<String, Object> evaluate(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        Map<String, Object> variables = new LinkedHashMap<>();
        JsonNode node = body == null ? null : body.get("variables");
        if (node == null && body != null && body.isObject()
                && !body.has("variables")) {
            node = body;
        }
        if (node != null && node.isObject()) {
            variables.putAll(objectMapper.convertValue(node, Map.class));
        }
        // Optional scope so the historic decision audit lands on the
        // case/process/task that triggered the evaluate.
        String processInstanceId = text(body, "processInstanceId");
        String caseInstanceId = text(body, "caseInstanceId");
        // Caller-supplied audit scope must exist in this tenant;
        // forged scope is rejected before anything is recorded.
        scopeVerifier.verify(identity.effectiveTenant(),
                processInstanceId, caseInstanceId, text(body, "taskId"));
        var auditScope = new DecisionAuditRecorder.Scope(
                processInstanceId != null ? "bpmn"
                        : caseInstanceId != null ? "cmmn" : null,
                processInstanceId != null ? processInstanceId
                        : caseInstanceId,
                processInstanceId, caseInstanceId,
                text(body, "taskId"), text(body, "activityId"),
                identity.userId());
        var result = execution.evaluate(identity.effectiveTenant(), key,
                variables, auditScope);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("key", result.key());
        view.put("version", result.version());
        view.put("outputs", result.outputs());
        List<Map<String, Object>> steps = new ArrayList<>();
        for (var step : result.steps()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("decisionKey", step.decisionKey());
            item.put("decisionId", step.decisionId());
            item.put("output", step.output());
            item.put("inputs", step.inputs());
            item.put("results", step.results());
            item.put("outputs", step.outputs());
            item.put("warnings", step.warnings());
            steps.add(item);
        }
        view.put("steps", steps);
        view.put("warnings", result.warnings());
        return view;
    }

    private static String text(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node == null || node.isNull() || node.asText().isBlank()
                ? null : node.asText();
    }

    static Map<String, Object> view(DecisionServiceModel model) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        view.put("content", model.content());
        for (String field : List.of("description", "outputDecisions",
                "encapsulatedDecisions", "inputMappings",
                "outputMappings")) {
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
}
