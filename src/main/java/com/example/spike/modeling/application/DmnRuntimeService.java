package com.example.spike.modeling.application;

import java.util.List;
import java.util.Map;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefaults;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import org.flowable.dmn.api.DmnDecision;
import org.flowable.dmn.api.DmnDecisionService;
import org.flowable.dmn.api.DmnDeployment;
import org.flowable.dmn.api.DmnRepositoryService;
import org.flowable.dmn.api.ExecuteDecisionBuilder;
import org.springframework.stereotype.Service;

/**
 * Deploys saved DMN XML into the Flowable DMN engine and evaluates it.
 * Deploy always publishes the latest saved XML as a new engine version;
 * evaluate (and {@link #ensureDeployed}) deploy first only when the key
 * is not deployed yet in the caller's tenant.
 */
@Service
public class DmnRuntimeService {

    public record DeployResult(String deploymentId, String key, int version) {
    }

    public record EvaluateResult(List<Map<String, Object>> results,
                                 Map<String, Object> result) {
    }

    private final ModelingDefinitionService definitionService;
    private final DmnRepositoryService dmnRepositoryService;
    private final DmnDecisionService dmnDecisionService;
    private final DmnDecisionServiceCompiler decisionServiceCompiler;

    public DmnRuntimeService(ModelingDefinitionService definitionService,
                             DmnRepositoryService dmnRepositoryService,
                             DmnDecisionService dmnDecisionService,
                             DmnDecisionServiceCompiler decisionServiceCompiler) {
        this.definitionService = definitionService;
        this.dmnRepositoryService = dmnRepositoryService;
        this.dmnDecisionService = dmnDecisionService;
        this.decisionServiceCompiler = decisionServiceCompiler;
    }

    public DeployResult deploy(String tenantId, String key) {
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.DMN, key);
        // Stored XML keeps the standard decisionService; the deploy copy
        // drops it or the engine registers no decision by key.
        String xml = decisionServiceCompiler.compile(requireXml(definition));
        try {
            var builder = dmnRepositoryService.createDeployment()
                    .name(key)
                    .addString(key + ".dmn.xml", xml);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            DmnDeployment deployment = builder.deploy();
            if (engineTenant == null) {
                // Default tenant deploys blank for BPMN/Work, but CMMN
                // cases deploy under the explicit "default" tenant and a
                // CMMN decision task resolves the decision in the case
                // tenant with no blank-tenant fallback. Deploy a second
                // copy under the explicit tenant so both resolve.
                dmnRepositoryService.createDeployment()
                        .name(key)
                        .addString(key + ".dmn.xml", xml)
                        .tenantId(ModelingDefaults.DEFAULT_TENANT)
                        .deploy();
            }
            DmnDecision deployed = dmnRepositoryService.createDecisionQuery()
                    .deploymentId(deployment.getId())
                    .decisionKey(key)
                    .singleResult();
            int version = deployed == null ? definition.version() : deployed.getVersion();
            return new DeployResult(deployment.getId(), key, version);
        } catch (ModelingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "DMN deploy failed for '" + key + "': " + e.getMessage());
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
    public void ensureDeployed(String tenantId, String key) {
        // 404 for another tenant's (or a missing) model before
        // touching the engine: fail-closed, no cross-tenant deploy.
        definitionService.getRequired(tenantId, ModelingTypes.DMN, key);
        if (!deployedInEngineTenants(tenantId, key)) {
            deploy(tenantId, key);
        }
    }

    private boolean deployedInEngineTenants(String tenantId,
                                            String key) {
        if (!EngineTenant.isDefault(tenantId)) {
            return latestDeployed(tenantId, key) != null;
        }
        return latestDeployed(tenantId, key) != null
                && dmnRepositoryService.createDecisionQuery()
                        .decisionKey(key)
                        .decisionTenantId(ModelingDefaults.DEFAULT_TENANT)
                        .count() > 0;
    }

    /**
     * Evaluates one decision inside a DMN model: {@code decisionId}
     * null/blank means the main decision (key = model key), otherwise
     * the named sub-decision of the same DMN XML, through the real
     * engine. Partial: decision ids are engine-global per tenant, so
     * two DMN models declaring the same decision id collide (the
     * latest deployed wins) — recorded in the status doc.
     */
    public EvaluateResult evaluateDecision(String tenantId, String key,
                                           String decisionId,
                                           Map<String, Object> variables) {
        definitionService.getRequired(tenantId, ModelingTypes.DMN, key);
        String decisionKey = decisionId == null || decisionId.isBlank()
                ? key : decisionId.trim();
        ensureDeployed(tenantId, key);
        if (latestDeployed(tenantId, decisionKey) == null) {
            throw new ModelingException(ErrorCodes.EVALUATE_FAILED, 422,
                    "DMN model '" + key + "' has no decision '"
                            + decisionKey + "'");
        }
        try {
            ExecuteDecisionBuilder builder = dmnDecisionService
                    .createExecuteDecisionBuilder()
                    .decisionKey(decisionKey)
                    .variables(variables);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            List<Map<String, Object>> results = builder.execute();
            Map<String, Object> result = results == null
                    || results.isEmpty() ? null : results.get(0);
            return new EvaluateResult(
                    results == null ? List.of() : results, result);
        } catch (ModelingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.EVALUATE_FAILED, 422,
                    "DMN evaluate failed for decision '" + decisionKey
                            + "' of '" + key + "': " + e.getMessage());
        }
    }

    /** Decision ids declared in the DMN XML (editor picker/validate). */
    public List<String> decisionIds(String tenantId, String key) {
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.DMN, key);
        String xml = definition.xml();
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        List<String> ids = new java.util.ArrayList<>();
        var matcher = java.util.regex.Pattern
                .compile("<(?:[A-Za-z0-9_]+:)?decision\\s[^>]*\\bid=\"([^\"]+)\"")
                .matcher(xml);
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        return ids;
    }

    public EvaluateResult evaluate(String tenantId, String key, Map<String, Object> variables) {
        // 404 for another tenant's (or a missing) definition before touching the engine.
        ensureDeployed(tenantId, key);
        try {
            ExecuteDecisionBuilder builder = dmnDecisionService.createExecuteDecisionBuilder()
                    .decisionKey(key)
                    .variables(variables);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            List<Map<String, Object>> results = builder.execute();
            Map<String, Object> result = results == null || results.isEmpty()
                    ? null : results.get(0);
            return new EvaluateResult(results == null ? List.of() : results, result);
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.EVALUATE_FAILED, 422,
                    "DMN evaluate failed for '" + key + "': " + e.getMessage());
        }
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

    private String requireXml(ModelingDefinition definition) {
        if (definition.xml() == null || definition.xml().isBlank()) {
            throw new ModelingException(ErrorCodes.XML_MISSING, 400,
                    "Definition '" + definition.key() + "' has no XML to deploy");
        }
        return definition.xml();
    }
}
