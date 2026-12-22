package com.example.spike.serviceregistry.application;

import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

/**
 * Fail-closed gate for Design management endpoints (service definitions,
 * data objects/dictionary, master data). Identity headers stand in for
 * OIDC, matching SlaAccessControl/EventAccessControl semantics: no
 * identity headers at all means internal/system; an identity without a
 * design permission is forbidden, and writes are forced into the
 * identity tenant instead of trusting a tenantId from the request body
 * (W3-SVC-1 / W3-DATA-1).
 */
@Component
public class ManagementAccessControl {

    public static final Set<String> DESIGN_PERMISSIONS =
            Set.of("access-design", "access-modeling-write", "admin");

    public record Identity(String userId, String tenantId, Set<String> groups) {
        public boolean isSystem() {
            return userId == null && tenantId == null && (groups == null || groups.isEmpty());
        }

        public String effectiveTenant(String defaultTenant) {
            return tenantId == null || tenantId.isBlank() ? defaultTenant : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : Set.of(groupsHeader.split("\\s*,\\s*"));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    public void requireDesign(Identity identity, Supplier<RuntimeException> forbidden) {
        if (identity.isSystem()
                || identity.groups().stream().anyMatch(DESIGN_PERMISSIONS::contains)) {
            return;
        }
        throw forbidden.get();
    }

    /** Tenant a write lands in: identity tenant wins over the body. */
    public String tenantForWrite(Identity identity, String bodyTenant, String defaultTenant) {
        if (!identity.isSystem()) {
            return identity.effectiveTenant(defaultTenant);
        }
        return bodyTenant == null || bodyTenant.isBlank() ? defaultTenant : bodyTenant;
    }

    /** Tenant a management read is scoped to. */
    public String tenantForRead(Identity identity, String tenantHeader, String defaultTenant) {
        if (!identity.isSystem()) {
            return identity.effectiveTenant(defaultTenant);
        }
        return tenantHeader == null || tenantHeader.isBlank() ? defaultTenant : tenantHeader;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
