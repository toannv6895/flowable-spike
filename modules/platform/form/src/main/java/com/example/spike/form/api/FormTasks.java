package com.example.spike.form.api;

import java.util.Map;

import org.flowable.task.api.Task;

/**
 * Task form-key resolution and completion validation for work
 * (step 4 contract; only the methods that consumer uses — taskForm
 * and submit stay behind the form endpoints). Consumer modules are
 * allowlisted in ArchitectureRatchetTest (work).
 */
public interface FormTasks {

    /** Form key attached to a task, or null when it has no form. */
    String formKeyFor(Task task);

    /**
     * Validate a completion arriving through the work actions
     * endpoint: returns cleaned completion variables, or null when
     * the task has no form; throws 422 with problems when invalid.
     */
    Map<String, Object> validateCompletion(String tenantId, String taskId,
                                           String outcome,
                                           Map<String, Object> variables,
                                           String actor);
}
