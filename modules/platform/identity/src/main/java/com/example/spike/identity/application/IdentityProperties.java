package com.example.spike.identity.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * {@code spike.identity.*} configuration. {@code mode} selects the
 * authentication mechanism: {@code dev-header} (the
 * X-User/X-Tenant/X-Groups stand-in, <b>dev profile only</b>) or
 * {@code oidc} (Bearer JWT validated against {@code oidc.issuer-uri} /
 * {@code oidc.jwk-set-uri}, claims bridged to the same headers by the
 * security filter — see identity/infrastructure/security).
 * {@code users[i].*} / {@code groups[i].*} configure the directory
 * stand-in for the picker (see
 * {@link com.example.spike.identity.api.IdentityDefaults}); empty
 * configuration falls back to the seed directory. Each entry carries a
 * {@code tenantId} (blank reads as the default tenant); the API only
 * returns the caller's tenant.
 *
 * <p>P0 fail-closed (DL-P0-01/02): profile {@code dev} is the default
 * profile, {@code prod} is production (profile group including
 * {@code postgres}), {@code postgres} alone is the DB profile.
 * {@link #validateStartup(Environment)} runs at startup: an unknown
 * mode fails in every profile (a typo must not fall back to
 * dev-header permit-all), dev-header outside the dev profile fails,
 * and production requires a Secure session cookie and no dev seed
 * directory. The mode is read from the environment property, not the
 * mutable field, so a DB-applied config cannot mask an env mode that
 * is invalid for the profile.
 */
@Component
@ConfigurationProperties(prefix = "spike.identity")
public class IdentityProperties {

    public static class User {
        private String id;
        private String label;
        private String email;
        private List<String> groups = List.of();
        private String tenantId;

        public User() {
        }

        public User(String id, String label, String email, List<String> groups, String tenantId) {
            this.id = id;
            this.label = label;
            this.email = email;
            this.groups = groups == null ? List.of() : groups;
            this.tenantId = tenantId;
        }

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public String getEmail() {
            return email;
        }

        public void setEmail(String email) {
            this.email = email;
        }

        public List<String> getGroups() {
            return groups;
        }

        public void setGroups(List<String> groups) {
            this.groups = groups == null ? List.of() : groups;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }
    }

    public static class Group {
        private String id;
        private String label;
        private String tenantId;

        public Group() {
        }

        public Group(String id, String label, String tenantId) {
            this.id = id;
            this.label = label;
            this.tenantId = tenantId;
        }

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }
    }

    /** Authentication mode: {@code dev-header} (dev profile only) or {@code oidc}. */
    public static final String MODE_DEV_HEADER = "dev-header";
    public static final String MODE_OIDC = "oidc";
    /** BFF session created by a SAML login (see BffSessionService). */
    public static final String AUTH_METHOD_SAML = "saml";
    public static final String AUTH_METHOD_OIDC = "oidc";
    public static final String AUTH_METHOD_BEARER = "bearer";

    /** IdP presets: claim/scope defaults only, one generic OIDC code path. */
    public static final String PRESET_GENERIC = "generic";
    public static final String PRESET_ENTRA = "entra";
    public static final String PRESET_KEYCLOAK = "keycloak";
    public static final String PRESET_OKTA = "okta";
    public static final String PRESET_WSO2 = "wso2";
    public static final String PRESET_COGNITO = "cognito";

    /**
     * OIDC settings, used only when mode is {@code oidc}. Resource-server
     * Bearer validation and the BFF Authorization Code + PKCE login share
     * this block. Claim names left blank fall back to the {@code preset}
     * defaults (see IdentityClaimMapper); endpoint URIs left blank come
     * from discovery ({@code discovery-uri} or
     * {@code issuer-uri + /.well-known/openid-configuration}).
     * {@code client-secret-ref} must be a {@code secret://} reference
     * resolved through the platform SecretResolver — a plain secret value
     * in configuration is rejected.
     */
    public static class Oidc {
        private String preset = PRESET_GENERIC;
        private String issuerUri;
        private String discoveryUri;
        private String jwkSetUri;
        private String authorizationUri;
        private String tokenUri;
        private String userInfoUri;
        private String endSessionUri;
        private String introspectionUri;
        private String revocationUri;
        /** Required {@code aud} value for Bearer tokens; blank disables. */
        private String audience;
        private String clientId;
        /** {@code secret://name} only; blank = public client (PKCE only). */
        private String clientSecretRef;
        /** Absolute redirect URI registered at the IdP for /callback. */
        private String redirectUri;
        private String postLogoutRedirectUri;
        /** Space/comma separated scopes; blank = preset default. */
        private String scopes;
        /** Claim carrying the user id (dotted path allowed); blank = preset. */
        private String userClaim;
        /** Stable subject claim for session/back-channel matching. */
        private String subjectClaim = "sub";
        /** Claim carrying groups: list, or space/comma separated string. */
        private String groupsClaim;
        /** Claim carrying roles/authorities, merged into groups. */
        private String rolesClaim;
        /** Claim carrying the tenant id (dotted path allowed). */
        private String tenantClaim;
        private String nameClaim;
        private String emailClaim;
        private String allowedFeaturesClaim;
        private String userDefinitionClaim;
        /** Tenant used when no tenant claim/mapping resolves; see mapper. */
        private String defaultTenant;
        /** Raw group value (e.g. Entra group object ID) -> group key. */
        private Map<String, String> groupMappings = new LinkedHashMap<>();
        /** Raw tenant claim value (e.g. Entra tid) -> tenant id. */
        private Map<String, String> tenantMappings = new LinkedHashMap<>();
        /** Accept opaque Bearer tokens via the introspection endpoint. */
        private boolean opaqueTokenIntrospection;
        /** BFF session cookie name / flags / lifetime. */
        private String sessionCookieName = "SPIKE_SESSION";
        private boolean sessionCookieSecure;
        private String sessionCookieSameSite = "Lax";
        private long sessionTtlSeconds = 8 * 60 * 60;
        /** Refresh the access token this many seconds before expiry. */
        private long refreshSkewSeconds = 30;
        /** Ant-style paths reachable without authentication in oidc mode. */
        private List<String> publicPaths = List.of(
                "/api/event-registry/webhooks/**", "/actuator/health",
                "/actuator/health/**",
                // Cross-instance promotion machine endpoint: own
                // Bearer + HMAC authentication, fail-closed.
                "/api/design/governance/inbound/promotions");

        public String getPreset() { return preset; }
        public void setPreset(String preset) { this.preset = preset; }
        public String getIssuerUri() { return issuerUri; }
        public void setIssuerUri(String issuerUri) { this.issuerUri = issuerUri; }
        public String getDiscoveryUri() { return discoveryUri; }
        public void setDiscoveryUri(String discoveryUri) { this.discoveryUri = discoveryUri; }
        public String getJwkSetUri() { return jwkSetUri; }
        public void setJwkSetUri(String jwkSetUri) { this.jwkSetUri = jwkSetUri; }
        public String getAuthorizationUri() { return authorizationUri; }
        public void setAuthorizationUri(String v) { this.authorizationUri = v; }
        public String getTokenUri() { return tokenUri; }
        public void setTokenUri(String tokenUri) { this.tokenUri = tokenUri; }
        public String getUserInfoUri() { return userInfoUri; }
        public void setUserInfoUri(String userInfoUri) { this.userInfoUri = userInfoUri; }
        public String getEndSessionUri() { return endSessionUri; }
        public void setEndSessionUri(String endSessionUri) { this.endSessionUri = endSessionUri; }
        public String getIntrospectionUri() { return introspectionUri; }
        public void setIntrospectionUri(String v) { this.introspectionUri = v; }
        public String getRevocationUri() { return revocationUri; }
        public void setRevocationUri(String revocationUri) { this.revocationUri = revocationUri; }
        public String getAudience() { return audience; }
        public void setAudience(String audience) { this.audience = audience; }
        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecretRef() { return clientSecretRef; }
        public void setClientSecretRef(String v) { this.clientSecretRef = v; }
        public String getRedirectUri() { return redirectUri; }
        public void setRedirectUri(String redirectUri) { this.redirectUri = redirectUri; }
        public String getPostLogoutRedirectUri() { return postLogoutRedirectUri; }
        public void setPostLogoutRedirectUri(String v) { this.postLogoutRedirectUri = v; }
        public String getScopes() { return scopes; }
        public void setScopes(String scopes) { this.scopes = scopes; }
        public String getUserClaim() { return userClaim; }
        public void setUserClaim(String userClaim) { this.userClaim = userClaim; }
        public String getSubjectClaim() { return subjectClaim; }
        public void setSubjectClaim(String subjectClaim) { this.subjectClaim = subjectClaim; }
        public String getGroupsClaim() { return groupsClaim; }
        public void setGroupsClaim(String groupsClaim) { this.groupsClaim = groupsClaim; }
        public String getRolesClaim() { return rolesClaim; }
        public void setRolesClaim(String rolesClaim) { this.rolesClaim = rolesClaim; }
        public String getTenantClaim() { return tenantClaim; }
        public void setTenantClaim(String tenantClaim) { this.tenantClaim = tenantClaim; }
        public String getNameClaim() { return nameClaim; }
        public void setNameClaim(String nameClaim) { this.nameClaim = nameClaim; }
        public String getEmailClaim() { return emailClaim; }
        public void setEmailClaim(String emailClaim) { this.emailClaim = emailClaim; }
        public String getAllowedFeaturesClaim() { return allowedFeaturesClaim; }
        public void setAllowedFeaturesClaim(String v) { this.allowedFeaturesClaim = v; }
        public String getUserDefinitionClaim() { return userDefinitionClaim; }
        public void setUserDefinitionClaim(String v) { this.userDefinitionClaim = v; }
        public String getDefaultTenant() { return defaultTenant; }
        public void setDefaultTenant(String defaultTenant) { this.defaultTenant = defaultTenant; }
        public Map<String, String> getGroupMappings() { return groupMappings; }
        public void setGroupMappings(Map<String, String> v) {
            this.groupMappings = v == null ? new LinkedHashMap<>() : v;
        }
        public Map<String, String> getTenantMappings() { return tenantMappings; }
        public void setTenantMappings(Map<String, String> v) {
            this.tenantMappings = v == null ? new LinkedHashMap<>() : v;
        }
        public boolean isOpaqueTokenIntrospection() { return opaqueTokenIntrospection; }
        public void setOpaqueTokenIntrospection(boolean v) { this.opaqueTokenIntrospection = v; }
        public String getSessionCookieName() { return sessionCookieName; }
        public void setSessionCookieName(String v) { this.sessionCookieName = v; }
        public boolean isSessionCookieSecure() { return sessionCookieSecure; }
        public void setSessionCookieSecure(boolean v) { this.sessionCookieSecure = v; }
        public String getSessionCookieSameSite() { return sessionCookieSameSite; }
        public void setSessionCookieSameSite(String v) { this.sessionCookieSameSite = v; }
        public long getSessionTtlSeconds() { return sessionTtlSeconds; }
        public void setSessionTtlSeconds(long v) { this.sessionTtlSeconds = v; }
        public long getRefreshSkewSeconds() { return refreshSkewSeconds; }
        public void setRefreshSkewSeconds(long v) { this.refreshSkewSeconds = v; }
        public List<String> getPublicPaths() { return publicPaths; }
        public void setPublicPaths(List<String> publicPaths) {
            this.publicPaths = publicPaths == null ? List.of() : publicPaths;
        }
    }

    private String mode = MODE_DEV_HEADER;
    private Oidc oidc = new Oidc();
    private List<User> users = List.of();
    private List<Group> groups = List.of();

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    /** Trimmed lower-case mode, {@code ""} when unset/blank. */
    public String normalizedMode() {
        return mode == null ? "" : mode.trim().toLowerCase();
    }

    public boolean isOidcMode() {
        return MODE_OIDC.equals(normalizedMode());
    }

    public boolean isDevHeaderMode() {
        return MODE_DEV_HEADER.equals(normalizedMode());
    }

    /** Closed mode set: anything else is a configuration error. */
    public boolean isKnownMode() {
        return isOidcMode() || isDevHeaderMode();
    }

    /**
     * True only for an explicit dev deployment. {@code prod} wins over
     * {@code dev} when both are active (contradictory operator input
     * fails closed); {@code dev,postgres} stays dev (dev identity on a
     * real DB is a legitimate test deployment).
     */
    public static boolean isDevProfile(Environment environment) {
        return environment != null
                && environment.acceptsProfiles(Profiles.of("dev"))
                && !environment.acceptsProfiles(Profiles.of("prod"));
    }

    /**
     * Production-grade deployment: {@code prod}, or {@code postgres}
     * without {@code dev} (the historical AWS/production DB profile
     * must not run with dev cookie/seed defaults either).
     */
    public static boolean isProductionProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        return environment.acceptsProfiles(Profiles.of("prod"))
                || (environment.acceptsProfiles(Profiles.of("postgres"))
                        && !isDevProfile(environment));
    }

    /**
     * Startup validation errors for the active profiles; empty = the
     * identity configuration may start. Pure: reads the environment
     * property for the mode so a runtime DB config applied to the
     * mutable field cannot hide an invalid env mode.
     */
    public List<String> startupErrors(Environment environment) {
        List<String> errors = new java.util.ArrayList<>();
        String envMode = environment == null ? null
                : environment.getProperty("spike.identity.mode");
        String effectiveMode = (envMode == null ? normalizedMode()
                : envMode.trim().toLowerCase());
        boolean dev = isDevProfile(environment);
        if (!MODE_OIDC.equals(effectiveMode)
                && !MODE_DEV_HEADER.equals(effectiveMode)) {
            errors.add("spike.identity.mode must be 'oidc' or "
                    + "'dev-header' (was '"
                    + (effectiveMode.isEmpty() ? "<blank>"
                            : effectiveMode)
                    + "'); fix SPIKE_IDENTITY_MODE — an unknown mode "
                    + "never falls back to dev-header");
        } else if (MODE_DEV_HEADER.equals(effectiveMode) && !dev) {
            errors.add("spike.identity.mode=dev-header is only allowed "
                    + "in the dev profile; run with "
                    + "SPRING_PROFILES_ACTIVE=prod and "
                    + "SPIKE_IDENTITY_MODE=oidc, or add the dev profile "
                    + "for a local/test deployment");
        }
        if (isProductionProfile(environment)) {
            if (!oidc.isSessionCookieSecure()) {
                errors.add("spike.identity.oidc.session-cookie-secure "
                        + "must be true in production "
                        + "(OIDC_SESSION_COOKIE_SECURE=true); the BFF "
                        + "session cookie is never sent without Secure "
                        + "outside dev");
            }
            String directoryType = environment.getProperty(
                    "spike.identity.directory.type", "local");
            if ("local".equalsIgnoreCase(directoryType.trim())
                    && hasDevSeedDirectory()) {
                errors.add("spike.identity.directory.type=local with "
                        + "the dev seed directory is not allowed in "
                        + "production; configure a real directory "
                        + "(IDENTITY_DIRECTORY_TYPE) or configure real "
                        + "spike.identity.users without the dev seed "
                        + "user");
            }
        }
        return errors;
    }

    /**
     * Dev seed directory still in effect: no configured user (the
     * local provider then falls back to the built-in seed users), or
     * the seed user with its design/hub groups.
     */
    private boolean hasDevSeedDirectory() {
        List<User> configured = users.stream()
                .filter(u -> u.getId() != null && !u.getId().isBlank())
                .toList();
        if (configured.isEmpty()) {
            return true;
        }
        return configured.stream().anyMatch(u -> "olivia"
                .equalsIgnoreCase(u.getId().trim())
                && u.getGroups() != null
                && (u.getGroups().contains("access-design")
                        || u.getGroups().contains("access-hub")));
    }

    /** Fail startup (never warn-and-continue) on invalid identity config. */
    public void validateStartup(Environment environment) {
        List<String> errors = startupErrors(environment);
        if (!errors.isEmpty()) {
            throw new IllegalStateException(
                    "Identity configuration is not allowed for the "
                            + "active profiles: "
                            + String.join("; ", errors));
        }
    }

    /** True when the BFF login (client id + redirect URI) is configured. */
    public boolean isBffLoginConfigured() {
        return isOidcMode()
                && oidc.getClientId() != null && !oidc.getClientId().isBlank()
                && oidc.getRedirectUri() != null
                && !oidc.getRedirectUri().isBlank();
    }

    public Oidc getOidc() {
        return oidc;
    }

    public void setOidc(Oidc oidc) {
        this.oidc = oidc == null ? new Oidc() : oidc;
    }

    public List<User> getUsers() {
        return users;
    }

    public void setUsers(List<User> users) {
        this.users = users == null ? List.of() : users;
    }

    public List<Group> getGroups() {
        return groups;
    }

    public void setGroups(List<Group> groups) {
        this.groups = groups == null ? List.of() : groups;
    }
}
