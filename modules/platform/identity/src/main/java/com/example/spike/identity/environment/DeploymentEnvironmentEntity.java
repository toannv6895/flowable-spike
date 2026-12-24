package com.example.spike.identity.environment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * One deployment environment of a tenant (dev/test/prod or a custom
 * key): the subdomain prefix that routes to it
 * ({@code <hostPrefix>.<baseDomain>}), its own OIDC client/resource
 * configuration, role mapping and per-environment access groups.
 * The client secret is never stored here — only a
 * {@code secret://} reference into the tenant secret store
 * (write-only through the admin API).
 */
@Entity
@Table(name = "deployment_environment",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"host_prefix", "base_domain"}))
@IdClass(DeploymentEnvironmentEntity.Key.class)
public class DeploymentEnvironmentEntity {

    public static class Key implements Serializable {
        public String tenantId;
        public String envKey;

        public Key() {
        }

        public Key(String tenantId, String envKey) {
            this.tenantId = tenantId;
            this.envKey = envKey;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key
                    && Objects.equals(tenantId, key.tenantId)
                    && Objects.equals(envKey, key.envKey);
        }

        @Override
        public int hashCode() {
            return Objects.hash(tenantId, envKey);
        }
    }

    @Id @Column(name = "tenant_id")
    private String tenantId;
    @Id @Column(name = "env_key", length = 64)
    private String envKey;
    @Column(name = "display_name")
    private String displayName;
    @Column(name = "host_prefix", length = 63, nullable = false)
    private String hostPrefix;
    @Column(name = "base_domain", nullable = false)
    private String baseDomain;
    @Column(nullable = false)
    private boolean production;
    @Column(nullable = false)
    private boolean enabled = true;
    @Column(name = "oidc_issuer", length = 2048)
    private String oidcIssuer;
    @Column(name = "oidc_client_id")
    private String oidcClientId;
    @Column(name = "oidc_client_secret_ref", length = 512)
    private String oidcClientSecretRef;
    @Column(name = "oidc_redirect_uri", length = 2048)
    private String oidcRedirectUri;
    @Column(name = "oidc_scopes", length = 1024)
    private String oidcScopes;
    @Column(name = "oidc_audience")
    private String oidcAudience;
    @Column(name = "role_mapping_json", length = 100000)
    private String roleMappingJson;
    @Column(name = "access_groups", length = 4096)
    private String accessGroups;
    @Column(name = "admin_groups", length = 4096)
    private String adminGroups;
    @Column(nullable = false)
    private long version;
    @Column(name = "updated_by")
    private String updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
    @Column(name = "last_test_json", length = 100000)
    private String lastTestJson;

    public String host() {
        return hostPrefix + "." + baseDomain;
    }

    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId = v; }
    public String getEnvKey() { return envKey; }
    public void setEnvKey(String v) { this.envKey = v; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String v) { this.displayName = v; }
    public String getHostPrefix() { return hostPrefix; }
    public void setHostPrefix(String v) { this.hostPrefix = v; }
    public String getBaseDomain() { return baseDomain; }
    public void setBaseDomain(String v) { this.baseDomain = v; }
    public boolean isProduction() { return production; }
    public void setProduction(boolean v) { this.production = v; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { this.enabled = v; }
    public String getOidcIssuer() { return oidcIssuer; }
    public void setOidcIssuer(String v) { this.oidcIssuer = v; }
    public String getOidcClientId() { return oidcClientId; }
    public void setOidcClientId(String v) { this.oidcClientId = v; }
    public String getOidcClientSecretRef() {
        return oidcClientSecretRef;
    }
    public void setOidcClientSecretRef(String v) {
        this.oidcClientSecretRef = v;
    }
    public String getOidcRedirectUri() { return oidcRedirectUri; }
    public void setOidcRedirectUri(String v) {
        this.oidcRedirectUri = v;
    }
    public String getOidcScopes() { return oidcScopes; }
    public void setOidcScopes(String v) { this.oidcScopes = v; }
    public String getOidcAudience() { return oidcAudience; }
    public void setOidcAudience(String v) { this.oidcAudience = v; }
    public String getRoleMappingJson() { return roleMappingJson; }
    public void setRoleMappingJson(String v) {
        this.roleMappingJson = v;
    }
    public String getAccessGroups() { return accessGroups; }
    public void setAccessGroups(String v) { this.accessGroups = v; }
    public String getAdminGroups() { return adminGroups; }
    public void setAdminGroups(String v) { this.adminGroups = v; }
    public long getVersion() { return version; }
    public void setVersion(long v) { this.version = v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { this.updatedBy = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt = v; }
    public String getLastTestJson() { return lastTestJson; }
    public void setLastTestJson(String v) { this.lastTestJson = v; }
}
