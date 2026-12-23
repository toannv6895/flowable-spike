package com.example.spike.work.application;

import java.util.Map;
import java.util.Set;

import com.example.spike.page.api.WorkDatasourcePort;
import org.springframework.stereotype.Component;

/**
 * Adapter for page's {@link WorkDatasourcePort}: delegates with the
 * exact parameters page used before step 4. No transaction
 * annotation of its own; tenant/user/groups normalisation stays
 * inside the work services.
 */
@Component
public class WorkDatasourceAdapter implements WorkDatasourcePort {

    private final WorkTaskService workTaskService;
    private final WorkInstanceService workInstanceService;

    public WorkDatasourceAdapter(WorkTaskService workTaskService,
                                 WorkInstanceService workInstanceService) {
        this.workTaskService = workTaskService;
        this.workInstanceService = workInstanceService;
    }

    @Override
    public Map<String, Object> tasks(String tenantId, String userId,
                                     Set<String> groups) {
        return workTaskService.tasks(tenantId, null, false, userId, groups);
    }

    @Override
    public Map<String, Object> caseInstances(String tenantId) {
        return workInstanceService.caseInstances(tenantId);
    }

    @Override
    public Map<String, Object> processInstances(String tenantId) {
        return workInstanceService.processInstances(tenantId);
    }
}
