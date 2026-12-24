package com.example.spike.inspect.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.VersionedModelException;
import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import com.example.spike.inspect.infrastructure.persistence.InspectRecordingEntity;
import com.example.spike.inspect.infrastructure.persistence.InspectRecordingRepository;
import com.example.spike.testmodel.api.TestModels;
import com.example.spike.web.api.HeaderAccessService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.runtime.PlanItemInstance;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recording test / Current Test [docs record-test concept;
 * own-decision contract, ADR-0007]: start a test-run instance (or
 * attach to one), capture Inspect write verbs plus explicit
 * completeTask / manualActivation actions as ordered steps, then
 * finish by materialising a test model through testmodel.api
 * (the allowlisted inspect -> testmodel edge).
 *
 * Direct capture of actions performed in the Work UI is NOT done
 * here: it needs a work <-> inspect surface edge, which is a rule
 * change outside this slice. Complete-task and manual-activation
 * performed through the recording actions verb are captured and
 * replayable; that boundary is recorded in ADR-0007 as partial.
 *
 * Sensitive step values entered by the actor are stored for replay
 * (contract) but masked in every read view and in audit; system
 * variables are never harvested into the test model.
 */
@Service
public class InspectRecordingService {

    private static final Pattern KEY_PATTERN = Pattern.compile(
            "[A-Za-z][A-Za-z0-9_-]*");

    private final InspectRecordingRepository recordings;
    private final InspectRecordingRecorder recorder;
    private final InspectTestService tests;
    private final InspectInstanceService instances;
    private final TestModels testModels;
    private final TaskService taskService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final AuditTrail audit;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InspectRecordingService(
            InspectRecordingRepository recordings,
            InspectRecordingRecorder recorder,
            InspectTestService tests,
            InspectInstanceService instances,
            TestModels testModels, TaskService taskService,
            RuntimeService runtimeService,
            CmmnRuntimeService cmmnRuntimeService, AuditTrail audit) {
        this.recordings = recordings;
        this.recorder = recorder;
        this.tests = tests;
        this.instances = instances;
        this.testModels = testModels;
        this.taskService = taskService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.audit = audit;
    }

    /**
     * Start a recording: a fresh test-run instance, or attach to an
     * existing test-run instanceId (Current Test). A second RUNNING
     * recording on the same instance is 409.
     */
    @Transactional
    public Map<String, Object> start(
            HeaderAccessService.Identity identity, String type,
            String definitionKey, String instanceId, String name,
            Map<String, Object> variables) {
        String tenant = identity.effectiveTenant();
        InspectInstanceService.requireType(type);
        Map<String, Object> vars = InspectInstanceService
                .sanitizeVariables(variables);
        String effectiveInstanceId = instanceId;
        String effectiveDefinitionKey = definitionKey;
        Map<String, Object> startVariables = new LinkedHashMap<>(vars);
        try {
            if (effectiveInstanceId == null
                    || effectiveInstanceId.isBlank()) {
                if (definitionKey == null
                        || definitionKey.isBlank()) {
                    throw InspectException.invalid(
                            "definitionKey is required");
                }
                Map<String, Object> detail = tests.startTestRun(
                        identity, type, definitionKey, vars);
                effectiveInstanceId = String.valueOf(detail.get("id"));
            } else {
                Map<String, Object> detail = instances.detail(
                        identity, type, effectiveInstanceId);
                if (!Boolean.TRUE.equals(detail.get("isTestRun"))) {
                    throw InspectException.conflict(
                            "Recording can only attach to an Inspect "
                            + "test-run instance");
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> details =
                        (Map<String, Object>) detail.get("details");
                effectiveDefinitionKey = details == null ? null
                        : String.valueOf(
                                details.get("definitionKey"));
                if (startVariables.isEmpty()) {
                    startVariables.putAll(liveVariables(type,
                            effectiveInstanceId));
                }
            }
            if (recordings
                    .findByTenantIdAndTypeAndInstanceIdAndStatus(
                            tenant, type, effectiveInstanceId,
                            InspectConstants.RECORDING_RUNNING)
                    .isPresent()) {
                throw InspectException.conflict(
                        "This instance already has a running "
                        + "recording");
            }
            InspectRecordingEntity recording =
                    new InspectRecordingEntity(
                            UUID.randomUUID().toString(), tenant, type,
                            effectiveInstanceId,
                            effectiveDefinitionKey, name,
                            InspectConstants.RECORDING_RUNNING, "[]",
                            identity.userId(), Instant.now());
            recordings.save(recording);
            recorder.append(tenant, type, effectiveInstanceId,
                    "start", InspectInstanceService.map(
                            "definitionKey", effectiveDefinitionKey,
                            "variables", InspectInstanceService
                                    .jsonSafeMap(startVariables)),
                    identity.userId());
            audit.record(tenant, AuditDefaults.INSPECT,
                    "recording.start", identity.userId(),
                    InspectConstants.RES_RECORDING, recording.getId(),
                    AuditDefaults.SUCCESS,
                    "type=" + type + " definition="
                            + effectiveDefinitionKey);
            return view(recordings.findById(recording.getId())
                    .orElse(recording), true);
        } catch (InspectException e) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "recording.start", identity.userId(),
                    InspectConstants.RES_RECORDING, effectiveInstanceId,
                    AuditDefaults.FAILURE,
                    "type=" + type + " error=" + e.getMessage());
            throw e;
        }
    }

    public Map<String, Object> list(
            HeaderAccessService.Identity identity, int page,
            int perPage) {
        String tenant = identity.effectiveTenant();
        int size = perPage <= 0 ? 20 : Math.min(perPage, 100);
        int index = Math.max(0, page);
        if ((long) (index + 1) * size > 10_000) {
            throw InspectException.invalid("Page too deep");
        }
        List<InspectRecordingEntity> all = recordings
                .findByTenantIdOrderByCreatedAtDesc(tenant);
        int from = (int) Math.min((long) index * size, all.size());
        int to = Math.min(from + size, all.size());
        List<Map<String, Object>> items = all.subList(from, to)
                .stream().map(r -> view(r, false)).toList();
        return InspectInstanceService.map("items", items,
                "total", all.size(), "page", index, "perPage", size,
                "totalIsLowerBound", false);
    }

    public Map<String, Object> detail(
            HeaderAccessService.Identity identity, String id) {
        return view(require(identity.effectiveTenant(), id), true);
    }

    /** Cancel a RUNNING recording and clean up its test instance. */
    @Transactional
    public Map<String, Object> cancel(
            HeaderAccessService.Identity identity, String id) {
        String tenant = identity.effectiveTenant();
        InspectRecordingEntity recording = require(tenant, id);
        if (!InspectConstants.RECORDING_RUNNING
                .equals(recording.getStatus())) {
            throw InspectException.conflict(
                    "Only a running recording can be cancelled");
        }
        recording.setStatus(InspectConstants.RECORDING_CANCELLED);
        recording.setFinishedAt(Instant.now());
        recordings.save(recording);
        try {
            instances.deleteTestInstance(identity,
                    recording.getType(), recording.getInstanceId());
        } catch (InspectException ignored) {
            // Instance already gone/finished-cleaned: the recording
            // cancellation itself is the recorded truth.
        }
        audit.record(tenant, AuditDefaults.INSPECT,
                "recording.cancel", identity.userId(),
                InspectConstants.RES_RECORDING, id,
                AuditDefaults.SUCCESS, "type=" + recording.getType());
        return view(recording, true);
    }

    /**
     * Perform + capture a Work-style action on the recorded
     * instance: completeTask (BPMN/CMMN task by key) or
     * manualActivation (CMMN enabled plan item, BPMN wait-state
     * execution at the activity). Real engine effect, then step.
     */
    public Map<String, Object> action(
            HeaderAccessService.Identity identity, String id,
            String actionType, String taskKey, String activityId,
            Map<String, Object> variables) {
        String tenant = identity.effectiveTenant();
        InspectRecordingEntity recording = require(tenant, id);
        if (!InspectConstants.RECORDING_RUNNING
                .equals(recording.getStatus())) {
            throw InspectException.conflict(
                    "Recording is not running");
        }
        Map<String, Object> vars = InspectInstanceService
                .sanitizeVariables(variables);
        String type = recording.getType();
        String instanceId = recording.getInstanceId();
        instances.requireRunning(tenant, type, instanceId);
        Set<String> completedBefore = instances
                .completedActivities(type, instanceId);
        try {
            switch (actionType == null ? "" : actionType) {
                case "completeTask" -> completeTask(recording,
                        taskKey, activityId, vars);
                case "manualActivation" -> manualActivation(
                        recording, activityId, vars);
                default -> throw InspectException.invalid(
                        "Unknown recording action: " + actionType);
            }
        } catch (InspectException e) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "recording.action", identity.userId(),
                    InspectConstants.RES_RECORDING, id,
                    AuditDefaults.FAILURE,
                    "action=" + actionType + " error="
                            + e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "recording.action", identity.userId(),
                    InspectConstants.RES_RECORDING, id,
                    AuditDefaults.FAILURE, "action=" + actionType);
            throw InspectException.conflict(
                    InspectInstanceService.cleanEngineMessage(
                            String.valueOf(actionType), e));
        }
        instances.enforceBreakpoints(identity, tenant, type,
                instanceId, completedBefore);
        recorder.append(tenant, type, instanceId, actionType,
                InspectInstanceService.map(
                        "taskKey", taskKey,
                        "activityId", activityId,
                        "variables", InspectInstanceService
                                .jsonSafeMap(vars)),
                identity.userId());
        audit.record(tenant, AuditDefaults.INSPECT,
                "recording.action", identity.userId(),
                InspectConstants.RES_RECORDING, id,
                AuditDefaults.SUCCESS, "action=" + actionType);
        Map<String, Object> body = view(require(tenant, id), true);
        body.put("instance", instances.detail(identity, type,
                instanceId));
        return body;
    }

    private void completeTask(InspectRecordingEntity recording,
            String taskKey, String activityId,
            Map<String, Object> vars) {
        String wanted = taskKey != null ? taskKey : activityId;
        List<Task> tasks = new ArrayList<>();
        tasks.addAll(taskService.createTaskQuery()
                .processInstanceId(recording.getInstanceId()).list());
        tasks.addAll(taskService.createTaskQuery()
                .caseInstanceId(recording.getInstanceId()).list());
        Task task = tasks.stream()
                .filter(t -> wanted == null
                        || wanted.equals(t.getTaskDefinitionKey())
                        || wanted.equals(t.getName()))
                .findFirst().orElse(null);
        if (task == null) {
            throw InspectException.conflict(
                    "No current task matches " + wanted);
        }
        if (wanted == null && tasks.size() > 1) {
            throw InspectException.conflict(
                    "Several tasks are current; choose the task");
        }
        taskService.complete(task.getId(), vars);
    }

    private void manualActivation(InspectRecordingEntity recording,
            String activityId, Map<String, Object> vars) {
        if (activityId == null || activityId.isBlank()) {
            throw InspectException.invalid(
                    "activityId is required for manual activation");
        }
        if (InspectConstants.TYPE_CASE.equals(recording.getType())) {
            PlanItemInstance target = cmmnRuntimeService
                    .createPlanItemInstanceQuery()
                    .caseInstanceId(recording.getInstanceId())
                    .planItemInstanceStateEnabled().list().stream()
                    .filter(pl -> activityId.equals(
                                    pl.getPlanItemDefinitionId())
                            || activityId.equals(pl.getId()))
                    .findFirst().orElse(null);
            if (target == null) {
                throw InspectException.conflict(
                        "No enabled plan item matches " + activityId);
            }
            if (!vars.isEmpty()) {
                cmmnRuntimeService.setVariables(
                        recording.getInstanceId(), vars);
            }
            cmmnRuntimeService.triggerPlanItemInstance(target.getId());
            return;
        }
        String executionId = runtimeService.createExecutionQuery()
                .processInstanceId(recording.getInstanceId()).list()
                .stream()
                .filter(e -> activityId.equals(e.getActivityId())
                        || runtimeService
                                .getActiveActivityIds(e.getId())
                                .contains(activityId))
                .sorted((a, b) -> Boolean.compare(
                        a.getParentId() == null,
                        b.getParentId() == null))
                .map(e -> e.getId()).findFirst().orElse(null);
        if (executionId == null) {
            throw InspectException.conflict(
                    "No waiting execution at " + activityId);
        }
        runtimeService.trigger(executionId, vars);
    }

    /**
     * Finish: materialise the captured steps into a test model.
     * Existing key is 409 with the old model untouched; a second
     * finish is 409; an instance deleted outside recording is 404.
     * An instance that completed through the recording finishes
     * normally with a completed-state assertion [own-decision].
     */
    @Transactional
    public Map<String, Object> finish(
            HeaderAccessService.Identity identity, String id,
            String name, String key) {
        String tenant = identity.effectiveTenant();
        InspectRecordingEntity recording = require(tenant, id);
        try {
            if (!InspectConstants.RECORDING_RUNNING
                    .equals(recording.getStatus())) {
                throw InspectException.conflict(
                        "Recording is not running");
            }
            // 404 when the instance was deleted outside recording;
            // historic (completed) instances still answer detail.
            Map<String, Object> detail = instances.detail(identity,
                    recording.getType(), recording.getInstanceId());
            String effectiveKey = key == null || key.isBlank()
                    ? defaultKey(recording, name) : key;
            if (!KEY_PATTERN.matcher(effectiveKey).matches()) {
                throw InspectException.invalid(
                        "Test model key must match "
                        + KEY_PATTERN.pattern());
            }
            ObjectNode content = materialise(recording, detail,
                    name, effectiveKey);
            TestModels.TestModelView saved;
            try {
                saved = testModels.save(tenant, effectiveKey,
                        content, false);
            } catch (VersionedModelException e) {
                throw new InspectException(e.getErrorCode(),
                        e.getStatus(), e.getMessage());
            }
            recording.setStatus(InspectConstants.RECORDING_FINISHED);
            recording.setFinishedAt(Instant.now());
            recording.setTestModelKey(saved.key());
            recordings.save(recording);
            audit.record(tenant, AuditDefaults.INSPECT,
                    "recording.finish", identity.userId(),
                    InspectConstants.RES_RECORDING, id,
                    AuditDefaults.SUCCESS,
                    "testModel=" + saved.key());
            Map<String, Object> body = view(recording, true);
            body.put("testModelKey", saved.key());
            body.put("testModelVersion", saved.version());
            return body;
        } catch (InspectException e) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "recording.finish", identity.userId(),
                    InspectConstants.RES_RECORDING, id,
                    AuditDefaults.FAILURE, "error=" + e.getMessage());
            throw e;
        }
    }

    private ObjectNode materialise(InspectRecordingEntity recording,
            Map<String, Object> detail, String name, String key) {
        ArrayNode steps = recorder.parseSteps(recording.getSteps());
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", key);
        content.put("name", first(name, recording.getName(), key));
        content.put("targetType",
                InspectConstants.TYPE_CASE.equals(recording.getType())
                        ? "cmmn" : "bpmn");
        content.put("targetKey", recording.getDefinitionKey());
        ArrayNode tests = content.putArray("tests");
        ObjectNode test = tests.addObject();
        test.put("key", "recorded");
        test.put("name", first(name, recording.getName(),
                "Recorded test"));
        ObjectNode startVariables = test.putObject("variables");
        ArrayNode actions = test.putArray("steps").addObject()
                .putArray("actions");
        for (JsonNode step : steps) {
            String action = step.path("action").asText("");
            JsonNode payload = step.path("payload");
            switch (action) {
                case "start" -> payload.path("variables")
                        .properties().forEach(entry -> {
                            if (!entry.getKey().startsWith(
                                    InspectConstants
                                            .SYSTEM_VARIABLE_PREFIX)) {
                                startVariables.set(entry.getKey(),
                                        entry.getValue());
                            }
                        });
                case "variable.set" -> {
                    ObjectNode a = actions.addObject();
                    a.put("type", "setVariable");
                    a.put("variable",
                            payload.path("name").asText(null));
                    a.set("value", payload.get("value"));
                }
                case "variable.delete" -> {
                    ObjectNode a = actions.addObject();
                    a.put("type", "deleteVariable");
                    a.put("variable",
                            payload.path("name").asText(null));
                }
                case "completeTask", "manualActivation" -> {
                    ObjectNode a = actions.addObject();
                    a.put("type", action);
                    copyText(payload, a, "taskKey");
                    copyText(payload, a, "activityId");
                    if (payload.hasNonNull("variables")) {
                        a.set("variables", payload.get("variables"));
                    }
                }
                case "activity.skip" -> {
                    ObjectNode a = actions.addObject();
                    a.put("type", "skipActivity");
                    copyText(payload, a, "activityId");
                    if (payload.hasNonNull("mockVariables")) {
                        a.set("mockVariables",
                                payload.get("mockVariables"));
                    }
                }
                default -> {
                    if (action.startsWith("trigger.")) {
                        ObjectNode a = actions.addObject();
                        a.put("type", "trigger");
                        copyText(payload, a, "kind");
                        copyText(payload, a, "name");
                        if (payload.hasNonNull("variables")) {
                            a.set("variables",
                                    payload.get("variables"));
                        }
                    }
                    // step.* (pause/resume/fast-forward) is debugger
                    // state, not test behaviour: not replayed.
                }
            }
        }
        ArrayNode assertions = test.putArray("assertions");
        boolean running = instances.instanceRunning(
                recording.getType(), recording.getInstanceId());
        ObjectNode state = assertions.addObject();
        state.put("type", "assertState");
        state.put("operator", "equals");
        state.put("expected", running ? "active" : "completed");
        // Final non-sensitive variables as expected values; system
        // and sensitive variables are never harvested.
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> variables =
                (List<Map<String, Object>>) detail.get("variables");
        if (variables != null) {
            variables.stream()
                    .filter(v -> !Boolean.TRUE.equals(v.get("masked")))
                    .limit(50)
                    .forEach(v -> {
                        ObjectNode a = assertions.addObject();
                        a.put("type", "assertVariable");
                        a.put("variable", String.valueOf(v.get("name")));
                        a.put("operator", "equals");
                        a.set("expected", objectMapper.valueToTree(
                                v.get("value")));
                    });
        }
        return content;
    }

    private Map<String, Object> liveVariables(String type,
                                              String instanceId) {
        Map<String, Object> live = new LinkedHashMap<>(
                InspectConstants.TYPE_CASE.equals(type)
                        ? cmmnRuntimeService.getVariables(instanceId)
                        : runtimeService.getVariables(instanceId));
        live.keySet().removeIf(k -> k.startsWith(
                InspectConstants.SYSTEM_VARIABLE_PREFIX)
                || InspectInstanceService.isSensitive(k));
        return InspectInstanceService.jsonSafeMap(live);
    }

    private InspectRecordingEntity require(String tenant, String id) {
        return recordings.findByIdAndTenantId(id, tenant)
                .orElseThrow(() -> InspectException.notFound(
                        "Recording"));
    }

    private Map<String, Object> view(InspectRecordingEntity recording,
                                     boolean withSteps) {
        ArrayNode steps = recorder.parseSteps(recording.getSteps());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("recordingId", recording.getId());
        body.put("id", recording.getId());
        body.put("type", recording.getType());
        body.put("instanceId", recording.getInstanceId());
        body.put("definitionKey", recording.getDefinitionKey());
        body.put("name", recording.getName());
        body.put("status", recording.getStatus());
        body.put("createdBy", recording.getCreatedBy());
        body.put("createdAt", String.valueOf(recording.getCreatedAt()));
        body.put("finishedAt", recording.getFinishedAt() == null
                ? null : String.valueOf(recording.getFinishedAt()));
        body.put("testModelKey", recording.getTestModelKey());
        body.put("stepCount", steps.size());
        body.put("stepsTruncated", steps.size()
                >= InspectConstants.MAX_RECORDING_STEPS);
        if (withSteps) {
            body.put("steps", maskedSteps(steps));
        }
        return body;
    }

    /** Read view: sensitive step values masked, structure intact. */
    private JsonNode maskedSteps(ArrayNode steps) {
        ArrayNode copy = steps.deepCopy();
        for (JsonNode step : copy) {
            maskNode(step.path("payload"));
        }
        return copy;
    }

    private void maskNode(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            List<String> fields = new ArrayList<>();
            object.properties().forEach(e -> fields.add(e.getKey()));
            String variableName = object.path("name").asText(null);
            if (variableName != null
                    && InspectInstanceService.isSensitive(variableName)
                    && object.has("value")) {
                object.put("value", InspectConstants.MASKED_VALUE);
            }
            for (String field : fields) {
                if (InspectInstanceService.isSensitive(field)) {
                    object.put(field, InspectConstants.MASKED_VALUE);
                } else {
                    maskNode(object.get(field));
                }
            }
        } else if (node.isArray()) {
            node.forEach(this::maskNode);
        }
    }

    private static void copyText(JsonNode from, ObjectNode to,
                                 String field) {
        if (from.hasNonNull(field)) {
            to.put(field, from.path(field).asText());
        }
    }

    private static String defaultKey(InspectRecordingEntity recording,
                                     String name) {
        String base = first(name, recording.getName(),
                recording.getDefinitionKey(), "recordedTest");
        String slug = base.replaceAll("[^A-Za-z0-9_-]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isBlank() || !Character.isLetter(slug.charAt(0))) {
            slug = "recorded-" + slug;
        }
        return slug + "Test";
    }

    private static String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
