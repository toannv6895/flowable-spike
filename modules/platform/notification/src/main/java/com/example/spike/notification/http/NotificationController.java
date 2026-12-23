package com.example.spike.notification.http;

import java.util.List;

import com.example.spike.notification.api.ApprovalActionRequest;
import com.example.spike.notification.api.CreateApprovalLinkRequest;
import com.example.spike.notification.api.TestEmailRequest;
import com.example.spike.notification.application.ApprovalLinkService;
import com.example.spike.notification.application.NotificationAccessControl;
import com.example.spike.notification.application.NotificationService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Notification API: email queue inspection/test-send and approval links.
 * Queue and link creation use the identity headers the other modules use,
 * require a declared user (403 when missing, P0 DL-P0-11) and are
 * tenant-scoped; the approval link status/action endpoints are
 * public — the single-use token is the credential (also allow-listed in
 * spike.identity.oidc.public-paths for oidc mode).
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class NotificationController {

    private final NotificationService notificationService;
    private final ApprovalLinkService approvalLinkService;
    private final NotificationAccessControl accessControl;

    public NotificationController(NotificationService notificationService,
                                  ApprovalLinkService approvalLinkService,
                                  NotificationAccessControl accessControl) {
        this.notificationService = notificationService;
        this.approvalLinkService = approvalLinkService;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.EMAILS)
    public List<NotificationService.EmailView> listEmails(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String caseInstanceId,
            @RequestParam(required = false, defaultValue = "100") int limit) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDeclaredUser(identity);
        return notificationService.list(identity.effectiveTenant(), status,
                caseInstanceId, limit);
    }

    @PostMapping(ApiPaths.EMAILS_TEST)
    public NotificationService.EmailView testEmail(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody TestEmailRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDeclaredUser(identity);
        return NotificationService.view(notificationService.enqueue(
                identity.effectiveTenant(),
                request == null ? null : request.to(),
                request == null ? null : request.subject(),
                request == null ? null : request.body(),
                request == null ? null : request.variables(),
                NotificationService.SOURCE_API_TEST, null, null));
    }

    /** Manual retry of a QUEUED/FAILED queue row (tenant-scoped). */
    @PostMapping(ApiPaths.EMAIL_RETRY)
    public NotificationService.EmailView retryEmail(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDeclaredUser(identity);
        return NotificationService.view(notificationService.retry(
                identity.effectiveTenant(), id));
    }

    /** Creates a single-use approval link; token/url returned once. */
    @PostMapping(ApiPaths.APPROVAL_LINKS)
    public ApprovalLinkService.CreatedLink createApprovalLink(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody CreateApprovalLinkRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDeclaredUser(identity);
        return approvalLinkService.create(identity.effectiveTenant(),
                identity.userId(),
                request == null ? null : request.taskId(),
                request == null ? null : request.ttlMinutes(),
                request == null ? null : request.outcomeChoices());
    }

    /** Public: link state only, no task/case data. */
    @GetMapping(ApiPaths.APPROVAL_LINK)
    public ApprovalLinkService.LinkStatus approvalLinkStatus(
            @PathVariable String token) {
        return approvalLinkService.status(token);
    }

    /** Public: approve/reject once; used/expired is 410. */
    @PostMapping(ApiPaths.APPROVAL_LINK_ACTION)
    public ApprovalLinkService.ActionResult approvalLinkAction(
            @PathVariable String token,
            @RequestBody(required = false) ApprovalActionRequest request) {
        return approvalLinkService.act(token,
                request == null ? null : request.outcome());
    }
}
