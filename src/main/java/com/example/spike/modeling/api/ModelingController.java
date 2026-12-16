package com.example.spike.modeling.api;

import java.util.List;

import com.example.spike.modeling.application.BpmnRuntimeService;
import com.example.spike.modeling.application.DmnRuntimeService;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.modeling.application.ModelingDefinitionService;
import com.example.spike.modeling.application.ModelingJsonCodec;
import com.example.spike.modeling.application.ModelingValidationService;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Modeling API for the DMN/BPMN editors: versioned definition store,
 * content validation, and deploy/start/evaluate against the Flowable
 * engines. Identity headers stand in for OIDC; every operation is scoped
 * to the caller's tenant (another tenant's definition reads as 404).
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class ModelingController {

    private final ModelingDefinitionService definitionService;
    private final ModelingValidationService validationService;
    private final BpmnRuntimeService bpmnRuntimeService;
    private final DmnRuntimeService dmnRuntimeService;
    private final ModelingAccessControl accessControl;
    private final ModelingJsonCodec codec;

    public ModelingController(ModelingDefinitionService definitionService,
                              ModelingValidationService validationService,
                              BpmnRuntimeService bpmnRuntimeService,
                              DmnRuntimeService dmnRuntimeService,
                              ModelingAccessControl accessControl,
                              ModelingJsonCodec codec) {
        this.definitionService = definitionService;
        this.validationService = validationService;
        this.bpmnRuntimeService = bpmnRuntimeService;
        this.dmnRuntimeService = dmnRuntimeService;
        this.accessControl = accessControl;
        this.codec = codec;
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public ModelingDefinition save(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody SaveDefinitionRequest request) {
        String tenantId = accessControl.identity(user, tenant, groups).effectiveTenant();
        return definitionService.save(tenantId, request.type(), request.key(), request.name(),
                request.content(), request.xml());
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public List<ModelingDefinition> list(
            @RequestParam(required = false) String type,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        String tenantId = accessControl.identity(user, tenant, groups).effectiveTenant();
        return definitionService.list(tenantId, type);
    }

    @GetMapping(ApiPaths.DEFINITION)
    public ModelingDefinition get(@PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        String tenantId = accessControl.identity(user, tenant, groups).effectiveTenant();
        return definitionService.getRequired(tenantId, type, key);
    }

    @PostMapping(ApiPaths.VALIDATE)
    public ModelingValidationService.ValidationResult validate(
            @PathVariable String type, @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) ValidateRequest request) {
        accessControl.identity(user, tenant, groups);
        return validationService.validate(type, key,
                request == null ? null : request.content(),
                request == null ? null : request.xml());
    }

    @PostMapping(ApiPaths.BPMN_DEPLOY)
    public BpmnRuntimeService.DeployResult deployBpmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        String tenantId = accessControl.identity(user, tenant, groups).effectiveTenant();
        return bpmnRuntimeService.deploy(tenantId, key);
    }

    @PostMapping(ApiPaths.BPMN_START)
    public BpmnRuntimeService.StartResult startBpmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) VariablesRequest request) {
        String tenantId = accessControl.identity(user, tenant, groups).effectiveTenant();
        return bpmnRuntimeService.start(tenantId, key,
                codec.variables(request == null ? null : request.variables()));
    }

    @PostMapping(ApiPaths.DMN_DEPLOY)
    public DmnRuntimeService.DeployResult deployDmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        String tenantId = accessControl.identity(user, tenant, groups).effectiveTenant();
        return dmnRuntimeService.deploy(tenantId, key);
    }

    @PostMapping(ApiPaths.DMN_EVALUATE)
    public DmnRuntimeService.EvaluateResult evaluateDmn(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) VariablesRequest request) {
        String tenantId = accessControl.identity(user, tenant, groups).effectiveTenant();
        return dmnRuntimeService.evaluate(tenantId, key,
                codec.variables(request == null ? null : request.variables()));
    }
}
