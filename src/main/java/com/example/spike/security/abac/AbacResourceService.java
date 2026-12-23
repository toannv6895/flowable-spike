package com.example.spike.security.abac;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import com.example.spike.security.api.AbacModels.ParentContext;
import com.example.spike.security.api.AbacModels.ResourceContext;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.identitylink.api.IdentityLinkInfo;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.springframework.stereotype.Service;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.AbacModels;

/**
 * Builds the ABAC resource context for a Work task / process / case
 * instance: owner, assignee, candidates, participants, watchers,
 * initiator, variables and the security-policy keys referenced by the
 * definition (model content/XML {@code securityPolicyKey}) or carried
 * in instance variables ({@code securityPolicyKey(s)}).
 */
@Service
public class AbacResourceService implements AbacAccess {

    private static final Pattern POLICY_KEY = Pattern.compile(
            "securityPolicyKey\"?\\s*[:=]\\s*\"([^\"]+)\"");

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final ModelingDefinitionRepository definitions;
    private final HistoryService historyService;

    public AbacResourceService(TaskService taskService,
                               CmmnTaskService cmmnTaskService,
                               RuntimeService runtimeService,
                               CmmnRuntimeService cmmnRuntimeService,
                               ModelingDefinitionRepository definitions,
                           HistoryService historyService) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.definitions = definitions;
        this.historyService = historyService;
    }

    /**
     * ABAC context for a completed (historic) task, so task.view
     * policies apply to completed rows/detail exactly like open
     * tasks. Definition key comes from the historic definition id
     * ({@code key:version:id}); variables/identity links come from
     * history. Best-effort: missing history degrades to owner/
     * assignee only, never to unrestricted when a policy key is
     * still discoverable from the definition.
     */
    public ResourceContext forHistoricTask(String tenant,
                                           HistoricTaskInstance task) {
        boolean cmmn = task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null;
        String definitionId = cmmn ? task.getScopeDefinitionId()
                : task.getProcessDefinitionId();
        String definitionKey = definitionId == null ? null
                : definitionId.split(":", 2)[0];
        Map<String, Object> variables = new LinkedHashMap<>();
        try {
            historyService.createHistoricVariableInstanceQuery()
                    .taskId(task.getId()).list()
                    .forEach(v -> variables.put(v.getVariableName(),
                            v.getValue()));
            if (task.getProcessInstanceId() != null) {
                historyService.createHistoricVariableInstanceQuery()
                        .processInstanceId(task.getProcessInstanceId())
                        .list().forEach(v -> variables.putIfAbsent(
                                v.getVariableName(), v.getValue()));
            }
        } catch (RuntimeException ignored) {
            // History variables are best-effort for ABAC context.
        }
        List<? extends IdentityLinkInfo> links = safeLinks(() -> historyService
                .getHistoricIdentityLinksForTask(task.getId()));
        return build(tenant, "task", task.getId(), definitionKey,
                cmmn ? "cmmn" : "bpmn", task.getOwner(),
                task.getAssignee(), links,
                text(variables, "initiator", "srInitiator"), variables);
    }

    public ResourceContext forTask(String tenant, Task task, boolean cmmn) {
        Map<String, Object> variables = safeVariables(() -> cmmn
                ? cmmnTaskService.getVariables(task.getId())
                : taskService.getVariables(task.getId()));
        List<IdentityLink> links = cmmn
                ? cmmnTaskService.getIdentityLinksForTask(task.getId())
                : taskService.getIdentityLinksForTask(task.getId());
        String definitionKey = null;
        String initiator = text(variables, "initiator", "srInitiator");
        String owner = task.getOwner();
        ParentContext parent = null;
        if (task.getProcessInstanceId() != null) {
            ProcessInstance instance = runtimeService
                    .createProcessInstanceQuery()
                    .processInstanceId(task.getProcessInstanceId())
                    .singleResult();
            if (instance != null) {
                definitionKey = instance.getProcessDefinitionKey();
                if (initiator == null) {
                    initiator = instance.getStartUserId();
                }
                List<IdentityLink> processLinks = runtimeService
                        .getIdentityLinksForProcessInstance(instance.getId());
                links = merge(links, processLinks);
                Map<String, Object> parentVariables = safeVariables(
                        () -> runtimeService.getVariables(instance.getId()));
                parent = parentContext("process", instance.getId(),
                        processLinks, instance.getStartUserId(),
                        parentVariables);
            }
        }
        if (task.getScopeId() != null) {
            CaseInstance caseInstance = cmmnRuntimeService
                    .createCaseInstanceQuery()
                    .caseInstanceId(task.getScopeId()).singleResult();
            if (caseInstance != null) {
                definitionKey = caseInstance.getCaseDefinitionKey();
                if (initiator == null) {
                    initiator = caseInstance.getStartUserId();
                }
                List<IdentityLink> caseLinks = safeLinks(
                        () -> cmmnRuntimeService
                                .getIdentityLinksForCaseInstance(
                                        caseInstance.getId()));
                links = merge(links, caseLinks);
                Map<String, Object> parentVariables = safeVariables(
                        () -> cmmnRuntimeService.getVariables(
                                caseInstance.getId()));
                parent = parentContext("case", caseInstance.getId(),
                        caseLinks, caseInstance.getStartUserId(),
                        parentVariables);
            }
        }
        ResourceContext resource = build(tenant, "task", task.getId(),
                definitionKey, cmmn ? "cmmn" : "bpmn", owner,
                task.getAssignee(), links, initiator, variables);
        return parent == null ? resource : new ResourceContext(
                resource.resourceType(), resource.resourceId(),
                resource.definitionKey(), resource.owner(),
                resource.assignee(), resource.candidateUsers(),
                resource.candidateGroups(), resource.participants(),
                resource.watchers(), resource.initiator(),
                resource.variables(), resource.policyKeys(), parent);
    }

    public ResourceContext forProcess(String tenant,
                                      ProcessInstance instance) {
        Map<String, Object> variables = safeVariables(
                () -> runtimeService.getVariables(instance.getId()));
        String initiator = text(variables, "initiator", "srInitiator");
        if (initiator == null) {
            initiator = instance.getStartUserId();
        }
        return build(tenant, "process", instance.getId(),
                instance.getProcessDefinitionKey(), "bpmn",
                text(variables, "owner", "caseOwner"),
                text(variables, "assignee", "caseAssignee"),
                runtimeService.getIdentityLinksForProcessInstance(
                        instance.getId()),
                initiator, variables);
    }

    public ResourceContext forCase(String tenant, CaseInstance instance) {
        Map<String, Object> variables = safeVariables(
                () -> cmmnRuntimeService.getVariables(instance.getId()));
        String initiator = text(variables, "initiator", "srInitiator");
        if (initiator == null) {
            initiator = instance.getStartUserId();
        }
        return build(tenant, "case", instance.getId(),
                instance.getCaseDefinitionKey(), "cmmn",
                text(variables, "owner", "caseOwner"),
                text(variables, "assignee", "caseAssignee"),
                safeLinks(() -> cmmnRuntimeService
                        .getIdentityLinksForCaseInstance(instance.getId())),
                initiator, variables);
    }

    private ResourceContext build(String tenant, String type, String id,
                                  String definitionKey, String modelType,
                                  String owner, String assignee,
                                  List<? extends IdentityLinkInfo> links,
                                  String initiator,
                                  Map<String, Object> variables) {
        List<String> candidateUsers = new ArrayList<>();
        List<String> candidateGroups = new ArrayList<>();
        List<String> participants = new ArrayList<>();
        List<String> watchers = new ArrayList<>();
        for (IdentityLinkInfo link : links == null ? List.<IdentityLinkInfo>of()
                : links) {
            String user = link.getUserId();
            String group = link.getGroupId();
            switch (link.getType() == null ? "" : link.getType()) {
                case IdentityLinkType.CANDIDATE -> {
                    add(candidateUsers, user);
                    add(candidateGroups, group);
                }
                case IdentityLinkType.PARTICIPANT -> {
                    add(participants, user);
                    add(participants,
                            group == null ? null : "group:" + group);
                }
                case "watcher" -> {
                    add(watchers, user);
                    add(watchers, group == null ? null : "group:" + group);
                }
                case IdentityLinkType.STARTER -> {
                    if (initiator == null) {
                        initiator = user;
                    }
                }
                default -> {
                }
            }
        }
        addAll(participants, variables.get("participantUsers"));
        addAll(participants, variables.get("participants"));
        addAll(watchers, variables.get("watcherUsers"));
        addAll(watchers, variables.get("watchers"));
        if (owner == null) {
            owner = text(variables, "owner", "caseOwner");
        }
        Set<String> policyKeys = new LinkedHashSet<>();
        addAll(policyKeys, variables.get("securityPolicyKey"));
        addAll(policyKeys, variables.get("securityPolicyKeys"));
        policyKeys.addAll(definitionPolicyKeys(tenant, modelType,
                definitionKey));
        return new ResourceContext(type, id, definitionKey, owner, assignee,
                List.copyOf(candidateUsers), List.copyOf(candidateGroups),
                List.copyOf(participants), List.copyOf(watchers), initiator,
                variables, policyKeys);
    }

    /** Parent relations for validate-in-parent checks. */
    private ParentContext parentContext(String type, String id,
                                        List<? extends IdentityLinkInfo> links,
                                        String startUserId,
                                        Map<String, Object> variables) {
        List<String> candidateUsers = new ArrayList<>();
        List<String> candidateGroups = new ArrayList<>();
        List<String> participants = new ArrayList<>();
        List<String> watchers = new ArrayList<>();
        String initiator = text(variables, "initiator", "srInitiator");
        if (initiator == null) {
            initiator = startUserId;
        }
        for (IdentityLinkInfo link : links == null ? List.<IdentityLinkInfo>of()
                : links) {
            switch (link.getType() == null ? "" : link.getType()) {
                case IdentityLinkType.CANDIDATE -> {
                    add(candidateUsers, link.getUserId());
                    add(candidateGroups, link.getGroupId());
                }
                case IdentityLinkType.PARTICIPANT -> {
                    add(participants, link.getUserId());
                    add(participants, link.getGroupId() == null ? null
                            : "group:" + link.getGroupId());
                }
                case "watcher" -> {
                    add(watchers, link.getUserId());
                    add(watchers, link.getGroupId() == null ? null
                            : "group:" + link.getGroupId());
                }
                default -> {
                }
            }
        }
        addAll(participants, variables.get("participantUsers"));
        addAll(participants, variables.get("participants"));
        addAll(watchers, variables.get("watcherUsers"));
        addAll(watchers, variables.get("watchers"));
        return new ParentContext(type, id,
                text(variables, "owner", "caseOwner"),
                text(variables, "assignee", "caseAssignee"),
                List.copyOf(candidateUsers), List.copyOf(candidateGroups),
                List.copyOf(participants), List.copyOf(watchers),
                initiator);
    }

    private <T> List<T> safeLinks(
            java.util.function.Supplier<List<T>> supplier) {
        try {
            List<T> links = supplier.get();
            return links == null ? List.of() : links;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /**
     * True when any ABAC policy key could restrict rows of the
     * given model types in this tenant (definition-referenced or
     * variable-carried, open or historic). List fast paths that
     * page in the engine are only safe when this is false;
     * otherwise the exact per-row evaluation path runs.
     */
    public boolean hasAnyPolicyKeys(String tenant, String... modelTypes) {
        if (!variablePolicyKeysByOwner().isEmpty()
                || !historicVariablePolicyKeysByOwner().isEmpty()) {
            return true;
        }
        java.util.Set<String> types = java.util.Set.of(modelTypes);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (var entity : definitions
                .findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(
                        tenant)) {
            if (!types.contains(entity.getModelType())) {
                continue;
            }
            if (!seen.add(entity.getModelType() + ":"
                    + entity.getDefinitionKey())) {
                continue;
            }
            java.util.Set<String> keys = new LinkedHashSet<>();
            collect(keys, entity.getContentJson());
            collect(keys, entity.getXml());
            if (!keys.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Policy keys referenced by a definition (model content/XML). */
    public Set<String> policyKeysForDefinition(String tenant,
                                               String modelType,
                                               String definitionKey) {
        return definitionPolicyKeys(tenant, modelType, definitionKey);
    }

    /**
     * Variable-carried policy keys by owner id (task / process
     * instance / case scope), fetched with a constant number of
     * engine queries instead of getVariables per row. List paths use
     * this plus {@link #policyKeysForDefinition} to decide whether a
     * row needs the full ABAC resource built at all: rows with no
     * policy keys are unrestricted, rows with keys still get the
     * exact full-resource evaluation.
     */
    public Map<String, Set<String>> variablePolicyKeysByOwner() {
        Map<String, Set<String>> byOwner = new LinkedHashMap<>();
        for (String name : List.of("securityPolicyKey",
                "securityPolicyKeys")) {
            runtimeService.createVariableInstanceQuery()
                    .variableName(name).list()
                    .forEach(v -> {
                        addAll(byOwner.computeIfAbsent(
                                v.getTaskId(), k -> new LinkedHashSet<>()),
                                v.getValue());
                        addAll(byOwner.computeIfAbsent(
                                v.getProcessInstanceId(),
                                k -> new LinkedHashSet<>()), v.getValue());
                        addAll(byOwner.computeIfAbsent(
                                v.getScopeId(), k -> new LinkedHashSet<>()),
                                v.getValue());
                    });
            try {
                cmmnRuntimeService.createVariableInstanceQuery()
                        .variableName(name).list()
                        .forEach(v -> {
                            addAll(byOwner.computeIfAbsent(
                                    v.getTaskId(),
                                    k -> new LinkedHashSet<>()),
                                    v.getValue());
                            addAll(byOwner.computeIfAbsent(
                                    v.getScopeId(),
                                    k -> new LinkedHashSet<>()),
                                    v.getValue());
                        });
            } catch (RuntimeException ignored) {
                // CMMN variable query unavailable: definition keys
                // still apply; full-resource path unchanged elsewhere.
            }
        }
        byOwner.remove(null);
        return byOwner;
    }

    /** Historic counterpart for completed-task list filtering. */
    public Map<String, Set<String>> historicVariablePolicyKeysByOwner() {
        Map<String, Set<String>> byOwner = new LinkedHashMap<>();
        for (String name : List.of("securityPolicyKey",
                "securityPolicyKeys")) {
            historyService.createHistoricVariableInstanceQuery()
                    .variableName(name).list()
                    .forEach(v -> {
                        addAll(byOwner.computeIfAbsent(
                                v.getTaskId(), k -> new LinkedHashSet<>()),
                                v.getValue());
                        addAll(byOwner.computeIfAbsent(
                                v.getProcessInstanceId(),
                                k -> new LinkedHashSet<>()), v.getValue());
                    });
        }
        byOwner.remove(null);
        return byOwner;
    }

    private Set<String> definitionPolicyKeys(String tenant, String modelType,
                                             String definitionKey) {
        Set<String> keys = new LinkedHashSet<>();
        if (definitionKey == null) {
            return keys;
        }
        definitions.findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        tenant, modelType, definitionKey)
                .ifPresent(entity -> {
                    collect(keys, entity.getContentJson());
                    collect(keys, entity.getXml());
                });
        return keys;
    }

    private static void collect(Set<String> keys, String text) {
        if (text == null) {
            return;
        }
        Matcher matcher = POLICY_KEY.matcher(text);
        while (matcher.find()) {
            keys.add(matcher.group(1).trim());
        }
    }

    private static List<IdentityLink> merge(List<IdentityLink> a,
                                            List<IdentityLink> b) {
        List<IdentityLink> merged = new ArrayList<>(a == null ? List.of() : a);
        if (b != null) {
            merged.addAll(b);
        }
        return merged;
    }

    private static Map<String, Object> safeVariables(
            java.util.function.Supplier<Map<String, Object>> supplier) {
        try {
            Map<String, Object> variables = supplier.get();
            return variables == null ? Map.of()
                    : new LinkedHashMap<>(variables);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private static String text(Map<String, Object> variables,
                               String... names) {
        for (String name : names) {
            Object value = variables.get(name);
            if (value instanceof String text && !text.isBlank()) {
                return text.trim();
            }
        }
        return null;
    }

    private static void add(List<String> list, String value) {
        if (value != null && !value.isBlank() && !list.contains(value)) {
            list.add(value);
        }
    }

    private static void addAll(java.util.Collection<String> list,
                               Object value) {
        if (value instanceof Iterable<?> iterable) {
            iterable.forEach(item -> {
                if (item != null) {
                    addTo(list, String.valueOf(item));
                }
            });
        } else if (value instanceof String text && !text.isBlank()) {
            for (String part : text.split(",")) {
                addTo(list, part.trim());
            }
        }
    }

    private static void addTo(java.util.Collection<String> list,
                              String value) {
        if (value != null && !value.isBlank() && !list.contains(value)) {
            list.add(value);
        }
    }
}
