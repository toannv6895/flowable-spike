package com.example.spike.work.api;

import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.serviceregistry.api.ApiHeaders;
import com.example.spike.work.application.SampleProcessService;
import com.example.spike.work.application.WorkTaskService;
import com.example.spike.work.domain.ErrorCodes;
import com.example.spike.work.domain.WorkException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Work API (contract with the frontend):
 * <ul>
 *   <li>GET /api/work/tasks[?assignee=...] -&gt; {items:[{taskId, name,
 *       assignee, createTime, dueDate, processInstanceId, formKey,
 *       sla:{state, completionDue, reactionDue, breached}|null}]},
 *       open tasks of the caller's tenant, oldest first</li>
 *   <li>POST /api/work/sample-process/deploy -&gt; idempotent deploy of the
 *       seeded {@code loanApprovalSample} process for the caller's tenant
 *       (also deployed at startup for the default tenant)</li>
 * </ul>
 * Identity headers stand in for OIDC, same as the other modules:
 * access-forms permission required, empty identity treated as system.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class WorkController {

    private final WorkTaskService taskService;
    private final SampleProcessService sampleProcessService;
    private final FormAccessControl accessControl;

    public WorkController(WorkTaskService taskService, SampleProcessService sampleProcessService,
                          FormAccessControl accessControl) {
        this.taskService = taskService;
        this.sampleProcessService = sampleProcessService;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.TASKS)
    public Map<String, Object> tasks(
            @RequestParam(required = false) String assignee,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.tasks(identity.effectiveTenant(), assignee);
    }

    @PostMapping(ApiPaths.SAMPLE_PROCESS_DEPLOY)
    public Map<String, Object> deploySampleProcess(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return sampleProcessService.deploySample(identity.effectiveTenant(), identity.userId());
    }

    private FormAccessControl.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!accessControl.hasAccessForms(identity)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "Permission " + FormDefaults.PERMISSION_ACCESS_FORMS + " is required");
        }
        return identity;
    }
}
