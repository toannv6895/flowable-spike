package com.example.spike.history.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.history.api.HistoryConstants;
import com.example.spike.history.api.HistoryException;
import com.example.spike.history.infrastructure.persistence.DecisionAuditEntity;
import com.example.spike.history.infrastructure.persistence.DecisionAuditRepository;
import com.example.spike.identity.api.CanonicalMembership;
import jakarta.persistence.criteria.Predicate;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.api.history.HistoricPlanItemInstance;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.dmn.api.DmnHistoricDecisionExecution;
import org.flowable.dmn.api.DmnHistoryService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.variable.api.history.HistoricVariableInstance;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.SecurityPolicies;

/**
 * Work history tab backend [bundle: diagram + plan item/activity +
 * decisions (DMN auditdata)]: historic activities of a process
 * instance, historic plan items of a case instance, historic
 * variables, and historic decision executions. Tenant isolation is
 * the Work rule (blank engine tenant = default; another tenant's
 * instance reads as 404). A still-running instance also goes through
 * the same ABAC view check as the Work instance list; a completed
 * instance has no runtime resource context, so tenant + the Work
 * gate is the check there (documented partial).
 */
@Service
public class WorkHistoryService {

    private final HistoryService historyService;
    private final CmmnHistoryService cmmnHistoryService;
    private final DmnHistoryService dmnHistoryService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final DecisionAuditRepository decisionAudits;
    private final SecurityPolicies securityPolicies;
    private final AbacAccess abacResources;
    private final CanonicalMembership membership;

    public WorkHistoryService(HistoryService historyService,
                              CmmnHistoryService cmmnHistoryService,
                              DmnHistoryService dmnHistoryService,
                              RuntimeService runtimeService,
                              CmmnRuntimeService cmmnRuntimeService,
                              DecisionAuditRepository decisionAudits,
                              SecurityPolicies securityPolicies,
                              AbacAccess abacResources,
                              CanonicalMembership membership) {
        this.historyService = historyService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.dmnHistoryService = dmnHistoryService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.decisionAudits = decisionAudits;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.membership = membership;
    }

    // --- historic activities / plan items ------------------------------

    public Map<String, Object> processActivities(
            String tenant, String userId, Set<String> groups,
            String processInstanceId, int start, int size) {
        requireProcessVisible(tenant, userId, groups, processInstanceId);
        var query = historyService.createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .orderByHistoricActivityInstanceStartTime().asc();
        long total = query.count();
        List<Map<String, Object>> items = query
                .listPage(pageStart(start), pageSize(size)).stream()
                .map(WorkHistoryService::activityView).toList();
        return page(items, total, start, size);
    }

    public Map<String, Object> casePlanItems(
            String tenant, String userId, Set<String> groups,
            String caseInstanceId, int start, int size) {
        requireCaseVisible(tenant, userId, groups, caseInstanceId);
        var query = cmmnHistoryService
                .createHistoricPlanItemInstanceQuery()
                .planItemInstanceCaseInstanceId(caseInstanceId)
                .orderByCreateTime().asc();
        long total = query.count();
        List<Map<String, Object>> items = query
                .listPage(pageStart(start), pageSize(size)).stream()
                .map(WorkHistoryService::planItemView).toList();
        return page(items, total, start, size);
    }

    /** Historic variables (history level full/audit); secret keys masked. */
    public Map<String, Object> processVariables(
            String tenant, String userId, Set<String> groups,
            String processInstanceId, int start, int size) {
        requireProcessVisible(tenant, userId, groups, processInstanceId);
        var query = historyService.createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .orderByVariableName().asc();
        long total = query.count();
        List<Map<String, Object>> items = query
                .listPage(pageStart(start), pageSize(size)).stream()
                .map(WorkHistoryService::variableView).toList();
        return page(items, total, start, size);
    }

    public Map<String, Object> caseVariables(
            String tenant, String userId, Set<String> groups,
            String caseInstanceId, int start, int size) {
        requireCaseVisible(tenant, userId, groups, caseInstanceId);
        var query = cmmnHistoryService.createHistoricVariableInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .orderByVariableName().asc();
        long total = query.count();
        List<Map<String, Object>> items = query
                .listPage(pageStart(start), pageSize(size)).stream()
                .map(WorkHistoryService::variableView).toList();
        return page(items, total, start, size);
    }

    // --- decision audit (own rows + engine native rows) ----------------

    /**
     * Historic decision executions, newest first. Own
     * {@code decision_audit} rows (decisionService/direct DMN) merge
     * with engine historic rows that carry an instance id (native
     * BPMN/CMMN decision tasks); engine rows without an instance are
     * the same standalone executes already recorded as own rows, so
     * they are excluded to avoid duplicates. Filters:
     * processInstanceId / caseInstanceId / decisionKey.
     */
    public Map<String, Object> decisions(
            String tenant, String userId, Set<String> groups,
            String processInstanceId, String caseInstanceId,
            String decisionKey, int start, int size) {
        String effective = HistoryConstants.effectiveTenant(tenant);
        if (processInstanceId != null && !processInstanceId.isBlank()) {
            requireProcessVisible(tenant, userId, groups,
                    processInstanceId);
        }
        if (caseInstanceId != null && !caseInstanceId.isBlank()) {
            requireCaseVisible(tenant, userId, groups, caseInstanceId);
        }
        Specification<DecisionAuditEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), effective));
            if (processInstanceId != null
                    && !processInstanceId.isBlank()) {
                predicates.add(cb.equal(root.get("processInstanceId"),
                        processInstanceId));
            }
            if (caseInstanceId != null && !caseInstanceId.isBlank()) {
                predicates.add(cb.equal(root.get("caseInstanceId"),
                        caseInstanceId));
            }
            if (decisionKey != null && !decisionKey.isBlank()) {
                predicates.add(cb.equal(root.get("decisionKey"),
                        decisionKey));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        int fetch = pageStart(start) + pageSize(size);
        List<Map<String, Object>> merged = new ArrayList<>(
                decisionAudits.findAll(spec, PageRequest.of(0, fetch,
                        Sort.by(Sort.Direction.DESC, "createdAt")))
                        .stream().map(WorkHistoryService::decisionView)
                        .toList());
        long ownTotal = decisionAudits.count(spec);
        List<DmnHistoricDecisionExecution> engineRows =
                engineDecisions(effective, processInstanceId,
                        caseInstanceId, decisionKey, fetch);
        engineRows.forEach(row -> merged.add(engineDecisionView(row)));
        merged.sort(Comparator.comparing(
                (Map<String, Object> item) ->
                        String.valueOf(item.get("createdAt")),
                Comparator.reverseOrder()));
        int from = Math.min(pageStart(start), merged.size());
        int to = Math.min(from + pageSize(size), merged.size());
        // Engine total is exact only for the fetched window when the
        // query is unscoped; scoped queries fetch the full scope.
        long total = ownTotal + engineRows.size();
        return page(merged.subList(from, to), total, start, size);
    }

    /** One decision execution by id (own row first, then engine). */
    public Map<String, Object> decision(String tenant, String id) {
        String effective = HistoryConstants.effectiveTenant(tenant);
        var own = decisionAudits.findByTenantIdAndId(effective, id);
        if (own.isPresent()) {
            return decisionView(own.get());
        }
        DmnHistoricDecisionExecution engine = dmnHistoryService
                .createHistoricDecisionExecutionQuery().id(id)
                .singleResult();
        if (engine != null && engine.getInstanceId() != null
                && HistoryConstants.tenantMatches(effective,
                        engine.getTenantId())) {
            return engineDecisionView(engine);
        }
        throw HistoryException.notFound("Decision execution");
    }

    private List<DmnHistoricDecisionExecution> engineDecisions(
            String tenant, String processInstanceId, String caseInstanceId,
            String decisionKey, int fetch) {
        var query = dmnHistoryService
                .createHistoricDecisionExecutionQuery()
                .orderByStartTime().desc();
        boolean scoped = false;
        if (processInstanceId != null && !processInstanceId.isBlank()) {
            query.instanceId(processInstanceId);
            scoped = true;
        }
        if (caseInstanceId != null && !caseInstanceId.isBlank()) {
            query.instanceId(caseInstanceId);
            scoped = true;
        }
        if (decisionKey != null && !decisionKey.isBlank()) {
            query.decisionKey(decisionKey);
        }
        // Tenant filter in memory: default tenant rows may carry a
        // blank engine tenant, which tenantId() would miss.
        return query.listPage(0, scoped ? 1000 : fetch).stream()
                .filter(row -> row.getInstanceId() != null)
                .filter(row -> HistoryConstants.tenantMatches(tenant,
                        row.getTenantId()))
                .toList();
    }

    // --- visibility -----------------------------------------------------

    private void requireProcessVisible(String tenant, String userId,
                                       Set<String> groups,
                                       String processInstanceId) {
        ProcessInstance running = runtimeService
                .createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult();
        if (running != null) {
            if (!HistoryConstants.tenantMatches(tenant,
                    running.getTenantId())) {
                throw HistoryException.notFound("Process instance");
            }
            var resource = abacResources.forProcess(
                    HistoryConstants.effectiveTenant(tenant), running);
            if ((resource.policyKeys().isEmpty()
                    && !securityPolicies.noPolicyAllows(
                            HistoryConstants.effectiveTenant(tenant),
                            userId, "process.view"))
                    || (!resource.policyKeys().isEmpty()
                    && !securityPolicies.allowsPermission(
                            HistoryConstants.effectiveTenant(tenant),
                            userId, effectiveGroups(tenant, userId, groups),
                            resource.policyKeys(), "process.view",
                            resource))) {
                throw HistoryException.notFound("Process instance");
            }
            return;
        }
        HistoricProcessInstance historic = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult();
        if (historic == null || !HistoryConstants.tenantMatches(tenant,
                historic.getTenantId())) {
            throw HistoryException.notFound("Process instance");
        }
    }

    private void requireCaseVisible(String tenant, String userId,
                                    Set<String> groups,
                                    String caseInstanceId) {
        CaseInstance running = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(caseInstanceId)
                .singleResult();
        if (running != null) {
            if (!HistoryConstants.tenantMatches(tenant,
                    running.getTenantId())) {
                throw HistoryException.notFound("Case instance");
            }
            var resource = abacResources.forCase(
                    HistoryConstants.effectiveTenant(tenant), running);
            if ((resource.policyKeys().isEmpty()
                    && !securityPolicies.noPolicyAllows(
                            HistoryConstants.effectiveTenant(tenant),
                            userId, "case.view"))
                    || (!resource.policyKeys().isEmpty()
                    && !securityPolicies.allowsPermission(
                            HistoryConstants.effectiveTenant(tenant),
                            userId, effectiveGroups(tenant, userId, groups),
                            resource.policyKeys(), "case.view", resource))) {
                throw HistoryException.notFound("Case instance");
            }
            return;
        }
        HistoricCaseInstance historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .caseInstanceId(caseInstanceId).singleResult();
        if (historic == null || !HistoryConstants.tenantMatches(tenant,
                historic.getTenantId())) {
            throw HistoryException.notFound("Case instance");
        }
    }

    private Set<String> effectiveGroups(String tenant, String userId,
                                        Set<String> groups) {
        Set<String> effective = new LinkedHashSet<>(
                groups == null ? Set.of() : groups);
        effective.addAll(membership.authoritiesForUser(
                HistoryConstants.effectiveTenant(tenant), userId));
        return effective;
    }

    // --- views ----------------------------------------------------------

    static Map<String, Object> activityView(
            HistoricActivityInstance activity) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", activity.getId());
        item.put("activityId", activity.getActivityId());
        item.put("activityName", activity.getActivityName());
        item.put("activityType", activity.getActivityType());
        item.put("processInstanceId", activity.getProcessInstanceId());
        item.put("processDefinitionId",
                activity.getProcessDefinitionId());
        item.put("executionId", activity.getExecutionId());
        item.put("taskId", activity.getTaskId());
        item.put("calledProcessInstanceId",
                activity.getCalledProcessInstanceId());
        item.put("assignee", activity.getAssignee());
        item.put("completedBy", activity.getCompletedBy());
        item.put("startTime", iso(activity.getStartTime()));
        item.put("endTime", iso(activity.getEndTime()));
        item.put("durationInMillis", activity.getDurationInMillis());
        item.put("deleteReason", activity.getDeleteReason());
        item.put("tenantId",
                HistoryConstants.effectiveTenant(activity.getTenantId()));
        return item;
    }

    static Map<String, Object> planItemView(
            HistoricPlanItemInstance planItem) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", planItem.getId());
        item.put("name", planItem.getName());
        item.put("elementId", planItem.getElementId());
        item.put("planItemDefinitionId",
                planItem.getPlanItemDefinitionId());
        item.put("planItemDefinitionType",
                planItem.getPlanItemDefinitionType());
        item.put("state", planItem.getState());
        item.put("stage", planItem.isStage());
        item.put("caseInstanceId", planItem.getCaseInstanceId());
        item.put("caseDefinitionId", planItem.getCaseDefinitionId());
        item.put("stageInstanceId", planItem.getStageInstanceId());
        item.put("assignee", planItem.getAssignee());
        item.put("completedBy", planItem.getCompletedBy());
        item.put("startUserId", planItem.getStartUserId());
        item.put("createTime", iso(planItem.getCreateTime()));
        item.put("lastStartedTime", iso(planItem.getLastStartedTime()));
        item.put("completedTime", iso(planItem.getCompletedTime()));
        item.put("occurredTime", iso(planItem.getOccurredTime()));
        item.put("terminatedTime", iso(planItem.getTerminatedTime()));
        item.put("exitTime", iso(planItem.getExitTime()));
        item.put("endedTime", iso(planItem.getEndedTime()));
        item.put("lastUpdatedTime", iso(planItem.getLastUpdatedTime()));
        Date start = planItem.getLastStartedTime() != null
                ? planItem.getLastStartedTime()
                : planItem.getCreateTime();
        Date end = planItem.getEndedTime() != null
                ? planItem.getEndedTime()
                : planItem.getCompletedTime();
        item.put("durationInMillis", start != null && end != null
                ? end.getTime() - start.getTime() : null);
        item.put("referenceId", planItem.getReferenceId());
        item.put("referenceType", planItem.getReferenceType());
        item.put("tenantId",
                HistoryConstants.effectiveTenant(planItem.getTenantId()));
        return item;
    }

    static Map<String, Object> variableView(
            HistoricVariableInstance variable) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", variable.getId());
        item.put("name", variable.getVariableName());
        item.put("type", variable.getVariableTypeName());
        item.put("value", HistoryRedaction.redactValue(
                variable.getVariableName(), variable.getValue()));
        item.put("processInstanceId", variable.getProcessInstanceId());
        item.put("taskId", variable.getTaskId());
        item.put("scopeId", variable.getScopeId());
        item.put("scopeType", variable.getScopeType());
        item.put("createTime", iso(variable.getCreateTime()));
        item.put("lastUpdatedTime", iso(variable.getLastUpdatedTime()));
        return item;
    }

    static Map<String, Object> decisionView(DecisionAuditEntity row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.getId());
        item.put("source", row.getSource());
        item.put("decisionServiceKey", row.getDecisionServiceKey());
        item.put("decisionKey", row.getDecisionKey());
        item.put("decisionId", row.getDecisionId());
        item.put("scopeType", row.getScopeType());
        item.put("scopeId", row.getScopeId());
        item.put("processInstanceId", row.getProcessInstanceId());
        item.put("caseInstanceId", row.getCaseInstanceId());
        item.put("taskId", row.getTaskId());
        item.put("activityId", row.getActivityId());
        item.put("actor", row.getActor());
        item.put("inputs", HistoryRedaction.fromJson(row.getInputsJson()));
        item.put("outputs",
                HistoryRedaction.fromJson(row.getOutputsJson()));
        item.put("results",
                HistoryRedaction.fromJson(row.getResultsJson()));
        item.put("failed", row.isFailed());
        item.put("errorMessage", row.getErrorMessage());
        item.put("durationMs", row.getDurationMs());
        item.put("createdAt", String.valueOf(row.getCreatedAt()));
        item.put("tenantId", row.getTenantId());
        return item;
    }

    static Map<String, Object> engineDecisionView(
            DmnHistoricDecisionExecution row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.getId());
        item.put("source", HistoryConstants.SOURCE_ENGINE);
        item.put("decisionServiceKey", null);
        item.put("decisionKey", row.getDecisionKey());
        item.put("decisionId", null);
        item.put("decisionName", row.getDecisionName());
        item.put("decisionVersion", row.getDecisionVersion());
        item.put("scopeType", row.getScopeType());
        item.put("scopeId", row.getInstanceId());
        // Engine scopeType distinguishes bpmn/cmmn instance ids.
        boolean cmmn = row.getScopeType() != null
                && row.getScopeType().toLowerCase().contains("cmmn");
        item.put("processInstanceId", cmmn ? null : row.getInstanceId());
        item.put("caseInstanceId", cmmn ? row.getInstanceId() : null);
        item.put("taskId", null);
        item.put("activityId", row.getActivityId());
        item.put("actor", null);
        // executionJson is the engine audit container (inputs, rule
        // executions, outputs) — surfaced verbatim as auditdata.
        item.put("auditData",
                HistoryRedaction.fromJson(row.getExecutionJson()));
        item.put("inputs", null);
        item.put("outputs", null);
        item.put("results", null);
        item.put("failed", row.isFailed());
        item.put("errorMessage", null);
        item.put("durationMs", row.getStartTime() != null
                && row.getEndTime() != null
                ? row.getEndTime().getTime() - row.getStartTime().getTime()
                : null);
        item.put("createdAt", iso(row.getStartTime()));
        item.put("endTime", iso(row.getEndTime()));
        item.put("tenantId",
                HistoryConstants.effectiveTenant(row.getTenantId()));
        return item;
    }

    static Map<String, Object> page(List<Map<String, Object>> items,
                                    long total, int start, int size) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        view.put("total", total);
        view.put("start", pageStart(start));
        view.put("size", pageSize(size));
        return view;
    }

    static int pageStart(int start) {
        return Math.max(0, start);
    }

    static int pageSize(int size) {
        return size <= 0 ? HistoryConstants.DEFAULT_PAGE_SIZE
                : Math.min(size, HistoryConstants.MAX_PAGE_SIZE);
    }

    static String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }
}
