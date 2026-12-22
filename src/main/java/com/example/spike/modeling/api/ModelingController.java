package com.example.spike.modeling.api;

import java.util.List;

import com.example.spike.design.application.DesignRegistryService;
import com.example.spike.history.application.DecisionAuditRecorder;
import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.modeling.application.BpmnRuntimeService;
import com.example.spike.modeling.application.CmmnRuntimeService;
import com.example.spike.modeling.application.DmnRuntimeService;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.modeling.application.ModelingDefinitionService;
import com.example.spike.modeling.application.ModelingJsonCodec;
import com.example.spike.modeling.application.ModelingLockService;
import com.example.spike.modeling.application.ModelingValidationService;
import com.example.spike.modeling.application.SimulationService;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingLock;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Modeling API for the DMN/BPMN/CMMN editors: versioned definition store
 * (version history, edit locks, optimistic save conflicts), content
 * validation, and deploy/start/evaluate against the Flowable engines.
 * Identity headers stand in for OIDC; reads require access-design or
 * access-modeling, writes/deploys access-modeling-write (admin passes
 * both; no X-Groups grants nothing — see ModelingAccessControl).
 * Every operation is scoped to the caller's
 * tenant (another tenant's definition reads as 404), and a missing
 * X-User acts as 'system' for lock ownership.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class ModelingController {

    private final ModelingDefinitionService definitionService;
    private final ModelingLockService lockService;
    private final ModelingValidationService validationService;
    private final BpmnRuntimeService bpmnRuntimeService;
    private final DmnRuntimeService dmnRuntimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final ModelingAccessControl accessControl;
    private final ModelingJsonCodec codec;
    private final SimulationService simulationService;
    private final DecisionAuditRecorder decisionAudit;
    private final DesignRegistryService designRegistry;

    public ModelingController(ModelingDefinitionService definitionService,
                              ModelingLockService lockService,
                              ModelingValidationService validationService,
                              BpmnRuntimeService bpmnRuntimeService,
                              DmnRuntimeService dmnRuntimeService,
                              CmmnRuntimeService cmmnRuntimeService,
                              ModelingAccessControl accessControl,
                              ModelingJsonCodec codec,
                              SimulationService simulationService,
                              DecisionAuditRecorder decisionAudit,
                              DesignRegistryService designRegistry) {
        this.definitionService = definitionService;
        this.lockService = lockService;
        this.validationService = validationService;
        this.bpmnRuntimeService = bpmnRuntimeService;
        this.dmnRuntimeService = dmnRuntimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.accessControl = accessControl;
        this.codec = codec;
        this.simulationService = simulationService;
        this.decisionAudit = decisionAudit;
        this.designRegistry = designRegistry;
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public ModelingDefinition save(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody SaveDefinitionRequest request) {
        ModelingAccessControl.Identity identity = accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        ModelingDefinition saved = definitionService.save(
                identity.effectiveTenant(), identity.effectiveUser(),
                request.type(), request.key(), request.name(),
                request.content(), request.xml(), request.expectedVersion());
        // Model lưu qua API phải tìm/mở được từ Design home (không mồ côi).
        designRegistry.ensureModel(identity.effectiveTenant(),
                saved.type(), saved.key(), saved.name(),
                identity.effectiveUser());
        return saved;
    }

    /**
     * Metadata-only list (no content/xml payload) with paging:
     * {@code page} is 0-based, {@code size} defaults to 100 and is
     * capped at 500; totals ride in X-Total-Count/X-Page/X-Size.
     */
    @GetMapping(ApiPaths.DEFINITIONS)
    public org.springframework.http.ResponseEntity<List<ModelingDefinition>> list(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        String tenantId = identity.effectiveTenant();
        List<ModelingDefinition> all = definitionService.list(tenantId, type);
        int pageSize = size == null ? 100
                : Math.max(1, Math.min(500, size));
        int pageIndex = page == null ? 0 : Math.max(0, page);
        int from = Math.min(all.size(), pageIndex * pageSize);
        int to = Math.min(all.size(), from + pageSize);
        List<ModelingDefinition> metadata = all.subList(from, to).stream()
                .map(d -> new ModelingDefinition(d.type(), d.key(), d.name(),
                        d.version(), d.tenantId(), null, null, d.updatedAt()))
                .toList();
        return org.springframework.http.ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(all.size()))
                .header("X-Page", String.valueOf(pageIndex))
                .header("X-Size", String.valueOf(pageSize))
                .body(metadata);
    }

    @GetMapping(ApiPaths.DEFINITION)
    public ModelingDefinition get(@PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        String tenantId = identity.effectiveTenant();
        return definitionService.getRequired(tenantId, type, key);
    }

    /** All versions (full content+xml), newest first; 404 when none in this tenant. */
    @GetMapping(ApiPaths.VERSIONS)
    public List<ModelingDefinition> versions(@PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        String tenantId = identity.effectiveTenant();
        return definitionService.listVersions(tenantId, type, key);
    }

    @GetMapping(ApiPaths.VERSION)
    public ModelingDefinition version(@PathVariable String type, @PathVariable String key,
            @PathVariable int version,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        String tenantId = identity.effectiveTenant();
        return definitionService.getVersion(tenantId, type, key, version);
    }

    /** Acquires/refreshes the edit lock (5-minute TTL); 409 if another owner holds it. */
    @PostMapping(ApiPaths.LOCK)
    public ModelingLock acquireLock(@PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity = accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        // Ghost/cross-tenant keys are 404 like GET/deploy/start, not a
        // silently created orphan lock in another tenant's namespace.
        definitionService.getRequired(identity.effectiveTenant(), type, key);
        return lockService.acquire(identity.effectiveTenant(), identity.effectiveUser(),
                type, key);
    }

    /** Releases the edit lock (owner only); no lock is an idempotent locked=false. */
    @DeleteMapping(ApiPaths.LOCK)
    public ModelingLock releaseLock(@PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity = accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        definitionService.getRequired(identity.effectiveTenant(), type, key);
        return lockService.release(identity.effectiveTenant(), identity.effectiveUser(),
                type, key);
    }

    @GetMapping(ApiPaths.LOCK)
    public ModelingLock lockStatus(@PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        String tenantId = identity.effectiveTenant();
        definitionService.getRequired(tenantId, type, key);
        return lockService.status(tenantId, type, key);
    }

    @PostMapping(ApiPaths.VALIDATE)
    public ModelingValidationService.ValidationResult validate(
            @PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) ValidateRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        // Validation is read-only: access-design/modeling is enough.
        accessControl.requireRead(identity);
        String tenantId = identity.effectiveTenant();
        return validationService.validate(tenantId, type, key,
                request == null ? null : request.content(),
                request == null ? null : request.xml());
    }

    @PostMapping(ApiPaths.BPMN_DEPLOY)
    public BpmnRuntimeService.DeployResult deployBpmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        return bpmnRuntimeService.deploy(tenantId, key);
    }

    @PostMapping(ApiPaths.BPMN_START)
    public BpmnRuntimeService.StartResult startBpmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) VariablesRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        return bpmnRuntimeService.start(tenantId, key,
                codec.variables(request == null ? null : request.variables()),
                identity.groups(), identity.userId());
    }

    @PostMapping(ApiPaths.DMN_DEPLOY)
    public DmnRuntimeService.DeployResult deployDmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        return dmnRuntimeService.deploy(tenantId, key);
    }

    @PostMapping(ApiPaths.DMN_EVALUATE)
    public DmnRuntimeService.EvaluateResult evaluateDmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) VariablesRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        var variables = codec.variables(
                request == null ? null : request.variables());
        long startedAt = System.nanoTime();
        try {
            var result = dmnRuntimeService.evaluate(tenantId, key,
                    variables);
            // Historic decision audit (batch D): direct DMN evaluate
            // is recorded like a decisionService step, unscoped.
            decisionAudit.record(tenantId,
                    HistoryConstants.SOURCE_DMN_EVALUATE, null, key,
                    null, DecisionAuditRecorder.Scope.NONE
                            .withActor(identity.userId()),
                    variables, result.result(), result.results(),
                    false, null,
                    (System.nanoTime() - startedAt) / 1_000_000);
            return result;
        } catch (RuntimeException e) {
            // A 404 (missing or another tenant's decision) is a
            // blocked probe, not an execution: recording it would
            // plant a failed history row in the caller's tenant for a
            // decision that does not exist there
            // (dmn-qa-adversarial-5, §7.2 error = no side effect).
            boolean notFound = e instanceof ModelingException me
                    && me.getStatus() == 404;
            if (!notFound) {
                decisionAudit.record(tenantId,
                        HistoryConstants.SOURCE_DMN_EVALUATE, null, key,
                        null, DecisionAuditRecorder.Scope.NONE
                                .withActor(identity.userId()),
                        variables, null, null, true, e.getMessage(),
                        (System.nanoTime() - startedAt) / 1_000_000);
            }
            throw e;
        }
    }

    @PostMapping(ApiPaths.CMMN_DEPLOY)
    public CmmnRuntimeService.DeployResult deployCmmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        return cmmnRuntimeService.deploy(tenantId, key);
    }

    @PostMapping(ApiPaths.CMMN_START)
    public CmmnRuntimeService.StartResult startCmmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) VariablesRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        return cmmnRuntimeService.start(tenantId, key,
                codec.variables(request == null ? null : request.variables()),
                identity.groups(), identity.userId());
    }

    /** Case runtime snapshot; another tenant's case reads as 404. */
    @GetMapping(ApiPaths.CASE_VIEW)
    public CmmnRuntimeService.CaseView caseView(@PathVariable String caseInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        // Runtime variables are Work data, not design data.
        accessControl.requireCaseRead(identity);
        String tenantId = identity.effectiveTenant();
        return cmmnRuntimeService.caseView(tenantId, caseInstanceId,
                identity.groups(), identity.userId());
    }

    /** Triggers a user event listener; returns the refreshed case view. */
    @PostMapping(ApiPaths.CASE_USER_EVENTS)
    public CmmnRuntimeService.CaseView triggerUserEvent(
            @PathVariable String caseInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) PlanItemDefinitionRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        return cmmnRuntimeService.triggerUserEvent(tenantId, caseInstanceId,
                request == null ? null : request.planItemDefinitionId(),
                identity.groups(), identity.userId());
    }

    /** Plans a discretionary item; returns the refreshed case view. */
    @PostMapping(ApiPaths.CASE_DISCRETIONARY)
    public CmmnRuntimeService.CaseView planDiscretionary(
            @PathVariable String caseInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) PlanItemDefinitionRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        String tenantId = identity.effectiveTenant();
        return cmmnRuntimeService.planDiscretionary(tenantId, caseInstanceId,
                request == null ? null : request.planItemDefinitionId(),
                identity.groups(), identity.userId());
    }

    /** Starts an enabled manual-activation plan item; refreshed view. */
    @PostMapping(ApiPaths.CASE_PLAN_ITEM_START)
    public CmmnRuntimeService.CaseView startPlanItem(
            @PathVariable String caseInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) PlanItemDefinitionRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return cmmnRuntimeService.startPlanItem(
                identity.effectiveTenant(), caseInstanceId,
                request == null ? null : request.planItemDefinitionId(),
                identity.groups(), identity.userId());
    }

    /** Abandon/terminate a case; another tenant's case reads as 404. */
    @PostMapping(ApiPaths.CASE_TERMINATE)
    public java.util.Map<String, Object> terminateCase(
            @PathVariable String caseInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return cmmnRuntimeService.terminateCase(
                identity.effectiveTenant(), caseInstanceId,
                identity.groups(), identity.userId());
    }

    /** Ad-hoc subprocess runtime snapshot of one process instance. */
    @GetMapping(ApiPaths.PROCESS_ADHOC)
    public BpmnRuntimeService.AdhocView adhocView(
            @PathVariable String processInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return bpmnRuntimeService.adhocView(
                identity.effectiveTenant(), processInstanceId);
    }

    /** Executes one enabled activity inside a running ad-hoc subprocess. */
    @PostMapping(ApiPaths.PROCESS_ADHOC_EXECUTE)
    public BpmnRuntimeService.AdhocView executeAdhoc(
            @PathVariable String processInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) AdhocRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return bpmnRuntimeService.executeAdhocActivity(
                identity.effectiveTenant(), processInstanceId,
                request == null ? null : request.executionId(),
                request == null ? null : request.activityId());
    }

    /** Completes a running ad-hoc subprocess. */
    @PostMapping(ApiPaths.PROCESS_ADHOC_COMPLETE)
    public BpmnRuntimeService.AdhocView completeAdhoc(
            @PathVariable String processInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) AdhocRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return bpmnRuntimeService.completeAdhoc(
                identity.effectiveTenant(), processInstanceId,
                request == null ? null : request.executionId());
    }

    /**
     * One stateless simulation step (BPMN token / CMMN plan item):
     * the client echoes the previous state and one action; auto nodes
     * execute for real (sandbox script, Service Registry operation,
     * DMN evaluate, guarded HTTP), so this is a write operation.
     * See SimulationService / SimulationRequest for the contract.
     */
    @PostMapping(ApiPaths.SIMULATION_STEP)
    public SimulationService.SimulationResult simulationStep(
            @PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) SimulationRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return simulationService.step(identity.effectiveTenant(),
                identity.effectiveUser(), identity.groups(), type, key,
                request);
    }

    /** Correlates a BPMN message to a waiting execution of the process. */
    @PostMapping(ApiPaths.PROCESS_MESSAGE)
    public BpmnRuntimeService.MessageResult correlateMessage(
            @PathVariable String processInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) MessageRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return bpmnRuntimeService.correlateMessage(
                identity.effectiveTenant(), processInstanceId,
                request == null ? null : request.messageName(),
                codec.variables(request == null ? null : request.variables()));
    }

    /** Completes a BPMN user task / CMMN human task without a form. */
    @PostMapping(ApiPaths.TASK_COMPLETE)
    public BpmnRuntimeService.CompleteTaskResult completeTask(
            @PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) VariablesRequest request) {
        ModelingAccessControl.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return bpmnRuntimeService.completeTask(
                identity.effectiveTenant(), taskId,
                codec.variables(request == null ? null : request.variables()),
                identity.userId(), identity.groups());
    }
}
