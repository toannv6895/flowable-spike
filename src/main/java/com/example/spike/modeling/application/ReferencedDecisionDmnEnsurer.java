package com.example.spike.modeling.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.decisionservice.application.DecisionServiceDefinitionService;
import com.example.spike.decisionservice.domain.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import com.example.spike.notification.application.SrReferenceKeyResolver;
import org.flowable.common.engine.api.variable.VariableContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Ensures the DMN tables behind a model's sr:reference decision
 * services are deployed in the tenant <em>before</em> a BPMN/CMMN
 * deploy or start engine command runs (W2-BPMN-REV-IDREF19,
 * ERR-003): the decision seed materialises by direct save with
 * no DMN deploy, so in a tenant carrying the {@code loanDecision}
 * DMN definition but no explicit DMN deploy, validate was clean
 * and deploy succeeded while start failed with "deployed
 * without a decision" — the auto-deploy inside the delegate's
 * engine transaction cannot see the decision it just deployed.
 * Direct evaluate (outside an engine command) already
 * auto-deploys and works.
 *
 * <p>Ordering (MRR-316 / IDREF49, §7.2): deploy callers run
 * the engine deploy first and ensure only after it succeeds
 * (deleting the new deployment if ensure then fails); start
 * callers ensure tracked and roll back the promotions this
 * ensure created when the engine start fails. An error
 * response never leaves a DMN promoted behind it.
 *
 * <p>Root-fix bounds (MRR-282 / IDREF25): ensuring is
 * {@link DmnRuntimeService#deployIfAbsentTracked} only — a DMN that
 * already has a deployed version is left exactly as deployed,
 * so a newer draft is never silently promoted and an invalid
 * draft never blocks deploy/start while the deployed table
 * runs. An expression key is resolved against the start
 * variables and only the resolved service's DMN is ensured;
 * without variables (deploy time) or when the expression reads
 * a variable set later in the flow, nothing is ensured here —
 * the delegate resolves it at runtime and fails clearly there
 * if it names nothing, instead of this ensurer guessing the
 * seed service. Tenant-scoped throughout; a referenced DMN
 * with no definition in the tenant is left to validate/start
 * to name, never deployed from another tenant.
 */
@Component
public class ReferencedDecisionDmnEnsurer {

    private static final Logger LOG =
            LoggerFactory.getLogger(ReferencedDecisionDmnEnsurer.class);

    private final DecisionServiceDefinitionRepository decisions;
    private final ModelingDefinitionRepository definitions;
    private final DmnRuntimeService dmnRuntime;
    private final SrReferenceKeyResolver keyResolver;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ReferencedDecisionDmnEnsurer(
            DecisionServiceDefinitionRepository decisions,
            ModelingDefinitionRepository definitions,
            DmnRuntimeService dmnRuntime,
            SrReferenceKeyResolver keyResolver) {
        this.decisions = decisions;
        this.definitions = definitions;
        this.dmnRuntime = dmnRuntime;
        this.keyResolver = keyResolver;
    }

    /**
     * Per-tenant lock around a deploy/start engine command and
     * its ensure/rollback (MRR-330 / IDREF58): two concurrent
     * starts in one tenant sharing an undeployed DMN raced —
     * A promoted, B saw it deployed and started successfully,
     * then A failed and its rollback deleted the DMN B's
     * instance still needs at the decision task. Serialising
     * deploy/start per tenant makes ensure+command+rollback
     * atomic against each other: B ensures only after A's
     * rollback finished and re-promotes for itself. Other
     * tenants run in parallel; the lock is reentrant so a
     * BPMN start auto-deploy (MRR-329) nests inside it.
     * Callers hold it for the whole deploy/start, not just
     * the ensure, or the race reopens between ensure and
     * engine command.
     */
    private final TenantDeployLock tenantLock =
            new TenantDeployLock();

    /**
     * Acquire the per-tenant deploy/start lock (IDREF58/61).
     * The lock itself lives in {@link TenantDeployLock},
     * shared with the DMN deploy/evaluate paths, so a
     * rollback here cannot delete a promotion an explicit
     * DMN deploy or evaluate just reported successful.
     */
    public AutoCloseable acquireTenantLock(String tenantId) {
        return tenantLock.acquire(tenantId);
    }

    /**
     * Ensure tracked at deploy time (no variables to resolve
     * against). There is deliberately no untracked ensure
     * (MRR-326 / IDREF54): every caller that can fail after
     * ensuring must be able to roll the promotion back.
     */
    public List<String> ensureForXmlTracked(String tenantId,
                                            String xml) {
        return ensureForXmlTracked(tenantId, xml, Map.of());
    }

    /**
     * Ensure, returning the DMN deployment ids this call
     * created (MRR-316 / IDREF49) so a start caller can roll
     * the promotion back when the engine start then fails. A
     * partial ensure failure rolls back its own creations
     * before rethrowing — never half-promoted on an error.
     */
    public List<String> ensureForXmlTracked(String tenantId,
            String xml, Map<String, Object> variables) {
        // MRR-308 / IDREF42: the gate must cover every governing
        // shape the extractor reads — decisionRef-only (CMMN
        // decisionTask) and implementation-only
        // (businessRuleTask) included, or their DMN is never
        // ensured and start fails not-deployed.
        if (tenantId == null || xml == null
                || (!xml.contains("decisionServiceKey")
                        && !xml.contains("decisionKey")
                        && !xml.contains("decisionRef")
                        && !xml.contains("implementation")
                        && !xml.contains(
                                "decisionTableReferenceKey"))) {
            return List.of();
        }
        Set<String> dmnKeys = new LinkedHashSet<>();
        for (String serviceKey : decisionServiceKeys(xml)) {
            String resolved = resolveKey(tenantId, serviceKey,
                    variables);
            if (resolved != null) {
                dmnKeys.addAll(dmnKeysBehind(tenantId, resolved));
            }
        }
        // REG-RUNTIME2 guard (live dev2): a DMN task naming its
        // table directly (field/sr decisionKey) has the same
        // not-deployed failure as a decision service — ensure the
        // table itself, deploy-if-absent only (IDREF19/25).
        for (String tableKey : decisionTableKeys(xml)) {
            String resolved = resolveKey(tenantId, tableKey,
                    variables);
            if (resolved != null) {
                dmnKeys.add(resolved);
            }
        }
        List<String> created = new java.util.ArrayList<>();
        try {
            for (String dmnKey : dmnKeys) {
                boolean defined = definitions
                        .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                                tenantId, ModelingTypes.DMN, dmnKey)
                        .isPresent();
                if (defined) {
                    var tracked = dmnRuntime
                            .deployIfAbsentTracked(tenantId, dmnKey);
                    if (tracked != null
                            && tracked.createdDeploymentIds()
                                    != null) {
                        created.addAll(
                                tracked.createdDeploymentIds());
                    }
                }
            }
        } catch (RuntimeException e) {
            rollbackPromotions(created);
            throw e;
        }
        return List.copyOf(created);
    }

    /** Undo promotions an ensure created (IDREF49). */
    public void rollbackPromotions(List<String> deploymentIds) {
        if (deploymentIds != null && !deploymentIds.isEmpty()) {
            dmnRuntime.deleteDeployments(deploymentIds);
        }
    }

    /**
     * Plain key as-is; expression key resolved against the start
     * variables, or null when it cannot be resolved yet (no
     * variables at deploy time, or it reads a variable an
     * earlier task sets) — never a guessed seed service.
     */
    private String resolveKey(String tenantId, String serviceKey,
                              Map<String, Object> variables) {
        if (!SrReferenceKeySyntax.isExpression(serviceKey)) {
            return serviceKey;
        }
        if (variables == null || variables.isEmpty()) {
            return null;
        }
        try {
            return keyResolver.resolve(serviceKey,
                    variableScope(tenantId, variables),
                    "decision service");
        } catch (IllegalStateException e) {
            LOG.debug("decision service expression {} not "
                    + "resolvable at start, delegate resolves it "
                    + "at runtime: {}", serviceKey, e.getMessage());
            return null;
        }
    }

    private static VariableContainer variableScope(
            String tenantId, Map<String, Object> variables) {
        return new VariableContainer() {
            @Override
            public boolean hasVariable(String name) {
                return variables.containsKey(name);
            }

            @Override
            public Object getVariable(String name) {
                return variables.get(name);
            }

            @Override
            public void setVariable(String name, Object value) {
                throw new UnsupportedOperationException(
                        "read-only start variables");
            }

            @Override
            public void setTransientVariable(String name,
                                             Object value) {
                throw new UnsupportedOperationException(
                        "read-only start variables");
            }

            @Override
            public String getTenantId() {
                return tenantId;
            }

            @Override
            public Set<String> getVariableNames() {
                return variables.keySet();
            }
        };
    }

    /**
     * Decision service keys on elements the deploy compiler
     * rewrites to the decision delegate (MRR-302 / IDREF36):
     * the same sr decisionServiceKey on a userTask, startEvent
     * or process is metadata the engine never runs, and ensuring
     * it would promote a draft DMN when an unrelated model
     * deploys (§7.2).
     */
    private Set<String> decisionServiceKeys(String xml) {
        Set<String> keys = new LinkedHashSet<>();
        try {
            var document = XmlDom.parse(xml);
            String documentKind = ModelTypeTaskCompiler
                    .documentKind(document);
            for (var element : XmlDom.allElements(document)) {
                if (!ModelTypeTaskCompiler.isModelElement(element)
                        || ModelTypeTaskCompiler
                                .foreignModelElement(element,
                                        documentKind)
                        || ModelTypeTaskCompiler
                                .hasExtensionAncestor(element)
                        || !ModelTypeTaskCompiler.SUPPORTED_ELEMENTS
                                .contains(element.getLocalName())) {
                    continue;
                }
                // Merged references (IDREF29); an element with
                // conflicting duplicates is the validator/compiler's
                // 422 to name — never ensure an ambiguous key.
                if (!ModelTypeTaskCompiler
                        .srReferenceConflicts(element).isEmpty()) {
                    continue;
                }
                String key = ModelTypeTaskCompiler
                        .srReference(element)
                        .get("decisionServiceKey");
                if (key != null && !key.isBlank()) {
                    keys.add(key.trim());
                }
            }
        } catch (Exception e) {
            // Malformed XML is validate/deploy's error to name.
            return Set.of();
        }
        return keys;
    }

    /**
     * Governing decision table keys only (MRR-302 / IDREF36),
     * through the shared extractor: serviceTask type=dmn field,
     * businessRuleTask governing key, CMMN decisionTask
     * decisionRef. An sr decisionKey / field / attribute on a
     * userTask, startEvent or process is metadata — ensuring it
     * deployIfAbsentTracked-promoted a draft DMN on an unrelated
     * deploy. Conflicting duplicate fields are the validator's
     * 422 to name, never an ambiguous ensure.
     */
    private Set<String> decisionTableKeys(String xml) {
        Set<String> keys = new LinkedHashSet<>();
        try {
            var document = XmlDom.parse(xml);
            String documentKind = ModelTypeTaskCompiler
                    .documentKind(document);
            for (var element : XmlDom.allElements(document)) {
                var reference = ModelTypeTaskCompiler
                        .decisionReference(element);
                if (reference.conflict()
                        // MRR-334 / IDREF62: a task running a
                        // delegate (decision service /
                        // notification / audit) never runs its
                        // governing table — the compiler
                        // rewrites it to the delegate — so
                        // ensuring the table only promoted a
                        // draft DMN as a side effect (§7.2).
                        // The decision service behind a
                        // decisionServiceKey is ensured through
                        // decisionServiceKeys, not the table.
                        || ModelTypeTaskCompiler
                                .delegateKind(element)
                        || ModelTypeTaskCompiler
                                .foreignModelElement(element,
                                        documentKind)
                        || !reference.governingElement()
                        // MRR-321/322 / IDREF52: a governing
                        // shape in the wrong model is the
                        // validator's block, never an ensure.
                        || ModelTypeTaskCompiler.wrongModelDecision(
                                documentKind, reference, false)) {
                    continue;
                }
                keys.add(reference.governingTableKey().trim());
            }
        } catch (Exception e) {
            return Set.of();
        }
        return keys;
    }

    private Set<String> dmnKeysBehind(String tenantId,
            String serviceKey) {
        List<DecisionServiceDefinitionEntity> versions = decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenantId, serviceKey);
        if (versions == null || versions.isEmpty()
                || versions.get(0).isDeleted()) {
            return DecisionServiceConstants.SEED_KEY.equals(serviceKey)
                    ? Set.of(DecisionServiceConstants.SEED_DMN_KEY)
                    : Set.of();
        }
        Set<String> dmnKeys = new LinkedHashSet<>();
        try {
            var content = objectMapper.readTree(
                    versions.get(0).getContentJson());
            for (var entry : DecisionServiceDefinitionService
                    .entries(content)) {
                if (entry.decisionKey() != null) {
                    dmnKeys.add(entry.decisionKey());
                }
            }
        } catch (RuntimeException e) {
            // Unreadable stored content surfaces at evaluate.
            return Set.of();
        }
        return dmnKeys;
    }
}
