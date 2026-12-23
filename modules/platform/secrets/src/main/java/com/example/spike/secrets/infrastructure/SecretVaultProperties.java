package com.example.spike.secrets.infrastructure;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * External secret-store configuration ({@code spike.secrets.*}).
 * Bootstrap credentials are themselves only env names or
 * {@code secret://env/NAME} / legacy {@code secret://name} references
 * resolved from the environment — never plain values in properties.
 */
@Component
@ConfigurationProperties(prefix = "spike.secrets")
public class SecretVaultProperties {

    private long cacheTtlSeconds = 300;
    private final TenantScope tenantScope = new TenantScope();
    /**
     * Operator-registered bindings for tenant-authored references:
     * {@code spike.secrets.bindings.<tenant>.<purpose>.<name>.ref}
     * plus {@code .destinations} (comma-separated exact
     * scheme://host[:port] list; empty only for channel-inbound).
     * Purpose is written kebab-case ({@code service-auth},
     * {@code channel-outbound}, ...). A tenant-authored
     * {@code secret://<name>} with no matching binding fails closed
     * outside dev.
     */
    private Map<String, Map<String, Map<String, Binding>>> bindings =
            new LinkedHashMap<>();
    private final Vault vault = new Vault();
    private final Aws aws = new Aws();
    private final Azure azure = new Azure();

    public static class Vault {
        private boolean enabled;
        private String address;
        /** Env var name or secret:// reference holding the Vault token. */
        private String tokenRef;
        private String mount = "secret";
        private String pathPrefix = "";
        private String namespace;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { enabled = v; }
        public String getAddress() { return address; }
        public void setAddress(String v) { address = v; }
        public String getTokenRef() { return tokenRef; }
        public void setTokenRef(String v) { tokenRef = v; }
        public String getMount() { return mount; }
        public void setMount(String v) { mount = v; }
        public String getPathPrefix() { return pathPrefix; }
        public void setPathPrefix(String v) { pathPrefix = v; }
        public String getNamespace() { return namespace; }
        public void setNamespace(String v) { namespace = v; }
    }

    public static class Aws {
        private boolean enabled;
        private String region;
        private String endpoint;
        private String accessKeyRef;
        private String secretKeyRef;
        private String sessionTokenRef;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { enabled = v; }
        public String getRegion() { return region; }
        public void setRegion(String v) { region = v; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String v) { endpoint = v; }
        public String getAccessKeyRef() { return accessKeyRef; }
        public void setAccessKeyRef(String v) { accessKeyRef = v; }
        public String getSecretKeyRef() { return secretKeyRef; }
        public void setSecretKeyRef(String v) { secretKeyRef = v; }
        public String getSessionTokenRef() { return sessionTokenRef; }
        public void setSessionTokenRef(String v) { sessionTokenRef = v; }
    }

    public static class Azure {
        private boolean enabled;
        private String vaultUrl;
        private String tenantId;
        private String clientId;
        private String clientSecretRef;
        /** Pre-obtained bearer token reference (managed identity sidecar). */
        private String accessTokenRef;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { enabled = v; }
        public String getVaultUrl() { return vaultUrl; }
        public void setVaultUrl(String v) { vaultUrl = v; }
        public String getTenantId() { return tenantId; }
        public void setTenantId(String v) { tenantId = v; }
        public String getClientId() { return clientId; }
        public void setClientId(String v) { clientId = v; }
        public String getClientSecretRef() { return clientSecretRef; }
        public void setClientSecretRef(String v) { clientSecretRef = v; }
        public String getAccessTokenRef() { return accessTokenRef; }
        public void setAccessTokenRef(String v) { accessTokenRef = v; }
    }

    /** Tenant-scope enforcement switch (see PlatformSecretResolver). */
    public static class TenantScope {
        /** Null = by profile (dev off, everywhere else on). */
        private Boolean enforce;
        public Boolean getEnforce() { return enforce; }
        public void setEnforce(Boolean v) { enforce = v; }
    }

    /** One operator binding: backend ref + exact destinations. */
    public static class Binding {
        private String ref;
        private String destinations;
        public String getRef() { return ref; }
        public void setRef(String v) { ref = v; }
        public String getDestinations() { return destinations; }
        public void setDestinations(String v) { destinations = v; }
    }

    public long getCacheTtlSeconds() { return cacheTtlSeconds; }
    public TenantScope getTenantScope() { return tenantScope; }
    public Map<String, Map<String, Map<String, Binding>>> getBindings() {
        return bindings;
    }
    public void setBindings(
            Map<String, Map<String, Map<String, Binding>>> v) {
        bindings = v == null ? new LinkedHashMap<>() : v;
    }
    public void setCacheTtlSeconds(long v) { cacheTtlSeconds = v; }
    public Vault getVault() { return vault; }
    public Aws getAws() { return aws; }
    public Azure getAzure() { return azure; }
}
