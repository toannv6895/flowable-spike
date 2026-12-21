package com.example.spike.work.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.engine.FormReference;
import com.example.spike.modeling.application.BpmnRuntimeService;
import com.example.spike.modeling.application.CmmnRuntimeService;
import com.example.spike.modeling.application.ModelingDefinitionService;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.work.domain.ErrorCodes;
import com.example.spike.work.domain.WorkDefaults;
import com.example.spike.work.domain.WorkException;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Work "Create New" catalog: the latest deployed process/case
 * definitions visible to the caller's tenant (blank Flowable tenant
 * reads as the default tenant; another tenant's definition is simply
 * absent, and starting it reads as 404), plus starting a real
 * instance of one of them.
 *
 * <p>Start semantics: when an authored modeling definition exists for
 * the key, the start goes through the modeling runtime so security
 * policy, case sequence and initiator handling match a start from
 * Design. Engine-only definitions (seeded or deployed outside the
 * modeling store) start directly on the engine, same tenant rule as
 * the form create-instance action. A process with a start form is
 * flagged {@code hasStartForm}; the UI opens that form instead of
 * starting directly (the start-form submit starts the instance).
 */
@Service
public class WorkCreationService {

    public static final String KIND_PROCESS = "process";
    public static final String KIND_CASE = "case";

    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService;
    private final ModelingDefinitionService modelingDefinitions;
    private final BpmnRuntimeService bpmnRuntime;
    private final CmmnRuntimeService cmmnRuntime;

    public WorkCreationService(RepositoryService repositoryService,
                               RuntimeService runtimeService,
                               CmmnRepositoryService cmmnRepositoryService,
                               org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService,
                               ModelingDefinitionService modelingDefinitions,
                               BpmnRuntimeService bpmnRuntime,
                               CmmnRuntimeService cmmnRuntime) {
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.modelingDefinitions = modelingDefinitions;
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
    }

    /** Latest deployed definitions of the tenant, cases and processes. */
    public Map<String, Object> definitions(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        // One row per kind+key: a default-tenant BPMN deploy publishes
        // both the blank engine tenant and an explicit "default" copy
        // (CMMN process-task resolution), and both read as the default
        // tenant here — the catalog must not list the process twice.
        // Higher version wins; on a tie the blank-tenant copy (the
        // Work-canonical one) wins.
        Map<String, Map<String, Object>> byKindKey = new LinkedHashMap<>();
        Map<String, Boolean> blankCopy = new LinkedHashMap<>();
        for (ProcessDefinition definition : repositoryService
                .createProcessDefinitionQuery().latestVersion().list()) {
            if (!tenant.equals(effectiveTenant(definition.getTenantId()))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", KIND_PROCESS);
            item.put("key", definition.getKey());
            item.put("name", nameOrKey(definition.getName(), definition.getKey()));
            item.put("version", definition.getVersion());
            item.put("hasStartForm", hasStartForm(definition));
            mergeDefinition(byKindKey, blankCopy, item,
                    definition.getTenantId() == null
                            || definition.getTenantId().isBlank());
        }
        for (CaseDefinition definition : cmmnRepositoryService
                .createCaseDefinitionQuery().latestVersion().list()) {
            if (!tenant.equals(effectiveTenant(definition.getTenantId()))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", KIND_CASE);
            item.put("key", definition.getKey());
            item.put("name", nameOrKey(definition.getName(), definition.getKey()));
            item.put("version", definition.getVersion());
            item.put("hasStartForm", false);
            mergeDefinition(byKindKey, blankCopy, item,
                    definition.getTenantId() == null
                            || definition.getTenantId().isBlank());
        }
        List<Map<String, Object>> items =
                new ArrayList<>(byKindKey.values());
        items.sort(Comparator
                .comparing((Map<String, Object> item) -> String.valueOf(item.get("name")),
                        String.CASE_INSENSITIVE_ORDER)
                .thenComparing(item -> String.valueOf(item.get("kind"))));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        return view;
    }

    /** Starts one deployed definition; unknown/other-tenant key is 404. */
    public Map<String, Object> start(String tenantId, String userId,
                                     Set<String> groups, String kind, String key,
                                     Map<String, Object> variables) {
        String tenant = effectiveTenant(tenantId);
        Map<String, Object> vars = variables == null ? Map.of() : variables;
        if (KIND_PROCESS.equals(kind)) {
            return startProcess(tenant, userId, groups, key, vars);
        }
        if (KIND_CASE.equals(kind)) {
            return startCase(tenant, userId, groups, key, vars);
        }
        throw new WorkException(ErrorCodes.DEFINITION_INVALID, 400,
                "kind must be process or case");
    }

    private Map<String, Object> startProcess(String tenant, String userId,
                                             Set<String> groups, String key,
                                             Map<String, Object> variables) {
        ProcessDefinition definition = repositoryService
                .createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .latestVersion()
                .list().stream()
                .filter(d -> tenant.equals(effectiveTenant(d.getTenantId())))
                .findFirst()
                .orElse(null);
        if (definition == null) {
            throw notFound(KIND_PROCESS, key);
        }
        String instanceId;
        try {
            if (modelingDefinitions.findLatest(tenant, ModelingTypes.BPMN, key)
                    .isPresent()) {
                instanceId = bpmnRuntime.start(tenant, key, variables,
                        groups == null ? Set.of() : groups, userId)
                        .processInstanceId();
            } else {
                Authentication.setAuthenticatedUserId(userId);
                try {
                    ProcessInstance instance = runtimeService
                            .createProcessInstanceBuilder()
                            .processDefinitionId(definition.getId())
                            .variables(variables)
                            .start();
                    instanceId = instance.getId();
                } finally {
                    Authentication.setAuthenticatedUserId(null);
                }
            }
        } catch (ModelingException e) {
            // Policy denial (403) and friends keep their status/code.
            throw new WorkException(e.getErrorCode(), e.getStatus(), e.getMessage());
        } catch (RuntimeException e) {
            // Modeling start already wraps its failures; keep its message.
            throw new WorkException(ErrorCodes.START_FAILED, 422,
                    "This process could not be started. Check the"
                            + " model for problems, then try again.");
        }
        return started(KIND_PROCESS, key,
                nameOrKey(definition.getName(), key), instanceId);
    }

    private Map<String, Object> startCase(String tenant, String userId,
                                          Set<String> groups, String key,
                                          Map<String, Object> variables) {
        CaseDefinition definition = cmmnRepositoryService
                .createCaseDefinitionQuery()
                .caseDefinitionKey(key)
                .latestVersion()
                .list().stream()
                .filter(d -> tenant.equals(effectiveTenant(d.getTenantId())))
                .findFirst()
                .orElse(null);
        if (definition == null) {
            throw notFound(KIND_CASE, key);
        }
        String instanceId;
        try {
            if (modelingDefinitions.findLatest(tenant, ModelingTypes.CMMN, key)
                    .isPresent()) {
                instanceId = cmmnRuntime.start(tenant, key, variables,
                        groups == null ? Set.of() : groups, userId)
                        .caseInstanceId();
            } else {
                Map<String, Object> vars = new LinkedHashMap<>(variables);
                if (userId != null && !userId.isBlank()) {
                    vars.putIfAbsent("initiator", userId);
                }
                Authentication.setAuthenticatedUserId(userId);
                try {
                    instanceId = cmmnRuntimeService.createCaseInstanceBuilder()
                            .caseDefinitionId(definition.getId())
                            .variables(vars)
                            .start()
                            .getId();
                } finally {
                    Authentication.setAuthenticatedUserId(null);
                }
            }
        } catch (ModelingException e) {
            // Policy denial (403) and friends keep their status/code.
            throw new WorkException(e.getErrorCode(), e.getStatus(), e.getMessage());
        } catch (RuntimeException e) {
            throw new WorkException(ErrorCodes.START_FAILED, 422,
                    "This case could not be started. Check the"
                            + " model for problems, then try again.");
        }
        return started(KIND_CASE, key,
                nameOrKey(definition.getName(), key), instanceId);
    }

    private Map<String, Object> started(String kind, String key, String name,
                                        String instanceId) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("kind", kind);
        view.put("definitionKey", key);
        view.put("name", name);
        view.put("instanceId", instanceId);
        view.put(KIND_CASE.equals(kind) ? "caseInstanceId" : "processInstanceId",
                instanceId);
        return view;
    }

    /** Start form attached to a start event (form:reference or formKey). */
    private boolean hasStartForm(ProcessDefinition definition) {
        BpmnModel model = repositoryService.getBpmnModel(definition.getId());
        Process process = model == null ? null : model.getMainProcess();
        if (process == null) {
            return false;
        }
        for (FlowElement element : process.getFlowElements()) {
            if (element instanceof StartEvent startEvent) {
                FormReference reference = FormReference.fromBpmn(
                        startEvent.getExtensionElements());
                if ((reference != null && reference.key() != null
                        && !reference.key().isBlank())
                        || (startEvent.getFormKey() != null
                        && !startEvent.getFormKey().isBlank())) {
                    return true;
                }
            }
        }
        return false;
    }

    private WorkException notFound(String kind, String key) {
        return new WorkException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "Không tìm thấy " + kind + " definition " + key);
    }

    private String nameOrKey(String name, String key) {
        return name == null || name.isBlank() ? key : name;
    }

    /** Keeps one catalog row per kind+key (see definitions()). */
    private void mergeDefinition(
            Map<String, Map<String, Object>> byKindKey,
            Map<String, Boolean> blankCopy,
            Map<String, Object> item, boolean blankTenant) {
        String kindKey = item.get("kind") + "\n" + item.get("key");
        Map<String, Object> existing = byKindKey.get(kindKey);
        if (existing == null) {
            byKindKey.put(kindKey, item);
            blankCopy.put(kindKey, blankTenant);
            return;
        }
        int version = (Integer) item.get("version");
        int existingVersion = (Integer) existing.get("version");
        if (version > existingVersion
                || (version == existingVersion && blankTenant
                        && !blankCopy.getOrDefault(kindKey, false))) {
            byKindKey.put(kindKey, item);
            blankCopy.put(kindKey, blankTenant);
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? WorkDefaults.DEFAULT_TENANT : tenantId;
    }
}
