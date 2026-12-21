package com.example.spike.hub.application;

import java.util.List;
import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.identity.application.IdentityService;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import org.springframework.stereotype.Service;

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
    private final IdentityService identityService;
    private final UnifiedAuditService audit;

    public HubIdentityService(HubSupport support,
                              IdentityService identityService,
                              UnifiedAuditService audit) {
        this.support = support;
        this.identityService = identityService;
        this.audit = audit;
    }

    public Map<String, Object> identity(FormAccessControl.Identity identity) {
        String tenant = support.tenant(identity);
        return support.map(
                "tenantId", tenant,
                "tenants", List.of(support.map("id", tenant, "label", tenant)),
                "users", identityService.users(tenant).get("items"),
                "groups", identityService.groups(tenant).get("items"));
    }

    public Map<String, Object> audit(FormAccessControl.Identity identity,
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
            throw com.example.spike.hub.domain.HubException
                    .invalid(e.getMessage());
        }
        int capped = Math.min(limit, AuditDefaults.MAX_LIMIT);
        String wantedCategory;
        try {
            wantedCategory = AuditDefaults.requireCategory(category);
        } catch (IllegalArgumentException e) {
            throw com.example.spike.hub.domain.HubException
                    .invalid(e.getMessage());
        }
        List<UnifiedAuditService.AuditView> items = audit.query(tenant,
                new UnifiedAuditService.Query(wantedCategory, null, action, null,
                        null, null, fromInstant, toInstant, capped, offset));
        return support.map("items", items, "categories",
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
            throw com.example.spike.hub.domain.HubException
                    .invalid("Invalid date bound: " + value);
        }
    }
}
