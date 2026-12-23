package com.example.spike.identity.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.mapping.GroupMappingService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Maps validated OIDC claims (ID token, access token, userinfo or
 * introspection response) to the platform identity. One generic mapper
 * for every IdP: the {@code preset} only supplies default claim names
 * and scopes (Entra/Keycloak/Okta/WSO2/generic, research 6.5), explicit
 * {@code spike.identity.oidc.*-claim} settings always win.
 *
 * <p>Groups and roles are merged into one group list (the permission
 * model downstream is group-based) with Flowable-style authority
 * prefixes understood anywhere in either claim: {@code GROUP_x} is
 * group {@code x}, {@code TENANT_x} selects tenant {@code x} instead
 * of becoming a group, {@code USER_DEFINITION_KEY_x} is exposed as
 * {@code userDefinitionKey} and carried in groups as
 * {@code user-definition-key:x}. Raw values are translated through
 * {@code group-mappings} (e.g. Entra group object ID to group key)
 * before and after prefix stripping. A leading {@code /} (Keycloak
 * group path) is stripped, keeping the rest of the path.
 *
 * <p>Tenant resolution order: {@code TENANT_} authority, then
 * {@code tenant-mappings} on the tenant claim, then configured
 * {@code default-tenant}, then the raw tenant claim value. No tenant
 * at all is 403 {@code IDENTITY_TENANT_MISSING}; no user claim is 401
 * {@code IDENTITY_USER_MISSING}. Entra groups overage
 * ({@code _claim_names} naming {@code groups}) sets
 * {@code groupsOverage}; resolution unions canonical synced membership
 * with a Graph transitiveMemberOf lookup through the objectId->groupKey
 * mapping table ({@link EntraOverageService}). Unresolved overage stays
 * unprivileged rather than silently privileged. Raw group values that
 * are Entra objectIds also resolve through that mapping table when no
 * config {@code group-mappings} entry covers them.
 */
@Component
public class IdentityClaimMapper {

    public static final String GROUP_PREFIX = "GROUP_";
    public static final String TENANT_PREFIX = "TENANT_";
    public static final String USER_DEFINITION_KEY_PREFIX =
            "USER_DEFINITION_KEY_";
    public static final String USER_DEFINITION_GROUP_PREFIX =
            "user-definition-key:";
    /** Legacy WSO2 local-claim URI, accepted as roles fallback. */
    public static final String WSO2_ROLE_CLAIM =
            "http://wso2.org/claims/role";

    public record MappedIdentity(String user, String subject, String tenant,
                                 List<String> groups, List<String> roles,
                                 String name, String email, String sid,
                                 List<String> allowedFeatures,
                                 String userDefinitionKey,
                                 boolean groupsOverage, String oid,
                                 String acr, List<String> amr,
                                 java.time.Instant authTime, String jti) {
    }

    /** Effective claim names + scopes after preset defaults are applied. */
    public record ClaimNames(String user, String subject, String groups,
                             String roles, String tenant, String name,
                             String email, String allowedFeatures,
                             String userDefinition, List<String> scopes) {
    }

    private final IdentityProperties properties;
    private final GroupMappingService groupMappings;
    private final EntraOverageService overage;

    @Autowired
    public IdentityClaimMapper(IdentityProperties properties,
                               ObjectProvider<GroupMappingService> groupMappings,
                               ObjectProvider<EntraOverageService> overage) {
        this.properties = properties;
        this.groupMappings = groupMappings == null ? null
                : groupMappings.getIfAvailable();
        this.overage = overage == null ? null : overage.getIfAvailable();
    }

    public IdentityClaimMapper(IdentityProperties properties) {
        this(properties, null, null);
    }

    public ClaimNames claimNames() {
        return claimNames(properties.getOidc());
    }

    /** Claim names for a specific tenant provider's OIDC settings. */
    public ClaimNames claimNames(IdentityProperties.Oidc oidc) {
        String preset = oidc.getPreset() == null ? ""
                : oidc.getPreset().trim().toLowerCase();
        // Preset defaults: user/groups/roles/tenant/scopes.
        String user = "sub";
        String groups = "groups";
        String roles = "roles";
        String tenant = "tenant_id";
        List<String> scopes = List.of("openid", "profile", "email");
        switch (preset) {
            case IdentityProperties.PRESET_ENTRA -> {
                user = "preferred_username";
                tenant = "tid";
                scopes = List.of("openid", "profile", "email",
                        "offline_access");
            }
            case IdentityProperties.PRESET_KEYCLOAK -> {
                user = "preferred_username";
                roles = "realm_access.roles";
            }
            case IdentityProperties.PRESET_OKTA -> {
                user = "preferred_username";
                scopes = List.of("openid", "profile", "email",
                        "offline_access");
            }
            case IdentityProperties.PRESET_WSO2 -> {
                tenant = "org_id";
                scopes = List.of("openid", "profile", "email", "groups",
                        "roles");
            }
            case IdentityProperties.PRESET_COGNITO -> {
                // AWS Cognito user pools: groups ride in the ID/access
                // token as cognito:groups (no groups scope exists);
                // tenant only via a custom attribute, so deployments
                // without one must set default-tenant.
                user = "cognito:username";
                groups = "cognito:groups";
                roles = "cognito:roles";
                tenant = "custom:tenant_id";
                scopes = List.of("openid", "profile", "email");
            }
            default -> {
                // generic: defaults above
            }
        }
        if (oidc.getScopes() != null && !oidc.getScopes().isBlank()) {
            scopes = List.of(oidc.getScopes().trim().split("[,\\s]+"));
        }
        return new ClaimNames(
                firstNonBlank(oidc.getUserClaim(), user),
                firstNonBlank(oidc.getSubjectClaim(), "sub"),
                firstNonBlank(oidc.getGroupsClaim(), groups),
                firstNonBlank(oidc.getRolesClaim(), roles),
                firstNonBlank(oidc.getTenantClaim(), tenant),
                firstNonBlank(oidc.getNameClaim(), "name"),
                firstNonBlank(oidc.getEmailClaim(), "email"),
                firstNonBlank(oidc.getAllowedFeaturesClaim(),
                        "allowed_features"),
                firstNonBlank(oidc.getUserDefinitionClaim(),
                        "user_definition_key"),
                scopes);
    }

    public MappedIdentity map(Map<String, Object> claims) {
        return map(claims, properties.getOidc());
    }

    /** Map claims under a specific tenant provider's settings. */
    public MappedIdentity map(Map<String, Object> claims,
                              IdentityProperties.Oidc oidc) {
        ClaimNames names = claimNames(oidc);
        String user = text(claims, names.user());
        if (user == null) {
            // Fall back to the stable subject before failing: several
            // IdPs omit preferred_username depending on scope release.
            user = text(claims, names.subject());
        }
        if (user == null) {
            throw new IdentityException(ErrorCodes.USER_MISSING, 401,
                    "Token has no '" + names.user() + "' claim");
        }
        String subject = text(claims, names.subject());
        Set<String> groups = new LinkedHashSet<>();
        Set<String> roles = new LinkedHashSet<>();
        String[] tenantFromAuthority = new String[1];
        String[] userDefinition = new String[1];
        for (String raw : values(claims, names.groups())) {
            addAuthority(oidc, groups, raw, tenantFromAuthority, userDefinition,
                    false, roles);
        }
        List<String> roleValues = values(claims, names.roles());
        if (roleValues.isEmpty()) {
            // WSO2/Asgardeo releases application roles under
            // application_roles when the roles claim is not released.
            roleValues = values(claims, "application_roles");
        }
        if (roleValues.isEmpty()
                && IdentityProperties.PRESET_WSO2.equalsIgnoreCase(
                        String.valueOf(oidc.getPreset()))) {
            roleValues = values(claims, WSO2_ROLE_CLAIM);
        }
        for (String raw : roleValues) {
            addAuthority(oidc, groups, raw, tenantFromAuthority, userDefinition,
                    true, roles);
        }
        String userDefinitionKey = firstNonBlank(
                text(claims, names.userDefinition()),
                firstNonBlank(text(claims, "userDefinitionKey"),
                        userDefinition[0]));
        if (userDefinitionKey != null) {
            groups.add(USER_DEFINITION_GROUP_PREFIX + userDefinitionKey);
        }
        String tenant = resolveTenant(oidc, claims, names, tenantFromAuthority[0]);
        if (tenant == null) {
            throw new IdentityException(ErrorCodes.TENANT_MISSING, 403,
                    "Token has no '" + names.tenant()
                            + "' claim and no default tenant is configured");
        }
        String name = text(claims, names.name());
        if (name == null) {
            String given = text(claims, "given_name");
            String family = text(claims, "family_name");
            name = given == null ? family
                    : family == null ? given : given + " " + family;
        }
        String email = text(claims, names.email());
        if (email == null) {
            String upn = firstNonBlank(text(claims, "upn"),
                    text(claims, "preferred_username"));
            email = upn != null && upn.contains("@") ? upn : null;
        }
        boolean overageFlag = groupsOverage(claims);
        String oid = text(claims, "oid");
        if (overageFlag && overage != null) {
            var resolved = overage.resolve(tenant, user, subject, oid);
            if (resolved.isPresent()) {
                groups.addAll(resolved.get());
                overageFlag = false;
            }
        }
        return new MappedIdentity(user, subject, tenant,
                List.copyOf(groups), List.copyOf(roles), name, email,
                text(claims, "sid"),
                allowedFeatures(claims, names),
                userDefinitionKey, overageFlag, oid,
                text(claims, "acr"), values(claims, "amr"),
                authTime(claims), text(claims, "jti"));
    }

    /** auth_time claim (epoch seconds or ISO instant), null absent. */
    static java.time.Instant authTime(Map<String, Object> claims) {
        Object v = claims.get("auth_time");
        if (v instanceof Number n) {
            return java.time.Instant.ofEpochSecond(n.longValue());
        }
        if (v != null && !String.valueOf(v).isBlank()) {
            try {
                return java.time.Instant.ofEpochSecond(
                        Long.parseLong(String.valueOf(v).trim()));
            } catch (NumberFormatException e) {
                try { return java.time.Instant.parse(String.valueOf(v).trim()); }
                catch (RuntimeException ignored) { return null; }
            }
        }
        return null;
    }

    private List<String> allowedFeatures(Map<String, Object> claims,
                                         ClaimNames names) {
        List<String> features = values(claims, names.allowedFeatures());
        return features.isEmpty()
                ? values(claims, "allowedFeatures") : features;
    }

    private String resolveTenant(IdentityProperties.Oidc oidc,
                                 Map<String, Object> claims,
                                 ClaimNames names, String fromAuthority) {
        if (fromAuthority != null) {
            return fromAuthority;
        }
        String raw = text(claims, names.tenant());
        if (raw != null) {
            String mapped = oidc.getTenantMappings().get(raw);
            if (mapped != null && !mapped.isBlank()) {
                return mapped.trim();
            }
        }
        // An application tenant claim present in the token wins
        // over the configured default; the default is only a
        // fallback for deployments whose IdP issues no tenant
        // claim. Otherwise every user collapses into the default
        // tenant and tenant isolation silently breaks (found live
        // with Cognito custom:tenant_id=tenant-b resolving to
        // default).
        //
        // IdP-scoped tenant identifiers (Entra tid, WSO2 org_id)
        // are not application tenant ids, though: unmapped, they
        // fall back to the configured default tenant
        // (single-tenant deployment, or a per-tenant provider
        // whose default is its own tenant) instead of landing the
        // user in a GUID-named tenant where canonical synced
        // membership never matches. With no default configured
        // the raw identifier stays the tenant, keeping isolation
        // per IdP organisation.
        if (raw != null && !raw.isBlank()) {
            if (isIdpScopedTenantClaim(names.tenant())
                    && !isMultiTenantIssuer(oidc.getIssuerUri())) {
                String fallback = blankToNull(oidc.getDefaultTenant());
                return fallback != null ? fallback : raw.trim();
            }
            return raw.trim();
        }
        return blankToNull(oidc.getDefaultTenant());
    }

    /** Tenant claims whose value identifies the IdP-side org. */
    private static boolean isIdpScopedTenantClaim(String claim) {
        return "tid".equals(claim) || "org_id".equals(claim);
    }

    /**
     * Multi-tenant IdP endpoints (Entra common/organizations/
     * consumers) accept tokens from any organisation: an unmapped
     * tid there must stay its own tenant, never collapse into the
     * configured default. The default fallback above is only for
     * a tenant-specific issuer, where the issuer itself already
     * pins the organisation. Multi-tenant deployments map tid via
     * tenantMappings.
     */
    private static boolean isMultiTenantIssuer(String issuerUri) {
        if (issuerUri == null) {
            return false;
        }
        String issuer = issuerUri.toLowerCase(java.util.Locale.ROOT);
        return issuer.contains("/common/")
                || issuer.contains("/organizations/")
                || issuer.contains("/consumers/")
                || issuer.endsWith("/common")
                || issuer.endsWith("/organizations")
                || issuer.endsWith("/consumers");
    }

    private void addAuthority(IdentityProperties.Oidc oidc, Set<String> groups,
                              String rawValue,
                              String[] tenant, String[] userDefinition,
                              boolean fromRoles, Set<String> roles) {
        String raw = blankToNull(rawValue);
        if (raw == null) {
            return;
        }
        String mapped = oidc.getGroupMappings().get(raw);
        if ((mapped == null || mapped.isBlank()) && groupMappings != null) {
            // Entra groups claim carries objectIds: resolve via mapping
            // table (tenant not resolved yet; unique-row lookup).
            mapped = groupMappings.lookup(oidc.getDefaultTenant(),
                    DirectoryProperties.TYPE_ENTRA, raw).orElse(null);
        }
        String value = mapped != null && !mapped.isBlank()
                ? mapped.trim() : raw;
        if (value.startsWith(TENANT_PREFIX)) {
            tenant[0] = blankToNull(
                    value.substring(TENANT_PREFIX.length()));
            return;
        }
        if (value.startsWith(USER_DEFINITION_KEY_PREFIX)) {
            userDefinition[0] = blankToNull(value.substring(
                    USER_DEFINITION_KEY_PREFIX.length()));
            return;
        }
        if (value.startsWith(GROUP_PREFIX)) {
            value = value.substring(GROUP_PREFIX.length());
        }
        if (value.startsWith("/")) {
            value = value.substring(1);
        }
        value = blankToNull(value);
        if (value == null) {
            return;
        }
        String remapped = oidc.getGroupMappings().get(value);
        if (remapped != null && !remapped.isBlank()) {
            value = remapped.trim();
        }
        groups.add(value);
        if (fromRoles) {
            roles.add(value);
        }
    }

    /**
     * Entra claim overage: _claim_names maps groups to a Graph source
     * (v2 tokens), or hasGroups=true (v1 tokens).
     */
    static boolean groupsOverage(Map<String, Object> claims) {
        Object claimNames = claims.get("_claim_names");
        if (claimNames instanceof Map<?, ?> map && map.containsKey("groups")) {
            return true;
        }
        Object hasGroups = claims.get("hasGroups");
        return Boolean.TRUE.equals(hasGroups)
                || "true".equalsIgnoreCase(String.valueOf(hasGroups));
    }

    /** Claim value at a dotted path as text; null when absent/blank. */
    public static String text(Map<String, Object> claims, String path) {
        Object value = claimValue(claims, path);
        return value == null || value instanceof Map
                || value instanceof Collection
                ? null : blankToNull(String.valueOf(value));
    }

    /** Claim value at a dotted path as a de-duplicated string list. */
    public static List<String> values(Map<String, Object> claims,
                                      String path) {
        Object value = claimValue(claims, path);
        Set<String> result = new LinkedHashSet<>();
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                String text = item == null ? null
                        : blankToNull(String.valueOf(item));
                if (text != null) {
                    result.add(text);
                }
            }
        } else if (value instanceof String text) {
            for (String item : text.split("[,\\s]+")) {
                String trimmed = blankToNull(item);
                if (trimmed != null) {
                    result.add(trimmed);
                }
            }
        } else if (value != null && !(value instanceof Map)) {
            result.add(String.valueOf(value));
        }
        return new ArrayList<>(result);
    }

    static Object claimValue(Map<String, Object> claims, String path) {
        if (claims == null || path == null || path.isBlank()) {
            return null;
        }
        // Exact key first: WSO2 legacy claim URIs contain dots/slashes.
        if (claims.containsKey(path)) {
            return claims.get(path);
        }
        Object current = claims;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
        }
        return current;
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static String firstNonBlank(String value, String fallback) {
        String trimmed = blankToNull(value);
        return trimmed != null ? trimmed : fallback;
    }
}
