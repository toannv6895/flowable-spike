package com.example.spike.inspect.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import com.example.spike.bpmn.api.BpmnExecution;
import com.example.spike.cmmn.api.CmmnDeployment;
import com.example.spike.cmmn.api.CmmnExecution;
import com.example.spike.testmodel.api.TestModels;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineException;
import tools.jackson.databind.JsonNode;
import com.example.spike.design.api.VersionedModelException;
import org.springframework.stereotype.Service;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Inspect test runs [docs]: ad-hoc run of a Design model (starts a
 * real instance tagged as a test run, then debugged like any
 * instance and deletable via cleanup) and test-set runs reusing
 * the existing test model runtime, which already returns
 * expected vs actual per assertion and cleans its instances up.
 */
@Service
public class InspectTestService {

    private final EngineDefinitionReader modelingDefinitions;
    private final BpmnExecution bpmnRuntime;
    private final CmmnExecution cmmnRuntime;
    private final CmmnDeployment cmmnDeployment;
    private final TestModels testModels;
    private final InspectInstanceService instances;
    private final AuditTrail audit;

    public InspectTestService(
            EngineDefinitionReader modelingDefinitions,
            BpmnExecution bpmnRuntime,
            CmmnExecution cmmnRuntime,
            CmmnDeployment cmmnDeployment,
            TestModels testModels,
            InspectInstanceService instances,
            AuditTrail audit) {
        this.modelingDefinitions = modelingDefinitions;
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
        this.cmmnDeployment = cmmnDeployment;
        this.testModels = testModels;
        this.instances = instances;
        this.audit = audit;
    }

    /** Latest Design models (bpmn/cmmn) runnable in test mode. */
    public Map<String, Object> definitions(
            HeaderAccessService.Identity identity) {
        String tenant = identity.effectiveTenant();
        List<Map<String, Object>> items = new ArrayList<>();
        modelingDefinitions.list(tenant, "bpmn").forEach(definition ->
                items.add(definitionRow(
                        InspectConstants.TYPE_PROCESS, definition)));
        modelingDefinitions.list(tenant, "cmmn").forEach(definition ->
                items.add(definitionRow(
                        InspectConstants.TYPE_CASE, definition)));
        items.sort((a, b) -> String.valueOf(a.get("name"))
                .compareToIgnoreCase(String.valueOf(b.get("name"))));
        return Map.of("items", items, "total", items.size());
    }


    private static Map<String, Object> definitionRow(
            String type, EngineDefinition definition) {
        return InspectInstanceService.map(
                "type", type,
                "key", definition.key(),
                "name", InspectInstanceService.first(
                        definition.name(), definition.key()),
                "version", definition.version(),
                // Variables the model cannot start without, so the
                // UI asks for them up front instead of failing with
                // a generic conflict after the click (NN/g #5).
                "requiredVariables", requiredVariables(definition));
    }

    private static final Pattern INPUT_MAPPING_VARIABLE = Pattern.compile(
            "\"variable\"\\s*:\\s*\"([A-Za-z_][A-Za-z0-9_]*)\"");
    private static final Pattern INPUT_MAPPING_SEGMENT = Pattern.compile(
            "inputMapping[^>]*>(.*?)</[^>]*inputMapping>",
            Pattern.DOTALL);
    private static final Pattern XML_CONTRACT = Pattern.compile(
            "dataContract\\s*=\\s*\"([^\"]*)\"");

    /**
     * Start variables declared as required by the model itself:
     * editor {@code variables:[{name,required}]}, the
     * {@code dataContract} string ({@code name:type*} = required)
     * and service-task input mappings in the XML. Own-decision
     * surface for error prevention; no model-specific names.
     */
    static List<String> requiredVariables(EngineDefinition definition) {
        Set<String> required = new LinkedHashSet<>();
        JsonNode content = definition == null ? null : definition.content();
        JsonNode variables = content == null ? null : content.get("variables");
        if (variables != null && variables.isArray()) {
            for (JsonNode variable : variables) {
                if (variable.isObject()
                        && variable.path("required").asBoolean(false)) {
                    addName(required, variable.path("name").asText(null));
                } else if (variable.isString()) {
                    addContractEntry(required, variable.asString());
                }
            }
        }
        addContract(required, textOf(content, "dataContract"));
        if (content != null && content.hasNonNull("caseProps")) {
            addContract(required,
                    textOf(content.get("caseProps"), "dataContract"));
        }
        String xml = definition == null ? null : definition.xml();
        if (xml != null) {
            Matcher contract = XML_CONTRACT.matcher(xml);
            if (contract.find()) {
                addContract(required, contract.group(1));
            }
            // Only input mappings declare start needs; output
            // mappings name variables the model produces.
            Matcher segments = INPUT_MAPPING_SEGMENT.matcher(xml);
            while (segments.find()) {
                Matcher mapping = INPUT_MAPPING_VARIABLE
                        .matcher(segments.group(1));
                while (mapping.find()) {
                    addName(required, mapping.group(1));
                }
            }
        }
        return List.copyOf(required);
    }

    private static String textOf(JsonNode node, String field) {
        return node == null ? null : node.path(field).asText(null);
    }

    private static void addContract(Set<String> required, String text) {
        if (text == null) {
            return;
        }
        for (String entry : text.split("[;\\n]")) {
            addContractEntry(required, entry);
        }
    }

    private static void addContractEntry(Set<String> required, String entry) {
        if (entry == null) {
            return;
        }
        String trimmed = entry.trim();
        if (trimmed.endsWith("*")) {
            addName(required,
                    trimmed.substring(0, trimmed.length() - 1)
                            .split(":")[0]);
        }
    }

    private static void addName(Set<String> required, String name) {
        if (name != null && !name.isBlank()
                && !name.trim().startsWith("_")) {
            required.add(name.trim());
        }
    }

    /** Start a real instance in test mode and return its detail. */
    public Map<String, Object> startTestRun(
            HeaderAccessService.Identity identity, String type,
            String definitionKey, Map<String, Object> variables) {
        String tenant = identity.effectiveTenant();
        InspectInstanceService.requireType(type);
        if (definitionKey == null || definitionKey.isBlank()) {
            throw InspectException.invalid("definitionKey is required");
        }
        Map<String, Object> vars = new LinkedHashMap<>(
                InspectInstanceService.sanitizeVariables(variables));
        // Error prevention: name the missing start variables
        // before touching the engine (NN/g #5/#9), instead of a
        // generic conflict the user cannot act on.
        modelingDefinitions.findLatest(tenant,
                InspectConstants.TYPE_CASE.equals(type) ? "cmmn" : "bpmn",
                definitionKey).ifPresent(definition -> {
            List<String> missing = requiredVariables(definition).stream()
                    .filter(name -> vars.get(name) == null
                            || String.valueOf(vars.get(name)).isBlank())
                    .toList();
            if (!missing.isEmpty()) {
                throw InspectException.unsupported(
                        "The model needs variable(s) "
                        + String.join(", ", missing)
                        + " to start; provide them and try again");
            }
        });
        vars.put(InspectConstants.TEST_MARKER_VARIABLE, true);
        String instanceId;
        try {
            instanceId = startInstance(identity, tenant, type,
                    definitionKey, vars);
        } catch (EngineException e) {
            // A test run deploys the model under test itself
            // [docs: temporary deployment, no publish needed];
            // an undeployed case is deployed once and retried,
            // like BPMN start already does on demand.
            if (InspectConstants.TYPE_CASE.equals(type)
                    && ErrorCodes.NOT_DEPLOYED.equals(e.getErrorCode())) {
                try {
                    cmmnDeployment.deploy(tenant, definitionKey);
                    instanceId = startInstance(identity, tenant, type,
                            definitionKey, vars);
                } catch (EngineException retry) {
                    throw mapStartError(retry, "Model definition");
                }
            } else {
                throw mapStartError(e, "Model definition");
            }
        } catch (RuntimeException e) {
            throw InspectException.conflict(
                    "The test run could not be started; check the "
                    + "model and variables");
        }
        audit.record(tenant, AuditDefaults.INSPECT, "test.start",
                identity.userId(), InspectConstants.RES_INSTANCE,
                instanceId, AuditDefaults.SUCCESS,
                "type=" + type + " definition=" + definitionKey);
        return instances.detail(identity, type, instanceId);
    }

    private String startInstance(HeaderAccessService.Identity identity,
                                 String tenant, String type,
                                 String definitionKey,
                                 Map<String, Object> vars) {
        if (InspectConstants.TYPE_CASE.equals(type)) {
            return cmmnRuntime.start(tenant, definitionKey, vars,
                    identity.groups(), identity.userId())
                    .caseInstanceId();
        }
        return bpmnRuntime.start(tenant, definitionKey, vars,
                identity.groups(), identity.userId())
                .processInstanceId();
    }

    /**
     * Missing model is 404; known start failures keep their
     * specific, actionable reason (plain language, no raw engine
     * message, no error code) instead of one generic conflict.
     */
    private static InspectException mapStartError(EngineException e,
                                                  String what) {
        if (e.getStatus() == 404) {
            return InspectException.notFound(what);
        }
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (ErrorCodes.NOT_DEPLOYED.equals(e.getErrorCode())) {
            return InspectException.conflict(
                    "The model has not been deployed yet; deploy it "
                    + "in Design before a test run");
        }
        if (message.contains("INPUT_REQUIRED")
                || message.contains("is required")) {
            return InspectException.unsupported(
                    "The model needs start variable(s) to run; "
                    + "provide them and try again");
        }
        if (message.contains("data contract violated")) {
            return InspectException.unsupported(
                    "The model needs start variable(s) "
                    + quotedNames(message)
                    + "; provide them and try again");
        }
        if (message.contains("SERVICE_CALL_FAILED")
                || message.contains("service call")) {
            return InspectException.unsupported(
                    "A service call in the model failed; check the "
                    + "service configuration and try again");
        }
        if (ErrorCodes.DEPLOY_FAILED.equals(e.getErrorCode())) {
            return InspectException.unsupported(
                    "The model could not be deployed for the test "
                    + "run; check the model in Design");
        }
        return InspectException.conflict(
                "The test run could not be started; check the "
                + "model and variables");
    }

    /** Quoted variable names from a contract message, de-duplicated. */
    private static String quotedNames(String message) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile("'([A-Za-z_][A-Za-z0-9_]*)'")
                .matcher(message);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names.isEmpty() ? "" : String.join(", ", names) + " ";
    }

    private static InspectException mapStartError(int status,
                                                  String what) {
        if (status == 404) {
            return InspectException.notFound(what);
        }
        return InspectException.conflict(
                "The test run could not be started; check the "
                + "model and variables");
    }

    /** Test sets (existing test model type) available to run. */
    public Map<String, Object> testModels(
            HeaderAccessService.Identity identity) {
        String tenant = identity.effectiveTenant();
        List<Map<String, Object>> items = new ArrayList<>();
        testModels.list(tenant).forEach(model -> items.add(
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
            HeaderAccessService.Identity identity, String key) {
        String tenant = identity.effectiveTenant();
        Map<String, Object> result;
        try {
            result = testModels.run(tenant, identity.userId(),
                    identity.groups(), key);
        } catch (VersionedModelException e) {
            throw mapStartError(e.getStatus(), "Test model");
        } catch (EngineException e) {
            throw mapStartError(e, "Model definition");
        } catch (RuntimeException e) {
            throw InspectException.conflict(
                    "The test set could not be run; check the "
                    + "model and variables");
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
