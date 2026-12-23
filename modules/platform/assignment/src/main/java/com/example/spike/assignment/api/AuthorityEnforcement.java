package com.example.spike.assignment.api;

import java.util.Map;

import org.flowable.task.api.Task;

/**
 * Authority enforcement on task completion (step 6c, DL-6-9):
 * inert unless the task opts in; denial is a 403 with the stable
 * assignment error code, and every enforced check is audited.
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (form, notification, modeling).
 */
public interface AuthorityEnforcement {

    void enforceComplete(String tenantId, Task task, boolean cmmn,
                         String completer,
                         Map<String, Object> submittedVariables);
}
