package com.example.spike.identity.environment;

import com.example.spike.identity.admin.IdentityAdminService;
import com.example.spike.identity.environment.EnvironmentRegistryService.Snapshot;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.web.api.HeaderIdentity;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Environment banner (public: which environment this host is) and
 * the admin registry API (identity admin, narrowed per
 * environment by {@code adminGroups} when set). The client secret
 * is write-only in {@link EnvironmentSettings}; no response here
 * ever contains it.
 */
@RestController
public class EnvironmentController {

    private final EnvironmentRegistryService registry;
    private final IdentityAdminService admin;

    public EnvironmentController(
            EnvironmentRegistryService registry,
            IdentityAdminService admin) {
        this.registry = registry;
        this.admin = admin;
    }

    @GetMapping("/api/identity/environment/current")
    public Map<String, Object> current(
            HttpServletRequest request) {
        Object attribute = request.getAttribute(
                EnvironmentRegistryService.REQUEST_ATTRIBUTE);
        if (attribute instanceof Snapshot env) {
            return registry.banner(Optional.of(env));
        }
        return registry.banner(registry.resolveHost(
                request.getHeader("Host")));
    }

    @GetMapping("/api/identity/admin/environments")
    public List<Map<String, Object>> list(
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups) {
        admin.requireAdmin(parse(groups));
        return registry.list(tenant);
    }

    @PutMapping("/api/identity/admin/environments/{envKey}")
    public Map<String, Object> save(
            @PathVariable String envKey,
            @RequestBody EnvironmentSettings settings,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups) {
        Set<String> callerGroups = parse(groups);
        admin.requireAdmin(callerGroups);
        return registry.save(tenant, envKey, settings, user,
                callerGroups);
    }

    @DeleteMapping("/api/identity/admin/environments/{envKey}")
    public Map<String, Object> delete(
            @PathVariable String envKey,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups) {
        Set<String> callerGroups = parse(groups);
        admin.requireAdmin(callerGroups);
        registry.delete(tenant, envKey, user, callerGroups);
        return Map.of("deleted", envKey);
    }

    @PostMapping(
            "/api/identity/admin/environments/{envKey}/test")
    public Map<String, Object> test(
            @PathVariable String envKey,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups) {
        Set<String> callerGroups = parse(groups);
        admin.requireAdmin(callerGroups);
        return registry.testConnection(tenant, envKey, user,
                callerGroups);
    }

    private Set<String> parse(String groups) {
        return HeaderIdentity.parseGroups(groups,
                HeaderIdentity.Policy.LEGACY_SET_OF);
    }
}
