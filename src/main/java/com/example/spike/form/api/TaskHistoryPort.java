package com.example.spike.form.api;

/**
 * Driven port (step 4): form records subtask completion history
 * without depending on work. Only the owning module (form) and the
 * adapter module (work) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist. Recording is
 * best-effort inside the caller's submit transaction: the adapter
 * joins that transaction (no transaction of its own) and swallows
 * failures around the save, so history never fails the mutation —
 * losing the history row on error is the pre-existing behaviour.
 */
public interface TaskHistoryPort {

    String USER_TASK_COMPLETED = "USER_TASK_COMPLETED";

    void recordSubtaskCompleted(String taskId, String tenantId, String actor,
                                String name);
}
