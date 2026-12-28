package com.example.spike.governance.application;

import java.io.IOException;
import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.design.api.ModelTypes;
import com.example.spike.governance.api.GovernanceAccess;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovApprovalCommentEntity;
import com.example.spike.governance.infrastructure.persistence.GovApprovalCommentRepository;
import com.example.spike.governance.infrastructure.persistence.GovApprovalEntity;
import com.example.spike.governance.infrastructure.persistence.GovApprovalRepository;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovDesignerSeedEntity;
import com.example.spike.governance.infrastructure.persistence.GovDesignerSeedRepository;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.governance.infrastructure.persistence.GovPolicyRepository;
import com.example.spike.governance.infrastructure.persistence.GovRevisionEntity;
import com.example.spike.governance.infrastructure.persistence.GovRevisionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRoleEntity;
import com.example.spike.governance.infrastructure.persistence.GovRoleRepository;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.kernel.net.AddressScope;
import com.example.spike.secrets.api.SecretRefs;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.example.spike.audit.api.AuditTrail;

/**
 * Design governance [own-decision; concepts from public docs]:
 * unified revision diff for all 24 model types, deployment approval
 * (requester != approver), per-app custom roles, and the app policy
 * (approval on/off + git remote config). Revisions snapshot the
 * owning-module definition through AppPackageService, captured on
 * demand / approval submit / git commit / restore, and lazily when
 * history is read and the current snapshot changed — so diff always
 * compares real stored snapshots, never a re-render.
 */
@Service
public class GovernanceService implements GovernanceAccess {

    private final AppPackages packages;
    private final StructuralDiff differ;
    private final GovRevisionRepository revisions;
    private final GovPolicyRepository policies;
    private final GovApprovalRepository approvals;
    private final GovApprovalCommentRepository comments;
    private final GovRoleRepository roles;
    private final GovAssignmentRepository assignments;
    private final GovDesignerSeedRepository designerSeeds;
    private final AuditTrail audit;
    private final ObjectMapper mapper = new ObjectMapper();
    /**
     * Isolated capture transaction (setter-injected so unit tests
     * constructing the service directly keep working; Spring always
     * provides it in production).
     */
    private TransactionTemplate requiresNew;

    @Autowired
    void setTransactionManager(PlatformTransactionManager manager) {
        TransactionTemplate template = new TransactionTemplate(manager);
        template.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNew = template;
    }

    /**
     * Capture in its own transaction: a registry-only model makes
     * the owning module throw 404 across a transactional proxy,
     * which marks the participating transaction rollback-only.
     * Catching that inside the read transaction surfaced as
     * UnexpectedRollbackException (500) at commit instead of the
     * intended empty history, so the attempt must roll back alone.
     */
    private GovRevisionEntity captureIsolated(
            EngineAccess.Identity identity,
            AppPackages.ModelRef ref, String source) {
        if (requiresNew == null) {
            return captureIfChanged(identity, ref, source);
        }
        return requiresNew.execute(status ->
                captureIfChanged(identity, ref, source));
    }
    /**
     * Per-app bootstrap locks: two concurrent first-creates/imports
     * of the same app must produce exactly one owner assignment
     * (the unique constraint is the cross-node backstop).
     */
    private static final ConcurrentHashMap<String, Object>
            BOOTSTRAP_LOCKS = new ConcurrentHashMap<>();
    /** Governance bare-repo root; never a valid local git remote. */
    private final Path gitBaseDir;
    /**
     * Operator-configured root for local-path git remotes, or null
     * when local-path remotes are disabled (the default). A valid
     * local remote lives under {@code <allowed-dir>/<tenantId>/}.
     */
    private final Path gitRemoteAllowedDir;
    /** Operator allowlist of exact https remote hosts (host[:port]). */
    private final Set<String> gitRemoteAllowedHosts;
    /** Production profile: https needs an allowlisted host. */
    private final boolean productionProfile;
    /** Operator opt-in for local-path remotes in production. */
    private final boolean gitLocalRemoteAllowProd;
    /** DNS seam so egress checks are testable without real DNS. */
    private final GitHostResolver hostResolver;
    /** Clock seam for the git DNS pin TTL (tests script expiry). */
    private java.util.function.Supplier<Instant> gitClock =
            Instant::now;

    /** Test seam: script the pin clock. Package-private. */
    void gitClock(java.util.function.Supplier<Instant> clock) {
        this.gitClock = clock;
    }

    /** Current time on the pin clock. */
    Instant gitNow() {
        return gitClock.get();
    }

    /** Resolves a hostname to all its addresses (egress check). */
    @FunctionalInterface
    interface GitHostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
    /** Owner subject for apps nobody explicitly created. */
    private final String configuredLegacyOwner;

    /** A git remote that passed save/execute validation. */
    record ValidatedRemote(String remote, boolean https, String host,
                           int port) {
    }

    @Autowired
    public GovernanceService(AppPackages packages,
                             StructuralDiff differ,
                             GovRevisionRepository revisions,
                             GovPolicyRepository policies,
                             GovApprovalRepository approvals,
                             GovApprovalCommentRepository comments,
                             GovRoleRepository roles,
                             GovAssignmentRepository assignments,
                             GovDesignerSeedRepository designerSeeds,
                             AuditTrail audit,
                             Environment environment,
                             @Value("${spike.governance.git-dir:"
                                     + "${java.io.tmpdir}"
                                     + "/flowable-governance-git}")
                             String gitDir,
                             @Value("${spike.governance"
                                     + ".git-remote-allowed-dir:}")
                             String gitRemoteAllowedDir,
                             @Value("${spike.governance"
                                     + ".git-remote-allowed-hosts:}")
                             String gitRemoteAllowedHosts,
                             @Value("${spike.governance"
                                     + ".git-local-remote-allow-prod"
                                     + ":false}")
                             boolean gitLocalRemoteAllowProd,
                             @Value("${spike.governance"
                                     + ".legacy-app-owner:group:admin}")
                             String configuredLegacyOwner) {
        this(packages, differ, revisions, policies, approvals,
                comments, roles, assignments, designerSeeds, audit, gitDir,
                gitRemoteAllowedDir, gitRemoteAllowedHosts,
                isProductionProfile(environment),
                gitLocalRemoteAllowProd, InetAddress::getAllByName,
                configuredLegacyOwner);
    }

    /** Test/legacy constructor: dev profile, no https allowlist. */
    public GovernanceService(AppPackages packages,
                      StructuralDiff differ,
                      GovRevisionRepository revisions,
                      GovPolicyRepository policies,
                      GovApprovalRepository approvals,
                      GovApprovalCommentRepository comments,
                      GovRoleRepository roles,
                      GovAssignmentRepository assignments,
                      GovDesignerSeedRepository designerSeeds,
                      AuditTrail audit, String gitDir,
                      String gitRemoteAllowedDir) {
        this(packages, differ, revisions, policies, approvals,
                comments, roles, assignments, designerSeeds, audit, gitDir,
                gitRemoteAllowedDir, "", false, false,
                InetAddress::getAllByName, "group:admin");
    }

    /** Test constructor with explicit legacy owner. */
    public GovernanceService(AppPackages packages,
                      StructuralDiff differ,
                      GovRevisionRepository revisions,
                      GovPolicyRepository policies,
                      GovApprovalRepository approvals,
                      GovApprovalCommentRepository comments,
                      GovRoleRepository roles,
                      GovAssignmentRepository assignments,
                      GovDesignerSeedRepository designerSeeds,
                      AuditTrail audit, String gitDir,
                      String gitRemoteAllowedDir,
                      String configuredLegacyOwner) {
        this(packages, differ, revisions, policies, approvals,
                comments, roles, assignments, designerSeeds, audit, gitDir,
                gitRemoteAllowedDir, "", false, false,
                InetAddress::getAllByName, configuredLegacyOwner);
    }

    GovernanceService(AppPackages packages,
                      StructuralDiff differ,
                      GovRevisionRepository revisions,
                      GovPolicyRepository policies,
                      GovApprovalRepository approvals,
                      GovApprovalCommentRepository comments,
                      GovRoleRepository roles,
                      GovAssignmentRepository assignments,
                      GovDesignerSeedRepository designerSeeds,
                      AuditTrail audit, String gitDir,
                      String gitRemoteAllowedDir,
                      String gitRemoteAllowedHosts,
                      boolean productionProfile,
                      boolean gitLocalRemoteAllowProd,
                      GitHostResolver hostResolver,
                      String configuredLegacyOwner) {
        this.packages = packages;
        this.differ = differ;
        this.revisions = revisions;
        this.policies = policies;
        this.approvals = approvals;
        this.comments = comments;
        this.roles = roles;
        this.assignments = assignments;
        this.designerSeeds = designerSeeds;
        this.audit = audit;
        this.gitBaseDir = Path.of(gitDir).toAbsolutePath().normalize();
        // Empty allowed-dir disables local-path remotes entirely;
        // there is no shared tmp default (cross-tenant path guessing).
        this.gitRemoteAllowedDir = gitRemoteAllowedDir == null
                || gitRemoteAllowedDir.isBlank() ? null
                : Path.of(gitRemoteAllowedDir).toAbsolutePath()
                        .normalize();
        this.gitRemoteAllowedHosts = parseAllowedHosts(
                gitRemoteAllowedHosts);
        this.productionProfile = productionProfile;
        this.gitLocalRemoteAllowProd = gitLocalRemoteAllowProd;
        this.hostResolver = hostResolver;
        this.configuredLegacyOwner = configuredLegacyOwner;
    }

    /**
     * Production-grade deployment, mirroring identity's rule:
     * {@code prod}, or {@code postgres} without {@code dev}.
     * {@code prod} wins over {@code dev} (fail closed).
     */
    static boolean isProductionProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        boolean dev = environment.acceptsProfiles(Profiles.of("dev"))
                && !environment.acceptsProfiles(Profiles.of("prod"));
        return environment.acceptsProfiles(Profiles.of("prod"))
                || (environment.acceptsProfiles(
                        Profiles.of("postgres")) && !dev);
    }

    /**
     * Parse the operator https host allowlist: comma-separated
     * exact {@code host} or {@code host:port} entries (IPv6 in
     * brackets). A host-only entry matches the default https port
     * 443 only. Malformed entries fail startup, never silently
     * widen or drop.
     */
    static Set<String> parseAllowedHosts(String raw) {
        Set<String> hosts = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return hosts;
        }
        for (String entry : raw.split(",")) {
            String value = entry.trim().toLowerCase(Locale.ROOT);
            if (value.isEmpty()) {
                continue;
            }
            String host = value;
            int port = 443;
            if (value.startsWith("[")) {
                int close = value.indexOf(']');
                if (close < 0) {
                    throw new IllegalStateException(
                            "Invalid git remote allowed host entry");
                }
                host = value.substring(1, close);
                String rest = value.substring(close + 1);
                if (!rest.isEmpty()) {
                    if (!rest.startsWith(":")) {
                        throw new IllegalStateException(
                                "Invalid git remote allowed host "
                                        + "entry");
                    }
                    port = parsePort(rest.substring(1));
                }
            } else if (value.indexOf(':') >= 0) {
                int colon = value.lastIndexOf(':');
                host = value.substring(0, colon);
                port = parsePort(value.substring(colon + 1));
            }
            host = normalizeHost(host);
            if (host == null) {
                throw new IllegalStateException(
                        "Invalid git remote allowed host entry");
            }
            hosts.add(host + ":" + port);
        }
        return hosts;
    }

    private static int parsePort(String text) {
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw new NumberFormatException(text);
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalStateException(
                    "Invalid git remote allowed host port");
        }
    }

    // --- app-level permission ---

    /**
     * Effective app permissions (2026-12-23, fail-closed): app
     * permission comes only from an assignment or the global admin
     * group. An app with no assignment grants nothing to anyone
     * else — no legacy all-permissions default and no empty-groups
     * (dev-mode) bypass; the creator becomes owner through the
     * explicit {@link #bootstrapOwner} at create/import time, and
     * pre-existing unassigned apps are seeded by the legacy
     * reconciler. Admin in a role implies all five permissions.
     */
    public Set<String> appPermissions(
            EngineAccess.Identity identity,
            String workspaceKey, String appKey) {
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        if (identity.isAdmin()) {
            return new LinkedHashSet<>(GovernanceConstants.PERMISSIONS);
        }
        List<GovAssignmentEntity> appAssignments = assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant, workspace,
                        appKey);
        Map<String, GovRoleEntity> byKey = new LinkedHashMap<>();
        roles.findByTenantIdAndWorkspaceKeyAndAppKeyOrderByRoleKeyAsc(
                tenant, workspace, appKey)
                .forEach(r -> byKey.put(r.getRoleKey(), r));
        Set<String> granted = new LinkedHashSet<>();
        for (GovAssignmentEntity a : appAssignments) {
            boolean mine = ("user".equals(a.getSubjectType())
                    && a.getSubjectKey().equals(identity.effectiveUser()))
                    || ("group".equals(a.getSubjectType())
                    && identity.groups() != null
                    && identity.groups().contains(a.getSubjectKey()));
            GovRoleEntity role = byKey.get(a.getRoleKey());
            if (mine && role != null) {
                granted.addAll(splitCsv(role.getPermissions()));
            }
        }
        if (granted.contains(GovernanceConstants.ADMIN)) {
            granted.addAll(GovernanceConstants.PERMISSIONS);
        }
        return granted;
    }

    public void requireAppPermission(
            EngineAccess.Identity identity,
            String workspaceKey, String appKey, String permission) {
        if (!appPermissions(identity, workspaceKey, appKey)
                .contains(permission)) {
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "app-permission.denied",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.DENY, "permission=" + permission);
            throw new DesignException(GovernanceConstants.ERR_FORBIDDEN,
                    403, "App permission '" + permission
                    + "' is required for app '" + appKey + "'");
        }
    }

    /**
     * Non-auditing permission probe for list filtering: filtering
     * an app out of a list is not a denied access and must not
     * flood the audit trail with DENY rows. Direct access keeps
     * using {@link #requireAppPermission} (audited DENY).
     */
    public boolean hasAppPermission(
            EngineAccess.Identity identity,
            String workspaceKey, String appKey, String permission) {
        return appPermissions(identity, workspaceKey, appKey)
                .contains(permission);
    }

    /**
     * Explicit owner bootstrap at app create/import: if the app
     * has no assignment yet, the creator/importer becomes owner
     * (appAdmin role, all permissions) with an audit event.
     * Idempotent — an app that already has any assignment is left
     * untouched (no audit), so retries and overwrite-imports by a
     * permitted caller never escalate or reassign ownership.
     * Returns true when this call created the owner assignment.
     */
    @Transactional
    public boolean bootstrapOwner(
            EngineAccess.Identity identity,
            String workspaceKey, String appKey, String source) {
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        return ensureOwnerAssignment(tenant, workspace, appKey,
                "user", identity.effectiveUser(),
                identity.effectiveUser(),
                GovernanceConstants.AUDIT_BOOTSTRAP_OWNER,
                "source=" + source + " owner=user:"
                        + identity.effectiveUser());
    }

    /**
     * Legacy seed for a pre-existing app with no assignment
     * (reconciler): assigns the configured owner subject the
     * appAdmin role, audited as system. Idempotent like
     * {@link #bootstrapOwner}.
     */
    @Transactional
    public boolean seedLegacyOwner(String tenant, String workspaceKey,
                                   String appKey, String subjectType,
                                   String subjectKey) {
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        return ensureOwnerAssignment(tenant, workspace, appKey,
                subjectType, subjectKey, "system",
                GovernanceConstants.AUDIT_LEGACY_SEED,
                "owner=" + subjectType + ":" + subjectKey
                        + " reason=no-assignment");
    }

    /**
     * Seed designer/viewer assignments for a default-workspace
     * app (QA28-F-2, own-decision 2026-12-28): non-admin actors
     * with design/modeling/forms groups saw "0 ứng dụng" because
     * the seeded default app only had the group:admin owner.
     * Explicit, audited assignments — policy stays fail-closed:
     * access-modeling-write gets view+edit (never
     * deploy/approve/admin), access-design/access-modeling/
     * access-forms get view. Only the default workspace is
     * seeded; other workspaces keep assignment-only access.
     *
     * <p>Once-only (SEC-3): a gov_designer_seed marker row per
     * (tenant, workspace, app) is written in the same transaction
     * as the seed, so an admin deleting the seed roles/
     * assignments opts out durably — the boot backfill never
     * resurrects them. Apps seeded before the marker existed
     * (any seed assignment already present, even if an admin
     * already deleted part of the set) are adopted: marker
     * written, nothing topped up. Re-granting after opt-out is
     * an explicit admin saveRole/assignRole. Returns true when
     * this call created any assignment.
     */
    @Transactional
    public boolean seedDesignerAssignments(String tenant,
                                           String workspaceKey,
                                           String appKey) {
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        if (!GovernanceConstants.DEFAULT_WORKSPACE
                .equals(workspace)) {
            return false;
        }
        Object lock = BOOTSTRAP_LOCKS.computeIfAbsent(
                tenant + "|" + workspace + "|" + appKey,
                k -> new Object());
        synchronized (lock) {
            if (designerSeeds
                    .findByTenantIdAndWorkspaceKeyAndAppKey(
                            tenant, workspace, appKey)
                    .isPresent()) {
                return false;
            }
            boolean existingSeed = assignments
                    .findByTenantIdAndWorkspaceKeyAndAppKey(
                            tenant, workspace, appKey)
                    .stream().anyMatch(
                            GovernanceService::isSeedAssignment);
            if (existingSeed) {
                recordDesignerSeedMarker(tenant, workspace, appKey,
                        GovernanceConstants.SEED_SOURCE_ADOPTED);
                audit.record(tenant, AuditDefaults.GOVERNANCE,
                        GovernanceConstants.AUDIT_SEED_DESIGNER,
                        "system", "app", appKey,
                        AuditDefaults.SUCCESS,
                        "workspace=" + workspace + " source="
                                + GovernanceConstants
                                        .SEED_SOURCE_ADOPTED);
                return false;
            }
            boolean created = false;
            created |= ensureSeedRoleAssignment(tenant, workspace,
                    appKey, GovernanceConstants.ROLE_APP_DESIGNER,
                    GovernanceConstants.ROLE_APP_DESIGNER_NAME,
                    List.of(GovernanceConstants.VIEW,
                            GovernanceConstants.EDIT),
                    GovernanceConstants.SEED_DESIGNER_GROUP);
            for (String group : GovernanceConstants
                    .SEED_VIEWER_GROUPS) {
                created |= ensureSeedRoleAssignment(tenant,
                        workspace, appKey,
                        GovernanceConstants.ROLE_APP_VIEWER,
                        GovernanceConstants.ROLE_APP_VIEWER_NAME,
                        List.of(GovernanceConstants.VIEW), group);
            }
            recordDesignerSeedMarker(tenant, workspace, appKey,
                    GovernanceConstants.SEED_SOURCE_SEEDED);
            if (created) {
                audit.record(tenant, AuditDefaults.GOVERNANCE,
                        GovernanceConstants.AUDIT_SEED_DESIGNER,
                        "system", "app", appKey,
                        AuditDefaults.SUCCESS,
                        "workspace=" + workspace + " source="
                                + GovernanceConstants
                                        .SEED_SOURCE_SEEDED
                                + " designer=group:"
                                + GovernanceConstants
                                        .SEED_DESIGNER_GROUP
                                + " viewer=group:"
                                + String.join(",",
                                        GovernanceConstants
                                                .SEED_VIEWER_GROUPS));
            }
            return created;
        }
    }

    /** True for one of the four once-only seed assignments. */
    static boolean isSeedAssignment(GovAssignmentEntity a) {
        if (!"group".equals(a.getSubjectType())) {
            return false;
        }
        if (GovernanceConstants.ROLE_APP_DESIGNER
                .equals(a.getRoleKey())) {
            return GovernanceConstants.SEED_DESIGNER_GROUP
                    .equals(a.getSubjectKey());
        }
        if (GovernanceConstants.ROLE_APP_VIEWER
                .equals(a.getRoleKey())) {
            return GovernanceConstants.SEED_VIEWER_GROUPS
                    .contains(a.getSubjectKey());
        }
        return false;
    }

    private void recordDesignerSeedMarker(String tenant,
                                          String workspace,
                                          String appKey,
                                          String source) {
        GovDesignerSeedEntity marker = new GovDesignerSeedEntity();
        marker.setTenantId(tenant);
        marker.setWorkspaceKey(workspace);
        marker.setAppKey(appKey);
        marker.setSource(source);
        marker.setCreatedAt(Instant.now());
        // Unique (tenant, workspace, app): a cross-node race
        // loser rolls back with its seed assignments; the
        // winner's marker makes every later boot a no-op.
        designerSeeds.saveAndFlush(marker);
    }

    private boolean ensureSeedRoleAssignment(
            String tenant, String workspace, String appKey,
            String roleKey, String roleName,
            List<String> permissions, String group) {
        boolean exists = assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                        workspace, appKey)
                .stream().anyMatch(a -> roleKey.equals(a.getRoleKey())
                        && "group".equals(a.getSubjectType())
                        && group.equals(a.getSubjectKey()));
        if (exists) {
            return false;
        }
        GovRoleEntity role = roles
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                        tenant, workspace, appKey, roleKey)
                .orElseGet(GovRoleEntity::new);
        role.setTenantId(tenant);
        role.setWorkspaceKey(workspace);
        role.setAppKey(appKey);
        role.setRoleKey(roleKey);
        role.setName(roleName);
        role.setPermissions(String.join(",", permissions));
        if (role.getCreatedAt() == null) {
            role.setCreatedAt(Instant.now());
        }
        roles.save(role);
        GovAssignmentEntity assignment = new GovAssignmentEntity();
        assignment.setTenantId(tenant);
        assignment.setWorkspaceKey(workspace);
        assignment.setAppKey(appKey);
        assignment.setRoleKey(roleKey);
        assignment.setSubjectType("group");
        assignment.setSubjectKey(group);
        assignment.setCreatedAt(Instant.now());
        try {
            assignments.saveAndFlush(assignment);
        } catch (DataIntegrityViolationException duplicate) {
            return false;
        }
        return true;
    }

    /**
     * Bootstrap for an app nobody explicitly created (default-app
     * materialisation, QA security fix 2026-12-23): owner is the
     * configured legacy-app-owner subject (default group:admin),
     * audited as system with the caller's source — never the
     * first actor to register a model, which would hand ownership
     * of every unassigned app to whoever touches it first.
     * Misconfigured owner seeds nothing (fail-closed); the legacy
     * reconciler logs the misconfiguration at startup.
     */
    @Transactional
    public boolean bootstrapConfiguredOwner(String tenant,
                                            String workspaceKey,
                                            String appKey,
                                            String source) {
        String[] owner = GovernanceLegacyBackfill
                .parseOwner(configuredLegacyOwner);
        if (owner == null) {
            return false;
        }
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        return ensureOwnerAssignment(tenant, workspace, appKey,
                owner[0], owner[1], "system",
                GovernanceConstants.AUDIT_BOOTSTRAP_OWNER,
                "source=" + source + " owner=" + owner[0] + ":"
                        + owner[1]);
    }

    /** All apps (latest version) for the legacy reconciler. */
    public List<AppPackages.AppRef> appRefs() {
        return packages.listAppRefs();
    }

    /** True when the app already has at least one assignment. */
    public boolean hasAnyAssignment(String tenant, String workspaceKey,
                                    String appKey) {
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        return !assignments.findByTenantIdAndWorkspaceKeyAndAppKey(
                tenant, workspace, appKey).isEmpty();
    }

    private boolean ensureOwnerAssignment(
            String tenant, String workspace, String appKey,
            String subjectType, String subjectKey, String actor,
            String auditAction, String detailPrefix) {
        Object lock = BOOTSTRAP_LOCKS.computeIfAbsent(
                tenant + "|" + workspace + "|" + appKey,
                k -> new Object());
        synchronized (lock) {
            if (!assignments.findByTenantIdAndWorkspaceKeyAndAppKey(
                    tenant, workspace, appKey).isEmpty()) {
                return false;
            }
            GovRoleEntity admin = roles
                    .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                            tenant, workspace, appKey,
                            GovernanceConstants.ROLE_APP_ADMIN)
                    .orElseGet(GovRoleEntity::new);
            admin.setTenantId(tenant);
            admin.setWorkspaceKey(workspace);
            admin.setAppKey(appKey);
            admin.setRoleKey(GovernanceConstants.ROLE_APP_ADMIN);
            admin.setName(GovernanceConstants.ROLE_APP_ADMIN_NAME);
            admin.setPermissions(String.join(",",
                    GovernanceConstants.PERMISSIONS));
            if (admin.getCreatedAt() == null) {
                admin.setCreatedAt(Instant.now());
            }
            roles.save(admin);
            GovAssignmentEntity owner = new GovAssignmentEntity();
            owner.setTenantId(tenant);
            owner.setWorkspaceKey(workspace);
            owner.setAppKey(appKey);
            owner.setRoleKey(GovernanceConstants.ROLE_APP_ADMIN);
            owner.setSubjectType(subjectType);
            owner.setSubjectKey(subjectKey);
            owner.setCreatedAt(Instant.now());
            try {
                assignments.saveAndFlush(owner);
            } catch (DataIntegrityViolationException duplicate) {
                // Another node seeded the same app first (unique
                // constraint uq_gov_assignment): owner exists, this
                // call is a no-op, not an error.
                return false;
            }
            audit.record(tenant, AuditDefaults.GOVERNANCE, auditAction,
                    actor, "app", appKey, AuditDefaults.SUCCESS,
                    detailPrefix + " role="
                            + GovernanceConstants.ROLE_APP_ADMIN
                            + " workspace=" + workspace);
            return true;
        }
    }

    /**
     * Last-admin guard: deleting a role, or saving it without the
     * admin permission, must not remove the app's last admin
     * assignment (the app would fall back to unassigned and only
     * the legacy reconciler / a global admin could rescue it).
     * Applies to global admins too — assign another admin first.
     * Any future unassign endpoint must use this same guard.
     * {@code newPermissions} is null for delete.
     */
    private void requireNotLastAdmin(
            EngineAccess.Identity identity, String tenant,
            String workspace, String appKey, String roleKey,
            List<String> newPermissions, String auditAction) {
        if (newPermissions != null && newPermissions.contains(
                GovernanceConstants.ADMIN)) {
            return;
        }
        Map<String, GovRoleEntity> byKey = new LinkedHashMap<>();
        roles.findByTenantIdAndWorkspaceKeyAndAppKeyOrderByRoleKeyAsc(
                tenant, workspace, appKey)
                .forEach(r -> byKey.put(r.getRoleKey(), r));
        boolean adminViaThisRole = false;
        boolean adminViaOtherRole = false;
        for (GovAssignmentEntity a : assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                        workspace, appKey)) {
            GovRoleEntity role = byKey.get(a.getRoleKey());
            boolean grantsAdmin = role != null && splitCsv(
                    role.getPermissions()).contains(
                    GovernanceConstants.ADMIN);
            if (!grantsAdmin) {
                continue;
            }
            if (roleKey.equals(a.getRoleKey())) {
                adminViaThisRole = true;
            } else {
                adminViaOtherRole = true;
            }
        }
        if (adminViaThisRole && !adminViaOtherRole) {
            audit.record(tenant, AuditDefaults.GOVERNANCE, auditAction,
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.DENY,
                    "role=" + roleKey + " reason=last-admin");
            throw new DesignException(
                    GovernanceConstants.ERR_CONFLICT, 409,
                    "Role '" + roleKey + "' holds the last app admin"
                    + " assignment for app '" + appKey
                    + "'; assign another admin before removing it");
        }
    }

    @Override
    public void requireAppPermission(String tenant, String user,
                                     java.util.Set<String> groups,
                                     String workspaceKey,
                                     String appKey,
                                     String permission) {
        requireAppPermission(
                new EngineAccess.Identity(user, tenant,
                        groups),
                workspaceKey, appKey, permission);
    }

    // --- policy ---

    public Map<String, Object> policy(
            EngineAccess.Identity identity,
            String workspaceKey, String appKey) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        return policyView(policyRow(identity.effectiveTenant(), workspace,
                appKey), workspace, appKey);
    }

    @Transactional
    public Map<String, Object> savePolicy(
            EngineAccess.Identity identity,
            String workspaceKey, String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        GovPolicyEntity row = policies
                .findFirstByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                        workspace, appKey)
                .orElseGet(GovPolicyEntity::new);
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        if (body != null && body.has("approvalRequired")) {
            row.setApprovalRequired(
                    body.path("approvalRequired").asBoolean(false));
        }
        if (body != null && body.has("gitRemoteUrl")) {
            String remote = textOrNull(body, "gitRemoteUrl");
            row.setGitRemoteUrl(remote == null ? null
                    : validateRemoteUrl(remote, tenant).remote());
        }
        if (body != null && body.has("gitBranch")) {
            String branch = textOrNull(body, "gitBranch");
            row.setGitBranch(branch == null ? "main"
                    : validateBranch(branch));
        }
        if (body != null && body.has("gitSecretRef")) {
            row.setGitSecretRef(validateGitSecretRef(
                    textOrNull(body, "gitSecretRef")));
        }
        if (body != null && body.has("gitProvider")) {
            row.setGitProvider(validateGitProvider(
                    textOrNull(body, "gitProvider")));
        }
        if (body != null && body.has("gitBaseBranch")) {
            String base = textOrNull(body, "gitBaseBranch");
            row.setGitBaseBranch(base == null ? null
                    : validateBranch(base));
        }
        if (body != null && body.has("approverUsers")) {
            row.setApproverUsers(csvOrNull(body, "approverUsers"));
        }
        if (body != null && body.has("approverGroups")) {
            row.setApproverGroups(csvOrNull(body, "approverGroups"));
        }
        row.setUpdatedBy(identity.effectiveUser());
        row.setUpdatedAt(Instant.now());
        policies.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE, "policy.save",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS,
                "approvalRequired=" + row.getApprovalRequired()
                        + " gitRemote=" + (row.getGitRemoteUrl() != null));
        return policyView(row, workspace, appKey);
    }

    public boolean approvalRequired(String tenant, String workspaceKey,
                                    String appKey) {
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        return policyRow(tenant, workspace, appKey)
                .getApprovalRequired();
    }

    private GovPolicyEntity policyRow(String tenant, String workspace,
                                      String appKey) {
        return policies.findFirstByTenantIdAndWorkspaceKeyAndAppKey(
                tenant, workspace, appKey).orElseGet(() -> {
            GovPolicyEntity row = new GovPolicyEntity();
            row.setTenantId(tenant);
            row.setWorkspaceKey(workspace);
            row.setAppKey(appKey);
            row.setApprovalRequired(false);
            row.setGitBranch("main");
            return row;
        });
    }

    GovPolicyEntity policyEntity(String tenant, String workspace,
                                 String appKey) {
        return policyRow(tenant, workspace, appKey);
    }

    /** Persist the app git branch after a branch switch (audited). */
    @Transactional
    public void setGitBranch(String tenant, String workspace,
                             String appKey, String branch,
                             String actor) {
        validateBranch(branch);
        GovPolicyEntity row = policies
                .findFirstByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                        workspace, appKey)
                .orElseGet(() -> policyRow(tenant, workspace, appKey));
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        row.setGitBranch(branch);
        row.setUpdatedBy(actor);
        row.setUpdatedAt(Instant.now());
        policies.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE, "git.branch",
                actor, "app", appKey, AuditDefaults.SUCCESS,
                "branch=" + branch);
    }

    private Map<String, Object> policyView(GovPolicyEntity row,
                                           String workspace,
                                           String appKey) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("appKey", appKey);
        view.put("workspaceKey", workspace);
        view.put("approvalRequired", row.getApprovalRequired());
        view.put("gitRemoteUrl", redactRemoteUrl(
                row.getGitRemoteUrl()));
        view.put("gitBranch", row.getGitBranch() == null ? "main"
                : row.getGitBranch());
        // Only the reference is exposed, never a resolved value.
        view.put("gitSecretRef", row.getGitSecretRef());
        view.put("gitProvider", row.getGitProvider());
        view.put("gitBaseBranch", row.getGitBaseBranch() == null
                ? "main" : row.getGitBaseBranch());
        view.put("approverUsers", splitCsv(row.getApproverUsers()));
        view.put("approverGroups", splitCsv(row.getApproverGroups()));
        view.put("updatedBy", row.getUpdatedBy());
        return view;
    }

    /**
     * Validate a stored/requested git remote for {@code tenant}
     * (the policy owner, not the caller). Save and execute share
     * this exact rule set, so a policy saved under older rules is
     * re-checked before any git process spawns.
     */
    ValidatedRemote validateRemoteUrl(String url, String tenant) {
        return validateRemoteUrl(url, tenant, gitRemoteAllowedDir,
                gitBaseDir, productionProfile,
                gitLocalRemoteAllowProd);
    }

    /**
     * Git remote allowlist [own-decision, fail-closed]. Only two
     * transports exist: {@code https://} (host checked again for
     * egress at push/pull) and an absolute local path under
     * {@code <allowed-dir>/<tenantId>/} when the operator enabled
     * local remotes. {@code http/git/ssh/scp-like} are rejected
     * until credential injection and host-key policy are designed;
     * transport helpers ({@code scheme::}), {@code file://},
     * relative paths, leading-dash argument injection, whitespace,
     * userinfo, query/fragment (token carriers) are rejected.
     * Returns the canonical remote to hand to git: for a local
     * path the symlink-resolved path, never the raw string.
     */
    static ValidatedRemote validateRemoteUrl(String url,
                                             String tenant,
                                             Path allowedDir,
                                             Path gitBaseDir,
                                             boolean production,
                                             boolean localAllowProd) {
        if (url == null) {
            throw invalid("Invalid git remote");
        }
        String remote = url.trim();
        if (remote.isEmpty() || !remote.equals(url)
                || remote.startsWith("-")
                || remote.chars().anyMatch(
                        c -> c <= ' ' || c == 0x7f || c == '\\')) {
            throw invalid("Invalid git remote");
        }
        // Transport helpers execute a command (ext::sh -c ...).
        if (remote.matches("(?i)^[a-z][a-z0-9+.-]*::.*")) {
            throw invalid("git transport helpers (scheme::) are not "
                    + "allowed as a remote");
        }
        var scheme = java.util.regex.Pattern
                .compile("(?i)^([a-z][a-z0-9+.-]*)://.*")
                .matcher(remote);
        if (scheme.matches()) {
            String name = scheme.group(1).toLowerCase(Locale.ROOT);
            if (!"https".equals(name)) {
                throw invalid("git remote transport '" + name
                        + "' is not supported; only https remotes "
                        + "are allowed");
            }
            return validateHttpsRemote(remote);
        }
        // scp-like ssh remote: user@host:path.
        if (remote.matches("^[^/@:\\s]+@[^/:\\s]+:.*")
                || remote.contains("@")) {
            throw invalid("git remote transport 'ssh' is not "
                    + "supported; only https remotes are allowed");
        }
        return validateLocalRemote(remote, tenant, allowedDir,
                gitBaseDir, production, localAllowProd);
    }

    /** Strict https URI: no userinfo/query/fragment, real host. */
    private static ValidatedRemote validateHttpsRemote(String remote) {
        URI uri;
        try {
            uri = new URI(remote);
        } catch (URISyntaxException e) {
            throw invalid("Invalid git remote URL");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null
                || uri.getPath() == null || uri.getPath().isBlank()
                || "/".equals(uri.getPath())) {
            throw invalid("git remote URL must not embed credentials "
                    + "or a query; use gitSecretRef secret:// "
                    + "instead");
        }
        String host = uri.getHost();
        if (host == null) {
            // URI refuses hosts it cannot parse (dash-leading,
            // percent, underscore, bad IPv6/zone): fail closed
            // instead of letting git/curl parse differently.
            throw invalid("Invalid git remote host");
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            throw invalid("Invalid git remote port");
        }
        String normalized = normalizeHost(host);
        if (normalized == null) {
            throw invalid("Invalid git remote host");
        }
        // Canonical remote handed to git: normalized host
        // (lowercase punycode, no trailing dot, bracketed IPv6)
        // so the URL hostname, the DNS pin entry, the TLS
        // SNI/certificate name and the askpass prompt binding
        // are byte-identical. A trailing-dot or uppercase host
        // would otherwise miss the pin entry or bounce through
        // a redirect git is configured never to follow.
        String authority = normalized.contains(":")
                ? "[" + normalized + "]" : normalized;
        String canonical = "https://" + authority
                + (port < 0 ? "" : ":" + port)
                + uri.getRawPath();
        return new ValidatedRemote(canonical, true, normalized,
                port < 0 ? 443 : port);
    }

    /**
     * Lowercase, strip one trailing dot, IDN to punycode, reject
     * dash-leading/empty labels and numeric-literal spellings that
     * do not parse as an IP (resolvers disagree on those). Returns
     * null when the host is not a usable DNS name or IP literal.
     */
    static String normalizeHost(String host) {
        if (host == null || host.isBlank() || host.startsWith("-")
                || host.startsWith(".") || host.contains("..")
                || host.contains("%") || host.contains("_")) {
            return null;
        }
        String value = host.toLowerCase(Locale.ROOT);
        if (value.endsWith(".")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            return null;
        }
        if (value.indexOf(':') >= 0) {
            // IPv6 literal (brackets already stripped by URI).
            return AddressScope.parseLiteral(value).isPresent()
                    ? value : null;
        }
        if (AddressScope.isNumericLiteralCandidate(value)) {
            return AddressScope.parseLiteral(value).isPresent()
                    ? value : null;
        }
        try {
            String ascii = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES);
            for (String label : ascii.split("\\.", -1)) {
                if (label.isEmpty() || label.length() > 63
                        || label.startsWith("-")
                        || label.endsWith("-")) {
                    return null;
                }
            }
            return ascii.length() > 253 ? null : ascii;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Egress check + DNS pin for an https remote, run at
     * push/pull (DNS changes after save). The host resolves
     * exactly once; every answer is classified with the kernel
     * vocabulary: metadata/link-local are blocked even for
     * allowlisted hosts, any non-public address needs an exact
     * operator allowlist entry, and in production every https
     * host needs one (checked before resolution, so a host
     * outside the allowlist is refused before DNS and before
     * any secret resolves). The validated addresses freeze in
     * a single-use {@link GitDnsPin} the git runner hands to
     * libcurl as {@code http.curloptResolve}, so the git
     * subprocess connects only to a checked address and never
     * re-resolves — DNS rebinding between check and connect
     * has no second answer to land on. An IP-literal host
     * resolves nothing and pins nothing.
     */
    GitDnsPin pinHttpsEgress(ValidatedRemote remote) {
        String host = remote.host();
        boolean allowlisted = gitRemoteAllowedHosts.contains(
                host + ":" + remote.port());
        if (AddressScope.isMetadataHostname(host)) {
            throw invalid("git remote host is not allowed");
        }
        if (productionProfile && !allowlisted) {
            throw invalid("git remote host is not in the operator "
                    + "allowlist (spike.governance"
                    + ".git-remote-allowed-hosts)");
        }
        var literal = AddressScope.parseLiteral(host);
        if (literal.isPresent()) {
            checkScopes(List.of(
                    AddressScope.classify(literal.get())),
                    allowlisted);
            return GitDnsPin.literal(host, remote.port(),
                    gitNow());
        }
        InetAddress[] addresses;
        try {
            addresses = hostResolver.resolve(host);
        } catch (UnknownHostException e) {
            throw invalid("git remote host does not resolve");
        }
        if (addresses == null || addresses.length == 0) {
            throw invalid("git remote host does not resolve");
        }
        List<AddressScope.Scope> scopes = new ArrayList<>();
        for (InetAddress address : addresses) {
            scopes.add(AddressScope.classify(address));
        }
        checkScopes(scopes, allowlisted);
        try {
            return GitDnsPin.of(host, remote.port(),
                    List.of(addresses), gitNow());
        } catch (IllegalStateException e) {
            throw invalid(e.getMessage());
        }
    }

    /** Scope policy shared by literal and resolved answers. */
    private static void checkScopes(
            List<AddressScope.Scope> scopes,
            boolean allowlisted) {
        for (AddressScope.Scope scope : scopes) {
            if (scope.isAlwaysBlocked()) {
                throw invalid("git remote host is not allowed");
            }
            if (!scope.isPublic() && !allowlisted) {
                throw invalid("git remote host resolves to a "
                        + "non-public address and is not in the "
                        + "operator allowlist");
            }
        }
    }

    /**
     * Validation-only egress check (pull-request provider: the
     * git host itself is never connected to, the API host is
     * pinned separately by the egress transport). Push/pull
     * must use {@link #pinHttpsEgress} and hand the pin to the
     * git runner; discarding a pin anywhere a connection to
     * the git host follows reopens the rebinding window.
     */
    void checkHttpsEgress(ValidatedRemote remote) {
        pinHttpsEgress(remote);
    }

    private static ValidatedRemote validateLocalRemote(
            String remote, String tenant, Path allowedDir,
            Path gitBaseDir, boolean production,
            boolean localAllowProd) {
        Path path = Path.of(remote);
        if (!path.isAbsolute()) {
            throw invalid("Local git remote must be an absolute path "
                    + "under the allowed remote directory");
        }
        if (allowedDir == null) {
            throw invalid("Local-path git remotes are disabled; "
                    + "the operator must set spike.governance"
                    + ".git-remote-allowed-dir to enable them");
        }
        if (production && !localAllowProd) {
            throw invalid("Local-path git remotes are disabled in "
                    + "production unless the operator sets "
                    + "spike.governance"
                    + ".git-local-remote-allow-prod=true");
        }
        if (tenant == null || tenant.isBlank()
                || tenant.contains("/") || tenant.contains("\\")
                || tenant.equals(".") || tenant.equals("..")) {
            throw invalid("Local git remote has no tenant scope");
        }
        // The allowed dir itself must not be a pre-planted symlink:
        // resolving through it would make the containment check
        // self-referential.
        Path allowed = allowedDir.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(allowed)) {
            throw invalid("Local git remote directory is not "
                    + "allowed");
        }
        Path tenantDir = allowed.resolve(tenant).normalize();
        if (!tenantDir.startsWith(allowed)
                || Files.isSymbolicLink(tenantDir)) {
            throw invalid("Local git remote must be under the "
                    + "tenant remote directory");
        }
        Path base = resolveExistingAncestor(
                gitBaseDir.toAbsolutePath().normalize());
        Path resolved = resolveExistingAncestor(path.normalize());
        Path tenantResolved = resolveExistingAncestor(tenantDir);
        if (!resolved.startsWith(tenantResolved)
                || resolved.equals(tenantResolved)
                || resolved.startsWith(base)) {
            throw invalid("Local git remote must be under the "
                    + "tenant remote directory");
        }
        // Hand git the resolved path, not the raw string, so a
        // symlink swapped after validation cannot redirect it
        // (the remaining race is on the final components only).
        return new ValidatedRemote(resolved.toString(), false,
                null, 0);
    }

    /**
     * Resolve symlinks of the deepest existing ancestor so a symlink
     * inside the allowed directory cannot point outside it; the
     * not-yet-existing remainder is appended lexically.
     */
    private static Path resolveExistingAncestor(Path path) {
        Path ancestor = path;
        java.util.Deque<Path> remainder = new java.util.ArrayDeque<>();
        while (ancestor != null && !Files.exists(ancestor)) {
            remainder.push(ancestor.getFileName());
            ancestor = ancestor.getParent();
        }
        if (ancestor == null) {
            return path;
        }
        try {
            Path resolved = ancestor.toRealPath();
            while (!remainder.isEmpty()) {
                resolved = resolved.resolve(remainder.pop());
            }
            return resolved.normalize();
        } catch (IOException e) {
            return path;
        }
    }

    /**
     * {@code gitSecretRef} grammar, one parser
     * ({@link SecretRefs}): {@code secret://tenant/<name>}
     * (tenant store) or {@code secret://<name>} (operator
     * binding, no dot — a stored legacy ref with a dot now
     * fails closed at execute instead of being silently
     * reinterpreted). Direct backend references
     * ({@code env/}, {@code vault/}, {@code aws/},
     * {@code azure/}) are never accepted from a tenant-authored
     * policy. Resolution happens only through the bound secret
     * port under the allowlist conditions of design §4.2.
     */
    static String validateGitSecretRef(String ref) {
        return validateSecretRef(ref, "gitSecretRef");
    }

    /** Same secret-reference grammar for every governance field. */
    static String validateSecretRef(String ref, String field) {
        if (ref == null) {
            return null;
        }
        if (SecretRefs.tenantStoreName(ref) == null
                && SecretRefs.tenantName(ref) == null) {
            throw invalid(field + " must be "
                    + "secret://tenant/<name> or "
                    + "secret://<name>; plaintext credentials "
                    + "and direct env/store paths are never "
                    + "stored");
        }
        return ref;
    }

    /**
     * Pull/merge-request provider: null/NONE (not configured),
     * GITHUB or GITLAB. Anything else is a 400 unsupported,
     * never a fake success (design §4.3).
     */
    static String validateGitProvider(String provider) {
        if (provider == null) {
            return null;
        }
        String value = provider.trim().toUpperCase(Locale.ROOT);
        if (!value.equals("NONE") && !value.equals("GITHUB")
                && !value.equals("GITLAB")) {
            throw invalid("git provider '" + provider
                    + "' is not supported");
        }
        return value;
    }

    /** Workspace resolution shared by governance sub-services. */
    String workspaceOf(String tenant, String workspaceKey,
                       String appKey) {
        return packages.appWorkspace(tenant, appKey, workspaceKey);
    }

    /**
     * Credential-bearing https (git transport with a resolved
     * token, provider API) requires an exact operator allowlist
     * entry in every profile, not only production: a tenant
     * policy must never be able to aim a resolved credential at
     * a host the operator did not name. Fail-closed when the
     * allowlist is empty.
     */
    void requireAllowlistedHttps(ValidatedRemote remote) {
        if (!gitHostAllowlisted(remote.host(), remote.port())) {
            throw invalid("git remote host is not in the "
                    + "operator allowlist (spike.governance"
                    + ".git-remote-allowed-hosts); credential "
                    + "injection is fail-closed without it");
        }
    }

    /** Exact host:port entry in the operator git allowlist. */
    boolean gitHostAllowlisted(String host, int port) {
        return gitRemoteAllowedHosts.contains(host + ":" + port);
    }

    /** Allowlist entries (host:port) for the egress policy. */
    java.util.List<String> gitAllowedHostEntries() {
        return java.util.List.copyOf(gitRemoteAllowedHosts);
    }

    /** Content hash of an approval's snapshot. */
    String approvalSnapshotHash(GovApprovalEntity row) {
        return row.getSnapshotJson() == null ? null
                : snapshotHash(readJson(row.getSnapshotJson()));
    }

    /**
     * Traceability key of an approved snapshot, shared by the
     * approval view and every promotion of that snapshot:
     * {@code rev-<first 12 of the snapshot hash>}.
     */
    static String revisionKey(String snapshotHash) {
        return snapshotHash == null ? null
                : "rev-" + snapshotHash.substring(0,
                        Math.min(12, snapshotHash.length()));
    }

    /**
     * Redact a stored remote for API views: a legacy policy may
     * carry userinfo or a query token, which must never be echoed
     * back. Valid https/local remotes pass through unchanged.
     */
    static String redactRemoteUrl(String remote) {
        if (remote == null) {
            return null;
        }
        var matcher = java.util.regex.Pattern.compile(
                "(?i)^([a-z][a-z0-9+.-]*)://([^/?#]*)([^?#]*)"
                        + "(?:[?#].*)?$").matcher(remote);
        if (!matcher.matches()) {
            return remote;
        }
        String authority = matcher.group(2);
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        return matcher.group(1).toLowerCase(Locale.ROOT) + "://"
                + authority + matcher.group(3);
    }

    /**
     * Branch names go into git argv and refspecs
     * ({@code HEAD:refs/heads/<branch>}, {@code checkout -B}),
     * so they are validated everywhere they are stored or read
     * back: no leading dash (argument injection), no {@code ..}/
     * {@code //}/{@code /.} segments, no trailing {@code /},
     * {@code .} or {@code .lock}, no reserved {@code HEAD} or
     * {@code refs/} prefix (ref poisoning), no git ref-format
     * metacharacters.
     */
    static String validateBranch(String branch) {
        if (branch == null || branch.length() > 200
                || !branch.matches("[A-Za-z0-9][A-Za-z0-9._/-]*")
                || branch.contains("..") || branch.contains("//")
                || branch.contains("/.") || branch.endsWith("/")
                || branch.endsWith(".") || branch.endsWith(".lock")
                || branch.contains(".lock/")
                || "HEAD".equals(branch)
                || branch.startsWith("refs/")) {
            throw invalid("Invalid git branch name");
        }
        return branch;
    }

    // --- revision diff (all 24 types) ---

    /** History for one model; lazily captures a changed snapshot. */
    @Transactional
    public List<Map<String, Object>> revisionHistory(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String type, String key) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        AppPackages.ModelRef ref = requireModel(identity,
                workspaceKey, appKey, type, key);
        captureIfDefined(identity, ref);
        return revisions
                .findByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        appKey, type, key)
                .stream().map(this::revisionView).toList();
    }

    @Transactional
    public Map<String, Object> captureRevision(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String type, String key) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.EDIT);
        AppPackages.ModelRef ref = requireModel(identity,
                workspaceKey, appKey, type, key);
        GovRevisionEntity row = captureIfChanged(identity, ref, "manual");
        audit.record(identity.effectiveTenant(),
                AuditDefaults.GOVERNANCE, "revision.capture",
                identity.effectiveUser(), type, key,
                AuditDefaults.SUCCESS, "seq=" + row.getSeq());
        return revisionView(row);
    }

    /** Capture every app model (approval submit / git commit). */
    @Transactional
    public int captureAppRevisions(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String source) {
        int captured = 0;
        for (AppPackages.ModelRef ref : packages.appModelRefs(
                identity.effectiveTenant(), appKey, workspaceKey)) {
            try {
                int before = latestSeq(identity, ref);
                GovRevisionEntity row = captureIsolated(identity, ref,
                        source);
                if (row.getSeq() > before) {
                    captured++;
                }
            } catch (RuntimeException ignored) {
                // A model whose owning definition is missing does not
                // block capturing the rest; deploy surfaces the error.
            }
        }
        return captured;
    }

    @Transactional
    public Map<String, Object> revisionDiff(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String type, String key, Integer fromSeq,
            Integer toSeq) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        AppPackages.ModelRef ref = requireModel(identity,
                workspaceKey, appKey, type, key);
        captureIfDefined(identity, ref);
        List<GovRevisionEntity> history = revisions
                .findByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        appKey, type, key);
        if (history.isEmpty()) {
            // Registry-only model (no definition saved yet): an
            // empty diff is the honest state, not a 404. The UI
            // renders a neutral empty state from from/to = null.
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("type", type);
            empty.put("key", key);
            empty.put("name", ref.name());
            empty.put("from", null);
            empty.put("to", null);
            empty.put("added", 0);
            empty.put("removed", 0);
            empty.put("changed", 0);
            empty.put("total", 0);
            empty.put("truncated", false);
            empty.put("changes", List.of());
            return empty;
        }
        GovRevisionEntity to = pick(history, toSeq, history.get(0));
        GovRevisionEntity from = pick(history, fromSeq,
                history.size() > 1 ? history.get(1) : history.get(0));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", type);
        result.put("key", key);
        result.put("name", ref.name());
        result.put("from", revisionView(from));
        result.put("to", revisionView(to));
        result.putAll(differ.diff(readJson(from.getContentJson()),
                readJson(to.getContentJson())));
        return result;
    }

    private GovRevisionEntity pick(List<GovRevisionEntity> history,
                                   Integer seq,
                                   GovRevisionEntity fallback) {
        if (seq == null) {
            return fallback;
        }
        return history.stream().filter(r -> r.getSeq() == seq)
                .findFirst().orElseThrow(() -> new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Revision " + seq + " not found"));
    }

    private int latestSeq(EngineAccess.Identity identity,
                          AppPackages.ModelRef ref) {
        return revisions
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        ref.appKey(), ref.type(), ref.key())
                .map(GovRevisionEntity::getSeq).orElse(0);
    }

    /**
     * Lazy auto-capture for read paths: a registry-only model has
     * nothing to capture yet, so reads return the (empty) history
     * instead of failing 404. Explicit capture still 404s.
     */
    private void captureIfDefined(EngineAccess.Identity identity,
                                  AppPackages.ModelRef ref) {
        try {
            captureIsolated(identity, ref, "auto");
        } catch (DesignException e) {
            if (e.getStatus() != 404) {
                throw e;
            }
        }
    }

    GovRevisionEntity captureIfChanged(
            EngineAccess.Identity identity,
            AppPackages.ModelRef ref, String source) {
        return captureIfChanged(identity, ref.appKey(), ref, source);
    }

    @Transactional
    public GovRevisionEntity captureIfChanged(
            EngineAccess.Identity identity, String appKey,
            AppPackages.ModelRef ref, String source) {
        JsonNode snapshot;
        try {
            snapshot = packages.snapshotModel(
                    identity.effectiveTenant(), ref.type(), ref.refKey());
        } catch (RuntimeException e) {
            // Registry-only model (no owning definition yet): form/page
            // services throw their own exception types, which escaped
            // as 500. Surface a clean 404 like bpmn/cmmn/dmn.
            if (isNotFound(e)) {
                throw new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Model " + ref.type() + "/" + ref.key()
                        + " has no definition yet");
            }
            throw e;
        }
        String json = writeJson(snapshot);
        String hash = sha256(json);
        var latest = revisions
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        appKey, ref.type(), ref.key());
        if (latest.isPresent()
                && hash.equals(latest.get().getContentHash())) {
            return latest.get();
        }
        GovRevisionEntity row = new GovRevisionEntity();
        row.setTenantId(identity.effectiveTenant());
        row.setWorkspaceKey(ref.workspaceKey());
        row.setAppKey(appKey);
        row.setModelType(ref.type());
        row.setModelKey(ref.key());
        row.setRefKey(ref.refKey());
        row.setSeq(latest.map(r -> r.getSeq() + 1).orElse(1));
        row.setRegistryVersion(ref.registryVersion());
        row.setDefinitionVersion(snapshot.hasNonNull("version")
                ? snapshot.get("version").asInt() : null);
        row.setContentJson(json);
        row.setContentHash(hash);
        row.setActor(identity.effectiveUser());
        row.setSource(source);
        row.setCreatedAt(Instant.now());
        return revisions.save(row);
    }

    /** Owning-module "not found" across exception types (status 404). */
    static boolean isNotFound(RuntimeException e) {
        if (e instanceof DesignException design) {
            return design.getStatus() == 404;
        }
        try {
            Object status = e.getClass().getMethod("getStatus").invoke(e);
            return status instanceof Number number
                    && number.intValue() == 404;
        } catch (ReflectiveOperationException ignored) {
            return false;
        }
    }

    private Map<String, Object> revisionView(GovRevisionEntity r) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("seq", r.getSeq());
        view.put("type", r.getModelType());
        view.put("key", r.getModelKey());
        view.put("registryVersion", r.getRegistryVersion());
        view.put("definitionVersion", r.getDefinitionVersion());
        view.put("actor", r.getActor());
        view.put("source", r.getSource());
        view.put("createdAt", String.valueOf(r.getCreatedAt()));
        view.put("hash", r.getContentHash() == null ? null
                : r.getContentHash().substring(0, 12));
        return view;
    }

    AppPackages.ModelRef requireModel(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String type, String key) {
        if (!ModelTypes.isKnown(type)) {
            throw invalid("Unknown model type '" + type + "'");
        }
        return packages.appModelRefs(identity.effectiveTenant(), appKey,
                        workspaceKey).stream()
                .filter(m -> m.type().equals(type) && m.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Model " + type + "/" + key + " not found in app '"
                        + appKey + "'"));
    }

    // --- deployment approval ---

    @Transactional
    public Map<String, Object> submitApproval(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.DEPLOY);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        captureAppRevisions(identity, workspaceKey, appKey,
                "approval-submit");
        // Snapshot + diff vs latest DEPLOYED package, per model.
        Map<String, JsonNode> deployed = packages.deployedSnapshots(
                tenant, appKey, workspaceKey);
        ObjectNode snapshot = currentAppSnapshot(tenant, workspaceKey,
                appKey);
        List<Map<String, Object>> diffs = new ArrayList<>();
        for (AppPackages.ModelRef ref : packages.appModelRefs(
                tenant, appKey, workspaceKey)) {
            JsonNode current = snapshot
                    .path(ref.type() + "/" + ref.key())
                    .path("snapshot");
            JsonNode before = deployed.get(ref.type() + "/" + ref.refKey());
            Map<String, Object> d = differ.diff(
                    before == null ? mapper.createObjectNode() : before,
                    current);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", ref.type());
            row.put("key", ref.key());
            row.put("name", ref.name());
            row.put("added", d.get("added"));
            row.put("removed", d.get("removed"));
            row.put("changed", d.get("changed"));
            row.put("total", d.get("total"));
            row.put("changes", d.get("changes"));
            row.put("modelChange", before == null
                    ? GovernanceConstants.MODEL_ADDED
                    : visibleChangeCount(d.get("changes")) > 0
                            ? GovernanceConstants.MODEL_MODIFIED
                            : GovernanceConstants.MODEL_UNCHANGED);
            diffs.add(row);
        }
        // Models in the deployed package but gone from the app are
        // deletions in the revision comparison overview.
        Set<String> currentRefs = new LinkedHashSet<>();
        packages.appModelRefs(tenant, appKey, workspaceKey)
                .forEach(ref -> currentRefs.add(
                        ref.type() + "/" + ref.refKey()));
        deployed.forEach((ref, before) -> {
            if (currentRefs.contains(ref)) {
                return;
            }
            String type = ref.contains("/")
                    ? ref.substring(0, ref.indexOf('/')) : ref;
            String refKey = ref.contains("/")
                    ? ref.substring(ref.indexOf('/') + 1) : ref;
            Map<String, Object> d = differ.diff(before,
                    mapper.createObjectNode());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", type);
            row.put("key", refKey);
            String name = before.path("name").asText("");
            row.put("name", name.isBlank() ? refKey : name);
            row.put("added", d.get("added"));
            row.put("removed", d.get("removed"));
            row.put("changed", d.get("changed"));
            row.put("total", d.get("total"));
            row.put("changes", d.get("changes"));
            row.put("modelChange", GovernanceConstants.MODEL_DELETED);
            diffs.add(row);
        });
        GovApprovalEntity row = new GovApprovalEntity();
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        row.setRequester(identity.effectiveUser());
        row.setStatus(GovernanceConstants.PENDING);
        row.setReason(textOrNull(body, "reason"));
        row.setSnapshotJson(writeJson(snapshot));
        row.setDiffJson(writeJson(mapper.valueToTree(diffs)));
        row.setCreatedAt(Instant.now());
        approvals.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE,
                "approval.submit", identity.effectiveUser(), "app",
                appKey, AuditDefaults.SUCCESS,
                "request=" + requestKey(row) + " models=" + diffs.size()
                        + " snapshotHash=" + snapshotHash(snapshot));
        return approvalView(row, true);
    }

    /**
     * Snapshot of every app model, keyed {@code type/key}. Built the
     * same way at submit and at approve so the drift check compares
     * like with like.
     */
    private ObjectNode currentAppSnapshot(String tenant,
                                          String workspaceKey,
                                          String appKey) {
        ObjectNode snapshot = mapper.createObjectNode();
        for (AppPackages.ModelRef ref : packages.appModelRefs(
                tenant, appKey, workspaceKey)) {
            JsonNode current;
            try {
                current = packages.snapshotModel(tenant, ref.type(),
                        ref.refKey());
            } catch (RuntimeException e) {
                current = mapper.createObjectNode()
                        .put("snapshotError", String.valueOf(
                                e.getMessage()));
            }
            ObjectNode entry = mapper.createObjectNode();
            entry.put("type", ref.type());
            entry.put("key", ref.key());
            entry.put("refKey", ref.refKey());
            entry.set("snapshot", current);
            snapshot.set(ref.type() + "/" + ref.key(), entry);
        }
        return snapshot;
    }

    /**
     * SHA-256 over the canonical snapshot JSON: object keys sorted,
     * bookkeeping segments ({@link #INTERNAL_SEGMENTS} — version,
     * timestamps, hashes) excluded, so the hash tracks deployable
     * content, not save bookkeeping. Editing a model and reverting
     * it to the submitted content hashes equal again.
     */
    String snapshotHash(JsonNode snapshot) {
        return sha256(writeJson(canonical(snapshot)));
    }

    private JsonNode canonical(JsonNode node) {
        if (node == null || node.isNull() || node.isValueNode()) {
            return node == null ? mapper.nullNode() : node;
        }
        if (node.isArray()) {
            var array = mapper.createArrayNode();
            node.forEach(item -> array.add(canonical(item)));
            return array;
        }
        ObjectNode object = mapper.createObjectNode();
        List<String> names = new ArrayList<>();
        node.properties().forEach(entry -> names.add(entry.getKey()));
        names.stream().sorted()
                .filter(name -> !INTERNAL_SEGMENTS.contains(name))
                .forEach(name -> object.set(name,
                        canonical(node.get(name))));
        return object;
    }

    public List<Map<String, Object>> listApprovals(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        return listApprovals(identity, workspaceKey, appKey, null);
    }

    /** scope: outstanding (pending) | historic (decided) | all. */
    public List<Map<String, Object>> listApprovals(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String scope) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        if (scope != null && !scope.isBlank()
                && !GovernanceConstants.SCOPE_ALL.equals(scope)
                && !GovernanceConstants.SCOPE_OUTSTANDING.equals(scope)
                && !GovernanceConstants.SCOPE_HISTORIC.equals(scope)) {
            throw invalid("Unknown approval scope: " + scope);
        }
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        return approvals
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByIdDesc(
                        identity.effectiveTenant(), workspace, appKey)
                .stream()
                .filter(r -> scope == null || scope.isBlank()
                        || GovernanceConstants.SCOPE_ALL.equals(scope)
                        || GovernanceConstants.SCOPE_OUTSTANDING
                                .equals(scope)
                                == GovernanceConstants.PENDING
                                        .equals(r.getStatus()))
                .map(r -> approvalView(r, false)).toList();
    }

    // --- approval discussion comments ---

    public List<Map<String, Object>> listComments(
            EngineAccess.Identity identity, Long id) {
        GovApprovalEntity row = requireApproval(identity, id);
        requireAppPermission(identity, row.getWorkspaceKey(),
                row.getAppKey(), GovernanceConstants.VIEW);
        return commentViews(identity.effectiveTenant(), id);
    }

    /** Requester and approvers discuss on the request; audited. */
    @Transactional
    public Map<String, Object> addComment(
            EngineAccess.Identity identity, Long id,
            JsonNode body) {
        GovApprovalEntity row = requireApproval(identity, id);
        requireAppPermission(identity, row.getWorkspaceKey(),
                row.getAppKey(), GovernanceConstants.VIEW);
        String text = textOrNull(body, "body");
        if (text == null || text.length() > 4000) {
            throw invalid("Comment body is required (max 4000 chars)");
        }
        GovApprovalCommentEntity comment = new GovApprovalCommentEntity();
        comment.setTenantId(identity.effectiveTenant());
        comment.setApprovalId(id);
        comment.setAuthor(identity.effectiveUser());
        comment.setBody(text);
        comment.setCreatedAt(Instant.now());
        comments.save(comment);
        audit.record(identity.effectiveTenant(),
                AuditDefaults.GOVERNANCE, "approval.comment",
                identity.effectiveUser(), "app", row.getAppKey(),
                AuditDefaults.SUCCESS,
                "request=" + requestKey(row));
        return commentView(comment);
    }

    private List<Map<String, Object>> commentViews(String tenant,
                                                   Long approvalId) {
        return comments.findByTenantIdAndApprovalIdOrderByIdAsc(
                tenant, approvalId).stream()
                .map(this::commentView).toList();
    }

    private Map<String, Object> commentView(
            GovApprovalCommentEntity comment) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", comment.getId());
        view.put("author", comment.getAuthor());
        view.put("body", comment.getBody());
        view.put("createdAt", String.valueOf(comment.getCreatedAt()));
        return view;
    }

    public Map<String, Object> getApproval(
            EngineAccess.Identity identity, Long id) {
        GovApprovalEntity row = requireApproval(identity, id);
        requireAppPermission(identity, row.getWorkspaceKey(),
                row.getAppKey(), GovernanceConstants.VIEW);
        return approvalView(row, true);
    }

    /** Approve (deploys) or reject. Self-approval is always blocked. */
    @Transactional
    public Map<String, Object> decideApproval(
            EngineAccess.Identity identity, Long id,
            boolean approve, JsonNode body) {
        GovApprovalEntity row = requireApproval(identity, id);
        requireAppPermission(identity, row.getWorkspaceKey(),
                row.getAppKey(), GovernanceConstants.APPROVE);
        if (!GovernanceConstants.PENDING.equals(row.getStatus())) {
            throw new DesignException(GovernanceConstants.ERR_CONFLICT,
                    409, "Request " + requestKey(row) + " is already "
                    + row.getStatus());
        }
        if (row.getRequester().equals(identity.effectiveUser())) {
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.self-denied",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.DENY, "request=" + requestKey(row));
            throw new DesignException(
                    GovernanceConstants.ERR_SELF_APPROVAL, 403,
                    "Requester cannot approve or reject their own "
                    + "deployment request");
        }
        // Configured approvers (user/group) restrict who may decide,
        // on top of the approve permission and the self-approval ban.
        GovPolicyEntity policy = policyRow(identity.effectiveTenant(),
                row.getWorkspaceKey(), row.getAppKey());
        List<String> approverUsers = splitCsv(policy.getApproverUsers());
        List<String> approverGroups =
                splitCsv(policy.getApproverGroups());
        if (!approverUsers.isEmpty() || !approverGroups.isEmpty()) {
            boolean allowed = approverUsers.contains(
                    identity.effectiveUser())
                    || identity.groups().stream()
                            .anyMatch(approverGroups::contains);
            if (!allowed) {
                audit.record(identity.effectiveTenant(),
                        AuditDefaults.GOVERNANCE,
                        "approval.not-approver-denied",
                        identity.effectiveUser(), "app", row.getAppKey(),
                        AuditDefaults.DENY,
                        "request=" + requestKey(row));
                throw new DesignException(
                        GovernanceConstants.ERR_NOT_APPROVER, 403,
                        "Only configured approvers can decide request "
                        + requestKey(row));
            }
        }
        // Drift check: approve deploys the current app, so it may
        // only proceed when the current content still hashes to the
        // snapshot the approver reviewed. On drift the request stays
        // PENDING (nothing is mutated) and must be resubmitted.
        String submittedHash = null;
        if (approve) {
            submittedHash = row.getSnapshotJson() == null ? null
                    : snapshotHash(readJson(row.getSnapshotJson()));
            String currentHash = snapshotHash(currentAppSnapshot(
                    identity.effectiveTenant(), row.getWorkspaceKey(),
                    row.getAppKey()));
            if (!currentHash.equals(submittedHash)) {
                audit.record(identity.effectiveTenant(),
                        AuditDefaults.GOVERNANCE,
                        "approval.stale-denied",
                        identity.effectiveUser(), "app",
                        row.getAppKey(), AuditDefaults.DENY,
                        "request=" + requestKey(row)
                                + " submittedHash=" + submittedHash
                                + " currentHash=" + currentHash);
                throw new DesignException(
                        GovernanceConstants.ERR_SNAPSHOT_STALE, 409,
                        "App '" + row.getAppKey() + "' changed since "
                        + "request " + requestKey(row) + " was "
                        + "submitted; resubmit for approval");
            }
        }
        String reason = textOrNull(body, "reason");
        if (!approve && reason == null) {
            throw invalid("Reject requires a reason");
        }
        row.setDecidedBy(identity.effectiveUser());
        row.setDecisionReason(reason);
        row.setDecidedAt(Instant.now());
        if (!approve) {
            row.setStatus(GovernanceConstants.REJECTED);
            approvals.save(row);
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.reject",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.SUCCESS,
                    "request=" + requestKey(row) + " reason=" + reason);
            return approvalView(row, true);
        }
        row.setStatus(GovernanceConstants.APPROVED);
        approvals.save(row);
        audit.record(identity.effectiveTenant(),
                AuditDefaults.GOVERNANCE, "approval.approve",
                identity.effectiveUser(), "app", row.getAppKey(),
                AuditDefaults.SUCCESS, "request=" + requestKey(row)
                        + " snapshotHash=" + submittedHash
                        + (reason == null ? "" : " reason=" + reason));
        try {
            Map<String, Object> result = packages.deploy(
                    identity.effectiveTenant(), row.getAppKey(),
                    row.getWorkspaceKey(), identity.effectiveUser());
            Object version = result.get("version");
            row.setPackageVersion(version instanceof Number n
                    ? n.intValue() : null);
            row.setStatus(GovernanceConstants.DEPLOYED);
            approvals.save(row);
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.deployed",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.SUCCESS, "request=" + requestKey(row)
                            + " snapshotHash=" + submittedHash
                            + " packageVersion=" + row.getPackageVersion());
        } catch (RuntimeException e) {
            row.setStatus(GovernanceConstants.FAILED);
            row.setDecisionReason((reason == null ? "" : reason + " ")
                    + "deploy failed: " + e.getMessage());
            approvals.save(row);
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.deploy-failed",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.FAILURE, "request=" + requestKey(row)
                            + " " + e.getMessage());
        }
        return approvalView(row, true);
    }

    private GovApprovalEntity requireApproval(
            EngineAccess.Identity identity, Long id) {
        return approvals.findFirstByTenantIdAndId(
                        identity.effectiveTenant(), id)
                .orElseThrow(() -> new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Approval request not found"));
    }

    static String requestKey(GovApprovalEntity row) {
        return "APR-" + row.getId();
    }

    private Map<String, Object> approvalView(GovApprovalEntity r,
                                             boolean withDiff) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", r.getId());
        view.put("requestKey", requestKey(r));
        view.put("appKey", r.getAppKey());
        view.put("workspaceKey", r.getWorkspaceKey());
        view.put("requester", r.getRequester());
        view.put("status", r.getStatus());
        view.put("reason", r.getReason());
        view.put("decidedBy", r.getDecidedBy());
        view.put("decisionReason", r.getDecisionReason());
        view.put("packageVersion", r.getPackageVersion());
        view.put("createdAt", String.valueOf(r.getCreatedAt()));
        view.put("decidedAt", r.getDecidedAt() == null ? null
                : r.getDecidedAt().toString());
        view.put("commentCount", comments
                .countByTenantIdAndApprovalId(r.getTenantId(),
                        r.getId()));
        if (withDiff) {
            String hash = approvalSnapshotHash(r);
            view.put("snapshotHash", hash);
            view.put("revisionKey", revisionKey(hash));
        }
        if (withDiff) {
            view.put("comments", commentViews(r.getTenantId(),
                    r.getId()));
            GovPolicyEntity policy = policyRow(r.getTenantId(),
                    r.getWorkspaceKey(), r.getAppKey());
            view.put("approverUsers",
                    splitCsv(policy.getApproverUsers()));
            view.put("approverGroups",
                    splitCsv(policy.getApproverGroups()));
        }
        if (withDiff && r.getDiffJson() != null) {
            List<?> diff = mapper.convertValue(
                    readJson(r.getDiffJson()), List.class);
            view.put("diff", diff);
            view.put("overview", revisionOverview(diff));
        }
        return view;
    }

    /**
     * Revision comparison overview: added/modified/deleted/unchanged
     * model counts + per-model summary, before the field detail.
     * Legacy diff rows without modelChange infer from change total.
     */
    // Bookkeeping segments excluded from the approver-facing diff;
    // keep in sync with governanceLogic.isInternalChange.
    private static final Set<String> INTERNAL_SEGMENTS = Set.of(
            "tenantId", "workspaceKey", "appKey", "hash",
            "registryVersion", "version", "engineDeploymentId",
            "deployedAt", "seedHash", "seedManaged", "createdAt",
            "updatedAt", "definitionVersion");

    static int visibleChangeCount(Object changes) {
        if (!(changes instanceof List<?> list)) {
            return 0;
        }
        int count = 0;
        for (Object item : list) {
            if (item instanceof Map<?, ?> change
                    && change.get("path") instanceof String path) {
                boolean internal = false;
                for (String segment : path.split("[.\\[\\]]")) {
                    if (INTERNAL_SEGMENTS.contains(segment.trim())) {
                        internal = true;
                        break;
                    }
                }
                if (!internal) {
                    count++;
                }
            }
        }
        return count;
    }

    static Map<String, Object> revisionOverview(List<?> diff) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put(GovernanceConstants.MODEL_ADDED, 0);
        counts.put(GovernanceConstants.MODEL_MODIFIED, 0);
        counts.put(GovernanceConstants.MODEL_DELETED, 0);
        counts.put(GovernanceConstants.MODEL_UNCHANGED, 0);
        List<Map<String, Object>> models = new ArrayList<>();
        for (Object item : diff) {
            if (!(item instanceof Map<?, ?> row)) {
                continue;
            }
            String change = row.get("modelChange") instanceof String text
                    && counts.containsKey(text) ? text
                    : visibleChangeCount(row.get("changes")) > 0
                            ? GovernanceConstants.MODEL_MODIFIED
                            : GovernanceConstants.MODEL_UNCHANGED;
            counts.merge(change, 1, Integer::sum);
            Map<String, Object> model = new LinkedHashMap<>();
            model.put("type", row.get("type"));
            model.put("key", row.get("key"));
            model.put("name", row.get("name"));
            model.put("modelChange", change);
            model.put("added", row.get("added"));
            model.put("removed", row.get("removed"));
            model.put("changed", row.get("changed"));
            models.add(model);
        }
        Map<String, Object> overview = new LinkedHashMap<>();
        overview.putAll(counts);
        overview.put("models", models);
        return overview;
    }

    // --- custom roles ---

    public Map<String, Object> listRoles(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("roles", roles
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByRoleKeyAsc(
                        tenant, workspace, appKey).stream()
                .map(this::roleView).toList());
        result.put("assignments", assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant, workspace,
                        appKey).stream().map(this::assignmentView).toList());
        result.put("myPermissions", new ArrayList<>(
                appPermissions(identity, workspaceKey, appKey)));
        result.put("allPermissions", GovernanceConstants.PERMISSIONS);
        return result;
    }

    @Transactional
    public Map<String, Object> saveRole(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        String roleKey = textOrNull(body, "key");
        if (roleKey == null || !roleKey.matches("[A-Za-z0-9_-]+")) {
            throw invalid("Role key is required ([A-Za-z0-9_-]+)");
        }
        List<String> permissions = new ArrayList<>();
        if (body != null && body.path("permissions").isArray()) {
            body.path("permissions").forEach(p -> {
                String value = p.asText();
                if (!GovernanceConstants.PERMISSIONS.contains(value)) {
                    throw invalid("Unknown permission '" + value
                            + "'; known: "
                            + GovernanceConstants.PERMISSIONS);
                }
                permissions.add(value);
            });
        }
        if (permissions.isEmpty()) {
            throw invalid("Role needs at least one permission");
        }
        var existingRole = roles
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                        tenant, workspace, appKey, roleKey);
        if (existingRole.isPresent()) {
            requireNotLastAdmin(identity, tenant, workspace, appKey,
                    roleKey, permissions, "role.save");
        }
        GovRoleEntity row = existingRole.orElseGet(GovRoleEntity::new);
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        row.setRoleKey(roleKey);
        String name = textOrNull(body, "name");
        row.setName(name == null ? roleKey : name);
        row.setPermissions(String.join(",", permissions));
        if (row.getCreatedAt() == null) {
            row.setCreatedAt(Instant.now());
        }
        roles.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE, "role.save",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS, "role=" + roleKey
                        + " permissions=" + row.getPermissions());
        return roleView(row);
    }

    @Transactional
    public Map<String, Object> assignRole(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        String roleKey = textOrNull(body, "roleKey");
        String subjectType = textOrNull(body, "subjectType");
        String subjectKey = textOrNull(body, "subjectKey");
        if (roleKey == null || roles
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                        tenant, workspace, appKey, roleKey).isEmpty()) {
            throw new DesignException(
                    GovernanceConstants.ERR_NOT_FOUND, 404,
                    "Role '" + roleKey + "' not found in app '" + appKey
                    + "'");
        }
        if (!"user".equals(subjectType) && !"group".equals(subjectType)
                || subjectKey == null) {
            throw invalid("subjectType must be user|group and "
                    + "subjectKey is required");
        }
        // No implicit bootstrap here (2026-12-23): ownership is
        // assigned explicitly at app create/import (bootstrapOwner)
        // or by the legacy reconciler. The first assigner no longer
        // self-grants appAdmin; ADMIN above is the only gate.
        boolean exists = assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant, workspace,
                        appKey).stream()
                .anyMatch(a -> a.getRoleKey().equals(roleKey)
                        && a.getSubjectType().equals(subjectType)
                        && a.getSubjectKey().equals(subjectKey));
        if (!exists) {
            GovAssignmentEntity row = new GovAssignmentEntity();
            row.setTenantId(tenant);
            row.setWorkspaceKey(workspace);
            row.setAppKey(appKey);
            row.setRoleKey(roleKey);
            row.setSubjectType(subjectType);
            row.setSubjectKey(subjectKey);
            row.setCreatedAt(Instant.now());
            assignments.save(row);
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    "role.assign", identity.effectiveUser(), "app",
                    appKey, AuditDefaults.SUCCESS, "role=" + roleKey
                            + " subject=" + subjectType + ":"
                            + subjectKey);
        }
        return listRoles(identity, workspaceKey, appKey);
    }

    @Transactional
    public Map<String, Object> deleteRole(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String roleKey) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        var existingRole = roles
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                        tenant, workspace, appKey, roleKey);
        if (existingRole.isPresent()) {
            requireNotLastAdmin(identity, tenant, workspace, appKey,
                    roleKey, null, "role.delete");
            roles.delete(existingRole.get());
        }
        var appAssignments = assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                        workspace, appKey);
        boolean seedOptOut = GovernanceConstants.DEFAULT_WORKSPACE
                .equals(workspace)
                && (GovernanceConstants.ROLE_APP_DESIGNER
                        .equals(roleKey)
                        || GovernanceConstants.ROLE_APP_VIEWER
                                .equals(roleKey))
                && appAssignments.stream().anyMatch(a ->
                        a.getRoleKey().equals(roleKey)
                                && isSeedAssignment(a));
        appAssignments.stream()
                .filter(a -> a.getRoleKey().equals(roleKey))
                .forEach(assignments::delete);
        if (seedOptOut) {
            // SEC-3: deleting a seed role is a durable opt-out;
            // the gov_designer_seed marker stops the boot
            // backfill from resurrecting it.
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    GovernanceConstants.AUDIT_SEED_DESIGNER_OPT_OUT,
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.SUCCESS, "workspace=" + workspace
                            + " role=" + roleKey
                            + " seed=once-only");
        }
        audit.record(tenant, AuditDefaults.GOVERNANCE, "role.delete",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS, "role=" + roleKey);
        return listRoles(identity, workspaceKey, appKey);
    }

    private Map<String, Object> roleView(GovRoleEntity r) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("key", r.getRoleKey());
        view.put("name", r.getName());
        view.put("permissions", splitCsv(r.getPermissions()));
        return view;
    }

    private Map<String, Object> assignmentView(GovAssignmentEntity a) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("roleKey", a.getRoleKey());
        view.put("subjectType", a.getSubjectType());
        view.put("subjectKey", a.getSubjectKey());
        return view;
    }

    // --- helpers ---

    static List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return List.of(csv.split(","));
    }

    /** Approver list from a JSON array or comma-separated string. */
    static String csvOrNull(JsonNode body, String field) {
        if (body == null || !body.hasNonNull(field)) {
            return null;
        }
        List<String> values = new ArrayList<>();
        JsonNode node = body.path(field);
        if (node.isArray()) {
            node.forEach(item -> {
                String value = item.asText("").trim();
                if (!value.isEmpty() && !value.contains(",")) {
                    values.add(value);
                }
            });
        } else if (node.isString()) {
            for (String part : node.asText().split(",")) {
                String value = part.trim();
                if (!value.isEmpty()) {
                    values.add(value);
                }
            }
        }
        return values.isEmpty() ? null : String.join(",", values);
    }

    static String textOrNull(JsonNode body, String field) {
        if (body == null || !body.hasNonNull(field)
                || !body.get(field).isString()) {
            return null;
        }
        String value = body.get(field).asText().trim();
        return value.isEmpty() ? null : value;
    }

    static DesignException invalid(String message) {
        return new DesignException(GovernanceConstants.ERR_INVALID, 400,
                message);
    }

    JsonNode readJson(String json) {
        try {
            return json == null ? mapper.createObjectNode()
                    : mapper.readTree(json);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    String writeJson(JsonNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (Exception e) {
            throw invalid("Snapshot cannot be stored: " + e.getMessage());
        }
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return String.valueOf(value.hashCode());
        }
    }
}
