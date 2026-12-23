package com.example.spike.hub.application;

import java.util.LinkedHashSet;
import java.util.Set;

import com.example.spike.identity.api.CanonicalMembership;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Component;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.SecurityPolicies;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Permission resolution for the scoped audit-trail, derived from the
 * scope (Enterprise semantics):
 *
 * <ul>
 *   <li>cmmn/bpmn: the case/process instance must belong to the
 *       caller's tenant (other tenant or unknown scope = 404), and
 *       the caller must hold {@code case.audittrail.view} /
 *       {@code process.audittrail.view} under the instance's security
 *       policy matrix (ABAC). No policy on the instance = unrestricted
 *       within the tenant, same convention as Work detail
 *       {@code permissions[]}. A completed instance is resolved via
 *       history; its policy can no longer be evaluated, so tenant +
 *       access-forms is enough (audit outlives the instance).</li>
 *   <li>task: the task must belong to the caller's tenant.</li>
 *   <li>conversation/user/user-account and custom scopes: tenant
 *       admin/hub only (admin, access-hub, access-identity-admin);
 *       a scope that only exists in another tenant answers 404.</li>
 *   <li>System identity (no headers) and admin/access-hub bypass the
 *       instance matrix, matching the other audit endpoints.</li>
 * </ul>
 */
@Component
public class ScopedAuditAccess {

    public static final Set<String> ADMIN_PERMISSIONS = Set.of("admin",
            "access-hub", "access-identity-admin");

    public static class ScopeNotFoundException extends RuntimeException {
        public ScopeNotFoundException(String scopeType, String scopeId) {
            super("Audit scope " + scopeType + "/" + scopeId
                    + " not found");
        }
    }

    public static class ScopeForbiddenException extends RuntimeException {
        public ScopeForbiddenException(String message) {
            super(message);
        }
    }

    private final AuditTrailReader audit;
    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnHistoryService cmmnHistoryService;
    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final AbacAccess abacResources;
    private final SecurityPolicies securityPolicies;
    private final CanonicalMembership membership;

    public ScopedAuditAccess(AuditTrailReader audit,
                             RuntimeService runtimeService,
                             HistoryService historyService,
                             CmmnRuntimeService cmmnRuntimeService,
                             CmmnHistoryService cmmnHistoryService,
                             TaskService taskService,
                             CmmnTaskService cmmnTaskService,
                             AbacAccess abacResources,
                             SecurityPolicies securityPolicies,
                             CanonicalMembership membership) {
        this.audit = audit;
        this.runtimeService = runtimeService;
        this.historyService = historyService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.abacResources = abacResources;
        this.securityPolicies = securityPolicies;
        this.membership = membership;
    }

    /** Throws 404/403 equivalents when the caller may not read. */
    public void requireRead(HeaderAccessService.Identity identity,
                            String scopeType, String scopeId) {
        String tenant = identity.effectiveTenant();
        String scope = scopeType.trim().toLowerCase();
        switch (scope) {
            case AuditDefaults.SCOPE_CMMN ->
                    requireCase(identity, tenant, scopeId);
            case AuditDefaults.SCOPE_BPMN ->
                    requireProcess(identity, tenant, scopeId);
            case AuditDefaults.SCOPE_TASK ->
                    requireTask(identity, tenant, scopeId);
            default -> requireAdminScope(identity, tenant, scope, scopeId);
        }
    }

    /**
     * Writing into a built-in engine scope (cmmn/bpmn/task): the
     * instance must exist in the caller's tenant (or its audit
     * outlive it, same orphan rule as reads) — otherwise the entry
     * would be an orphan no reader could ever reach, so 404 like
     * GET. Custom scopes are created by writing, so they are not
     * checked here.
     */
    public void requireExistingEngineScope(
            HeaderAccessService.Identity identity,
            String scopeType, String scopeId) {
        String scope = scopeType.trim().toLowerCase();
        switch (scope) {
            case AuditDefaults.SCOPE_CMMN, AuditDefaults.SCOPE_BPMN,
                    AuditDefaults.SCOPE_TASK ->
                    requireRead(identity, scope, scopeId);
            default -> {
                // Custom/conversation/user scope: first write
                // creates it (Enterprise custom-scope semantics).
            }
        }
    }

    /** Writing business audit via REST: tenant admin/hub or system. */
    public void requireWrite(HeaderAccessService.Identity identity) {
        if (isAdmin(identity)) {
            return;
        }
        throw new ScopeForbiddenException(
                "Permission admin/access-hub/access-identity-admin"
                        + " required to write scoped audit");
    }

    public boolean isAdmin(HeaderAccessService.Identity identity) {
        // No empty-identity system bypass on audit reads/writes.
        return identity.groups().stream()
                .anyMatch(ADMIN_PERMISSIONS::contains);
    }

    private void requireCase(HeaderAccessService.Identity identity,
                             String tenant, String scopeId) {
        CaseInstance instance = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(scopeId)
                .singleResult();
        if (instance != null) {
            if (!tenant.equals(effectiveTenant(instance.getTenantId()))) {
                throw new ScopeNotFoundException(
                        AuditDefaults.SCOPE_CMMN, scopeId);
            }
            if (isAdmin(identity)) {
                return;
            }
            var resource = abacResources.forCase(tenant, instance);
            if (!securityPolicies.allowsPermission(tenant,
                    identity.userId(), effectiveGroups(identity),
                    resource.policyKeys(), "case.audittrail.view",
                    resource)) {
                throw new ScopeForbiddenException(
                        "Permission case.audittrail.view required");
            }
            return;
        }
        var historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .caseInstanceId(scopeId).singleResult();
        if (historic != null) {
            if (!tenant.equals(effectiveTenant(historic.getTenantId()))) {
                throw new ScopeNotFoundException(
                        AuditDefaults.SCOPE_CMMN, scopeId);
            }
            return;
        }
        requireOrphanScope(tenant, AuditDefaults.SCOPE_CMMN, scopeId);
    }

    private void requireProcess(HeaderAccessService.Identity identity,
                                String tenant, String scopeId) {
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery()
                .processInstanceId(scopeId).singleResult();
        if (instance != null) {
            if (!tenant.equals(effectiveTenant(instance.getTenantId()))) {
                throw new ScopeNotFoundException(
                        AuditDefaults.SCOPE_BPMN, scopeId);
            }
            if (isAdmin(identity)) {
                return;
            }
            var resource = abacResources.forProcess(tenant, instance);
            if (!securityPolicies.allowsPermission(tenant,
                    identity.userId(), effectiveGroups(identity),
                    resource.policyKeys(), "process.audittrail.view",
                    resource)) {
                throw new ScopeForbiddenException(
                        "Permission process.audittrail.view required");
            }
            return;
        }
        var historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(scopeId).singleResult();
        if (historic != null) {
            if (!tenant.equals(effectiveTenant(historic.getTenantId()))) {
                throw new ScopeNotFoundException(
                        AuditDefaults.SCOPE_BPMN, scopeId);
            }
            return;
        }
        requireOrphanScope(tenant, AuditDefaults.SCOPE_BPMN, scopeId);
    }

    private void requireTask(HeaderAccessService.Identity identity,
                             String tenant, String scopeId) {
        var task = taskService.createTaskQuery().taskId(scopeId)
                .singleResult();
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(scopeId)
                    .singleResult();
        }
        if (task != null) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) {
                throw new ScopeNotFoundException(
                        AuditDefaults.SCOPE_TASK, scopeId);
            }
            return;
        }
        // Completed task: its trail outlives it (same rule as
        // case/process history above).
        var historic = historyService.createHistoricTaskInstanceQuery()
                .taskId(scopeId).singleResult();
        if (historic == null) {
            historic = cmmnHistoryService
                    .createHistoricTaskInstanceQuery().taskId(scopeId)
                    .singleResult();
        }
        if (historic != null) {
            if (!tenant.equals(effectiveTenant(historic.getTenantId()))) {
                throw new ScopeNotFoundException(
                        AuditDefaults.SCOPE_TASK, scopeId);
            }
            return;
        }
        requireOrphanScope(tenant, AuditDefaults.SCOPE_TASK, scopeId);
    }

    private void requireAdminScope(HeaderAccessService.Identity identity,
                                   String tenant, String scope,
                                   String scopeId) {
        // A scope that only exists in another tenant is 404, never a
        // permission leak; an empty custom scope is readable by admin.
        if (!audit.scopedExistsInTenant(tenant, scope, scopeId)
                && audit.scopedExistsAnyTenant(scope, scopeId)) {
            throw new ScopeNotFoundException(scope, scopeId);
        }
        if (!isAdmin(identity)) {
            throw new ScopeForbiddenException(
                    "Permission admin/access-hub/access-identity-admin"
                            + " required for scope " + scope);
        }
    }

    /**
     * Instance gone (deleted/housekept) but audit remains: readable
     * in its own tenant, 404 everywhere else.
     */
    private void requireOrphanScope(String tenant, String scope,
                                    String scopeId) {
        if (!audit.scopedExistsInTenant(tenant, scope, scopeId)) {
            throw new ScopeNotFoundException(scope, scopeId);
        }
    }

    private Set<String> effectiveGroups(
            HeaderAccessService.Identity identity) {
        Set<String> effective = new LinkedHashSet<>(identity.groups());
        effective.addAll(membership.authoritiesForUser(
                identity.effectiveTenant(), identity.userId()));
        return effective;
    }

    private static String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? AuditDefaults.DEFAULT_TENANT : tenantId;
    }
}
