package com.example.spike.identity.application;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.EntraGraphDirectoryProvider;
import com.example.spike.identity.sync.CanonicalMembershipService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Resolves Entra groups overage (_claim_names/_claim_sources naming
 * groups, or hasGroups=true): the token carries no group list, so
 * authorities come from the canonical synced membership unioned with a
 * live Graph transitiveMemberOf lookup mapped through the
 * objectId->groupKey table. Results are cached briefly so Bearer
 * requests do not call Graph per request. Empty Optional = unresolved
 * (Graph not configured / failed and no canonical membership): the
 * caller stays unprivileged rather than silently privileged.
 */
@Service
public class EntraOverageService {
    private static final Logger LOG = LoggerFactory.getLogger(EntraOverageService.class);
    private static final long CACHE_SECONDS = 300;

    private record Cached(Set<String> groups, Instant expiresAt) {}

    private final EntraGraphDirectoryProvider entra;
    private final CanonicalMembershipService membership;
    private final DirectoryProperties directoryProperties;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public EntraOverageService(ObjectProvider<EntraGraphDirectoryProvider> entra,
                               CanonicalMembershipService membership,
                               DirectoryProperties directoryProperties) {
        this.entra = entra == null ? null : entra.getIfAvailable();
        this.membership = membership;
        this.directoryProperties = directoryProperties;
    }

    public EntraOverageService(EntraGraphDirectoryProvider entra,
                               CanonicalMembershipService membership,
                               DirectoryProperties directoryProperties) {
        this.entra = entra;
        this.membership = membership;
        this.directoryProperties = directoryProperties;
    }

    public Optional<Set<String>> resolve(String tenant, String user,
                                         String subject, String oid) {
        String key = tenant + "|" + (oid != null ? oid : user);
        Cached cached = cache.get(key);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return Optional.of(cached.groups());
        }
        Set<String> groups = new LinkedHashSet<>(
                membership.authoritiesForUser(tenant, user));
        boolean graphOk = false;
        String graphId = oid != null ? oid : subject != null && looksLikeGuid(subject)
                ? subject : user;
        if (entra != null && graphConfigured() && graphId != null) {
            try {
                groups.addAll(entra.groupKeysForUser(tenant, graphId));
                graphOk = true;
            } catch (RuntimeException e) {
                LOG.warn("Entra overage Graph lookup failed tenant={} user={}: {}",
                        tenant, user, e.getMessage());
            }
        }
        if (!graphOk && groups.isEmpty()) {
            return Optional.empty();
        }
        Set<String> result = Set.copyOf(groups);
        cache.put(key, new Cached(result, Instant.now().plusSeconds(CACHE_SECONDS)));
        LOG.info("Entra overage resolved tenant={} user={} groups={} graph={}",
                tenant, user, result.size(), graphOk);
        return Optional.of(result);
    }

    private boolean graphConfigured() {
        var cfg = directoryProperties.getEntra();
        return cfg.getClientId() != null && !cfg.getClientId().isBlank()
                && cfg.getClientSecretRef() != null
                && !cfg.getClientSecretRef().isBlank();
    }

    private boolean looksLikeGuid(String value) {
        return value != null && value.matches(
                "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }
}
