package com.example.spike.modeling.application;

import java.util.Map;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.repository.CmmnDeployment;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.springframework.stereotype.Service;

/**
 * Deploys saved CMMN XML into the Flowable CMMN engine and starts case
 * instances. Deploy always publishes the latest saved XML as a new engine
 * version; start deploys first only when the key is not deployed yet in
 * the caller's tenant. The default tenant deploys/starts with a blank
 * engine tenant (see {@link EngineTenant}), other tenants under their own
 * tenant id, mirroring {@link BpmnRuntimeService}.
 */
// Explicit bean name: the default would clash with Flowable's own
// cmmnRuntimeService bean from CmmnEngineServicesAutoConfiguration.
@Service("modelingCmmnRuntimeService")
public class CmmnRuntimeService {

    public record DeployResult(String deploymentId, String key, int version) {
    }

    public record StartResult(String caseInstanceId, String caseDefinitionKey) {
    }

    private final ModelingDefinitionService definitionService;
    private final CmmnRepositoryService cmmnRepositoryService;
    // Fully qualified: this class shares the Flowable service's simple name.
    private final org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService;

    public CmmnRuntimeService(ModelingDefinitionService definitionService,
                              CmmnRepositoryService cmmnRepositoryService,
                              org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService) {
        this.definitionService = definitionService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
    }

    public DeployResult deploy(String tenantId, String key) {
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.CMMN, key);
        String xml = requireXml(definition);
        try {
            var builder = cmmnRepositoryService.createDeployment()
                    .name(key)
                    .addString(key + ".cmmn", xml);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            CmmnDeployment deployment = builder.deploy();
            CaseDefinition deployed = cmmnRepositoryService.createCaseDefinitionQuery()
                    .deploymentId(deployment.getId())
                    .caseDefinitionKey(key)
                    .singleResult();
            int version = deployed == null ? definition.version() : deployed.getVersion();
            return new DeployResult(deployment.getId(), key, version);
        } catch (ModelingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "CMMN deploy failed for '" + key + "': " + e.getMessage());
        }
    }

    public StartResult start(String tenantId, String key, Map<String, Object> variables) {
        // 404 for another tenant's (or a missing) definition before touching the engine.
        definitionService.getRequired(tenantId, ModelingTypes.CMMN, key);
        if (latestDeployed(tenantId, key) == null) {
            deploy(tenantId, key);
        }
        try {
            var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                    .caseDefinitionKey(key)
                    .variables(variables == null ? Map.of() : variables);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            CaseInstance instance = builder.start();
            return new StartResult(instance.getId(), instance.getCaseDefinitionKey());
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.START_FAILED, 422,
                    "Case start failed for '" + key + "': " + e.getMessage());
        }
    }

    private CaseDefinition latestDeployed(String tenantId, String key) {
        var query = cmmnRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey(key)
                .latestVersion();
        String engineTenant = EngineTenant.engineTenantId(tenantId);
        if (engineTenant == null) {
            query.caseDefinitionWithoutTenantId();
        } else {
            query.caseDefinitionTenantId(engineTenant);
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
