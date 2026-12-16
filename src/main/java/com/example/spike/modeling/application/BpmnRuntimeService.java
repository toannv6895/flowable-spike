package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        requireDeployable(definition);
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

    /**
     * Modeling-only / engine-unsupported elements (multiple event,
     * choreography, conversation, complex gateway, business rule task)
     * vẽ/import/export được nhưng Flowable OSS không execute — chặn
     * deploy rõ ràng thay vì để engine parse lỗi khó hiểu. Quét cả
     * content graph lẫn XML (definition lưu chỉ có XML qua API).
     */
    private void requireDeployable(ModelingDefinition definition) {
        List<String> blocked = new ArrayList<>();
        var content = definition.content();
        if (content != null && content.hasNonNull("nodes")
                && content.get("nodes").isArray()) {
            for (var node : content.get("nodes")) {
                String type = node.hasNonNull("type")
                        ? node.get("type").asText("") : "";
                String normalized = type.substring(type.lastIndexOf(':') + 1)
                        .toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
                if (BpmnValidator.MODELING_ONLY_TYPES.contains(normalized)
                        || BpmnValidator.ENGINE_UNSUPPORTED_TYPES
                                .contains(normalized)) {
                    String id = node.hasNonNull("id")
                            ? node.get("id").asText("") : "?";
                    blocked.add(type + " '" + id + "'");
                }
            }
        }
        if (blocked.isEmpty() && definition.xml() != null) {
            blocked.addAll(blockedXmlElements(definition.xml()));
        }
        if (!blocked.isEmpty()) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "BPMN deploy blocked for '" + definition.key()
                            + "': modeling-only/engine-unsupported elements "
                            + blocked + " are not executed by the engine; "
                            + "remove or replace them before deploying");
        }
    }

    private List<String> blockedXmlElements(String xml) {
        List<String> blocked = new ArrayList<>();
        for (String element : List.of("complexGateway", "businessRuleTask",
                "choreographyTask", "subChoreography", "callChoreography",
                "conversation", "subConversation", "callConversation")) {
            if (Pattern.compile("<[A-Za-z0-9_]+:" + element + "[\\s>]")
                    .matcher(xml).find()) {
                blocked.add(element);
            }
        }
        if (xml.contains("parallelMultiple=\"true\"")) {
            blocked.add("parallelMultipleCatch");
        }
        // Multiple event trong XML: event chứa >1 event definition.
        Matcher events = Pattern.compile(
                "<[A-Za-z0-9_]+:(startEvent|intermediateCatchEvent"
                        + "|boundaryEvent)\\b[^>]*>(.*?)"
                        + "</[A-Za-z0-9_]+:\\1>",
                Pattern.DOTALL).matcher(xml);
        while (events.find()) {
            long definitions = Pattern.compile("EventDefinition")
                    .matcher(events.group(2)).results().count();
            if (definitions > 1) {
                blocked.add("multipleEvent");
                break;
            }
        }
        return blocked;
    }

    private String requireXml(ModelingDefinition definition) {
        if (definition.xml() == null || definition.xml().isBlank()) {
            throw new ModelingException(ErrorCodes.XML_MISSING, 400,
                    "Definition '" + definition.key() + "' has no XML to deploy");
        }
        return definition.xml();
    }
}
