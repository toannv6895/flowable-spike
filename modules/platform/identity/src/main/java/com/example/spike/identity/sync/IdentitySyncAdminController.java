package com.example.spike.identity.sync;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.admin.IdentityAdminService;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.LocalConfigDirectoryProvider;
import com.example.spike.org.api.OrgProfileSync;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Admin sync status/manual run/audit plus the generic event trigger.
 * The event endpoint only accelerates the pull sync (payload is not
 * trusted); it authenticates with a shared token from secret://.
 */
@RestController
@RequestMapping("/api/identity")
public class IdentitySyncAdminController {
    private final IdentitySyncEngine engine;
    private final IdentityAdminService admin;
    private final DirectoryProperties properties;
    private final IdentitySyncRunRepository runs;
    private final IdentitySyncStateRepository states;
    private final CanonicalGroupRepository groupDefs;
    private final GroupMemberRepository members;
    private final OrgProfileSync profiles;
    private final SecretResolver secrets;

    public IdentitySyncAdminController(IdentitySyncEngine engine,
                                       IdentityAdminService admin,
                                       DirectoryProperties properties,
                                       IdentitySyncRunRepository runs,
                                       IdentitySyncStateRepository states,
                                       CanonicalGroupRepository groupDefs,
                                       GroupMemberRepository members,
                                       OrgProfileSync profiles,
                                       SecretResolver secrets) {
        this.engine = engine;
        this.admin = admin;
        this.properties = properties;
        this.runs = runs;
        this.states = states;
        this.groupDefs = groupDefs;
        this.members = members;
        this.profiles = profiles;
        this.secrets = secrets;
    }

    @GetMapping("/admin/sync")
    public Map<String, Object> status(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        admin.requireAdmin(parse(groups));
        String effective = LocalConfigDirectoryProvider.effective(
                tenant == null || tenant.isBlank() ? properties.getTenantId() : tenant);
        String source = engine.directoryTypeFor(effective);
        var state = states.findByTenantIdAndSource(effective, source).orElse(null);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("enabled", properties.getSync().isEnabled());
        view.put("source", source);
        view.put("tenantId", effective);
        view.put("running", engine.isRunning(effective, source));
        view.put("lastRun", runs.findFirstByTenantIdOrderByIdDesc(effective)
                .map(IdentitySyncAdminController::runView).orElse(null));
        view.put("lastSuccessfulAt", state == null
                || state.getLastSuccessfulAt() == null ? null
                : state.getLastSuccessfulAt().toString());
        view.put("watermark", state == null ? null : state.getWatermark());
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("users", profiles.profilesOrdered(effective)
                .stream().filter(p -> p.active()).count());
        counts.put("groups", groupDefs.countByTenantIdAndKindAndActiveTrue(
                effective, CanonicalGroup.KIND_GROUP));
        counts.put("roles", groupDefs.countByTenantIdAndKindAndActiveTrue(
                effective, CanonicalGroup.KIND_ROLE));
        counts.put("members", members.countByTenantId(effective));
        view.put("counts", counts);
        return view;
    }

    @PostMapping("/admin/sync/run")
    public Map<String, Object> run(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        admin.requireAdmin(parse(groups));
        String mode = body == null ? null : String.valueOf(body.getOrDefault("mode", ""));
        boolean force = body != null && Boolean.TRUE.equals(body.get("force"));
        String effective = LocalConfigDirectoryProvider.effective(
                tenant == null || tenant.isBlank() ? properties.getTenantId() : tenant);
        return runView(engine.runTenant(effective,
                IdentitySyncEngine.TRIGGER_MANUAL,
                IdentitySyncEngine.MODE_FULL.equals(mode)
                        ? IdentitySyncEngine.MODE_FULL
                        : IdentitySyncEngine.MODE_INCREMENTAL, force));
    }

    @GetMapping("/admin/sync/runs")
    public List<Map<String, Object>> runs(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        admin.requireAdmin(parse(groups));
        String effective = LocalConfigDirectoryProvider.effective(
                tenant == null || tenant.isBlank() ? properties.getTenantId() : tenant);
        return runs.findTop20ByTenantIdOrderByIdDesc(effective).stream()
                .map(IdentitySyncAdminController::runView).toList();
    }

    /**
     * Generic IdP event/webhook trigger: authenticated by the shared
     * token in X-Sync-Token (secret:// configured), body ignored except
     * an optional mode. Triggers an incremental pull; cron remains the
     * correctness floor when events are lost.
     */
    @PostMapping("/sync/event")
    public Map<String, Object> event(
            @RequestHeader(value = "X-Sync-Token", required = false) String token,
            @RequestBody(required = false) Map<String, Object> body) {
        String ref = properties.getSync().getEventTokenRef();
        if (ref == null || ref.isBlank() || !ref.startsWith("secret://")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Sync event trigger is not configured");
        }
        String expected = secrets.resolve(
                SecretContext.operator(SecretContext.Purpose.OPERATOR),
                ref);
        if (token == null || expected == null || !constantTimeEquals(expected, token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Invalid sync event token");
        }
        return runView(engine.run(IdentitySyncEngine.TRIGGER_EVENT,
                IdentitySyncEngine.MODE_INCREMENTAL, false));
    }

    static Map<String, Object> runView(IdentitySyncRun run) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", run.getId());
        view.put("source", run.getSource());
        view.put("trigger", run.getTriggerType());
        view.put("mode", run.getMode());
        view.put("status", run.getStatus());
        view.put("startedAt", run.getStartedAt() == null ? null
                : run.getStartedAt().toString());
        view.put("finishedAt", run.getFinishedAt() == null ? null
                : run.getFinishedAt().toString());
        view.put("usersSeen", run.getUsersSeen());
        view.put("groupsSeen", run.getGroupsSeen());
        view.put("membersSeen", run.getMembersSeen());
        view.put("upserted", run.getUpserted());
        view.put("tombstoned", run.getTombstoned());
        view.put("deprovisioned", run.getDeprovisioned());
        view.put("warnings", run.getWarnings() == null ? List.of()
                : Arrays.asList(run.getWarnings().split("\n")));
        view.put("error", run.getError());
        return view;
    }

    private Set<String> parse(String groups) {
        return HeaderIdentity.parseGroups(groups,
                HeaderIdentity.Policy.LEGACY_DEDUPE);
    }

    private boolean constantTimeEquals(String a, String b) {
        int diff = a.length() ^ b.length();
        for (int i = 0; i < Math.min(a.length(), b.length()); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }
}
