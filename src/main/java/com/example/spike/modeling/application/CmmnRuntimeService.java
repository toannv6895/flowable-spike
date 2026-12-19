package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.history.application.HistoryLevelConfigService;
import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.design.application.SequenceService;
import com.example.spike.security.abac.AbacResourceService;
import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.DynamicCmmnService;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.repository.CmmnDeployment;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.api.runtime.PlanItemDefinitionType;
import org.flowable.cmmn.api.runtime.PlanItemInstance;
import org.flowable.cmmn.api.runtime.PlanItemInstanceState;
import org.flowable.cmmn.model.CmmnModel;
import org.flowable.cmmn.model.PlanItemDefinition;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * Deploys saved CMMN XML into the Flowable CMMN engine, starts case
 * instances, and exposes the case runtime the Work surface needs: a case
 * view (info, variables, plan items, triggerable user events, available
 * discretionary items), triggering a user event listener, and planning a
 * discretionary item (enable + start, so it becomes a real plan item
 * instance). Deploy always publishes the latest saved XML as a new engine
 * version; start deploys first only when the key is not deployed yet in
 * the caller's tenant. Cases deploy/start under the explicit engine
 * tenant (including {@code default}) so event-registry subscriptions
 * match channel publishes; legacy blank-tenant cases stay readable in
 * the default tenant, and another tenant's case reads as 404.
 *
 * <p>The OSS converter ignores planningTable, so deploy compiles
 * discretionary items to manual-activation plan items
 * ({@link DiscretionaryItemCompiler}) and they wait as real instances
 * until planned. Which definitions are discretionary (and their parent
 * stage) is read from the saved editor graph
 * ({@code props.discretionary}) of the case definition key in the
 * caller's tenant; for a deployment made before that compilation (no
 * live instance) the view synthesises an available entry and planning
 * falls back to injecting the definition's plan item into the parent
 * stage through the engine's dynamic service. Planning enables/starts
 * the instance so the discretionary stage/fragment/task goes active. For a
 * case with no modeling definition (e.g. the Work sample), available
 * non-listener plan items are reported as discretionary — a
 * manual-activation item would also show up there (known partial).
 */
// Explicit bean name: the default would clash with Flowable's own
// cmmnRuntimeService bean from CmmnEngineServicesAutoConfiguration.
@Service("modelingCmmnRuntimeService")
public class CmmnRuntimeService {

    public record DeployResult(String deploymentId, String key, int version,
                               List<String> warnings) {
    }

    public record StartResult(String caseInstanceId, String caseDefinitionKey,
                              List<String> warnings,
                              String sequenceValue, String businessKey) {
    }

    /** One plan item instance; stage fields name its parent stage when known. */
    public record PlanItemView(String id, String elementId, String definitionId,
                               String name, String type, String state,
                               String stageInstanceId, String stageDefinitionId,
                               String stageName, boolean discretionary,
                               String lifecycleTransition,
                               String lifecyclePreset) {
    }

    /** Case runtime snapshot returned by the view and by both actions. */
    public record CaseView(String caseInstanceId, String caseDefinitionId,
                           String caseDefinitionKey, String caseDefinitionName,
                           Integer caseDefinitionVersion, String name, String state,
                           String businessKey, String businessStatus, String tenantId,
                           String startTime, String startedBy, boolean completable,
                           Map<String, Object> variables,
                           List<PlanItemView> planItems,
                           List<PlanItemView> userEvents,
                           List<PlanItemView> discretionaryItems,
                           List<String> warnings) {
    }

    private final ModelingDefinitionService definitionService;
    private final CmmnRepositoryService cmmnRepositoryService;
    // Fully qualified: this class shares the Flowable service's simple name.
    private final org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService;
    private final DynamicCmmnService dynamicCmmnService;
    private final DiscretionaryItemCompiler discretionaryItemCompiler;
    private final CaseFileCompiler caseFileCompiler;
    private final SecurityPolicyService securityPolicyService;
    private final CmmnConditionEvaluator conditionEvaluator;
    private final CaseRoleEnforcer caseRoleEnforcer;
    private final GenericEventListenerRegistrar eventListenerRegistrar;
    private final HttpTaskCompiler httpTaskCompiler;
    private final ModelTypeTaskCompiler modelTypeTaskCompiler;
    private final ModelingValidationService validationService;
    private final SequenceService sequenceService;
    private final AbacResourceService abacResources;
    private final HistoryLevelConfigService historyLevels;

    public CmmnRuntimeService(ModelingDefinitionService definitionService,
                              CmmnRepositoryService cmmnRepositoryService,
                              org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService,
                              DynamicCmmnService dynamicCmmnService,
                              DiscretionaryItemCompiler discretionaryItemCompiler,
                              CaseFileCompiler caseFileCompiler,
                              SecurityPolicyService securityPolicyService,
                              CmmnConditionEvaluator conditionEvaluator,
                              CaseRoleEnforcer caseRoleEnforcer,
                              GenericEventListenerRegistrar eventListenerRegistrar,
                              HttpTaskCompiler httpTaskCompiler,
                              ModelTypeTaskCompiler modelTypeTaskCompiler,
                              ModelingValidationService validationService,
                              SequenceService sequenceService,
                              AbacResourceService abacResources,
                              HistoryLevelConfigService historyLevels) {
        this.definitionService = definitionService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.dynamicCmmnService = dynamicCmmnService;
        this.discretionaryItemCompiler = discretionaryItemCompiler;
        this.caseFileCompiler = caseFileCompiler;
        this.securityPolicyService = securityPolicyService;
        this.conditionEvaluator = conditionEvaluator;
        this.caseRoleEnforcer = caseRoleEnforcer;
        this.eventListenerRegistrar = eventListenerRegistrar;
        this.httpTaskCompiler = httpTaskCompiler;
        this.modelTypeTaskCompiler = modelTypeTaskCompiler;
        this.validationService = validationService;
        this.sequenceService = sequenceService;
        this.abacResources = abacResources;
        this.historyLevels = historyLevels;
    }

    public DeployResult deploy(String tenantId, String key) {
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.CMMN, key);
        validationService.requireAssignmentDeployable(tenantId, definition);
        String xml = requireXml(definition);
        // OMG case file is not run by the OSS CMMN engine: compile
        // items to case variables + variable-listener sentries +
        // multiplicity enforcer (or block clearly for delete
        // transitions with no listener equivalent).
        try {
            // Per-model history level [docs]: overlay the configured
            // level as the engine historyLevel extension element.
            String compiled = historyLevels.applyToXml(tenantId,
                    HistoryConstants.KIND_CMMN, key,
                    modelTypeTaskCompiler.compile(httpTaskCompiler
                            .compile(discretionaryItemCompiler.compile(
                                    caseFileCompiler.compile(xml)))));
            var builder = cmmnRepositoryService.createDeployment()
                    .name(key)
                    .addString(key + ".cmmn", compiled);
            // Explicit engine tenant (incl. "default"): event-registry
            // subscriptions are tenant-scoped and channels publish
            // under the named tenant, so a blank-tenant case would
            // never receive a generic event listener delivery.
            builder.tenantId(effectiveTenant(tenantId));
            CmmnDeployment deployment = builder.deploy();
            CaseDefinition deployed = cmmnRepositoryService.createCaseDefinitionQuery()
                    .deploymentId(deployment.getId())
                    .caseDefinitionKey(key)
                    .singleResult();
            int version = deployed == null ? definition.version() : deployed.getVersion();
            // Generic event listeners only fire when their event/channel
            // are registered in the Event Registry; ensure that here
            // and warn (not fail) when a piece is still missing.
            List<String> warnings = eventListenerRegistrar
                    .ensureRegistered(tenantId, definition);
            return new DeployResult(deployment.getId(), key, version,
                    warnings);
        } catch (ModelingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "CMMN deploy failed for '" + key + "': " + e.getMessage());
        }
    }

    public StartResult start(String tenantId, String key, Map<String, Object> variables) {
        return start(tenantId, key, variables, Set.of());
    }

    /**
     * Starts a case, enforcing any {@code securityPolicyKey} referenced
     * by the case model against the caller's declared groups (403 when
     * a defined policy does not allow them; a missing policy definition
     * warns in the result and does not block, partial).
     */
    public StartResult start(String tenantId, String key, Map<String, Object> variables,
                             Set<String> callerGroups) {
        return start(tenantId, key, variables, callerGroups, null);
    }

    /**
     * As {@link #start(String, String, Map, Set)}, plus the caller becomes
     * the case initiator: the {@code initiator} variable (assigneeType=
     * initiator routing reads it) and the variable named by
     * {@code caseProps.initiator} in the editor content, when configured.
     * Explicit start variables win over the caller identity.
     */
    public StartResult start(String tenantId, String key, Map<String, Object> variables,
                             Set<String> callerGroups, String callerUserId) {
        // 404 for another tenant's (or a missing) definition before touching the engine.
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.CMMN, key);
        List<String> warnings = new ArrayList<>(
                securityPolicyService.enforce(tenantId, callerUserId, callerGroups,
                        SecurityPolicyKeys.all(definition), "case start"));
        // Case sequence [observed casesequence]: fail closed before
        // any deploy side effect when the referenced sequence has no
        // definition; the value itself is allocated below.
        CaseSequence caseSequence = caseSequence(definition);
        if (caseSequence != null) {
            sequenceService.requireDefined(tenantId, caseSequence.key());
        }
        if (latestDeployed(tenantId, key) == null) {
            warnings.addAll(deploy(tenantId, key).warnings());
        } else {
            warnings.addAll(eventListenerRegistrar
                    .ensureRegistered(tenantId, definition));
        }
        try {
            Map<String, Object> startVariables = new LinkedHashMap<>(
                    variables == null ? Map.of() : variables);
            // Approval entry criteria read ${outcome == ...} before the
            // approval task completes; seed it so the engine can evaluate
            // the sentry at case start instead of failing on an unknown
            // variable. The form submission overwrites it on completion.
            if (definition.content() != null
                    && definition.content().toString().contains("outcome")) {
                startVariables.putIfAbsent("outcome", "");
            }
            if (callerUserId != null && !callerUserId.isBlank()) {
                startVariables.putIfAbsent("initiator", callerUserId);
                String initiatorVariable = initiatorVariable(definition);
                if (initiatorVariable != null) {
                    startVariables.putIfAbsent(initiatorVariable, callerUserId);
                }
            }
            String sequenceValue = null;
            String businessKey = startVariables.get("businessKey")
                    instanceof String text && !text.isBlank()
                    ? text.trim() : null;
            if (caseSequence != null) {
                // Allocate the formatted business number, expose it
                // as the configured variable (observed
                // casesequencevariablename) and as businessKey when
                // the caller did not supply one [own-decision].
                sequenceValue = sequenceService
                        .nextRequired(tenantId, caseSequence.key())
                        .formattedValue();
                startVariables.put(caseSequence.variable(),
                        sequenceValue);
                if (businessKey == null) {
                    businessKey = sequenceValue;
                }
            }
            var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                    .caseDefinitionKey(key)
                    .variables(startVariables);
            if (businessKey != null) {
                builder.businessKey(businessKey);
            }
            builder.tenantId(effectiveTenant(tenantId));
            CaseInstance instance = builder.start();
            return new StartResult(instance.getId(),
                    instance.getCaseDefinitionKey(), warnings,
                    sequenceValue, instance.getBusinessKey());
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.START_FAILED, 422,
                    "Case start failed for '" + key + "': " + e.getMessage());
        }
    }

    /** Runtime snapshot of one case in the caller's tenant; 404 otherwise. */
    public CaseView caseView(String tenantId, String caseInstanceId) {
        return caseView(tenantId, caseInstanceId, List.of());
    }

    private CaseView caseView(String tenantId, String caseInstanceId,
                              List<String> actionWarnings) {
        CaseInstance instance = requireCase(tenantId, caseInstanceId);
        List<PlanItemInstance> items = planItems(caseInstanceId);
        Map<String, GraphNode> discretionaryNodes =
                discretionaryNodes(tenantId, instance);
        List<PlanItemView> planItems = planItemViews(instance, items,
                discretionaryNodes);
        List<PlanItemView> userEvents = planItems.stream()
                .filter(item -> "userEventListener".equals(item.type()))
                .filter(item -> PlanItemInstanceState.AVAILABLE.equals(item.state()))
                .toList();
        List<PlanItemView> discretionaryItems = new ArrayList<>(planItems.stream()
                .filter(PlanItemView::discretionary)
                .filter(item -> PlanItemInstanceState.AVAILABLE.equals(item.state())
                        || PlanItemInstanceState.ENABLED.equals(item.state()))
                .toList());
        if (discretionaryNodes != null) {
            discretionaryItems.addAll(
                    availableDiscretionary(instance, items, discretionaryNodes));
        }
        List<String> warnings = new ArrayList<>(actionWarnings);
        discretionaryItems = applicableOnly(caseInstanceId, discretionaryItems,
                discretionaryNodes, warnings);
        return new CaseView(instance.getId(), instance.getCaseDefinitionId(),
                instance.getCaseDefinitionKey(), instance.getCaseDefinitionName(),
                instance.getCaseDefinitionVersion(), instance.getName(),
                instance.getState(), instance.getBusinessKey(),
                instance.getBusinessStatus(),
                instance.getTenantId() == null || instance.getTenantId().isBlank()
                        ? tenantId : instance.getTenantId(),
                iso(instance.getStartTime()), instance.getStartUserId(),
                instance.isCompletable(),
                jsonVariables(cmmnRuntimeService.getVariables(caseInstanceId)),
                planItems, userEvents, discretionaryItems, warnings);
    }

    /** Abandon/terminate a case in the caller's tenant; 404 otherwise. */
    public Map<String, Object> terminateCase(String tenantId,
                                             String caseInstanceId) {
        CaseInstance instance = requireCase(tenantId, caseInstanceId);
        cmmnRuntimeService.terminateCaseInstance(instance.getId());
        return Map.of("caseInstanceId", instance.getId(),
                "terminated", true);
    }

    /**
     * Triggers an available user event listener by plan-item definition id
     * and returns the refreshed view. Unknown definition 404; known but not
     * a user event, or not currently available (already occurred, stage not
     * active yet), 409.
     */
    public CaseView triggerUserEvent(String tenantId, String caseInstanceId,
                                     String planItemDefinitionId) {
        return triggerUserEvent(tenantId, caseInstanceId,
                planItemDefinitionId, Set.of());
    }

    public CaseView triggerUserEvent(String tenantId, String caseInstanceId,
                                     String planItemDefinitionId,
                                     Set<String> callerGroups) {
        return triggerUserEvent(tenantId, caseInstanceId, planItemDefinitionId,
                callerGroups, null);
    }

    public CaseView triggerUserEvent(String tenantId, String caseInstanceId,
                                     String planItemDefinitionId,
                                     Set<String> callerGroups, String callerUserId) {
        CaseInstance instance = requireCase(tenantId, caseInstanceId);
        List<String> warnings = enforcePolicy(tenantId, instance,
                planItemDefinitionId, callerGroups, callerUserId,
                "user event trigger");
        String definitionId = requireDefinitionId(planItemDefinitionId);
        List<PlanItemInstance> matches = matches(caseInstanceId, definitionId);
        if (matches.isEmpty() && !definitionKnown(instance, definitionId)) {
            throw planItemNotFound(caseInstanceId, definitionId);
        }
        if (!matches.isEmpty() && matches.stream().noneMatch(item ->
                PlanItemDefinitionType.USER_EVENT_LISTENER
                        .equals(item.getPlanItemDefinitionType()))) {
            throw new ModelingException(ErrorCodes.PLAN_ITEM_NOT_TRIGGERABLE, 409,
                    "Plan item '" + definitionId + "' in case '" + caseInstanceId
                            + "' is not a user event listener");
        }
        PlanItemInstance available = matches.stream()
                .filter(item -> PlanItemInstanceState.AVAILABLE.equals(item.getState()))
                .findFirst()
                .orElseThrow(() -> notAvailable(caseInstanceId, definitionId, matches,
                        "triggered"));
        try {
            cmmnRuntimeService.completeUserEventListenerInstance(available.getId());
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.PLAN_ITEM_NOT_TRIGGERABLE, 409,
                    "User event '" + definitionId + "' in case '" + caseInstanceId
                            + "' could not be triggered: " + e.getMessage());
        }
        return caseView(tenantId, caseInstanceId, warnings);
    }

    /**
     * Plans an available discretionary item by plan-item definition id:
     * enables it and, when it lands in the enabled state, starts it, so the
     * discretionary stage/fragment/task becomes a real active plan item.
     * Returns the refreshed view. Unknown definition 404; known but not
     * discretionary or not currently available 409.
     */
    public CaseView planDiscretionary(String tenantId, String caseInstanceId,
                                      String planItemDefinitionId) {
        return planDiscretionary(tenantId, caseInstanceId,
                planItemDefinitionId, Set.of());
    }

    public CaseView planDiscretionary(String tenantId, String caseInstanceId,
                                      String planItemDefinitionId,
                                      Set<String> callerGroups) {
        return planDiscretionary(tenantId, caseInstanceId, planItemDefinitionId,
                callerGroups, null);
    }

    public CaseView planDiscretionary(String tenantId, String caseInstanceId,
                                      String planItemDefinitionId,
                                      Set<String> callerGroups, String callerUserId) {
        CaseInstance instance = requireCase(tenantId, caseInstanceId);
        List<String> warnings = enforcePolicy(tenantId, instance,
                planItemDefinitionId, callerGroups, callerUserId,
                "discretionary planning");
        String definitionId = requireDefinitionId(planItemDefinitionId);
        List<PlanItemInstance> matches = matches(caseInstanceId, definitionId);
        if (matches.isEmpty() && !definitionKnown(instance, definitionId)) {
            throw planItemNotFound(caseInstanceId, definitionId);
        }
        Map<String, GraphNode> discretionaryNodes =
                discretionaryNodes(tenantId, instance);
        boolean discretionary = discretionaryNodes == null
                ? matches.stream().anyMatch(item -> isFallbackDiscretionary(item))
                : discretionaryNodes.get(definitionId) != null
                        && discretionaryNodes.get(definitionId).discretionary();
        if (!discretionary) {
            throw new ModelingException(ErrorCodes.PLAN_ITEM_NOT_AVAILABLE, 409,
                    "Plan item '" + definitionId + "' in case '" + caseInstanceId
                            + "' is not a discretionary item");
        }
        // Applicability rule: ignored by the engine, enforced here from
        // the stored graph against the case variables (partial).
        if (discretionaryNodes != null) {
            GraphNode node = discretionaryNodes.get(definitionId);
            if (node != null && node.applicabilityRule() != null) {
                Boolean applicable = conditionEvaluator.evaluate(
                        node.applicabilityRule(),
                        cmmnRuntimeService.getVariables(caseInstanceId));
                if (Boolean.FALSE.equals(applicable)) {
                    throw new ModelingException(
                            ErrorCodes.PLAN_ITEM_NOT_AVAILABLE, 409,
                            "Discretionary item '" + definitionId + "' in case '"
                                    + caseInstanceId + "' is not applicable: "
                                    + "applicability rule '"
                                    + node.applicabilityRule()
                                    + "' is false for the case variables");
                }
                if (applicable == null) {
                    warnings = new ArrayList<>(warnings);
                    warnings.add("Applicability rule '"
                            + node.applicabilityRule() + "' of discretionary "
                            + "item '" + definitionId + "' is outside the "
                            + "supported condition grammar; planning was "
                            + "allowed (partial)");
                }
            }
        }
        PlanItemInstance live = matches.stream()
                .filter(item -> !PlanItemInstanceState.TERMINAL_STATES
                        .contains(item.getState()))
                .findFirst().orElse(null);
        if (live != null && !PlanItemInstanceState.AVAILABLE.equals(live.getState())
                && !PlanItemInstanceState.ENABLED.equals(live.getState())) {
            throw notAvailable(caseInstanceId, definitionId, matches, "planned");
        }
        if (live == null && discretionaryNodes != null) {
            GraphNode node = discretionaryNodes.get(definitionId);
            if (!parentStageActive(node, planItems(caseInstanceId))) {
                throw new ModelingException(ErrorCodes.PLAN_ITEM_NOT_AVAILABLE, 409,
                        "Discretionary item '" + definitionId + "' in case '"
                                + caseInstanceId + "' cannot be planned now: "
                                + "parent stage '" + node.parentId()
                                + "' is not active");
            }
        }
        try {
            PlanItemInstance item = live;
            if (item == null) {
                // No instance yet (planning table items are not
                // instantiated): inject the definition into the parent
                // stage, or the case when there is no active stage parent.
                GraphNode node = discretionaryNodes == null ? null
                        : discretionaryNodes.get(definitionId);
                PlanItemInstance stage = node == null ? null
                        : activeStageInstance(node.parentId(),
                                planItems(caseInstanceId));
                String planItemElementId = planItemElementId(instance, definitionId);
                if (planItemElementId == null) {
                    throw new ModelingException(
                            ErrorCodes.PLAN_ITEM_NOT_AVAILABLE, 409,
                            "Discretionary item '" + definitionId + "' in case '"
                                    + caseInstanceId + "' has no plan item in the "
                                    + "deployed model; redeploy the case definition");
                }
                var builder = dynamicCmmnService
                        .createInjectedPlanItemInstanceBuilder()
                        .caseDefinitionId(instance.getCaseDefinitionId())
                        .elementId(planItemElementId)
                        .name(node == null ? definitionId : node.label());
                item = stage != null && stage.isStage()
                        ? builder.createInStage(stage.getId())
                        : builder.createInCase(caseInstanceId);
            }
            if (item != null
                    && PlanItemInstanceState.AVAILABLE.equals(item.getState())) {
                cmmnRuntimeService.enablePlanItemInstance(item.getId());
                item = refresh(caseInstanceId, item.getId());
            }
            if (item != null
                    && PlanItemInstanceState.ENABLED.equals(item.getState())) {
                cmmnRuntimeService.startPlanItemInstance(item.getId());
            }
        } catch (ModelingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.PLAN_ITEM_NOT_AVAILABLE, 409,
                    "Discretionary item '" + definitionId + "' in case '"
                            + caseInstanceId + "' could not be planned: "
                            + e.getMessage());
        }
        return caseView(tenantId, caseInstanceId, warnings);
    }


    /**
     * Security-policy enforcement for a case action: case-level keys
     * plus the target node's key, from the stored model in this tenant.
     * Cases without a modeling definition have no policy reference.
     */
    private List<String> enforcePolicy(String tenantId, CaseInstance instance,
                                       String planItemDefinitionId,
                                       Set<String> callerGroups, String callerUserId,
                                       String action) {
        String key = instance.getCaseDefinitionKey();
        if (key == null || !definitionService.exists(
                tenantId, ModelingTypes.CMMN, key)) {
            return List.of();
        }
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.CMMN, key);
        List<String> warnings = new ArrayList<>(
                securityPolicyService.enforce(tenantId, callerUserId, callerGroups,
                        SecurityPolicyKeys.forNode(definition,
                                planItemDefinitionId),
                        action,
                        abacResources.forCase(tenantId, instance)));
        // Case roles (authorizedRoleRefs/performerRef -> groups) are
        // ignored by the engine; enforce them here for trigger/plan.
        warnings.addAll(caseRoleEnforcer.enforce(definition,
                planItemDefinitionId, callerGroups, action));
        return warnings;
    }

    /**
     * Applicability filter for the discretionary list: items whose
     * applicability rule evaluates false against the case variables are
     * hidden; unsupported conditions stay visible with a warning.
     */
    private List<PlanItemView> applicableOnly(String caseInstanceId,
            List<PlanItemView> discretionaryItems,
            Map<String, GraphNode> discretionaryNodes, List<String> warnings) {
        if (discretionaryNodes == null) {
            return discretionaryItems;
        }
        Map<String, Object> variables =
                cmmnRuntimeService.getVariables(caseInstanceId);
        List<PlanItemView> result = new ArrayList<>();
        for (PlanItemView item : discretionaryItems) {
            GraphNode node = discretionaryNodes.get(item.definitionId());
            String rule = node == null ? null : node.applicabilityRule();
            if (rule == null) {
                result.add(item);
                continue;
            }
            Boolean applicable = conditionEvaluator.evaluate(rule, variables);
            if (Boolean.FALSE.equals(applicable)) {
                continue;
            }
            if (applicable == null) {
                warnings.add("Applicability rule '" + rule
                        + "' of discretionary item '" + item.definitionId()
                        + "' is outside the supported condition grammar; "
                        + "item stays visible (partial)");
            }
            result.add(item);
        }
        return result;
    }

    private CaseInstance requireCase(String tenantId, String caseInstanceId) {
        CaseInstance instance = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .singleResult();
        // Default tenant also sees legacy blank-tenant cases deployed
        // before explicit-tenant CMMN deploy; other tenants are exact.
        boolean tenantMatches = instance != null
                && (effectiveTenant(tenantId).equals(instance.getTenantId())
                        || (EngineTenant.isDefault(tenantId)
                                && (instance.getTenantId() == null
                                        || instance.getTenantId().isBlank())));
        if (!tenantMatches) {
            throw new ModelingException(ErrorCodes.CASE_NOT_FOUND, 404,
                    "No case instance '" + caseInstanceId + "' in this tenant");
        }
        return instance;
    }

    private List<PlanItemInstance> planItems(String caseInstanceId) {
        return cmmnRuntimeService.createPlanItemInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .includeEnded()
                .list();
    }

    private List<PlanItemInstance> matches(String caseInstanceId, String definitionId) {
        return planItems(caseInstanceId).stream()
                .filter(item -> definitionId.equals(item.getPlanItemDefinitionId()))
                .toList();
    }

    /** True when the deployed CMMN model contains the definition at all. */
    private boolean definitionKnown(CaseInstance instance, String definitionId) {
        try {
            CmmnModel model = cmmnRepositoryService
                    .getCmmnModel(instance.getCaseDefinitionId());
            return model != null && model.findPlanItemDefinition(definitionId) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** One discretionary node of the saved editor graph. */
    private record GraphNode(String id, String type, String label, String parentId,
                             String applicabilityRule, boolean discretionary,
                             String lifecycleTransition, String lifecyclePreset) {
    }

    /**
     * Discretionary nodes from the saved editor graph by definition id, or
     * null when the case has no modeling definition in this tenant
     * (fallback mode).
     */
    private Map<String, GraphNode> discretionaryNodes(String tenantId,
                                                      CaseInstance instance) {
        String key = instance.getCaseDefinitionKey();
        if (key == null || !definitionService.exists(tenantId, ModelingTypes.CMMN, key)) {
            return null;
        }
        JsonNode content = definitionService
                .getRequired(tenantId, ModelingTypes.CMMN, key).content();
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        JsonNode graphNodes = JsonNodes.array(content, "nodes");
        if (graphNodes != null) {
            for (JsonNode node : graphNodes) {
                JsonNode props = node.hasNonNull("props") ? node.get("props") : null;
                boolean discretionary = flag(node, "discretionary")
                        || (props != null && flag(props, "discretionary"));
                String id = JsonNodes.text(node, "id");
                if (id != null) {
                    String parentId = firstNonBlank(
                            propsText(node, "discretionaryParentId"),
                            propsText(node, "parentId"));
                    nodes.put(id, new GraphNode(id, JsonNodes.text(node, "type"),
                            JsonNodes.text(node, "label"), parentId,
                            propsText(node, "applicabilityRule"), discretionary,
                            propsText(node, "lifecycleTransition"),
                            propsText(node, "lifecyclePreset")));
                }
            }
        }
        return nodes;
    }

    /** First non-blank string among fields, flat on the node or under props. */
    private String propsText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = JsonNodes.text(node, field);
            if (value == null && node != null && node.hasNonNull("props")) {
                value = JsonNodes.text(node.get("props"), field);
            }
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /**
     * Synthesised available entries for discretionary definitions with no
     * live instance whose parent stage is active (discretionary items are
     * not instantiated by the engine until planned).
     */
    private List<PlanItemView> availableDiscretionary(CaseInstance instance,
            List<PlanItemInstance> items, Map<String, GraphNode> nodes) {
        Map<String, String> definitionNames = definitionNames(instance);
        List<PlanItemView> result = new ArrayList<>();
        for (GraphNode node : nodes.values()) {
            if (!node.discretionary()) continue;
            boolean live = items.stream().anyMatch(item ->
                    node.id().equals(item.getPlanItemDefinitionId())
                            && !PlanItemInstanceState.TERMINAL_STATES
                                    .contains(item.getState()));
            if (live || !parentStageActive(node, items)) {
                continue;
            }
            PlanItemInstance stage = activeStageInstance(node.parentId(), items);
            result.add(new PlanItemView(null, null, node.id(),
                    firstNonBlank(node.label(), definitionNames.get(node.id())),
                    node.type(), PlanItemInstanceState.AVAILABLE,
                    stage == null ? null : stage.getId(),
                    node.parentId(),
                    stage == null ? null : firstNonBlank(stage.getName(),
                            definitionNames.get(node.parentId())),
                    true, node.lifecycleTransition(),
                    node.lifecyclePreset()));
        }
        return result;
    }

    private boolean parentStageActive(GraphNode node, List<PlanItemInstance> items) {
        return node.parentId() == null
                || activeStageInstance(node.parentId(), items) != null;
    }

    private PlanItemInstance activeStageInstance(String stageDefinitionId,
                                                 List<PlanItemInstance> items) {
        if (stageDefinitionId == null) {
            return null;
        }
        return items.stream()
                .filter(item -> stageDefinitionId.equals(item.getPlanItemDefinitionId()))
                .filter(item -> PlanItemInstanceState.ACTIVE.equals(item.getState()))
                .findFirst().orElse(null);
    }

    /** Model plan-item element id for a definition, or null when none. */
    private String planItemElementId(CaseInstance instance, String definitionId) {
        try {
            CmmnModel model = cmmnRepositoryService
                    .getCmmnModel(instance.getCaseDefinitionId());
            var planItem = model == null ? null
                    : model.findPlanItemByPlanItemDefinitionId(definitionId);
            return planItem == null ? null : planItem.getId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private PlanItemInstance refresh(String caseInstanceId, String planItemInstanceId) {
        return planItems(caseInstanceId).stream()
                .filter(item -> item.getId().equals(planItemInstanceId))
                .findFirst().orElse(null);
    }

    private boolean flag(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isBoolean() && value.asBoolean();
    }

    /** Fallback discretionary guess: available and not a listener/milestone. */
    private boolean isFallbackDiscretionary(PlanItemInstance item) {
        String type = item.getPlanItemDefinitionType();
        return !PlanItemDefinitionType.USER_EVENT_LISTENER.equals(type)
                && !PlanItemDefinitionType.TIMER_EVENT_LISTENER.equals(type)
                && !"signaleventlistener".equals(type)
                && !"variableeventlistener".equals(type)
                && !"genericeventlistener".equals(type)
                && !PlanItemDefinitionType.MILESTONE.equals(type);
    }

    private List<PlanItemView> planItemViews(CaseInstance instance,
            List<PlanItemInstance> items, Map<String, GraphNode> discretionaryNodes) {
        Map<String, PlanItemInstance> byId = new HashMap<>();
        items.forEach(item -> byId.put(item.getId(), item));
        Map<String, String> definitionNames = definitionNames(instance);
        List<PlanItemView> views = new ArrayList<>();
        for (PlanItemInstance item : items) {
            PlanItemInstance stage = item.getStageInstanceId() == null ? null
                    : byId.get(item.getStageInstanceId());
            GraphNode graphNode = discretionaryNodes == null ? null
                    : discretionaryNodes.get(item.getPlanItemDefinitionId());
            boolean discretionary = discretionaryNodes == null
                    ? PlanItemInstanceState.AVAILABLE.equals(item.getState())
                            && isFallbackDiscretionary(item)
                    : graphNode != null && graphNode.discretionary();
            views.add(new PlanItemView(item.getId(), item.getElementId(),
                    item.getPlanItemDefinitionId(),
                    firstNonBlank(item.getName(),
                            definitionNames.get(item.getPlanItemDefinitionId())),
                    // Graph type wins: a discretionary fragment deploys
                    // compiled as a stage but is a fragment in the model.
                    graphNode != null && graphNode.type() != null
                            ? graphNode.type()
                            : editorType(item.getPlanItemDefinitionType()),
                    item.getState(),
                    item.getStageInstanceId(),
                    stage == null ? null : stage.getPlanItemDefinitionId(),
                    stage == null ? null : firstNonBlank(stage.getName(),
                            definitionNames.get(stage.getPlanItemDefinitionId())),
                    discretionary,
                    graphNode == null ? null : graphNode.lifecycleTransition(),
                    graphNode == null ? null : graphNode.lifecyclePreset()));
        }
        views.sort(Comparator
                .comparing(PlanItemView::definitionId,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(PlanItemView::id,
                        Comparator.nullsLast(Comparator.naturalOrder())));
        return views;
    }

    private Map<String, String> definitionNames(CaseInstance instance) {
        Map<String, String> names = new HashMap<>();
        try {
            CmmnModel model = cmmnRepositoryService
                    .getCmmnModel(instance.getCaseDefinitionId());
            if (model != null && model.getPrimaryCase() != null) {
                for (PlanItemDefinition definition : model.getPrimaryCase()
                        .findPlanItemDefinitionsOfType(PlanItemDefinition.class)) {
                    names.put(definition.getId(), definition.getName());
                }
            }
        } catch (RuntimeException e) {
            // Names are cosmetic; instance names still show without the model.
        }
        return names;
    }

    private String requireDefinitionId(String planItemDefinitionId) {
        if (planItemDefinitionId == null || planItemDefinitionId.isBlank()) {
            throw new ModelingException(ErrorCodes.PLAN_ITEM_DEFINITION_REQUIRED, 400,
                    "planItemDefinitionId is required");
        }
        return planItemDefinitionId.trim();
    }

    private ModelingException planItemNotFound(String caseInstanceId, String definitionId) {
        return new ModelingException(ErrorCodes.PLAN_ITEM_NOT_FOUND, 404,
                "No plan item definition '" + definitionId + "' in case '"
                        + caseInstanceId + "'");
    }

    private ModelingException notAvailable(String caseInstanceId, String definitionId,
            List<PlanItemInstance> matches, String action) {
        String states = matches.isEmpty() ? "no instance yet"
                : String.join(", ", matches.stream()
                        .map(PlanItemInstance::getState).distinct().toList());
        return new ModelingException(ErrorCodes.PLAN_ITEM_NOT_AVAILABLE, 409,
                "Plan item '" + definitionId + "' in case '" + caseInstanceId
                        + "' cannot be " + action + " now (state: " + states + ")");
    }

    /** Variables as JSON-friendly values, sorted by name; others stringified. */
    private Map<String, Object> jsonVariables(Map<String, Object> variables) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (variables != null) {
            new TreeMap<>(variables).forEach((name, value) ->
                    result.put(name, jsonValue(value)));
        }
        return result;
    }

    private Object jsonValue(Object value) {
        if (value == null || value instanceof String || value instanceof Number
                || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), jsonValue(v)));
            return result;
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(this::jsonValue).toList();
        }
        return String.valueOf(value);
    }

    /** Engine type (humantask) -> editor node type (humanTask). */
    private String editorType(String engineType) {
        if (engineType == null) {
            return null;
        }
        return switch (engineType) {
            case "humantask" -> "humanTask";
            case "processtask" -> "processTask";
            case "casetask" -> "caseTask";
            case "casepagetask" -> "casePageTask";
            case "decisiontask" -> "decisionTask";
            case "servicetask" -> "serviceTask";
            case "scripttask" -> "scriptTask";
            case "httptask" -> "httpTask";
            case "usereventlistener" -> "userEventListener";
            case "timereventlistener" -> "timerEvent";
            case "signaleventlistener" -> "signalEventListener";
            case "variableeventlistener" -> "variableEventListener";
            case "genericeventlistener" -> "genericEventListener";
            case "planfragment" -> "planFragment";
            default -> engineType;
        };
    }

    private String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    private String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }

    private CaseDefinition latestDeployed(String tenantId, String key) {
        return cmmnRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey(key)
                .caseDefinitionTenantId(effectiveTenant(tenantId))
                .latestVersion()
                .singleResult();
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? com.example.spike.modeling.domain.ModelingDefaults
                        .DEFAULT_TENANT
                : tenantId;
    }


    private record CaseSequence(String key, String variable) {
    }

    /**
     * Case sequence reference from the editor content: local
     * {@code caseProps.sequenceKey} (+ {@code sequenceVariable}) and
     * the observed demo shape {@code casesequence:{key}} +
     * {@code casesequencevariablename}; XML attributes of the same
     * names are the fallback. Default variable {@code sequenceValue}.
     */
    private CaseSequence caseSequence(ModelingDefinition definition) {
        JsonNode content = definition.content();
        JsonNode caseProps = content != null
                && content.hasNonNull("caseProps")
                ? content.get("caseProps") : null;
        String key = JsonNodes.text(caseProps, "sequenceKey");
        if (key == null) {
            key = referenceKey(caseProps, "casesequence");
        }
        if (key == null) {
            key = referenceKey(caseProps, "caseSequence");
        }
        if (key == null && content != null) {
            key = JsonNodes.text(content, "sequenceKey");
        }
        String variable = firstText(caseProps, "sequenceVariable",
                "casesequencevariablename", "caseSequenceVariableName",
                "sequenceVariableName");
        if (key == null && definition.xml() != null) {
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("(?:sequenceKey|casesequence)"
                            + "\\s*=\\s*\"([^\"]+)\"")
                    .matcher(definition.xml());
            if (matcher.find()) {
                key = matcher.group(1);
            }
            if (variable == null) {
                java.util.regex.Matcher variableMatcher =
                        java.util.regex.Pattern.compile(
                                "(?:casesequencevariablename"
                                        + "|sequenceVariable)"
                                        + "\\s*=\\s*\"([^\"]+)\"")
                                .matcher(definition.xml());
                if (variableMatcher.find()) {
                    variable = variableMatcher.group(1);
                }
            }
        }
        if (key == null || key.isBlank()) {
            return null;
        }
        if (variable == null || !variable.matches("[A-Za-z_]\\w*")) {
            variable = "sequenceValue";
        }
        return new CaseSequence(key.trim(), variable);
    }

    private String referenceKey(JsonNode props, String field) {
        JsonNode node = props == null ? null : props.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isString()) {
            return node.asText().isBlank() ? null : node.asText().trim();
        }
        return JsonNodes.text(node, "key");
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = JsonNodes.text(node, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /** Variable named by caseProps.initiator in the editor content, if valid. */
    private String initiatorVariable(ModelingDefinition definition) {
        JsonNode content = definition.content();
        JsonNode caseProps = content != null && content.hasNonNull("caseProps")
                ? content.get("caseProps") : null;
        String variable = JsonNodes.text(caseProps, "initiator");
        return variable != null && variable.matches("[A-Za-z_]\\w*")
                ? variable : null;
    }

    private String requireXml(ModelingDefinition definition) {
        if (definition.xml() == null || definition.xml().isBlank()) {
            throw new ModelingException(ErrorCodes.XML_MISSING, 400,
                    "Definition '" + definition.key() + "' has no XML to deploy");
        }
        return definition.xml();
    }
}
