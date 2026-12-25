package com.example.spike.work.http;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.form.api.FormDefaults;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.work.api.ApiPaths;
import com.example.spike.work.api.ErrorCodes;
import com.example.spike.work.api.WorkException;
import com.example.spike.work.application.RecordApprovalWorkService;

/**
 * Duyệt bản ghi từ Work: chi tiết đơn gắn với việc, quyết định
 * duyệt/từ chối/huỷ, và đồng bộ thủ công hàng đợi duyệt của tenant.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class RecordApprovalWorkController {

    private final RecordApprovalWorkService approvals;
    private final HeaderAccessService accessControl;

    public RecordApprovalWorkController(
            RecordApprovalWorkService approvals,
            HeaderAccessService accessControl) {
        this.approvals = approvals;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.TASK_APPROVAL)
    public Map<String, Object> approval(@PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        Map<String, Object> view = approvals.approvalView(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), taskId);
        if (view == null) {
            throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                    "Việc này không gắn với bản ghi chờ duyệt");
        }
        return view;
    }

    /** Thân quyết định tuỳ chọn: lý do + khoá idempotency. */
    public record DecisionRequest(String note,
                                  String idempotencyKey) {
    }

    @PostMapping(ApiPaths.TASK_APPROVAL_DECISION)
    public Map<String, Object> decide(@PathVariable String taskId,
            @PathVariable String decision,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) DecisionRequest request) {
        var identity = requireAccess(user, tenant, groups);
        return approvals.decide(identity.effectiveTenant(),
                identity.userId(), identity.groups(), taskId,
                decision, request == null ? null : request.note(),
                request == null ? null : request.idempotencyKey());
    }

    @PostMapping(ApiPaths.RECORD_APPROVAL_SYNC)
    public Map<String, Object> sync(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        return approvals.syncTenant(identity.effectiveTenant(), true);
    }

    private HeaderAccessService.Identity requireAccess(String user,
            String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.userId() == null || identity.userId().isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 401,
                    "A user identity is required");
        }
        if (!accessControl.hasAccessForms(identity)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    FormDefaults.FORBIDDEN_MESSAGE);
        }
        return identity;
    }
}
