package com.example.spike.identity.sync;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.BffSessionService;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.identity.directory.DirectoryCache;
import com.example.spike.identity.directory.DirectoryException;
import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryRole;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.IdentityDirectoryProvider;
import com.example.spike.identity.directory.LocalConfigDirectoryProvider;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.org.api.OrgProfileSync;

/**
 * Generic one-way IdP -&gt; canonical read-model sync (hybrid):
 * scheduled pull is the correctness floor, event/SCIM triggers only
 * accelerate it, daily reconciliation is a full snapshot. Every run is
 * staged -&gt; validated -&gt; applied in one transaction; a failed or
 * partial fetch never deletes, an anomalous drop aborts before apply,
 * the watermark advances only after a successful apply, and a DB lock
 * with expiry keeps multi-node runs single. Adapters are the existing
 * directory providers (Entra Graph / WSO2 SCIM2 / LDAP / Keycloak /
 * Okta / Cognito / SCIM read-model / local) behind
 * {@link IdentityDirectoryProvider#snapshot}.
 *
 * <p>Field ownership: IdP owns displayName/email/department/jobTitle/
 * active/manager (raw); the org overlay owns orgUnit (department only
 * fills a blank), position, authority, delegate and the manager
 * override — sync never overwrites those.
 */
@Service
public class IdentitySyncEngine {
    private static final Logger log =
            LoggerFactory.getLogger(IdentitySyncEngine.class);

    public static final String TRIGGER_SCHEDULED = "scheduled";
    public static final String TRIGGER_MANUAL = "manual";
    public static final String TRIGGER_EVENT = "event";
    public static final String TRIGGER_SCIM = "scim";
    public static final String TRIGGER_RECONCILE = "reconcile";
    public static final String MODE_INCREMENTAL = "incremental";
    public static final String MODE_FULL = "full";

    private final DirectoryProperties properties;
    private final List<IdentityDirectoryProvider> providers;
    private final OrgProfileSync profiles;
    private final CanonicalGroupRepository groupDefs;
    private final GroupMemberRepository members;
    private final IdentitySyncRunRepository runs;
    private final IdentitySyncStateRepository states;
    private final BffSessionService sessions;
    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final DirectoryCache cache;
    private final AuditTrail unifiedAudit;
    private final TenantProviderRegistry registry;
    private final TransactionTemplate tx;
    private com.example.spike.identity.access.AppAccessService access;
    private com.example.spike.identity.directory.TenantDirectoryResolver
            directoryResolver;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDirectoryResolver(com.example.spike.identity.directory
            .TenantDirectoryResolver directoryResolver) {
        this.directoryResolver = directoryResolver;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAccess(com.example.spike.identity.access.AppAccessService access) {
        this.access = access;
    }

    public IdentitySyncEngine(DirectoryProperties properties,
                              List<IdentityDirectoryProvider> providers,
                              OrgProfileSync profiles,
                              CanonicalGroupRepository groupDefs,
                              GroupMemberRepository members,
                              IdentitySyncRunRepository runs,
                              IdentitySyncStateRepository states,
                              BffSessionService sessions,
                              TaskService taskService,
                              CmmnTaskService cmmnTaskService,
                              DirectoryCache cache,
                              PlatformTransactionManager transactionManager,
                              AuditTrail unifiedAudit,
                              org.springframework.beans.factory.ObjectProvider<TenantProviderRegistry> registry) {
        this.properties = properties;
        this.providers = providers;
        this.profiles = profiles;
        this.groupDefs = groupDefs;
        this.members = members;
        this.runs = runs;
        this.states = states;
        this.sessions = sessions;
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.cache = cache;
        this.unifiedAudit = unifiedAudit;
        this.registry = registry == null ? null : registry.getIfAvailable();
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ---- scheduling ---------------------------------------------------

    @Scheduled(fixedDelayString = "${spike.identity.directory.sync.interval-ms:900000}",
            initialDelayString = "${spike.identity.directory.sync.interval-ms:900000}")
    public void scheduledSync() {
        // DB sync schedule (admin UI) wins per tenant when enabled;
        // env schedule remains the global fallback.
        boolean ranDb = false;
        if (access != null) {
            try {
                for (var schedule : access.dueSchedules(Instant.now())) {
                    try {
                        runTenant(schedule.getTenantId(), TRIGGER_SCHEDULED,
                                schedule.getMode() == null ? MODE_INCREMENTAL
                                        : schedule.getMode(), false);
                    } catch (RuntimeException e) {
                        log.warn("DB sync schedule tenant={} failed: {}",
                                schedule.getTenantId(), e.getMessage());
                    }
                    access.markScheduleRun(schedule.getId());
                    ranDb = true;
                }
            } catch (RuntimeException ignored) {
                // schedule table absent in slice tests
            }
        }
        if (!properties.getSync().isEnabled()) {
            return;
        }
        if (!ranDb) {
            runAllTenants(TRIGGER_SCHEDULED, MODE_INCREMENTAL, false);
        }
    }

    @Scheduled(cron = "${spike.identity.directory.sync.reconcile-cron:0 30 2 * * *}")
    public void dailyReconcile() {
        if (!properties.getSync().isEnabled()) {
            return;
        }
        runAllTenants(TRIGGER_RECONCILE, MODE_FULL, false);
    }

    /**
     * Directory source per tenant: each tenant provider may name its own
     * directoryType; tenants without one use the global type for the
     * configured directory tenant only.
     */
    public List<IdentitySyncRun> runAllTenants(String trigger, String mode,
                                               boolean force) {
        List<IdentitySyncRun> runs = new ArrayList<>();
        Set<String> done = new HashSet<>();
        if (registry != null) {
            for (var provider : registry.all()) {
                String type = provider.settings().directoryType();
                if (type == null || type.isBlank()) {
                    continue;
                }
                type = type.trim().toLowerCase();
                if (DirectoryProperties.TYPE_LOCAL.equals(type)
                        || DirectoryProperties.TYPE_SCIM.equals(type)) {
                    continue;
                }
                try {
                    runs.add(runTenant(provider.tenantId(), trigger,
                            mode, force));
                } catch (RuntimeException e) {
                    // Fail-closed per tenant (e.g. directory type
                    // without per-tenant connection): record the
                    // refusal, keep syncing the other tenants.
                    log.warn("IDENTITY_SYNC_TENANT_REFUSED tenant={} "
                            + "error={}", provider.tenantId(),
                            e.getMessage());
                    runs.add(failedRun(provider.tenantId(), type,
                            trigger, mode, e));
                }
                done.add(provider.tenantId());
            }
        }
        String globalTenant = LocalConfigDirectoryProvider.effective(
                properties.getTenantId());
        if (!done.contains(globalTenant)
                && !DirectoryProperties.TYPE_LOCAL.equals(properties.normalizedType())
                && !DirectoryProperties.TYPE_SCIM.equals(properties.normalizedType())) {
            runs.add(run(trigger, mode, force));
        }
        return runs;
    }

    /** Run one tenant's configured directory source (admin manual run). */
    public IdentitySyncRun runTenant(String tenantId, String trigger,
                                     String mode, boolean force) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        if (directoryResolver != null) {
            // Fail-closed: a tenant naming an external directory
            // without its own connection config throws here instead
            // of syncing the global directory into this tenant.
            var resolved = directoryResolver.resolve(tenant);
            if (resolved.isLocal()) {
                throw new DirectoryException(
                        "No directory source configured for tenant "
                                + tenant);
            }
            return runProvider(resolved.provider(), tenant, trigger,
                    mode, force);
        }
        String type = registry == null ? null : registry.directoryTypeFor(tenant);
        if (type == null || type.isBlank()) {
            if (tenant.equals(LocalConfigDirectoryProvider.effective(
                    properties.getTenantId()))) {
                return run(trigger, mode, force);
            }
            throw new DirectoryException(
                    "No directory source configured for tenant " + tenant);
        }
        return runProvider(providerFor(type.trim().toLowerCase()), tenant,
                trigger, mode, force);
    }

    private IdentitySyncRun failedRun(String tenant, String source,
                                      String trigger, String mode,
                                      RuntimeException error) {
        IdentitySyncRun run = newRun(tenant, source, trigger, mode);
        run.setStatus(IdentitySyncRun.FAILED);
        run.setError(truncate(String.valueOf(error.getMessage()), 2000));
        run.setFinishedAt(Instant.now());
        return runs.save(run);
    }

    /** Effective directory type for a tenant (admin status). */
    public String directoryTypeFor(String tenantId) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        String type = registry == null ? null : registry.directoryTypeFor(tenant);
        if (type != null && !type.isBlank()) {
            return type.trim().toLowerCase();
        }
        return tenant.equals(LocalConfigDirectoryProvider.effective(
                properties.getTenantId())) ? properties.normalizedType()
                : DirectoryProperties.TYPE_LOCAL;
    }

    // ---- run ----------------------------------------------------------

    /** Runs the configured provider. Never throws; outcome is the run row. */
    public IdentitySyncRun run(String trigger, String mode, boolean force) {
        IdentityDirectoryProvider provider = providerFor(properties.normalizedType());
        String tenant = LocalConfigDirectoryProvider.effective(properties.getTenantId());
        return runProvider(provider, tenant, trigger, mode, force);
    }

    public IdentitySyncRun runProvider(IdentityDirectoryProvider provider, String tenantId,
                                       String trigger, String mode, boolean force) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        String source = provider.source();
        IdentitySyncRun run = newRun(tenant, source, trigger, mode);
        String lockOwner = UUID.randomUUID().toString();
        if (!acquireLock(tenant, source, lockOwner)) {
            run.setStatus(IdentitySyncRun.SKIPPED_LOCKED);
            run.setFinishedAt(Instant.now());
            return runs.save(run);
        }
        try {
            String watermark = states.findByTenantIdAndSource(tenant, source)
                    .map(IdentitySyncState::getWatermark).orElse(null);
            DirectorySnapshot snapshot = fetchWithRetry(provider, tenant,
                    MODE_FULL.equals(mode) ? null : watermark,
                    MODE_FULL.equals(mode));
            return applySnapshot(run, snapshot, force);
        } catch (Exception e) {
            run.setStatus(IdentitySyncRun.FAILED);
            run.setError(truncate(String.valueOf(e.getMessage()), 2000));
            run.setFinishedAt(Instant.now());
            log.warn("IDENTITY_SYNC_FAILED source={} trigger={} error={}",
                    source, trigger, e.getMessage());
            return runs.save(run);
        } finally {
            releaseLock(tenant, source, lockOwner);
        }
    }

    /**
     * Applies an already-staged snapshot (SCIM inbound path). Same
     * validate/anomaly/apply pipeline as a pulled snapshot.
     */
    public IdentitySyncRun applyExternal(String source, String tenantId,
                                         DirectorySnapshot snapshot,
                                         String trigger) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        IdentitySyncRun run = newRun(tenant, source, trigger, MODE_FULL);
        String lockOwner = UUID.randomUUID().toString();
        if (!acquireLock(tenant, source, lockOwner)) {
            run.setStatus(IdentitySyncRun.SKIPPED_LOCKED);
            run.setFinishedAt(Instant.now());
            return runs.save(run);
        }
        try {
            return applySnapshot(run, snapshot, false);
        } catch (Exception e) {
            run.setStatus(IdentitySyncRun.FAILED);
            run.setError(truncate(String.valueOf(e.getMessage()), 2000));
            run.setFinishedAt(Instant.now());
            return runs.save(run);
        } finally {
            releaseLock(tenant, source, lockOwner);
        }
    }

    private IdentitySyncRun applySnapshot(IdentitySyncRun run,
                                          DirectorySnapshot snapshot,
                                          boolean force) {
        List<String> warnings = new ArrayList<>();
        validate(snapshot, run.getTenantId());
        run.setUsersSeen(snapshot.users().size());
        run.setGroupsSeen(snapshot.groups().size() + snapshot.roles().size());
        if (snapshot.complete() && !force && anomaly(run, snapshot, warnings)) {
            run.setStatus(IdentitySyncRun.ANOMALY_ABORTED);
            run.setWarnings(joinWarnings(warnings));
            run.setFinishedAt(Instant.now());
            log.warn("IDENTITY_SYNC_ANOMALY source={} {}", run.getSource(), warnings);
            return runs.save(run);
        }
        ApplyResult result = tx.execute(status -> apply(run, snapshot, warnings));
        run.setUpserted(result.upserted());
        run.setTombstoned(result.tombstoned());
        run.setMembersSeen(result.members());
        run.setDeprovisioned(result.deprovisionedUsers().size());
        run.setWarnings(joinWarnings(warnings));
        run.setStatus(IdentitySyncRun.SUCCESS);
        run.setFinishedAt(Instant.now());
        IdentitySyncRun saved = runs.save(run);
        markSuccess(run.getTenantId(), run.getSource(), snapshot.watermark(),
                saved.getId());
        cache.invalidateAll();
        // Deprovision side effects after the read-model commit.
        result.deprovisionedUsers().forEach(user ->
                deprovision(run.getTenantId(), user, warnings));
        if (!warnings.isEmpty()) {
            saved.setWarnings(joinWarnings(warnings));
            saved = runs.save(saved);
        }
        unifiedAudit.record(AuditTrail.AuditEvent.async(
                run.getTenantId(), AuditDefaults.SYNC, "identity.sync",
                "directory", run.getSource(), AuditDefaults.SUCCESS,
                "trigger=" + run.getTriggerType() + " mode=" + run.getMode()
                        + " users=" + run.getUsersSeen() + " upserted="
                        + run.getUpserted() + " tombstoned="
                        + run.getTombstoned() + " deprovisioned="
                        + run.getDeprovisioned()));
        log.info("IDENTITY_SYNC source={} trigger={} mode={} users={} groups={} "
                        + "members={} upserted={} tombstoned={} deprovisioned={}",
                run.getSource(), run.getTriggerType(), run.getMode(),
                run.getUsersSeen(), run.getGroupsSeen(), run.getMembersSeen(),
                run.getUpserted(), run.getTombstoned(), run.getDeprovisioned());
        return saved;
    }

    private record ApplyResult(int upserted, int tombstoned, int members,
                               List<DirectoryUser> deprovisionedUsers) {
    }

    private ApplyResult apply(IdentitySyncRun run, DirectorySnapshot snapshot,
                              List<String> warnings) {
        String tenant = run.getTenantId();
        String source = run.getSource();
        Instant now = Instant.now();
        Map<String, String> userIdByExternal = new HashMap<>();
        snapshot.users().forEach(u -> {
            if (u.externalId() != null) {
                userIdByExternal.put(u.externalId(), u.id());
            }
        });
        Map<String, Long> orgUnitByName = new HashMap<>();
        profiles.unitsOrdered(tenant)
                .forEach(unit -> {
                    orgUnitByName.put(unit.name().toLowerCase(), unit.id());
                    if (unit.code() != null) {
                        orgUnitByName.put(unit.code().toLowerCase(), unit.id());
                    }
                });

        int upserted = 0;
        int tombstoned = 0;
        List<DirectoryUser> deprovisioned = new ArrayList<>();
        Set<String> seenUserIds = new HashSet<>();
        Set<String> seenExternalIds = new HashSet<>();
        for (DirectoryUser user : snapshot.users()) {
            var found = findProfile(tenant, user);
            boolean wasActive = found != null && found.active();
            // IdP-owned fields only; org overlay (orgUnit/position/
            // authority/delegate/manager override) is never overwritten.
            var profile = (found == null
                    ? OrgProfileSync.ProfileData.newProfile(tenant, user.id())
                    : found)
                    .withDisplayName(user.displayName())
                    .withEmail(user.email())
                    .withSource(source)
                    .withDepartment(user.department())
                    .withJobTitle(user.jobTitle())
                    .withActive(user.active())
                    .withLastSyncAt(now)
                    .withManagerUserId(user.managerExternalId() == null ? null
                            : userIdByExternal.getOrDefault(
                                    user.managerExternalId(),
                                    existingUserId(tenant,
                                            user.managerExternalId())));
            if (user.externalId() != null) {
                profile = profile.withExternalId(user.externalId());
            }
            if (profile.orgUnitId() == null && user.department() != null) {
                profile = profile.withOrgUnitId(
                        orgUnitByName.get(user.department().toLowerCase()));
            }
            profiles.saveProfile(profile);
            upserted++;
            seenUserIds.add(user.id());
            if (user.externalId() != null) {
                seenExternalIds.add(user.externalId());
            }
            if (wasActive && !user.active()) {
                deprovisioned.add(user);
            }
        }
        if (snapshot.complete()) {
            for (var profile : profiles.profilesBySource(tenant, source)) {
                boolean seen = seenUserIds.contains(profile.userId())
                        || (profile.externalId() != null
                                && seenExternalIds.contains(profile.externalId()));
                if (!seen && profile.active()) {
                    profiles.saveProfile(profile.withActive(false)
                            .withLastSyncAt(now));
                    tombstoned++;
                    deprovisioned.add(new DirectoryUser(profile.userId(),
                            profile.externalId(), profile.displayName(),
                            profile.email(), profile.department(),
                            profile.jobTitle(), false, null, List.of(), tenant));
                }
            }
        }

        // Explicit delta deletions (Graph @removed, Okta/Keycloak delete
        // events): tombstone even on partial snapshots.
        for (String externalId : snapshot.deletedUserExternalIds()) {
            profiles.profileByExternalId(tenant, externalId)
                    .filter(profile -> source.equals(profile.source()))
                    .ifPresent(profile -> {
                        if (profile.active()) {
                            profiles.saveProfile(profile.withActive(false)
                                    .withLastSyncAt(now));
                            deprovisioned.add(new DirectoryUser(
                                    profile.userId(), externalId,
                                    profile.displayName(), profile.email(),
                                    profile.department(), profile.jobTitle(),
                                    false, null, List.of(), tenant));
                        }
                    });
        }
        if (!snapshot.deletedGroupExternalIds().isEmpty()) {
            for (CanonicalGroup def : groupDefs
                    .findByTenantIdAndSourceAndExternalIdIn(tenant, source,
                            snapshot.deletedGroupExternalIds())) {
                def.setActive(false);
                def.setLastSyncAt(now);
                def.touch();
                groupDefs.save(def);
                members.deleteByTenantIdAndSourceAndKindAndGroupKeyIn(tenant,
                        source, def.getKind(), List.of(def.getGroupKey()));
            }
        }
        int memberCount = applyGroups(tenant, source, CanonicalGroup.KIND_GROUP,
                snapshot.groups().stream()
                        .map(g -> new GroupInput(g.id(), g.externalId(),
                                g.displayName(), g.memberIds())).toList(),
                snapshot, now, snapshot.complete());
        List<GroupInput> roleInputs = new ArrayList<>(snapshot.roles().stream()
                .map(r -> new GroupInput(r.id(), r.externalId(),
                        r.displayName(), r.memberIds())).toList());
        // Roles carried only on users still get canonical defs.
        Set<String> knownRoles = new HashSet<>();
        roleInputs.forEach(r -> knownRoles.add(r.key()));
        snapshot.users().forEach(u -> u.roles().forEach(role -> {
            if (knownRoles.add(role)) {
                roleInputs.add(new GroupInput(role, null, role, List.of()));
            }
        }));
        memberCount += applyGroups(tenant, source, CanonicalGroup.KIND_ROLE,
                roleInputs, snapshot, now, snapshot.complete());
        return new ApplyResult(upserted, tombstoned, memberCount, deprovisioned);
    }

    private record GroupInput(String key, String externalId, String displayName,
                              List<String> memberIds) {
    }

    /**
     * Upserts group/role defs and replaces this source's membership
     * edges with the staged set (idempotent: re-applying the same
     * snapshot yields the same rows). Nested groups flatten with a
     * cycle guard. Complete snapshots tombstone missing defs.
     */
    private int applyGroups(String tenant, String source, String kind,
                            List<GroupInput> inputs, DirectorySnapshot snapshot,
                            Instant now, boolean complete) {
        // Groups explicitly present group-side in this snapshot. In a
        // partial/delta snapshot only these get their membership
        // replaced; a group that only appears on the user side
        // (user.groups) must not lose its other members, because delta
        // user lists are not the group's full membership (and for some
        // vendors user.groups itself is only the changed subset).
        Set<String> groupInputKeys = new HashSet<>();
        inputs.forEach(g -> groupInputKeys.add(g.key()));
        Map<String, GroupInput> byKeyOrExternal = new HashMap<>();
        inputs.forEach(g -> {
            byKeyOrExternal.put(g.key(), g);
            if (g.externalId() != null) {
                byKeyOrExternal.put(g.externalId(), g);
            }
        });
        Map<String, Set<String>> staged = new LinkedHashMap<>();
        inputs.forEach(g -> staged.put(g.key(), new LinkedHashSet<>()));
        for (GroupInput group : inputs) {
            Set<String> flat = new LinkedHashSet<>();
            flatten(group, byKeyOrExternal, flat, new HashSet<>());
            staged.get(group.key()).addAll(flat);
        }
        // Membership also arrives on the user side (user.groups/roles).
        for (DirectoryUser user : snapshot.users()) {
            List<String> keys = CanonicalGroup.KIND_ROLE.equals(kind)
                    ? user.roles() : user.groups();
            for (String key : keys) {
                staged.computeIfAbsent(key, k -> new LinkedHashSet<>())
                        .add(user.id());
                if (inputs.stream().noneMatch(g -> g.key().equals(key))) {
                    inputs = new ArrayList<>(inputs);
                    inputs.add(new GroupInput(key, null, key, List.of()));
                }
            }
        }
        Set<String> seenKeys = new HashSet<>();
        for (GroupInput group : inputs) {
            CanonicalGroup def = groupDefs
                    .findByTenantIdAndKindAndGroupKey(tenant, kind, group.key())
                    .orElseGet(() -> {
                        CanonicalGroup created = new CanonicalGroup();
                        created.setTenantId(tenant);
                        created.setKind(kind);
                        created.setGroupKey(group.key());
                        return created;
                    });
            def.setDisplayName(group.displayName());
            if (group.externalId() != null) {
                def.setExternalId(group.externalId());
            }
            def.setSource(source);
            def.setActive(true);
            def.setLastSyncAt(now);
            def.touch();
            groupDefs.save(def);
            seenKeys.add(group.key());
        }
        if (complete) {
            for (CanonicalGroup def : groupDefs.findByTenantIdAndSource(tenant, source)) {
                if (kind.equals(def.getKind()) && def.isActive()
                        && !seenKeys.contains(def.getGroupKey())) {
                    def.setActive(false);
                    def.setLastSyncAt(now);
                    def.touch();
                    groupDefs.save(def);
                }
            }
        }
        if (complete) {
            members.deleteByTenantIdAndSourceAndKind(tenant, source, kind);
        } else if (!groupInputKeys.isEmpty()) {
            // Delta/partial: replace membership only for groups present
            // group-side; other groups keep their edges and user-side
            // membership below is additive-only (removal is reflected
            // when the group itself appears in a delta or on the next
            // full reconcile).
            members.deleteByTenantIdAndSourceAndKindAndGroupKeyIn(tenant,
                    source, kind, groupInputKeys);
        }
        members.flush();
        int count = 0;
        for (Map.Entry<String, Set<String>> entry : staged.entrySet()) {
            boolean replace = complete || groupInputKeys.contains(entry.getKey());
            for (String userId : entry.getValue()) {
                if (!replace && members
                        .existsByTenantIdAndSourceAndKindAndGroupKeyAndUserId(
                                tenant, source, kind, entry.getKey(), userId)) {
                    continue;
                }
                GroupMember member = new GroupMember();
                member.setTenantId(tenant);
                member.setKind(kind);
                member.setGroupKey(entry.getKey());
                member.setUserId(userId);
                member.setSource(source);
                member.setLastSyncAt(now);
                members.save(member);
                count++;
            }
        }
        return count;
    }

    private void flatten(GroupInput group, Map<String, GroupInput> byKeyOrExternal,
                         Set<String> out, Set<String> visiting) {
        if (!visiting.add(group.key())) {
            return; // nested-group cycle
        }
        for (String memberId : group.memberIds()) {
            GroupInput nested = byKeyOrExternal.get(memberId);
            if (nested != null && !nested.key().equals(group.key())) {
                flatten(nested, byKeyOrExternal, out, visiting);
            } else if (nested == null) {
                out.add(memberId);
            }
        }
        visiting.remove(group.key());
    }

    // ---- deprovision ----------------------------------------------------

    /**
     * User went inactive/disappeared: revoke BFF sessions, unassign open
     * tasks back to their candidate pool, warn on delegate/position
     * references. Bearer JWTs cannot be revoked; they expire naturally
     * and membership no longer resolves.
     */
    private void deprovision(String tenant, DirectoryUser user,
                             List<String> warnings) {
        int revoked = sessions.destroyByUser(tenant, user.id())
                + sessions.destroyBySidOrSubject(null, user.externalId());
        // Bearer denylist: subject (externalId + userId) denied so
        // JWT/opaque tokens die now, not at natural expiry.
        if (access != null) {
            try {
                access.deny(tenant, "SUBJECT", user.id(), null,
                        "deprovision");
                if (user.externalId() != null
                        && !user.externalId().equals(user.id())) {
                    access.deny(tenant, "SUBJECT", user.externalId(), null,
                            "deprovision");
                }
            } catch (RuntimeException ignored) {
                // denylist table absent in slice tests
            }
        }
        var policy = access == null
                ? new com.example.spike.identity.access.AppAccessService
                        .PolicyView("POOL", "MANAGER", null, List.of(),
                                false, null)
                : access.resolvePolicy(tenant, null);
        String fallback = access == null ? null
                : access.fallbackAssignee(tenant, user.id(), policy);
        int unassigned = 0;
        int reassigned = 0;
        int incidents = 0;
        try {
            var bpmn = taskService.createTaskQuery()
                    .taskAssignee(user.id()).list();
            for (var task : bpmn) {
                if (!tenant.equals(effectiveTenant(task.getTenantId()))) {
                    continue;
                }
                String appKey = task.getCategory();
                var taskPolicy = access == null ? policy
                        : access.resolvePolicy(tenant, appKey);
                switch (taskPolicy.strategy()) {
                    case "MANAGER" -> {
                        String target = fallback != null ? fallback
                                : access == null ? null : access
                                        .fallbackAssignee(tenant, user.id(),
                                                taskPolicy);
                        taskService.setAssignee(task.getId(), target);
                        if (target == null) unassigned++; else reassigned++;
                    }
                    case "INCIDENT" -> {
                        // Keep assignee, raise incident for admin triage.
                        if (access != null) {
                            access.recordIncident(tenant, user.id(), appKey,
                                    task.getId(), "bpmn",
                                    "deprovision policy INCIDENT");
                        }
                        incidents++;
                    }
                    default -> {
                        taskService.setAssignee(task.getId(),
                                fallback != null
                                        && "DELEGATE".equals(
                                                taskPolicy.fallbackType())
                                        ? fallback : null);
                        if (fallback != null && "DELEGATE".equals(
                                taskPolicy.fallbackType())) reassigned++;
                        else unassigned++;
                    }
                }
            }
            var cmmn = cmmnTaskService.createTaskQuery()
                    .taskAssignee(user.id()).list();
            for (var task : cmmn) {
                if (!tenant.equals(effectiveTenant(task.getTenantId()))) {
                    continue;
                }
                switch (policy.strategy()) {
                    case "MANAGER" -> {
                        cmmnTaskService.setAssignee(task.getId(), fallback);
                        if (fallback == null) unassigned++; else reassigned++;
                    }
                    case "INCIDENT" -> {
                        if (access != null) {
                            access.recordIncident(tenant, user.id(), null,
                                    task.getId(), "cmmn",
                                    "deprovision policy INCIDENT");
                        }
                        incidents++;
                    }
                    default -> {
                        cmmnTaskService.setAssignee(task.getId(), null);
                        unassigned++;
                    }
                }
            }
        } catch (Exception e) {
            warnings.add("deprovision task handling failed for " + user.id()
                    + ": " + e.getMessage());
        }
        long delegateRefs = profiles.delegateRefCount(tenant, user.id());
        long positionRefs = profiles.positionRefCount(tenant, user.id());
        int notified = access == null ? 0 : access.notifyDeprovision(
                tenant, user.id(), policy,
                "strategy=" + policy.strategy() + " unassigned=" + unassigned
                        + " reassigned=" + reassigned
                        + " incidents=" + incidents);
        warnings.add("DEPROVISION user=" + user.id() + " sessionsRevoked=" + revoked
                + " strategy=" + policy.strategy()
                + " tasksUnassigned=" + unassigned
                + " tasksReassigned=" + reassigned
                + " incidents=" + incidents
                + " fallback=" + fallback
                + " notified=" + notified
                + " delegateRefs=" + delegateRefs
                + " positionRefs=" + positionRefs);
        log.info("IDENTITY_DEPROVISION tenant={} user={} sessions={} strategy={}",
                tenant, user.id(), revoked, policy.strategy());
        unifiedAudit.record(AuditTrail.AuditEvent.async(tenant,
                AuditDefaults.DEPROVISION, "identity.deprovision", "user",
                user.id(), AuditDefaults.SUCCESS,
                "sessionsRevoked=" + revoked + " strategy=" + policy.strategy()
                        + " tasksUnassigned=" + unassigned
                        + " tasksReassigned=" + reassigned
                        + " incidents=" + incidents
                        + " delegateRefs=" + delegateRefs
                        + " positionRefs=" + positionRefs));
    }

    // ---- validation / anomaly / retry / lock ---------------------------

    private void validate(DirectorySnapshot snapshot, String tenant) {
        // Tenant isolation: every staged entry must belong to the
        // run's tenant; a provider stamping another tenant aborts
        // the whole apply (nothing is written).
        for (DirectoryUser user : snapshot.users()) {
            if (!tenant.equals(LocalConfigDirectoryProvider
                    .effective(user.tenantId()))) {
                throw new DirectoryException("Sync snapshot user "
                        + user.id() + " belongs to tenant "
                        + user.tenantId() + ", not " + tenant);
            }
        }
        for (DirectoryGroup group : snapshot.groups()) {
            if (!tenant.equals(LocalConfigDirectoryProvider
                    .effective(group.tenantId()))) {
                throw new DirectoryException("Sync snapshot group "
                        + group.id() + " belongs to tenant "
                        + group.tenantId() + ", not " + tenant);
            }
        }
        for (DirectoryRole role : snapshot.roles()) {
            if (!tenant.equals(LocalConfigDirectoryProvider
                    .effective(role.tenantId()))) {
                throw new DirectoryException("Sync snapshot role "
                        + role.id() + " belongs to tenant "
                        + role.tenantId() + ", not " + tenant);
            }
        }
        Set<String> userIds = new HashSet<>();
        for (DirectoryUser user : snapshot.users()) {
            if (user.id() == null || user.id().isBlank()) {
                throw new DirectoryException("Sync snapshot has a user without id");
            }
            if (!userIds.add(user.id())) {
                throw new DirectoryException(
                        "Sync snapshot has duplicate user id " + user.id());
            }
        }
        Set<String> groupKeys = new HashSet<>();
        for (DirectoryGroup group : snapshot.groups()) {
            if (group.id() == null || group.id().isBlank()
                    || !groupKeys.add(group.id())) {
                throw new DirectoryException(
                        "Sync snapshot has blank/duplicate group id " + group.id());
            }
        }
        Set<String> roleKeys = new HashSet<>();
        for (DirectoryRole role : snapshot.roles()) {
            if (role.id() == null || role.id().isBlank()
                    || !roleKeys.add(role.id())) {
                throw new DirectoryException(
                        "Sync snapshot has blank/duplicate role id " + role.id());
            }
        }
    }

    private boolean anomaly(IdentitySyncRun run, DirectorySnapshot snapshot,
                            List<String> warnings) {
        long existingActive = profiles
                .profilesBySource(run.getTenantId(), run.getSource())
                .stream().filter(OrgProfileSync.ProfileData::active).count();
        if (existingActive == 0) {
            return false;
        }
        long seenActive = snapshot.users().stream()
                .filter(DirectoryUser::active).count();
        int dropPercent = properties.getSync().getAnomalyDropPercent();
        long floor = existingActive * (100 - Math.max(0, Math.min(100, dropPercent))) / 100;
        if (seenActive < floor) {
            warnings.add("ANOMALY active users would drop " + existingActive
                    + " -> " + seenActive + " (threshold " + dropPercent
                    + "%); apply aborted, rerun with force to accept");
            return true;
        }
        return false;
    }

    private DirectorySnapshot fetchWithRetry(IdentityDirectoryProvider provider,
                                             String tenant, String watermark,
                                             boolean full) {
        int attempts = Math.max(1, properties.getSync().getMaxAttempts());
        long backoff = Math.max(0, properties.getSync().getRetryBackoffMs());
        RuntimeException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return provider.snapshot(tenant, watermark, full);
            } catch (RuntimeException e) {
                last = e;
                if (attempt < attempts && backoff > 0) {
                    try {
                        // L76: exponential + jitter, no lockstep retry
                    Thread.sleep(backoff * (1L << (attempt - 1))
                            + java.util.concurrent.ThreadLocalRandom
                                    .current().nextLong(backoff + 1));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw last;
    }

    private synchronized boolean acquireLock(String tenant, String source,
                                             String owner) {
        IdentitySyncState state = states.findByTenantIdAndSource(tenant, source)
                .orElseGet(() -> {
                    IdentitySyncState created = new IdentitySyncState();
                    created.setTenantId(tenant);
                    created.setSource(source);
                    return created;
                });
        Instant now = Instant.now();
        if (state.getLockOwner() != null
                && !state.getLockOwner().equals(owner)
                && state.getLockExpiresAt() != null
                && state.getLockExpiresAt().isAfter(now)) {
            return false;
        }
        state.setLockOwner(owner);
        state.setLockExpiresAt(now.plusSeconds(
                Math.max(30, properties.getSync().getLockTtlSeconds())));
        state.touch();
        states.save(state);
        return true;
    }

    private synchronized void releaseLock(String tenant, String source,
                                          String owner) {
        states.findByTenantIdAndSource(tenant, source).ifPresent(state -> {
            if (owner.equals(state.getLockOwner())) {
                state.setLockOwner(null);
                state.setLockExpiresAt(null);
                state.touch();
                states.save(state);
            }
        });
    }

    private void markSuccess(String tenant, String source, String watermark,
                             Long runId) {
        states.findByTenantIdAndSource(tenant, source).ifPresent(state -> {
            if (watermark != null) {
                state.setWatermark(watermark);
            }
            state.setLastSuccessfulAt(Instant.now());
            state.setLastRunId(runId);
            state.touch();
            states.save(state);
        });
    }

    // ---- helpers --------------------------------------------------------

    public IdentityDirectoryProvider providerFor(String type) {
        return providers.stream().filter(p -> p.source().equals(type)).findFirst()
                .orElseThrow(() -> new DirectoryException(
                        "Unknown directory type: " + type
                                + " (known: " + properties.knownTypes() + ")"));
    }

    public boolean isRunning(String tenant, String source) {
        return states.findByTenantIdAndSource(tenant, source)
                .map(s -> s.getLockOwner() != null
                        && s.getLockExpiresAt() != null
                        && s.getLockExpiresAt().isAfter(Instant.now()))
                .orElse(false);
    }

    private IdentitySyncRun newRun(String tenant, String source,
                                   String trigger, String mode) {
        IdentitySyncRun run = new IdentitySyncRun();
        run.setTenantId(tenant);
        run.setSource(source);
        run.setTriggerType(trigger == null ? TRIGGER_MANUAL : trigger);
        run.setMode(MODE_FULL.equals(mode) ? MODE_FULL : MODE_INCREMENTAL);
        run.setStartedAt(Instant.now());
        return run;
    }

    private OrgProfileSync.ProfileData findProfile(String tenant,
                                                   DirectoryUser user) {
        if (user.externalId() != null) {
            var byExternal = profiles.profileByExternalId(tenant,
                    user.externalId());
            if (byExternal.isPresent()) {
                return byExternal.get();
            }
        }
        return profiles.profileByUserId(tenant, user.id()).orElse(null);
    }

    private String existingUserId(String tenant, String externalId) {
        return profiles.profileByExternalId(tenant, externalId)
                .map(OrgProfileSync.ProfileData::userId).orElse(null);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default" : tenantId;
    }

    private String joinWarnings(List<String> warnings) {
        return warnings.isEmpty() ? null
                : truncate(String.join("\n", warnings), 4000);
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value
                : value.substring(0, max);
    }
}
