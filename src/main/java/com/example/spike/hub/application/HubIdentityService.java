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
                                     int limit, int offset) {
        String tenant = support.tenant(identity);
        int capped = Math.max(1, Math.min(limit, AuditDefaults.MAX_LIMIT));
        List<UnifiedAuditService.AuditView> items = audit.query(tenant,
                new UnifiedAuditService.Query(category, null, action, null,
                        null, null, null, null, capped, Math.max(0, offset)));
        return support.map("items", items, "categories",
                AuditDefaults.CATEGORIES.stream().sorted().toList());
    }
}
