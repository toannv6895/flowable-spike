package com.example.spike.design.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.example.spike.design.api.InstanceAccess;
import com.example.spike.design.api.VersionedModelException;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Component;

/**
 * {@link InstanceAccess} engine impl (step 8a-4): tenant-scoped read
 * access to running CMMN/BPMN instances for the businessApi
 * get/search operations and test assertions. The default tenant
 * deploys BPMN with a blank engine tenant and CMMN under "default";
 * both read as the default tenant (same rule as the modeling
 * module).
 */
@Component
public class EngineInstanceAccess implements InstanceAccess {

    private final RuntimeService bpmnRuntime;
    private final CmmnRuntimeService cmmnRuntime;

    public EngineInstanceAccess(RuntimeService bpmnRuntime,
                          CmmnRuntimeService cmmnRuntime) {
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
    }

    static boolean isDefaultTenant(String tenant) {
        return tenant == null || tenant.isBlank()
                || "default".equals(tenant);
    }

    static boolean tenantMatches(String tenant, String engineTenant) {
        if (isDefaultTenant(tenant)) {
            return engineTenant == null || engineTenant.isBlank()
                    || "default".equals(engineTenant);
        }
        return tenant.equals(engineTenant);
    }

    /** One instance by correlation; 404 when absent/other tenant. */
    @Override
    public InstanceView get(String tenant, String targetType,
                            String definitionKey, String correlationType,
                            String correlationValue) {
        List<InstanceView> all = list(tenant, targetType, definitionKey);
        for (InstanceView view : all) {
            String actual = "businessKey".equals(correlationType)
                    ? view.businessKey() : view.id();
            if (correlationValue != null
                    && correlationValue.equals(actual)) {
                return view;
            }
        }
        throw VersionedModelException.notFound("Instance",
                correlationValue);
    }

    /** Running instances of one definition in the tenant. */
    @Override
    public List<InstanceView> list(String tenant, String targetType,
                                   String definitionKey) {
        List<InstanceView> views = new ArrayList<>();
        if ("cmmn".equals(targetType)) {
            for (CaseInstance instance : cmmnRuntime
                    .createCaseInstanceQuery()
                    .caseDefinitionKey(definitionKey).list()) {
                if (!tenantMatches(tenant, instance.getTenantId())) {
                    continue;
                }
                views.add(new InstanceView(instance.getId(),
                        instance.getCaseDefinitionKey(),
                        instance.getBusinessKey(), instance.getState(),
                        InstanceAccess.jsonSafe(cmmnRuntime.getVariables(
                                instance.getId()))));
            }
        } else {
            for (ProcessInstance instance : bpmnRuntime
                    .createProcessInstanceQuery()
                    .processDefinitionKey(definitionKey).list()) {
                if (!tenantMatches(tenant, instance.getTenantId())) {
                    continue;
                }
                views.add(new InstanceView(instance.getId(),
                        instance.getProcessDefinitionKey(),
                        instance.getBusinessKey(),
                        instance.isEnded() ? "completed" : "active",
                        InstanceAccess.jsonSafe(bpmnRuntime.getVariables(
                                instance.getId()))));
            }
        }
        views.sort(Comparator.comparing(InstanceView::id));
        return views;
    }

    @Override
    public Map<String, Object> variables(String tenant,
                                         String targetType,
                                         String instanceId) {
        try {
            Map<String, Object> variables = "cmmn".equals(targetType)
                    ? cmmnRuntime.getVariables(instanceId)
                    : bpmnRuntime.getVariables(instanceId);
            return InstanceAccess.jsonSafe(variables);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    @Override
    public boolean exists(String tenant, String targetType,
                          String instanceId) {
        if ("cmmn".equals(targetType)) {
            CaseInstance instance = cmmnRuntime
                    .createCaseInstanceQuery()
                    .caseInstanceId(instanceId).singleResult();
            return instance != null
                    && tenantMatches(tenant, instance.getTenantId());
        }
        ProcessInstance instance = bpmnRuntime
                .createProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        return instance != null
                && tenantMatches(tenant, instance.getTenantId());
    }

    @Override
    public void delete(String tenant, String targetType,
                       String instanceId) {
        try {
            if ("cmmn".equals(targetType)) {
                cmmnRuntime.terminateCaseInstance(instanceId);
            } else {
                bpmnRuntime.deleteProcessInstance(instanceId,
                        "model test cleanup");
            }
        } catch (RuntimeException ignored) {
            // Already ended: nothing to clean up.
        }
    }
}
