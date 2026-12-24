package com.example.spike.identity.admin;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.web.api.HeaderIdentity;

/** Admin Identity/IdP settings API (admin group required). */
@RestController
@RequestMapping("/api/identity/admin/provider")
public class IdentityAdminController {
    private final IdentityAdminService service;
    private com.example.spike.identity.access.StepUpGuard stepUp;
    private IdentityProfileService profileService;

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setProfileService(IdentityProfileService profileService) {
        this.profileService = profileService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStepUp(com.example.spike.identity.access.StepUpGuard stepUp) {
        this.stepUp = stepUp;
    }

    public record DryRunRequest(IdentityProviderSettings settings,
            java.util.Map<String, Object> sampleClaims) {}

    public IdentityAdminController(IdentityAdminService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, Object> view(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        service.requireAdmin(parse(groups));
        return service.view(tenant);
    }

    /**
     * IdentityProfile read model: versioned tenant profile with
     * login/directory/resource clients separated and environment
     * bindings; no secret value or reference is returned.
     */
    @GetMapping("/profile")
    public Map<String, Object> profile(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        service.requireAdmin(parse(groups));
        if (profileService == null) {
            throw new com.example.spike.identity.domain
                    .IdentityException(
                            com.example.spike.identity.domain
                                    .ErrorCodes.FORBIDDEN, 503,
                            "Identity profile is unavailable");
        }
        return profileService.profile(tenant);
    }

    @PutMapping
    public Map<String, Object> saveDraft(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody IdentityProviderSettings settings) {
        service.requireAdmin(parse(groups));
        return service.saveDraft(tenant, user, settings);
    }

    @PostMapping("/test")
    public Map<String, Object> test(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody IdentityProviderSettings settings) {
        service.requireAdmin(parse(groups));
        return service.test(tenant, user, settings);
    }

    @PostMapping("/activate")
    public Map<String, Object> activate(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody IdentityProviderSettings settings,
            jakarta.servlet.http.HttpServletRequest request) {
        service.requireAdmin(parse(groups));
        if (stepUp != null) {
            try {
                stepUp.require(tenant, "identity-config", request);
            } catch (RuntimeException gate) {
                // R2: step-up rejection audits FAILURE exactly once
                // here (mirrors deploy R3); service rejections audit
                // in IdentityAdminService instead. Admin gate above
                // stays first and unaudited, as before.
                try {
                    service.auditActivateRejected(tenant, user,
                            gate.getMessage());
                } catch (RuntimeException auditFailure) {
                    gate.addSuppressed(auditFailure);
                }
                throw gate;
            }
        }
        return service.activate(tenant, user, settings);
    }

    /** Dry-run login / claim preview, no session, no config change. */
    @PostMapping("/dry-run")
    public Map<String, Object> dryRun(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody DryRunRequest body) {
        service.requireAdmin(parse(groups));
        return service.dryRun(tenant, body.settings(), body.sampleClaims());
    }

    /** Config diff candidate vs active/env. */
    @PostMapping("/diff")
    public Map<String, Object> diff(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody IdentityProviderSettings settings) {
        service.requireAdmin(parse(groups));
        return Map.of("changes", service.diff(tenant, settings));
    }

    @PostMapping("/rollback")
    public Map<String, Object> rollback(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            jakarta.servlet.http.HttpServletRequest request) {
        service.requireAdmin(parse(groups));
        // STEPUP R1: rolling the IdP config back (incl. to env) is
        // the same consequence class as activate, so it carries the
        // same MFA gate (action identity-rollback, aliased from
        // identity-config for older policies). Admin gate stays
        // first; a step-up rejection audits FAILURE exactly once.
        if (stepUp != null) {
            try {
                stepUp.require(tenant, "identity-rollback", request);
            } catch (RuntimeException gate) {
                try {
                    service.auditRollbackRejected(tenant, user,
                            gate.getMessage());
                } catch (RuntimeException auditFailure) {
                    gate.addSuppressed(auditFailure);
                }
                throw gate;
            }
        }
        return service.rollback(tenant, user);
    }

    @GetMapping("/audit")
    public List<Map<String, Object>> audit(
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        service.requireAdmin(parse(groups));
        return service.auditTrail(tenant);
    }

    private Set<String> parse(String groups) {
        return HeaderIdentity.parseGroups(groups,
                HeaderIdentity.Policy.LEGACY_SET_OF);
    }
}
