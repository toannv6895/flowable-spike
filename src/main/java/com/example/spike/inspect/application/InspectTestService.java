package com.example.spike.inspect.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import com.example.spike.modeling.application.BpmnRuntimeService;
import com.example.spike.modeling.application.CmmnRuntimeService;
import com.example.spike.modeltypes3.application.TestModelDefinitionService;
import com.example.spike.modeltypes3.application.TestModelRuntimeService;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.modeling.application.ModelingDefinitionService;
import org.springframework.stereotype.Service;

/**
 * Inspect test runs [docs]: ad-hoc run of a Design model (starts a
 * real instance tagged as a test run, then debugged like any
 * instance and deletable via cleanup) and test-set runs reusing
 * the existing test model runtime, which already returns
 * expected vs actual per assertion and cleans its instances up.
 */
@Service
public class InspectTestService {

    private final ModelingDefinitionService modelingDefinitions;
    private final BpmnRuntimeService bpmnRuntime;
    private final CmmnRuntimeService cmmnRuntime;
    private final TestModelDefinitionService testDefinitions;
    private final TestModelRuntimeService testRuntime;
    private final InspectInstanceService instances;
    private final UnifiedAuditService audit;

    public InspectTestService(
            ModelingDefinitionService modelingDefinitions,
            BpmnRuntimeService bpmnRuntime,
            CmmnRuntimeService cmmnRuntime,
            TestModelDefinitionService testDefinitions,
            TestModelRuntimeService testRuntime,
            InspectInstanceService instances,
            UnifiedAuditService audit) {
        this.modelingDefinitions = modelingDefinitions;
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
        this.testDefinitions = testDefinitions;
        this.testRuntime = testRuntime;
        this.instances = instances;
        this.audit = audit;
    }

    /** Latest Design models (bpmn/cmmn) runnable in test mode. */
    public Map<String, Object> definitions(
            FormAccessControl.Identity identity) {
        String tenant = identity.effectiveTenant();
        List<Map<String, Object>> items = new ArrayList<>();
        modelingDefinitions.list(tenant, "bpmn").forEach(definition ->
                items.add(InspectInstanceService.map(
                        "type", InspectConstants.TYPE_PROCESS,
                        "key", definition.key(),
                        "name", InspectInstanceService.first(
                                definition.name(), definition.key()),
                        "version", definition.version())));
        modelingDefinitions.list(tenant, "cmmn").forEach(definition ->
                items.add(InspectInstanceService.map(
                        "type", InspectConstants.TYPE_CASE,
                        "key", definition.key(),
                        "name", InspectInstanceService.first(
                                definition.name(), definition.key()),
                        "version", definition.version())));
        items.sort((a, b) -> String.valueOf(a.get("name"))
                .compareToIgnoreCase(String.valueOf(b.get("name"))));
        return Map.of("items", items, "total", items.size());
    }

    /** Start a real instance in test mode and return its detail. */
    public Map<String, Object> startTestRun(
            FormAccessControl.Identity identity, String type,
            String definitionKey, Map<String, Object> variables) {
        String tenant = identity.effectiveTenant();
        InspectInstanceService.requireType(type);
        if (definitionKey == null || definitionKey.isBlank()) {
            throw InspectException.invalid("definitionKey is required");
        }
        Map<String, Object> vars = new LinkedHashMap<>(
                variables == null ? Map.of() : variables);
        vars.put(InspectConstants.TEST_MARKER_VARIABLE, true);
        String instanceId;
        try {
            if (InspectConstants.TYPE_CASE.equals(type)) {
                instanceId = cmmnRuntime.start(tenant, definitionKey,
                        vars, identity.groups(), identity.userId())
                        .caseInstanceId();
            } else {
                instanceId = bpmnRuntime.start(tenant, definitionKey,
                        vars, identity.groups(), identity.userId())
                        .processInstanceId();
            }
        } catch (RuntimeException e) {
            throw InspectException.conflict(
                    "Test run start failed: " + e.getMessage());
        }
        audit.record(tenant, AuditDefaults.INSPECT, "test.start",
                identity.userId(), InspectConstants.RES_INSTANCE,
                instanceId, AuditDefaults.SUCCESS,
                "type=" + type + " definition=" + definitionKey);
        return instances.detail(identity, type, instanceId);
    }

    /** Test sets (existing test model type) available to run. */
    public Map<String, Object> testModels(
            FormAccessControl.Identity identity) {
        String tenant = identity.effectiveTenant();
        List<Map<String, Object>> items = new ArrayList<>();
        testDefinitions.listModels(tenant).forEach(model -> items.add(
                InspectInstanceService.map("key", model.key(),
                        "name", model.name(),
                        "version", model.version(),
                        "targetType",
                        model.content().path("targetType").asText(null),
                        "targetKey",
                        model.content().path("targetKey").asText(null),
                        "tests", model.content().path("tests").size())));
        return Map.of("items", items, "total", items.size());
    }

    /** Run one test set: expected vs actual per assertion. */
    public Map<String, Object> runTestModel(
            FormAccessControl.Identity identity, String key) {
        String tenant = identity.effectiveTenant();
        Map<String, Object> result;
        try {
            result = testRuntime.run(tenant, identity.userId(),
                    identity.groups(), key);
        } catch (RuntimeException e) {
            throw InspectException.conflict(
                    "Test run failed: " + e.getMessage());
        }
        audit.record(tenant, AuditDefaults.INSPECT, "test.run",
                identity.userId(), InspectConstants.RES_TEST, key,
                AuditDefaults.SUCCESS,
                "status=" + result.get("status") + " passed="
                        + result.get("passed") + " failed="
                        + result.get("failed"));
        return result;
    }
}
