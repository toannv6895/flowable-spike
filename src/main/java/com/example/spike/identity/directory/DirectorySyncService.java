package com.example.spike.identity.directory;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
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
    private final UserProfileRepository profiles;
    private final DirectoryCache cache;

    public DirectorySyncService(DirectoryProperties properties,
                                List<IdentityDirectoryProvider> providers,
                                UserProfileRepository profiles, DirectoryCache cache) {
        this.properties = properties;
        this.providers = providers;
        this.profiles = profiles;
        this.cache = cache;
    }

    public record SyncResult(String source, String tenantId, int seen, int upserted, int tombstoned) {}

    @Scheduled(fixedDelayString = "${spike.identity.directory.sync.interval-ms:3600000}",
            initialDelayString = "${spike.identity.directory.sync.interval-ms:3600000}")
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
            UserProfile profile = find(tenant, user);
            if (profile == null) {
                profile = new UserProfile();
                profile.setTenantId(tenant);
                profile.setUserId(user.id());
            }
            profile.setDisplayName(user.displayName());
            profile.setEmail(user.email());
            profile.setExternalId(user.externalId());
            profile.setSource(source);
            profile.setDepartment(user.department());
            profile.setJobTitle(user.jobTitle());
            profile.setActive(user.active());
            profile.setLastSyncAt(now);
            profile.setManagerUserId(user.managerExternalId() == null ? null
                    : userIdByExternal.getOrDefault(user.managerExternalId(),
                            existingUserId(tenant, user.managerExternalId())));
            profile.touch();
            profiles.save(profile);
            upserted++;
            seenUserIds.add(user.id());
            if (user.externalId() != null) {
                seenExternalIds.add(user.externalId());
            }
        }
        int tombstoned = 0;
        for (UserProfile profile : profiles.findByTenantIdAndSource(tenant, source)) {
            boolean seen = seenUserIds.contains(profile.getUserId())
                    || (profile.getExternalId() != null && seenExternalIds.contains(profile.getExternalId()));
            if (!seen && profile.isActive()) {
                profile.setActive(false); // tombstone: keep row/history, block assignment
                profile.setLastSyncAt(now);
                profile.touch();
                profiles.save(profile);
                tombstoned++;
            }
        }
        cache.invalidateAll();
        return new SyncResult(source, tenant, users.size(), upserted, tombstoned);
    }

    private UserProfile find(String tenant, DirectoryUser user) {
        if (user.externalId() != null) {
            var byExternal = profiles.findByTenantIdAndExternalId(tenant, user.externalId());
            if (byExternal.isPresent()) {
                return byExternal.get();
            }
        }
        return profiles.findByTenantIdAndUserId(tenant, user.id()).orElse(null);
    }

    private String existingUserId(String tenant, String managerExternalId) {
        return profiles.findByTenantIdAndExternalId(tenant, managerExternalId)
                .map(UserProfile::getUserId).orElse(null);
    }

    public IdentityDirectoryProvider providerFor(String type) {
        return providers.stream().filter(p -> p.source().equals(type)).findFirst()
                .orElseThrow(() -> new DirectoryException("Unknown directory type: " + type
                        + " (known: " + properties.knownTypes() + ")"));
    }
}
