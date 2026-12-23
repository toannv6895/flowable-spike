package com.example.spike.work.application;

import java.time.Instant;

import com.example.spike.form.api.TaskHistoryPort;
import com.example.spike.work.infrastructure.persistence.WorkTaskHistoryEntity;
import com.example.spike.work.infrastructure.persistence.WorkTaskHistoryRepository;
import org.springframework.stereotype.Component;

/**
 * Adapter for form's {@link TaskHistoryPort}: writes the subtask
 * completion history row. Deliberately NO transaction annotation:
 * the save joins the caller's submit transaction exactly as the
 * repository call it replaces, and failures around the save are
 * swallowed here so history never fails the mutation (a transaction
 * of its own would mark the submit rollback-only on error).
 */
@Component
public class TaskHistoryAdapter implements TaskHistoryPort {

    private final WorkTaskHistoryRepository taskHistory;

    public TaskHistoryAdapter(WorkTaskHistoryRepository taskHistory) {
        this.taskHistory = taskHistory;
    }

    @Override
    public void recordSubtaskCompleted(String taskId, String tenantId,
                                       String actor, String name) {
        try {
            taskHistory.save(new WorkTaskHistoryEntity(taskId, tenantId,
                    TaskHistoryPort.USER_TASK_COMPLETED, actor, name,
                    Instant.now()));
        } catch (RuntimeException ignored) {
            // History never fails the mutation.
        }
    }
}
