package com.example.spike.dmn.application;

import com.example.spike.dmn.api.DmnEvaluation;


import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.engineshared.api.TenantDeployLock;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.EngineTenant;
import com.example.spike.engineshared.api.EngineModelTypes;
import org.flowable.dmn.api.DmnDecision;
import org.flowable.dmn.api.DmnDecisionService;
import org.flowable.dmn.api.DmnDeployment;
import org.flowable.dmn.api.DmnRepositoryService;
import org.flowable.dmn.api.ExecuteDecisionBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import com.example.spike.engineshared.api.RecordFieldPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Deploys saved DMN XML into the Flowable DMN engine and evaluates it.
 * Deploy runs the same validator as the validate endpoint and blocks
 * on errors, then verifies the engine actually registered a decision
 * under the model key (a 200 deploy must be evaluable). Evaluate
 * first makes the deployed copy match the latest saved XML, so a
 * fresh save is never silently evaluated as the previous version;
 * empty results carry warnings (missing/invalid input, no matching
 * rule, hit-policy violation) instead of a silent empty 200.
 * {@link #ensureDeployed} deploy-if-absent remains for callers inside
 * another engine's command (CMMN decision-service delegate), where
 * evaluate's deploy-on-demand would not be visible in time.
 */
@Service
public class DmnRuntimeService implements com.example.spike.dmn.api.DmnDeployment, DmnEvaluation {

    private static final Logger LOG =
            LoggerFactory.getLogger(DmnRuntimeService.class);

    /**
     * Deploy-if-absent outcome with the DMN deployment ids this
     * call created (MRR-316 / IDREF49): empty when a deployed
     * version already governed, so a caller whose engine
     * deploy/start then fails can roll back exactly the
     * promotion it caused and nothing older.
     */
    public record TrackedDeploy(DeployResult result,
                                List<String> createdDeploymentIds) {
    }

    private final EngineDefinitionReader definitionService;
    private final DmnDeployValidationGuard validationService;
    private final DmnRepositoryService dmnRepositoryService;
    private final DmnDecisionService dmnDecisionService;
    private final DmnDecisionServiceCompiler decisionServiceCompiler;
    private final TenantDeployLock tenantLock =
            new TenantDeployLock();
    /** Lát B2: nạp DMN input record field binding; vắng mặt thì
     * binding chặn evaluate fail-closed, DMN thường không đổi. */
    private final RecordFieldPort recordFieldPort;

    public DmnRuntimeService(EngineDefinitionReader definitionService,
                             DmnDeployValidationGuard validationService,
                             DmnRepositoryService dmnRepositoryService,
                             DmnDecisionService dmnDecisionService,
                             DmnDecisionServiceCompiler
                                     decisionServiceCompiler) {
        this(definitionService, validationService,
                dmnRepositoryService, dmnDecisionService,
                decisionServiceCompiler, (RecordFieldPort) null);
    }

    @Autowired
    public DmnRuntimeService(EngineDefinitionReader definitionService,
                             DmnDeployValidationGuard validationService,
                             DmnRepositoryService dmnRepositoryService,
                             DmnDecisionService dmnDecisionService,
                             DmnDecisionServiceCompiler
                                     decisionServiceCompiler,
                             ObjectProvider<RecordFieldPort>
                                     recordFieldPort) {
        this(definitionService, validationService,
                dmnRepositoryService, dmnDecisionService,
                decisionServiceCompiler,
                recordFieldPort == null ? null
                        : recordFieldPort.getIfAvailable());
    }

    DmnRuntimeService(EngineDefinitionReader definitionService,
                      DmnDeployValidationGuard validationService,
                      DmnRepositoryService dmnRepositoryService,
                      DmnDecisionService dmnDecisionService,
                      DmnDecisionServiceCompiler
                              decisionServiceCompiler,
                      RecordFieldPort recordFieldPort) {
        this.definitionService = definitionService;
        this.validationService = validationService;
        this.dmnRepositoryService = dmnRepositoryService;
        this.dmnDecisionService = dmnDecisionService;
        this.decisionServiceCompiler = decisionServiceCompiler;
        this.recordFieldPort = recordFieldPort;
    }

    /**
     * Explicit DMN deploy under the per-tenant lock
     * (MRR-333 / IDREF61): this is also the decision-service
     * and app-package DMN deploy path, so one lock here
     * covers every explicit promotion — a concurrent
     * BPMN/CMMN start rollback can no longer delete a
     * promotion this deploy just reported successful, and
     * this deploy waits out a rollback in flight and then
     * promotes for itself. Reentrant for the evaluate
     * refresh and ensure paths nested in a start.
     */
    public DeployResult deploy(String tenantId, String key) {
        try (var ignored = tenantLock.acquire(tenantId)) {
            return deploy(tenantId, key, null);
        }
    }

    /**
     * Deploy, rolling back every deployment this call created
     * when it then fails (MRR-326 / IDREF54): the blank-tenant
     * copy succeeded and the explicit-"default" copy failed
     * (or the deployed decision read back null), and the
     * created ids died with the exception — the ensurer only
     * received tracked ids on a normal return, so a partial
     * promotion survived an error response (§7.2). The deploy
     * itself owns its creations until it returns.
     */
    private DeployResult deploy(String tenantId, String key,
                                List<String> created) {
        List<String> createdIds = created != null ? created
                : new ArrayList<>();
        try {
            return deployCreating(tenantId, key, createdIds);
        } catch (RuntimeException e) {
            deleteDeployments(createdIds);
            // Already undone here; the tracked caller must not
            // delete the same deployments a second time.
            createdIds.clear();
            throw e;
        }
    }

    private DeployResult deployCreating(String tenantId, String key,
                                        List<String> created) {
        EngineDefinition definition = definitionService.getRequired(
                tenantId, EngineModelTypes.DMN, key);
        // Validate ⇔ deployable: same problems the validate endpoint
        // reports block deploy here, with human messages.
        validationService.requireDeployable(tenantId, definition);
        // Stored XML keeps the standard decisionService; the deploy copy
        // drops it or the engine registers no decision by key.
        String xml = decisionServiceCompiler.compile(requireXml(definition));
        // Deploying an unchanged model is a no-op: it must not mint a
        // new deployment version every time (evaluate used to bump
        // the version on every click).
        DmnDecision current = latestDeployed(tenantId, key);
        if (current != null && xml.equals(deployedXml(current))) {
            if (explicitDefaultCopyFresh(tenantId, key, xml)) {
                return new DeployResult(current.getDeploymentId(),
                        key, current.getVersion());
            }
            // MRR-304 / IDREF38: only the explicit-"default"
            // copy is stale — repair that copy alone instead of
            // minting a new blank-tenant version of unchanged
            // XML on every explicit deploy.
            DmnDeployment repair = dmnRepositoryService
                    .createDeployment()
                    .name(key)
                    .addString(key + ".dmn.xml", xml)
                    .tenantId(com.example.spike.engineshared.api.EngineDefaults.DEFAULT_TENANT)
                    .deploy();
            if (created != null) {
                created.add(repair.getId());
            }
            return new DeployResult(current.getDeploymentId(), key,
                    current.getVersion());
        }
        try {
            var builder = dmnRepositoryService.createDeployment()
                    .name(key)
                    .addString(key + ".dmn.xml", xml);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            DmnDeployment deployment = builder.deploy();
            if (created != null) {
                created.add(deployment.getId());
            }
            if (engineTenant == null) {
                // Default tenant deploys blank for BPMN/Work, but CMMN
                // cases deploy under the explicit "default" tenant and a
                // CMMN decision task resolves the decision in the case
                // tenant with no blank-tenant fallback. Deploy a second
                // copy under the explicit tenant so both resolve.
                DmnDeployment explicit = dmnRepositoryService
                        .createDeployment()
                        .name(key)
                        .addString(key + ".dmn.xml", xml)
                        .tenantId(EngineDefaults.DEFAULT_TENANT)
                        .deploy();
                if (created != null) {
                    created.add(explicit.getId());
                }
            }
            DmnDecision deployed = dmnRepositoryService.createDecisionQuery()
                    .deploymentId(deployment.getId())
                    .decisionKey(key)
                    .singleResult();
            if (deployed == null) {
                throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                        "The DMN model '" + key + "' deployed without a "
                                + "decision named '" + key
                                + "'; rename the main decision id to the "
                                + "model key and deploy again");
            }
            return new DeployResult(deployment.getId(), key,
                    deployed.getVersion());
        } catch (EngineException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("DMN deploy failed for {}: {}", key, e.getMessage(), e);
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Could not deploy the DMN model '" + key
                            + "'. Check the decision table and XML, then "
                            + "try again");
        }
    }

    /**
     * Deploys only when no version is deployed yet in the tenant
     * (MRR-282 / IDREF25): the referenced-DMN ensurer must never
     * silently promote a newer saved draft, and an invalid draft
     * must not block a BPMN/CMMN deploy/start while the deployed
     * DMN still runs. When a version already runs, it stays the
     * governing one until an explicit DMN deploy. The one repair
     * still made is the explicit-"default" copy CMMN resolves:
     * when that copy is missing or stale against the blank-tenant
     * copy, the <em>deployed</em> XML (never the draft) is copied
     * across (IDREF33).
     */
    public DeployResult deployIfAbsent(String tenantId, String key) {
        return deployIfAbsentTracked(tenantId, key).result();
    }

    /** As {@link #deployIfAbsent}, tracking created deployments. */
    public TrackedDeploy deployIfAbsentTracked(String tenantId,
                                               String key) {
        // MRR-333 / IDREF61: ensure promotion under the same
        // tenant lock as the deploy/start rollback that may
        // undo it (reentrant when the caller already holds
        // it for the whole deploy/start).
        try (var ignored = tenantLock.acquire(tenantId)) {
            List<String> created = new ArrayList<>();
            try {
                return deployIfAbsentTrackedCreating(tenantId,
                        key, created);
            } catch (RuntimeException e) {
                // MRR-326 / IDREF54: a repair copy created
                // before the failure is this call's promotion
                // to undo.
                deleteDeployments(created);
                throw e;
            }
        }
    }

    private TrackedDeploy deployIfAbsentTrackedCreating(
            String tenantId, String key, List<String> created) {
        DmnDecision current = latestDeployed(tenantId, key);
        if (current == null) {
            return new TrackedDeploy(
                    deploy(tenantId, key, created),
                    List.copyOf(created));
        }
        if (EngineTenant.engineTenantId(tenantId) == null) {
            // MRR-296 / IDREF33: the explicit-"default" copy CMMN
            // resolves must carry the governing deployed XML —
            // repair it when missing AND when stale (older content
            // than the blank-tenant copy), always from the deployed
            // XML, never from the saved draft. Content decides, not
            // version numbers (independent per tenant).
            DmnDecision explicit = dmnRepositoryService
                    .createDecisionQuery().decisionKey(key)
                    .decisionTenantId(com.example.spike.engineshared.api.EngineDefaults.DEFAULT_TENANT)
                    .latestVersion().singleResult();
            String governingXml = deployedXml(current);
            String explicitXml = explicit == null ? null
                    : deployedXml(explicit);
            boolean explicitFresh = explicit != null
                    && governingXml != null
                    && governingXml.equals(explicitXml);
            // MRR-304 / IDREF38: an explicit copy that exists
            // but whose resource cannot be read cannot be proven
            // stale — redeploying the governing XML on every
            // ensure minted a new version each time without ever
            // making the freshness check pass. Leave the copy
            // that CMMN resolves in place; an explicit DMN
            // deploy repairs it. Governing-null still fails
            // closed below when the copy is missing or provably
            // stale.
            boolean explicitUnreadable = explicit != null
                    && explicitXml == null;
            // MRR-311 / IDREF44: governing unreadable fails
            // closed consistently — explicit readable-stale
            // already 422s, explicit unreadable must not
            // silently succeed on the same unprovable freshness.
            // Governing readable + explicit unreadable still
            // leaves the copy in place without minting (IDREF38).
            if (!explicitFresh
                    && (governingXml == null
                            || !explicitUnreadable)) {
                if (governingXml == null) {
                    throw new EngineException(
                            ErrorCodes.DEPLOY_FAILED, 422,
                            "The deployed DMN model '" + key
                                    + "' has no readable deployed "
                                    + "resource to copy for the "
                                    + "default tenant; deploy the DMN "
                                    + "model explicitly and try again");
                }
                DmnDeployment repair = dmnRepositoryService
                        .createDeployment()
                        .name(key)
                        .addString(key + ".dmn.xml", governingXml)
                        .tenantId(com.example.spike.engineshared.api.EngineDefaults.DEFAULT_TENANT)
                        .deploy();
                created.add(repair.getId());
            }
        }
        return new TrackedDeploy(new DeployResult(
                current.getDeploymentId(), key, current.getVersion()),
                List.copyOf(created));
    }

    /**
     * Roll back DMN deployments an ensure created when the
     * engine deploy/start it served then failed (MRR-316 /
     * IDREF49, §7.2: an error response carries no promotion
     * side effect). Best-effort per deployment: a rollback
     * failure is logged, never masks the original error.
     */
    public void deleteDeployments(List<String> deploymentIds) {
        if (deploymentIds == null) {
            return;
        }
        for (String deploymentId : deploymentIds) {
            try {
                dmnRepositoryService.deleteDeployment(deploymentId);
            } catch (RuntimeException e) {
                LOG.warn("DMN ensure rollback could not delete "
                        + "deployment {}: {}", deploymentId,
                        e.getMessage());
            }
        }
    }

    /**
     * Deploys the saved DMN model only when it is not in the engine
     * yet under every engine tenant the caller's tenant resolves
     * through (default: blank for Work/evaluate plus explicit
     * {@code default} for CMMN; other tenants: themselves).
     * Idempotent — an already-deployed model publishes no new
     * version. Tenant-scoped: a model that exists only in another
     * tenant is a 404 here and is never deployed across tenants.
     *
     * <p>Callers that run inside another engine's command (a CMMN
     * decision-service delegate during case start) cannot rely on
     * evaluate's deploy-on-demand: a DMN deployment made inside the
     * enclosing CMMN command is not visible to the DMN query/execute
     * that follows in the same command, so the first start of a case
     * using a not-yet-deployed packaged DMN (the seed decision
     * service on a fresh stack) failed despite a clean validate
     * (wave1b cmmn-regression-adversarial-3 reopen). Ensuring before
     * the enclosing command starts is the fix; this method is that
     * ensure.
     */
    /**
     * INT-REV-RUNTIME-2: deploy-if-absent only, tracked. The
     * legacy body counted existence per engine tenant and
     * called {@link #deploy} when the explicit-default copy
     * was missing — promoting a newer saved draft over the
     * deployed governing copy — and left a stale
     * explicit-default copy unrepaired when it merely
     * existed. Delegating to
     * {@link #deployIfAbsentTracked} repairs the explicit
     * copy from the deployed XML (never the draft) and
     * returns the created deployment ids so the caller can
     * roll the promotion back when its deploy/start then
     * fails (§7.2).
     *
     * @return DMN deployment ids this call created (empty
     *         when a deployed version already governed)
     */
    public List<String> ensureDeployed(String tenantId,
                                       String key) {
        // 404 for another tenant's (or a missing) model before
        // touching the engine: fail-closed, no cross-tenant deploy.
        definitionService.getRequired(tenantId, EngineModelTypes.DMN, key);
        return deployIfAbsentTracked(tenantId, key)
                .createdDeploymentIds();
    }

    /**
     * Evaluates one decision inside a DMN model: {@code decisionId}
     * null/blank means the main decision (key = model key), otherwise
     * the named sub-decision of the same DMN XML, through the real
     * engine. The deployed copy is refreshed from the latest saved XML
     * first. Partial: decision ids are engine-global per tenant, so
     * two DMN models declaring the same decision id collide (the
     * latest deployed wins) — recorded in the status doc.
     */
    public EvaluateResult evaluateDecision(String tenantId, String key,
                                           String decisionId,
                                           Map<String, Object> variables) {
        return evaluateDecision(tenantId, key, decisionId,
                variables, true);
    }

    /**
     * Runtime evaluate for process/case delegates (MRR-282 /
     * IDREF25): the deployed DMN governs. A newer saved draft
     * is neither promoted nor allowed to block the running
     * process — deploy-if-absent only, and input checks read
     * the deployed XML. Direct editor evaluate above keeps the
     * refresh-latest convention.
     */
    public EvaluateResult evaluateDeployedDecision(String tenantId,
            String key, String decisionId,
            Map<String, Object> variables) {
        return evaluateDecision(tenantId, key, decisionId,
                variables, false);
    }

    private EvaluateResult evaluateDecision(String tenantId,
            String key, String decisionId,
            Map<String, Object> variables, boolean refreshDraft) {
        // MRR-333 / IDREF61: the whole evaluate — refresh
        // promotion, deployed-copy read and engine execute —
        // under the tenant lock, so a concurrent start
        // rollback cannot delete the promotion between this
        // evaluate observing it and reporting success.
        // Reentrant when a delegate evaluates inside the
        // start that already holds the lock.
        try (var ignored = tenantLock.acquire(tenantId)) {
            return evaluateDecisionLocked(tenantId, key,
                    decisionId, variables, refreshDraft);
        }
    }

    private EvaluateResult evaluateDecisionLocked(String tenantId,
            String key, String decisionId,
            Map<String, Object> variables, boolean refreshDraft) {
        EngineDefinition definition = definitionService.getRequired(
                tenantId, EngineModelTypes.DMN, key);
        String decisionKey = decisionId == null || decisionId.isBlank()
                ? key : decisionId.trim();
        if (refreshDraft) {
            ensureDeployedLatest(tenantId, definition, decisionKey);
        } else if (latestDeployed(tenantId, decisionKey) == null) {
            deployIfAbsent(tenantId, key);
        }
        DmnDecision deployed = latestDeployed(tenantId, decisionKey);
        if (deployed == null) {
            throw new EngineException(ErrorCodes.EVALUATE_FAILED, 422,
                    "DMN model '" + key + "' has no decision '"
                            + decisionKey + "'");
        }
        Map<String, Object> vars = variables == null ? Map.of() : variables;
        // Fail closed: a missing/null/wrong-typed/blank-or-padded
        // required input must never fall through a catch-all (or a
        // != rule) to an approval. Absent and explicit null are the
        // same missing input.
        String governingXml = refreshDraft ? definition.xml()
                : deployedXml(deployed);
        if (governingXml == null && !refreshDraft) {
            // MRR-296 / IDREF33: the deployed copy governs input
            // checks and coercion; when its resource is unreadable
            // the saved draft must not silently take over — fail
            // clearly so the DMN is redeployed explicitly.
            throw new EngineException(ErrorCodes.EVALUATE_FAILED,
                    422, "The deployed DMN model '" + key
                            + "' has no readable deployed resource; "
                            + "deploy the DMN model explicitly and "
                            + "try again");
        }
        // Lát B2 field-first: input mang sr:recordField nạp giá
        // trị thật của đúng tenant trước kiểm đầu vào; lỗi binding
        // chặn evaluate fail-closed (không giá trị đoán).
        vars = DmnRecordFieldBinder.bind(governingXml, decisionKey,
                tenantId, vars, recordFieldPort);
        List<String> inputProblems = inputProblems(governingXml,
                decisionKey, vars);
        if (!inputProblems.isEmpty()) {
            List<String> blocked = new ArrayList<>(inputProblems);
            blocked.add("noResult:" + decisionKey);
            return new EvaluateResult(List.of(), null,
                    List.copyOf(blocked), definition.version(),
                    deployed.getVersion());
        }
        Map<String, Object> engineVars = coercedVariables(
                governingXml, decisionKey, vars);
        try {
            ExecuteDecisionBuilder builder = dmnDecisionService
                    .createExecuteDecisionBuilder()
                    .decisionKey(decisionKey)
                    .variables(engineVars);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            List<Map<String, Object>> results = builder.execute();
            List<Map<String, Object>> safe =
                    results == null ? List.of() : results;
            Map<String, Object> result =
                    safe.isEmpty() ? null : safe.get(0);
            return new EvaluateResult(safe, result,
                    warnings(governingXml, decisionKey, engineVars, safe),
                    definition.version(), deployed.getVersion());
        } catch (EngineException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("DMN evaluate failed for {}/{}: {}", key, decisionKey,
                    e.getMessage(), e);
            throw new EngineException(ErrorCodes.EVALUATE_FAILED, 422,
                    "Could not evaluate decision '" + decisionKey
                            + "'. Check the input values and the decision "
                            + "table, then try again");
        }
    }

    /** Decision ids declared in the DMN XML (editor picker/validate). */
    public List<String> decisionIds(String tenantId, String key) {
        EngineDefinition definition = definitionService.getRequired(
                tenantId, EngineModelTypes.DMN, key);
        String xml = definition.xml();
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        return DmnXmlModel.parse(xml)
                .map(model -> model.decisions().stream()
                        .map(DmnXmlModel.Decision::id)
                        .filter(id -> id != null).toList())
                .orElseGet(List::of);
    }

    public EvaluateResult evaluate(String tenantId, String key,
                                   Map<String, Object> variables) {
        return evaluateDecision(tenantId, key, null, variables);
    }

    /**
     * Deploys the latest saved XML when the engine copy is missing or
     * differs, so evaluate never silently runs a stale version.
     */
    private void ensureDeployedLatest(String tenantId,
                                      EngineDefinition definition,
                                      String decisionKey) {
        String compiled = decisionServiceCompiler.compile(
                requireXml(definition));
        if (isStale(tenantId, decisionKey, compiled)) {
            deploy(tenantId, definition.key());
            return;
        }
        if (!explicitDefaultCopyFresh(tenantId, decisionKey, compiled)) {
            deploy(tenantId, definition.key());
        }
    }

    /** True when no explicit-default copy is needed, or it is fresh. */
    private boolean explicitDefaultCopyFresh(String tenantId,
                                             String decisionKey,
                                             String compiledXml) {
        if (EngineTenant.engineTenantId(tenantId) != null) {
            return true;
        }
        // The explicit-default copy CMMN resolves must be fresh too.
        DmnDecision explicit = dmnRepositoryService
                .createDecisionQuery().decisionKey(decisionKey)
                .decisionTenantId(com.example.spike.engineshared.api.EngineDefaults.DEFAULT_TENANT)
                .latestVersion().singleResult();
        return explicit != null
                && compiledXml.equals(deployedXml(explicit));
    }

    private boolean isStale(String tenantId, String decisionKey,
                            String compiledXml) {
        DmnDecision deployed = latestDeployed(tenantId, decisionKey);
        return deployed == null
                || !compiledXml.equals(deployedXml(deployed));
    }

    private String deployedXml(DmnDecision deployed) {
        try (var stream = dmnRepositoryService.getResourceAsStream(
                deployed.getDeploymentId(), deployed.getResourceName())) {
            return stream == null ? null
                    : new String(stream.readAllBytes(),
                            StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Human-distinguishable markers for an evaluate that produced no
     * (or a catch-all) result: {@code missingInput:<var>},
     * {@code invalidInput:<var>}, {@code noResult:<decision>},
     * {@code hitPolicyViolation:<policy>}.
     */
    private List<String> inputProblems(String xml,
                                       String decisionKey,
                                       Map<String, Object> variables) {
        var model = DmnXmlModel.parse(xml).orElse(null);
        if (model == null) {
            return List.of();
        }
        return model.decisions().stream()
                .filter(d -> decisionKey.equals(d.id()))
                .findFirst()
                .map(d -> inputProblems(d, variables))
                .orElseGet(List::of);
    }

    /**
     * Missing/invalid markers for inputs some rule actually tests
     * (a column that is {@code -} in every rule is not required).
     */
    private List<String> inputProblems(DmnXmlModel.Decision decision,
                                       Map<String, Object> variables) {
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < decision.inputs().size(); i++) {
            DmnXmlModel.Column input = decision.inputs().get(i);
            String variable = variableName(input.expression());
            if (variable == null) {
                continue;
            }
            final int column = i;
            boolean required = decision.rules().stream().anyMatch(rule ->
                    column < rule.inputEntries().size()
                            && !"-".equals(rule.inputEntries()
                                    .get(column).trim())
                            && !rule.inputEntries().get(column)
                                    .isBlank());
            if (!required) {
                continue;
            }
            Object value = variables.get(variable);
            if (!variables.containsKey(variable) || value == null) {
                problems.add("missingInput:" + variable);
            } else if (isBlankOrPadded(value)
                    || !typeMatches(input.typeRef(), value)) {
                // Fail closed on blank/padded strings: "" or "   "
                // is not a value, and " HIGH " must not slip past a
                // != "HIGH" rule into an approval. Padding is
                // reported, never silently trimmed away.
                problems.add("invalidInput:" + variable);
            }
        }
        return problems;
    }

    private List<String> warnings(String xml,
                                  String decisionKey,
                                  Map<String, Object> variables,
                                  List<Map<String, Object>> results) {
        List<String> warnings = new ArrayList<>();
        var model = DmnXmlModel.parse(xml).orElse(null);
        if (model == null) {
            return warnings;
        }
        var decision = model.decisions().stream()
                .filter(d -> decisionKey.equals(d.id()))
                .findFirst().orElse(null);
        if (decision == null) {
            return warnings;
        }
        warnings.addAll(inputProblems(decision, variables));
        if (results.isEmpty()) {
            String violation = hitPolicyViolation(decision, variables);
            if (violation != null) {
                warnings.add("hitPolicyViolation:" + violation);
            }
            warnings.add("noResult:" + decisionKey);
        }
        return List.copyOf(warnings);
    }

    private String variableName(String expression) {
        if (expression == null) {
            return null;
        }
        String text = expression.trim()
                .replaceAll("^\\$\\{(.+)\\}$", "$1").trim();
        return text.matches("[A-Za-z_$][\\w$]*") ? text : null;
    }

    /**
     * Blank or invisibly padded string: not a usable input value.
     * "Padding" is one explicit definition shared with the frontend
     * evaluator (dmnLogic): a leading/trailing character that looks
     * blank to a person pasting real data -- control/space chars,
     * every Unicode White_Space character (NBSP, em-space, narrow
     * NBSP, ideographic space, NEL, line/paragraph separators, ...)
     * and the invisible format chars ZWSP/word-joiner/BOM, which are
     * White_Space=no but render as nothing. Java trim/isBlank and JS
     * trim each cover only part of this set and disagree, which let
     * NBSP/ZWSP-padded "HIGH" slip past a != rule into APPROVE
     * (wave-2 retest-2 reopen). Internal characters are untouched:
     * "LOW RISK" stays a real value, and ZWNJ/ZWJ (meaningful
     * joiners in some scripts) are deliberately not padding.
     */
    private boolean isBlankOrPadded(Object value) {
        return value instanceof String text
                && (text.isEmpty()
                        || isInvisiblePadding(text.charAt(0))
                        || isInvisiblePadding(
                                text.charAt(text.length() - 1)));
    }

    private boolean isInvisiblePadding(char c) {
        return c <= ' ' || c == '\u0085' || c == '\u00a0'
                || c == '\u1680' || (c >= '\u2000' && c <= '\u200b')
                || c == '\u2028' || c == '\u2029' || c == '\u202f'
                || c == '\u205f' || c == '\u3000' || c == '\u2060'
                || c == '\ufeff';
    }

    /**
     * Values {@link #typeMatches} accepts in string form ("150" for a
     * number column, "true" for boolean) are coerced to the declared
     * type before the engine sees them; otherwise the engine compares
     * text against numbers and a valid input silently matches no rule
     * (dmn-qa-adversarial-1). Undeclared variables pass through.
     */
    private Map<String, Object> coercedVariables(
            String xml, String decisionKey,
            Map<String, Object> variables) {
        var model = DmnXmlModel.parse(xml).orElse(null);
        if (model == null) {
            return variables;
        }
        var decision = model.decisions().stream()
                .filter(d -> decisionKey.equals(d.id()))
                .findFirst().orElse(null);
        if (decision == null) {
            return variables;
        }
        Map<String, Object> coerced =
                new java.util.LinkedHashMap<>(variables);
        for (DmnXmlModel.Column input : decision.inputs()) {
            String variable = variableName(input.expression());
            if (variable == null || !coerced.containsKey(variable)) {
                continue;
            }
            Object value = coerced.get(variable);
            if (input.typeRef() == null) {
                continue;
            }
            switch (input.typeRef()) {
                case "number", "double" -> {
                    if (value instanceof String text
                            && text.matches("-?\\d+(\\.\\d+)?")) {
                        coerced.put(variable,
                                Double.parseDouble(text));
                    }
                }
                case "integer", "long" -> {
                    if (value instanceof String text
                            && text.matches("-?\\d+(\\.\\d+)?")) {
                        coerced.put(variable,
                                (long) Double.parseDouble(text));
                    }
                }
                case "boolean" -> {
                    if ("true".equals(value) || "false".equals(value)) {
                        coerced.put(variable,
                                Boolean.parseBoolean((String) value));
                    }
                }
                default -> {
                    // string/date/any: engine takes the value as-is.
                }
            }
        }
        return coerced;
    }

    private boolean typeMatches(String typeRef, Object value) {
        if (typeRef == null) {
            return true;
        }
        return switch (typeRef) {
            case "number", "integer", "long", "double" ->
                    value instanceof Number
                            || (value instanceof String text
                                    && text.matches(
                                            "-?\\d+(\\.\\d+)?"));
            case "boolean" -> value instanceof Boolean
                    || "true".equals(value) || "false".equals(value);
            case "string" -> value instanceof String text
                    && !isBlankOrPadded(text);
            default -> true;
        };
    }

    /**
     * Detects UNIQUE overlap / ANY differing outputs among the rules
     * the inputs match, so an empty engine result says why. Matching
     * is the simple unary-test subset; anything unparseable counts as
     * not matched (the validator already rejects bad syntax).
     */
    private String hitPolicyViolation(DmnXmlModel.Decision decision,
                                      Map<String, Object> variables) {
        if (!"UNIQUE".equals(decision.hitPolicy())
                && !"ANY".equals(decision.hitPolicy())) {
            return null;
        }
        List<DmnXmlModel.Rule> matched = new ArrayList<>();
        for (DmnXmlModel.Rule rule : decision.rules()) {
            boolean matches = true;
            for (int i = 0; i < decision.inputs().size()
                    && i < rule.inputEntries().size(); i++) {
                String variable = variableName(
                        decision.inputs().get(i).expression());
                Object actual = variable == null ? null
                        : variables.get(variable);
                if (!matchesEntry(rule.inputEntries().get(i), actual)) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                matched.add(rule);
            }
        }
        if ("UNIQUE".equals(decision.hitPolicy()) && matched.size() > 1) {
            return "UNIQUE";
        }
        if ("ANY".equals(decision.hitPolicy()) && matched.size() > 1) {
            List<String> first = matched.get(0).outputEntries().stream()
                    .map(DmnEntrySyntax::normalize).toList();
            boolean differ = matched.stream().anyMatch(rule -> !rule
                    .outputEntries().stream()
                    .map(DmnEntrySyntax::normalize).toList()
                    .equals(first));
            if (differ) {
                return "ANY";
            }
        }
        return null;
    }

    private boolean matchesEntry(String entry, Object actual) {
        String text = entry == null ? "" : entry.trim();
        if (text.isEmpty() || text.equals("-")) {
            return true;
        }
        if (actual == null) {
            return false;
        }
        if (text.regionMatches(true, 0, "not", 0, 3)
                && text.endsWith(")")) {
            return !matchesEntry(
                    text.substring(text.indexOf('(') + 1,
                            text.length() - 1), actual);
        }
        List<String> parts = DmnXmlModel.splitTopLevel(text);
        if (parts.size() > 1) {
            return parts.stream().anyMatch(p -> matchesEntry(p, actual));
        }
        var comparison = java.util.regex.Pattern
                .compile("^(>=|<=|!=|>|<|=)\\s*(.+)$").matcher(text);
        if (comparison.matches()) {
            return compare(actual, comparison.group(1),
                    DmnEntrySyntax.literal(comparison.group(2))
                            .orElse(null));
        }
        return compare(actual, "=",
                DmnEntrySyntax.literal(text).orElse(null));
    }

    private boolean compare(Object actual, String op, Object expected) {
        if (expected == null) {
            return false;
        }
        if (actual instanceof Number a && expected instanceof Number b) {
            int cmp = Double.compare(a.doubleValue(), b.doubleValue());
            return switch (op) {
                case ">" -> cmp > 0;
                case ">=" -> cmp >= 0;
                case "<" -> cmp < 0;
                case "<=" -> cmp <= 0;
                case "!=" -> cmp != 0;
                default -> cmp == 0;
            };
        }
        String a = String.valueOf(actual);
        String b = String.valueOf(expected);
        return switch (op) {
            case "!=" -> !a.equals(b);
            case ">" -> a.compareTo(b) > 0;
            case ">=" -> a.compareTo(b) >= 0;
            case "<" -> a.compareTo(b) < 0;
            case "<=" -> a.compareTo(b) <= 0;
            default -> a.equals(b);
        };
    }

    private DmnDecision latestDeployed(String tenantId, String key) {
        var query = dmnRepositoryService.createDecisionQuery()
                .decisionKey(key)
                .latestVersion();
        String engineTenant = EngineTenant.engineTenantId(tenantId);
        if (engineTenant == null) {
            query.decisionWithoutTenantId();
        } else {
            query.decisionTenantId(engineTenant);
        }
        return query.singleResult();
    }

    private String requireXml(EngineDefinition definition) {
        if (definition.xml() == null || definition.xml().isBlank()) {
            throw new EngineException(ErrorCodes.XML_MISSING, 400,
                    "Definition '" + definition.key()
                            + "' has no XML to deploy");
        }
        return definition.xml();
    }
}
