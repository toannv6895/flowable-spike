package com.example.spike.work.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.application.FormTaskService;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.work.domain.WorkDefaults;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;

/**
 * Work inbox: open BPMN + CMMN tasks of the caller's tenant (blank Flowable
 * tenant reads as the default tenant, matching the Form module), oldest
 * first. Each row carries the attached form key (form:reference or
 * flowable:formKey, null when none) and the task-scope SLA instance summary
 * ({state, completionDue, reactionDue, breached}) or null when the task has
 * no SLA. {@code breached} is true when the SLA recorded a breach or an
 * ACTIVE instance is already past its completion due date.
 */
@Service
public class WorkTaskService {

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final FormTaskService formTaskService;
    private final SlaInstanceRepository slaInstanceRepository;

    public WorkTaskService(TaskService taskService, CmmnTaskService cmmnTaskService,
                           FormTaskService formTaskService,
                           SlaInstanceRepository slaInstanceRepository) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.formTaskService = formTaskService;
        this.slaInstanceRepository = slaInstanceRepository;
    }

    public Map<String, Object> tasks(String tenantId, String assignee) {
        String tenant = effectiveTenant(tenantId);
        Map<String, Task> byId = new LinkedHashMap<>();
        taskService.createTaskQuery().list().forEach(t -> byId.put(t.getId(), t));
        cmmnTaskService.createTaskQuery().list().forEach(t -> byId.putIfAbsent(t.getId(), t));
        List<Task> tasks = new ArrayList<>(byId.values());
        tasks.removeIf(t -> !tenant.equals(effectiveTenant(t.getTenantId())));
        if (assignee != null && !assignee.isBlank()) {
            tasks.removeIf(t -> !assignee.equals(t.getAssignee()));
        }
        tasks.sort(Comparator.<Task, Date>comparing(Task::getCreateTime,
                Comparator.nullsLast(Comparator.naturalOrder())));
        List<Map<String, Object>> items = tasks.stream().map(this::toView).toList();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        return view;
    }

    private Map<String, Object> toView(Task task) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", task.getId());
        item.put("name", task.getName());
        item.put("assignee", task.getAssignee());
        item.put("createTime", iso(task.getCreateTime()));
        item.put("dueDate", iso(task.getDueDate()));
        item.put("processInstanceId", task.getProcessInstanceId());
        item.put("formKey", formTaskService.formKeyFor(task));
        item.put("sla", slaView(task));
        return item;
    }

    private Map<String, Object> slaView(Task task) {
        SlaInstanceEntity instance = slaInstanceRepository
                .findFirstByTaskIdOrderByIdDesc(task.getId())
                .or(() -> slaInstanceRepository
                        .findFirstByScopeTypeAndScopeIdOrderByIdDesc(ScopeTypes.TASK, task.getId()))
                .orElse(null);
        if (instance == null) {
            return null;
        }
        boolean breached = instance.isCompletionBreached() || instance.isReactionBreached()
                || InstanceStates.ACTIVE.equals(instance.getState())
                        && instance.getCompletionDue() != null
                        && Instant.now().isAfter(instance.getCompletionDue());
        Map<String, Object> sla = new LinkedHashMap<>();
        sla.put("state", instance.getState());
        sla.put("completionDue", iso(instance.getCompletionDue()));
        sla.put("reactionDue", iso(instance.getReactionDue()));
        sla.put("breached", breached);
        return sla;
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
