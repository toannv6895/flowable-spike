package com.example.spike.identity.application;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code spike.identity.*} configuration. {@code mode} selects the
 * authentication mechanism: {@code dev-header} (default; the
 * X-User/X-Tenant/X-Groups stand-in, local dev only) or {@code oidc}
 * (Bearer JWT validated against {@code oidc.issuer-uri} /
 * {@code oidc.jwk-set-uri}, claims bridged to the same headers by the
 * security filter — see identity/infrastructure/security).
 * {@code users[i].*} / {@code groups[i].*} configure the directory
 * stand-in for the picker (see
 * {@link com.example.spike.identity.domain.IdentityDefaults}); empty
 * configuration falls back to the seed directory. Each entry carries a
 * {@code tenantId} (blank reads as the default tenant); the API only
 * returns the caller's tenant.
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

    /** Authentication mode: {@code dev-header} (default) or {@code oidc}. */
    public static final String MODE_DEV_HEADER = "dev-header";
    public static final String MODE_OIDC = "oidc";

    /** OIDC resource-server settings, used only when mode is {@code oidc}. */
    public static class Oidc {
        private String issuerUri;
        private String jwkSetUri;
        /** Required {@code aud} value; blank disables the audience check. */
        private String audience;
        /** Claim carrying the user id (dotted path allowed). */
        private String userClaim = "sub";
        /** Claim carrying groups: list, or space/comma separated string. */
        private String groupsClaim = "groups";
        /** Claim carrying the tenant id (dotted path allowed). */
        private String tenantClaim = "tenant_id";
        /** Tenant used when the tenant claim is absent; blank = reject 403. */
        private String defaultTenant;
        /** Ant-style paths reachable without a Bearer token in oidc mode. */
        private List<String> publicPaths = List.of(
                "/api/event-registry/webhooks/**", "/actuator/health");

        public String getIssuerUri() { return issuerUri; }
        public void setIssuerUri(String issuerUri) { this.issuerUri = issuerUri; }
        public String getJwkSetUri() { return jwkSetUri; }
        public void setJwkSetUri(String jwkSetUri) { this.jwkSetUri = jwkSetUri; }
        public String getAudience() { return audience; }
        public void setAudience(String audience) { this.audience = audience; }
        public String getUserClaim() { return userClaim; }
        public void setUserClaim(String userClaim) { this.userClaim = userClaim; }
        public String getGroupsClaim() { return groupsClaim; }
        public void setGroupsClaim(String groupsClaim) { this.groupsClaim = groupsClaim; }
        public String getTenantClaim() { return tenantClaim; }
        public void setTenantClaim(String tenantClaim) { this.tenantClaim = tenantClaim; }
        public String getDefaultTenant() { return defaultTenant; }
        public void setDefaultTenant(String defaultTenant) { this.defaultTenant = defaultTenant; }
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

    public boolean isOidcMode() {
        return MODE_OIDC.equalsIgnoreCase(mode == null ? "" : mode.trim());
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
