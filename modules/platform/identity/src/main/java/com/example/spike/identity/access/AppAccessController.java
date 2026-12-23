package com.example.spike.identity.access;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.admin.IdentityAdminService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.web.api.HeaderIdentity;

/** Batch4 app access admin API (admin / access-identity-admin). */
@RestController
@RequestMapping("/api/identity/access")
public class AppAccessController {
    private final AppAccessService service;
    private final IdentityAdminService admin;
    private final SamlAdminService samlAdmin;
    private StepUpGuard stepUp;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStepUp(StepUpGuard stepUp) {
        this.stepUp = stepUp;
    }

    public AppAccessController(AppAccessService service,
            IdentityAdminService admin, SamlAdminService samlAdmin) {
        this.service = service; this.admin = admin;
        this.samlAdmin = samlAdmin;
    }

    public record SamlImportRequest(String preset, String metadataXml,
            Boolean apply) {}

    public record GroupRequest(String kind, String key, String displayName,
            String externalId, List<String> members,
            List<String> permissions) {}
    public record DeptRequest(String department, String orgUnitCode,
            Boolean enabled) {}
    public record PolicyRequest(String appKey, String strategy,
            String fallbackType, String fallbackRef,
            List<String> notifyTargets, Boolean notifyEnabled) {}
    public record DenyRequest(String kind, String value, String expiresAt,
            String reason) {}
    public record StepUpRequest(Boolean enabled, List<String> requiredAcr,
            List<String> requiredAmr, Long maxAuthAgeSeconds,
            List<String> actions, Double authorityThreshold) {}
    public record ScheduleRequest(Boolean enabled, Long intervalMinutes,
            String cron, String mode) {}
    public record AvailabilityRequest(Long id, String userId,
            String delegateUserId, String startsAt, String endsAt,
            String reason, Boolean autoDelegate, Boolean active) {}

    private void require(String groups) {
        admin.requireAdmin(HeaderIdentity.parseGroups(groups,
                HeaderIdentity.Policy.LEGACY_SET_OF));
    }

    @GetMapping("/groups")
    public Map<String, Object> groups(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestParam(required = false) String kind) {
        require(groups);
        return Map.of("items", service.listGroups(tenant, kind),
                "knownPermissions", AppAccessService.KNOWN_PERMISSIONS);
    }

    @PutMapping("/groups")
    public Map<String, Object> upsertGroup(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody GroupRequest body) {
        require(groups);
        return service.upsertGroup(tenant, body.kind(), body.key(),
                body.displayName(), body.externalId(), body.members(),
                body.permissions());
    }

    @DeleteMapping("/groups/{kind}/{key}")
    public Map<String, Object> deleteGroup(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable String kind, @PathVariable String key) {
        require(groups);
        return service.deleteGroup(tenant, kind, key);
    }

    @GetMapping("/department-mappings")
    public Map<String, Object> deptMappings(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        require(groups);
        return Map.of("items", service.deptMappings(tenant));
    }

    @PutMapping("/department-mappings")
    public Map<String, Object> upsertDept(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody DeptRequest body) {
        require(groups);
        return service.upsertDeptMapping(tenant, body.department(),
                body.orgUnitCode(), body.enabled());
    }

    @PostMapping("/department-mappings/apply")
    public Map<String, Object> applyDept(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        require(groups);
        return Map.of("usersApplied", service.applyDeptMappings(tenant));
    }

    @DeleteMapping("/department-mappings/{id}")
    public Map<String, Object> deleteDept(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id) {
        require(groups);
        service.deleteDeptMapping(tenant, id);
        return Map.of("deleted", true);
    }

    @GetMapping("/deprovision-policies")
    public Map<String, Object> policies(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        require(groups);
        return Map.of("items", service.listPolicies(tenant),
                "incidents", service.listIncidents(tenant));
    }

    @PutMapping("/deprovision-policies")
    public Map<String, Object> upsertPolicy(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody PolicyRequest body,
            jakarta.servlet.http.HttpServletRequest request) {
        require(groups);
        // STEPUP R1 same-class call-site: deprovision-policy was in
        // SENSITIVE_ACTIONS with no enforcement; gate it like the
        // other sensitive actions (admin first, exactly-one FAILURE
        // audit on rejection, fail-closed).
        if (stepUp != null) {
            try {
                stepUp.require(tenant, "deprovision-policy", request);
            } catch (RuntimeException gate) {
                try {
                    admin.auditDeprovisionPolicyRejected(tenant, user,
                            gate.getMessage());
                } catch (RuntimeException auditFailure) {
                    gate.addSuppressed(auditFailure);
                }
                throw gate;
            }
        }
        return service.upsertPolicy(tenant, body.appKey(), body.strategy(),
                body.fallbackType(), body.fallbackRef(), body.notifyTargets(),
                body.notifyEnabled());
    }

    @GetMapping("/denylist")
    public Map<String, Object> denylist(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        require(groups);
        return Map.of("items", service.listDenylist(tenant));
    }

    @PostMapping("/denylist")
    public Map<String, Object> deny(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody DenyRequest body) {
        require(groups);
        return service.deny(tenant, body.kind(), body.value(),
                body.expiresAt() == null || body.expiresAt().isBlank() ? null
                        : Instant.parse(body.expiresAt()), body.reason());
    }

    @DeleteMapping("/denylist/{id}")
    public Map<String, Object> removeDeny(
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id) {
        require(groups);
        service.removeDenylist(id);
        return Map.of("deleted", true);
    }

    @GetMapping("/step-up-policy")
    public Map<String, Object> stepUp(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        require(groups);
        return service.stepUpPolicy(tenant);
    }

    @PutMapping("/step-up-policy")
    public Map<String, Object> upsertStepUp(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody StepUpRequest body,
            jakarta.servlet.http.HttpServletRequest request) {
        // Admin gate first: a non-admin learns nothing about the
        // step-up state and writes no audit. Then validation (400)
        // inside the service, then — only if the PUT weakens an
        // enabled policy — fresh MFA against the current policy,
        // so a pwd-only admin cannot toggle the gate off itself.
        // A step-up rejection audits FAILURE exactly once and
        // stores nothing; strengthening / no-op / enabling from
        // disabled need no step-up (bootstrap). Dev-header/system
        // callers keep the break-glass bypass in StepUpGuard.
        require(groups);
        try {
            return service.upsertStepUpPolicyGuarded(tenant,
                    body.enabled(), body.requiredAcr(),
                    body.requiredAmr(), body.maxAuthAgeSeconds(),
                    body.actions(), body.authorityThreshold(),
                    () -> {
                        if (stepUp == null) {
                            throw new com.example.spike.identity.domain
                                    .IdentityException(
                                    com.example.spike.identity.domain
                                            .ErrorCodes.STEP_UP_REQUIRED,
                                    403, "MFA step-up required for "
                                            + StepUpGuard
                                                    .POLICY_CHANGE_ACTION
                                            + ": gate unavailable",
                                    "/api/identity/step-up?action="
                                            + StepUpGuard
                                                    .POLICY_CHANGE_ACTION);
                        }
                        stepUp.requireStepUpPolicyChange(tenant, request);
                    });
        } catch (com.example.spike.identity.domain.IdentityException gate) {
            if (!com.example.spike.identity.domain.ErrorCodes
                    .STEP_UP_REQUIRED.equals(gate.getErrorCode())) {
                throw gate;
            }
            try {
                admin.auditStepUpPolicyRejected(tenant, user,
                        gate.getMessage());
            } catch (RuntimeException auditFailure) {
                gate.addSuppressed(auditFailure);
            }
            throw gate;
        }
    }

    @GetMapping("/sync-schedule")
    public Map<String, Object> schedule(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        require(groups);
        return service.syncSchedule(tenant);
    }

    @PutMapping("/sync-schedule")
    public Map<String, Object> upsertSchedule(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody ScheduleRequest body) {
        require(groups);
        return service.upsertSyncSchedule(tenant, body.enabled(),
                body.intervalMinutes(), body.cron(), body.mode());
    }

    @GetMapping("/availability")
    public Map<String, Object> availability(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestParam(required = false) String userId) {
        require(groups);
        return Map.of("items", service.listAvailability(tenant, userId));
    }

    @PutMapping("/availability")
    public Map<String, Object> upsertAvailability(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody AvailabilityRequest body) {
        require(groups);
        return service.upsertAvailability(tenant, body.id(), body.userId(),
                body.delegateUserId(),
                body.startsAt() == null ? null : Instant.parse(body.startsAt()),
                body.endsAt() == null ? null : Instant.parse(body.endsAt()),
                body.reason(), body.autoDelegate(), body.active());
    }

    @DeleteMapping("/availability/{id}")
    public Map<String, Object> deleteAvailability(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id) {
        require(groups);
        service.deleteAvailability(tenant, id);
        return Map.of("deleted", true);
    }

    @GetMapping("/saml")
    public Map<String, Object> saml(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        require(groups);
        Map<String, Object> out = new java.util.LinkedHashMap<>(
                samlAdmin.imported(tenant));
        out.put("presets", samlAdmin.presets());
        return out;
    }

    @PostMapping("/saml/metadata/preview")
    public Map<String, Object> samlPreview(
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody SamlImportRequest body) {
        require(groups);
        Map<String, Object> parsed = samlAdmin.parseMetadata(body.metadataXml());
        parsed.remove("_pems");
        return parsed;
    }

    @PostMapping("/saml/metadata/import")
    public Map<String, Object> samlImport(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody SamlImportRequest body) {
        require(groups);
        return samlAdmin.importMetadata(tenant, body.preset(),
                body.metadataXml(), Boolean.TRUE.equals(body.apply()));
    }
}
