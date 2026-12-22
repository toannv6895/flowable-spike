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

import com.example.spike.decisionservice.application.DecisionServiceExecutionService;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.notification.domain.SrReferenceKeys;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.history.application.HistoryLevelConfigService;
import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.design.application.SequenceService;
import com.example.spike.design.domain.DesignException;
import com.example.spike.security.abac.AbacResourceService;
import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingDefaults;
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
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.model.PlanItemDefinition;
import org.flowable.common.engine.impl.identity.Authentication;
import tools.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Deploys saved CMMN XML into the Flowable CMMN engine, starts case
 * instances, and exposes the case runtime the Work surface needs: a case
 * view (info, variables, plan items, triggerable user events, available
 * discretionary items), triggering a user event listener, and planning a
 * discretionary item (enable + start, so it becomes a real plan item
 * instance). Deploy always publishes the latest saved XML as a new engine
 * version and is a deliberate, separate action: start never deploys.
 * Start runs the latest deployed definition, so a saved-but-undeployed
 * draft (even a broken one) cannot change or block runtime; a model that
 * was never deployed fails with 409 telling the caller to deploy first
 * (Flowable docs: Design model versioning is independent of engine
 * definition versioning; starting uses the latest deployed definition). Cases deploy/start under the explicit engine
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

    private static final Logger LOG =
            LoggerFactory.getLogger(CmmnRuntimeService.class);

    public record DeployResult(String deploymentId, String key, int version,
                               List<String> warnings) {
    }

    private static final String SAVED_VERSION_MARKER = "#saved-v";

    /** Per-business-key start locks: check-then-start must be atomic
     *  so two concurrent starts cannot both pass the uniqueness
     *  check and create duplicate cases with one business key. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Object>
            BUSINESS_KEY_LOCKS =
                    new java.util.concurrent.ConcurrentHashMap<>();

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
                               String lifecyclePreset,
                               Integer order, boolean alternate,
                               boolean entered) {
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
                           List<PlanItemView> startableItems,
                           List<String> warnings) {
    }

    private final ModelingDefinitionService definitionService;
    private final CmmnRepositoryService cmmnRepositoryService;
    // Fully qualified: this class shares the Flowable service's simple name.
    private final org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService;
    private final DynamicCmmnService dynamicCmmnService;
    private final CmmnDeployCompiler deployCompiler;
    private final SecurityPolicyService securityPolicyService;
    private final CmmnConditionEvaluator conditionEvaluator;
    private final CaseRoleEnforcer caseRoleEnforcer;
    private final GenericEventListenerRegistrar eventListenerRegistrar;
    private final ReferencedDecisionDmnEnsurer decisionDmnEnsurer;
    private final ModelingValidationService validationService;
    private final SequenceService sequenceService;
    private final AbacResourceService abacResources;
    private final HistoryLevelConfigService historyLevels;
    private final CaseDataContractEnforcer dataContractEnforcer;
    private final CmmnHistoryService cmmnHistoryService;
    private final UnifiedAuditService auditService;
    private final DecisionServiceExecutionService decisionServices;

    @Autowired
    public CmmnRuntimeService(ModelingDefinitionService definitionService,
                              CmmnRepositoryService cmmnRepositoryService,
                              org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService,
                              DynamicCmmnService dynamicCmmnService,
                              CmmnDeployCompiler deployCompiler,
                              SecurityPolicyService securityPolicyService,
                              CmmnConditionEvaluator conditionEvaluator,
                              CaseRoleEnforcer caseRoleEnforcer,
                              GenericEventListenerRegistrar eventListenerRegistrar,
                              ReferencedDecisionDmnEnsurer decisionDmnEnsurer,
                              ModelingValidationService validationService,
                              SequenceService sequenceService,
                              AbacResourceService abacResources,
                              HistoryLevelConfigService historyLevels,
                              CaseDataContractEnforcer dataContractEnforcer,
                              CmmnHistoryService cmmnHistoryService,
                              UnifiedAuditService auditService,
                              DecisionServiceExecutionService decisionServices) {
        this.definitionService = definitionService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.dynamicCmmnService = dynamicCmmnService;
        this.deployCompiler = deployCompiler;
        this.securityPolicyService = securityPolicyService;
        this.conditionEvaluator = conditionEvaluator;
        this.caseRoleEnforcer = caseRoleEnforcer;
        this.eventListenerRegistrar = eventListenerRegistrar;
        this.decisionDmnEnsurer = decisionDmnEnsurer;
        this.validationService = validationService;
        this.sequenceService = sequenceService;
        this.abacResources = abacResources;
        this.historyLevels = historyLevels;
        this.dataContractEnforcer = dataContractEnforcer;
        this.cmmnHistoryService = cmmnHistoryService;
        this.auditService = auditService;
        this.decisionServices = decisionServices;
    }

    /**
     * Compatibility wiring for unit tests that construct the service
     * with the individual compilers (wave-2 root-fix tests): the
     * deploy pipeline is assembled from them, and the audit /
     * decision-service collaborators stay unwired — the tracked DMN
     * ensurer still runs, and a decision-service reference then
     * fails closed in ensureDecisionServicesDeployed instead of
     * silently skipping. Production wiring uses the @Autowired
     * constructor above.
     */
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
                              ReferencedDecisionDmnEnsurer decisionDmnEnsurer,
                              ModelingValidationService validationService,
                              SequenceService sequenceService,
                              AbacResourceService abacResources,
                              HistoryLevelConfigService historyLevels,
                              CaseDataContractEnforcer dataContractEnforcer,
                              CmmnHistoryService cmmnHistoryService) {
        this(definitionService, cmmnRepositoryService, cmmnRuntimeService,
                dynamicCmmnService,
                new CmmnDeployCompiler(caseFileCompiler,
                        discretionaryItemCompiler, httpTaskCompiler,
                        modelTypeTaskCompiler),
                securityPolicyService, conditionEvaluator, caseRoleEnforcer,
                eventListenerRegistrar, decisionDmnEnsurer,
                validationService, sequenceService, abacResources,
                historyLevels, dataContractEnforcer, cmmnHistoryService,
                null, null);
    }

    public DeployResult deploy(String tenantId, String key) {
        // MRR-330 / IDREF58: deploy+ensure atomic per tenant
        // against a concurrent start rollback (see ensurer).
        try (var lock = decisionDmnEnsurer
                .acquireTenantLock(tenantId)) {
            return deployInternal(tenantId, key);
        } catch (ModelingException e) {
            throw e;
        } catch (Exception e) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED,
                    422, "CMMN deploy failed for '" + key + "'");
        }
    }

    private DeployResult deployInternal(String tenantId,
                                        String key) {
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.CMMN, key);
        List<String> validationWarnings = validationService
                .requireDeployable(tenantId, definition);
        String xml = requireXml(definition);
        String deploymentId = null;
        List<String> promoted = new ArrayList<>();
        // OMG case file is not run by the OSS CMMN engine: compile
        // items to case variables + variable-listener sentries +
        // multiplicity enforcer (or block clearly for delete
        // transitions with no listener equivalent).
        try {
            // Per-model history level [docs]: overlay the configured
            // level as the engine historyLevel extension element.
            String compiled = historyLevels.applyToXml(tenantId,
                    HistoryConstants.KIND_CMMN, key,
                    deployCompiler.compile(xml, tenantId));
            // IDREF19 + MRR-316/IDREF49: the engine deploy runs
            // first and the referenced DMN is ensured only
            // after it succeeds — a failed engine deploy
            // promotes no draft (§7.2). Ensure failure deletes
            // the deployment just created (below).
            var builder = cmmnRepositoryService.createDeployment()
                    // Marker of the saved definition version this
                    // deployment carries, so start can tell a stale
                    // deployment from the latest saved model.
                    .name(key + SAVED_VERSION_MARKER + definition.version())
                    .addString(key + ".cmmn", compiled);
            // Explicit engine tenant (incl. "default"): event-registry
            // subscriptions are tenant-scoped and channels publish
            // under the named tenant, so a blank-tenant case would
            // never receive a generic event listener delivery.
            builder.tenantId(effectiveTenant(tenantId));
            CmmnDeployment deployment = builder.deploy();
            deploymentId = deployment.getId();
            // MRR-326 / IDREF54: ensure tracked — an error
            // after ensure (definition query, event listener
            // registrar) rolls the DMN promotion back too.
            promoted.addAll(decisionDmnEnsurer
                    .ensureForXmlTracked(tenantId,
                            definition.xml()));
            // A decision task referencing a decision service runs
            // the DMN models that service packages; publish any
            // that only exist as models (seed service on a fresh
            // stack) so a clean validate means the deployed case
            // can actually start (§7.1). After the engine deploy
            // and the tracked ensure, so a failed deploy promotes
            // no draft (§7.2) and a missing service here deletes
            // the deployment just created (catch below).
            // INT-REV-RUNTIME-2: packaged-DMN promotion is
            // tracked too — a failure after it rolls it back.
            promoted.addAll(ensureDecisionServicesDeployed(
                    tenantId, definition, Map.of(),
                    ErrorCodes.DEPLOY_FAILED, "deploy"));
            CaseDefinition deployed = cmmnRepositoryService.createCaseDefinitionQuery()
                    .deploymentId(deployment.getId())
                    .caseDefinitionKey(key)
                    .singleResult();
            int version = deployed == null ? definition.version() : deployed.getVersion();
            // Generic event listeners only fire when their event/channel
            // are registered in the Event Registry; ensure that here
            // and warn (not fail) when a piece is still missing.
            List<String> warnings = new ArrayList<>(validationWarnings);
            warnings.addAll(eventListenerRegistrar
                    .ensureRegistered(tenantId, definition));
            return new DeployResult(deployment.getId(), key, version,
                    warnings);
        } catch (ModelingException e) {
            decisionDmnEnsurer.rollbackPromotions(promoted);
            deleteDeploymentQuietly(deploymentId);
            throw e;
        } catch (RuntimeException e) {
            decisionDmnEnsurer.rollbackPromotions(promoted);
            deleteDeploymentQuietly(deploymentId);
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "CMMN deploy failed for '" + key + "': "
                            + ModelingErrorMessages.clean(e.getMessage(),
                                    "the model XML could not be deployed; "
                                            + "check the XML and try again"));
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
        Object businessKeyValue = variables == null ? null
                : variables.get("businessKey");
        if (businessKeyValue instanceof String text && !text.isBlank()) {
            Object lock = BUSINESS_KEY_LOCKS.computeIfAbsent(
                    effectiveTenant(tenantId) + "|" + key + "|"
                            + text.trim(), ignored -> new Object());
            synchronized (lock) {
                return startInternal(tenantId, key, variables,
                        callerGroups, callerUserId);
            }
        }
        return startInternal(tenantId, key, variables, callerGroups,
                callerUserId);
    }

    private StartResult startInternal(String tenantId, String key,
            Map<String, Object> variables, Set<String> callerGroups,
            String callerUserId) {
        // MRR-330 / IDREF58: ensure+start+rollback atomic per
        // tenant against a concurrent rollback (see ensurer).
        // Business-key lock is always taken before this one.
        try (var lock = decisionDmnEnsurer
                .acquireTenantLock(tenantId)) {
            return startLocked(tenantId, key, variables,
                    callerGroups, callerUserId);
        } catch (ModelingException | DesignException e) {
            // Design-module fail-closed errors (undefined/exhausted
            // sequence, security policy) keep their errorCode/status:
            // wrapping them as START_FAILED would hide the real cause
            // from the caller (§7.2 reported state = real state).
            throw e;
        } catch (Exception e) {
            throw new ModelingException(ErrorCodes.START_FAILED,
                    422, "Case start failed for '" + key + "'");
        }
    }

    private StartResult startLocked(String tenantId, String key,
            Map<String, Object> variables, Set<String> callerGroups,
            String callerUserId) {
        // 404 for another tenant's (or a missing) definition before touching the engine.
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.CMMN, key);
        // Deploy is deliberate and separate from start: run the latest
        // deployed definition only. A newer saved draft must neither
        // leak into runtime nor block start when it is broken.
        CaseDefinition deployed = latestDeployed(tenantId, key);
        if (deployed == null) {
            throw new ModelingException(ErrorCodes.NOT_DEPLOYED, 409,
                    "Case model '" + key + "' has not been deployed yet; "
                            + "deploy it before starting a case");
        }
        Integer deployedSaved = deployedSavedVersion(deployed);
        boolean draftAhead = deployedSaved != null
                && deployedSaved < definition.version();
        List<String> warnings = new ArrayList<>();
        if (draftAhead) {
            warnings.add("A newer saved draft (v" + definition.version()
                    + ") has not been deployed; the case started on "
                    + "deployed version " + deployed.getVersion());
        }
        // The deployed saved version governs start (policy, sequence,
        // data contract, event listeners): a newer undeployed draft
        // must neither leak its configuration into runtime nor switch
        // the deployed version's controls off (fail-closed).
        ModelingDefinition governing =
                governingDefinition(tenantId, deployed, definition);
        warnings.addAll(securityPolicyService.enforce(tenantId,
                callerUserId, callerGroups,
                SecurityPolicyKeys.all(governing), "case start"));
        // Case sequence [observed casesequence]: fail closed when
        // the referenced sequence has no definition; the value
        // itself is allocated below.
        CaseSequence caseSequence = caseSequence(governing);
        if (caseSequence != null) {
            sequenceService.requireDefined(tenantId, caseSequence.key());
        }
        // Data contract first: no start side effect on violation.
        dataContractEnforcer.enforce(governing, variables);
        warnings.addAll(eventListenerRegistrar
                .ensureRegistered(tenantId, governing));
        requireDecisionReferences(tenantId, governing, variables);
        // Before the engine start command, not inside it: the
        // decision-service delegate's evaluate cannot deploy its
        // packaged DMN mid-command and then see it, so a case
        // deployed before this ensure existed (or whose packaged
        // DMN was undeployed since) would fail its first start
        // despite a clean validate. MRR-316/IDREF49: the tracked
        // ensure promotes the referenced DMN (decision service and
        // direct decision table alike) and a failed start rolls
        // back exactly the promotions it created (§7.2); the
        // fail-closed decision-service ensure inside the try below
        // then only names a service/DMN missing in this tenant
        // before any case is created (wave1b adv-3).
        List<String> promoted = new ArrayList<>(
                decisionDmnEnsurer.ensureForXmlTracked(tenantId,
                        governing.xml(),
                        variables == null ? java.util.Map.of()
                                : variables));
        try {
            promoted.addAll(ensureDecisionServicesDeployed(
                    tenantId, governing,
                    variables == null ? Map.of() : variables,
                    ErrorCodes.START_FAILED, "start"));
            Map<String, Object> startVariables = new LinkedHashMap<>(
                    variables == null ? Map.of() : variables);
            // Sentry if-parts are evaluated at case start, before any
            // task could set the variables they read (e.g. an entry
            // criterion ${approved == true}); seed every referenced
            // variable with a type-appropriate empty value so start
            // does not fail on an unknown property. Explicit start
            // variables win; form/task completion overwrites the seed.
            SentryVariableSeeder.seedMissing(startVariables,
                    governing.content(), deployedXml(deployed));
            if (governing.content() != null
                    && governing.content().toString().contains("outcome")) {
                startVariables.putIfAbsent("outcome", "");
            }
            if (callerUserId != null && !callerUserId.isBlank()) {
                startVariables.putIfAbsent("initiator", callerUserId);
                String initiatorVariable = initiatorVariable(governing);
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
            if (businessKey != null) {
                requireBusinessKeyFree(tenantId, key, businessKey);
            }
            var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                    .caseDefinitionKey(key)
                    .variables(startVariables);
            if (businessKey != null) {
                builder.businessKey(businessKey);
            }
            builder.tenantId(effectiveTenant(tenantId));
            // The caller is the case starter (startedBy), not the
            // anonymous engine identity.
            String previousUser = Authentication.getAuthenticatedUserId();
            if (callerUserId != null && !callerUserId.isBlank()) {
                Authentication.setAuthenticatedUserId(callerUserId);
            }
            CaseInstance instance;
            try {
                instance = builder.start();
            } finally {
                Authentication.setAuthenticatedUserId(previousUser);
            }
            return new StartResult(instance.getId(),
                    instance.getCaseDefinitionKey(), warnings,
                    sequenceValue, instance.getBusinessKey());
        } catch (ModelingException | DesignException e) {
            decisionDmnEnsurer.rollbackPromotions(promoted);
            throw e;
        } catch (RuntimeException e) {
            decisionDmnEnsurer.rollbackPromotions(promoted);
            throw new ModelingException(ErrorCodes.START_FAILED, 422,
                    "This case could not be started: "
                            + startFailureMessage(e, governing));
        }
    }

    /** Undo a just-created deployment after ensure failure. */
    private void deleteDeploymentQuietly(String deploymentId) {
        if (deploymentId == null) {
            return;
        }
        try {
            cmmnRepositoryService.deleteDeployment(deploymentId,
                    true);
        } catch (RuntimeException e) {
            // Best-effort: never mask the original error, but a
            // failed rollback must be observable (IDREF54).
            LOG.warn("CMMN rollback could not delete deployment "
                    + "{}: {}", deploymentId, e.getMessage());
        }
    }

    /** Runtime snapshot of one case in the caller's tenant; 404 otherwise. */
    public CaseView caseView(String tenantId, String caseInstanceId) {
        return caseView(tenantId, caseInstanceId, Set.of());
    }

    /**
     * As {@link #caseView(String, String)}, filtered for the caller:
     * user events and discretionary items the caller's case roles do
     * not allow are hidden, and discretionary items whose applicability
     * rule is false do not appear as available anywhere in the view.
     * A case that already ended returns its historic snapshot with a
     * completed/terminated state instead of 404.
     */
    public CaseView caseView(String tenantId, String caseInstanceId,
                             Set<String> callerGroups) {
        return caseView(tenantId, caseInstanceId, List.of(), callerGroups);
    }

    /**
     * Read view for an identified caller: the case security policy and
     * declared case roles gate the whole snapshot (variables included);
     * access-design alone does not read runtime data of a restricted
     * case. The case starter (participant) always reads their case.
     */
    public CaseView caseView(String tenantId, String caseInstanceId,
                             Set<String> callerGroups, String callerUserId) {
        CaseInstance instance = findCase(tenantId, caseInstanceId);
        if (instance != null) {
            enforceCaseRead(tenantId, instance.getCaseDefinitionId(),
                    instance.getCaseDefinitionKey(),
                    instance.getStartUserId(), callerGroups, callerUserId);
        } else {
            // Ended case: same read gate from its historic definition.
            var historic = cmmnHistoryService
                    .createHistoricCaseInstanceQuery()
                    .caseInstanceId(caseInstanceId).singleResult();
            if (historic != null && historic.getEndTime() != null) {
                enforceCaseRead(tenantId, historic.getCaseDefinitionId(),
                        historic.getCaseDefinitionKey(),
                        historic.getStartUserId(), callerGroups,
                        callerUserId);
            }
        }
        return caseView(tenantId, caseInstanceId, List.of(), callerGroups);
    }

    private void enforceCaseRead(String tenantId, String caseDefinitionId,
                                 String definitionKey,
                                 String startUserId,
                                 Set<String> callerGroups,
                                 String callerUserId) {
        if (callerUserId != null && callerUserId.equals(startUserId)) {
            return;
        }
        // The case's own deployed version governs, not the latest
        // saved draft.
        ModelingDefinition definition = governingForCase(tenantId,
                caseDefinitionId, definitionKey);
        if (definition == null) {
            return;
        }
        securityPolicyService.enforce(tenantId, callerUserId, callerGroups,
                SecurityPolicyKeys.forNode(definition, null), "case view");
        caseRoleEnforcer.enforceCaseAccess(definition, callerGroups,
                "case view");
    }

    private CaseView caseView(String tenantId, String caseInstanceId,
                              List<String> actionWarnings) {
        return caseView(tenantId, caseInstanceId, actionWarnings, Set.of());
    }

    private CaseView caseView(String tenantId, String caseInstanceId,
                              List<String> actionWarnings,
                              Set<String> callerGroups) {
        CaseInstance instance = findCase(tenantId, caseInstanceId);
        if (instance == null) {
            return historicCaseView(tenantId, caseInstanceId,
                    actionWarnings);
        }
        List<PlanItemInstance> items = planItems(caseInstanceId);
        Map<String, GraphNode> discretionaryNodes =
                discretionaryNodes(tenantId, instance);
        List<PlanItemView> planItems = planItemViews(instance, items,
                discretionaryNodes);
        List<PlanItemView> userEvents = planItems.stream()
                .filter(item -> "userEventListener".equals(item.type()))
                .filter(item -> PlanItemInstanceState.AVAILABLE.equals(item.state()))
                .filter(item -> callerCanAct(tenantId, instance,
                        item.definitionId(), callerGroups))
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
        discretionaryItems = discretionaryItems.stream()
                .filter(item -> callerCanAct(tenantId, instance,
                        item.definitionId(), callerGroups))
                .toList();
        // One source of truth: a discretionary item hidden above
        // (applicability false or no case role) must not still show as
        // enabled/available in the plan-item tree.
        java.util.Set<String> visibleDiscretionary = discretionaryItems
                .stream().map(PlanItemView::definitionId)
                .collect(java.util.stream.Collectors.toSet());
        planItems = planItems.stream()
                .filter(item -> !item.discretionary()
                        || visibleDiscretionary.contains(item.definitionId())
                        || PlanItemInstanceState.TERMINAL_STATES
                                .contains(item.state())
                        || PlanItemInstanceState.ACTIVE.equals(item.state()))
                .toList();
        // Manual-activation items waiting in enabled state are startable
        // actions (Work button + POST .../plan-items/start), not open
        // tasks and not discretionary planning.
        List<PlanItemView> startableItems = planItems.stream()
                .filter(item -> PlanItemInstanceState.ENABLED
                        .equals(item.state()))
                .filter(item -> !item.discretionary())
                .filter(item -> !"userEventListener".equals(item.type()))
                .filter(item -> callerCanAct(tenantId, instance,
                        item.definitionId(), callerGroups))
                .toList();
        Map<String, Object> viewVariables = jsonVariables(
                cmmnRuntimeService.getVariables(caseInstanceId));
        return new CaseView(instance.getId(), instance.getCaseDefinitionId(),
                instance.getCaseDefinitionKey(), instance.getCaseDefinitionName(),
                instance.getCaseDefinitionVersion(), instance.getName(),
                instance.getState(), instance.getBusinessKey(),
                instance.getBusinessStatus(),
                instance.getTenantId() == null || instance.getTenantId().isBlank()
                        ? tenantId : instance.getTenantId(),
                iso(instance.getStartTime()),
                startedBy(instance.getStartUserId(), viewVariables),
                instance.isCompletable(),
                viewVariables,
                planItems, userEvents, discretionaryItems, startableItems,
                warnings);
    }

    /**
     * Abandon/terminate a case in the caller's tenant; 404 only when the
     * case never existed there. Terminating an already-ended case is
     * idempotent (200, alreadyTerminated) instead of a false 404 while
     * the case view still reads it from history.
     */
    /** Internal/system terminate (already authorised upstream). */
    public Map<String, Object> terminateCase(String tenantId,
                                             String caseInstanceId) {
        return terminateCase(tenantId, caseInstanceId, null, null, true);
    }

    /**
     * Terminate for an identified caller: the case security policy and
     * declared case roles apply exactly like trigger/plan actions.
     */
    public Map<String, Object> terminateCase(String tenantId,
                                             String caseInstanceId,
                                             Set<String> callerGroups,
                                             String callerUserId) {
        return terminateCase(tenantId, caseInstanceId, callerGroups,
                callerUserId, false);
    }

    private Map<String, Object> terminateCase(String tenantId,
                                              String caseInstanceId,
                                              Set<String> callerGroups,
                                              String callerUserId,
                                              boolean trusted) {
        CaseInstance instance = findCase(tenantId, caseInstanceId);
        if (!trusted && instance != null) {
            enforcePolicy(tenantId, instance, null,
                    callerGroups == null ? Set.of() : callerGroups,
                    callerUserId, "case terminate");
        }
        if (instance == null) {
            // Fail-closed on every verb: an already-ended case goes
            // through the same policy/case-role gate as a live one
            // before its state is reported back.
            if (!trusted) {
                var historic = cmmnHistoryService
                        .createHistoricCaseInstanceQuery()
                        .caseInstanceId(caseInstanceId).singleResult();
                boolean tenantMatches = historic != null
                        && (effectiveTenant(tenantId)
                                .equals(historic.getTenantId())
                                || (EngineTenant.isDefault(tenantId)
                                        && (historic.getTenantId() == null
                                                || historic.getTenantId()
                                                        .isBlank())));
                if (tenantMatches && historic.getEndTime() != null) {
                    ModelingDefinition governing = governingForCase(
                            tenantId, historic.getCaseDefinitionId(),
                            historic.getCaseDefinitionKey());
                    if (governing != null) {
                        Set<String> groups = callerGroups == null
                                ? Set.of() : callerGroups;
                        securityPolicyService.enforce(tenantId,
                                callerUserId, groups,
                                SecurityPolicyKeys.forNode(governing,
                                        null),
                                "case terminate");
                        caseRoleEnforcer.enforceCaseAccess(governing,
                                groups, "case terminate");
                    }
                }
            }
            // Throws 404 when the case never existed in this tenant.
            CaseView ended = historicCaseView(tenantId, caseInstanceId,
                    List.of());
            return Map.of("caseInstanceId", ended.caseInstanceId(),
                    "terminated", true, "alreadyTerminated", true,
                    "state", ended.state());
        }
        cmmnRuntimeService.terminateCaseInstance(instance.getId());
        return Map.of("caseInstanceId", instance.getId(),
                "terminated", true);
    }

    /**
     * Starts an enabled (manual-activation) plan item by definition id
     * and returns the refreshed view. Unknown definition 404; known but
     * not currently enabled (still available behind a sentry, already
     * active/completed) 409 naming the state.
     */
    public CaseView startPlanItem(String tenantId, String caseInstanceId,
                                  String planItemDefinitionId,
                                  Set<String> callerGroups,
                                  String callerUserId) {
        CaseInstance instance = requireCase(tenantId, caseInstanceId);
        List<String> warnings = enforcePolicy(tenantId, instance,
                planItemDefinitionId, callerGroups, callerUserId,
                "plan item start");
        String definitionId = requireDefinitionId(planItemDefinitionId);
        List<PlanItemInstance> matches = matches(caseInstanceId, definitionId);
        if (matches.isEmpty() && !definitionKnown(instance, definitionId)) {
            throw planItemNotFound(caseInstanceId, definitionId);
        }
        PlanItemInstance enabled = matches.stream()
                .filter(item -> PlanItemInstanceState.ENABLED
                        .equals(item.getState()))
                .findFirst()
                .orElseThrow(() -> notAvailable(caseInstanceId, definitionId,
                        matches, "started"));
        try {
            cmmnRuntimeService.startPlanItemInstance(enabled.getId());
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.PLAN_ITEM_NOT_AVAILABLE,
                    409, "Plan item '" + definitionId + "' in case '"
                            + caseInstanceId + "' could not be started: "
                            + ModelingErrorMessages.clean(e.getMessage(),
                                    "it is not startable now"));
        }
        recordCaseAction(tenantId, instance, "planItem", "started",
                definitionId, callerUserId);
        return caseView(tenantId, caseInstanceId, warnings, callerGroups);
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
                    "User event '" + definitionId
                            + "' could not be triggered: "
                            + ModelingErrorMessages.clean(e.getMessage(),
                                    "the case could not continue; check the "
                                            + "model references (form/SLA) "
                                            + "and try again"));
        }
        recordCaseAction(tenantId, instance, "userEvent", "triggered",
                definitionId, callerUserId);
        return caseView(tenantId, caseInstanceId, warnings, callerGroups);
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
                    // Fail-closed: an undecidable rule must not plan the
                    // item unconditionally (validate blocks such rules;
                    // this guards models deployed before that check).
                    throw new ModelingException(
                            ErrorCodes.PLAN_ITEM_NOT_AVAILABLE, 409,
                            "Discretionary item '" + definitionId + "' in case '"
                                    + caseInstanceId + "' cannot be planned: "
                                    + "applicability rule '"
                                    + node.applicabilityRule()
                                    + "' cannot be evaluated");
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
                    "Discretionary item '" + definitionId
                            + "' could not be planned: "
                            + ModelingErrorMessages.clean(e.getMessage(),
                                    "the case could not continue; check the "
                                            + "model references (form/SLA) "
                                            + "and try again"));
        }
        recordCaseAction(tenantId, instance, "discretionary", "planned",
                definitionId, callerUserId);
        return caseView(tenantId, caseInstanceId, warnings, callerGroups);
    }


    /** Scoped audit entry for one user-driven case action, written
     *  once after the action succeeded (trigger/plan/start), so the
     *  audit trail shows who did it, not only case/task lifecycle. */
    private void recordCaseAction(String tenantId, CaseInstance instance,
            String type, String subType, String definitionId,
            String callerUserId) {
        try {
            auditService.recordScoped(UnifiedAuditService.scopedBuilder()
                    .tenantId(effectiveTenant(tenantId))
                    .scopeType(AuditDefaults.SCOPE_CMMN)
                    .scopeId(instance.getId())
                    .subScopeId(definitionId)
                    .scopeDefinitionId(instance.getCaseDefinitionId())
                    .type(type).subType(subType)
                    .content(definitionId)
                    .creatorId(callerUserId)
                    .payload(Map.of("planItemDefinitionId", definitionId)));
        } catch (RuntimeException ignored) {
            // Audit must never roll back a completed case action.
        }
    }

    /**
     * Plain decision keys referenced by decision tasks
     * (INT-REV-RUNTIME-1): an expression reference
     * (${decVar}) is not a literal key — validate exempts it
     * from existence and the engine/delegate resolves it, so
     * the runtime ensure must never look up the literal
     * text. XML references come from the governing extractor
     * (XmlInspector.cmmnExternalReferences), not a regex
     * that also matched vendor metadata.
     */
    static List<String> decisionReferences(ModelingDefinition definition) {
        return resolvedReferences(rawDecisionReferences(definition),
                Map.of());
    }

    /** As above, resolving expression keys against start variables. */
    static List<String> decisionReferences(
            ModelingDefinition definition,
            Map<String, Object> variables) {
        return resolvedReferences(rawDecisionReferences(definition),
                variables);
    }

    private static List<String> rawDecisionReferences(
            ModelingDefinition definition) {
        java.util.LinkedHashSet<String> refs =
                new java.util.LinkedHashSet<>();
        JsonNode content = definition.content();
        JsonNode nodes = content == null ? null : content.get("nodes");
        if (nodes != null && nodes.isArray()) {
            for (JsonNode node : nodes) {
                String type = node.path("type").asText("");
                if (!"decisionTask".equalsIgnoreCase(type)
                        && !"decision".equalsIgnoreCase(type)) {
                    continue;
                }
                JsonNode props = node.get("props");
                for (String field : List.of("decisionKey",
                        "decisionTableKey", "decisionRef",
                        "decisionTableReferenceKey", "refKey",
                        "referenceKey")) {
                    String value = props == null ? null
                            : props.path(field).asText(null);
                    if (value != null && !value.isBlank()) {
                        refs.add(value.trim());
                        break;
                    }
                }
            }
        }
        for (var ref : new XmlInspector()
                .cmmnExternalReferences(definition.xml())) {
            if ("decision".equals(ref.kind())) {
                refs.add(ref.reference());
            }
        }
        return List.copyOf(refs);
    }

    /**
     * Plain decision service keys referenced by tasks (editor
     * props and the sr:reference the deploy compiler turns
     * into the decision-service delegate). Expression keys
     * are not literal keys (INT-REV-RUNTIME-1, as above).
     */
    static List<String> decisionServiceReferences(
            ModelingDefinition definition) {
        return resolvedReferences(
                rawDecisionServiceReferences(definition), Map.of());
    }

    /** As above, resolving expression keys against start variables. */
    static List<String> decisionServiceReferences(
            ModelingDefinition definition,
            Map<String, Object> variables) {
        return resolvedReferences(
                rawDecisionServiceReferences(definition), variables);
    }

    private static List<String> rawDecisionServiceReferences(
            ModelingDefinition definition) {
        java.util.LinkedHashSet<String> refs =
                new java.util.LinkedHashSet<>();
        JsonNode content = definition.content();
        JsonNode nodes = content == null ? null : content.get("nodes");
        if (nodes != null && nodes.isArray()) {
            for (JsonNode node : nodes) {
                JsonNode props = node.get("props");
                String value = props == null ? null : props
                        .path(SrReferenceKeys.DECISION_SERVICE_KEY)
                        .asText(null);
                if (value != null && !value.isBlank()) {
                    refs.add(value.trim());
                }
            }
        }
        for (var ref : new XmlInspector()
                .cmmnExternalReferences(definition.xml())) {
            if ("decisionService".equals(ref.kind())) {
                refs.add(ref.reference());
            }
        }
        return List.copyOf(refs);
    }

    /**
     * Plain keys as-is; expression keys resolved against the
     * start variables when they are a simple variable (or
     * template of simple variables / string literals), and
     * dropped when they cannot be resolved yet — at deploy
     * time there are no variables, and a complex expression
     * is the delegate's/engine's to resolve at runtime (the
     * tracked ensurer already resolves it against the start
     * variables with the full expression manager). Never
     * the literal ${...} text as a key.
     */
    private static List<String> resolvedReferences(
            List<String> raw, Map<String, Object> variables) {
        java.util.LinkedHashSet<String> refs =
                new java.util.LinkedHashSet<>();
        for (String key : raw) {
            String resolved = resolveReferenceKey(key, variables);
            if (resolved != null && !resolved.isBlank()) {
                refs.add(resolved.trim());
            }
        }
        return List.copyOf(refs);
    }

    private static String resolveReferenceKey(String key,
            Map<String, Object> variables) {
        if (!SrReferenceKeySyntax.isExpression(key)) {
            return key;
        }
        if (variables == null || variables.isEmpty()) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        int index = 0;
        while (index < key.length()) {
            int dollar = key.indexOf("${", index);
            int hash = key.indexOf("#{", index);
            int open = dollar < 0 ? hash
                    : hash < 0 ? dollar : Math.min(dollar, hash);
            if (open < 0) {
                out.append(key.substring(index));
                break;
            }
            int close = key.indexOf('}', open + 2);
            if (close < 0) {
                return null;
            }
            out.append(key, index, open);
            String inner = key.substring(open + 2, close).trim();
            String value = simpleVariableValue(inner, variables);
            if (value == null) {
                return null;
            }
            out.append(value);
            index = close + 1;
        }
        return out.toString();
    }

    /** ${var}, ${a.b} or ${'literal'}; null for anything else. */
    private static String simpleVariableValue(String inner,
            Map<String, Object> variables) {
        if (inner.length() >= 2
                && ((inner.startsWith("'") && inner.endsWith("'"))
                        || (inner.startsWith("\"")
                                && inner.endsWith("\"")))) {
            return inner.substring(1, inner.length() - 1);
        }
        if (!inner.matches("[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*")) {
            return null;
        }
        Object current = variables;
        for (String part : inner.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)
                    || !map.containsKey(part)) {
                return null;
            }
            current = map.get(part);
        }
        return current instanceof String text && !text.isBlank()
                ? text.trim() : null;
    }

    /**
     * Publishes the packaged DMN of every decision service the case
     * references, in the case's tenant only, before deploy/start
     * enters the engine command. A service or packaged DMN missing
     * in this tenant fails the action in plain language naming the
     * service (validate already blocks it; this covers a service
     * deleted or a DMN removed after deploy) instead of a raw
     * engine failure mid-start. Expression service keys resolve
     * against the start variables (deploy: skipped, like the
     * tracked ensurer); a resolved ghost fails naming the
     * resolved key, never the literal expression
     * (INT-REV-RUNTIME-1).
     *
     * @return DMN deployment ids this ensure created, for the
     *         caller's rollback (INT-REV-RUNTIME-2)
     */
    private List<String> ensureDecisionServicesDeployed(
            String tenantId, ModelingDefinition definition,
            Map<String, Object> variables, String errorCode,
            String action) {
        List<String> created = new ArrayList<>();
        try {
            for (String serviceKey : decisionServiceReferences(
                    definition, variables)) {
                if (decisionServices == null) {
                    throw new ModelingException(errorCode, 422,
                            "Case cannot " + action
                                    + ": decision service '"
                                    + serviceKey
                                    + "' cannot run in this tenant;"
                                    + " create/deploy that decision"
                                    + " service and its decision, or"
                                    + " change the decision task"
                                    + " reference");
                }
                try {
                    created.addAll(decisionServices
                            .ensurePackagedDeployedTracked(
                                    tenantId, serviceKey));
                } catch (ModelingException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new ModelingException(errorCode, 422,
                            "Case cannot " + action
                                    + ": decision service '"
                                    + serviceKey
                                    + "' cannot run in this tenant ("
                                    + e.getMessage()
                                    + "); create/deploy that decision"
                                    + " service and its decision, or"
                                    + " change the decision task"
                                    + " reference");
                }
            }
        } catch (RuntimeException e) {
            decisionDmnEnsurer.rollbackPromotions(created);
            throw e;
        }
        return created;
    }

    /** A dangling decision reference fails start in plain language
     *  naming the missing (resolved) key, like a dangling process
     *  reference, instead of the engine's internal
     *  "decisionKey is null". Tenant-exact, like the validator:
     *  a DMN only in the default tenant does not satisfy a
     *  non-default case (INT-REV-RUNTIME-1/6). */
    private void requireDecisionReferences(String tenantId,
            ModelingDefinition governing,
            Map<String, Object> variables) {
        for (String ref : decisionReferences(governing, variables)) {
            if (!definitionService.exists(tenantId,
                    ModelingTypes.DMN, ref)) {
                throw new ModelingException(ErrorCodes.START_FAILED, 422,
                        "Case cannot start: decision '" + ref
                                + "' does not exist in this tenant; "
                                + "create and deploy that decision or "
                                + "change the decision task reference");
            }
        }
    }

    private String startFailureMessage(RuntimeException e,
            ModelingDefinition governing) {
        String raw = e.getMessage() == null ? "" : e.getMessage();
        if (raw.contains("decisionKey is null")) {
            List<String> refs = decisionReferences(governing);
            String named = refs.isEmpty() ? "the referenced decision"
                    : "decision '" + String.join("', '", refs) + "'";
            return named + " is not deployed; deploy that decision "
                    + "or change the decision task reference, then "
                    + "start the case again";
        }
        return ModelingErrorMessages.clean(raw,
                "the case could not be started; check "
                        + "the start variables and sentry conditions");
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
        ModelingDefinition definition = governingForCase(tenantId,
                instance.getCaseDefinitionId(),
                instance.getCaseDefinitionKey());
        if (definition == null) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>(
                securityPolicyService.enforce(tenantId, callerUserId, callerGroups,
                        SecurityPolicyKeys.forNode(definition,
                                planItemDefinitionId),
                        action,
                        abacResources.forCase(tenantId, instance)));
        // Case-level roles gate every case action (start/trigger/plan)
        // exactly like case view/terminate: an outsider must not start
        // a manual item or receive the case variables in the response.
        caseRoleEnforcer.enforceCaseAccess(definition, callerGroups,
                action);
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
                // Fail-closed in the list too: planning it would 409.
                warnings.add("Applicability rule '" + rule
                        + "' of discretionary item '" + item.definitionId()
                        + "' cannot be evaluated; item is hidden");
                continue;
            }
            result.add(item);
        }
        return result;
    }

    private CaseInstance requireCase(String tenantId, String caseInstanceId) {
        CaseInstance instance = findCase(tenantId, caseInstanceId);
        if (instance != null) {
            return instance;
        }
        // Distinguish "never existed" (404) from "already ended" (409):
        // the case view still reads an ended case, so an action on it
        // must not claim it does not exist.
        var historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .singleResult();
        boolean tenantMatches = historic != null
                && (effectiveTenant(tenantId).equals(historic.getTenantId())
                        || (EngineTenant.isDefault(tenantId)
                                && (historic.getTenantId() == null
                                        || historic.getTenantId().isBlank())));
        if (tenantMatches && historic.getEndTime() != null) {
            String state = historic.getState() != null
                    && historic.getState().contains("terminat")
                    ? "terminated" : "completed";
            throw new ModelingException(ErrorCodes.CASE_ENDED, 409,
                    "Case '" + caseInstanceId + "' has already ended ("
                            + state + ") and cannot be changed");
        }
        throw new ModelingException(ErrorCodes.CASE_NOT_FOUND, 404,
                "No case instance '" + caseInstanceId + "' in this tenant");
    }

    /** Deployed CMMN XML of one engine definition, or null if unreadable. */
    private String deployedXml(CaseDefinition deployed) {
        try (var stream = cmmnRepositoryService.getResourceAsStream(
                deployed.getDeploymentId(), deployed.getResourceName())) {
            return stream == null ? null
                    : new String(stream.readAllBytes(),
                            java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** Live case in the caller's tenant, or null (ended/missing/other tenant). */
    private CaseInstance findCase(String tenantId, String caseInstanceId) {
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
        return tenantMatches ? instance : null;
    }

    /**
     * Snapshot of an ended case from history: state completed or
     * terminated, no actionable items. 404 only when the case never
     * existed in this tenant.
     */
    private CaseView historicCaseView(String tenantId, String caseInstanceId,
                                      List<String> actionWarnings) {
        HistoricCaseInstance historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .singleResult();
        boolean tenantMatches = historic != null
                && (effectiveTenant(tenantId).equals(historic.getTenantId())
                        || (EngineTenant.isDefault(tenantId)
                                && (historic.getTenantId() == null
                                        || historic.getTenantId().isBlank())));
        if (!tenantMatches || historic.getEndTime() == null) {
            throw new ModelingException(ErrorCodes.CASE_NOT_FOUND, 404,
                    "No case instance '" + caseInstanceId + "' in this tenant");
        }
        String state = historic.getState() != null
                && historic.getState().contains("terminat")
                ? "terminated" : "completed";
        Map<String, Object> variables = new LinkedHashMap<>();
        try {
            cmmnHistoryService.createHistoricVariableInstanceQuery()
                    .caseInstanceId(caseInstanceId).list()
                    .forEach(variable -> variables.put(variable.getVariableName(),
                            jsonValue(variable.getValue())));
        } catch (RuntimeException e) {
            // Variables are detail; the ended state is the contract.
        }
        List<PlanItemView> historicItems =
                historicPlanItems(tenantId, historic);
        return new CaseView(historic.getId(), historic.getCaseDefinitionId(),
                historic.getCaseDefinitionKey(),
                historic.getCaseDefinitionName(),
                historic.getCaseDefinitionVersion(), historic.getName(),
                state, historic.getBusinessKey(),
                historic.getBusinessStatus(),
                historic.getTenantId() == null
                        || historic.getTenantId().isBlank()
                        ? tenantId : historic.getTenantId(),
                iso(historic.getStartTime()),
                startedBy(historic.getStartUserId(), variables),
                false, variables, historicItems, List.of(), List.of(),
                List.of(), new ArrayList<>(actionWarnings));
    }

    /** Real starter: engine start user, else the initiator variable. */
    private String startedBy(String startUserId,
                             Map<String, Object> variables) {
        if (startUserId != null && !startUserId.isBlank()
                && !"anonymousUser".equals(startUserId)) {
            return startUserId;
        }
        Object initiator = variables == null ? null
                : variables.get("initiator");
        // No real starter: null (neutral dash in the UI), never the
        // engine's anonymous placeholder identifier.
        return initiator instanceof String text && !text.isBlank()
                && !"anonymousUser".equals(text) ? text : null;
    }

    /** Case-role visibility for one actionable item in the view. */
    private boolean callerCanAct(String tenantId, CaseInstance instance,
                                 String definitionId,
                                 Set<String> callerGroups) {
        ModelingDefinition governing = governingForCase(tenantId,
                instance.getCaseDefinitionId(),
                instance.getCaseDefinitionKey());
        if (governing == null) {
            return true;
        }
        return caseRoleEnforcer.canAct(governing, definitionId,
                callerGroups);
    }

    /** Saved definition version a deployment carries, or null (legacy). */
    private Integer deployedSavedVersion(CaseDefinition deployed) {
        if (deployed == null || deployed.getDeploymentId() == null) {
            return null;
        }
        var deployment = cmmnRepositoryService.createDeploymentQuery()
                .deploymentId(deployed.getDeploymentId()).singleResult();
        String name = deployment == null ? null : deployment.getName();
        if (name == null) {
            return null;
        }
        int marker = name.lastIndexOf(SAVED_VERSION_MARKER);
        if (marker < 0) {
            return null;
        }
        try {
            return Integer.parseInt(
                    name.substring(marker + SAVED_VERSION_MARKER.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * The saved definition version a deployment carries: runtime
     * gating (policy, case roles, discretionary/applicability, data
     * contract, sequence) reads this version, never a newer
     * undeployed draft. Legacy deployments without the saved-version
     * marker fall back to the latest saved definition (the only
     * version known for them).
     */
    private ModelingDefinition governingDefinition(String tenantId,
            CaseDefinition deployed, ModelingDefinition latest) {
        Integer savedVersion = deployedSavedVersion(deployed);
        if (savedVersion == null
                || savedVersion == latest.version()) {
            return latest;
        }
        return definitionService.getVersion(tenantId,
                ModelingTypes.CMMN, latest.key(), savedVersion);
    }

    /** Governing definition for one case instance, or null when the
     *  case has no modeling definition in this tenant. */
    private ModelingDefinition governingForCase(String tenantId,
            String caseDefinitionId, String key) {
        if (key == null || !definitionService.exists(
                tenantId, ModelingTypes.CMMN, key)) {
            return null;
        }
        ModelingDefinition latest = definitionService.getRequired(
                tenantId, ModelingTypes.CMMN, key);
        if (caseDefinitionId == null) {
            return latest;
        }
        CaseDefinition deployed = cmmnRepositoryService
                .createCaseDefinitionQuery()
                .caseDefinitionId(caseDefinitionId).singleResult();
        return deployed == null ? latest
                : governingDefinition(tenantId, deployed, latest);
    }

    /** Business keys are unique per case definition in the tenant. */
    private void requireBusinessKeyFree(String tenantId, String key,
                                        String businessKey) {
        boolean taken = cmmnRuntimeService.createCaseInstanceQuery()
                .caseDefinitionKey(key)
                .caseInstanceBusinessKey(businessKey)
                .list().stream()
                .anyMatch(instance -> effectiveTenant(tenantId)
                        .equals(instance.getTenantId())
                        || (EngineTenant.isDefault(tenantId)
                                && (instance.getTenantId() == null
                                        || instance.getTenantId().isBlank())));
        if (taken) {
            throw new ModelingException(ErrorCodes.START_FAILED, 409,
                    "Case start blocked for '" + key + "': business key '"
                            + businessKey
                            + "' is already used by a running case");
        }
    }

    private static Integer lifecycleOrder(JsonNode node, int index) {
        JsonNode value = node == null ? null : node.get("lifecycleOrder");
        if ((value == null || !value.isNumber()) && node != null
                && node.hasNonNull("props")) {
            value = node.get("props").get("lifecycleOrder");
        }
        // Real order: explicit lifecycleOrder, else position in the
        // saved graph. Never a sentinel such as Integer.MAX_VALUE.
        return value != null && value.isNumber() ? value.asInt() : index;
    }

    /** Ended case plan items from history, in Lifecycle order. */
    /**
     * Plan-item state in an ended case: history can still carry
     * available/enabled/active for items that never ran when the case
     * terminated/completed; the view must not present them as actionable.
     */
    private static String endedState(String state) {
        if (state == null
                || PlanItemInstanceState.TERMINAL_STATES.contains(state)) {
            return state;
        }
        return PlanItemInstanceState.TERMINATED;
    }

    private List<PlanItemView> historicPlanItems(String tenantId,
            HistoricCaseInstance historic) {
        try {
            var items = cmmnHistoryService
                    .createHistoricPlanItemInstanceQuery()
                    .planItemInstanceCaseInstanceId(historic.getId())
                    .list();
            ModelingDefinition governing = governingForCase(tenantId,
                    historic.getCaseDefinitionId(),
                    historic.getCaseDefinitionKey());
            Map<String, GraphNode> nodes = governing == null ? null
                    : discretionaryNodesFrom(governing);
            Map<String, String> names =
                    definitionNames(historic.getCaseDefinitionId());
            Map<String, String> stageNames = new HashMap<>();
            Map<String, String> stageDefinitions = new HashMap<>();
            items.forEach(item -> {
                stageNames.put(item.getId(), firstNonBlank(item.getName(),
                        names.get(item.getPlanItemDefinitionId())));
                stageDefinitions.put(item.getId(),
                        item.getPlanItemDefinitionId());
            });
            List<PlanItemView> views = new ArrayList<>();
            for (var item : items) {
                GraphNode node = nodes == null ? null
                        : nodes.get(item.getPlanItemDefinitionId());
                views.add(new PlanItemView(item.getId(), item.getElementId(),
                        item.getPlanItemDefinitionId(),
                        firstNonBlank(item.getName(),
                                names.get(item.getPlanItemDefinitionId())),
                        node != null && node.type() != null ? node.type()
                                : editorType(item.getPlanItemDefinitionType()),
                        endedState(item.getState()),
                        item.getStageInstanceId(),
                        item.getStageInstanceId() == null ? null
                                : stageDefinitions.get(
                                        item.getStageInstanceId()),
                        item.getStageInstanceId() == null ? null
                                : stageNames.get(item.getStageInstanceId()),
                        node != null && node.discretionary(),
                        node == null ? null : node.lifecycleTransition(),
                        node == null ? null : node.lifecyclePreset(),
                        node == null ? null : node.order(),
                        node != null && node.alternate(),
                        item.getLastStartedTime() != null));
            }
            views.sort(planItemOrder());
            return views;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** Lifecycle order: primary before alternate, then stage/step order. */
    private Comparator<PlanItemView> planItemOrder() {
        return Comparator.comparing(PlanItemView::alternate)
                .thenComparing(PlanItemView::order,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(PlanItemView::definitionId,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(PlanItemView::id,
                        Comparator.nullsLast(Comparator.naturalOrder()));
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
    record GraphNode(String id, String type, String label, String parentId,
                             String applicabilityRule, boolean discretionary,
                             String lifecycleTransition, String lifecyclePreset,
                             Integer order, boolean alternate) {
    }

    /**
     * Discretionary nodes from the saved editor graph by definition id, or
     * null when the case has no modeling definition in this tenant
     * (fallback mode).
     */
    private Map<String, GraphNode> discretionaryNodes(String tenantId,
                                                      CaseInstance instance) {
        ModelingDefinition governing = governingForCase(tenantId,
                instance.getCaseDefinitionId(),
                instance.getCaseDefinitionKey());
        return governing == null ? null
                : discretionaryNodesFrom(governing);
    }

    /**
     * Graph nodes merged with the XML planning table: a discretionary
     * item or applicability rule declared only in CMMN XML (not mirrored
     * in editor props) still governs the runtime view and planning, so
     * save/deploy of a standard planning table has the effect it reports
     * (wave1b runtime-1). Editor props win when both carry a rule.
     */
    static Map<String, GraphNode> discretionaryNodesFrom(
            ModelingDefinition definition) {
        JsonNode content = definition.content();
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        JsonNode graphNodes = JsonNodes.array(content, "nodes");
        if (graphNodes != null) {
            int index = 0;
            for (JsonNode node : graphNodes) {
                index++;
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
                            propsText(node, "lifecyclePreset"),
                            lifecycleOrder(node, index),
                            "alternate".equals(propsText(node,
                                    "lifecycleKind"))));
                }
            }
        }
        XmlInspector inspector = new XmlInspector();
        var xmlItems = inspector.cmmnDiscretionaryItems(definition.xml());
        if (!xmlItems.isEmpty()) {
            var xmlDefinitions =
                    inspector.cmmnPlanItemDefinitions(definition.xml());
            int order = nodes.size();
            for (var item : xmlItems.values()) {
                GraphNode existing = nodes.get(item.definitionRef());
                if (existing == null) {
                    var xmlDefinition =
                            xmlDefinitions.get(item.definitionRef());
                    nodes.put(item.definitionRef(), new GraphNode(
                            item.definitionRef(),
                            xmlDefinition == null ? null
                                    : editorType(xmlDefinition.type()),
                            xmlDefinition == null ? null
                                    : xmlDefinition.name(),
                            item.parentId(), item.applicabilityRule(), true,
                            null, null, ++order, false));
                } else if (!existing.discretionary()
                        || existing.applicabilityRule() == null) {
                    nodes.put(existing.id(), new GraphNode(existing.id(),
                            existing.type(), existing.label(),
                            firstNonBlank(existing.parentId(),
                                    item.parentId()),
                            firstNonBlank(existing.applicabilityRule(),
                                    item.applicabilityRule()),
                            true, existing.lifecycleTransition(),
                            existing.lifecyclePreset(), existing.order(),
                            existing.alternate()));
                }
            }
        }
        return nodes;
    }

    /** First non-blank string among fields, flat on the node or under props. */
    private static String propsText(JsonNode node, String... fields) {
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
                    node.lifecyclePreset(), node.order(), node.alternate(),
                    false));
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

    private static boolean flag(JsonNode node, String field) {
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
                    graphNode == null ? null : graphNode.lifecyclePreset(),
                    graphNode == null ? null : graphNode.order(),
                    graphNode != null && graphNode.alternate(),
                    item.getStartTime() != null));
        }
        views.sort(planItemOrder());
        return views;
    }

    private Map<String, String> definitionNames(CaseInstance instance) {
        return definitionNames(instance.getCaseDefinitionId());
    }

    private Map<String, String> definitionNames(String caseDefinitionId) {
        Map<String, String> names = new HashMap<>();
        try {
            CmmnModel model = cmmnRepositoryService
                    .getCmmnModel(caseDefinitionId);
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
    private static String editorType(String engineType) {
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

    private static String firstNonBlank(String first, String second) {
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
