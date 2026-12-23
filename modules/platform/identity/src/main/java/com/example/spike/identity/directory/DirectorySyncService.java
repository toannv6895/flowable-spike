package com.example.spike.identity.directory;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.org.api.OrgProfileSync;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Syncs the configured external directory into Org UserProfile read model:
 * upsert by (tenant, externalId) then (tenant, userId); manager external id
 * resolved to the manager's business id within the batch; profiles from the
 * same source that disappear are tombstoned (active=false, kept for task
 * history) instead of deleted. Position/authority/delegate stay local.
 */
@Service
public class DirectorySyncService {
    private static final Logger log = LoggerFactory.getLogger(DirectorySyncService.class);

    private final DirectoryProperties properties;
    private final List<IdentityDirectoryProvider> providers;
    private final OrgProfileSync profiles;
    private final DirectoryCache cache;

    public DirectorySyncService(DirectoryProperties properties,
                                List<IdentityDirectoryProvider> providers,
                                OrgProfileSync profiles, DirectoryCache cache) {
        this.properties = properties;
        this.providers = providers;
        this.profiles = profiles;
        this.cache = cache;
    }

    public record SyncResult(String source, String tenantId, int seen, int upserted, int tombstoned) {}

    /**
     * Scheduling moved to IdentitySyncEngine (canonical user/group/role
     * sync); this legacy user-only path stays for direct callers/tests.
     */
    public void scheduledSync() {
        if (!properties.getSync().isEnabled()
                || DirectoryProperties.TYPE_LOCAL.equals(properties.normalizedType())
                || DirectoryProperties.TYPE_SCIM.equals(properties.normalizedType())) {
            return;
        }
        try {
            SyncResult result = syncNow();
            log.info("DIRECTORY_SYNC source={} tenant={} seen={} upserted={} tombstoned={}",
                    result.source(), result.tenantId(), result.seen(), result.upserted(), result.tombstoned());
        } catch (Exception e) {
            log.warn("DIRECTORY_SYNC_FAILED source={} error={}", properties.normalizedType(), e.getMessage());
        }
    }

    @Transactional
    public SyncResult syncNow() {
        IdentityDirectoryProvider provider = providerFor(properties.normalizedType());
        String tenant = LocalConfigDirectoryProvider.effective(properties.getTenantId());
        List<DirectoryUser> users = provider.listUsers(tenant);
        return syncUsers(provider.source(), tenant, users);
    }

    @Transactional
    public SyncResult syncUsers(String source, String tenantId, List<DirectoryUser> users) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        Instant now = Instant.now();
        Map<String, String> userIdByExternal = new HashMap<>();
        users.forEach(u -> {
            if (u.externalId() != null) {
                userIdByExternal.put(u.externalId(), u.id());
            }
        });
        Set<String> seenExternalIds = new HashSet<>();
        Set<String> seenUserIds = new HashSet<>();
        int upserted = 0;
        for (DirectoryUser user : users) {
            var found = find(tenant, user);
            var profile = (found == null
                    ? OrgProfileSync.ProfileData.newProfile(tenant, user.id())
                    : found)
                    .withDisplayName(user.displayName())
                    .withEmail(user.email())
                    .withExternalId(user.externalId())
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
            profiles.saveProfile(profile);
            upserted++;
            seenUserIds.add(user.id());
            if (user.externalId() != null) {
                seenExternalIds.add(user.externalId());
            }
        }
        int tombstoned = 0;
        for (var profile : profiles.profilesBySource(tenant, source)) {
            boolean seen = seenUserIds.contains(profile.userId())
                    || (profile.externalId() != null && seenExternalIds.contains(profile.externalId()));
            if (!seen && profile.active()) {
                // tombstone: keep row/history, block assignment
                profiles.saveProfile(profile.withActive(false)
                        .withLastSyncAt(now));
                tombstoned++;
            }
        }
        cache.invalidateAll();
        return new SyncResult(source, tenant, users.size(), upserted, tombstoned);
    }

    private OrgProfileSync.ProfileData find(String tenant, DirectoryUser user) {
        if (user.externalId() != null) {
            var byExternal = profiles.profileByExternalId(tenant, user.externalId());
            if (byExternal.isPresent()) {
                return byExternal.get();
            }
        }
        return profiles.profileByUserId(tenant, user.id()).orElse(null);
    }

    private String existingUserId(String tenant, String managerExternalId) {
        return profiles.profileByExternalId(tenant, managerExternalId)
                .map(OrgProfileSync.ProfileData::userId).orElse(null);
    }

    public IdentityDirectoryProvider providerFor(String type) {
        return providers.stream().filter(p -> p.source().equals(type)).findFirst()
                .orElseThrow(() -> new DirectoryException("Unknown directory type: " + type
                        + " (known: " + properties.knownTypes() + ")"));
    }
}
