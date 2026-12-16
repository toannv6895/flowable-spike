package com.example.spike.identity.api;

import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.IdentityService;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityDefaults;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Identity directory API for the user/group picker (contract with the
 * frontend): GET /api/identity/users -&gt; {items:[{id, label, email?,
 * groups, tenantId}]}, GET /api/identity/groups -&gt; {items:[{id, label,
 * tenantId}]}, scoped to the caller's tenant only.
 * STAND-IN backed by spike.identity.* configuration/seed, waiting for OIDC;
 * same header identity + access-forms permission semantics as the Form API.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class IdentityController {

    private final IdentityService identityService;
    private final FormAccessControl accessControl;
    private final IdentityProperties properties;

    public IdentityController(IdentityService identityService,
                              FormAccessControl accessControl,
                              IdentityProperties properties) {
        this.identityService = identityService;
        this.accessControl = accessControl;
        this.properties = properties;
    }

    /**
     * Caller's effective identity: {mode, userId, tenantId, groups}.
     * In oidc mode the values come from the validated JWT claims (the
     * bridge filter overwrites the headers); in dev-header mode from
     * the stand-in headers (null userId = dev/system caller).
     */
    @GetMapping(ApiPaths.ME)
    public Map<String, Object> me(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("mode", properties.isOidcMode()
                ? IdentityProperties.MODE_OIDC
                : IdentityProperties.MODE_DEV_HEADER);
        body.put("userId", identity.userId());
        body.put("tenantId", identity.effectiveTenant());
        body.put("groups", identity.groups().stream()
                .filter(g -> !IdentityDefaults.NO_GROUPS_SENTINEL.equals(g))
                .sorted().toList());
        return body;
    }

    @GetMapping(ApiPaths.USERS)
    public Map<String, Object> users(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return identityService.users(identity.effectiveTenant());
    }

    @GetMapping(ApiPaths.GROUPS)
    public Map<String, Object> groups(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return identityService.groups(identity.effectiveTenant());
    }

    private FormAccessControl.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!accessControl.hasAccessForms(identity)) {
            throw new IdentityException(ErrorCodes.FORBIDDEN, 403,
                    "Permission " + IdentityDefaults.PERMISSION_ACCESS_FORMS + " is required");
        }
        return identity;
    }
}
