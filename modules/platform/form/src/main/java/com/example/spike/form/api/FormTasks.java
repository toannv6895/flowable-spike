package com.example.spike.form.api;

import java.util.Map;
import java.util.Set;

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
     * Variables bound by password components of the task's form
     * (empty when the task has no form): read surfaces mask these
     * even when the variable name carries no secret-looking keyword
     * (W2-FORMPAGE-RUNTIME11-PASSWORD).
     */
    Set<String> passwordVariables(String tenantId, Task task);

    /**
     * Validate a completion arriving through the work actions
     * endpoint: returns cleaned completion variables, or null when
     * the task has no form; throws 422 with problems when invalid.
     */
    Map<String, Object> validateCompletion(String tenantId, String taskId,
                                           String outcome,
                                           Map<String, Object> variables,
                                           String actor);

    /** As above, with the caller's groups for allowedGroups/outcome
     *  permissionGroups enforcement on the completion path. */
    default Map<String, Object> validateCompletion(String tenantId,
            String taskId, String outcome,
            Map<String, Object> variables, String actor,
            Set<String> groups) {
        return validateCompletion(tenantId, taskId, outcome, variables,
                actor);
    }
}
