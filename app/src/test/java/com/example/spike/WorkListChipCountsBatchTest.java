package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.work.application.WorkTaskService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Prod-blocker regression (2026-12-23): Work-list chip counts and
 * page enrichment are aggregate/batch queries. The counts must
 * keep the exact old semantics — For-me counted once even when a
 * task names the caller as candidate user AND candidate group,
 * blank tenant = default tenant, other tenants invisible, search
 * and assignee narrowing applied to counts and rows alike, and
 * outsider rows stay redacted.
 */
@SpringBootTest
class WorkListChipCountsBatchTest {

    @Autowired private WorkTaskService workTasks;
    @Autowired private TaskService taskService;

    private Task standalone(String tenant, String name, String assignee) {
        Task task = taskService.newTask();
        task.setName(name);
        task.setTenantId(tenant);
        task.setAssignee(assignee);
        taskService.saveTask(task);
        return task;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Integer> counts(Map<String, Object> view) {
        return (Map<String, Integer>) view.get("counts");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(
            Map<String, Object> view) {
        return (List<Map<String, Object>>) view.get("items");
    }

    @Test
    void chipCountsAndBatchRowsKeepExactSemantics() {
        String tenant = "worklist-perf-" + System.nanoTime();
        String tag = "wlperf" + System.nanoTime();
        // Assigned to me.
        standalone(tenant, tag + " mine-assigned", "olivia");
        // Unassigned pool: candidate user AND candidate group both
        // match me — must count once in For-me.
        Task both = standalone(tenant, tag + " pool-both", null);
        taskService.addCandidateUser(both.getId(), "olivia");
        taskService.addCandidateGroup(both.getId(), "approvers");
        // Unassigned pool via group only.
        Task groupOnly = standalone(tenant, tag + " pool-group", null);
        taskService.addCandidateGroup(groupOnly.getId(), "approvers");
        // Unassigned, someone else's pool.
        Task otherPool = standalone(tenant, tag + " pool-other", null);
        taskService.addCandidateGroup(otherPool.getId(), "auditors");
        // Assigned to a colleague (outsider row for me).
        standalone(tenant, tag + " colleague", "manager1");
        // Other tenant: invisible in rows and counts.
        Task foreign = standalone(tenant + "-other", tag + " foreign",
                null);
        taskService.addCandidateGroup(foreign.getId(), "approvers");
        // Completed in my tenant.
        Task done = standalone(tenant, tag + " done", "olivia");
        taskService.complete(done.getId());

        Set<String> groups = Set.of("approvers");
        Map<String, Object> view = workTasks.tasks(tenant, null,
                "open", "olivia", groups, 0, 20, tag, null, null);
        assertThat(counts(view))
                .containsEntry("open", 5)
                .containsEntry("unassigned", 3)
                .containsEntry("mine", 3)
                .containsEntry("forMe", 3)
                .containsEntry("completed", 1)
                .containsEntry("all", 6);
        assertThat(view.get("total")).isEqualTo(5);
        assertThat(items(view)).hasSize(5);

        // Candidate lists come from the batch link query, sorted.
        Map<String, Object> bothRow = items(view).stream()
                .filter(row -> both.getId().equals(row.get("taskId")))
                .findFirst().orElseThrow();
        assertThat(bothRow.get("candidateUsers"))
                .isEqualTo(List.of("olivia"));
        assertThat(bothRow.get("candidateGroups"))
                .isEqualTo(List.of("approvers"));
        assertThat(bothRow.get("urgency")).isNotNull();

        // Colleague's assigned task: outsider redaction unchanged.
        Map<String, Object> colleagueRow = items(view).stream()
                .filter(row -> "manager1".equals(row.get("assignee"))
                        || row.get("assignee") == null
                        && String.valueOf(row.get("name"))
                                .contains("colleague"))
                .findFirst().orElseThrow();
        assertThat(colleagueRow.get("assignee")).isNull();
        assertThat(colleagueRow.get("candidateUsers"))
                .isEqualTo(List.of());

        // Search narrows counts; totalCounts stay unsearched.
        Map<String, Object> searched = workTasks.tasks(tenant, null,
                "open", "olivia", groups, 0, 20, "pool-both", null,
                null);
        assertThat(counts(searched))
                .containsEntry("open", 1)
                .containsEntry("mine", 1)
                .containsEntry("completed", 0);
        @SuppressWarnings("unchecked")
        Map<String, Integer> totals =
                (Map<String, Integer>) searched.get("totalCounts");
        assertThat(totals).containsEntry("open", 5)
                .containsEntry("mine", 3);

        // Assignee narrowing to someone else empties For-me;
        // narrowing to me leaves exactly my assigned matches.
        Map<String, Object> narrowedOther = workTasks.tasks(tenant,
                "manager1", "open", "olivia", groups, 0, 20, tag,
                null, null);
        assertThat(counts(narrowedOther))
                .containsEntry("open", 1)
                .containsEntry("mine", 0);
        Map<String, Object> narrowedMe = workTasks.tasks(tenant,
                "olivia", "open", "olivia", groups, 0, 20, tag,
                null, null);
        assertThat(counts(narrowedMe))
                .containsEntry("open", 1)
                .containsEntry("mine", 1)
                .containsEntry("completed", 1);

        // Completed filter: batch historic row with completedBy.
        Map<String, Object> completed = workTasks.tasks(tenant, null,
                "completed", "olivia", groups, 0, 20, tag, null,
                null);
        assertThat(completed.get("total")).isEqualTo(1);
        assertThat(items(completed).get(0).get("completedBy"))
                .isEqualTo("olivia");
        assertThat(items(completed).get(0).get("status"))
                .isEqualTo("completed");

        // Mine filter pages through the engine union as before.
        Map<String, Object> mine = workTasks.tasks(tenant, null,
                "mine", "olivia", groups, 0, 20, tag, null, null);
        assertThat(mine.get("total")).isEqualTo(3);
        assertThat(items(mine)).hasSize(3);
    }
}
