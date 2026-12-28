package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.ModelTaskCompiler;

import com.example.spike.dmn.api.DecisionEnsurer;

import com.example.spike.bpmn.api.BpmnExecution;

import com.example.spike.bpmn.api.BpmnDeployment;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.engineshared.api.EngineErrorMessages;
import com.example.spike.engineshared.api.HttpTaskCompiler;
import com.example.spike.engineshared.api.SecurityPolicyKeys;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.EngineTenant;
import com.example.spike.engineshared.api.AbacPort;
import com.example.spike.engineshared.api.AuthorityPort;
import com.example.spike.engineshared.api.HistoryLevelPort;
import com.example.spike.engineshared.api.SequencePort;
import com.example.spike.engineshared.api.EngineModelTypes;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.engine.runtime.Execution;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Deploys saved BPMN XML into the Flowable process engine and starts
 * instances. Deploy always publishes the latest saved XML as a new engine
 * version; start deploys first only when the key is not deployed yet in
 * the caller's tenant.
 */
@Service
public class BpmnRuntimeService implements BpmnDeployment, BpmnExecution {

    private static final Logger LOG =
            LoggerFactory.getLogger(BpmnRuntimeService.class);

    /** One running ad-hoc subprocess execution and its enabled activities. */

    /** Ad-hoc runtime snapshot of one process instance. */

    private final EngineDefinitionReader definitionService;
    private final LinkEventCompiler linkEventCompiler;
    private final MultipleEventCompiler multipleEventCompiler;
    private final ComplexGatewayCompiler complexGatewayCompiler;
    private final ChoreographyCompiler choreographyCompiler;
    private final ConversationCompiler conversationCompiler;
    private final StandardLoopCompiler standardLoopCompiler;
    private final AdhocSubProcessCompiler adhocSubProcessCompiler;
    private final HttpTaskCompiler httpTaskCompiler;
    private final ModelTaskCompiler modelTypeTaskCompiler;
    private final DecisionEnsurer decisionDmnEnsurer;
    private final AbacPort abacPort;
    private final BpmnDeployValidationGuard validationService;
    private final AuthorityPort authorityPort;
    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final HistoryLevelPort historyLevels;
    private final HistoryService historyService;
    private final CmmnHistoryService cmmnHistoryService;
    private SequencePort sequencePort;

    /** Setter injection: keeps the long constructor (and its tests). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSequencePort(SequencePort sequencePort) {
        this.sequencePort = sequencePort;
    }

    public BpmnRuntimeService(EngineDefinitionReader definitionService,
                              LinkEventCompiler linkEventCompiler,
                              MultipleEventCompiler multipleEventCompiler,
                              ComplexGatewayCompiler complexGatewayCompiler,
                              ChoreographyCompiler choreographyCompiler,
                              ConversationCompiler conversationCompiler,
                              StandardLoopCompiler standardLoopCompiler,
                              AdhocSubProcessCompiler adhocSubProcessCompiler,
                              HttpTaskCompiler httpTaskCompiler,
                              ModelTaskCompiler modelTypeTaskCompiler,
                              DecisionEnsurer decisionDmnEnsurer,
                              AbacPort abacPort,
                              BpmnDeployValidationGuard validationService,
                              AuthorityPort authorityPort,
                              RepositoryService repositoryService,
                              RuntimeService runtimeService,
                              TaskService taskService,
                              CmmnTaskService cmmnTaskService,
                              HistoryLevelPort historyLevels,
                              HistoryService historyService,
                              CmmnHistoryService cmmnHistoryService) {
        this.definitionService = definitionService;
        this.linkEventCompiler = linkEventCompiler;
        this.multipleEventCompiler = multipleEventCompiler;
        this.complexGatewayCompiler = complexGatewayCompiler;
        this.choreographyCompiler = choreographyCompiler;
        this.conversationCompiler = conversationCompiler;
        this.standardLoopCompiler = standardLoopCompiler;
        this.adhocSubProcessCompiler = adhocSubProcessCompiler;
        this.httpTaskCompiler = httpTaskCompiler;
        this.modelTypeTaskCompiler = modelTypeTaskCompiler;
        this.decisionDmnEnsurer = decisionDmnEnsurer;
        this.abacPort = abacPort;
        this.validationService = validationService;
        this.authorityPort = authorityPort;
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.historyLevels = historyLevels;
        this.historyService = historyService;
        this.cmmnHistoryService = cmmnHistoryService;
    }

    public DeployResult deploy(String tenantId, String key) {
        // MRR-330 / IDREF58: deploy+ensure atomic per tenant
        // against a concurrent start rollback (see ensurer).
        try (var lock = decisionDmnEnsurer
                .acquireTenantLock(tenantId)) {
            return deployTracked(tenantId, key).result();
        } catch (EngineException e) {
            throw e;
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED,
                    422, "BPMN deploy failed for '" + key + "'");
        }
    }

    /** Deploy outcome plus DMN promotions its ensure created. */
    private record TrackedDeploy(DeployResult result,
                                 List<String> promoted) {
    }

    private TrackedDeploy deployTracked(String tenantId,
                                        String key) {
        EngineDefinition definition = definitionService.getRequired(
                tenantId, EngineModelTypes.BPMN, key);
        requireDeployable(definition);
        // Full validation gate (same problems the Validate endpoint
        // reports, assignment targets included): a model validate
        // calls invalid must not deploy and explode at runtime
        // (sổ tay §7.1 validate ⇔ deployable).
        validationService.requireDeployable(tenantId, definition);
        // Engine-limit compiles for deploy only (stored XML keeps the
        // standard form): conversation overlay -> grouping metadata
        // on the executable process (grouped message exchanges run
        // as modeled), choreography -> send/receive pair in the
        // executable process, multiple event -> split events /
        // event-based or parallel gateway, complex gateway ->
        // inclusive/exclusive gateway with activation condition, link
        // throw/catch -> direct flows, standard loop -> gateway
        // loop-back. Shapes a compiler cannot rewrite safely throw a
        // clear 422 instead of deploying a silently weaker model.
        String xml = modelTypeTaskCompiler.compile(httpTaskCompiler.compile(
                adhocSubProcessCompiler.compile(
                        standardLoopCompiler.compile(linkEventCompiler
                                .compile(complexGatewayCompiler.compile(
                                        multipleEventCompiler.compile(
                                                choreographyCompiler.compile(
                                                        conversationCompiler
                                                                .compile(
                                                                        requireXml(definition),
                                                                        key,
                                                                        definition.content()),
                                                        key,
                                                        definition.content()))))))));
        // Per-model history level [docs]: overlay the configured
        // level as the engine historyLevel extension element.
        xml = historyLevels.applyToXml(tenantId,
                HistoryLevelPort.ModelKind.BPMN, key, xml);
        // IDREF19 + MRR-316/IDREF49: the engine deploy runs
        // first and the referenced DMN is ensured only after
        // it succeeds — an engine deploy failure (XSD/engine
        // validation past our validator) must not leave a DMN
        // promoted behind an error response (§7.2). If ensure
        // then fails, the deployment just created is deleted
        // so the error carries no side effect either way.
        String deploymentId = null;
        List<String> promoted = List.of();
        try {
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            Deployment deployment = deployCopy(key, xml, engineTenant);
            if (engineTenant == null) {
                // Default tenant deploys blank for Work/Form/SLA, but
                // CMMN cases deploy under the explicit "default"
                // tenant and a CMMN process task without
                // fallbackToDefaultTenant resolves the process in the
                // case tenant with no blank-tenant fallback
                // (wave1b cmmn-regression-adversarial-2: validate
                // valid, deploy 200, start 422). Deploy a second copy
                // under the explicit tenant, like DMN already does,
                // so both resolve. Work definition lists dedupe the
                // pair by kind+key.
                deployCopy(key, xml, EngineDefaults.DEFAULT_TENANT);
            }
            deploymentId = deployment.getId();
            // MRR-326 / IDREF54: ensure tracked — an error
            // after ensure (definition query below) rolls the
            // DMN promotion back too, not just this deployment.
            promoted = decisionDmnEnsurer.ensureForXmlTracked(
                    tenantId, definition.xml());
            ProcessDefinition deployed = repositoryService.createProcessDefinitionQuery()
                    .deploymentId(deployment.getId())
                    .processDefinitionKey(key)
                    .singleResult();
            int version = deployed == null ? definition.version() : deployed.getVersion();
            return new TrackedDeploy(new DeployResult(
                    deployment.getId(), key, version), promoted);
        } catch (EngineException e) {
            decisionDmnEnsurer.rollbackPromotions(promoted);
            deleteDeploymentQuietly(deploymentId);
            throw e;
        } catch (RuntimeException e) {
            decisionDmnEnsurer.rollbackPromotions(promoted);
            deleteDeploymentQuietly(deploymentId);
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "BPMN deploy failed for '" + key + "': "
                            + EngineErrorMessages.clean(e.getMessage(),
                                    "the model could not be deployed; "
                                            + "check the diagram and XML "
                                            + "for errors"));
        }
    }

    /** One engine deployment of the compiled XML; null tenant = blank. */
    private Deployment deployCopy(String key, String xml,
                                  String engineTenant) {
        var builder = repositoryService.createDeployment()
                .name(key)
                .addString(key + ".bpmn20.xml", xml);
        if (engineTenant != null) {
            builder.tenantId(engineTenant);
        }
        return builder.deploy();
    }

    public StartResult start(String tenantId, String key, Map<String, Object> variables) {
        return start(tenantId, key, variables, Set.of());
    }

    /**
     * Starts an instance, enforcing any {@code securityPolicyKey}
     * referenced by the model against the caller's declared groups
     * (403 when a defined policy does not allow them; a missing policy
     * definition warns in the result and does not block, partial).
     */
    public StartResult start(String tenantId, String key, Map<String, Object> variables,
                             Set<String> callerGroups) {
        return start(tenantId, key, variables, callerGroups, null);
    }

    /** As above, plus the caller user for assignment-target policy checks. */
    public StartResult start(String tenantId, String key, Map<String, Object> variables,
                             Set<String> callerGroups, String callerUserId) {
        // MRR-330 / IDREF58: ensure+start+rollback atomic per
        // tenant, so a concurrent start's rollback cannot
        // delete the DMN (or auto-deployed process) this start
        // just succeeded on. Reentrant for the auto-deploy.
        try (var lock = decisionDmnEnsurer
                .acquireTenantLock(tenantId)) {
            return startInternal(tenantId, key, variables,
                    callerGroups, callerUserId);
        } catch (EngineException e) {
            throw e;
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.START_FAILED,
                    422, "Process start failed for '" + key + "'");
        }
    }

    private StartResult startInternal(String tenantId, String key,
            Map<String, Object> variables, Set<String> callerGroups,
            String callerUserId) {
        // 404 for another tenant's (or a missing) definition before touching the engine.
        EngineDefinition definition = definitionService.getRequired(
                tenantId, EngineModelTypes.BPMN, key);
        List<String> warnings = abacPort.enforce(tenantId, callerUserId,
                callerGroups, SecurityPolicyKeys.all(definition),
                "process start");
        // Process Sequence [docs]: fail closed before any deploy
        // side effect when the referenced sequence is undefined.
        // Governing = deployed XML when a deployment exists; a
        // newer draft must not steer allocation (mirrors CMMN).
        ProcessDefinition deployedFirst = latestDeployed(tenantId, key);
        ProcessSequence processSequence = deployedFirst == null
                ? processSequence(definition)
                : processSequenceFromXml(deployedXml(deployedFirst,
                        definition.xml()));
        if (processSequence != null) {
            if (sequencePort == null) {
                throw new EngineException(ErrorCodes.START_FAILED, 422,
                        "This process could not be started. Check the"
                                + " model for problems, then try again.");
            }
            sequencePort.requireDefined(tenantId,
                    processSequence.key());
        }
        ProcessDefinition deployed = deployedFirst;
        TrackedDeploy autoDeploy = null;
        if (deployed == null) {
            autoDeploy = deployTracked(tenantId, key);
        }
        // IDREF25: ensure against the deployed XML that will
        // actually run (a newer draft must not steer the ensure,
        // mirroring CMMN governing), resolving expression keys
        // against the start variables. MRR-316/IDREF49: the
        // ensure is tracked — when the engine start then fails,
        // exactly the DMN promotions this ensure created roll
        // back (§7.2). MRR-329 / IDREF57 (coordinator
        // decision): an auto-deploy inside this start is part
        // of the start, not a completed deploy — when the
        // start then fails, its deployment and promotion roll
        // back too, as CMMN's separate deploy never leaves
        // either behind an error response.
        List<String> promoted = new ArrayList<>();
        if (autoDeploy != null) {
            promoted.addAll(autoDeploy.promoted());
        }
        try {
            for (String id : decisionDmnEnsurer
                    .ensureForXmlTracked(tenantId,
                            deployed == null ? definition.xml()
                                    : deployedXml(deployed,
                                            definition.xml()),
                            variables == null ? java.util.Map.of()
                                    : variables)) {
                if (!promoted.contains(id)) {
                    promoted.add(id);
                }
            }
        } catch (RuntimeException e) {
            decisionDmnEnsurer.rollbackPromotions(promoted);
            if (autoDeploy != null) {
                deleteDeploymentQuietly(
                        autoDeploy.result().deploymentId());
            }
            throw e;
        }
        TrackedDeploy autoDeployFinal = autoDeploy;
        // Audit/history must name the real caller, not anonymousUser:
        // the engine reads the authenticated user from this thread
        // local (same pattern as Form/CMMN/Work).
        String previousUser = Authentication.getAuthenticatedUserId();
        if (callerUserId != null && !callerUserId.isBlank()) {
            Authentication.setAuthenticatedUserId(callerUserId);
        }
        try {
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            // W2-GEN-2: variables.businessKey is the instance
            // business key (same contract as CMMN), not a plain
            // variable that leaves the stored key null.
            String businessKey = variables != null
                    && variables.get("businessKey") instanceof String text
                    && !text.isBlank() ? text.trim() : null;
            java.util.Map<String, Object> startVariables =
                    new java.util.LinkedHashMap<>(
                            variables == null ? Map.of() : variables);
            if (processSequence != null) {
                String scope = null;
                if (processSequence.scopeVariable() != null
                        && startVariables.get(
                                processSequence.scopeVariable())
                                instanceof String scopeText) {
                    scope = scopeText;
                }
                String sequenceValue = sequencePort
                        .nextFormattedValue(tenantId,
                                processSequence.key(), scope);
                startVariables.put(processSequence.variable(),
                        sequenceValue);
                if (businessKey == null) {
                    businessKey = sequenceValue;
                }
            }
            var builder = runtimeService.createProcessInstanceBuilder()
                    .processDefinitionKey(key)
                    .variables(startVariables);
            if (businessKey != null) {
                builder.businessKey(businessKey);
            }
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            ProcessInstance instance = builder.start();
            return new StartResult(instance.getId(),
                    instance.getProcessDefinitionKey(), warnings);
        } catch (RuntimeException e) {
            // Plain language only (wave1b ui-1, sổ tay §2): the raw
            // engine wording (boundary event / errorCode internals)
            // never reaches the API message the UI toasts.
            decisionDmnEnsurer.rollbackPromotions(promoted);
            if (autoDeployFinal != null) {
                deleteDeploymentQuietly(
                        autoDeployFinal.result().deploymentId());
            }
            throw new EngineException(ErrorCodes.START_FAILED, 422,
                    "This process could not be started. Check the"
                            + " model for problems, then try again.");
        } finally {
            Authentication.setAuthenticatedUserId(previousUser);
        }
    }

    private record ProcessSequence(String key, String variable,
                                   String scopeVariable) {
    }

    /**
     * Process Sequence reference from editor content:
     * {@code processProps.sequenceKey} (+ {@code sequenceVariable},
     * {@code sequenceScopeVariable}) or top-level
     * {@code sequenceKey}; XML attribute fallback. Default variable
     * {@code sequenceValue}.
     */
    private ProcessSequence processSequence(
            EngineDefinition definition) {
        var content = definition.content();
        var props = content != null && content.hasNonNull("processProps")
                ? content.get("processProps") : null;
        String key = textOf(props, "sequenceKey");
        if (key == null) {
            key = textOf(content, "sequenceKey");
        }
        String variable = textOf(props, "sequenceVariable");
        String scopeVariable = textOf(props, "sequenceScopeVariable");
        if (key == null && definition.xml() != null) {
            var matcher = java.util.regex.Pattern.compile(
                    "sequenceKey\\s*=\\s*\"([^\"]+)\"")
                    .matcher(definition.xml());
            if (matcher.find()) {
                key = matcher.group(1);
            }
        }
        if (key == null || key.isBlank()) {
            return null;
        }
        if (variable == null || !variable.matches("[A-Za-z_]\\w*")) {
            variable = "sequenceValue";
        }
        if (scopeVariable != null
                && !scopeVariable.matches("[A-Za-z_]\\w*")) {
            scopeVariable = null;
        }
        return new ProcessSequence(key.trim(), variable, scopeVariable);
    }

    private ProcessSequence processSequenceFromXml(String xml) {
        if (xml == null) {
            return null;
        }
        String key = xmlAttr(xml, "sequenceKey");
        if (key == null || key.isBlank()) {
            return null;
        }
        String variable = xmlAttr(xml, "sequenceVariable");
        if (variable == null || !variable.matches("[A-Za-z_]\\w*")) {
            variable = "sequenceValue";
        }
        String scopeVariable = xmlAttr(xml, "sequenceScopeVariable");
        if (scopeVariable != null
                && !scopeVariable.matches("[A-Za-z_]\\w*")) {
            scopeVariable = null;
        }
        return new ProcessSequence(key.trim(), variable, scopeVariable);
    }

    private String xmlAttr(String xml, String name) {
        var matcher = java.util.regex.Pattern.compile(
                name + "\\s*=\\s*\"([^\"]+)\"").matcher(xml);
        return matcher.find() ? matcher.group(1) : null;
    }

    private String textOf(tools.jackson.databind.JsonNode node,
                          String field) {
        if (node == null || !node.hasNonNull(field)
                || !node.get(field).isString()) {
            return null;
        }
        String value = node.get(field).asText().trim();
        return value.isEmpty() ? null : value;
    }

    /**
     * Correlates a BPMN message to the execution of this process instance
     * waiting on it (intermediate message catch / message boundary).
     * Another tenant's process reads as 404; no waiting execution is 409.
     */
    public MessageResult correlateMessage(String tenantId,
                                          String processInstanceId,
                                          String messageName,
                                          Map<String, Object> variables) {
        requireProcess(tenantId, processInstanceId);
        if (messageName == null || messageName.isBlank()) {
            throw new EngineException(ErrorCodes.MESSAGE_NOT_CORRELATED, 400,
                    "messageName is required");
        }
        Execution waiting = runtimeService.createExecutionQuery()
                .processInstanceId(processInstanceId)
                .messageEventSubscriptionName(messageName)
                .singleResult();
        if (waiting == null) {
            throw new EngineException(ErrorCodes.MESSAGE_NOT_CORRELATED, 409,
                    "No execution of process '" + processInstanceId
                            + "' is waiting for message '" + messageName + "'");
        }
        runtimeService.messageEventReceived(messageName, waiting.getId(),
                variables == null ? Map.of() : variables);
        boolean exists = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult() != null;
        return new MessageResult(processInstanceId, messageName, exists);
    }

    /**
     * Completes a BPMN user task or CMMN human task directly (tasks
     * without a form; form tasks normally complete via form submit).
     * Another tenant's task reads as 404.
     */
    public CompleteTaskResult completeTask(String tenantId, String taskId,
                                           Map<String, Object> variables) {
        return completeTask(tenantId, taskId, variables, null);
    }

    /**
     * As above with the completer identity: authority-enforced tasks
     * (srAuthorityEnforce / sr:reference authorityEnforce) check the
     * completer's limit and segregation of duties before completing.
     */
    public CompleteTaskResult completeTask(String tenantId, String taskId,
                                           Map<String, Object> variables,
                                           String completer) {
        return completeTask(tenantId, taskId, variables, completer,
                java.util.Set.of());
    }

    public CompleteTaskResult completeTask(String tenantId, String taskId,
                                           Map<String, Object> variables,
                                           String completer,
                                           java.util.Set<String> groups) {
        Map<String, Object> vars = variables == null ? Map.of() : variables;
        var bpmnTask = taskService.createTaskQuery().taskId(taskId).singleResult();
        if (bpmnTask != null) {
            requireTaskTenant(tenantId, bpmnTask.getTenantId(), taskId);
            // The BPMN task service also sees CMMN tasks (shared table).
            boolean cmmn = bpmnTask.getScopeDefinitionId() != null
                    && bpmnTask.getProcessDefinitionId() == null;
            enforceAbacComplete(tenantId, bpmnTask, cmmn, completer, groups);
            authorityPort.enforceComplete(tenantId, bpmnTask, cmmn,
                    completer, vars);
            completeAs(completer, () -> {
                if (cmmn) {
                    cmmnTaskService.complete(taskId, vars);
                } else {
                    taskService.complete(taskId, vars);
                }
            });
            return new CompleteTaskResult(taskId, true);
        }
        var cmmnTask = cmmnTaskService.createTaskQuery().taskId(taskId).singleResult();
        if (cmmnTask != null) {
            requireTaskTenant(tenantId, cmmnTask.getTenantId(), taskId);
            enforceAbacComplete(tenantId, cmmnTask, true, completer, groups);
            authorityPort.enforceComplete(tenantId, cmmnTask, true,
                    completer, vars);
            completeAs(completer,
                    () -> cmmnTaskService.complete(taskId, vars));
            return new CompleteTaskResult(taskId, true);
        }
        // Already finished is not "not found": history distinguishes a
        // completed/terminated task (409, say so) from a task that never
        // existed in this tenant (404).
        var historic = historyService.createHistoricTaskInstanceQuery()
                .taskId(taskId).singleResult();
        if (historic == null) {
            historic = cmmnHistoryService.createHistoricTaskInstanceQuery()
                    .taskId(taskId).singleResult();
        }
        if (historic != null && historic.getEndTime() != null) {
            requireTaskTenant(tenantId, historic.getTenantId(), taskId);
            throw new EngineException(ErrorCodes.TASK_NOT_FOUND, 409,
                    "Task '" + taskId + "' is already completed");
        }
        throw new EngineException(ErrorCodes.TASK_NOT_FOUND, 404,
                "No task '" + taskId + "' in this tenant");
    }

    /** Runs a task completion as the real completer for audit/history. */
    private void completeAs(String completer, Runnable completion) {
        String previousUser = Authentication.getAuthenticatedUserId();
        if (completer != null && !completer.isBlank()) {
            Authentication.setAuthenticatedUserId(completer);
        }
        try {
            completion.run();
        } finally {
            Authentication.setAuthenticatedUserId(previousUser);
        }
    }

    private void enforceAbacComplete(String tenantId,
                                     org.flowable.task.api.Task task,
                                     boolean cmmn, String completer,
                                     java.util.Set<String> groups) {
        var resource = abacPort.forTask(tenantId, task, cmmn);
        if (!resource.policyKeys().isEmpty()) {
            abacPort.enforce(tenantId, completer,
                    groups == null ? java.util.Set.of() : groups,
                    resource.policyKeys(), "complete", resource);
        }
    }

    private void requireTaskTenant(String tenantId, String taskTenantId,
                                   String taskId) {
        String engineTenant = EngineTenant.engineTenantId(tenantId);
        // CMMN deploys under the explicit "default" tenant while BPMN uses
        // a blank engine tenant; both read as the default tenant.
        boolean matches = engineTenant == null
                ? EngineTenant.isDefault(taskTenantId)
                : engineTenant.equals(taskTenantId);
        if (!matches) {
            throw new EngineException(ErrorCodes.TASK_NOT_FOUND, 404,
                    "No task '" + taskId + "' in this tenant");
        }
    }

    /**
     * Ad-hoc runtime: the OSS engine runs ad-hoc subprocesses for real
     * but does not start their inner activities on its own — enabled
     * activities are executed on demand and the subprocess completes
     * explicitly (or via its completion condition). Another tenant's
     * process instance reads as 404.
     */
    public AdhocView adhocView(String tenantId, String processInstanceId) {
        requireProcess(tenantId, processInstanceId);
        return adhocSnapshot(processInstanceId);
    }

    /** Executes one enabled activity inside a running ad-hoc subprocess. */
    public AdhocView executeAdhocActivity(String tenantId, String processInstanceId,
                                          String executionId, String activityId) {
        requireProcess(tenantId, processInstanceId);
        if (activityId == null || activityId.isBlank()) {
            throw new EngineException(ErrorCodes.ADHOC_ACTIVITY_INVALID, 400,
                    "activityId is required");
        }
        String adhocExecutionId = requireAdhocExecution(
                processInstanceId, executionId);
        List<String> enabled = runtimeService
                .getEnabledActivitiesFromAdhocSubProcess(adhocExecutionId)
                .stream().map(activity -> activity.getId()).toList();
        if (!enabled.contains(activityId)) {
            throw new EngineException(ErrorCodes.ADHOC_ACTIVITY_INVALID, 409,
                    "Activity '" + activityId + "' is not enabled in ad-hoc "
                            + "execution '" + adhocExecutionId
                            + "'; enabled activities: " + enabled);
        }
        try {
            runtimeService.executeActivityInAdhocSubProcess(
                    adhocExecutionId, activityId);
        } catch (RuntimeException e) {
            throw new EngineException(ErrorCodes.ADHOC_ACTIVITY_INVALID, 409,
                    "Ad-hoc activity '" + activityId + "' could not be "
                            + "executed: " + e.getMessage());
        }
        return adhocSnapshot(processInstanceId);
    }

    /** Completes a running ad-hoc subprocess (children must be done). */
    public AdhocView completeAdhoc(String tenantId, String processInstanceId,
                                   String executionId) {
        requireProcess(tenantId, processInstanceId);
        String adhocExecutionId = requireAdhocExecution(
                processInstanceId, executionId);
        try {
            runtimeService.completeAdhocSubProcess(adhocExecutionId);
        } catch (RuntimeException e) {
            throw new EngineException(ErrorCodes.ADHOC_ACTIVITY_INVALID, 409,
                    "Ad-hoc subprocess '" + adhocExecutionId
                            + "' could not be completed: " + e.getMessage());
        }
        return adhocSnapshot(processInstanceId);
    }

    private AdhocView adhocSnapshot(String processInstanceId) {
        boolean exists = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult() != null;
        if (!exists) {
            return new AdhocView(processInstanceId, false, List.of());
        }
        List<AdhocExecutionView> executions = runtimeService
                .getAdhocSubProcessExecutions(processInstanceId).stream()
                .map(execution -> new AdhocExecutionView(execution.getId(),
                        execution.getActivityId(),
                        runtimeService
                                .getEnabledActivitiesFromAdhocSubProcess(
                                        execution.getId())
                                .stream().map(activity -> activity.getId())
                                .toList()))
                .toList();
        return new AdhocView(processInstanceId, true, executions);
    }

    private String requireAdhocExecution(String processInstanceId,
                                         String executionId) {
        var executions = runtimeService
                .getAdhocSubProcessExecutions(processInstanceId);
        if (executionId != null && !executionId.isBlank()) {
            return executions.stream()
                    .filter(e -> executionId.equals(e.getId()))
                    .map(e -> e.getId())
                    .findFirst()
                    .orElseThrow(() -> new EngineException(
                            ErrorCodes.ADHOC_NOT_FOUND, 404,
                            "No ad-hoc execution '" + executionId
                                    + "' in process '" + processInstanceId + "'"));
        }
        if (executions.size() != 1) {
            throw new EngineException(ErrorCodes.ADHOC_NOT_FOUND,
                    executions.isEmpty() ? 404 : 400,
                    executions.isEmpty()
                            ? "Process '" + processInstanceId
                                    + "' has no running ad-hoc subprocess"
                            : "Process '" + processInstanceId + "' has "
                                    + executions.size()
                                    + " ad-hoc executions; executionId is required");
        }
        return executions.get(0).getId();
    }

    private void requireProcess(String tenantId, String processInstanceId) {
        var query = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId);
        String engineTenant = EngineTenant.engineTenantId(tenantId);
        if (engineTenant == null) {
            query.processInstanceWithoutTenantId();
        } else {
            query.processInstanceTenantId(engineTenant);
        }
        if (query.singleResult() == null) {
            throw new EngineException(ErrorCodes.PROCESS_NOT_FOUND, 404,
                    "No process instance '" + processInstanceId
                            + "' in this tenant");
        }
    }

    private String deployedXml(ProcessDefinition deployed,
                               String fallback) {
        try (var stream = repositoryService.getResourceAsStream(
                deployed.getDeploymentId(),
                deployed.getResourceName())) {
            return stream == null ? fallback
                    : new String(stream.readAllBytes(),
                            java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return fallback;
        }
    }

    /** Undo a just-created deployment after ensure failure. */
    private void deleteDeploymentQuietly(String deploymentId) {
        if (deploymentId == null) {
            return;
        }
        try {
            repositoryService.deleteDeployment(deploymentId, true);
        } catch (RuntimeException e) {
            // Best-effort: never mask the original error, but a
            // failed rollback must be observable (IDREF54).
            LOG.warn("BPMN rollback could not delete deployment "
                    + "{}: {}", deploymentId, e.getMessage());
        }
    }

    private ProcessDefinition latestDeployed(String tenantId, String key) {
        var query = repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .latestVersion();
        String engineTenant = EngineTenant.engineTenantId(tenantId);
        if (engineTenant == null) {
            query.processDefinitionWithoutTenantId();
        } else {
            query.processDefinitionTenantId(engineTenant);
        }
        return query.singleResult();
    }

    /**
     * Deploy gate for elements with no compile: business rule task
     * (needs Drools) blocks deploy clearly. Multiple event, complex
     * gateway, choreography and conversation compile at deploy (see
     * the compilers), so they only block here when the saved graph
     * carries them but the saved XML does not contain the node —
     * deploying the XML would silently drop the modeled element.
     * Quét cả content graph lẫn XML (definition lưu chỉ có XML qua
     * API); shape conversation không compilable do
     * ConversationCompiler chặn với lý do chi tiết.
     */
    private void requireDeployable(EngineDefinition definition) {
        List<String> blocked = new ArrayList<>();
        List<String> missingFromXml = new ArrayList<>();
        var content = definition.content();
        if (content != null && content.hasNonNull("nodes")
                && content.get("nodes").isArray()) {
            for (var node : content.get("nodes")) {
                String type = node.hasNonNull("type")
                        ? node.get("type").asText("") : "";
                String normalized = type.substring(type.lastIndexOf(':') + 1)
                        .toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
                String id = node.hasNonNull("id")
                        ? node.get("id").asText("") : "?";
                boolean decisionServiceTask = node.hasNonNull("props")
                        && (node.get("props").hasNonNull("decisionServiceKey")
                                // MRR-307/IDREF41: decisionKey
                                // businessRuleTask compiles to a
                                // DMN serviceTask that runs.
                                || node.get("props")
                                        .hasNonNull("decisionKey")
                                || node.get("props")
                                        .hasNonNull("decisionRef")
                                || node.get("props")
                                        .hasNonNull("implementation")
                                || node.get("props").hasNonNull(
                                        "decisionTableReferenceKey"));
                if (BpmnValidator.MODELING_ONLY_TYPES.contains(normalized)
                        || (BpmnValidator.ENGINE_UNSUPPORTED_TYPES
                                .contains(normalized)
                                && !decisionServiceTask)) {
                    blocked.add(type + " '" + id + "'");
                } else if (BpmnValidator.COMPILABLE_TYPES.contains(normalized)
                        && definition.xml() != null
                        && !definition.xml().contains("id=\"" + id + "\"")) {
                    missingFromXml.add(type + " '" + id + "'");
                }
            }
        }
        if (blocked.isEmpty() && definition.xml() != null
                && modelTypeTaskCompiler.hasBareBusinessRuleTask(
                        definition.xml())) {
            // Bare businessRuleTask with no governing decision
            // reference and no delegate kind: validation names
            // it too; this gate is the backstop. Judged by the
            // shared extractor (MRR-336 / IDREF56 reopen) —
            // decisionRef-only, implementation-only, editor
            // field/sr and delegate shapes compile to a DMN /
            // delegate serviceTask and deploy (MRR-307/308).
            blocked.add("businessRuleTask");
        }
        if (!blocked.isEmpty()) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "BPMN deploy blocked for '" + definition.key()
                            + "': modeling-only/engine-unsupported elements "
                            + blocked + " are not executed by the engine; "
                            + "remove or replace them before deploying");
        }
        if (!missingFromXml.isEmpty()) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "BPMN deploy blocked for '" + definition.key()
                            + "': graph elements " + missingFromXml
                            + " are not present in the saved XML, so "
                            + "deploying would silently drop them; "
                            + "regenerate/save the XML from the editor");
        }
    }

    private String requireXml(EngineDefinition definition) {
        if (definition.xml() == null || definition.xml().isBlank()) {
            throw new EngineException(ErrorCodes.XML_MISSING, 400,
                    "Definition '" + definition.key() + "' has no XML to deploy");
        }
        return definition.xml();
    }
}
