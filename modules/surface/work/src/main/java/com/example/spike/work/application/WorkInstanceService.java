package com.example.spike.work.application;

import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.sla.api.SlaSummaryView;
import com.example.spike.sla.api.SlaWorkQuery;
import com.example.spike.work.domain.WorkDefaults;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.SecurityPolicies;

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
    private final SecurityPolicies securityPolicies;
    private final AbacAccess abacResources;
    private final CanonicalMembership membership;
    /** SLA reads only through the sla/api contract (AG-2). */
    private final SlaWorkQuery slaWorkQuery;
    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final CmmnHistoryService cmmnHistoryService;
    private final HistoryService historyService;

    public WorkInstanceService(RuntimeService runtimeService, RepositoryService repositoryService,
                               CmmnRuntimeService cmmnRuntimeService,
                               CmmnRepositoryService cmmnRepositoryService,
                               SecurityPolicies securityPolicies,
                               AbacAccess abacResources,
                               CanonicalMembership membership,
                               SlaWorkQuery slaWorkQuery,
                               TaskService taskService,
                               CmmnTaskService cmmnTaskService,
                               CmmnHistoryService cmmnHistoryService,
                               HistoryService historyService) {
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.membership = membership;
        this.slaWorkQuery = slaWorkQuery;
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.historyService = historyService;
    }

    public Map<String, Object> processInstances(String tenantId) {
        return processInstances(tenantId, null, java.util.Set.of(),
                0, 0, null);
    }

    public Map<String, Object> processInstances(String tenantId,
                                                String userId,
                                                java.util.Set<String> groups,
                                                int start, int size,
                                                String query) {
        return instances(tenantId, userId, groups, start, size, query,
                null, null, "open", true, false);
    }

    /**
     * Process list with an optional exact {@code definitionKey} filter
     * pushed into the engine queries, matching the case list: page and
     * server total both respect it. Unknown filters keep the 400
     * contract of the unified inbox.
     */
    public Map<String, Object> processInstances(String tenantId,
                                                String userId,
                                                java.util.Set<String> groups,
                                                int start, int size,
                                                String query,
                                                String filter,
                                                String definitionKey) {
        boolean defScoped = definitionKey != null
                && !definitionKey.isBlank();
        return instances(tenantId, userId, groups, start, size, query,
                null, null,
                filter == null || filter.isBlank() ? "open" : filter,
                true, false, null,
                defScoped ? definitionKey : null);
    }

    public Map<String, Object> caseInstances(String tenantId) {
        return caseInstances(tenantId, null, java.util.Set.of(),
                0, 0, null);
    }

    /** Same pagination/search/ABAC contract as process instances. */
    public Map<String, Object> caseInstances(String tenantId, String userId,
                                             java.util.Set<String> groups,
                                             int start, int size,
                                             String query) {
        return caseInstances(tenantId, userId, groups, start, size, query,
                "open");
    }

    /**
     * Case list by state filter: open (running, default), completed
     * (ended cases from history, newest end first) or all (both).
     * Unknown filters are a 400, never silently treated as open.
     */
    public Map<String, Object> caseInstances(String tenantId, String userId,
                                             java.util.Set<String> groups,
                                             int start, int size,
                                             String query, String filter) {
        return caseInstances(tenantId, userId, groups, start, size, query,
                filter, null);
    }

    /**
     * Case list with an optional exact {@code definitionKey} filter
     * pushed into the engine queries: the page and the server
     * total both respect it, so callers never fetch one bounded batch
     * and filter/count in the client. ABAC paths keep per-row policy
     * evaluation; the definition filter only narrows the candidate set.
     */
    public Map<String, Object> caseInstances(String tenantId, String userId,
                                             java.util.Set<String> groups,
                                             int start, int size,
                                             String query, String filter,
                                             String definitionKey) {
        boolean defScoped = definitionKey != null
                && !definitionKey.isBlank();
        String wanted = filter == null || filter.isBlank()
                ? "open" : filter.trim();
        switch (wanted) {
            case "open", "mine", "forMe", "forme" -> {
                return instances(tenantId, userId, groups, start, size,
                        query, null, null,
                        "open".equals(wanted) ? "open" : "mine",
                        false, true, defScoped ? definitionKey : null);
            }
            case "completed", "terminated", "ended" -> {
                return completedCaseInstances(tenantId, userId, groups,
                        start, size, query,
                        defScoped ? definitionKey : null);
            }
            case "all" -> {
                // Window fetch: the merged list is open-then-done,
                // so the page [start, start+size) only needs that
                // prefix of each side; totals come from each side's
                // total, never from loading both sets whole.
                int limit = size <= 0 ? 0 : Math.max(0, start) + size;
                String def = defScoped ? definitionKey : null;
                Map<String, Object> open = instances(tenantId, userId,
                        groups, 0, limit, query, null, null, "open",
                        false, true, def);
                Map<String, Object> done = completedCaseInstances(tenantId,
                        userId, groups, 0, limit, query, def);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> merged = new java.util.ArrayList<>(
                        (List<Map<String, Object>>) open.get("items"));
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> doneItems =
                        (List<Map<String, Object>>) done.get("items");
                merged.addAll(doneItems);
                int total = ((Number) open.get("total")).intValue()
                        + ((Number) done.get("total")).intValue();
                int from = Math.max(0, Math.min(start, total));
                int to = size <= 0 ? total : Math.min(total, from + size);
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("items", merged.subList(from, to));
                view.put("total", total);
                view.put("start", from);
                view.put("size", size <= 0 ? total : size);
                return view;
            }
            default -> throw new com.example.spike.work.api.WorkException(
                    com.example.spike.work.api.ErrorCodes.TASK_FILTER_INVALID, 400,
                    "Unknown case filter '" + filter
                            + "'; use open, mine, completed or all");
        }
    }

    private Map<String, Object> completedCaseInstances(String tenantId,
            String userId, java.util.Set<String> groups, int start,
            int size, String query, String definitionKey) {
        String tenant = effectiveTenant(tenantId);
        java.util.Set<String> effective = effectiveGroups(tenant, userId,
                groups);
        String needle = needle(query);
        Map<String, String> definitionNames = new HashMap<>();
        // Tenant, finished, search and end-time order are pushed
        // into the engine query (round2 GEN-3: this used to list()
        // every finished case of every tenant, then filter/sort/
        // page in memory). Without ABAC policy keys the page and
        // total also come from listPage/count; with policy keys
        // the tenant-scoped set still needs per-row evaluation.
        java.util.function.Supplier<org.flowable.cmmn.api.history
                .HistoricCaseInstanceQuery> fresh = () -> {
            return cmmnHistoryService
                    .createHistoricCaseInstanceQuery().finished();
        };
        boolean noPolicyKeys = !abacResources.hasAnyPolicyKeys(tenant,
                "cmmn");
        // Q1-fix (QA1 major): gate once per list request before
        // the fast path (warn logs + counts once, enforce returns
        // an empty list, same contract as per-row filtering).
        Boolean[] noPolicyMemo = new Boolean[1];
        java.util.function.Supplier<Boolean> noPolicyOk = () -> {
            if (noPolicyMemo[0] == null) {
                noPolicyMemo[0] = securityPolicies.noPolicyAllows(
                        tenant, userId, "case.view");
            }
            return noPolicyMemo[0];
        };
        if (noPolicyKeys && !noPolicyOk.get()) {
            return emptyCompletedView(size);
        }
        if (noPolicyKeys && size > 0) {
            long total = 0;
            List<org.flowable.cmmn.api.history.HistoricCaseInstance>
                    page = new java.util.ArrayList<>();
            for (boolean without : tenantVariants(tenant)) {
                var q = completedCaseQuery(fresh.get(), tenant,
                        without, needle, query);
                if (definitionKey != null) {
                    q.caseDefinitionKey(definitionKey);
                }
                total += q.count();
                page.addAll(q.orderByEndTime().desc()
                        .listPage(0, Math.max(0, start) + size));
            }
            page.sort(Comparator.comparing(
                    org.flowable.cmmn.api.history
                            .HistoricCaseInstance::getEndTime,
                    Comparator.nullsLast(Comparator.reverseOrder())));
            int from = Math.max(0, Math.min(start, (int) total));
            int to = Math.min((int) total, from + size);
            List<Map<String, Object>> items = page
                    .subList(Math.min(from, page.size()),
                            Math.min(to, page.size())).stream()
                    .map(i -> completedCaseItem(i, definitionNames))
                    .toList();
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("items", new java.util.ArrayList<>(items));
            view.put("total", (int) total);
            view.put("start", from);
            view.put("size", size);
            return view;
        }
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        Map<String, org.flowable.cmmn.api.history.HistoricCaseInstance>
                byId = new LinkedHashMap<>();
        for (boolean without : tenantVariants(tenant)) {
            var q = completedCaseQuery(fresh.get(), tenant, without,
                    needle, query);
            if (definitionKey != null) {
                q.caseDefinitionKey(definitionKey);
            }
            q.orderByEndTime().desc().list()
                    .forEach(i -> byId.putIfAbsent(i.getId(), i));
        }
        List<org.flowable.cmmn.api.history.HistoricCaseInstance>
                historic = new java.util.ArrayList<>(byId.values());
        historic.sort(Comparator.comparing(
                org.flowable.cmmn.api.history.HistoricCaseInstance::getEndTime,
                Comparator.nullsLast(Comparator.reverseOrder())));
        for (var instance : historic) {
            java.util.Set<String> keys = abacResources
                    .policyKeysForDefinition(tenant, "cmmn",
                            instance.getCaseDefinitionKey());
            if (keys.isEmpty() && !noPolicyOk.get()) {
                continue;
            }
            if (!keys.isEmpty() && !securityPolicies.allowsPermission(
                    tenant, userId, effective, keys, "case.view", null)) {
                continue;
            }
            items.add(completedCaseItem(instance, definitionNames));
        }
        int total = items.size();
        int from = Math.max(0, Math.min(start, total));
        int to = size <= 0 ? total : Math.min(total, from + size);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items.subList(from, to));
        view.put("total", total);
        view.put("start", from);
        view.put("size", size <= 0 ? total : size);
        return view;
    }

    /** Finished-case query with tenant + search pushed in. */
    private org.flowable.cmmn.api.history.HistoricCaseInstanceQuery
            completedCaseQuery(
                    org.flowable.cmmn.api.history
                            .HistoricCaseInstanceQuery query,
                    String tenant, boolean withoutTenant,
                    String needle, String rawQuery) {
        if (withoutTenant) {
            query.caseInstanceWithoutTenantId();
        } else {
            query.caseInstanceTenantId(tenant);
        }
        if (needle != null) {
            String like = WorkTaskService.likePattern(needle);
            query.or().caseInstanceNameLikeIgnoreCase(like)
                    .caseInstanceBusinessKeyLikeIgnoreCase(like)
                    .caseDefinitionKeyLikeIgnoreCase(like)
                    .caseDefinitionNameLikeIgnoreCase(like)
                    .startedBy(rawQuery.trim()).endOr();
        }
        return query;
    }

    private Map<String, Object> completedCaseItem(
            org.flowable.cmmn.api.history.HistoricCaseInstance instance,
            Map<String, String> definitionNames) {
        String name = instance.getName() != null
                && !instance.getName().isBlank() ? instance.getName()
                : definitionNames.computeIfAbsent(
                        instance.getCaseDefinitionId(),
                        this::caseDefinitionName);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", instance.getId());
        item.put("caseDefinitionKey", instance.getCaseDefinitionKey());
        item.put("name", name);
        item.put("startTime", iso(instance.getStartTime()));
        item.put("endTime", iso(instance.getEndTime()));
        item.put("status", instance.getState() != null
                && instance.getState().contains("terminat")
                ? "terminated" : "completed");
        item.put("definitionKey", instance.getCaseDefinitionKey());
        item.put("businessKey", instance.getBusinessKey());
        item.put("startedBy", displayStarter(instance.getStartUserId()));
        item.put("sla", null);
        item.put("urgency", urgencyView(null));
        item.put("kind", "Case");
        item.put("scopeType", "case");
        return item;
    }

    /**
     * Unified Work inbox (cases + processes merged): search, Work
     * filter (open = all running, mine/forMe = started by me or an
     * open task assigned to me / unassigned pool I am candidate
     * for), global sort (default/newest/oldest/name/slaDue) and SLA
     * filter all apply to the whole set before paging; {@code total}
     * is the true filtered total and row views (child-task SLA
     * aggregation) are built only for the returned page.
     */
    public Map<String, Object> instances(String tenantId, String userId,
                                         java.util.Set<String> groups,
                                         int start, int size, String query,
                                         String sort, String slaFilter,
                                         String filter) {
        String wanted = filter == null || filter.isBlank()
                ? "open" : filter.trim();
        // Work chips mirror Tasks (wave1b ui-7): completed shows
        // ended case/process instances from history, all merges
        // open + completed; mine/open stay the running inbox.
        if ("completed".equals(wanted) || "all".equals(wanted)) {
            WorkTaskService.validateSortSla(sort, slaFilter, false);
            int limit = size <= 0 ? 0 : Math.max(0, start) + size;
            Map<String, Object> done = completedInstances(tenantId,
                    userId, groups, 0, limit, query);
            Map<String, Object> open = instances(tenantId, userId,
                    groups, 0, "all".equals(wanted) ? limit : 1,
                    query, sort, slaFilter, "open", true, true);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> merged = new java.util.ArrayList<>(
                    "all".equals(wanted)
                            ? (List<Map<String, Object>>) open.get("items")
                            : List.of());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> doneItems =
                    (List<Map<String, Object>>) done.get("items");
            merged.addAll(doneItems);
            int openTotal = ((Number) open.get("total")).intValue();
            int doneTotal = ((Number) done.get("total")).intValue();
            int total = "all".equals(wanted)
                    ? openTotal + doneTotal : doneTotal;
            int from = Math.max(0, Math.min(start, total));
            int to = size <= 0 ? total : Math.min(total, from + size);
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("items", new java.util.ArrayList<>(
                    merged.subList(Math.min(from, merged.size()),
                            Math.min(to, merged.size()))));
            view.put("total", total);
            view.put("start", from);
            view.put("size", size <= 0 ? total : size);
            @SuppressWarnings("unchecked")
            Map<String, Integer> counts = new LinkedHashMap<>(
                    (Map<String, Integer>) open.get("counts"));
            if ("completed".equals(wanted)) {
                counts.put("case", (int) doneItems.stream()
                        .filter(i -> "Case".equals(i.get("kind")))
                        .count());
                counts.put("process", (int) doneItems.stream()
                        .filter(i -> "Process".equals(i.get("kind")))
                        .count());
            }
            view.put("counts", counts);
            @SuppressWarnings("unchecked")
            Map<String, Integer> filterCounts = new LinkedHashMap<>(
                    (Map<String, Integer>) open.get("filterCounts"));
            // Chip totals ignore search, like mine/open: recount
            // completed without the needle when searching.
            int completedCount = query == null || query.isBlank()
                    ? doneTotal
                    : ((Number) completedInstances(tenantId, userId,
                            groups, 0, 1, null).get("total")).intValue();
            filterCounts.put("completed", completedCount);
            filterCounts.put("all",
                    filterCounts.getOrDefault("open", 0)
                            + completedCount);
            view.put("filterCounts", filterCounts);
            return view;
        }
        Map<String, Object> view = instances(tenantId, userId, groups,
                start, size, query, sort, slaFilter, filter, true, true);
        // Every Work response carries all four chip counts so the
        // chips never lose completed/all while mine/open is active.
        @SuppressWarnings("unchecked")
        Map<String, Integer> filterCounts = new LinkedHashMap<>(
                (Map<String, Integer>) view.get("filterCounts"));
        int completedCount = ((Number) completedInstances(tenantId,
                userId, groups, 0, 1, null).get("total")).intValue();
        filterCounts.put("completed", completedCount);
        filterCounts.put("all", filterCounts.getOrDefault("open", 0)
                + completedCount);
        view.put("filterCounts", filterCounts);
        return view;
    }

    /** Ended case + process instances, newest end first. */
    private Map<String, Object> completedInstances(String tenantId,
            String userId, java.util.Set<String> groups, int start,
            int size, String query) {
        int limit = size <= 0 ? 0 : Math.max(0, start) + size;
        Map<String, Object> cases = completedCaseInstances(tenantId,
                userId, groups, 0, limit, query, null);
        String tenant = effectiveTenant(tenantId);
        java.util.Set<String> effective = effectiveGroups(tenant,
                userId, groups);
        String needle = needle(query);
        Map<String, String> definitionNames = new HashMap<>();
        List<Map<String, Object>> processItems = new java.util.ArrayList<>();
        long processTotal = 0;
        // Q1-fix (same root cause as QA1 major, found by rescan):
        // the completed-process half had no ABAC filtering at
        // all, so rows and the completed chip total leaked in
        // enforce mode. No policy keys -> gate once per request;
        // policy keys -> per-row evaluation like completed cases.
        boolean noPolicyKeys = !abacResources.hasAnyPolicyKeys(tenant,
                "bpmn");
        Boolean[] noPolicyMemo = new Boolean[1];
        java.util.function.Supplier<Boolean> noPolicyOk = () -> {
            if (noPolicyMemo[0] == null) {
                noPolicyMemo[0] = securityPolicies.noPolicyAllows(
                        tenant, userId, "process.view");
            }
            return noPolicyMemo[0];
        };
        if (!noPolicyKeys || noPolicyOk.get()) {
            java.util.Map<String, org.flowable.engine.history
                    .HistoricProcessInstance> byId =
                    new LinkedHashMap<>();
            for (boolean without : tenantVariants(tenant)) {
                var q = historyService
                        .createHistoricProcessInstanceQuery().finished();
                if (without) {
                    q.processInstanceWithoutTenantId();
                } else {
                    q.processInstanceTenantId(tenant);
                }
                if (needle != null) {
                    String like = WorkTaskService.likePattern(needle);
                    q.or().processInstanceNameLikeIgnoreCase(like)
                            .processInstanceBusinessKeyLikeIgnoreCase(like)
                            .processDefinitionKeyLikeIgnoreCase(like)
                            .processDefinitionNameLikeIgnoreCase(like)
                            .startedBy(query.trim()).endOr();
                }
                if (noPolicyKeys) {
                    processTotal += q.count();
                    q.orderByProcessInstanceEndTime().desc()
                            .listPage(0, Math.max(limit, 1))
                            .forEach(i -> byId.putIfAbsent(i.getId(), i));
                } else {
                    q.orderByProcessInstanceEndTime().desc().list()
                            .forEach(i -> byId.putIfAbsent(i.getId(), i));
                }
            }
            List<org.flowable.engine.history.HistoricProcessInstance>
                    historic = new java.util.ArrayList<>(byId.values());
            historic.sort(Comparator.comparing(
                    org.flowable.engine.history
                            .HistoricProcessInstance::getEndTime,
                    Comparator.nullsLast(Comparator.reverseOrder())));
            if (noPolicyKeys) {
                historic.stream().limit(Math.max(limit, 1)).forEach(
                        i -> processItems.add(completedProcessItem(i,
                                definitionNames)));
            } else {
                Map<String, java.util.Set<String>> variableKeys =
                        abacResources.historicVariablePolicyKeysByOwner();
                Map<String, java.util.Set<String>> definitionKeys =
                        new HashMap<>();
                for (var instance : historic) {
                    java.util.Set<String> keys =
                            new java.util.LinkedHashSet<>(
                                    definitionKeys.computeIfAbsent(
                                            instance
                                                    .getProcessDefinitionKey(),
                                            k -> abacResources
                                                    .policyKeysForDefinition(
                                                            tenant, "bpmn",
                                                            k)));
                    keys.addAll(variableKeys.getOrDefault(
                            instance.getId(), java.util.Set.of()));
                    if (keys.isEmpty() && !noPolicyOk.get()) {
                        continue;
                    }
                    if (!keys.isEmpty()
                            && !securityPolicies.allowsPermission(tenant,
                                    userId, effective, keys,
                                    "process.view", null)) {
                        continue;
                    }
                    processTotal++;
                    if (processItems.size() < Math.max(limit, 1)) {
                        processItems.add(completedProcessItem(instance,
                                definitionNames));
                    }
                }
            }
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = new java.util.ArrayList<>(
                (List<Map<String, Object>>) cases.get("items"));
        items.addAll(processItems);
        items.sort(Comparator.comparing(
                (Map<String, Object> i) -> String.valueOf(
                        i.getOrDefault("endTime", "")),
                Comparator.reverseOrder()));
        int total = ((Number) cases.get("total")).intValue()
                + (int) processTotal;
        int from = Math.max(0, Math.min(start, total));
        int to = size <= 0 ? total : Math.min(total, from + size);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", new java.util.ArrayList<>(items.subList(
                Math.min(from, items.size()),
                Math.min(to, items.size()))));
        view.put("total", total);
        view.put("start", from);
        view.put("size", size <= 0 ? total : size);
        return view;
    }

    private Map<String, Object> completedProcessItem(
            org.flowable.engine.history.HistoricProcessInstance instance,
            Map<String, String> definitionNames) {
        String name = instance.getName() != null
                && !instance.getName().isBlank() ? instance.getName()
                : definitionNames.computeIfAbsent(
                        instance.getProcessDefinitionId(),
                        this::processDefinitionName);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", instance.getId());
        item.put("processDefinitionKey",
                instance.getProcessDefinitionKey());
        item.put("name", name);
        item.put("startTime", iso(instance.getStartTime()));
        item.put("endTime", iso(instance.getEndTime()));
        item.put("status", instance.getDeleteReason() != null
                ? "terminated" : "completed");
        item.put("definitionKey", instance.getProcessDefinitionKey());
        item.put("businessKey", instance.getBusinessKey());
        item.put("startedBy", displayStarter(instance.getStartUserId()));
        item.put("sla", null);
        item.put("urgency", urgencyView(null));
        item.put("kind", "Process");
        item.put("scopeType", "process");
        return item;
    }

    private record Ref(String kind, ProcessInstance process,
                       CaseInstance caseInstance) {
        String id() {
            return process != null ? process.getId() : caseInstance.getId();
        }
        java.util.Date startTime() {
            return process != null ? process.getStartTime()
                    : caseInstance.getStartTime();
        }
        String startedBy() {
            return process != null ? process.getStartUserId()
                    : caseInstance.getStartUserId();
        }
        String businessKey() {
            return process != null ? process.getBusinessKey()
                    : caseInstance.getBusinessKey();
        }
        String definitionKey() {
            return process != null ? process.getProcessDefinitionKey()
                    : caseInstance.getCaseDefinitionKey();
        }
        String instanceName() {
            return process != null ? process.getName()
                    : caseInstance.getName();
        }
    }

    private Map<String, Object> instances(String tenantId, String userId,
                                          java.util.Set<String> groups,
                                          int start, int size, String query,
                                          String sort, String slaFilter,
                                          String filter,
                                          boolean includeProcess,
                                          boolean includeCase) {
        return instances(tenantId, userId, groups, start, size, query,
                sort, slaFilter, filter, includeProcess, includeCase,
                null);
    }

    private Map<String, Object> instances(String tenantId, String userId,
                                          java.util.Set<String> groups,
                                          int start, int size, String query,
                                          String sort, String slaFilter,
                                          String filter,
                                          boolean includeProcess,
                                          boolean includeCase,
                                          String caseDefinitionKey) {
        return instances(tenantId, userId, groups, start, size, query,
                sort, slaFilter, filter, includeProcess, includeCase,
                caseDefinitionKey, null);
    }

    private Map<String, Object> instances(String tenantId, String userId,
                                          java.util.Set<String> groups,
                                          int start, int size, String query,
                                          String sort, String slaFilter,
                                          String filter,
                                          boolean includeProcess,
                                          boolean includeCase,
                                          String caseDefinitionKey,
                                          String processDefinitionKey) {
        String tenant = effectiveTenant(tenantId);
        Map<String, String> definitionNames = new HashMap<>();
        java.util.Set<String> effective = effectiveGroups(tenant, userId, groups);
        // One validation policy on every Work list endpoint:
        // exact canonical values, anything else is a clean 400
        // (wave1 adv-5) instead of silently meaning "open".
        String wantedFilter = filter == null || filter.isBlank()
                ? "open" : filter.trim();
        if (!java.util.Set.of("open", "mine", "forMe")
                .contains(wantedFilter)) {
            throw new com.example.spike.work.api.WorkException(
                    com.example.spike.work.api.ErrorCodes
                            .TASK_FILTER_INVALID, 400,
                    "Unknown work filter '" + filter
                            + "'; use open or mine");
        }
        WorkTaskService.validateSortSla(sort, slaFilter, false);
        String needle = needle(query);
        boolean mineOnly = "mine".equals(wantedFilter)
                || "forMe".equals(wantedFilter);
        boolean slaActive = slaFilter != null && !slaFilter.isBlank()
                && !"all".equals(slaFilter);
        // Chip counts (For me / Open) need the mine set even when
        // the open filter is selected, like the Tasks chips
        // (wave1b ui-3); bounded by the caller's own tasks.
        java.util.Set<String> mineScopes =
                mineScopeIds(tenant, userId, effective);

        // Engine-paged fast path (wave1 GEN-3, round2): search is
        // pushed into the engine queries too (or-group
        // LikeIgnoreCase on instance name/business key/definition
        // key/definition name + exact started-by, the fields the
        // in-memory path matches), so filter, order, page and
        // totals all happen in engine queries (listPage/count)
        // instead of loading the tenant. SLA filter/sort and
        // ABAC policy keys keep the exact in-memory path below.
        // Q1-fix (QA1 major): gate once per list request (per
        // included kind) before the fast path; enforce returns
        // an empty list, warn logs + counts once per kind. The
        // memos keep the counter per-request on the slow path.
        boolean noPolicyKeys = !abacResources.hasAnyPolicyKeys(tenant,
                "bpmn", "cmmn");
        Boolean[] noPolicyMemoProcess = new Boolean[1];
        java.util.function.Supplier<Boolean> noPolicyOkProcess = () -> {
            if (noPolicyMemoProcess[0] == null) {
                noPolicyMemoProcess[0] = securityPolicies
                        .noPolicyAllows(tenant, userId, "process.view");
            }
            return noPolicyMemoProcess[0];
        };
        Boolean[] noPolicyMemoCase = new Boolean[1];
        java.util.function.Supplier<Boolean> noPolicyOkCase = () -> {
            if (noPolicyMemoCase[0] == null) {
                noPolicyMemoCase[0] = securityPolicies.noPolicyAllows(
                        tenant, userId, "case.view");
            }
            return noPolicyMemoCase[0];
        };
        if (noPolicyKeys
                && ((includeProcess && !noPolicyOkProcess.get())
                        || (includeCase && !noPolicyOkCase.get()))) {
            return emptyInstancesView(size);
        }
        if (size > 0 && !slaActive
                && (sort == null || sort.isBlank()
                        || "default".equals(sort)
                        || "newest".equals(sort)
                        || "oldest".equals(sort))
                && noPolicyKeys) {
            return instancesEnginePaged(tenant, userId, start, size,
                    !"oldest".equals(sort), mineOnly, mineScopes,
                    includeProcess, includeCase, definitionNames,
                    needle, query, caseDefinitionKey,
                    processDefinitionKey);
        }

        // ABAC without N+1: bulk variable policy keys + definition
        // keys cached per definition; full resource (variables +
        // identity links) only for rows carrying a policy key.
        Map<String, java.util.Set<String>> variableKeys =
                abacResources.variablePolicyKeysByOwner();
        Map<String, java.util.Set<String>> definitionKeys =
                new HashMap<>();
        java.util.function.BiFunction<String, String, java.util.Set<String>>
                definitionKeysOf = (modelType, definitionKey) ->
                        definitionKeys.computeIfAbsent(
                                modelType + ":" + definitionKey,
                                k -> abacResources.policyKeysForDefinition(
                                        tenant, modelType, definitionKey));
        List<Ref> refs = new java.util.ArrayList<>();
        if (includeProcess) {
            for (ProcessInstance i : tenantProcessInstances(tenant)) {
                if (processDefinitionKey != null
                        && !processDefinitionKey.equals(
                                i.getProcessDefinitionKey())) {
                    continue;
                }
                java.util.Set<String> keys = new java.util.LinkedHashSet<>(
                        definitionKeysOf.apply("bpmn",
                                i.getProcessDefinitionKey()));
                keys.addAll(variableKeys.getOrDefault(i.getId(),
                        java.util.Set.of()));
                if (keys.isEmpty() && !noPolicyOkProcess.get()) {
                    continue;
                }
                if (!keys.isEmpty()) {
                    var resource = abacResources.forProcess(tenant, i);
                    if (!securityPolicies.allowsPermission(tenant,
                            userId, effective, resource.policyKeys(),
                            "process.view", resource)) {
                        continue;
                    }
                }
                refs.add(new Ref("Process", i, null));
            }
        }
        if (includeCase) {
            for (CaseInstance i : tenantCaseInstances(tenant)) {
                if (caseDefinitionKey != null
                        && !caseDefinitionKey.equals(
                                i.getCaseDefinitionKey())) {
                    continue;
                }
                java.util.Set<String> keys = new java.util.LinkedHashSet<>(
                        definitionKeysOf.apply("cmmn",
                                i.getCaseDefinitionKey()));
                keys.addAll(variableKeys.getOrDefault(i.getId(),
                        java.util.Set.of()));
                if (keys.isEmpty() && !noPolicyOkCase.get()) {
                    continue;
                }
                if (!keys.isEmpty()) {
                    var resource = abacResources.forCase(tenant, i);
                    if (!securityPolicies.allowsPermission(tenant,
                            userId, effective, resource.policyKeys(),
                            "case.view", resource)) {
                        continue;
                    }
                }
                refs.add(new Ref("Case", null, i));
            }
        }
        java.util.function.Function<Ref, String> displayName = ref -> {
            String name = ref.instanceName();
            if (name != null && !name.isBlank()) {
                return name;
            }
            String definitionId = ref.process() != null
                    ? ref.process().getProcessDefinitionId()
                    : ref.caseInstance().getCaseDefinitionId();
            return definitionNames.computeIfAbsent(definitionId,
                    id -> ref.process() != null
                            ? processDefinitionName(id)
                            : caseDefinitionName(id));
        };
        // SLA aggregation (child-task query) only when the SLA
        // filter/sort needs it for every row; otherwise page-only.
        Map<String, SlaSummaryView> slaCache = new HashMap<>();
        java.util.function.Function<Ref, SlaSummaryView> slaOf =
                ref -> slaCache.computeIfAbsent(ref.kind() + "-" + ref.id(),
                        key -> ref.process() != null
                                ? aggregateSla(tenant,
                                        slaView(tenant, SlaWorkQuery.SCOPE_PROCESS, ref.id()),
                                        taskService.createTaskQuery()
                                                .processInstanceId(ref.id()).list())
                                : aggregateSla(tenant,
                                        slaView(tenant, SlaWorkQuery.SCOPE_CASE, ref.id()),
                                        cmmnTaskService.createTaskQuery()
                                                .scopeId(ref.id()).list()));

        if (slaActive) {
            refs.removeIf(ref -> !matchesSla(slaOf.apply(ref), slaFilter));
        }
        // Filter chip totals ignore the search needle and the
        // selected filter (same contract as Tasks totalCounts:
        // a no-result search must not zero every chip), but stay
        // inside the ABAC + SLA scope above so denied rows never
        // leak through a count.
        Map<String, Integer> filterCounts = new LinkedHashMap<>();
        filterCounts.put("mine", (int) refs.stream()
                .filter(ref -> (userId != null
                        && userId.equals(ref.startedBy()))
                        || mineScopes.contains(ref.id()))
                .count());
        filterCounts.put("open", refs.size());
        refs.removeIf(ref -> needle != null
                && !matchesText(needle, displayName.apply(ref),
                        ref.businessKey(), ref.definitionKey(),
                        ref.startedBy()));
        if (mineOnly) {
            refs.removeIf(ref -> !(userId != null
                    && userId.equals(ref.startedBy()))
                    && !mineScopes.contains(ref.id()));
        }
        Comparator<Ref> byStartDesc = Comparator.comparing(
                Ref::startTime,
                Comparator.nullsLast(Comparator.reverseOrder()));
        // Urgency sort is real on instances too (QA3-4): ranking
        // over the whole filtered set before paging, through the
        // sla/api contract (bounded by the refs, AG-3).
        boolean urgencySort = "urgency".equals(sort);
        Map<String, SlaWorkQuery.Urgency> rankings = urgencySort
                ? instanceRankings(tenant, refs) : Map.of();
        Comparator<Ref> order = switch (sort == null ? "default" : sort) {
            case "oldest" -> Comparator.comparing(Ref::startTime,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "name" -> Comparator.comparing(
                    (Ref r) -> {
                        String n = displayName.apply(r);
                        return n == null ? "" : n;
                    }, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(byStartDesc);
            case "slaDue" -> Comparator.comparing(
                    (Ref r) -> slaDue(slaOf.apply(r)),
                    Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(byStartDesc);
            case "urgency" -> Comparator.comparing(
                    (Ref r) -> rankings.get(r.id()),
                    Comparator.nullsLast(SlaWorkQuery.Urgency.ORDER))
                    .thenComparing(byStartDesc);
            // default/newest: most recent first (Work inbox scan).
            default -> byStartDesc;
        };
        refs.sort(order);
        int total = refs.size();
        int from = Math.max(0, Math.min(start, total));
        int to = size <= 0 ? total : Math.min(total, from + size);
        List<Ref> pageRefs = refs.subList(from, to);
        Map<String, SlaWorkQuery.Urgency> pageRankings = urgencySort
                ? rankings : instanceRankings(tenant, pageRefs);
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        for (Ref ref : pageRefs) {
            Map<String, Object> item = ref.process() != null
                    ? processView(tenant, ref.process(), definitionNames,
                            slaOf.apply(ref))
                    : caseView(tenant, ref.caseInstance(), definitionNames,
                            slaOf.apply(ref));
            item.put("urgency", urgencyView(pageRankings.get(ref.id())));
            item.put("kind", ref.kind());
            item.put("scopeType",
                    "Case".equals(ref.kind()) ? "case" : "process");
            items.add(item);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        view.put("total", total);
        view.put("start", from);
        view.put("size", size <= 0 ? total : size);
        // Per-kind filtered totals so Home Case/Process cards show
        // their own numbers, not the merged total twice (adv-3).
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("case", (int) refs.stream()
                .filter(r -> "Case".equals(r.kind())).count());
        counts.put("process", (int) refs.stream()
                .filter(r -> "Process".equals(r.kind())).count());
        view.put("counts", counts);
        view.put("filterCounts", filterCounts);
        return view;
    }


    /** Enforce-mode no-policy list contract: empty, counts zero. */
    private Map<String, Object> emptyInstancesView(int size) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("case", 0);
        counts.put("process", 0);
        Map<String, Integer> filterCounts = new LinkedHashMap<>();
        filterCounts.put("mine", 0);
        filterCounts.put("open", 0);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", new java.util.ArrayList<>());
        view.put("total", 0);
        view.put("start", 0);
        view.put("size", size <= 0 ? 0 : size);
        view.put("counts", counts);
        view.put("filterCounts", filterCounts);
        return view;
    }

    private Map<String, Object> emptyCompletedView(int size) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", new java.util.ArrayList<>());
        view.put("total", 0);
        view.put("start", 0);
        view.put("size", size <= 0 ? 0 : size);
        return view;
    }

    /** Engine-paged Work inbox; see fast-path conditions above. */
    private Map<String, Object> instancesEnginePaged(String tenant,
            String userId, int start, int size, boolean desc,
            boolean mineOnly, java.util.Set<String> mineScopes,
            boolean includeProcess, boolean includeCase,
            Map<String, String> definitionNames, String needle,
            String rawQuery, String caseDefinitionKey,
            String processDefinitionKey) {
        int limit = Math.max(0, start) + size;
        List<Ref> refs = new java.util.ArrayList<>();
        long caseTotal = 0;
        long processTotal = 0;
        if (includeProcess) {
            for (boolean without : tenantVariants(tenant)) {
                var query = processQuery(tenant, without, mineOnly,
                        userId, mineScopes, needle, rawQuery);
                if (processDefinitionKey != null) {
                    query.processDefinitionKey(processDefinitionKey);
                }
                processTotal += query.count();
                query.orderByStartTime();
                if (desc) query.desc(); else query.asc();
                query.listPage(0, limit).forEach(i ->
                        refs.add(new Ref("Process", i, null)));
            }
        }
        if (includeCase) {
            for (boolean without : tenantVariants(tenant)) {
                var query = caseQuery(tenant, without, mineOnly,
                        userId, mineScopes, needle, rawQuery);
                if (caseDefinitionKey != null) {
                    query.caseDefinitionKey(caseDefinitionKey);
                }
                caseTotal += query.count();
                query.orderByStartTime();
                if (desc) query.desc(); else query.asc();
                query.listPage(0, limit).forEach(i ->
                        refs.add(new Ref("Case", null, i)));
            }
        }
        Comparator<java.util.Date> dateOrder = desc
                ? Comparator.reverseOrder()
                : Comparator.naturalOrder();
        Comparator<Ref> byStart = Comparator.comparing(
                Ref::startTime, Comparator.nullsLast(dateOrder));
        refs.sort(byStart);
        int total = (int) (caseTotal + processTotal);
        int from = Math.max(0, Math.min(start, total));
        int to = Math.min(total, from + size);
        List<Ref> pageRefs = refs.subList(Math.min(from, refs.size()),
                Math.min(to, refs.size()));
        Map<String, SlaWorkQuery.Urgency> pageRankings =
                instanceRankings(tenant, pageRefs);
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        for (Ref ref : pageRefs) {
            var sla = ref.process() != null
                    ? aggregateSla(tenant,
                            slaView(tenant, SlaWorkQuery.SCOPE_PROCESS, ref.id()),
                            taskService.createTaskQuery()
                                    .processInstanceId(ref.id()).list())
                    : aggregateSla(tenant,
                            slaView(tenant, SlaWorkQuery.SCOPE_CASE, ref.id()),
                            cmmnTaskService.createTaskQuery()
                                    .scopeId(ref.id()).list());
            Map<String, Object> item = ref.process() != null
                    ? processView(tenant, ref.process(),
                            definitionNames, sla)
                    : caseView(tenant, ref.caseInstance(),
                            definitionNames, sla);
            item.put("urgency", urgencyView(pageRankings.get(ref.id())));
            item.put("kind", ref.kind());
            item.put("scopeType",
                    "Case".equals(ref.kind()) ? "case" : "process");
            items.add(item);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        view.put("total", total);
        view.put("start", from);
        view.put("size", size);
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("case", (int) caseTotal);
        counts.put("process", (int) processTotal);
        view.put("counts", counts);
        // Filter chip totals ignore search + selected filter
        // (Tasks totalCounts contract, wave1b ui-3); this path
        // only runs without ABAC policy keys, so count() cannot
        // leak a denied row.
        Map<String, Integer> filterCounts = new LinkedHashMap<>();
        filterCounts.put("mine", (int) countInstances(tenant, true,
                userId, mineScopes, includeProcess, includeCase));
        filterCounts.put("open", (int) countInstances(tenant, false,
                userId, mineScopes, includeProcess, includeCase));
        view.put("filterCounts", filterCounts);
        return view;
    }

    /** Tenant-scoped instance count for one Work filter, no search. */
    private long countInstances(String tenant, boolean mineOnly,
            String userId, java.util.Set<String> mineScopes,
            boolean includeProcess, boolean includeCase) {
        long total = 0;
        for (boolean without : tenantVariants(tenant)) {
            if (includeProcess) {
                total += processQuery(tenant, without, mineOnly,
                        userId, mineScopes, null, null).count();
            }
            if (includeCase) {
                total += caseQuery(tenant, without, mineOnly,
                        userId, mineScopes, null, null).count();
            }
        }
        return total;
    }

    /** Default tenant = blank-tenant rows + explicit default rows. */
    private List<Boolean> tenantVariants(String tenant) {
        return WorkDefaults.DEFAULT_TENANT.equals(tenant)
                ? List.of(true, false) : List.of(false);
    }

    private org.flowable.engine.runtime.ProcessInstanceQuery
            processQuery(String tenant, boolean withoutTenant,
                    boolean mineOnly, String userId,
                    java.util.Set<String> mineScopes, String needle,
                    String rawQuery) {
        var query = runtimeService.createProcessInstanceQuery();
        if (withoutTenant) {
            query.processInstanceWithoutTenantId();
        } else {
            query.processInstanceTenantId(tenant);
        }
        if (mineOnly) {
            boolean byStarter = userId != null && !userId.isBlank();
            boolean byScope = !mineScopes.isEmpty();
            if (byStarter && byScope) {
                query.or().startedBy(userId)
                        .processInstanceIds(mineScopes).endOr();
            } else if (byStarter) {
                query.startedBy(userId);
            } else if (byScope) {
                query.processInstanceIds(mineScopes);
            } else {
                query.processInstanceId("");
            }
        }
        if (needle != null) {
            String like = WorkTaskService.likePattern(needle);
            query.or().processInstanceNameLikeIgnoreCase(like)
                    .processInstanceBusinessKeyLikeIgnoreCase(like)
                    .processDefinitionKeyLikeIgnoreCase(like)
                    .processDefinitionNameLikeIgnoreCase(like)
                    .startedBy(rawQuery.trim()).endOr();
        }
        return query;
    }

    private org.flowable.cmmn.api.runtime.CaseInstanceQuery
            caseQuery(String tenant, boolean withoutTenant,
                    boolean mineOnly, String userId,
                    java.util.Set<String> mineScopes, String needle,
                    String rawQuery) {
        var query = cmmnRuntimeService.createCaseInstanceQuery();
        if (withoutTenant) {
            query.caseInstanceWithoutTenantId();
        } else {
            query.caseInstanceTenantId(tenant);
        }
        if (mineOnly) {
            boolean byStarter = userId != null && !userId.isBlank();
            boolean byScope = !mineScopes.isEmpty();
            if (byStarter && byScope) {
                query.or().caseInstanceStartedBy(userId)
                        .caseInstanceIds(mineScopes).endOr();
            } else if (byStarter) {
                query.caseInstanceStartedBy(userId);
            } else if (byScope) {
                query.caseInstanceIds(mineScopes);
            } else {
                query.caseInstanceId("");
            }
        }
        if (needle != null) {
            String like = WorkTaskService.likePattern(needle);
            query.or().caseInstanceNameLikeIgnoreCase(like)
                    .caseInstanceBusinessKeyLikeIgnoreCase(like)
                    .caseDefinitionKeyLikeIgnoreCase(like)
                    .caseDefinitionNameLikeIgnoreCase(like)
                    .caseInstanceStartedBy(rawQuery.trim()).endOr();
        }
        return query;
    }

    /** Scopes with an open task for me (assigned, or pool candidate). */
    private java.util.Set<String> mineScopeIds(String tenant, String userId,
                                               java.util.Set<String> groups) {
        java.util.Set<String> scopes = new java.util.HashSet<>();
        if (userId == null || userId.isBlank()) {
            return scopes;
        }
        Map<String, Task> byId = new LinkedHashMap<>();
        taskService.createTaskQuery().taskAssignee(userId).list()
                .forEach(t -> byId.put(t.getId(), t));
        taskService.createTaskQuery().taskCandidateUser(userId).list()
                .forEach(t -> byId.putIfAbsent(t.getId(), t));
        if (!groups.isEmpty()) {
            taskService.createTaskQuery()
                    .taskCandidateGroupIn(new java.util.ArrayList<>(groups))
                    .list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
        }
        // Case (CMMN) tasks live in the CMMN task service; without
        // these a case whose only task is mine never matches For me.
        cmmnTaskService.createTaskQuery().taskAssignee(userId).list()
                .forEach(t -> byId.putIfAbsent(t.getId(), t));
        cmmnTaskService.createTaskQuery().taskCandidateUser(userId).list()
                .forEach(t -> byId.putIfAbsent(t.getId(), t));
        if (!groups.isEmpty()) {
            cmmnTaskService.createTaskQuery()
                    .taskCandidateGroupIn(new java.util.ArrayList<>(groups))
                    .list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
        }
        for (Task task : byId.values()) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) {
                continue;
            }
            boolean mine = userId.equals(task.getAssignee())
                    || task.getAssignee() == null
                    || task.getAssignee().isBlank();
            if (!mine) {
                continue;
            }
            if (task.getProcessInstanceId() != null) {
                scopes.add(task.getProcessInstanceId());
            }
            if (task.getScopeId() != null) {
                scopes.add(task.getScopeId());
            }
        }
        return scopes;
    }

    private boolean matchesText(String needle, String... values) {
        for (String value : values) {
            if (value != null
                    && value.toLowerCase().contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesSla(SlaSummaryView sla, String slaFilter) {
        if (sla == null) {
            return "none".equals(slaFilter);
        }
        String status = sla.status();
        if (status == null || status.isBlank()) {
            String state = sla.state() == null ? ""
                    : sla.state().toUpperCase();
            if (state.equals("COMPLETED")) {
                status = "completed";
            } else if (state.equals("SUSPENDED")) {
                status = "suspended";
            } else if (sla.breached() || (sla.minutesRemaining() != null
                    && sla.minutesRemaining() < 0)) {
                status = "breached";
            } else if (sla.minutesRemaining() != null
                    && sla.minutesRemaining() <= 4 * 60) {
                status = "atRisk";
            } else {
                status = "onTrack";
            }
        }
        return status.equals(slaFilter);
    }

    private String slaDue(SlaSummaryView sla) {
        if (sla == null) {
            return null;
        }
        return sla.dueAt() != null ? sla.dueAt()
                : sla.completionDue() != null ? sla.completionDue()
                : sla.reactionDue();
    }

    private List<ProcessInstance> tenantProcessInstances(String tenant) {
        Map<String, ProcessInstance> byId = new LinkedHashMap<>();
        if (WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            runtimeService.createProcessInstanceQuery()
                    .processInstanceWithoutTenantId().list()
                    .forEach(i -> byId.put(i.getId(), i));
            runtimeService.createProcessInstanceQuery()
                    .processInstanceTenantId(tenant).list()
                    .forEach(i -> byId.putIfAbsent(i.getId(), i));
        } else {
            runtimeService.createProcessInstanceQuery()
                    .processInstanceTenantId(tenant).list()
                    .forEach(i -> byId.put(i.getId(), i));
        }
        return new java.util.ArrayList<>(byId.values());
    }

    private List<CaseInstance> tenantCaseInstances(String tenant) {
        Map<String, CaseInstance> byId = new LinkedHashMap<>();
        if (WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            cmmnRuntimeService.createCaseInstanceQuery()
                    .caseInstanceWithoutTenantId().list()
                    .forEach(i -> byId.put(i.getId(), i));
            cmmnRuntimeService.createCaseInstanceQuery()
                    .caseInstanceTenantId(tenant).list()
                    .forEach(i -> byId.putIfAbsent(i.getId(), i));
        } else {
            cmmnRuntimeService.createCaseInstanceQuery()
                    .caseInstanceTenantId(tenant).list()
                    .forEach(i -> byId.put(i.getId(), i));
        }
        return new java.util.ArrayList<>(byId.values());
    }

    private String needle(String query) {
        return query == null || query.isBlank()
                ? null : query.trim().toLowerCase();
    }

    private Map<String, Object> processView(String tenant, ProcessInstance instance,
                                            Map<String, String> definitionNames,
                                            SlaSummaryView sla) {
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
        item.put("startedBy", displayStarter(instance.getStartUserId()));
        item.put("sla", sla);
        return item;
    }

    private Map<String, Object> caseView(String tenant, CaseInstance instance,
                                         Map<String, String> definitionNames,
                                         SlaSummaryView sla) {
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
        item.put("startedBy", displayStarter(instance.getStartUserId()));
        item.put("sla", sla);
        return item;
    }

    /**
     * Engine placeholder for "no authenticated starter" is not a
     * person: expose null so the UI shows a neutral dash instead of
     * the raw system identifier.
     */
    private String displayStarter(String startUserId) {
        return startUserId == null || startUserId.isBlank()
                || "anonymousUser".equals(startUserId)
                ? null : startUserId;
    }

    /**
     * Instance SLA: the instance-scope SLA when present, otherwise
     * the most urgent open child-task SLA (breached first, then
     * earliest due) so scanning cases/processes shows urgency even
     * when the SLA lives on the task. Null when neither exists.
     */
    private SlaSummaryView aggregateSla(String tenant,
                                        SlaSummaryView own,
                                        List<Task> childTasks) {
        SlaSummaryView best = own;
        // One batch query for all child-task SLAs (latest per task
        // wins, repository returns newest first).
        Map<String, SlaSummaryView> childSla = childTasks.isEmpty()
                ? Map.of()
                : slaWorkQuery.summariesForTasks(tenant,
                        childTasks.stream().map(Task::getId).toList());
        for (Task child : childTasks) {
            SlaSummaryView candidate = childSla.get(child.getId());
            if (candidate != null
                    && (best == null || moreUrgent(candidate, best))) {
                best = candidate;
            }
        }
        return best;
    }

    private boolean moreUrgent(SlaSummaryView a, SlaSummaryView b) {
        if (a.breached() != b.breached()) {
            return a.breached();
        }
        long aMinutes = a.minutesRemaining() == null
                ? Long.MAX_VALUE : a.minutesRemaining();
        long bMinutes = b.minutesRemaining() == null
                ? Long.MAX_VALUE : b.minutesRemaining();
        return aMinutes < bMinutes;
    }

    /** Scope SLA summary; another tenant's SLA instance reads as none. */
    private SlaSummaryView slaView(String tenant, String scopeType, String scopeId) {
        return slaWorkQuery.summaryForScope(tenant, scopeType, scopeId)
                .orElse(null);
    }

    private Map<String, SlaWorkQuery.Urgency> instanceRankings(
            String tenant, List<Ref> refs) {
        return slaWorkQuery.urgencyForInstances(tenant,
                refs.stream().map(ref -> new SlaWorkQuery.InstanceRef(
                        ref.id(), ref.startTime() == null ? null
                                : ref.startTime().toInstant()))
                        .toList(),
                java.time.Instant.now());
    }

    /** Row urgency view (same shape as task rows, QA3-4). */
    static Map<String, Object> urgencyView(SlaWorkQuery.Urgency ranking) {
        Map<String, Object> view = new LinkedHashMap<>();
        if (ranking == null) {
            view.put("score", null);
            view.put("breakdown", List.of());
            view.put("caseDeadline", null);
            view.put("nearestDue", null);
            view.put("impact", null);
            view.put("suspended", false);
            view.put("rankingReason", "completed");
            return view;
        }
        view.put("score", ranking.score());
        view.put("breakdown", ranking.breakdown().stream()
                .map(c -> {
                    Map<String, Object> component = new LinkedHashMap<>();
                    component.put("code", c.code());
                    component.put("points", c.points());
                    return component;
                }).toList());
        view.put("caseDeadline", ranking.caseDeadline() == null
                ? null : ranking.caseDeadline().toString());
        view.put("nearestDue", ranking.nearestDue() == null
                ? null : ranking.nearestDue().toString());
        view.put("impact", ranking.impact());
        view.put("suspended", ranking.suspended());
        view.put("rankingReason", ranking.rankingReason());
        return view;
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
