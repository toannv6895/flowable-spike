package com.example.spike.work.application;

import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.security.abac.AbacResourceService;
import com.example.spike.sla.api.SlaSummaryView;
import com.example.spike.sla.application.SlaSummaryService;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.work.domain.WorkDefaults;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Running process/case instances of the caller's tenant (blank Flowable
 * tenant reads as the default tenant), oldest first. {@code name} is the
 * instance name, falling back to the definition name when the instance is
 * unnamed. Each row carries {@code sla}: the process-scope (BPMN) or
 * case-scope (CASE) SLA indicator summary ({@link SlaSummaryView}), or null
 * when the instance has no SLA.
 */
@Service
public class WorkInstanceService {

    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final SecurityPolicyService securityPolicies;
    private final AbacResourceService abacResources;
    private final CanonicalMembershipService membership;
    private final SlaInstanceRepository slaInstanceRepository;
    private final SlaSummaryService slaSummaryService;

    public WorkInstanceService(RuntimeService runtimeService, RepositoryService repositoryService,
                               CmmnRuntimeService cmmnRuntimeService,
                               CmmnRepositoryService cmmnRepositoryService,
                               SecurityPolicyService securityPolicies,
                               AbacResourceService abacResources,
                               CanonicalMembershipService membership,
                               SlaInstanceRepository slaInstanceRepository,
                               SlaSummaryService slaSummaryService) {
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.membership = membership;
        this.slaInstanceRepository = slaInstanceRepository;
        this.slaSummaryService = slaSummaryService;
    }

    public Map<String, Object> processInstances(String tenantId) {
        return processInstances(tenantId, null, java.util.Set.of());
    }

    /** ABAC view-filtered: policy-denied instances are hidden. */
    public Map<String, Object> processInstances(String tenantId,
                                                String userId,
                                                java.util.Set<String> groups) {
        String tenant = effectiveTenant(tenantId);
        Map<String, String> definitionNames = new HashMap<>();
        List<ProcessInstance> instances = runtimeService.createProcessInstanceQuery().list().stream()
                .filter(i -> tenant.equals(effectiveTenant(i.getTenantId())))
                .sorted(Comparator.comparing(ProcessInstance::getStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        java.util.Set<String> effective = effectiveGroups(tenant, userId, groups);
        List<Map<String, Object>> items = instances.stream()
                .filter(i -> {
                    var resource = abacResources.forProcess(tenant, i);
                    return resource.policyKeys().isEmpty()
                            || securityPolicies.allowsPermission(tenant,
                                    userId, effective,
                                    resource.policyKeys(), "process.view",
                                    resource);
                })
                .map(i -> processView(tenant, i, definitionNames)).toList();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        return view;
    }

    public Map<String, Object> caseInstances(String tenantId) {
        return caseInstances(tenantId, null, java.util.Set.of());
    }

    public Map<String, Object> caseInstances(String tenantId, String userId,
                                             java.util.Set<String> groups) {
        String tenant = effectiveTenant(tenantId);
        Map<String, String> definitionNames = new HashMap<>();
        List<CaseInstance> instances = cmmnRuntimeService.createCaseInstanceQuery().list().stream()
                .filter(i -> tenant.equals(effectiveTenant(i.getTenantId())))
                .sorted(Comparator.comparing(CaseInstance::getStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        java.util.Set<String> effective = effectiveGroups(tenant, userId, groups);
        List<Map<String, Object>> items = instances.stream()
                .filter(i -> {
                    var resource = abacResources.forCase(tenant, i);
                    return resource.policyKeys().isEmpty()
                            || securityPolicies.allowsPermission(tenant,
                                    userId, effective,
                                    resource.policyKeys(), "case.view",
                                    resource);
                })
                .map(i -> caseView(tenant, i, definitionNames)).toList();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        return view;
    }

    private Map<String, Object> processView(String tenant, ProcessInstance instance,
                                            Map<String, String> definitionNames) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", instance.getId());
        item.put("processDefinitionKey", instance.getProcessDefinitionKey());
        item.put("name", instance.getName() != null && !instance.getName().isBlank()
                ? instance.getName()
                : definitionNames.computeIfAbsent(instance.getProcessDefinitionId(),
                        this::processDefinitionName));
        item.put("startTime", iso(instance.getStartTime()));
        item.put("status", instance.isSuspended() ? "suspended" : "running");
        item.put("definitionKey", instance.getProcessDefinitionKey());
        item.put("businessKey", instance.getBusinessKey());
        item.put("startedBy", instance.getStartUserId());
        item.put("sla", slaView(tenant, ScopeTypes.BPMN, instance.getId()));
        return item;
    }

    private Map<String, Object> caseView(String tenant, CaseInstance instance,
                                         Map<String, String> definitionNames) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", instance.getId());
        item.put("caseDefinitionKey", instance.getCaseDefinitionKey());
        item.put("name", instance.getName() != null && !instance.getName().isBlank()
                ? instance.getName()
                : definitionNames.computeIfAbsent(instance.getCaseDefinitionId(),
                        this::caseDefinitionName));
        item.put("startTime", iso(instance.getStartTime()));
        item.put("status", instance.getState() == null
                ? "running" : instance.getState().toLowerCase());
        item.put("definitionKey", instance.getCaseDefinitionKey());
        item.put("businessKey", instance.getBusinessKey());
        item.put("startedBy", instance.getStartUserId());
        item.put("sla", slaView(tenant, ScopeTypes.CASE, instance.getId()));
        return item;
    }

    /** Scope SLA summary; another tenant's SLA instance reads as none. */
    private SlaSummaryView slaView(String tenant, String scopeType, String scopeId) {
        return slaInstanceRepository
                .findFirstByScopeTypeAndScopeIdOrderByIdDesc(scopeType, scopeId)
                .filter(instance -> tenant.equals(effectiveTenant(instance.getTenantId())))
                .map(slaSummaryService::summarize)
                .orElse(null);
    }

    private String processDefinitionName(String processDefinitionId) {
        ProcessDefinition definition = processDefinitionId == null ? null
                : repositoryService.createProcessDefinitionQuery()
                        .processDefinitionId(processDefinitionId).singleResult();
        return definition == null ? null : definition.getName();
    }

    private String caseDefinitionName(String caseDefinitionId) {
        CaseDefinition definition = caseDefinitionId == null ? null
                : cmmnRepositoryService.createCaseDefinitionQuery()
                        .caseDefinitionId(caseDefinitionId).singleResult();
        return definition == null ? null : definition.getName();
    }

    private java.util.Set<String> effectiveGroups(String tenant,
                                                  String userId,
                                                  java.util.Set<String> groups) {
        java.util.Set<String> effective = new java.util.LinkedHashSet<>(
                groups == null ? java.util.Set.of() : groups);
        effective.addAll(membership.authoritiesForUser(tenant, userId));
        return effective;
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? WorkDefaults.DEFAULT_TENANT : tenantId;
    }

    private String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }
}
