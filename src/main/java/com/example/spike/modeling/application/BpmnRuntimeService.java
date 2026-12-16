package com.example.spike.modeling.application;

import java.util.Map;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Deploys saved BPMN XML into the Flowable process engine and starts
 * instances. Deploy always publishes the latest saved XML as a new engine
 * version; start deploys first only when the key is not deployed yet in
 * the caller's tenant.
 */
@Service
public class BpmnRuntimeService {

    public record DeployResult(String deploymentId, String key, int version) {
    }

    public record StartResult(String processInstanceId, String processDefinitionKey) {
    }

    private final ModelingDefinitionService definitionService;
    private final LinkEventCompiler linkEventCompiler;
    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;

    public BpmnRuntimeService(ModelingDefinitionService definitionService,
                              LinkEventCompiler linkEventCompiler,
                              RepositoryService repositoryService,
                              RuntimeService runtimeService) {
        this.definitionService = definitionService;
        this.linkEventCompiler = linkEventCompiler;
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
    }

    public DeployResult deploy(String tenantId, String key) {
        ModelingDefinition definition = definitionService.getRequired(
                tenantId, ModelingTypes.BPMN, key);
        // Link events are standard BPMN but the OSS parser rejects them;
        // compile throw/catch pairs into direct flows for deploy only.
        String xml = linkEventCompiler.compile(requireXml(definition));
        try {
            var builder = repositoryService.createDeployment()
                    .name(key)
                    .addString(key + ".bpmn20.xml", xml);
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            if (engineTenant != null) {
                builder.tenantId(engineTenant);
            }
            Deployment deployment = builder.deploy();
            ProcessDefinition deployed = repositoryService.createProcessDefinitionQuery()
                    .deploymentId(deployment.getId())
                    .processDefinitionKey(key)
                    .singleResult();
            int version = deployed == null ? definition.version() : deployed.getVersion();
            return new DeployResult(deployment.getId(), key, version);
        } catch (ModelingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "BPMN deploy failed for '" + key + "': " + e.getMessage());
        }
    }

    public StartResult start(String tenantId, String key, Map<String, Object> variables) {
        // 404 for another tenant's (or a missing) definition before touching the engine.
        definitionService.getRequired(tenantId, ModelingTypes.BPMN, key);
        if (latestDeployed(tenantId, key) == null) {
            deploy(tenantId, key);
        }
        try {
            String engineTenant = EngineTenant.engineTenantId(tenantId);
            ProcessInstance instance = engineTenant == null
                    ? runtimeService.startProcessInstanceByKey(key, variables)
                    : runtimeService.startProcessInstanceByKeyAndTenantId(key, variables, engineTenant);
            return new StartResult(instance.getId(), instance.getProcessDefinitionKey());
        } catch (RuntimeException e) {
            throw new ModelingException(ErrorCodes.START_FAILED, 422,
                    "Process start failed for '" + key + "': " + e.getMessage());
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

    private String requireXml(ModelingDefinition definition) {
        if (definition.xml() == null || definition.xml().isBlank()) {
            throw new ModelingException(ErrorCodes.XML_MISSING, 400,
                    "Definition '" + definition.key() + "' has no XML to deploy");
        }
        return definition.xml();
    }
}
