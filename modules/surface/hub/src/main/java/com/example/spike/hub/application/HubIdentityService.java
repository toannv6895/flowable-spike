package com.example.spike.hub.application;

import java.util.List;
import java.util.Map;

import com.example.spike.identity.api.IdentityDirectory;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrailReader;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub identity + audit read views. Identity is read-only here: users
 * and groups of the caller's tenant from the existing directory
 * service, plus the caller tenant itself. Editing identity stays in
 * the Identity admin panel behind its own gate; {@code access-hub}
 * grants no identity write.
 */
@Service
public class HubIdentityService {

    private final HubSupport support;
    private final IdentityDirectory identityService;
    private final AuditTrailReader audit;

    public HubIdentityService(HubSupport support,
                              IdentityDirectory identityService,
                              AuditTrailReader audit) {
        this.support = support;
        this.identityService = identityService;
        this.audit = audit;
    }

    public Map<String, Object> identity(HeaderAccessService.Identity identity) {
        String tenant = support.tenant(identity);
        return support.map(
                "tenantId", tenant,
                "tenants", List.of(support.map("id", tenant, "label", tenant)),
                "users", identityService.users(tenant).get("items"),
                "groups", identityService.groups(tenant).get("items"));
    }

    public Map<String, Object> audit(HeaderAccessService.Identity identity,
                                     String category, String action,
                                     String from, String to,
                                     int limit, int offset) {
        String tenant = support.tenant(identity);
        // Date bounds are honoured here like every other audit
        // endpoint (wave1b adv-6 retest): a reversed or malformed
        // range is 400, never silently ignored into an unfiltered
        // 200, and a valid range actually filters the query.
        java.time.Instant fromInstant = parseBound(from);
        java.time.Instant toInstant = parseBound(to);
        try {
            AuditDefaults.requirePage(limit, offset);
            AuditDefaults.requireRange(fromInstant, toInstant);
        } catch (IllegalArgumentException e) {
            throw com.example.spike.hub.api.HubException
                    .invalid(e.getMessage());
        }
        int capped = Math.min(limit, AuditDefaults.MAX_LIMIT);
        String wantedCategory;
        try {
            wantedCategory = AuditDefaults.requireCategory(category);
        } catch (IllegalArgumentException e) {
            throw com.example.spike.hub.api.HubException
                    .invalid(e.getMessage());
        }
        // Probe one row past the cap so a capped page reports
        // hasMore instead of looking like the whole trail.
        List<AuditTrailReader.AuditView> probed = audit.query(tenant,
                new AuditTrailReader.Query(wantedCategory, null, action, null,
                        null, null, fromInstant, toInstant, capped + 1,
                        offset));
        boolean hasMore = probed.size() > capped;
        List<AuditTrailReader.AuditView> items = hasMore
                ? probed.subList(0, capped) : probed;
        return support.map("items", items, "hasMore", hasMore,
                "limit", capped, "offset", offset, "categories",
                AuditDefaults.CATEGORIES.stream().sorted().toList());
    }

    /** Strict bound: a malformed date is 400, never a widened query. */
    private static java.time.Instant parseBound(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return java.time.Instant.parse(value.trim());
        } catch (RuntimeException e) {
            throw com.example.spike.hub.api.HubException
                    .invalid("Invalid date bound: " + value);
        }
    }
}
