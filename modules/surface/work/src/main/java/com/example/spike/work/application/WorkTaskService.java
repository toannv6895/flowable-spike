package com.example.spike.work.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentException;
import com.example.spike.content.api.ContentFileService;
import com.example.spike.form.api.FormTasks;
import com.example.spike.identity.api.IdentityDefaults;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.search.api.SearchIndexing;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.sla.api.SlaSummaryView;
import com.example.spike.sla.api.SlaWorkQuery;
import com.example.spike.work.api.ErrorCodes;
import com.example.spike.work.api.ProblemIds;
import com.example.spike.work.domain.WorkDefaults;
import com.example.spike.work.api.WorkException;
import com.example.spike.work.infrastructure.persistence.WorkTaskHistoryEntity;
import com.example.spike.work.infrastructure.persistence.WorkTaskHistoryRepository;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.SecurityPolicies;

/**
 * Work inbox: open BPMN + CMMN tasks of the caller's tenant (blank Flowable
 * tenant reads as the default tenant, matching the Form module), oldest
 * first. Each row carries the attached form key (form:reference or
 * flowable:formKey, null when none), the candidate users/groups from the
 * task identity links, and the task-scope SLA indicator summary
 * ({@link SlaSummaryView}: state, status, definitionKey/Version,
 * completionDue, reactionDue, dueAt, minutesRemaining, breached, timezone,
 * suspendedAt, suspendedTotalSeconds) or null when the task has no SLA.
 *
 * <p>{@code mine=true} narrows the inbox to the caller's identity (the
 * X-User/X-Groups header stand-in, same identity the Form API uses): tasks
 * assigned to the user, plus tasks whose candidate users contain the user
 * or whose candidate groups intersect the user's groups. Without a user
 * identity {@code mine} matches nothing.
 *
 * <p>Claim rules (decided): a task with candidates may only be claimed by a
 * candidate user or a member of a candidate group (403
 * {@code taskNotCandidate} otherwise); a task with no candidates at all may
 * be claimed by anyone in the tenant. A task already assigned to someone
 * else is 409 {@code taskAlreadyClaimed}; re-claiming your own task is an
 * idempotent success. Unknown tasks and other tenants' tasks are 404
 * {@code taskNotFound}, like the rest of the tenant isolation.
 */
@Service
public class WorkTaskService {

    /** Group that may act on any task (manager/admin bypass). */
    static final String ADMIN_GROUP = "admin";
    /** Mask shown instead of a password/secret variable value. */
    static final String PASSWORD_MASK = "********";
    /** Secret-looking variable names, masked on every Work read. */
    private static final java.util.regex.Pattern SENSITIVE_VARIABLE =
            java.util.regex.Pattern.compile("(?i).*(password|passwd"
                    + "|pwd|secret|token|api[-_]?key|private[-_]?key"
                    + "|access[-_]?key|authorization|credential"
                    + "|session|cookie|bearer|jwt).*");
    /** Engine NAME_ column limit; longer names are a clean 400. */
    static final int MAX_NAME_LENGTH = 255;
    static final int MAX_DESCRIPTION_LENGTH = 4000;
    /** Comment cap, same order as description (wave1 adv-6). */
    static final int MAX_COMMENT_LENGTH = 4000;
    /** Canonical list parameters: exact values only, unknown = 400
     *  on every Work endpoint (wave1 adv-5). */
    static final java.util.Set<String> SORTS = java.util.Set.of(
            "default", "newest", "oldest", "name", "slaDue", "urgency");
    /** Get Next Work claim attempts before giving up on races. */
    static final int NEXT_WORK_MAX_CLAIM_ATTEMPTS = 5;
    static final java.util.Set<String> SLA_FILTERS = java.util.Set.of(
            "all", "onTrack", "atRisk", "breached", "suspended",
            "completed", "none");
    /** Engine wording for a condition variable that was not supplied. */
    static final java.util.regex.Pattern MISSING_VARIABLE =
            java.util.regex.Pattern.compile(
                    "Unknown property used in expression: "
                            + "\\$\\{([A-Za-z_][A-Za-z0-9_]*)");
    /** Flowable priority convention. */
    static final int MIN_PRIORITY = 0;
    static final int MAX_PRIORITY = 100;

    private record Candidates(List<String> users, List<String> groups) {
        boolean isEmpty() {
            return users.isEmpty() && groups.isEmpty();
        }

        boolean contains(String userId, Set<String> userGroups) {
            return userId != null && users.contains(userId)
                    || userGroups != null && groups.stream().anyMatch(userGroups::contains);
        }
    }

    private record ResolvedTask(Task task, boolean cmmn, Candidates candidates) {
    }

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final FormTasks formTaskService;
    /** SLA reads only through the sla/api contract (AG-2). */
    private final SlaWorkQuery slaWorkQuery;
    private final CanonicalMembership membership;
    private final AssignmentTargets assignmentTargets;
    private final SecurityPolicies securityPolicies;
    private final AbacAccess abacResources;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final ContentFileService contentService;
    private final SearchIndexing searchIndexing;
    private final HistoryService historyService;
    private final WorkTaskHistoryRepository taskHistory;
    private final AuditTrail audit;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    /** Đồng bộ việc duyệt bản ghi trước khi liệt kê (tuỳ chọn). */
    private RecordApprovalWorkService recordApprovals;

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setRecordApprovals(RecordApprovalWorkService service) {
        this.recordApprovals = service;
    }

    public WorkTaskService(TaskService taskService, CmmnTaskService cmmnTaskService,
                           FormTasks formTaskService,
                           SlaWorkQuery slaWorkQuery,
                           CanonicalMembership membership,
                           AssignmentTargets assignmentTargets,
                           SecurityPolicies securityPolicies,
                           AbacAccess abacResources,
                           RuntimeService runtimeService,
                           CmmnRuntimeService cmmnRuntimeService,
                           ContentFileService contentService,
                           SearchIndexing searchIndexing,
                           HistoryService historyService,
                           WorkTaskHistoryRepository taskHistory,
                           AuditTrail audit) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.formTaskService = formTaskService;
        this.slaWorkQuery = slaWorkQuery;
        this.membership = membership;
        this.assignmentTargets = assignmentTargets;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.contentService = contentService;
        this.searchIndexing = searchIndexing;
        this.historyService = historyService;
        this.taskHistory = taskHistory;
        this.audit = audit;
    }

    /** ABAC resource + policy keys for a task (empty keys = unrestricted). */
    private com.example.spike.security.api.AbacModels.ResourceContext
            resource(String tenant, Task task) {
        boolean cmmn = task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null;
        return abacResources.forTask(tenant, task, cmmn);
    }

    /**
     * Session/token groups union canonical membership read-model and the
     * assignment virtual groups (org:unit:/org:position:/role: queues):
     * an IdP group change applies after one sync cycle, no re-login
     * needed, and dynamic queue tasks match their current members.
     */
    private Set<String> effectiveGroups(String tenant, String userId,
                                        Set<String> userGroups) {
        Set<String> effective = new java.util.LinkedHashSet<>(
                userGroups == null ? Set.of() : userGroups);
        Set<String> memberOf = membership.authoritiesForUser(tenant, userId);
        // Fail-closed (wave1b adv-1, sổ tay §7.4): the privileged
        // admin group is never taken from the caller-declared header
        // alone — it must be corroborated by the tenant directory
        // (canonical membership, or a seed user whose directory
        // entry carries it), exactly like an assignee is checked
        // against the directory. Declaring "admin" in X-Groups
        // therefore grants nothing by itself.
        boolean directoryAdmin = memberOf.contains(ADMIN_GROUP)
                || IdentityDefaults.SEED_USERS.stream()
                        .anyMatch(seed -> tenant.equals(seed.tenantId())
                                && seed.id().equals(userId)
                                && seed.groups().contains(ADMIN_GROUP));
        if (!directoryAdmin) {
            effective.remove(ADMIN_GROUP);
        }
        effective.addAll(memberOf);
        effective.addAll(assignmentTargets.virtualGroupsForUser(tenant, userId));
        return effective;
    }

    public Map<String, Object> tasks(String tenantId, String assignee, boolean mine,
                                     String userId, Set<String> userGroups) {
        return tasks(tenantId, assignee, mine ? "mine" : "open", userId,
                userGroups, 0, 0, null);
    }

    public Map<String, Object> tasks(String tenantId, String assignee, String filter,
                                     String userId, Set<String> userGroups) {
        return tasks(tenantId, assignee, filter, userId, userGroups, 0, 0, null);
    }

    /**
     * T1 inbox semantics [observed-demo 2026-12-18]: filters
     * mine (For me) / unassigned / open / completed / all — there is
     * no "Created by me" task filter. Default sort: mine/unassigned/
     * open = dueDate asc (no due last), priority desc, createTime
     * desc; completed = endTime desc; all = createTime desc.
     * Pagination start/size (size &lt;= 0 = all rows, internal
     * callers); {@code total} counts the filtered set before paging.
     * Completed rows come from historic task instances (endTime set,
     * no delete reason — abandoned/deleted tasks are in neither
     * completed nor all). Counts are computed after ABAC view
     * filtering so denied tasks do not leak through chip counts.
     */
    public Map<String, Object> tasks(String tenantId, String assignee, String filter,
                                     String userId, Set<String> userGroups,
                                     int start, int size, String query) {
        return tasks(tenantId, assignee, filter, userId, userGroups,
                start, size, query, null, null);
    }

    /**
     * Global sort + SLA filter (applied to the whole filtered set
     * before paging, never to the loaded page alone): sort is
     * default|newest|oldest|name|slaDue, slaFilter is
     * all|onTrack|atRisk|breached|suspended|completed|none.
     * Search matches the fields the card shows (name, assignee,
     * owner) and chip counts are computed inside the same search
     * scope, so counts and rows never disagree.
     */
    public Map<String, Object> tasks(String tenantId, String assignee, String filter,
                                     String userId, Set<String> userGroups,
                                     int start, int size, String query,
                                     String sort, String slaFilter) {
        String tenant = effectiveTenant(tenantId);
        userGroups = effectiveGroups(tenant, userId, userGroups);
        String wanted = normalizeFilter(filter);
        validateSortSla(sort, slaFilter);
        if (recordApprovals != null) {
            try {
                recordApprovals.syncTenant(tenant);
            } catch (RuntimeException ignored) {
                // Đồng bộ duyệt không được chặn hộp thư Work.
            }
        }
        String needle = query == null || query.isBlank()
                ? null : query.trim().toLowerCase();

        // Engine-paged fast path (wave1 adv-2, round2): search and
        // assignee narrowing are pushed into the engine queries
        // (or-group LikeIgnoreCase on name/assignee/owner, the exact
        // fields matchesSearch checks), so rows page in engine
        // queries (listPage) and chip totals come from count()
        // instead of loading the tenant. Only SLA filter/sort
        // (status computed from the SLA tables, not engine columns)
        // and tenants carrying ABAC policy keys (per-row policy
        // evaluation) keep the exact in-memory path below.
        // Q1-fix (QA1 major): a tenant with no ABAC policy keys
        // must still pass the no-policy gate once per list request
        // before any engine-paged fast path (warn logs + counts
        // once, enforce returns an empty list — the same contract
        // as per-row filtering below and the queue gate; detail
        // stays 403). The memo also keeps the would-deny counter
        // per-request, not per-row, on the in-memory path.
        boolean noPolicyKeys = !abacResources.hasAnyPolicyKeys(tenant,
                "bpmn", "cmmn");
        Boolean[] noPolicyMemo = new Boolean[1];
        java.util.function.Supplier<Boolean> noPolicyOk = () -> {
            if (noPolicyMemo[0] == null) {
                noPolicyMemo[0] = securityPolicies.noPolicyAllows(
                        tenant, userId, "task.view");
            }
            return noPolicyMemo[0];
        };
        if (noPolicyKeys && !noPolicyOk.get()) {
            return emptyTasksView(wanted, size);
        }
        boolean slaWanted = slaFilter != null && !slaFilter.isBlank()
                && !"all".equals(slaFilter);
        if (size > 0 && !slaWanted
                && (sort == null || sort.isBlank()
                        || "default".equals(sort)
                        || "newest".equals(sort)
                        || "oldest".equals(sort)
                        || "name".equals(sort))
                && noPolicyKeys) {
            return tasksEnginePaged(tenant, wanted, userId,
                    userGroups, start, size,
                    sort == null || sort.isBlank() ? "default" : sort,
                    needle,
                    assignee == null || assignee.isBlank()
                            ? null : assignee.trim());
        }

        Map<String, Task> byId = new LinkedHashMap<>();
        tenantTasks(tenant).forEach(t -> byId.put(t.getId(), t));
        // ABAC without N+1: policy keys are discovered in bulk
        // (definition keys cached per definition + variable keys in
        // a constant number of engine queries); the full resource
        // (variables/links/parent) is built only for rows that
        // actually carry a policy key.
        Map<String, Set<String>> variableKeys =
                abacResources.variablePolicyKeysByOwner();
        Map<String, Set<String>> definitionKeys = new java.util.HashMap<>();
        List<Task> open = new ArrayList<>();
        for (Task task : byId.values()) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) continue;
            if (assignee != null && !assignee.isBlank()
                    && !assignee.equals(task.getAssignee())) continue;
            Set<String> keys = policyKeysOf(tenant, task, variableKeys,
                    definitionKeys);
            if (keys.isEmpty() && !noPolicyOk.get()) {
                continue;
            }
            if (!keys.isEmpty()) {
                var resource = resource(tenant, task);
                if (!securityPolicies.allowsPermission(tenant, userId,
                        userGroups, resource.policyKeys(), "task.view",
                        resource)) {
                    continue;
                }
            }
            open.add(task);
        }
        List<HistoricTaskInstance> completed = historicCompleted(
                tenant, userId, userGroups, noPolicyOk);
        if (assignee != null && !assignee.isBlank()) {
            completed.removeIf(t -> !assignee.equals(t.getAssignee()));
        }

        // Row views (candidates, form key, SLA, breadcrumb) are
        // batch-built only for the returned page (pageViews).
        Map<String, SlaSummaryView> slaCache = new java.util.HashMap<>();
        java.util.function.Function<Task, SlaSummaryView> slaOf =
                task -> slaCache.computeIfAbsent(task.getId(),
                        id -> slaView(task));
        boolean slaActive = slaFilter != null && !slaFilter.isBlank()
                && !"all".equals(slaFilter);
        boolean slaSort = "slaDue".equals(sort);

        List<Task> openMatching = open.stream()
                .filter(task -> matchesSearch(task.getName(),
                        task.getAssignee(), task.getOwner(), needle))
                .filter(task -> !slaActive
                        || matchesSla(slaOf.apply(task), slaFilter))
                .toList();
        List<HistoricTaskInstance> completedMatching = completed.stream()
                .filter(task -> matchesSearch(task.getName(),
                        task.getAssignee(), task.getOwner(), needle))
                .filter(task -> !slaActive || "none".equals(slaFilter))
                .toList();

        // For-me set from engine candidate/assignee queries (a
        // constant number of queries), not an identity-link query
        // per unassigned task.
        Set<String> mineIds = mineIdsFromLoaded(open, userId,
                userGroups);
        Map<String, Integer> counts = new LinkedHashMap<>();
        int mineCount = 0;
        int unassignedCount = 0;
        for (Task task : openMatching) {
            if (mineIds.contains(task.getId())) mineCount++;
            if (isUnassigned(task)) unassignedCount++;
        }
        counts.put("mine", mineCount);
        counts.put("forMe", mineCount);
        counts.put("unassigned", unassignedCount);
        counts.put("open", openMatching.size());
        counts.put("completed", completedMatching.size());
        counts.put("all", openMatching.size() + completedMatching.size());
        // Chip totals ignore the search needle (ui-7: a no-result
        // search must not zero every chip); counts above stay
        // search-scoped so the empty state can point at a filter
        // where the search does have hits (adv-4).
        Map<String, Integer> totalCounts = new LinkedHashMap<>();
        List<Task> openUnsearched = open.stream()
                .filter(task -> !slaActive
                        || matchesSla(slaOf.apply(task), slaFilter))
                .toList();
        int totalMine = 0;
        int totalUnassigned = 0;
        for (Task task : openUnsearched) {
            if (mineIds.contains(task.getId())) totalMine++;
            if (isUnassigned(task)) totalUnassigned++;
        }
        int totalCompleted = (int) completed.stream()
                .filter(task -> !slaActive || "none".equals(slaFilter))
                .count();
        totalCounts.put("mine", totalMine);
        totalCounts.put("forMe", totalMine);
        totalCounts.put("unassigned", totalUnassigned);
        totalCounts.put("open", openUnsearched.size());
        totalCounts.put("completed", totalCompleted);
        totalCounts.put("all", openUnsearched.size() + totalCompleted);

        // Unified row refs so sort/page happen before any view is
        // built; completed rows carry no SLA.
        record RowRef(Task openTask, HistoricTaskInstance historic) {
            String name() {
                return openTask != null ? openTask.getName()
                        : historic.getName();
            }
            Date created() {
                return openTask != null ? openTask.getCreateTime()
                        : historic.getStartTime();
            }
        }
        List<RowRef> refs = new ArrayList<>();
        if (wanted.equals("completed") || wanted.equals("all")) {
            completedMatching.forEach(t -> refs.add(new RowRef(null, t)));
        }
        if (!wanted.equals("completed")) {
            for (Task task : openMatching) {
                boolean keep = switch (wanted) {
                    case "mine" -> mineIds.contains(task.getId());
                    case "unassigned" -> isUnassigned(task);
                    default -> true;
                };
                if (keep) {
                    refs.add(new RowRef(task, null));
                }
            }
        }
        // Urgency ranking over the whole filtered set before paging
        // (never page-local): one tenant SLA load, scored with the
        // phase-1 UrgencyScorer, ordered by the shared tie-break
        // (urgency -> case deadline -> impact -> age).
        boolean urgencySort = "urgency".equals(sort);
        Map<String, SlaWorkQuery.Urgency> rankings = urgencySort
                ? urgencyRankings(tenant, openMatching, Instant.now())
                : Map.of();
        Comparator<RowRef> byCreatedDesc = Comparator.comparing(
                RowRef::created,
                Comparator.nullsLast(Comparator.reverseOrder()));
        Comparator<RowRef> order = switch (sort == null ? "default" : sort) {
            case "newest" -> byCreatedDesc;
            case "oldest" -> Comparator.comparing(RowRef::created,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "name" -> Comparator.comparing(
                    (RowRef r) -> r.name() == null ? "" : r.name(),
                    String.CASE_INSENSITIVE_ORDER).thenComparing(byCreatedDesc);
            case "slaDue" -> Comparator
                    .comparing((RowRef r) -> r.openTask() == null
                            ? null : slaDue(slaOf.apply(r.openTask())),
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(byCreatedDesc);
            case "urgency" -> Comparator.comparing(
                    (RowRef r) -> r.openTask() != null
                            ? rankings.get(r.openTask().getId())
                            : SlaWorkQuery.Urgency.completed(
                                    r.historic().getId(),
                                    r.historic().getPriority(),
                                    r.historic().getStartTime() == null
                                            ? null
                                            : r.historic().getStartTime()
                                                    .toInstant()),
                    SlaWorkQuery.Urgency.ORDER);
            default -> wanted.equals("completed")
                    ? Comparator.comparing(
                            (RowRef r) -> r.historic() == null
                                    ? null : r.historic().getEndTime(),
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    : wanted.equals("all") ? byCreatedDesc
                    : Comparator.comparing(
                            (RowRef r) -> r.openTask() == null
                                    ? null : r.openTask().getDueDate(),
                            Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(Comparator.comparingInt(
                                    (RowRef r) -> r.openTask() == null
                                            ? 0 : r.openTask().getPriority())
                                    .reversed())
                            .thenComparing(byCreatedDesc);
        };
        refs.sort(order);
        int total = refs.size();
        int from = Math.max(0, Math.min(start, total));
        int to = size <= 0 ? total : Math.min(total, from + size);
        PageViews pageViews = pageViews(tenant, userId, userGroups,
                refs.subList(from, to).stream().map(RowRef::openTask)
                        .filter(java.util.Objects::nonNull).toList(),
                refs.subList(from, to).stream().map(RowRef::historic)
                        .filter(java.util.Objects::nonNull).toList());
        List<Map<String, Object>> rows = refs.subList(from, to).stream()
                .map(r -> r.openTask() != null
                        ? pageViews.openView(r.openTask())
                        : pageViews.historicView(r.historic()))
                .toList();
        // Row urgency always (QA3-4): the card/detail must show why
        // a task ranks where it does under every sort, not only
        // sort=urgency. Page rows only when not sorting by urgency
        // (bounded batch through the sla/api contract, AG-3).
        Map<String, SlaWorkQuery.Urgency> rowRankings = urgencySort
                ? rankings
                : urgencyRankings(tenant,
                        refs.subList(from, to).stream()
                                .map(RowRef::openTask)
                                .filter(java.util.Objects::nonNull)
                                .toList(), Instant.now());
        for (Map<String, Object> row : rows) {
            SlaWorkQuery.Urgency ranking = rowRankings.get(
                    String.valueOf(row.get("taskId")));
            row.put("urgency", ranking == null
                    ? completedUrgencyView() : urgencyView(ranking));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", new ArrayList<>(rows));
        view.put("total", total);
        view.put("start", from);
        view.put("size", size <= 0 ? total : size);
        view.put("counts", counts);
        view.put("totalCounts", totalCounts);
        view.put("filter", wanted);
        return view;
    }


    /** Engine-paged task inbox; see fast-path conditions above. */
    /** Enforce-mode no-policy list contract: empty, counts zero. */
    private Map<String, Object> emptyTasksView(String wanted,
                                               int size) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("mine", 0);
        counts.put("forMe", 0);
        counts.put("unassigned", 0);
        counts.put("open", 0);
        counts.put("completed", 0);
        counts.put("all", 0);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", new ArrayList<>());
        view.put("total", 0);
        view.put("start", 0);
        view.put("size", size <= 0 ? 0 : size);
        view.put("counts", counts);
        view.put("totalCounts", counts);
        view.put("filter", wanted);
        return view;
    }

    private Map<String, Object> tasksEnginePaged(String tenant,
            String wanted, String userId, Set<String> userGroups,
            int start, int size, String sort, String needle,
            String assignee) {
        int limit = Math.max(0, start) + size;
        Map<String, Task> openById = new LinkedHashMap<>();
        if (!"completed".equals(wanted)) {
            for (Task task : openTaskPage(tenant, wanted, userId,
                    userGroups, sort, limit, needle, assignee)) {
                openById.putIfAbsent(task.getId(), task);
            }
        }
        Map<String, HistoricTaskInstance> doneById =
                new LinkedHashMap<>();
        if ("completed".equals(wanted) || "all".equals(wanted)) {
            for (HistoricTaskInstance task : historicTaskPage(
                    tenant, sort, wanted, limit, needle, assignee)) {
                doneById.putIfAbsent(task.getId(), task);
            }
        }
        record Row(Task open, HistoricTaskInstance done) {
            String name() {
                return open != null ? open.getName() : done.getName();
            }
            java.util.Date created() {
                return open != null ? open.getCreateTime()
                        : done.getStartTime();
            }
        }
        List<Row> rows = new ArrayList<>();
        openById.values().forEach(t -> rows.add(new Row(t, null)));
        doneById.values().forEach(t -> rows.add(new Row(null, t)));
        Comparator<Row> byCreatedDesc = Comparator.comparing(
                Row::created,
                Comparator.nullsLast(Comparator.reverseOrder()));
        Comparator<Row> order = switch (sort) {
            case "newest" -> byCreatedDesc;
            case "oldest" -> Comparator.comparing(Row::created,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "name" -> Comparator.comparing(
                    (Row r) -> r.name() == null ? "" : r.name(),
                    String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(byCreatedDesc);
            default -> "completed".equals(wanted)
                    ? Comparator.comparing(
                            (Row r) -> r.done() == null ? null
                                    : r.done().getEndTime(),
                            Comparator.nullsLast(
                                    Comparator.reverseOrder()))
                    : "all".equals(wanted) ? byCreatedDesc
                    : Comparator.comparing(
                            (Row r) -> r.open() == null ? null
                                    : r.open().getDueDate(),
                            Comparator.nullsLast(
                                    Comparator.naturalOrder()))
                            .thenComparing(Comparator.comparingInt(
                                    (Row r) -> r.open() == null ? 0
                                            : r.open().getPriority())
                                    .reversed())
                            .thenComparing(byCreatedDesc);
        };
        rows.sort(order);

        // Chip counts in two aggregate queries (open slices +
        // completed) instead of six engine count() calls plus an
        // unbounded For-me entity load: mineTaskIds materialised
        // every candidate task (BPMN and CMMN queries over the same
        // task table, so twice) just to take its size, which made
        // list latency grow with the whole candidate pool.
        ChipCounts chips = chipCounts(tenant, userId, userGroups,
                needle, assignee);
        long openCount = chips.open();
        long unassignedCount = chips.unassigned();
        long completedCount = chips.completed();
        int mineCount = (int) chips.mine();
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("mine", mineCount);
        counts.put("forMe", mineCount);
        counts.put("unassigned", (int) unassignedCount);
        counts.put("open", (int) openCount);
        counts.put("completed", (int) completedCount);
        counts.put("all", (int) (openCount + completedCount));
        Map<String, Integer> totalCounts = counts;
        if (needle != null) {
            ChipCounts totals = chipCounts(tenant, userId, userGroups,
                    null, assignee);
            long totalOpen = totals.open();
            long totalUnassigned = totals.unassigned();
            long totalCompleted = totals.completed();
            int totalMine = (int) totals.mine();
            totalCounts = new LinkedHashMap<>();
            totalCounts.put("mine", totalMine);
            totalCounts.put("forMe", totalMine);
            totalCounts.put("unassigned", (int) totalUnassigned);
            totalCounts.put("open", (int) totalOpen);
            totalCounts.put("completed", (int) totalCompleted);
            totalCounts.put("all", (int) (totalOpen + totalCompleted));
        }
        int total = switch (wanted) {
            case "mine" -> mineCount;
            case "unassigned" -> (int) unassignedCount;
            case "completed" -> (int) completedCount;
            case "all" -> (int) (openCount + completedCount);
            default -> (int) openCount;
        };
        int from = Math.max(0, Math.min(start, total));
        int to = Math.min(total, from + size);
        List<Row> pageRows = rows.subList(Math.min(from, rows.size()),
                Math.min(to, rows.size()));
        PageViews pageViews = pageViews(tenant, userId, userGroups,
                pageRows.stream().map(Row::open)
                        .filter(java.util.Objects::nonNull).toList(),
                pageRows.stream().map(Row::done)
                        .filter(java.util.Objects::nonNull).toList());
        List<Map<String, Object>> items = pageRows.stream()
                .map(r -> r.open() != null
                        ? pageViews.openView(r.open())
                        : pageViews.historicView(r.done()))
                .toList();
        // Row urgency under every sort (QA3-4), page-batched.
        Map<String, SlaWorkQuery.Urgency> pageRankings =
                urgencyRankings(tenant, pageRows.stream()
                        .map(Row::open)
                        .filter(java.util.Objects::nonNull).toList(),
                        Instant.now());
        for (Map<String, Object> item : items) {
            SlaWorkQuery.Urgency ranking = pageRankings.get(
                    String.valueOf(item.get("taskId")));
            item.put("urgency", ranking == null
                    ? completedUrgencyView() : urgencyView(ranking));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", new ArrayList<>(items));
        view.put("total", total);
        view.put("start", from);
        view.put("size", size);
        view.put("counts", counts);
        view.put("totalCounts", totalCounts);
        view.put("filter", wanted);
        return view;
    }

    private List<Boolean> taskTenantVariants(String tenant) {
        return WorkDefaults.DEFAULT_TENANT.equals(tenant)
                ? List.of(true, false) : List.of(false);
    }

    /**
     * One engine page of open tasks for the filter. BPMN and CMMN
     * task services share the same task table and an unscoped
     * query on either returns every task, so querying both (the
     * old shape) returned each row twice and doubled count()
     * totals; one service is the whole set.
     */
    private List<Task> openTaskPage(String tenant, String wanted,
            String userId, Set<String> userGroups, String sort,
            int limit, String needle, String assignee) {
        List<Task> out = new ArrayList<>();
        for (boolean without : taskTenantVariants(tenant)) {
            for (var query : openTaskQueries(tenant, without,
                    wanted, userId, userGroups, needle, assignee)) {
                orderOpenTasks(query, sort, wanted);
                out.addAll(query.listPage(0, limit));
            }
        }
        return out;
    }

    private long openTaskCount(String tenant, String wanted,
            String userId, Set<String> userGroups, String needle,
            String assignee) {
        long total = 0;
        for (boolean without : taskTenantVariants(tenant)) {
            for (var query : openTaskQueries(tenant, without,
                    wanted, userId, userGroups, needle, assignee)) {
                total += query.count();
            }
        }
        return total;
    }

    /**
     * Engine queries for one filter slice. Mine is the union of
     * assigned-to-me and unassigned-pool-candidate queries; the
     * caller dedupes by task id.
     */
    private List<org.flowable.task.api.TaskQuery> openTaskQueries(
            String tenant, boolean withoutTenant,
            String wanted, String userId, Set<String> userGroups,
            String needle, String assignee) {
        java.util.function.Supplier<org.flowable.task.api.TaskQuery>
                fresh = () -> {
                    var query = taskService.createTaskQuery();
                    if (withoutTenant) {
                        query.taskWithoutTenantId();
                    } else {
                        query.taskTenantId(tenant);
                    }
                    if (assignee != null) {
                        query.taskAssignee(assignee);
                    }
                    if (needle != null) {
                        String like = likePattern(needle);
                        query.or().taskNameLikeIgnoreCase(like)
                                .taskAssigneeLikeIgnoreCase(like)
                                .taskOwnerLikeIgnoreCase(like).endOr();
                    }
                    return query;
                };
        List<org.flowable.task.api.TaskQuery> queries =
                new ArrayList<>();
        switch (wanted) {
            case "unassigned" -> queries.add(fresh.get().taskUnassigned());
            case "mine" -> {
                if (userId != null && !userId.isBlank()) {
                    queries.add(fresh.get().taskAssignee(userId));
                    queries.add(fresh.get().taskCandidateUser(userId)
                            .taskUnassigned());
                    if (userGroups != null && !userGroups.isEmpty()) {
                        queries.add(fresh.get()
                                .taskCandidateGroupIn(
                                        new ArrayList<>(userGroups))
                                .taskUnassigned());
                    }
                }
            }
            default -> queries.add(fresh.get());
        }
        return queries;
    }

    private void orderOpenTasks(
            org.flowable.task.api.TaskQuery query, String sort,
            String wanted) {
        // "all" merges open+completed newest-created first, so the
        // fetched window must be newest-created too; due-date order
        // would drop recent rows outside the window.
        if ("default".equals(sort) && "all".equals(wanted)) {
            query.orderByTaskCreateTime().desc();
            return;
        }
        switch (sort) {
            case "newest" -> query.orderByTaskCreateTime().desc();
            case "oldest" -> query.orderByTaskCreateTime().asc();
            case "name" -> query.orderByTaskName().asc()
                    .orderByTaskCreateTime().desc();
            default -> query.orderByDueDateNullsLast()
                    .orderByTaskPriority().desc()
                    .orderByTaskCreateTime().desc();
        }
    }

    private List<HistoricTaskInstance> historicTaskPage(
            String tenant, String sort, String wanted, int limit,
            String needle, String assignee) {
        List<HistoricTaskInstance> out = new ArrayList<>();
        for (boolean without : taskTenantVariants(tenant)) {
            var query = historicQuery(tenant, without, needle,
                    assignee);
            switch (sort) {
                case "oldest" -> query
                        .orderByHistoricTaskInstanceStartTime().asc();
                case "name" -> query.orderByTaskName().asc()
                        .orderByHistoricTaskInstanceStartTime().desc();
                case "newest" -> query
                        .orderByHistoricTaskInstanceStartTime().desc();
                default -> {
                    if ("completed".equals(wanted)) {
                        query.orderByHistoricTaskInstanceEndTime()
                                .desc();
                    } else {
                        query.orderByHistoricTaskInstanceStartTime()
                                .desc();
                    }
                }
            }
            out.addAll(query.listPage(0, limit));
        }
        return out;
    }

    private long historicTaskCount(String tenant, String needle,
            String assignee) {
        long total = 0;
        for (boolean without : taskTenantVariants(tenant)) {
            total += historicQuery(tenant, without, needle, assignee)
                    .count();
        }
        return total;
    }

    private org.flowable.task.api.history.HistoricTaskInstanceQuery
            historicQuery(String tenant, boolean withoutTenant,
                    String needle, String assignee) {
        var query = historyService.createHistoricTaskInstanceQuery()
                .finished().taskWithoutDeleteReason();
        if (withoutTenant) {
            query.taskWithoutTenantId();
        } else {
            query.taskTenantId(tenant);
        }
        if (assignee != null) {
            query.taskAssignee(assignee);
        }
        if (needle != null) {
            String like = likePattern(needle);
            query.or().taskNameLikeIgnoreCase(like)
                    .taskAssigneeLikeIgnoreCase(like)
                    .taskOwnerLikeIgnoreCase(like).endOr();
        }
        return query;
    }

    /** SQL LIKE contains-pattern with user wildcards escaped. */
    static String likePattern(String needle) {
        return "%" + needle.replace("\\", "\\\\")
                .replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private boolean matchesSearch(String name, String assignee,
                                  String owner, String needle) {
        if (needle == null) {
            return true;
        }
        return nameMatches(name, needle) || nameMatches(assignee, needle)
                || nameMatches(owner, needle);
    }

    /** SLA status bucket, mirroring the Work UI filter options. */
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

    private String normalizeFilter(String filter) {
        String wanted = filter == null || filter.isBlank()
                ? "open" : filter.trim();
        return switch (wanted) {
            case "mine", "forMe" -> "mine";
            case "unassigned", "open", "completed", "all" -> wanted;
            default -> throw new WorkException(
                    ErrorCodes.TASK_FILTER_INVALID, 400,
                    ProblemIds.TASK_FILTER_INVALID,
                    "Unknown task filter " + wanted
                            + " (mine|unassigned|open|completed|all)");
        };
    }

    /** Shared sort/SLA validation (tasks + instances parity). */
    static void validateSortSla(String sort, String slaFilter) {
        validateSortSla(sort, slaFilter, true);
    }

    /**
     * {@code urgency} ranking is a valid sort on task AND instance
     * lists (QA3-4): the shared sort state must never make the
     * instances query 400. {@code allowUrgency} is retained for
     * call-site compatibility and no longer rejects.
     */
    static void validateSortSla(String sort, String slaFilter,
                                boolean allowUrgency) {
        if (sort != null && !sort.isBlank() && !SORTS.contains(sort)) {
            throw new WorkException(ErrorCodes.TASK_FILTER_INVALID, 400,
                    ProblemIds.TASK_FILTER_INVALID,
                    "Unknown sort " + sort
                            + " (default|newest|oldest|name|slaDue|urgency)");
        }
        if (slaFilter != null && !slaFilter.isBlank()
                && !SLA_FILTERS.contains(slaFilter)) {
            throw new WorkException(ErrorCodes.TASK_FILTER_INVALID, 400,
                    ProblemIds.TASK_FILTER_INVALID,
                    "Unknown SLA filter " + slaFilter
                            + " (all|onTrack|atRisk|breached|suspended"
                            + "|completed|none)");
        }
    }

    private Comparator<Task> openSort() {
        return Comparator
                .comparing(Task::getDueDate,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Comparator.comparingInt(Task::getPriority)
                        .reversed())
                .thenComparing(Task::getCreateTime,
                        Comparator.nullsLast(Comparator.reverseOrder()));
    }

    private boolean isUnassigned(Task task) {
        return task.getAssignee() == null || task.getAssignee().isBlank();
    }

    private boolean nameMatches(String name, String needle) {
        return name != null && name.toLowerCase().contains(needle);
    }

    /**
     * Completed tasks of the tenant, ABAC task.view filtered exactly
     * like open tasks so denied tasks leak through neither rows nor
     * counts. Tenant is pushed into the engine query (blank tenant =
     * default tenant rows plus explicitly-default rows).
     */
    private List<HistoricTaskInstance> historicCompleted(String tenant,
                                                         String userId,
                                                         Set<String> groups,
                                                         java.util.function
                                                                 .Supplier<Boolean>
                                                                 noPolicyOk) {
        List<HistoricTaskInstance> completed = new ArrayList<>();
        Map<String, HistoricTaskInstance> byId = new LinkedHashMap<>();
        var query = historyService.createHistoricTaskInstanceQuery()
                .finished();
        if (WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            query.taskWithoutTenantId().list()
                    .forEach(t -> byId.put(t.getId(), t));
            historyService.createHistoricTaskInstanceQuery().finished()
                    .taskTenantId(tenant).list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
        } else {
            query.taskTenantId(tenant).list()
                    .forEach(t -> byId.put(t.getId(), t));
        }
        Map<String, Set<String>> variableKeys =
                abacResources.historicVariablePolicyKeysByOwner();
        Map<String, Set<String>> definitionKeys = new java.util.HashMap<>();
        for (HistoricTaskInstance task : byId.values()) {
            if (task.getEndTime() == null) continue;
            if (task.getDeleteReason() != null
                    && !task.getDeleteReason().isBlank()) continue;
            boolean cmmn = task.getScopeDefinitionId() != null
                    && task.getProcessDefinitionId() == null;
            String definitionId = cmmn ? task.getScopeDefinitionId()
                    : task.getProcessDefinitionId();
            Set<String> keys = new java.util.LinkedHashSet<>(
                    definitionKeys.computeIfAbsent(
                            (cmmn ? "cmmn:" : "bpmn:")
                                    + definitionKeyOf(definitionId),
                            k -> abacResources.policyKeysForDefinition(
                                    tenant, cmmn ? "cmmn" : "bpmn",
                                    definitionKeyOf(definitionId))));
            keys.addAll(variableKeys.getOrDefault(task.getId(), Set.of()));
            if (task.getProcessInstanceId() != null) {
                keys.addAll(variableKeys.getOrDefault(
                        task.getProcessInstanceId(), Set.of()));
            }
            if (keys.isEmpty() && !noPolicyOk.get()) {
                continue;
            }
            if (!keys.isEmpty()) {
                var resource = abacResources.forHistoricTask(tenant, task);
                if (!securityPolicies.allowsPermission(tenant, userId,
                        groups, resource.policyKeys(), "task.view",
                        resource)) {
                    continue;
                }
            }
            completed.add(task);
        }
        return completed;
    }

    /** Open BPMN+CMMN tasks of one tenant, tenant pushed to query. */
    private List<Task> tenantTasks(String tenant) {
        Map<String, Task> byId = new LinkedHashMap<>();
        if (WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            taskService.createTaskQuery().taskWithoutTenantId().list()
                    .forEach(t -> byId.put(t.getId(), t));
            taskService.createTaskQuery().taskTenantId(tenant).list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
            cmmnTaskService.createTaskQuery().taskWithoutTenantId().list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
            cmmnTaskService.createTaskQuery().taskTenantId(tenant).list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
        } else {
            taskService.createTaskQuery().taskTenantId(tenant).list()
                    .forEach(t -> byId.put(t.getId(), t));
            cmmnTaskService.createTaskQuery().taskTenantId(tenant).list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
        }
        return new ArrayList<>(byId.values());
    }

    /** Historic (completed) task of the tenant, or null. */
    private HistoricTaskInstance historicTask(String tenantId, String taskId) {
        HistoricTaskInstance task = historyService
                .createHistoricTaskInstanceQuery().taskId(taskId)
                .singleResult();
        if (task == null || !effectiveTenant(tenantId)
                .equals(effectiveTenant(task.getTenantId()))) {
            return null;
        }
        return task;
    }

    /**
     * Claim a task for the caller under the rules in the class javadoc.
     * Returns the updated task row (same shape as the inbox items).
     */
    @Transactional
    public Map<String, Object> claim(String tenantId, String userId, Set<String> userGroups,
                                     String taskId) {
        if (userId == null || userId.isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403, ProblemIds.MISSING_USER_IDENTITY,
                    "Claiming a task requires a user identity");
        }
        userGroups = effectiveGroups(effectiveTenant(tenantId), userId, userGroups);
        ResolvedTask resolved = resolve(tenantId, taskId);
        Task task = resolved.task();
        if (userId.equals(task.getAssignee())) {
            return toView(task, resolved.candidates());
        }
        if (task.getAssignee() != null && !task.getAssignee().isBlank()) {
            throw new WorkException(ErrorCodes.TASK_ALREADY_CLAIMED, 409,
                    ProblemIds.TASK_ALREADY_CLAIMED,
                    // Never name the (possibly redacted) assignee or
                    // the raw task id in the conflict: reported state
                    // must match the masked list/detail (wave1
                    // runtime-1, sổ tay §7.2).
                    "This task is already assigned to someone else");
        }
        var resource = resource(effectiveTenant(tenantId), task);
        securityPolicies.enforcePermission(effectiveTenant(tenantId),
                userId, userGroups, resource.policyKeys(),
                "task.claim", resource);
        if (!resolved.candidates().isEmpty()
                && !resolved.candidates().contains(userId, userGroups)) {
            throw new WorkException(ErrorCodes.TASK_NOT_CANDIDATE, 403,
                    ProblemIds.TASK_NOT_CANDIDATE,
                    "You are not a candidate for this task");
        }
        try {
            withAuthenticatedUser(userId, () -> {
                if (resolved.cmmn()) {
                    cmmnTaskService.claim(taskId, userId);
                } else {
                    taskService.claim(taskId, userId);
                }
            });
            // The optimistic-lock flush often fires on the first
            // query after claim, not inside claim itself: the
            // history/audit/read-back below stay inside the same
            // conflict mapping so a race loser is always the clean
            // 409, never a raw 500 (wave1b adv-2, sổ tay §7.2).
            recordHistory(task, "USER_TASK_ASSIGNEE_CHANGED", userId,
                    userId);
            // Claim lands on the scoped trail like comment/document
            // (task sub-scope of the parent case/process), so
            // scopeType=task finds it (wave1b adversarial-1). The
            // idempotent re-claim above returns before this point.
            auditTaskEvent(tenantId, userId, task, "claim");
            searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                    taskId, null);
            ResolvedTask claimed = resolve(tenantId, taskId);
            Map<String, Object> view = toView(claimed.task(),
                    claimed.candidates());
            // Flush now: the optimistic-lock / row-lock failure of
            // a race loser must surface inside this try (mapped to
            // 409 below), not at transaction commit as a raw 500
            // (wave1b adv-2).
            if (entityManager != null) {
                entityManager.flush();
            }
            return view;
        } catch (WorkException known) {
            throw known;
        } catch (RuntimeException race) {
            throw conflictFailure(race, true);
        }
    }

    /**
     * Urgency ranking per open task through the sla/api contract
     * (AG-2/AG-3: bounded by the supplied tasks, no tenant load):
     * task SLA score, case deadline tie-break, impact = task
     * priority. Tasks without SLA score 0; suspended sorts last.
     */
    private Map<String, SlaWorkQuery.Urgency> urgencyRankings(
            String tenant, List<Task> tasks, Instant now) {
        return slaWorkQuery.urgencyForTasks(tenant,
                tasks.stream().map(task -> new SlaWorkQuery.TaskRef(
                        task.getId(), task.getScopeId(),
                        task.getPriority(),
                        task.getCreateTime() == null ? null
                                : task.getCreateTime().toInstant(),
                        task.isSuspended())).toList(), now);
    }

    private Map<String, Object> urgencyView(SlaWorkQuery.Urgency ranking) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("score", ranking.score());
        view.put("breakdown", ranking.breakdown().stream()
                .map(c -> {
                    Map<String, Object> component = new LinkedHashMap<>();
                    component.put("code", c.code());
                    component.put("points", c.points());
                    return component;
                }).toList());
        view.put("caseDeadline", iso(ranking.caseDeadline()));
        view.put("nearestDue", iso(ranking.nearestDue()));
        view.put("impact", ranking.impact());
        view.put("suspended", ranking.suspended());
        view.put("rankingReason", ranking.rankingReason());
        return view;
    }

    private Map<String, Object> completedUrgencyView() {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("score", null);
        view.put("breakdown", List.of());
        view.put("caseDeadline", null);
        view.put("nearestDue", null);
        view.put("impact", null);
        view.put("suspended", false);
        view.put("rankingReason", "completed");
        return view;
    }

    /**
     * Get Next Work: pick the highest-urgency task the caller may
     * actually take — unassigned, not suspended (task or SLA),
     * delegation not pending, candidate user/group ("skill") match
     * or no candidates, ABAC task.view+task.claim allowed when policy
     * keys exist, urgency at/above the queue threshold, optional
     * queue (candidate group) filter. Completed tasks are never in
     * the open set. Tie-break is the shared ranking rule (case
     * deadline -> impact -> age) and the response carries the
     * ranking reason plus exact considered/eligible/below-threshold
     * counts.
     *
     * <p>{@code claim=true} (default) claims through the existing
     * claim path (candidate/ABAC re-enforced there; a race loser
     * moves to the next candidate, up to
     * {@link #NEXT_WORK_MAX_CLAIM_ATTEMPTS}); {@code claim=false} is a
     * peek with no effect, labelled {@code claimed=false}. No
     * eligible work is a 200 with {@code task=null} and
     * {@code reason=NO_ELIGIBLE_WORK}, never an error.
     *
     * <p>Transactional so the nested claim runs in a real
     * transaction (its flush/optimistic-lock mapping depends on it);
     * a caught race exception does not mark the transaction
     * rollback-only because it never crosses a proxy boundary.
     */
    @Transactional
    public Map<String, Object> getNextWork(String tenantId, String userId,
                                           Set<String> userGroups,
                                           Integer minUrgency,
                                           String queue, boolean claim) {
        if (userId == null || userId.isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    ProblemIds.MISSING_USER_IDENTITY,
                    "Get Next Work requires a user identity");
        }
        int threshold = minUrgency == null ? 0 : minUrgency;
        if (threshold < 0 || threshold > 100) {
            throw new WorkException(ErrorCodes.TASK_FILTER_INVALID, 400,
                    ProblemIds.TASK_FILTER_INVALID,
                    "minUrgency must be 0..100");
        }
        String tenant = effectiveTenant(tenantId);
        Set<String> groups = effectiveGroups(tenant, userId, userGroups);
        String queueName = queue == null || queue.isBlank()
                ? null : queue.trim();

        List<Task> open = new ArrayList<>();
        for (Task task : tenantTasks(tenant)) {
            if (tenant.equals(effectiveTenant(task.getTenantId()))) {
                open.add(task);
            }
        }
        Map<String, SlaWorkQuery.Urgency> rankings =
                urgencyRankings(tenant, open, Instant.now());
        boolean abacActive = abacResources.hasAnyPolicyKeys(tenant,
                "bpmn", "cmmn");
        // Q1: tenant with no policy keys at all still goes through
        // the no-policy gate (warn counts once, enforce empties).
        boolean noPolicyOk = abacActive
                || securityPolicies.noPolicyAllows(tenant, userId,
                        "task.view");

        List<Task> eligible = new ArrayList<>();
        int belowThreshold = 0;
        for (Task task : open) {
            SlaWorkQuery.Urgency ranking = rankings.get(task.getId());
            if (!isUnassigned(task) || task.isSuspended()
                    || ranking.tier() != SlaWorkQuery.Urgency.TIER_ACTIVE
                    || (task.getDelegationState() != null
                            && "PENDING".equals(
                                    task.getDelegationState().name()))) {
                continue;
            }
            Candidates candidates = candidates(task);
            if (queueName != null
                    && !candidates.groups().contains(queueName)) {
                continue;
            }
            if (!candidates.isEmpty()
                    && !candidates.contains(userId, groups)) {
                continue;
            }
            if (!noPolicyOk) {
                continue;
            }
            if (abacActive) {
                var resource = resource(tenant, task);
                if ((resource.policyKeys().isEmpty()
                        && !securityPolicies.noPolicyAllows(tenant,
                                userId, "task.view"))
                        || (!resource.policyKeys().isEmpty()
                        && (!securityPolicies.allowsPermission(tenant,
                                userId, groups, resource.policyKeys(),
                                "task.view", resource)
                                || !securityPolicies.allowsPermission(
                                        tenant, userId, groups,
                                        resource.policyKeys(),
                                        "task.claim", resource)))) {
                    continue;
                }
            }
            if (ranking.score() < threshold) {
                belowThreshold++;
                continue;
            }
            eligible.add(task);
        }
        eligible.sort(Comparator.comparing(
                (Task t) -> rankings.get(t.getId()),
                SlaWorkQuery.Urgency.ORDER));

        Map<String, Object> view = new LinkedHashMap<>();
        view.put("minUrgency", threshold);
        view.put("queue", queueName);
        // Enforce no-policy: do not leak even the considered count.
        view.put("considered", noPolicyOk ? open.size() : 0);
        view.put("eligible", eligible.size());
        view.put("belowThreshold", belowThreshold);
        if (eligible.isEmpty()) {
            view.put("task", null);
            view.put("claimed", false);
            view.put("urgency", null);
            view.put("rankingReason", null);
            view.put("reason", "NO_ELIGIBLE_WORK");
            return view;
        }
        if (!claim) {
            Task next = eligible.get(0);
            Map<String, Object> row = listView(tenant, userId, groups,
                    next, candidates(next));
            row.put("urgency", urgencyView(rankings.get(next.getId())));
            view.put("task", row);
            view.put("claimed", false);
            view.put("urgency", urgencyView(rankings.get(next.getId())));
            view.put("rankingReason",
                    rankings.get(next.getId()).rankingReason());
            view.put("reason", "SELECTED");
            return view;
        }
        int attempts = 0;
        for (Task next : eligible) {
            if (++attempts > NEXT_WORK_MAX_CLAIM_ATTEMPTS) {
                break;
            }
            try {
                Map<String, Object> row = claim(tenant, userId, groups,
                        next.getId());
                row.put("urgency",
                        urgencyView(rankings.get(next.getId())));
                view.put("task", row);
                view.put("claimed", true);
                view.put("urgency",
                        urgencyView(rankings.get(next.getId())));
                view.put("rankingReason",
                        rankings.get(next.getId()).rankingReason());
                view.put("reason", "SELECTED");
                return view;
            } catch (WorkException race) {
                // Taken/completed/denied between selection and claim:
                // move to the next candidate instead of failing the
                // whole Get Next Work. Other errors stay loud.
                if (race.getStatus() != 409 && race.getStatus() != 403
                        && race.getStatus() != 404) {
                    throw race;
                }
            }
        }
        view.put("task", null);
        view.put("claimed", false);
        view.put("urgency", null);
        view.put("rankingReason", null);
        view.put("reason", "NO_ELIGIBLE_WORK");
        return view;
    }

    /** Task comments (ABAC view to read, comment to add). */
    public Map<String, Object> comments(String tenantId, String userId,
                                        Set<String> userGroups,
                                        String taskId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.view");
        requireInvolved(tenantId, userId, userGroups, resolved, true);
        return Map.of("items", commentViews(taskId));
    }

    private List<Map<String, Object>> commentViews(String taskId) {
        List<Map<String, Object>> items = new ArrayList<>(
                taskService.getTaskComments(taskId).stream().map(comment -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", comment.getId());
                    item.put("userId", comment.getUserId());
                    item.put("message", comment.getFullMessage());
                    item.put("time", iso(comment.getTime()));
                    return item;
                }).toList());
        items.sort(Comparator.comparing(
                item -> String.valueOf(item.get("time"))));
        return items;
    }

    @Transactional
    public Map<String, Object> addComment(String tenantId, String userId,
                                          Set<String> userGroups,
                                          String taskId, String message) {
        // Resolve (tenant check) before validating the body, so a
        // cross-tenant id is the same 404 whatever the body holds
        // — no existence oracle (wave1b adv-4, sổ tay §7.4).
        ResolvedTask resolved = resolve(tenantId, taskId);
        validComment(message);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.create");
        requireInvolved(tenantId, userId, userGroups, resolved, true);
        var comment = withAuthenticatedUser(userId, () ->
                taskService.addComment(taskId,
                        resolved.task().getProcessInstanceId(),
                        message.trim()));
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", comment.getId());
        item.put("userId", comment.getUserId() != null
                ? comment.getUserId() : userId);
        item.put("message", message.trim());
        item.put("mentions", java.util.regex.Pattern.compile("@([A-Za-z0-9_.-]+)")
                .matcher(message).results().map(m -> m.group(1)).toList());
        item.put("time", iso(comment.getTime()));
        auditComment(tenantId, userId, resolved.task(), "create",
                message.trim());
        return item;
    }

    /**
     * Edit own comment (task.comment.edit; another user's comment
     * needs the same permission and is still refused unless the
     * caller authored it or holds task.delete-level ownership via
     * ABAC — own semantics, demo permission split observed).
     */
    @Transactional
    public Map<String, Object> editComment(String tenantId, String userId,
                                           Set<String> userGroups,
                                           String taskId, String commentId,
                                           String message) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        validComment(message);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.edit");
        var comment = requiredComment(taskId, commentId);
        if (comment.getUserId() != null
                && !comment.getUserId().equals(userId)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "Only the comment author can edit it");
        }
        comment.setFullMessage(message.trim());
        taskService.saveComment(comment);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", comment.getId());
        item.put("userId", comment.getUserId());
        item.put("message", message.trim());
        item.put("time", iso(comment.getTime()));
        auditComment(tenantId, userId, resolved.task(), "edit",
                message.trim());
        return item;
    }

    @Transactional
    public Map<String, Object> deleteComment(String tenantId, String userId,
                                             Set<String> userGroups,
                                             String taskId,
                                             String commentId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.delete");
        var comment = requiredComment(taskId, commentId);
        if (comment.getUserId() != null
                && !comment.getUserId().equals(userId)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "Only the comment author can delete it");
        }
        taskService.deleteComment(commentId);
        // Deleted text is not retained in the audit detail.
        auditComment(tenantId, userId, resolved.task(), "delete", null);
        return Map.of("id", commentId, "deleted", true);
    }

    /**
     * Comment lifecycle on the unified audit + the case/process
     * scoped trail, like document/task events (one timeline per
     * instance; a standalone task scopes to itself).
     */
    /** Task lifecycle event on the parent scoped trail. */
    private void auditTaskEvent(String tenantId, String userId, Task task,
                                String verb) {
        String scopeType;
        String scopeId;
        if (task.getScopeId() != null) {
            scopeType = AuditDefaults.SCOPE_CMMN;
            scopeId = task.getScopeId();
        } else if (task.getProcessInstanceId() != null) {
            scopeType = AuditDefaults.SCOPE_BPMN;
            scopeId = task.getProcessInstanceId();
        } else {
            scopeType = AuditDefaults.SCOPE_TASK;
            scopeId = task.getId();
        }
        audit.record(AuditTrail.AuditEvent.user(
                tenantId, AuditDefaults.BUSINESS, "task." + verb,
                userId, "task", task.getId(), AuditDefaults.SUCCESS,
                task.getName())
                .withScope(scopeType, scopeId, task.getId(),
                        "task", verb));
    }

    private void auditComment(String tenantId, String userId, Task task,
                              String verb, String detail) {
        String scopeType;
        String scopeId;
        if (task.getScopeId() != null) {
            scopeType = AuditDefaults.SCOPE_CMMN;
            scopeId = task.getScopeId();
        } else if (task.getProcessInstanceId() != null) {
            scopeType = AuditDefaults.SCOPE_BPMN;
            scopeId = task.getProcessInstanceId();
        } else {
            scopeType = AuditDefaults.SCOPE_TASK;
            scopeId = task.getId();
        }
        audit.record(AuditTrail.AuditEvent.user(
                tenantId, AuditDefaults.BUSINESS, "comment." + verb,
                userId, "task", task.getId(), AuditDefaults.SUCCESS,
                detail)
                .withScope(scopeType, scopeId, task.getId(),
                        "comment", verb));
    }

    private org.flowable.engine.task.Comment requiredComment(
            String taskId, String commentId) {
        var comment = taskService.getComment(commentId);
        if (comment == null || !taskId.equals(comment.getTaskId())) {
            throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                    ProblemIds.TASK_NOT_FOUND, "Comment not found");
        }
        return comment;
    }

    /** Run with the caller as engine-authenticated user (task log). */
    private <T> T withAuthenticatedUser(String userId,
                                        java.util.function.Supplier<T> run) {
        String previous = Authentication.getAuthenticatedUserId();
        try {
            Authentication.setAuthenticatedUserId(userId);
            return run.get();
        } finally {
            Authentication.setAuthenticatedUserId(previous);
        }
    }

    private void withAuthenticatedUser(String userId, Runnable run) {
        withAuthenticatedUser(userId, () -> {
            run.run();
            return null;
        });
    }

    /**
     * Task documents, backed by the unified content store (scope task).
     * Legacy engine attachments migrate lazily on first list. Response
     * shape is the old attachment shape plus a {@code content} item view.
     * ABAC view/document enforcement is unchanged.
     */
    @Transactional
    public Map<String, Object> documents(String tenantId, String userId,
                                         Set<String> userGroups,
                                         String taskId) {
        ResolvedTask resolved;
        try {
            resolved = resolve(tenantId, taskId);
        } catch (WorkException notOpen) {
            // GEN-6 (wave4): reading documents is a read, not a change;
            // a completed task keeps its documents readable for involved
            // people (historicDetail gate), writes stay 409 via resolve.
            return historicDocuments(tenantId, userId, userGroups, taskId,
                    notOpen);
        }
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.document.view");
        requireInvolved(tenantId, userId, userGroups, resolved, true);
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        contentService.migrateTaskAttachments(caller, taskId);
        List<Map<String, Object>> items = contentService
                .listTaskDocuments(caller.effectiveTenant(), taskId).stream()
                .map(item -> documentView(caller, item))
                .toList();
        return Map.of("items", items);
    }

    @Transactional
    public Map<String, Object> addDocument(String tenantId, String userId,
                                           Set<String> userGroups,
                                           String taskId, String name,
                                           String description, String url,
                                           String contentBase64,
                                           String contentType) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        if (name == null || name.isBlank()) {
            throw new WorkException(ErrorCodes.DOCUMENT_INVALID, 400,
                    "Document name is required");
        }
        validDocumentUrl(url);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.document.create");
        // Involved people (candidate/participant included, as ABAC
        // policies may grant them document) may add documents;
        // uninvolved tenant members may not.
        requireInvolved(tenantId, userId, userGroups, resolved, false);
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        byte[] bytes = null;
        if (contentBase64 != null && !contentBase64.isBlank()) {
            try {
                bytes = java.util.Base64.getDecoder()
                        .decode(contentBase64.trim());
            } catch (IllegalArgumentException e) {
                throw new WorkException(ErrorCodes.DOCUMENT_INVALID, 400,
                        ProblemIds.FILE_EMPTY,
                        "Document content is not valid base64");
            }
        }
        try {
            String folderId = contentService.uploadFolderForScope(caller,
                    ContentConstants.SCOPE_TASK, taskId);
            ContentFileService.ItemView item = contentService.createFile(caller,
                    new ContentFileService.LegacyFileCommand(folderId,
                            name.trim(), bytes, url, contentType,
                            ContentConstants.ORIGIN_TASK, description));
            searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                    taskId, null);
            return documentView(caller, item);
        } catch (ContentException e) {
            throw mapContent(e);
        }
    }


    /** GEN-6: historic task documents for involved readers only. */
    private Map<String, Object> historicDocuments(String tenantId,
            String userId, Set<String> userGroups, String taskId,
            WorkException notOpen) {
        HistoricTaskInstance historic = requireHistoricInvolved(tenantId,
                userId, userGroups, taskId, notOpen);
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        List<Map<String, Object>> items = contentService
                .listTaskDocuments(caller.effectiveTenant(), historic.getId())
                .stream().map(item -> documentView(caller, item)).toList();
        return Map.of("items", items);
    }

    private HistoricTaskInstance requireHistoricInvolved(String tenantId,
            String userId, Set<String> userGroups, String taskId,
            WorkException notOpen) {
        HistoricTaskInstance historic = historicTask(tenantId, taskId);
        if (historic == null || historic.getEndTime() == null) {
            throw notOpen;
        }
        String tenant = effectiveTenant(tenantId);
        var resource = abacResources.forHistoricTask(tenant, historic);
        securityPolicies.enforcePermission(tenant, userId,
                effectiveGroups(tenant, userId, userGroups),
                resource.policyKeys(), "task.document.view", resource);
        List<String> participants = new ArrayList<>();
        List<String> candidateUsers = new ArrayList<>();
        List<String> candidateGroups = new ArrayList<>();
        try {
            for (var link : historyService
                    .getHistoricIdentityLinksForTask(historic.getId())) {
                if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                        && link.getUserId() != null) {
                    participants.add(link.getUserId());
                }
                if (IdentityLinkType.CANDIDATE.equals(link.getType())) {
                    if (link.getUserId() != null) {
                        candidateUsers.add(link.getUserId());
                    }
                    if (link.getGroupId() != null) {
                        candidateGroups.add(link.getGroupId());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Historic links best-effort; assignee/owner/completedBy
            // below still gate, outsiders stay denied.
        }
        boolean involved = isAdmin(tenant, userId, userGroups)
                || (userId != null && !userId.isBlank()
                        && (userId.equals(historic.getAssignee())
                                || userId.equals(historic.getOwner())
                                || userId.equals(
                                        effectiveCompletedBy(historic))
                                || participants.contains(userId)
                                || candidateUsers.contains(userId)
                                || candidateGroups.stream().anyMatch(
                                        effectiveGroups(tenant, userId,
                                                userGroups)::contains)));
        if (!involved) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "You are not involved in this task");
        }
        return historic;
    }

    private Map<String, Object> documentView(ContentCaller caller,
                                             ContentFileService.ItemView item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", item.id());
        view.put("name", item.name());
        view.put("description", item.description());
        view.put("type", item.mimeType());
        view.put("url", item.url());
        view.put("userId", item.createdBy());
        view.put("time", iso(item.createdAt()));
        view.put("content", contentService.itemViewFor(caller, item.id()));
        return view;
    }

    private ContentCaller contentCaller(String tenantId, String userId,
                                        Set<String> userGroups) {
        boolean system = (userId == null || userId.isBlank())
                && (userGroups == null || userGroups.isEmpty());
        return new ContentCaller(effectiveTenant(tenantId), userId,
                userGroups == null ? Set.of() : userGroups, system);
    }

    private WorkException mapContent(ContentException e) {
        return new WorkException(ErrorCodes.DOCUMENT_INVALID, e.getStatus(),
                e.getProblemId(), e.getMessage());
    }

    /**
     * Task detail: people, subtasks, comments, documents, typed
     * History (historic task log entries [observed-demo]). There is
     * no Audit tab on a task — audit-trail belongs to case/process
     * scope. A completed task resolves from historic instances and
     * is read-only ({@code state=completed}, no permissions).
     */
    @Transactional
    public Map<String, Object> detail(String tenantId, String userId,
                                      Set<String> userGroups, String taskId) {
        ResolvedTask resolved;
        try {
            resolved = resolve(tenantId, taskId);
        } catch (WorkException notOpen) {
            HistoricTaskInstance historic = historicTask(tenantId, taskId);
            if (historic == null || historic.getEndTime() == null) {
                throw notOpen;
            }
            return historicDetail(tenantId, userId, userGroups, historic);
        }
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.view");
        Task task = resolved.task();
        List<String> watchers = new ArrayList<>();
        List<String> participants = new ArrayList<>();
        java.util.Set<String> seenParticipants =
                new java.util.LinkedHashSet<>();
        var links = resolved.cmmn()
                ? cmmnTaskService.getIdentityLinksForTask(taskId)
                : taskService.getIdentityLinksForTask(taskId);
        for (IdentityLink link : links) {
            if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                    && link.getUserId() != null
                    && seenParticipants.add(link.getUserId())) {
                watchers.add(link.getUserId());
                participants.add(link.getUserId());
            }
        }
        boolean involved = isAdmin(effectiveTenant(tenantId), userId,
                userGroups)
                || isInvolved(effectiveTenant(tenantId), userId,
                        userGroups, resolved)
                || (isUnassigned(task)
                        && resolved.candidates().isEmpty()
                        && userId != null && !userId.isBlank());
        List<Map<String, Object>> subtasks = involved
                ? subtaskViews(taskId) : List.of();
        Map<String, Object> people = new LinkedHashMap<>();
        people.put("assignee", involved ? task.getAssignee() : null);
        people.put("owner", involved ? task.getOwner() : null);
        people.put("candidateUsers", involved
                ? resolved.candidates().users() : List.of());
        people.put("candidateGroups", involved
                ? resolved.candidates().groups() : List.of());
        people.put("watchers", involved ? watchers : List.of());
        people.put("participants",
                involved ? participants : List.of());
        List<Map<String, Object>> documentItems = restrictedItems(
                () -> documents(tenantId, userId, userGroups, taskId));
        Map<String, Object> view = new LinkedHashMap<>();
        Map<String, Object> taskView = toView(task,
                resolved.candidates());
        if (!involved) {
            redactOutsiderView(taskView);
        }
        view.put("task", taskView);
        var resource = resource(effectiveTenant(tenantId), task);
        view.put("permissions", visiblePermissions(tenantId, userId,
                userGroups, resolved,
                securityPolicies.permissionsFor(
                        effectiveTenant(tenantId), userId,
                        effectiveGroups(effectiveTenant(tenantId), userId,
                                userGroups),
                        resource.policyKeys(), "task", resource)));
        view.put("people", people);
        // Save ⇔ đọc lại nguyên vẹn (sổ tay §7.3, wave1 adv-2):
        // biến draft đã lưu phải đọc lại được qua detail kể cả khi
        // task không gắn form (form endpoint 404). Chỉ biến local
        // của task, đã qua enforce task.view ở trên.
        Map<String, Object> localVariables = involved
                ? new LinkedHashMap<>(resolved.cmmn()
                        ? cmmnTaskService.getVariablesLocal(taskId)
                        : taskService.getVariablesLocal(taskId))
                : new LinkedHashMap<>();
        localVariables.remove("draftSavedAt");
        view.put("variables", maskedVariables(tenantId, task,
                localVariables));
        view.put("subtasks", subtasks);
        view.put("comments", restrictedItems(
                () -> comments(tenantId, userId, userGroups, taskId)));
        view.put("documents", documentItems);
        view.put("history", involved
                ? typedHistory(taskId, task.getCreateTime(), null,
                        task.getName(), task.getOwner(), null)
                : List.of());
        return view;
    }

    private Map<String, Object> historicDetail(String tenantId, String userId,
                                               Set<String> userGroups,
                                               HistoricTaskInstance task) {
        String tenant = effectiveTenant(tenantId);
        var resource = abacResources.forHistoricTask(tenant, task);
        securityPolicies.enforcePermission(tenant, userId,
                effectiveGroups(tenant, userId, userGroups),
                resource.policyKeys(), "task.view", resource);
        List<String> participants = new ArrayList<>();
        List<String> candidateUsers = new ArrayList<>();
        List<String> candidateGroups = new ArrayList<>();
        try {
            for (var link : historyService
                    .getHistoricIdentityLinksForTask(task.getId())) {
                if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                        && link.getUserId() != null
                        && !participants.contains(link.getUserId())) {
                    participants.add(link.getUserId());
                }
                if (IdentityLinkType.CANDIDATE.equals(link.getType())) {
                    if (link.getUserId() != null
                            && !candidateUsers.contains(link.getUserId())) {
                        candidateUsers.add(link.getUserId());
                    }
                    if (link.getGroupId() != null
                            && !candidateGroups.contains(link.getGroupId())) {
                        candidateGroups.add(link.getGroupId());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Historic identity links are best-effort presentation.
        }
        Map<String, Object> people = new LinkedHashMap<>();
        people.put("assignee", task.getAssignee());
        people.put("owner", task.getOwner());
        people.put("candidateUsers", candidateUsers);
        people.put("candidateGroups", candidateGroups);
        people.put("watchers", participants);
        people.put("participants", participants);
        // (redacted below once involvement is known)
        // Standalone/CMMN tasks can end with a null engine
        // completedBy even though completion was authenticated;
        // our own typed history recorded the actor, so detail,
        // history and the involvement gate must agree on it
        // (wave1 regression adv-3). Assignee is the last resort:
        // only the assignee (or an admin, who is in history)
        // may complete.
        String completedBy = effectiveCompletedBy(task);
        people.put("completedBy", completedBy);
        // Involvement gate does not loosen on completion: comments
        // and documents stay restricted to assignee/owner/
        // completedBy/candidate/participant/admin, exactly like the
        // open-task detail (outsiders see empty lists).
        boolean involved = isAdmin(tenant, userId, userGroups)
                || (userId != null && !userId.isBlank()
                        && (userId.equals(task.getAssignee())
                                || userId.equals(task.getOwner())
                                || userId.equals(completedBy)
                                || participants.contains(userId)
                                || candidateUsers.contains(userId)
                                || candidateGroups.stream().anyMatch(
                                        effectiveGroups(tenant, userId,
                                                userGroups)::contains)));
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        List<Map<String, Object>> documentItems = List.of();
        if (involved) {
            try {
                documentItems = contentService
                        .listTaskDocuments(caller.effectiveTenant(), task.getId())
                        .stream().map(item -> documentView(caller, item))
                        .toList();
            } catch (RuntimeException ignored) {
                // Completed task without a document folder.
            }
        }
        if (!involved) {
            // Outsider: no people/history/subtasks/deleteReason
            // (wave1 adv-1, fail-closed like comments/documents).
            people.put("assignee", null);
            people.put("owner", null);
            people.put("candidateUsers", List.of());
            people.put("candidateGroups", List.of());
            people.put("watchers", List.of());
            people.put("participants", List.of());
            people.put("completedBy", null);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        Map<String, Object> taskView = toHistoricView(task);
        taskView.put("completedBy", involved ? completedBy : null);
        if (!involved) {
            redactOutsiderView(taskView);
        }
        view.put("task", taskView);
        view.put("permissions", List.of());
        view.put("people", people);
        view.put("variables", Map.of());
        view.put("subtasks", involved
                ? subtaskViews(task.getId()) : List.of());
        view.put("comments", involved
                ? commentViews(task.getId()) : List.of());
        view.put("documents", documentItems);
        view.put("history", involved
                ? typedHistory(task.getId(), task.getStartTime(),
                        task.getEndTime(), task.getName(),
                        task.getOwner(), completedBy)
                : List.of());
        return view;
    }

    /** Open + completed subtasks of a task, open first. */
    private List<Map<String, Object>> subtaskViews(String taskId) {
        List<Map<String, Object>> subtasks = new ArrayList<>();
        Set<String> seen = new java.util.LinkedHashSet<>();
        taskService.getSubTasks(taskId)
                .forEach(t -> {
                    seen.add(t.getId());
                    subtasks.add(toView(t, candidates(t)));
                });
        historyService.createHistoricTaskInstanceQuery().finished()
                .taskParentTaskId(taskId).list()
                .stream()
                .filter(t -> !seen.contains(t.getId())
                        && t.getEndTime() != null
                        && (t.getDeleteReason() == null
                                || t.getDeleteReason().isBlank()))
                .forEach(t -> subtasks.add(toHistoricView(t)));
        return subtasks;
    }

    /**
     * Typed History: historic task log entries (USER_TASK_CREATED,
     * USER_TASK_ASSIGNEE_CHANGED, USER_TASK_DUEDATE_CHANGED,
     * USER_TASK_PRIORITY_CHANGED, USER_TASK_NAME_CHANGED,
     * USER_TASK_IDENTITY_LINK_ADDED/REMOVED, USER_TASK_COMPLETED…)
     * with userId + timestamp + data [observed-write-probe]. When
     * the engine recorded no log (history level), synthesize the
     * created/completed entries from the task itself.
     */
    private List<Map<String, Object>> typedHistory(String taskId,
                                                   Date created,
                                                   Date ended,
                                                   String name,
                                                   String createdBy,
                                                   String completedBy) {
        List<Map<String, Object>> history = new ArrayList<>();
        try {
            historyService.createHistoricTaskLogEntryQuery()
                    .taskId(taskId).orderByLogNumber().asc().list()
                    .forEach(entry -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("type", entry.getType());
                        item.put("time", iso(entry.getTimeStamp()));
                        item.put("userId", entry.getUserId());
                        item.put("detail", entry.getData());
                        item.put("data", entry.getData());
                        history.add(item);
                    });
        } catch (RuntimeException ignored) {
            // Fall through to synthesized entries.
        }
        try {
            taskHistory.findByTaskIdOrderByIdAsc(taskId)
                    .forEach(entry -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("type", entry.getEventType());
                        item.put("time", iso(entry.getCreatedAt()));
                        item.put("userId", entry.getUserId());
                        item.put("detail", entry.getDetail());
                        item.put("data", entry.getDetail());
                        history.add(item);
                    });
            history.sort(Comparator.comparing(
                    item -> String.valueOf(item.get("time"))));
        } catch (RuntimeException ignored) {
            // Own history is best-effort presentation.
        }
        if (history.isEmpty()) {
            history.add(event("USER_TASK_CREATED", created, createdBy,
                    name));
            if (ended != null) {
                history.add(event("USER_TASK_COMPLETED", ended,
                        completedBy, name));
            }
            return history;
        }
        // The engine also logs some mutations we record explicitly;
        // collapse same type+data entries within two seconds,
        // keeping the one that names the actor.
        List<Map<String, Object>> deduped = new ArrayList<>();
        for (Map<String, Object> item : history) {
            Map<String, Object> last = deduped.isEmpty() ? null
                    : deduped.get(deduped.size() - 1);
            boolean duplicate = last != null
                    && java.util.Objects.equals(last.get("type"),
                            item.get("type"))
                    && java.util.Objects.equals(last.get("detail"),
                            item.get("detail"))
                    && Math.abs(epochSecond(item) - epochSecond(last)) <= 2;
            if (duplicate) {
                if (last.get("userId") == null
                        && item.get("userId") != null) {
                    deduped.set(deduped.size() - 1, item);
                }
            } else {
                deduped.add(item);
            }
        }
        return deduped;
    }

    private Map<String, Object> event(String type, Date time, String user, String detail) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type); e.put("time", iso(time));
        e.put("userId", user); e.put("detail", detail);
        e.put("data", detail);
        return e;
    }

    /**
     * More-actions: save (real form draft), complete (claim-first
     * guard, subtask cascade, next involved task), rename,
     * description, unclaim/delegate/reassign/due/priority/abandon.
     * Delegate/unclaim/abandon are own-extension on engine actions
     * (Work UI of the demo does not expose them [observed-bundle]).
     */
    @Transactional
    public Map<String, Object> action(String tenantId, String userId,
                                      Set<String> userGroups, String taskId,
                                      Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        Task task = resolved.task();
        String action = body == null ? "" : String.valueOf(body.getOrDefault("action", ""));
        enforce(tenantId, userId, userGroups, task, switch (action) {
            case "complete", "resolve" -> "task.complete";
            case "abandon", "delete" -> "task.delete";
            case "unclaim", "delegate", "reassign" ->
                    "task.change-assignee";
            case "rename", "name" -> "task.name.edit";
            default -> "task.edit";
        });
        // Object-level authorization (no security policy needed):
        // only assignee/owner/admin may write. Completing is
        // narrower [docs: assignee completes, owner delegates and
        // receives the task back on resolve]: only the assignee
        // (a PENDING delegatee is the assignee) or an admin may
        // complete; an owner who assigned it away gets 403.
        // Completing an unassigned task stays the claim-first 409
        // for candidates and tenant members who could claim it.
        if (("complete".equals(action) || "resolve".equals(action))
                && !isUnassigned(task)) {
            requireTaskComplete(tenantId, userId, userGroups, resolved);
        } else if (!("complete".equals(action) && isUnassigned(task))) {
            requireTaskWrite(tenantId, userId, userGroups, resolved);
        }
        var svc = taskService;
        Map<String, Object> vars = validatedVariables(body);
        switch (action) {
            case "save" -> {
                // T3 save-form: keep the real entered form values as
                // task-local draft variables (mandatory fields may be
                // missing); reopening the form reads them back through
                // the task variables. No completion.
                if (vars.isEmpty()) {
                    // Nothing entered (e.g. no form attached): say
                    // so instead of reporting a phantom save.
                    Map<String, Object> view = new LinkedHashMap<>(
                            toView(task, resolved.candidates()));
                    view.put("saved", false);
                    view.put("savedVariables", List.of());
                    return view;
                }
                // draftSavedAt is response metadata only: storing it
                // as a task variable leaks internal metadata into
                // the form variables and, on complete, into process
                // variables (wave1 runtime-2).
                String draftSavedAt = Instant.now().toString();
                // A password submitted as the read mask means
                // "unchanged": keep the stored draft value instead
                // of overwriting it with the mask (runtime-11).
                Map<String, Object> currentLocal = resolved.cmmn()
                        ? cmmnTaskService.getVariablesLocal(taskId)
                        : svc.getVariablesLocal(taskId);
                for (String name : formTaskService.passwordVariables(
                        effectiveTenant(tenantId), task)) {
                    if (PASSWORD_MASK.equals(vars.get(name))
                            && currentLocal.get(name) != null) {
                        vars.put(name, currentLocal.get(name));
                    }
                }
                withAuthenticatedUser(userId,
                        () -> svc.setVariablesLocal(taskId, vars));
                searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                        taskId, null);
                ResolvedTask updated = resolve(tenantId, taskId);
                Map<String, Object> view = new LinkedHashMap<>(
                        toView(updated.task(), updated.candidates()));
                view.put("saved", true);
                view.put("draftSavedAt", draftSavedAt);
                view.put("savedVariables", new ArrayList<>(vars.keySet()));
                // Save ⇔ đọc lại nguyên vẹn (wave1 adv-2): response
                // mang chính giá trị đã lưu đọc lại từ engine, kể cả
                // task không form (form endpoint 404) — detail cũng
                // trả cùng `variables`.
                Map<String, Object> readBack = new LinkedHashMap<>(
                        resolved.cmmn()
                                ? cmmnTaskService.getVariablesLocal(taskId)
                                : svc.getVariablesLocal(taskId));
                readBack.remove("draftSavedAt");
                view.put("variables", maskedVariables(tenantId, task,
                        readBack));
                return view;
            }
            case "complete" -> {
                if (recordApprovals != null
                        && recordApprovals.isApprovalTask(taskId)) {
                    throw new WorkException(ErrorCodes.TASK_INVALID,
                            409, "Việc duyệt bản ghi phải quyết định "
                                    + "Duyệt/Từ chối trong chi tiết "
                                    + "đơn, không Hoàn thành thường");
                }
                boolean delegationPending = task.getDelegationState() != null
                        && "PENDING".equals(task.getDelegationState().name());
                if (isUnassigned(task) && !delegationPending) {
                    throw new WorkException(ErrorCodes.TASK_NOT_CLAIMED,
                            409, ProblemIds.TASK_NOT_CLAIMED,
                            "This task is unassigned; claim it"
                                    + " before completing");
                }
                if (body != null && body.get("outcome") != null) {
                    if (!(body.get("outcome") instanceof String outcome)
                            || outcome.isBlank()) {
                        throw new WorkException(ErrorCodes.TASK_INVALID,
                                400, "Outcome must be a text value");
                    }
                    vars.put("outcome", outcome);
                }
                // Form attached: complete must satisfy the form
                // (required fields + outcome) exactly like the form
                // submit endpoint — /actions is not a back door
                // (wave1b runtime-1). 422 leaves the task open.
                Map<String, Object> formVars = formTaskService
                        .validateCompletion(tenantId, taskId,
                                vars.get("outcome") instanceof String o
                                        ? o : null,
                                vars, userId, userGroups);
                Map<String, Object> completionVars =
                        formVars != null ? formVars : vars;
                String processInstanceId = task.getProcessInstanceId();
                String scopeId = task.getScopeId();
                try {
                    withAuthenticatedUser(userId, () -> {
                        if (delegationPending) {
                            // Delegatee finishing = resolve back to
                            // the owner [docs], not completion: the
                            // task stays open, subtasks stay open.
                            svc.resolveTask(taskId, completionVars);
                        } else {
                            completeOpenSubtasks(taskId, userId);
                            if (resolved.cmmn()) {
                                cmmnTaskService.complete(taskId, completionVars);
                            } else {
                                svc.complete(taskId, completionVars);
                            }
                        }
                    });
                } catch (RuntimeException engineFailure) {
                    throw completionFailure(engineFailure);
                }
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("taskId", taskId);
                view.put("action", action);
                if (delegationPending) {
                    // Implicit resolve records exactly what the
                    // explicit resolve records — assignee-change
                    // history back to the owner, audit event and
                    // search refresh (wave1b adv-3, sổ tay §7.2:
                    // success = effect + audit, once, both paths).
                    recordHistory(task, "USER_TASK_ASSIGNEE_CHANGED",
                            userId, task.getOwner());
                    auditTaskEvent(tenantId, userId, task, "resolve");
                    searchIndexing.scheduleRefresh(
                            SearchConstants.TYPE_TASK, taskId, null);
                    ResolvedTask resolvedBack = resolve(tenantId, taskId);
                    view.put("completed", false);
                    view.put("resolved", true);
                    view.put("delegationState", "RESOLVED");
                    view.put("assignee",
                            resolvedBack.task().getAssignee());
                    view.put("owner", resolvedBack.task().getOwner());
                    view.put("task", toView(resolvedBack.task(),
                            resolvedBack.candidates()));
                    view.put("nextTask", null);
                    view.put("nextTaskId", null);
                    return view;
                }
                recordHistory(task, "USER_TASK_COMPLETED", userId,
                        task.getName());
                searchIndexing.markLifecycle(tenantId,
                        SearchConstants.TYPE_TASK, taskId,
                        SearchConstants.STATUS_COMPLETED);
                view.put("completed", true);
                view.put("resolved", false);
                Map<String, Object> next = nextInvolvedTask(tenantId,
                        userId, userGroups, processInstanceId, scopeId);
                view.put("nextTask", next);
                view.put("nextTaskId", next == null ? null : next.get("taskId"));
                return view;
            }
            case "resolve" -> {
                // Explicit Resolve [docs]: delegated task returns
                // to its owner; not a completion. Complete keeps
                // its meaning for non-delegated tasks.
                boolean pending = task.getDelegationState() != null
                        && "PENDING".equals(
                                task.getDelegationState().name());
                if (!pending) {
                    throw new WorkException(ErrorCodes.TASK_INVALID,
                            400, "This task is not delegated; there"
                                    + " is nothing to resolve");
                }
                // Resolve is the delegatee finishing the form:
                // same required-field validation as complete.
                Map<String, Object> formVars = formTaskService
                        .validateCompletion(tenantId, taskId,
                                vars.get("outcome") instanceof String o
                                        ? o : null,
                                vars, userId, userGroups);
                Map<String, Object> resolveVars =
                        formVars != null ? formVars : vars;
                withAuthenticatedUser(userId,
                        () -> svc.resolveTask(taskId, resolveVars));
                recordHistory(task, "USER_TASK_ASSIGNEE_CHANGED",
                        userId, task.getOwner());
                auditTaskEvent(tenantId, userId, task, "resolve");
                searchIndexing.scheduleRefresh(
                        SearchConstants.TYPE_TASK, taskId, null);
                ResolvedTask back = resolve(tenantId, taskId);
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("taskId", taskId);
                view.put("action", action);
                view.put("completed", false);
                view.put("resolved", true);
                view.put("delegationState", "RESOLVED");
                view.put("assignee", back.task().getAssignee());
                view.put("owner", back.task().getOwner());
                view.put("task", toView(back.task(),
                        back.candidates()));
                return view;
            }
            case "rename", "name" -> {
                String newName = validName(required(body, "name"));
                withAuthenticatedUser(userId, () -> {
                    task.setName(newName);
                    svc.saveTask(task);
                });
                recordHistory(task, "USER_TASK_NAME_CHANGED", userId,
                        newName);
            }
            case "description" -> {
                String newDescription = validDescription(
                        optionalText(body, "description"));
                withAuthenticatedUser(userId, () -> {
                    task.setDescription(newDescription);
                    svc.saveTask(task);
                });
                recordHistory(task, "USER_TASK_DESCRIPTION_CHANGED",
                        userId, newDescription);
            }
            case "unclaim" -> {
                withAuthenticatedUser(userId, () -> {
                    svc.unclaim(taskId);
                    // Unclaim returns the task to a clean pool:
                    // a PENDING delegation left behind would make
                    // the next claimer's complete resolve back to
                    // the old owner instead of completing
                    // (wave1 runtime-1).
                    clearDelegation(taskId);
                });
                recordHistory(task, "USER_TASK_ASSIGNEE_CHANGED",
                        userId, null);
            }
            case "delegate" -> {
                String delegatee = validAssignee(
                        effectiveTenant(tenantId),
                        required(body, "assignee"));
                if (delegatee.equals(task.getAssignee())) {
                    // Delegate passes the task to ANOTHER user
                    // [docs]; delegating to the current assignee
                    // would park it in PENDING against itself.
                    throw new WorkException(ErrorCodes.TASK_INVALID,
                            400, "This task is already assigned to "
                                    + delegatee + "; choose another"
                                    + " person to delegate to");
                }
                // Người uỷ quyền (và assignee hiện tại nếu khác) giữ
                // vai participant: resolve trả việc về owner [docs]
                // nhưng họ không mất quyền xem/bình luận lặng lẽ
                // (wave1 adv-1). UI cảnh báo trước khi xác nhận và
                // response nêu returnTo.
                ensureParticipant(resolved, userId, task.getOwner(),
                        delegatee);
                ensureParticipant(resolved, task.getAssignee(),
                        task.getOwner(), delegatee);
                withAuthenticatedUser(userId,
                        () -> svc.delegateTask(taskId, delegatee));
                recordHistory(task, "USER_TASK_ASSIGNEE_CHANGED",
                        userId, delegatee);
                // Delegate giữ owner gốc, resolve trả về owner
                // [docs]; khi assignee uỷ quyền mà owner là người
                // khác, response phải nói rõ việc sẽ trả về ai để
                // người uỷ quyền không mất việc lặng lẽ (wave1
                // adv-1). UI hiện cùng thông tin trước khi xác nhận.
                ResolvedTask delegated = resolve(tenantId, taskId);
                Map<String, Object> view = new LinkedHashMap<>(
                        toView(delegated.task(),
                                delegated.candidates()));
                view.put("delegatedTo", delegatee);
                view.put("returnTo", delegated.task().getOwner());
                searchIndexing.scheduleRefresh(
                        SearchConstants.TYPE_TASK, taskId, null);
                return view;
            }
            case "reassign" -> {
                // Reassign hands the task over outright (or back
                // to the pool when blank), unlike delegate which
                // keeps the owner for a later resolve [docs]. A
                // PENDING delegation left behind would turn the
                // new assignee's complete into a silent resolve
                // back to the old owner (wave1b adv-1), so clear
                // delegation + owner exactly like unclaim.
                String target = optionalText(body, "assignee");
                String newAssignee = target == null || target.isBlank()
                        ? null
                        : validAssignee(effectiveTenant(tenantId),
                                target);
                withAuthenticatedUser(userId, () -> {
                    svc.setAssignee(taskId, newAssignee);
                    clearDelegation(taskId);
                });
            }
            case "dueDate" -> withAuthenticatedUser(userId,
                    () -> svc.setDueDate(taskId, body.get("dueDate") == null
                            || String.valueOf(body.get("dueDate")).isBlank()
                            ? null : parseDueDate(body.get("dueDate"))));
            case "priority" -> withAuthenticatedUser(userId,
                    () -> svc.setPriority(taskId,
                            parsePriority(body.get("priority"))));
            case "abandon", "delete" -> {
                String reason = body == null || body.get("reason") == null
                        ? "" : String.valueOf(body.get("reason")).trim();
                if (reason.isBlank()) {
                    throw new WorkException(ErrorCodes.TASK_INVALID,
                            400, "Abandoning a task requires a reason");
                }
                withAuthenticatedUser(userId, () -> {
                    taskService.addComment(taskId,
                            task.getProcessInstanceId(),
                            "Abandon: " + reason);
                    deleteOpenSubtasks(taskId, reason);
                    if (resolved.cmmn() && task.getScopeId() != null) {
                        // Terminate the plan item so the case advances.
                        var planItems = cmmnRuntimeService
                                .createPlanItemInstanceQuery()
                                .caseInstanceId(task.getScopeId()).list();
                        var match = planItems.stream()
                                .filter(pi -> taskId.equals(pi.getReferenceId()))
                                .findFirst();
                        if (match.isPresent()) {
                            cmmnRuntimeService
                                    .terminatePlanItemInstance(match.get().getId());
                        } else {
                            svc.deleteTask(taskId, reason);
                        }
                    } else {
                        svc.deleteTask(taskId, reason);
                    }
                });
                searchIndexing.markLifecycle(tenantId,
                        SearchConstants.TYPE_TASK, taskId,
                        SearchConstants.STATUS_DELETED);
                return Map.of("taskId", taskId, "action", action, "abandoned", true);
            }
            default -> throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Unknown task action " + action);
        }
        // Typed history for field mutations the engine does not log
        // for standalone tasks (adv-2).
        switch (action) {
            case "reassign" -> recordHistory(task,
                    "USER_TASK_ASSIGNEE_CHANGED", userId,
                    body.get("assignee") == null ? null
                            : String.valueOf(body.get("assignee")));
            case "dueDate" -> recordHistory(task,
                    "USER_TASK_DUEDATE_CHANGED", userId,
                    body.get("dueDate") == null ? null
                            : String.valueOf(body.get("dueDate")));
            case "priority" -> recordHistory(task,
                    "USER_TASK_PRIORITY_CHANGED", userId,
                    String.valueOf(body.get("priority")));
            default -> {
                // Other actions record their own history above.
            }
        }
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                taskId, null);
        ResolvedTask updated = resolve(tenantId, taskId);
        return toView(updated.task(), updated.candidates());
    }

    /**
     * Drop any delegation state + owner left on the task. Delegate
     * is the only action that may leave PENDING behind (resolve
     * returns the task to its owner [docs]); unclaim and reassign
     * hand the task to the pool / a new assignee outright, so a
     * stale PENDING would silently convert their complete into a
     * resolve back to the old owner.
     */
    private void clearDelegation(String taskId) {
        Task current = taskService.createTaskQuery()
                .taskId(taskId).singleResult();
        // Only a delegated task loses its owner: an adhoc task's
        // owner is its creator and survives unclaim/reassign.
        if (current != null
                && current.getDelegationState() != null) {
            current.setDelegationState(null);
            current.setOwner(null);
            taskService.saveTask(current);
        }
    }

    /** Cascade [observed-write-probe]: completing a parent closes
     *  its open subtasks (historic endTime, no delete reason). */
    private void completeOpenSubtasks(String taskId, String actor) {
        taskService.getSubTasks(taskId)
                .forEach(sub -> {
                    completeOpenSubtasks(sub.getId(), actor);
                    taskService.complete(sub.getId());
                    // Audit names who actually closed the subtask
                    // (the parent completer), not its assignee
                    // (wave1 adv-4).
                    recordHistory(sub, "USER_TASK_COMPLETED", actor,
                            sub.getName());
                });
    }

    /**
     * A gateway/condition downstream of completion may need a
     * variable the caller did not supply (e.g. the loan outcome).
     * That is a caller error, not a server fault: surface a clean
     * 400 naming the missing variable instead of leaking the raw
     * engine exception as a 500. Other engine failures rethrow.
     */
    /** Concurrent claim/complete loser: 409, never a raw 500. */
    private RuntimeException conflictFailure(RuntimeException failure,
                                             boolean claim) {
        for (Throwable cause = failure; cause != null;
                cause = cause.getCause()) {
            String name = cause.getClass().getSimpleName();
            String message = cause.getMessage() == null ? ""
                    : cause.getMessage();
            if (name.contains("AlreadyClaimed")
                    || name.contains("OptimisticLock")
                    || name.contains("StaleObjectState")
                    || name.contains("CannotAcquireLock")
                    || name.contains("Deadlock")
                    || name.contains("LockAcquisition")
                    || name.contains("ConcurrencyFailure")
                    || name.equals("FlowableObjectNotFoundException")
                    || name.equals("ObjectNotFoundException")
                    || name.contains("SQLTimeout")
                    || message.contains("updated by another transaction")
                    || message.contains("Timeout trying to lock")
                    || message.contains("is locked by")
                    || message.contains("Row was updated or deleted")) {
                return claim
                        ? new WorkException(
                                ErrorCodes.TASK_ALREADY_CLAIMED, 409,
                                ProblemIds.TASK_ALREADY_CLAIMED,
                                "This task was just claimed by someone"
                                        + " else")
                        : new WorkException(ErrorCodes.TASK_CONFLICT,
                                409, ProblemIds.TASK_CONFLICT,
                                "This task was just changed by someone"
                                        + " else; reload and try again");
            }
        }
        return failure;
    }

    /**
     * Read view of task variables with password values masked
     * (W2-FORMPAGE-RUNTIME11-PASSWORD): variables bound by password
     * components of the attached form (whatever their name) plus
     * secret-looking names, recursively. Stored values are
     * untouched, so complete still sees the real password.
     */
    private Map<String, Object> maskedVariables(String tenantId,
            Task task, Map<String, Object> variables) {
        Set<String> passwords = formTaskService
                .passwordVariables(effectiveTenant(tenantId), task);
        Map<String, Object> masked = new LinkedHashMap<>();
        variables.forEach((name, value) -> masked.put(name,
                isMaskedVariable(name, passwords) && value != null
                        && !(value instanceof String text
                                && text.isEmpty())
                        ? PASSWORD_MASK
                        : maskNested(value, passwords)));
        return masked;
    }

    private static boolean isMaskedVariable(String name,
            Set<String> passwords) {
        return passwords.contains(name)
                || SENSITIVE_VARIABLE.matcher(name).matches();
    }

    private static Object maskNested(Object value,
            Set<String> passwords) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entryValue) -> {
                String name = String.valueOf(key);
                copy.put(name, isMaskedVariable(name, passwords)
                        && entryValue != null
                        && !(entryValue instanceof String text
                                && text.isEmpty())
                        ? PASSWORD_MASK
                        : maskNested(entryValue, passwords));
            });
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(entry -> maskNested(entry, passwords)).toList();
        }
        return value;
    }

    /**
     * Save/complete variables must be a JSON object within the size
     * bound; a non-object or an oversized blob is a caller error
     * (400), never a silent saved:false or a stored megabyte value.
     */
    private Map<String, Object> validatedVariables(
            Map<String, Object> body) {
        Map<String, Object> vars = new LinkedHashMap<>();
        if (body == null || body.get("variables") == null) {
            return vars;
        }
        if (!(body.get("variables") instanceof Map<?, ?> raw)) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Variables must be an object of named values");
        }
        raw.forEach((k, v) -> {
            String key = String.valueOf(k);
            if (key.isBlank() || key.length() > 255) {
                throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                        "Variable names must be 1-255 characters");
            }
            vars.put(key, v);
        });
        // Internal draft metadata is never a business variable.
        vars.remove("draftSavedAt");
        if (roughSize(vars) > WorkDefaults.MAX_VARIABLES_BYTES) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Variables are too large; attach files as"
                            + " documents instead");
        }
        return vars;
    }

    /** Rough serialized size: string lengths plus structure overhead. */
    private long roughSize(Object value) {
        if (value == null) {
            return 4;
        }
        if (value instanceof String text) {
            return text.length() + 2L;
        }
        if (value instanceof Map<?, ?> map) {
            long size = 2;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                size += String.valueOf(entry.getKey()).length() + 4L
                        + roughSize(entry.getValue());
                if (size > WorkDefaults.MAX_VARIABLES_BYTES) {
                    return size;
                }
            }
            return size;
        }
        if (value instanceof Iterable<?> items) {
            long size = 2;
            for (Object item : items) {
                size += roughSize(item) + 1L;
                if (size > WorkDefaults.MAX_VARIABLES_BYTES) {
                    return size;
                }
            }
            return size;
        }
        return 24;
    }

    private RuntimeException completionFailure(RuntimeException failure) {
        RuntimeException conflict = conflictFailure(failure, false);
        if (conflict != failure) {
            return conflict;
        }
        for (Throwable cause = failure; cause != null;
                cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message == null) {
                continue;
            }
            var matcher = MISSING_VARIABLE.matcher(message);
            if (matcher.find()) {
                return new WorkException(ErrorCodes.TASK_INVALID, 400,
                        "Cannot complete this task yet: the '"
                                + matcher.group(1)
                                + "' value is required");
            }
            if (message.contains("No outgoing sequence flow")) {
                // Submitted values match no outgoing path of a
                // gateway: caller data error, clean 400 (GEN-6).
                return new WorkException(ErrorCodes.TASK_INVALID, 400,
                        "Cannot complete this task with these values:"
                                + " they do not match any next step."
                                + " Check the entered values and try"
                                + " again");
            }
            if (cause.getClass().getSimpleName()
                    .equals("PropertyNotFoundException")) {
                return new WorkException(ErrorCodes.TASK_INVALID, 400,
                        "Cannot complete this task yet: a required"
                                + " value is missing");
            }
        }
        return failure;
    }

    private void deleteOpenSubtasks(String taskId, String reason) {
        taskService.getSubTasks(taskId)
                .forEach(sub -> {
                    deleteOpenSubtasks(sub.getId(), reason);
                    taskService.deleteTask(sub.getId(), reason);
                });
    }

    /**
     * Next involved task after completion [observed-bundle
     * next-involved-task]: first open task in the same process/case
     * scope the caller is involved in (assignee/candidate), in
     * default inbox sort; null when none.
     */
    private Map<String, Object> nextInvolvedTask(String tenantId,
                                                 String userId,
                                                 Set<String> userGroups,
                                                 String processInstanceId,
                                                 String scopeId) {
        String tenant = effectiveTenant(tenantId);
        Set<String> groups = effectiveGroups(tenant, userId, userGroups);
        Map<String, Task> byId = new LinkedHashMap<>();
        if (processInstanceId != null) {
            taskService.createTaskQuery()
                    .processInstanceId(processInstanceId).list()
                    .forEach(t -> byId.put(t.getId(), t));
        }
        if (scopeId != null) {
            cmmnTaskService.createTaskQuery().scopeId(scopeId).list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
            taskService.createTaskQuery().scopeId(scopeId).list()
                    .forEach(t -> byId.putIfAbsent(t.getId(), t));
        }
        List<Task> involved = new ArrayList<>();
        for (Task task : byId.values()) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) continue;
            boolean sameScope = processInstanceId != null
                    && processInstanceId.equals(task.getProcessInstanceId())
                    || scopeId != null && scopeId.equals(task.getScopeId());
            if (!sameScope) continue;
            if (isMine(task, candidates(task), userId, groups)) {
                involved.add(task);
            }
        }
        involved.sort(openSort());
        return involved.isEmpty() ? null
                : toView(involved.get(0), candidates(involved.get(0)));
    }

    private String required(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        if (v != null && !(v instanceof String)) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    key + " must be a text value");
        }
        if (v == null || ((String) v).isBlank()) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400, key + " is required");
        }
        return ((String) v).trim();
    }

    /** Optional text field: wrong JSON type is a 400, never coerced. */
    private String optionalText(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        if (v == null) {
            return null;
        }
        if (!(v instanceof String text)) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    key + " must be a text value");
        }
        return text;
    }

    @Transactional
    public Map<String, Object> createSubtask(String tenantId, String userId,
                                             Set<String> userGroups, String taskId,
                                             Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.edit");
        requireTaskWrite(tenantId, userId, userGroups, resolved);
        Task sub = newStandaloneTask(tenantId, userId, body);
        sub.setParentTaskId(taskId);
        sub.setTenantId(resolved.task().getTenantId());
        withAuthenticatedUser(userId, () -> taskService.saveTask(sub));
        recordHistory(sub, "USER_TASK_CREATED", userId, sub.getName());
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                sub.getId(), null);
        return toView(sub, new Candidates(List.of(), List.of()));
    }

    /**
     * T8 ad-hoc task [observed-write-probe]: standalone, owner is
     * the creator, no scope/form; name required, assignee/due/
     * description/priority optional. Appears in mine/open/all.
     */
    @Transactional
    public Map<String, Object> createAdHocTask(String tenantId, String userId,
                                               Set<String> userGroups,
                                               Map<String, Object> body) {
        Task task = newStandaloneTask(tenantId, userId,
                body == null ? Map.of() : body);
        String tenant = effectiveTenant(tenantId);
        task.setTenantId(WorkDefaults.DEFAULT_TENANT.equals(tenant)
                ? null : tenant);
        withAuthenticatedUser(userId, () -> taskService.saveTask(task));
        recordHistory(task, "USER_TASK_CREATED", userId, task.getName());
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                task.getId(), null);
        ResolvedTask created = resolve(tenantId, task.getId());
        return toView(created.task(), created.candidates());
    }

    private Task newStandaloneTask(String tenantId, String userId,
                                   Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        Task task = taskService.newTask();
        task.setName(validName(required(safe, "name")));
        if (userId != null && !userId.isBlank()) {
            task.setOwner(userId);
        }
        String assignee = optionalText(safe, "assignee");
        if (assignee != null && !assignee.isBlank()) {
            task.setAssignee(validAssignee(effectiveTenant(tenantId),
                    assignee));
        }
        String description = optionalText(safe, "description");
        if (description != null) {
            task.setDescription(validDescription(description));
        }
        if (safe.get("dueDate") != null
                && !String.valueOf(safe.get("dueDate")).isBlank()) {
            task.setDueDate(parseDueDate(safe.get("dueDate")));
        }
        if (safe.get("priority") != null) {
            task.setPriority(parsePriority(safe.get("priority")));
        }
        return task;
    }

    /**
     * People identity links: type participant (demo label
     * "Candidate", sees the task in Open) or candidate; watcher is
     * the legacy alias for participant. Permission follows the
     * identitylink matrix keys.
     */
    @Transactional
    public Map<String, Object> watcher(String tenantId, String userId,
                                       Set<String> userGroups, String taskId,
                                       Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        Map<String, Object> safeBody = body == null ? Map.of() : body;
        Object actionField = safeBody.get("action");
        boolean remove = Boolean.TRUE.equals(safeBody.get("remove"));
        if (actionField != null) {
            String watcherAction = String.valueOf(actionField).trim();
            if ("remove".equals(watcherAction)) {
                remove = true;
            } else if (!"add".equals(watcherAction)) {
                throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                        "Watcher action must be add or remove");
            }
        }
        boolean removeAction = remove;
        enforce(tenantId, userId, userGroups, resolved.task(),
                remove ? "task.identitylink.delete"
                        : "task.identitylink.create");
        requireTaskWrite(tenantId, userId, userGroups, resolved);
        String person = validAssignee(effectiveTenant(tenantId),
                required(safeBody, "userId"));
        String type = safeBody.get("type") == null
                ? IdentityLinkType.PARTICIPANT
                : String.valueOf(safeBody.get("type"));
        if (!type.equals(IdentityLinkType.PARTICIPANT)
                && !type.equals(IdentityLinkType.CANDIDATE)) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Identity link type must be participant or candidate");
        }
        // Idempotent add: re-adding the same person+type must not
        // stack duplicate identity links (wave1 adv-4).
        boolean exists = (resolved.cmmn()
                ? cmmnTaskService.getIdentityLinksForTask(taskId)
                : taskService.getIdentityLinksForTask(taskId)).stream()
                .anyMatch(link -> type.equals(link.getType())
                        && person.equals(link.getUserId()));
        // Only an actual change mutates and writes history: adding
        // an existing link or removing an absent one is a no-op and
        // must not leave an audit line (wave1 regression adv-2).
        // History detail is the person only — no technical
        // "participant:"/"candidate:" prefix on the UI; the event
        // type already distinguishes add from remove.
        boolean changed = remove ? exists : !exists;
        if (changed) {
            withAuthenticatedUser(userId, () -> {
                if (resolved.cmmn()) {
                    if (removeAction) {
                        cmmnTaskService.deleteUserIdentityLink(
                                taskId, person, type);
                    } else {
                        cmmnTaskService.addUserIdentityLink(
                                taskId, person, type);
                    }
                } else if (removeAction) {
                    taskService.deleteUserIdentityLink(
                            taskId, person, type);
                } else {
                    taskService.addUserIdentityLink(taskId, person, type);
                }
            });
            recordHistory(resolved.task(), remove
                    ? "USER_TASK_IDENTITY_LINK_REMOVED"
                    : "USER_TASK_IDENTITY_LINK_ADDED", userId, person);
        }
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                taskId, null);
        return detail(tenantId, userId, userGroups, taskId);
    }

    @Transactional
    public byte[] documentContent(String tenantId, String userId,
                                  Set<String> userGroups, String taskId,
                                  String documentId) {
        ResolvedTask resolved;
        try {
            resolved = resolve(tenantId, taskId);
        } catch (WorkException notOpen) {
            HistoricTaskInstance historic =
                    requireHistoricInvolved(tenantId, userId, userGroups,
                            taskId, notOpen);
            ContentCaller caller =
                    contentCaller(tenantId, userId, userGroups);
            try {
                return contentService.taskDocumentBytes(
                        caller.effectiveTenant(), historic.getId(),
                        documentId);
            } catch (ContentException e) {
                throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                        ProblemIds.TASK_NOT_FOUND, "Document not found");
            }
        }
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.document.view");
        requireInvolved(tenantId, userId, userGroups, resolved, true);
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        contentService.migrateTaskAttachments(caller, taskId);
        try {
            return contentService.taskDocumentBytes(
                    caller.effectiveTenant(), taskId, documentId);
        } catch (ContentException e) {
            if (ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE
                    .equals(e.getProblemId())) {
                // Legacy URL attachment: no bytes to download.
                throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                        ProblemIds.DOCUMENT_CONTENT_NOT_AVAILABLE,
                        "Document has no downloadable content");
            }
            throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                    ProblemIds.TASK_NOT_FOUND, "Document not found");
        }
    }


    /** Items of a sub-resource, empty when involvement-restricted. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> restrictedItems(
            java.util.function.Supplier<Map<String, Object>> load) {
        try {
            return (List<Map<String, Object>>) load.get().get("items");
        } catch (WorkException restricted) {
            if (restricted.getStatus() == 403) {
                return List.of();
            }
            throw restricted;
        }
    }

    // ---------------------------------------------------------------
    // Object-level authorization + input validation. ABAC policies
    // (enforce) layer on top; these rules hold with no policy at
    // all: write = assignee/owner/admin, involved read = assignee/
    // owner/candidate/participant/admin (unassigned pool tasks are
    // readable by tenant members so they can be claimed).
    // ---------------------------------------------------------------

    private boolean isAdmin(String tenant, String userId,
                            Set<String> userGroups) {
        return effectiveGroups(tenant, userId, userGroups)
                .contains(ADMIN_GROUP);
    }

    /** Idempotent participant link, skipping owner/delegatee/null. */
    private void ensureParticipant(ResolvedTask resolved, String person,
                                   String owner, String delegatee) {
        if (person == null || person.isBlank()
                || person.equals(owner) || person.equals(delegatee)
                || participants(resolved).contains(person)) {
            return;
        }
        if (resolved.cmmn()) {
            cmmnTaskService.addUserIdentityLink(resolved.task().getId(),
                    person, IdentityLinkType.PARTICIPANT);
        } else {
            taskService.addUserIdentityLink(resolved.task().getId(),
                    person, IdentityLinkType.PARTICIPANT);
        }
    }

    private List<String> participants(ResolvedTask resolved) {
        var links = resolved.cmmn()
                ? cmmnTaskService.getIdentityLinksForTask(
                        resolved.task().getId())
                : taskService.getIdentityLinksForTask(
                        resolved.task().getId());
        List<String> out = new ArrayList<>();
        for (IdentityLink link : links) {
            if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                    && link.getUserId() != null
                    && !out.contains(link.getUserId())) {
                out.add(link.getUserId());
            }
        }
        return out;
    }

    private boolean isInvolved(String tenant, String userId,
                               Set<String> userGroups,
                               ResolvedTask resolved) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        Task task = resolved.task();
        return userId.equals(task.getAssignee())
                || userId.equals(task.getOwner())
                || resolved.candidates().contains(userId,
                        effectiveGroups(tenant, userId, userGroups))
                || participants(resolved).contains(userId);
    }

    /**
     * Outsider redaction, one rule for detail and list (wave1
     * regression-adversarial-1): the workspace queue stays visible
     * (name/state/dates, like the demo Open filter), but people
     * metadata and the description of someone else's task never
     * leak — not via {@code people}, not via the task object, not
     * via a list row. Involved = admin/assignee/owner/candidate/
     * participant/completedBy, plus tenant members for an
     * unassigned pool task with no candidates (claimable).
     */
    private void redactOutsiderView(Map<String, Object> view) {
        view.put("assignee", null);
        view.put("owner", null);
        view.put("description", null);
        view.put("candidateUsers", List.of());
        view.put("candidateGroups", List.of());
        if (view.containsKey("completedBy")) {
            view.put("completedBy", null);
        }
        if (view.containsKey("deleteReason")) {
            view.put("deleteReason", null);
        }
    }

    private Map<String, Object> listView(String tenant, String userId,
                                         Set<String> userGroups,
                                         Task task,
                                         Candidates candidates) {
        // List rows get urgency from the caller's page batch
        // (AG-3), not a per-row query here.
        Map<String, Object> view = toView(task, candidates, false);
        boolean involved = isAdmin(tenant, userId, userGroups)
                || (userId != null && !userId.isBlank()
                        && (userId.equals(task.getAssignee())
                                || userId.equals(task.getOwner())
                                || candidates.contains(userId,
                                        effectiveGroups(tenant, userId,
                                                userGroups))
                                || participantIds(task.getId())
                                        .contains(userId)
                                || (isUnassigned(task)
                                        && candidates.isEmpty())));
        if (!involved) {
            redactOutsiderView(view);
        }
        return view;
    }

    private Map<String, Object> historicListView(String tenant,
                                                 String userId,
                                                 Set<String> userGroups,
                                                 HistoricTaskInstance task) {
        Map<String, Object> view = toHistoricView(task);
        boolean involved = isAdmin(tenant, userId, userGroups)
                || (userId != null && !userId.isBlank()
                        && (userId.equals(task.getAssignee())
                                || userId.equals(task.getOwner())
                                || userId.equals(
                                        effectiveCompletedBy(task))
                                || participantIds(task.getId())
                                        .contains(userId)
                                || historicCandidateContains(task.getId(),
                                        userId, effectiveGroups(tenant,
                                                userId, userGroups))));
        if (!involved) {
            redactOutsiderView(view);
        }
        return view;
    }

    private List<String> participantIds(String taskId) {
        List<String> out = new ArrayList<>();
        try {
            for (IdentityLink link
                    : taskService.getIdentityLinksForTask(taskId)) {
                if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                        && link.getUserId() != null) {
                    out.add(link.getUserId());
                }
            }
        } catch (RuntimeException ignored) {
            // Historic task: links may be gone; fail closed.
        }
        if (out.isEmpty()) {
            try {
                for (var link : historyService
                        .getHistoricIdentityLinksForTask(taskId)) {
                    if (IdentityLinkType.PARTICIPANT.equals(
                            link.getType())
                            && link.getUserId() != null
                            && !out.contains(link.getUserId())) {
                        out.add(link.getUserId());
                    }
                }
            } catch (RuntimeException ignored) {
                // Fail closed.
            }
        }
        return out;
    }

    private boolean historicCandidateContains(String taskId,
                                              String userId,
                                              Set<String> userGroups) {
        try {
            for (var link : historyService
                    .getHistoricIdentityLinksForTask(taskId)) {
                if (IdentityLinkType.CANDIDATE.equals(link.getType())
                        && (userId.equals(link.getUserId())
                                || (link.getGroupId() != null
                                        && userGroups.contains(
                                                link.getGroupId())))) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
            // Fail closed.
        }
        return false;
    }

    private void requireTaskWrite(String tenantId, String userId,
                                  Set<String> userGroups,
                                  ResolvedTask resolved) {
        String tenant = effectiveTenant(tenantId);
        Task task = resolved.task();
        if (isAdmin(tenant, userId, userGroups)
                || (userId != null && !userId.isBlank()
                        && (userId.equals(task.getAssignee())
                                || userId.equals(task.getOwner())))) {
            return;
        }
        throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                "Only the assignee or owner can change this task");
    }

    /** Complete = assignee (incl. PENDING delegatee) or admin. */
    private void requireTaskComplete(String tenantId, String userId,
                                     Set<String> userGroups,
                                     ResolvedTask resolved) {
        String tenant = effectiveTenant(tenantId);
        Task task = resolved.task();
        if (isAdmin(tenant, userId, userGroups)
                || (userId != null && !userId.isBlank()
                        && userId.equals(task.getAssignee()))) {
            return;
        }
        throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                "Only the assignee can complete this task");
    }

    private void requireInvolved(String tenantId, String userId,
                                 Set<String> userGroups,
                                 ResolvedTask resolved,
                                 boolean unassignedReadable) {
        String tenant = effectiveTenant(tenantId);
        if (isAdmin(tenant, userId, userGroups)
                || isInvolved(tenant, userId, userGroups, resolved)
                || (unassignedReadable
                        && isUnassigned(resolved.task())
                        && resolved.candidates().isEmpty()
                        && userId != null && !userId.isBlank())) {
            return;
        }
        throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                "You are not involved in this task");
    }

    /**
     * Permissions the caller actually holds on this task: full set
     * for assignee/owner/admin, view+claim for candidates of an
     * unassigned task, view+comment for participants, task.view
     * alone for an outsider on an assigned task. Never advertise
     * rights (read or write) the API would deny.
     */
    private List<String> visiblePermissions(String tenantId, String userId,
                                            Set<String> userGroups,
                                            ResolvedTask resolved,
                                            List<String> granted) {
        String tenant = effectiveTenant(tenantId);
        Task task = resolved.task();
        boolean writer = isAdmin(tenant, userId, userGroups)
                || (userId != null && (userId.equals(task.getAssignee())
                        || userId.equals(task.getOwner())));
        if (writer) {
            // Owner who assigned the task away may write but not
            // complete it; do not advertise task.complete to them.
            boolean completer = isAdmin(tenant, userId, userGroups)
                    || (userId != null
                            && userId.equals(task.getAssignee()));
            return completer ? granted : granted.stream()
                    .filter(p -> !"task.complete".equals(p)).toList();
        }
        boolean participant = userId != null
                && participants(resolved).contains(userId);
        boolean candidate = isUnassigned(task)
                && (resolved.candidates().isEmpty()
                        || resolved.candidates().contains(userId,
                                effectiveGroups(tenant, userId,
                                        userGroups)));
        // Sub-resource reads (comments/documents/identity links) are
        // involvement-gated by requireInvolved: only participants and
        // readers of an unassigned pool task may use them, so only
        // they are advertised. An outsider on an assigned task gets
        // task.view alone — permissions[] must match enforcement.
        boolean subResourceReader = participant
                || (isUnassigned(task)
                        && resolved.candidates().isEmpty());
        return granted.stream().filter(permission ->
                permission.equals("task.view")
                        || (subResourceReader
                                && permission.endsWith(".view"))
                        || (participant
                                && permission.equals("task.comment.create"))
                        || (candidate
                                && permission.equals("task.claim")))
                .toList();
    }

    private void validComment(String message) {
        if (message == null || message.isBlank()) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Comment message is required");
        }
        if (message.trim().length() > MAX_COMMENT_LENGTH) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Comment must be at most " + MAX_COMMENT_LENGTH
                            + " characters");
        }
    }

    private String validName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isBlank()) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Task name is required");
        }
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Task name must be at most " + MAX_NAME_LENGTH
                            + " characters");
        }
        return trimmed;
    }

    private String validDescription(String description) {
        if (description != null
                && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Task description must be at most "
                            + MAX_DESCRIPTION_LENGTH + " characters");
        }
        return description;
    }

    private int parsePriority(Object value) {
        int priority;
        try {
            if (value instanceof Number number) {
                if (number.doubleValue() != Math.floor(
                        number.doubleValue())) {
                    throw new NumberFormatException("not an integer");
                }
                priority = number.intValue();
            } else {
                priority = Integer.parseInt(
                        String.valueOf(value).trim());
            }
        } catch (RuntimeException e) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Priority must be a whole number between "
                            + MIN_PRIORITY + " and " + MAX_PRIORITY);
        }
        if (priority < MIN_PRIORITY || priority > MAX_PRIORITY) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Priority must be between " + MIN_PRIORITY
                            + " and " + MAX_PRIORITY);
        }
        return priority;
    }

    private Date parseDueDate(Object value) {
        try {
            return Date.from(Instant.parse(String.valueOf(value).trim()));
        } catch (RuntimeException e) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Due date must be an ISO-8601 date-time");
        }
    }

    /**
     * Assignee/delegate/participant must be a known directory user
     * of the tenant (seed directory or active org profile).
     * Fail-closed (wave1b runtime-1, sổ tay §7.4): a tenant whose
     * directory is still empty knows nobody, so a ghost assignee
     * is a 400 there too — never a silent assignment to a user
     * who cannot ever see the task.
     */
    private String validAssignee(String tenant, String userId) {
        String trimmed = userId == null ? "" : userId.trim();
        if (trimmed.isBlank()) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Assignee is required");
        }
        var options = assignmentTargets.options(tenant, "user", null);
        boolean knownIdentity = IdentityDefaults.SEED_USERS.stream()
                .anyMatch(seed -> tenant.equals(seed.tenantId())
                        && trimmed.equals(seed.id()));
        if (!knownIdentity && options.stream()
                .noneMatch(option -> trimmed.equals(option.key()))) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "User " + trimmed + " does not exist");
        }
        return trimmed;
    }

    /**
     * Fine-permission enforcement (task.* matrix keys; legacy
     * policies fall back to the coarse action inside
     * SecurityPolicies). Coarse actions still work.
     */
    private void enforce(String tenantId, String userId,
                         Set<String> userGroups, Task task, String action) {
        String tenant = effectiveTenant(tenantId);
        Set<String> groups = effectiveGroups(tenant, userId, userGroups);
        var resource = resource(tenant, task);
        if (action.contains(".")) {
            securityPolicies.enforcePermission(tenant, userId, groups,
                    resource.policyKeys(), action, resource);
        } else {
            securityPolicies.enforce(tenant, userId, groups,
                    resource.policyKeys(), action, resource);
        }
    }

    /** Definition key from a deployed definition id (key:version:id). */
    private static String definitionKeyOf(String definitionId) {
        return definitionId == null ? null
                : definitionId.split(":", 2)[0];
    }

    /** Policy keys of an open task without building its ABAC resource. */
    private Set<String> policyKeysOf(String tenant, Task task,
                                     Map<String, Set<String>> variableKeys,
                                     Map<String, Set<String>> definitionKeys) {
        boolean cmmn = task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null;
        String definitionId = cmmn ? task.getScopeDefinitionId()
                : task.getProcessDefinitionId();
        Set<String> keys = new java.util.LinkedHashSet<>(
                definitionKeys.computeIfAbsent(
                        (cmmn ? "cmmn:" : "bpmn:")
                                + definitionKeyOf(definitionId),
                        k -> abacResources.policyKeysForDefinition(
                                tenant, cmmn ? "cmmn" : "bpmn",
                                definitionKeyOf(definitionId))));
        keys.addAll(variableKeys.getOrDefault(task.getId(), Set.of()));
        if (task.getProcessInstanceId() != null) {
            keys.addAll(variableKeys.getOrDefault(
                    task.getProcessInstanceId(), Set.of()));
        }
        if (task.getScopeId() != null) {
            keys.addAll(variableKeys.getOrDefault(task.getScopeId(),
                    Set.of()));
        }
        return keys;
    }

    /**
     * For-me task ids (assigned to me, or unassigned pool I am a
     * candidate for) from engine queries — BPMN + CMMN, tenant
     * checked per row, no per-task identity-link fetch.
     */
    private Set<String> mineTaskIds(String tenant, String userId,
                                    Set<String> userGroups,
                                    String needle) {
        Set<String> ids = new java.util.HashSet<>();
        if (userId == null || userId.isBlank()) {
            return ids;
        }
        java.util.function.Consumer<Task> collect = task -> {
            if (tenant.equals(effectiveTenant(task.getTenantId()))
                    && (userId.equals(task.getAssignee())
                            || isUnassigned(task))) {
                ids.add(task.getId());
            }
        };
        // Bounded by the For-me set itself (assigned + pool
        // candidate), never the whole tenant; search narrows in
        // the engine query like the row queries above.
        java.util.function.Function<org.flowable.task.api.TaskQuery,
                org.flowable.task.api.TaskQuery> searched = query -> {
            if (needle != null) {
                String like = likePattern(needle);
                query.or().taskNameLikeIgnoreCase(like)
                        .taskAssigneeLikeIgnoreCase(like)
                        .taskOwnerLikeIgnoreCase(like).endOr();
            }
            return query;
        };
        searched.apply(taskService.createTaskQuery()
                .taskAssignee(userId)).list().forEach(collect);
        searched.apply(taskService.createTaskQuery()
                .taskCandidateUser(userId)).list().forEach(collect);
        searched.apply(cmmnTaskService.createTaskQuery()
                .taskAssignee(userId)).list().forEach(collect);
        searched.apply(cmmnTaskService.createTaskQuery()
                .taskCandidateUser(userId)).list().forEach(collect);
        if (userGroups != null && !userGroups.isEmpty()) {
            var groups = new ArrayList<>(userGroups);
            searched.apply(taskService.createTaskQuery()
                    .taskCandidateGroupIn(groups))
                    .list().forEach(collect);
            searched.apply(cmmnTaskService.createTaskQuery()
                    .taskCandidateGroupIn(groups))
                    .list().forEach(collect);
        }
        return ids;
    }

    /** isMine without fetching identity links for assigned tasks. */
    private boolean isMineLazy(Task task,
            java.util.function.Function<Task, Candidates> candidatesOf,
            String userId, Set<String> userGroups) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        if (userId.equals(task.getAssignee())) {
            return true;
        }
        return isUnassigned(task)
                && candidatesOf.apply(task).contains(userId, userGroups);
    }

    private boolean isMine(Task task, Candidates candidates, String userId, Set<String> userGroups) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        // For me [docs]: assigned to you, plus the unassigned pool
        // you are a candidate for. A candidate task a colleague has
        // claimed is theirs, not yours.
        return userId.equals(task.getAssignee())
                || (isUnassigned(task)
                        && candidates.contains(userId, userGroups));
    }

    private ResolvedTask resolve(String tenantId, String taskId) {
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        boolean cmmn = false;
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(taskId).singleResult();
            cmmn = task != null;
        }
        if (task == null || !effectiveTenant(tenantId).equals(effectiveTenant(task.getTenantId()))) {
            // A finished task still exists (detail reads it from
            // history); mutating it is a 409 conflict, not a 404.
            HistoricTaskInstance historic = task == null
                    ? historicTask(tenantId, taskId) : null;
            if (historic != null && historic.getEndTime() != null) {
                boolean abandoned = historic.getDeleteReason() != null
                        && !historic.getDeleteReason().isBlank();
                throw new WorkException(ErrorCodes.TASK_COMPLETED,
                        409, ProblemIds.TASK_COMPLETED,
                        abandoned
                                ? "This task was abandoned and can no"
                                        + " longer be changed"
                                : "This task is already completed and"
                                        + " can no longer be changed");
            }
            throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404, ProblemIds.TASK_NOT_FOUND,
                    "Task not found");
        }
        if (task.getScopeDefinitionId() != null && task.getProcessDefinitionId() == null) {
            cmmn = true;
        }
        return new ResolvedTask(task, cmmn, candidates(task, cmmn));
    }

    private Candidates candidates(Task task) {
        boolean cmmn = task.getScopeDefinitionId() != null && task.getProcessDefinitionId() == null;
        return candidates(task, cmmn);
    }

    private Candidates candidates(Task task, boolean cmmn) {
        List<IdentityLink> links;
        try {
            links = cmmn
                    ? cmmnTaskService.getIdentityLinksForTask(task.getId())
                    : taskService.getIdentityLinksForTask(task.getId());
        } catch (RuntimeException gone) {
            // Completed/deleted concurrently after the task query:
            // no candidates; the caller's mutation then conflicts
            // cleanly (409) instead of leaking a raw 500 here.
            String name = gone.getClass().getSimpleName();
            if (name.equals("FlowableObjectNotFoundException")
                    || name.equals("ObjectNotFoundException")) {
                return new Candidates(List.of(), List.of());
            }
            throw gone;
        }
        List<String> users = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        for (IdentityLink link : links) {
            if (!IdentityLinkType.CANDIDATE.equals(link.getType())) {
                continue;
            }
            if (link.getUserId() != null && !link.getUserId().isBlank()
                    && !users.contains(link.getUserId())) {
                users.add(link.getUserId());
            }
            if (link.getGroupId() != null && !link.getGroupId().isBlank()
                    && !groups.contains(link.getGroupId())) {
                groups.add(link.getGroupId());
            }
        }
        users.sort(String::compareTo);
        groups.sort(String::compareTo);
        return new Candidates(List.copyOf(users), List.copyOf(groups));
    }

    private Map<String, Object> toView(Task task, Candidates candidates) {
        return toView(task, candidates, true);
    }

    private Map<String, Object> toView(Task task, Candidates candidates,
                                       boolean includeUrgency) {
        return toView(task, candidates, includeUrgency,
                formTaskService.formKeyFor(task), slaView(task),
                breadcrumb(task.getProcessInstanceId(),
                        task.getScopeId(), task.getParentTaskId()));
    }

    private Map<String, Object> toView(Task task, Candidates candidates,
                                       boolean includeUrgency,
                                       String formKey,
                                       SlaSummaryView sla,
                                       Map<String, Object> crumb) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", task.getId());
        item.put("id", task.getId());
        item.put("status", task.getAssignee() == null ? "unassigned" : "assigned");
        item.put("state", "open");
        item.put("definitionKey", task.getTaskDefinitionKey());
        item.put("caseInstanceId", task.getScopeId());
        item.put("name", task.getName());
        item.put("description", task.getDescription());
        item.put("assignee", task.getAssignee());
        item.put("candidateUsers", candidates.users());
        item.put("candidateGroups", candidates.groups());
        item.put("createTime", iso(task.getCreateTime()));
        item.put("dueDate", iso(task.getDueDate()));
        item.put("overdue", task.getDueDate() != null
                && task.getDueDate().before(new Date()));
        item.put("endTime", null);
        item.put("priority", task.getPriority());
        item.put("owner", task.getOwner());
        item.put("parentTaskId", task.getParentTaskId());
        item.put("delegationState", task.getDelegationState() == null ? null
                : task.getDelegationState().name());
        item.put("cmmn", task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null);
        item.put("processInstanceId", task.getProcessInstanceId());
        item.put("formKey", formKey);
        item.put("sla", sla);
        // Detail/single rows carry urgency + ranking reason
        // (QA3-4); list rows are filled by the page batch.
        item.put("urgency", includeUrgency
                ? urgencyView(urgencyRankings(
                        effectiveTenant(task.getTenantId()),
                        List.of(task), Instant.now()).get(task.getId()))
                : null);
        item.putAll(crumb);
        return item;
    }

    /**
     * Who completed a historic task: the engine value when set,
     * otherwise the actor of our USER_TASK_COMPLETED history entry,
     * otherwise the assignee (only assignee/admin may complete).
     */
    private String effectiveCompletedBy(HistoricTaskInstance task) {
        try {
            var entries = taskHistory.findByTaskIdOrderByIdAsc(task.getId());
            for (int i = entries.size() - 1; i >= 0; i--) {
                var entry = entries.get(i);
                if ("USER_TASK_COMPLETED".equals(entry.getEventType())
                        && entry.getUserId() != null
                        && !entry.getUserId().isBlank()) {
                    return entry.getUserId();
                }
            }
        } catch (RuntimeException ignored) {
            // History is best-effort; fall through to engine value.
        }
        if (task.getCompletedBy() != null
                && !task.getCompletedBy().isBlank()) {
            return task.getCompletedBy();
        }
        return task.getEndTime() != null ? task.getAssignee() : null;
    }

    private Map<String, Object> toHistoricView(HistoricTaskInstance task) {
        return toHistoricView(task, effectiveCompletedBy(task),
                breadcrumb(task.getProcessInstanceId(),
                        task.getScopeId(), task.getParentTaskId()));
    }

    private Map<String, Object> toHistoricView(HistoricTaskInstance task,
                                               String completedBy,
                                               Map<String, Object> crumb) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", task.getId());
        item.put("id", task.getId());
        // Abandoned/deleted (deleteReason set) is not "completed":
        // the detail must say what actually happened.
        boolean abandoned = task.getDeleteReason() != null
                && !task.getDeleteReason().isBlank();
        item.put("status", abandoned ? "abandoned" : "completed");
        item.put("state", abandoned ? "abandoned" : "completed");
        item.put("deleteReason", abandoned
                ? task.getDeleteReason() : null);
        item.put("definitionKey", task.getTaskDefinitionKey());
        item.put("caseInstanceId", task.getScopeId());
        item.put("name", task.getName());
        item.put("description", task.getDescription());
        item.put("assignee", task.getAssignee());
        item.put("candidateUsers", List.of());
        item.put("candidateGroups", List.of());
        item.put("createTime", iso(task.getStartTime()));
        item.put("dueDate", iso(task.getDueDate()));
        item.put("overdue", false);
        item.put("endTime", iso(task.getEndTime()));
        // Same effective actor as detail: cascade-completed
        // subtasks have a null engine completedBy (wave1 runtime-2).
        item.put("completedBy", completedBy);
        item.put("priority", task.getPriority());
        item.put("owner", task.getOwner());
        item.put("parentTaskId", task.getParentTaskId());
        item.put("delegationState", null);
        item.put("cmmn", task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null);
        item.put("processInstanceId", task.getProcessInstanceId());
        item.put("formKey", task.getFormKey());
        item.put("sla", null);
        item.putAll(crumb);
        return item;
    }

    /**
     * Breadcrumb root/parent labels [observed-demo]: root case or
     * process name, parent process/task name when nested. Names only
     * (no raw ids in the UI); lookup failures degrade to null labels.
     */
    private Map<String, Object> breadcrumb(String processInstanceId,
                                           String scopeId,
                                           String parentTaskId) {
        Map<String, Object> crumb = new LinkedHashMap<>();
        String rootName = null;
        String rootKind = null;
        String parentName = null;
        try {
            if (scopeId != null) {
                var ci = cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceId(scopeId).singleResult();
                if (ci != null) {
                    rootKind = "case";
                    rootName = ci.getName() != null ? ci.getName()
                            : ci.getCaseDefinitionName();
                }
            }
            if (processInstanceId != null) {
                var pi = runtimeService.createProcessInstanceQuery()
                        .processInstanceId(processInstanceId).singleResult();
                if (pi != null) {
                    String processName = pi.getName() != null
                            ? pi.getName() : pi.getProcessDefinitionName();
                    if (rootName == null) {
                        rootKind = "process";
                        rootName = processName;
                    } else {
                        parentName = processName;
                    }
                    if (rootKind != null && rootKind.equals("process")
                            && pi.getSuperExecutionId() != null) {
                        parentName = processName;
                    }
                }
            }
            if (parentTaskId != null) {
                Task parent = taskService.createTaskQuery()
                        .taskId(parentTaskId).singleResult();
                if (parent != null) {
                    parentName = parent.getName();
                } else {
                    HistoricTaskInstance historicParent = historyService
                            .createHistoricTaskInstanceQuery()
                            .taskId(parentTaskId).singleResult();
                    if (historicParent != null) {
                        parentName = historicParent.getName();
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Breadcrumb is presentation only.
        }
        crumb.put("rootName", rootName);
        crumb.put("rootKind", rootKind);
        crumb.put("parentName", parentName);
        return crumb;
    }

    // ---------------------------------------------------------------
    // Work-list performance (prod-blocker 2026-12-23): chip counts
    // and page enrichment are bounded batch queries, never a
    // whole-pool entity load or per-row N+1. Semantics are the
    // exact ones the engine-query path had: blank tenant reads as
    // the default tenant, For-me = assigned to me plus the
    // unassigned pool I am a candidate for (user or group link,
    // counted once), completed = finished without delete reason,
    // search = case-insensitive contains on name/assignee/owner.
    // ---------------------------------------------------------------

    private record ChipCounts(long open, long unassigned,
                              long completed, long mine) {
    }

    private ChipCounts chipCounts(String tenant, String userId,
                                  Set<String> userGroups,
                                  String needle, String assignee) {
        if (entityManager == null) {
            // Manual construction in unit tests: engine queries.
            int mine = assignee == null
                    ? mineTaskIds(tenant, userId, userGroups,
                            needle).size()
                    : assignee.equals(userId)
                            ? (int) openTaskCount(tenant, "mine",
                                    userId, userGroups, needle,
                                    assignee)
                            : 0;
            return new ChipCounts(
                    openTaskCount(tenant, "open", userId, userGroups,
                            needle, assignee),
                    openTaskCount(tenant, "unassigned", userId,
                            userGroups, needle, assignee),
                    historicTaskCount(tenant, needle, assignee), mine);
        }
        List<Object> params = new ArrayList<>();
        StringBuilder openSql = new StringBuilder(
                "SELECT COUNT(*), "
                + "COALESCE(SUM(CASE WHEN (t.ASSIGNEE_ IS NULL "
                + "OR t.ASSIGNEE_ = '') THEN 1 ELSE 0 END), 0), "
                + "COALESCE(SUM(CASE WHEN ");
        if (userId == null || userId.isBlank()) {
            openSql.append("1 = 0");
        } else {
            openSql.append("(t.ASSIGNEE_ = ? OR ((t.ASSIGNEE_ IS NULL "
                    + "OR t.ASSIGNEE_ = '') AND EXISTS (SELECT 1 FROM "
                    + "ACT_RU_IDENTITYLINK l WHERE l.TASK_ID_ = t.ID_ "
                    + "AND l.TYPE_ = 'candidate' AND (l.USER_ID_ = ?");
            params.add(userId);
            params.add(userId);
            if (userGroups != null && !userGroups.isEmpty()) {
                openSql.append(" OR l.GROUP_ID_ IN (");
                boolean first = true;
                for (String group : userGroups) {
                    openSql.append(first ? "?" : ", ?");
                    first = false;
                    params.add(group);
                }
                openSql.append(")");
            }
            openSql.append("))))");
        }
        openSql.append(" THEN 1 ELSE 0 END), 0) FROM ACT_RU_TASK t WHERE ");
        appendTaskScope(openSql, params, "t", tenant, needle, assignee);
        Object[] openRow = (Object[]) nativeQuery(openSql.toString(),
                params).getSingleResult();

        List<Object> doneParams = new ArrayList<>();
        StringBuilder doneSql = new StringBuilder(
                "SELECT COUNT(*) FROM ACT_HI_TASKINST h WHERE "
                + "h.END_TIME_ IS NOT NULL AND h.DELETE_REASON_ IS NULL "
                + "AND ");
        appendTaskScope(doneSql, doneParams, "h", tenant, needle,
                assignee);
        Number completed = (Number) nativeQuery(doneSql.toString(),
                doneParams).getSingleResult();
        return new ChipCounts(number(openRow[0]), number(openRow[1]),
                completed.longValue(), number(openRow[2]));
    }

    /** Tenant (blank = default) + assignee + search scope, shared
     *  by the open and historic chip aggregates. */
    private void appendTaskScope(StringBuilder sql, List<Object> params,
                                 String alias, String tenant,
                                 String needle, String assignee) {
        if (WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            sql.append("(").append(alias)
                    .append(".TENANT_ID_ IS NULL OR ").append(alias)
                    .append(".TENANT_ID_ = '' OR ").append(alias)
                    .append(".TENANT_ID_ = ?)");
            params.add(tenant);
        } else {
            sql.append(alias).append(".TENANT_ID_ = ?");
            params.add(tenant);
        }
        if (assignee != null) {
            sql.append(" AND ").append(alias).append(".ASSIGNEE_ = ?");
            params.add(assignee);
        }
        if (needle != null) {
            String like = likePattern(needle);
            sql.append(" AND (LOWER(COALESCE(").append(alias)
                    .append(".NAME_, '')) LIKE ? ESCAPE '\\' OR "
                            + "LOWER(COALESCE(").append(alias)
                    .append(".ASSIGNEE_, '')) LIKE ? ESCAPE '\\' OR "
                            + "LOWER(COALESCE(").append(alias)
                    .append(".OWNER_, '')) LIKE ? ESCAPE '\\')");
            params.add(like);
            params.add(like);
            params.add(like);
        }
    }

    private jakarta.persistence.Query nativeQuery(String sql,
                                                  List<Object> params) {
        var query = entityManager.createNativeQuery(sql);
        for (int i = 0; i < params.size(); i++) {
            query.setParameter(i + 1, params.get(i));
        }
        return query;
    }

    private static long number(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    /** For-me ids from already-loaded open tasks: assigned to me,
     *  plus unassigned pool tasks whose candidate links (one
     *  chunked batch query) name me or one of my groups. */
    private Set<String> mineIdsFromLoaded(List<Task> open, String userId,
                                          Set<String> userGroups) {
        Set<String> ids = new java.util.HashSet<>();
        if (userId == null || userId.isBlank()) {
            return ids;
        }
        List<Task> pool = new ArrayList<>();
        for (Task task : open) {
            if (userId.equals(task.getAssignee())) {
                ids.add(task.getId());
            } else if (isUnassigned(task)) {
                pool.add(task);
            }
        }
        Map<String, Candidates> links = candidatesBatch(pool);
        for (Task task : pool) {
            Candidates candidates = links.get(task.getId());
            if (candidates != null
                    && candidates.contains(userId, userGroups)) {
                ids.add(task.getId());
            }
        }
        return ids;
    }

    /** Candidate users/groups per task id, one identity-link query
     *  per chunk instead of one engine call per task. */
    private Map<String, Candidates> candidatesBatch(List<Task> tasks) {
        Map<String, Candidates> out = new LinkedHashMap<>();
        if (tasks.isEmpty()) {
            return out;
        }
        if (entityManager == null) {
            tasks.forEach(task -> out.put(task.getId(),
                    candidates(task)));
            return out;
        }
        Map<String, List<String>> users = new LinkedHashMap<>();
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (Object[] row : linkRows("ACT_RU_IDENTITYLINK",
                tasks.stream().map(Task::getId).toList(),
                IdentityLinkType.CANDIDATE)) {
            String taskId = String.valueOf(row[0]);
            if (row[1] != null && !String.valueOf(row[1]).isBlank()) {
                List<String> list = users.computeIfAbsent(taskId,
                        k -> new ArrayList<>());
                if (!list.contains(String.valueOf(row[1]))) {
                    list.add(String.valueOf(row[1]));
                }
            }
            if (row[2] != null && !String.valueOf(row[2]).isBlank()) {
                List<String> list = groups.computeIfAbsent(taskId,
                        k -> new ArrayList<>());
                if (!list.contains(String.valueOf(row[2]))) {
                    list.add(String.valueOf(row[2]));
                }
            }
        }
        for (Task task : tasks) {
            List<String> taskUsers = new ArrayList<>(
                    users.getOrDefault(task.getId(), List.of()));
            List<String> taskGroups = new ArrayList<>(
                    groups.getOrDefault(task.getId(), List.of()));
            taskUsers.sort(String::compareTo);
            taskGroups.sort(String::compareTo);
            out.put(task.getId(), new Candidates(
                    List.copyOf(taskUsers), List.copyOf(taskGroups)));
        }
        return out;
    }

    /** Identity-link rows (taskId, userId, groupId) for a link type,
     *  chunked IN lists over the engine link table. */
    private List<Object[]> linkRows(String table, List<String> taskIds,
                                    String type) {
        List<Object[]> rows = new ArrayList<>();
        for (int from = 0; from < taskIds.size(); from += 500) {
            List<String> chunk = taskIds.subList(from,
                    Math.min(taskIds.size(), from + 500));
            StringBuilder sql = new StringBuilder(
                    "SELECT TASK_ID_, USER_ID_, GROUP_ID_ FROM ")
                    .append(table).append(" WHERE TYPE_ = ? AND "
                            + "TASK_ID_ IN (");
            List<Object> params = new ArrayList<>();
            params.add(type);
            boolean first = true;
            for (String id : chunk) {
                sql.append(first ? "?" : ", ?");
                first = false;
                params.add(id);
            }
            sql.append(")");
            @SuppressWarnings("unchecked")
            List<Object[]> found = nativeQuery(sql.toString(), params)
                    .getResultList();
            rows.addAll(found);
        }
        return rows;
    }

    /**
     * Batch-built list rows for one page: candidates, participants,
     * SLA summaries, form keys (cached per definition+task key),
     * breadcrumbs and the caller's effective groups/admin flag are
     * each resolved once per page instead of once per row. The
     * outsider redaction rule is unchanged.
     */
    private final class PageViews {
        private final String tenant;
        private final String userId;
        private final Set<String> groups;
        private final boolean admin;
        private final Map<String, Candidates> candidates;
        private final Map<String, Set<String>> participants;
        private final Map<String, SlaSummaryView> sla;
        private final Map<String, String> formKeys =
                new java.util.HashMap<>();
        private final Map<String, Map<String, Object>> crumbs;
        private final Map<String, String> completedBy;
        private final Map<String, Candidates> historicCandidates;

        PageViews(String tenant, String userId, Set<String> groups,
                  List<Task> openPage,
                  List<HistoricTaskInstance> donePage) {
            this.tenant = tenant;
            this.userId = userId;
            this.groups = groups;
            this.admin = groups != null
                    && groups.contains(ADMIN_GROUP);
            this.candidates = candidatesBatch(openPage);
            this.participants = participantsBatch(openPage, donePage);
            this.sla = openPage.isEmpty() ? Map.of()
                    : slaWorkQuery.summariesForTasks(tenant,
                            openPage.stream().map(Task::getId)
                                    .toList());
            this.crumbs = breadcrumbsBatch(openPage, donePage);
            this.completedBy = completedByBatch(donePage);
            this.historicCandidates =
                    historicCandidatesBatch(donePage);
        }

        Map<String, Object> openView(Task task) {
            Candidates taskCandidates = candidates.getOrDefault(
                    task.getId(), new Candidates(List.of(), List.of()));
            String formKey = formKeys.computeIfAbsent(
                    task.getProcessDefinitionId() + "|"
                            + task.getScopeDefinitionId() + "|"
                            + task.getTaskDefinitionKey(),
                    k -> formTaskService.formKeyFor(task));
            Map<String, Object> view = toView(task, taskCandidates,
                    false, formKey, sla.get(task.getId()),
                    crumbs.getOrDefault(task.getId(), Map.of()));
            boolean involved = admin
                    || (userId != null && !userId.isBlank()
                            && (userId.equals(task.getAssignee())
                                    || userId.equals(task.getOwner())
                                    || taskCandidates.contains(userId,
                                            groups)
                                    || participants.getOrDefault(
                                            task.getId(), Set.of())
                                            .contains(userId)
                                    || (isUnassigned(task)
                                            && taskCandidates
                                                    .isEmpty())));
            if (!involved) {
                redactOutsiderView(view);
            }
            return view;
        }

        Map<String, Object> historicView(HistoricTaskInstance task) {
            Map<String, Object> view = toHistoricView(task,
                    completedBy.get(task.getId()),
                    crumbs.getOrDefault(task.getId(), Map.of()));
            Candidates links = historicCandidates.getOrDefault(
                    task.getId(), new Candidates(List.of(), List.of()));
            boolean involved = admin
                    || (userId != null && !userId.isBlank()
                            && (userId.equals(task.getAssignee())
                                    || userId.equals(task.getOwner())
                                    || userId.equals(completedBy.get(
                                            task.getId()))
                                    || participants.getOrDefault(
                                            task.getId(), Set.of())
                                            .contains(userId)
                                    || links.contains(userId, groups)));
            if (!involved) {
                redactOutsiderView(view);
            }
            return view;
        }
    }

    private PageViews pageViews(String tenant, String userId,
                                Set<String> effectiveGroups,
                                List<Task> openPage,
                                List<HistoricTaskInstance> donePage) {
        return new PageViews(tenant, userId, effectiveGroups, openPage,
                donePage);
    }

    /** Participant user ids per task: runtime links first, historic
     *  links only for tasks with no runtime participant (the old
     *  per-row rule), each as one batch query. */
    private Map<String, Set<String>> participantsBatch(
            List<Task> openPage, List<HistoricTaskInstance> donePage) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        List<String> openIds = openPage.stream().map(Task::getId)
                .toList();
        List<String> doneIds = donePage.stream()
                .map(HistoricTaskInstance::getId).toList();
        if (entityManager == null) {
            openIds.forEach(id -> out.put(id,
                    new java.util.HashSet<>(participantIds(id))));
            doneIds.forEach(id -> out.put(id,
                    new java.util.HashSet<>(participantIds(id))));
            return out;
        }
        for (Object[] row : linkRows("ACT_RU_IDENTITYLINK", openIds,
                IdentityLinkType.PARTICIPANT)) {
            if (row[1] != null) {
                out.computeIfAbsent(String.valueOf(row[0]),
                        k -> new java.util.HashSet<>())
                        .add(String.valueOf(row[1]));
            }
        }
        List<String> needHistoric = new ArrayList<>();
        openIds.forEach(id -> {
            if (out.getOrDefault(id, Set.of()).isEmpty()) {
                needHistoric.add(id);
            }
        });
        needHistoric.addAll(doneIds);
        for (Object[] row : linkRows("ACT_HI_IDENTITYLINK",
                needHistoric, IdentityLinkType.PARTICIPANT)) {
            if (row[1] != null) {
                out.computeIfAbsent(String.valueOf(row[0]),
                        k -> new java.util.HashSet<>())
                        .add(String.valueOf(row[1]));
            }
        }
        return out;
    }

    private Map<String, Candidates> historicCandidatesBatch(
            List<HistoricTaskInstance> donePage) {
        Map<String, Candidates> out = new LinkedHashMap<>();
        if (donePage.isEmpty()) {
            return out;
        }
        List<String> ids = donePage.stream()
                .map(HistoricTaskInstance::getId).toList();
        if (entityManager == null) {
            for (String id : ids) {
                List<String> users = new ArrayList<>();
                List<String> groups = new ArrayList<>();
                try {
                    for (var link : historyService
                            .getHistoricIdentityLinksForTask(id)) {
                        if (IdentityLinkType.CANDIDATE.equals(
                                link.getType())) {
                            if (link.getUserId() != null) {
                                users.add(link.getUserId());
                            }
                            if (link.getGroupId() != null) {
                                groups.add(link.getGroupId());
                            }
                        }
                    }
                } catch (RuntimeException ignored) {
                    // Fail closed, as the per-row check did.
                }
                out.put(id, new Candidates(users, groups));
            }
            return out;
        }
        Map<String, List<String>> users = new LinkedHashMap<>();
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (Object[] row : linkRows("ACT_HI_IDENTITYLINK", ids,
                IdentityLinkType.CANDIDATE)) {
            if (row[1] != null) {
                users.computeIfAbsent(String.valueOf(row[0]),
                        k -> new ArrayList<>())
                        .add(String.valueOf(row[1]));
            }
            if (row[2] != null) {
                groups.computeIfAbsent(String.valueOf(row[0]),
                        k -> new ArrayList<>())
                        .add(String.valueOf(row[2]));
            }
        }
        ids.forEach(id -> out.put(id, new Candidates(
                users.getOrDefault(id, List.of()),
                groups.getOrDefault(id, List.of()))));
        return out;
    }

    /** Effective completed-by per historic task, one history query
     *  for the page instead of one per row. */
    private Map<String, String> completedByBatch(
            List<HistoricTaskInstance> donePage) {
        Map<String, String> out = new LinkedHashMap<>();
        if (donePage.isEmpty()) {
            return out;
        }
        Map<String, String> fromHistory = new LinkedHashMap<>();
        try {
            for (var entry : taskHistory
                    .findByTaskIdInOrderByIdAsc(donePage.stream()
                            .map(HistoricTaskInstance::getId)
                            .toList())) {
                if ("USER_TASK_COMPLETED".equals(entry.getEventType())
                        && entry.getUserId() != null
                        && !entry.getUserId().isBlank()) {
                    fromHistory.put(entry.getTaskId(),
                            entry.getUserId());
                }
            }
        } catch (RuntimeException ignored) {
            // History is best-effort; engine value below.
        }
        for (HistoricTaskInstance task : donePage) {
            String actor = fromHistory.get(task.getId());
            if (actor == null && task.getCompletedBy() != null
                    && !task.getCompletedBy().isBlank()) {
                actor = task.getCompletedBy();
            }
            if (actor == null && task.getEndTime() != null) {
                actor = task.getAssignee();
            }
            out.put(task.getId(), actor);
        }
        return out;
    }

    /** Breadcrumbs for a page: case instances, process instances
     *  and parent tasks each in one batch lookup, assembled with
     *  the exact per-row rule of {@link #breadcrumb}. */
    private Map<String, Map<String, Object>> breadcrumbsBatch(
            List<Task> openPage, List<HistoricTaskInstance> donePage) {
        record Ref(String id, String processInstanceId, String scopeId,
                   String parentTaskId) {
        }
        List<Ref> refs = new ArrayList<>();
        openPage.forEach(t -> refs.add(new Ref(t.getId(),
                t.getProcessInstanceId(), t.getScopeId(),
                t.getParentTaskId())));
        donePage.forEach(t -> refs.add(new Ref(t.getId(),
                t.getProcessInstanceId(), t.getScopeId(),
                t.getParentTaskId())));
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (refs.isEmpty()) {
            return out;
        }
        Map<String, String> caseNames = new LinkedHashMap<>();
        Set<String> scopeIds = new java.util.HashSet<>();
        refs.forEach(r -> {
            if (r.scopeId() != null) {
                scopeIds.add(r.scopeId());
            }
        });
        if (!scopeIds.isEmpty()) {
            try {
                cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceIds(scopeIds).list()
                        .forEach(ci -> caseNames.put(ci.getId(),
                                ci.getName() != null ? ci.getName()
                                        : ci.getCaseDefinitionName()));
            } catch (RuntimeException ignored) {
                // Breadcrumb is presentation only.
            }
        }
        Map<String, String[]> processNames = new LinkedHashMap<>();
        Set<String> processIds = new java.util.HashSet<>();
        refs.forEach(r -> {
            if (r.processInstanceId() != null) {
                processIds.add(r.processInstanceId());
            }
        });
        if (!processIds.isEmpty()) {
            try {
                runtimeService.createProcessInstanceQuery()
                        .processInstanceIds(processIds).list()
                        .forEach(pi -> processNames.put(pi.getId(),
                                new String[] {
                                        pi.getName() != null
                                                ? pi.getName()
                                                : pi.getProcessDefinitionName(),
                                        pi.getSuperExecutionId() }));
            } catch (RuntimeException ignored) {
                // Breadcrumb is presentation only.
            }
        }
        Map<String, String> parentNames = new LinkedHashMap<>();
        Set<String> parentIds = new java.util.HashSet<>();
        refs.forEach(r -> {
            if (r.parentTaskId() != null) {
                parentIds.add(r.parentTaskId());
            }
        });
        if (!parentIds.isEmpty() && entityManager != null) {
            for (String table : List.of("ACT_RU_TASK",
                    "ACT_HI_TASKINST")) {
                List<String> missing = parentIds.stream()
                        .filter(id -> !parentNames.containsKey(id))
                        .toList();
                if (missing.isEmpty()) {
                    break;
                }
                for (int from = 0; from < missing.size(); from += 500) {
                    List<String> chunk = missing.subList(from,
                            Math.min(missing.size(), from + 500));
                    StringBuilder sql = new StringBuilder(
                            "SELECT ID_, NAME_ FROM ").append(table)
                            .append(" WHERE ID_ IN (");
                    List<Object> params = new ArrayList<>();
                    boolean first = true;
                    for (String id : chunk) {
                        sql.append(first ? "?" : ", ?");
                        first = false;
                        params.add(id);
                    }
                    sql.append(")");
                    @SuppressWarnings("unchecked")
                    List<Object[]> found = nativeQuery(sql.toString(),
                            params).getResultList();
                    found.forEach(row -> parentNames.put(
                            String.valueOf(row[0]),
                            row[1] == null ? null
                                    : String.valueOf(row[1])));
                }
            }
        }
        for (Ref ref : refs) {
            if (!parentIds.isEmpty() && entityManager == null) {
                out.put(ref.id(), breadcrumb(ref.processInstanceId(),
                        ref.scopeId(), ref.parentTaskId()));
                continue;
            }
            String rootName = null;
            String rootKind = null;
            String parentName = null;
            if (ref.scopeId() != null
                    && caseNames.containsKey(ref.scopeId())) {
                rootKind = "case";
                rootName = caseNames.get(ref.scopeId());
            }
            String[] process = ref.processInstanceId() == null ? null
                    : processNames.get(ref.processInstanceId());
            if (process != null) {
                if (rootName == null) {
                    rootKind = "process";
                    rootName = process[0];
                } else {
                    parentName = process[0];
                }
                if ("process".equals(rootKind) && process[1] != null) {
                    parentName = process[0];
                }
            }
            if (ref.parentTaskId() != null
                    && parentNames.containsKey(ref.parentTaskId())) {
                parentName = parentNames.get(ref.parentTaskId());
            }
            Map<String, Object> crumb = new LinkedHashMap<>();
            crumb.put("rootName", rootName);
            crumb.put("rootKind", rootKind);
            crumb.put("parentName", parentName);
            out.put(ref.id(), crumb);
        }
        return out;
    }

    private SlaSummaryView slaView(Task task) {
        return slaWorkQuery.summaryForTask(task.getId()).orElse(null);
    }

    /**
     * Explicit typed history entry. The engine records no task log
     * for standalone tasks, so mutations through this service write
     * their own entry (type + actor + new value) via the engine's
     * historic task log builder; display dedupes engine duplicates.
     */
    private void recordHistory(Task task, String type, String userId,
                               String data) {
        try {
            taskHistory.save(new WorkTaskHistoryEntity(task.getId(),
                    task.getTenantId(), type, userId,
                    data == null || data.length() <= 2000 ? data
                            : data.substring(0, 2000),
                    Instant.now()));
        } catch (RuntimeException ignored) {
            // History is audit presentation; never fail the mutation.
        }
    }

    private long epochSecond(Map<String, Object> item) {
        Object time = item.get("time");
        if (time == null) {
            return 0;
        }
        try {
            return Instant.parse(String.valueOf(time)).getEpochSecond();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Document links: http/https only (OWASP scheme allowlist). */
    private void validDocumentUrl(String url) {
        if (url == null || url.isBlank()) {
            return;
        }
        java.net.URI uri;
        try {
            uri = new java.net.URI(url.trim());
        } catch (java.net.URISyntaxException e) {
            throw new WorkException(ErrorCodes.DOCUMENT_INVALID, 400,
                    "Document link must be a valid http or https URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http")
                || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            throw new WorkException(ErrorCodes.DOCUMENT_INVALID, 400,
                    "Document link must be a valid http or https URL");
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? WorkDefaults.DEFAULT_TENANT : tenantId;
    }

    private String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }

    private String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
