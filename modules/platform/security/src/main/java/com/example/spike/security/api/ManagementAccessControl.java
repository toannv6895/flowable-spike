package com.example.spike.security.api;

import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Fail-closed gate for Design management endpoints (service definitions,
 * data objects/dictionary, master data). Identity headers stand in for
 * OIDC, matching SlaAccessControl/EventAccessControl semantics: an
 * identity without a design permission is forbidden — an empty identity
 * (no user/tenant/groups headers) is never internal/system (P0
 * DL-P0-03) and gets exactly the forbidden error a declared caller
 * without the permission gets. Writes/reads are forced into the
 * identity tenant instead of trusting a tenantId from the request body
 * or a tenant header (W3-SVC-1 / W3-DATA-1).
 */
@Component
public class ManagementAccessControl {

    public static final Set<String> DESIGN_PERMISSIONS =
            Set.of("access-design", "access-modeling-write", "admin");

    public record Identity(String userId, String tenantId, Set<String> groups) {
        /**
         * Header-derived identity is never system (P0 DL-P0-03/04);
         * kept returning {@code false} for signature compatibility,
         * like FormAccessControl. Internal system callers are an
         * in-process property and never reach this gate.
         */
        public boolean isSystem() {
            return false;
        }

        public String effectiveTenant(String defaultTenant) {
            return tenantId == null || tenantId.isBlank() ? defaultTenant : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        // Dedupe group trước parse LEGACY_SET_OF (group trùng là
        // nhiễu caller, không phải 403/500).
        String deduped = groupsHeader == null ? null
                : String.join(",", new java.util.LinkedHashSet<>(
                        java.util.Arrays.stream(groupsHeader.split(","))
                                .map(String::trim)
                                .filter(g -> !g.isEmpty())
                                .toList()));
        HeaderIdentity parsed = HeaderIdentity.parse(user, tenant,
                deduped, HeaderIdentity.Policy.LEGACY_SET_OF);
        return new Identity(parsed.userId(), parsed.tenantId(),
                HeaderIdentity.augmentedGroups(parsed.groups()));
    }

    public void requireDesign(Identity identity, Supplier<RuntimeException> forbidden) {
        if (identity.groups() != null
                && identity.groups().stream().anyMatch(DESIGN_PERMISSIONS::contains)) {
            return;
        }
        throw forbidden.get();
    }

    /**
     * Tenant a write lands in: always the identity tenant; a tenantId
     * in the body is never trusted (P0 DL-P0-03), including for an
     * empty identity (which the gate above rejects before any write).
     */
    public String tenantForWrite(Identity identity, String bodyTenant, String defaultTenant) {
        return identity.effectiveTenant(defaultTenant);
    }

    /** Tenant a management read is scoped to: always the identity tenant. */
    public String tenantForRead(Identity identity, String tenantHeader, String defaultTenant) {
        return identity.effectiveTenant(defaultTenant);
    }

}
