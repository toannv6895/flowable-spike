package com.example.spike.assignment.application;

import java.util.Map;

import com.example.spike.assignment.api.AuthorityEnforcement;
import com.example.spike.engineshared.api.AuthorityPort;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link AuthorityPort} (step 7c,
 * cluster C): the assignment file that references the port.
 * Pure delegation to {@link AuthorityEnforcement} with tenant,
 * live task, completer and submitted variables verbatim — no
 * catch, no ordering change, no transaction annotation of its
 * own; denial and the enforced-check audit stay exactly as
 * before.
 */
@Component
public class AuthorityPortAdapter implements AuthorityPort {

    private final AuthorityEnforcement authorityEnforcement;

    public AuthorityPortAdapter(AuthorityEnforcement authorityEnforcement) {
        this.authorityEnforcement = authorityEnforcement;
    }

    @Override
    public void enforceComplete(String tenantId, Task task, boolean cmmn,
                                String completer,
                                Map<String, Object> submittedVariables) {
        authorityEnforcement.enforceComplete(tenantId, task, cmmn,
                completer, submittedVariables);
    }
}
