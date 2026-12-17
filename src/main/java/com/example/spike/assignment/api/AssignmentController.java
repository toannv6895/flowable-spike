package com.example.spike.assignment.api;

import java.util.LinkedHashSet;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentModels.OptionsView;
import com.example.spike.assignment.api.AssignmentModels.ResolveRequest;
import com.example.spike.assignment.api.AssignmentModels.ResolveView;
import com.example.spike.assignment.api.AssignmentModels.ValidateRequest;
import com.example.spike.assignment.api.AssignmentModels.ValidateView;
import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.assignment.domain.AssignmentDefaults;
import com.example.spike.assignment.domain.AssignmentException;
import com.example.spike.assignment.domain.ErrorCodes;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.org.domain.OrgDefaults;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Assignment API (contract with the frontend):
 * <ul>
 *   <li>POST /api/assignment/resolve {target, context, dryRun?} -&gt;
 *       {assignee, candidateUsers, candidateGroups, warnings, empty,
 *       auditId}; runtime resolve writes an audit row unless dryRun</li>
 *   <li>POST /api/assignment/preview — same, never audits (auditId null)</li>
 *   <li>POST /api/assignment/validate {targets:[...]} -&gt;
 *       {valid, problems:[{target, message, empty, severity}]}</li>
 *   <li>GET /api/assignment/options?type=&amp;q= -&gt;
 *       {items:[{type, key, label, source, memberCount, empty}]}
 *       (form/design assignment picker)</li>
 * </ul>
 * Tenant/identity headers as in the other modules; a declared identity
 * needs one of the assignment permissions (declared groups union canonical
 * membership), the empty system identity bypasses in dev mode.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class AssignmentController {

    private final AssignmentTargetService service;
    private final FormAccessControl accessControl;
    private final CanonicalMembershipService membership;

    public AssignmentController(AssignmentTargetService service,
                                FormAccessControl accessControl,
                                CanonicalMembershipService membership) {
        this.service = service;
        this.accessControl = accessControl;
        this.membership = membership;
    }

    @PostMapping(ApiPaths.RESOLVE)
    public ResolveView resolve(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS,
                    required = false) String tenantId,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) ResolveRequest request) {
        var identity = requireAccess(user, tenant, tenantId, groups);
        if (request == null || request.target() == null) {
            throw AssignmentException.invalid("target is required");
        }
        return service.resolve(identity.effectiveTenant(), identity.userId(),
                request.target(), request.context(),
                Boolean.TRUE.equals(request.dryRun()));
    }

    @PostMapping(ApiPaths.PREVIEW)
    public ResolveView preview(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS,
                    required = false) String tenantId,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) ResolveRequest request) {
        var identity = requireAccess(user, tenant, tenantId, groups);
        if (request == null || request.target() == null) {
            throw AssignmentException.invalid("target is required");
        }
        return service.resolve(identity.effectiveTenant(), identity.userId(),
                request.target(), request.context(), true);
    }

    @PostMapping(ApiPaths.VALIDATE)
    public ValidateView validate(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS,
                    required = false) String tenantId,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) ValidateRequest request) {
        var identity = requireAccess(user, tenant, tenantId, groups);
        return service.validate(identity.effectiveTenant(),
                request == null ? null : request.targets());
    }

    @GetMapping(ApiPaths.OPTIONS)
    public OptionsView options(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String q,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS,
                    required = false) String tenantId,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, tenantId, groups);
        return new OptionsView(service.options(identity.effectiveTenant(), type, q));
    }

    private FormAccessControl.Identity requireAccess(String user, String tenant,
                                                     String tenantId, String groups) {
        String effectiveTenant = tenantId != null && !tenantId.isBlank()
                ? tenantId : tenant;
        var identity = accessControl.identity(user, effectiveTenant, groups);
        if (identity.isSystem()) {
            return identity;
        }
        Set<String> effective = new LinkedHashSet<>(identity.groups());
        effective.addAll(membership.authoritiesForUser(
                identity.effectiveTenant(), identity.userId()));
        if (effective.stream().noneMatch(AssignmentDefaults.PERMISSIONS::contains)) {
            throw AssignmentException.forbidden(ErrorCodes.FORBIDDEN,
                    "One of " + AssignmentDefaults.PERMISSIONS + " is required");
        }
        return identity;
    }
}
