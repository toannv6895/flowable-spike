package com.example.spike.identity.directory;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code spike.identity.directory.*} — external directory (Entra Graph /
 * WSO2 SCIM2 query / LDAP) + SCIM 2.0 provisioning server. Secrets are
 * {@code secret://name} references only, resolved via the existing
 * SecretResolver; never put a raw secret here.
 */
@Component
@ConfigurationProperties(prefix = "spike.identity.directory")
public class DirectoryProperties {
    public static final String TYPE_LOCAL = "local";
    public static final String TYPE_ENTRA = "microsoft-graph";
    public static final String TYPE_WSO2 = "wso2-scim";
    public static final String TYPE_LDAP = "ldap";
    public static final String TYPE_SCIM = "scim";
    public static final String TYPE_KEYCLOAK = "keycloak";
    public static final String TYPE_OKTA = "okta";
    public static final String TYPE_COGNITO = "cognito";

    /** local (default) | microsoft-graph | wso2-scim | ldap | scim (read synced profiles). */
    private String type = TYPE_LOCAL;
    /** Tenant external entries belong to (one IdP directory = one tenant by default). */
    private String tenantId = "default";
    private long cacheTtlSeconds = 300;
    private Entra entra = new Entra();
    private Wso2 wso2 = new Wso2();
    private Ldap ldap = new Ldap();
    private Sync sync = new Sync();
    private Scim scim = new Scim();
    private Keycloak keycloak = new Keycloak();
    private Okta okta = new Okta();
    private Cognito cognito = new Cognito();

    public static class Entra {
        private String tenantId;                 // Entra tenant (GUID/domain)
        private String clientId;
        private String clientSecretRef;          // secret://...
        private String graphBaseUrl = "https://graph.microsoft.com/v1.0";
        private String tokenUrl;                 // default https://login.microsoftonline.com/{tenant}/oauth2/v2.0/token
        private String scope = "https://graph.microsoft.com/.default";
        /** OData $filter applied to /users, e.g. accountEnabled eq true. */
        private String userFilter;
        private String groupFilter;
        /** Base group object id: only transitive members are directory users. */
        private String baseGroupId;
        /** user id attribute: userPrincipalName (default) or id. */
        private String userIdAttribute = "userPrincipalName";
        private int pageSize = 100;
        /** Graph delta query for incremental sync (users+groups deltaLink). */
        private boolean deltaEnabled = true;
        /** Manager lookup via Graph $batch (20/request) instead of N+1. */
        private boolean managerBatch = true;
        public boolean isDeltaEnabled() { return deltaEnabled; } public void setDeltaEnabled(boolean v) { deltaEnabled = v; }
        public boolean isManagerBatch() { return managerBatch; } public void setManagerBatch(boolean v) { managerBatch = v; }
        public String getTenantId() { return tenantId; } public void setTenantId(String v) { tenantId = v; }
        public String getClientId() { return clientId; } public void setClientId(String v) { clientId = v; }
        public String getClientSecretRef() { return clientSecretRef; } public void setClientSecretRef(String v) { clientSecretRef = v; }
        public String getGraphBaseUrl() { return graphBaseUrl; } public void setGraphBaseUrl(String v) { graphBaseUrl = v; }
        public String getTokenUrl() { return tokenUrl; } public void setTokenUrl(String v) { tokenUrl = v; }
        public String getScope() { return scope; } public void setScope(String v) { scope = v; }
        public String getUserFilter() { return userFilter; } public void setUserFilter(String v) { userFilter = v; }
        public String getGroupFilter() { return groupFilter; } public void setGroupFilter(String v) { groupFilter = v; }
        public String getBaseGroupId() { return baseGroupId; } public void setBaseGroupId(String v) { baseGroupId = v; }
        public String getUserIdAttribute() { return userIdAttribute; } public void setUserIdAttribute(String v) { userIdAttribute = v; }
        public int getPageSize() { return pageSize; } public void setPageSize(int v) { pageSize = v; }
    }

    public static class Wso2 {
        /** e.g. https://host:9443/scim2 or https://host:9443/t/<tenant>/scim2 */
        private String baseUrl;
        private String tokenUrl;                 // https://host:9443/oauth2/token
        private String clientId;
        private String clientSecretRef;          // secret://...
        private String scope = "internal_user_mgt_list internal_group_mgt_view";
        /** Static bearer alternative to client credentials. secret://... */
        private String bearerTokenRef;
        private int pageSize = 100;
        /** Incremental via SCIM filter meta.lastModified gt watermark. */
        private boolean deltaEnabled = true;
        public boolean isDeltaEnabled() { return deltaEnabled; } public void setDeltaEnabled(boolean v) { deltaEnabled = v; }
        public String getBaseUrl() { return baseUrl; } public void setBaseUrl(String v) { baseUrl = v; }
        public String getTokenUrl() { return tokenUrl; } public void setTokenUrl(String v) { tokenUrl = v; }
        public String getClientId() { return clientId; } public void setClientId(String v) { clientId = v; }
        public String getClientSecretRef() { return clientSecretRef; } public void setClientSecretRef(String v) { clientSecretRef = v; }
        public String getScope() { return scope; } public void setScope(String v) { scope = v; }
        public String getBearerTokenRef() { return bearerTokenRef; } public void setBearerTokenRef(String v) { bearerTokenRef = v; }
        public int getPageSize() { return pageSize; } public void setPageSize(int v) { pageSize = v; }
    }

    public static class Ldap {
        private String url;                      // ldaps://host:636 (LDAPS required unless allowPlain)
        private boolean allowPlain = false;
        private String bindDn;
        private String bindPasswordRef;          // secret://...
        private String userBaseDn;
        private String userFilter = "(objectClass=person)";
        private String groupBaseDn;
        private String groupFilter = "(objectClass=groupOfNames)";
        private String userIdAttribute = "sAMAccountName";
        private String displayNameAttribute = "displayName";
        private String emailAttribute = "mail";
        private String departmentAttribute = "department";
        private String jobTitleAttribute = "title";
        private String managerAttribute = "manager";
        private String memberOfAttribute = "memberOf";
        private String groupNameAttribute = "cn";
        private String groupMemberAttribute = "member";
        /** AD userAccountControl bit 2 = disabled; blank disables the check. */
        private String accountControlAttribute = "userAccountControl";
        private boolean nestedGroups = true;
        /** RFC 2696 simple paged results page size (0 = no paging control). */
        private int pageSize = 500;
        /** AD uSNChanged delta seam; blank disables incremental filter. */
        private String usnAttribute = "uSNChanged";
        private boolean deltaEnabled = true;
        public int getPageSize() { return pageSize; } public void setPageSize(int v) { pageSize = v; }
        public String getUsnAttribute() { return usnAttribute; } public void setUsnAttribute(String v) { usnAttribute = v; }
        public boolean isDeltaEnabled() { return deltaEnabled; } public void setDeltaEnabled(boolean v) { deltaEnabled = v; }
        public String getUrl() { return url; } public void setUrl(String v) { url = v; }
        public boolean isAllowPlain() { return allowPlain; } public void setAllowPlain(boolean v) { allowPlain = v; }
        public String getBindDn() { return bindDn; } public void setBindDn(String v) { bindDn = v; }
        public String getBindPasswordRef() { return bindPasswordRef; } public void setBindPasswordRef(String v) { bindPasswordRef = v; }
        public String getUserBaseDn() { return userBaseDn; } public void setUserBaseDn(String v) { userBaseDn = v; }
        public String getUserFilter() { return userFilter; } public void setUserFilter(String v) { userFilter = v; }
        public String getGroupBaseDn() { return groupBaseDn; } public void setGroupBaseDn(String v) { groupBaseDn = v; }
        public String getGroupFilter() { return groupFilter; } public void setGroupFilter(String v) { groupFilter = v; }
        public String getUserIdAttribute() { return userIdAttribute; } public void setUserIdAttribute(String v) { userIdAttribute = v; }
        public String getDisplayNameAttribute() { return displayNameAttribute; } public void setDisplayNameAttribute(String v) { displayNameAttribute = v; }
        public String getEmailAttribute() { return emailAttribute; } public void setEmailAttribute(String v) { emailAttribute = v; }
        public String getDepartmentAttribute() { return departmentAttribute; } public void setDepartmentAttribute(String v) { departmentAttribute = v; }
        public String getJobTitleAttribute() { return jobTitleAttribute; } public void setJobTitleAttribute(String v) { jobTitleAttribute = v; }
        public String getManagerAttribute() { return managerAttribute; } public void setManagerAttribute(String v) { managerAttribute = v; }
        public String getMemberOfAttribute() { return memberOfAttribute; } public void setMemberOfAttribute(String v) { memberOfAttribute = v; }
        public String getGroupNameAttribute() { return groupNameAttribute; } public void setGroupNameAttribute(String v) { groupNameAttribute = v; }
        public String getGroupMemberAttribute() { return groupMemberAttribute; } public void setGroupMemberAttribute(String v) { groupMemberAttribute = v; }
        public String getAccountControlAttribute() { return accountControlAttribute; } public void setAccountControlAttribute(String v) { accountControlAttribute = v; }
        public boolean isNestedGroups() { return nestedGroups; } public void setNestedGroups(boolean v) { nestedGroups = v; }
    }

    public static class Keycloak {
        /** e.g. https://host:8443 (no /realms suffix). */
        private String baseUrl;
        private String realm = "master";
        private String clientId;
        private String clientSecretRef;          // secret://...
        private String username;
        private String passwordRef;              // secret://... (password grant fallback)
        private int pageSize = 100;
        /** Incremental via Admin Events API when enabled at the realm. */
        private boolean deltaEnabled = true;
        public boolean isDeltaEnabled() { return deltaEnabled; } public void setDeltaEnabled(boolean v) { deltaEnabled = v; }
        public String getBaseUrl() { return baseUrl; } public void setBaseUrl(String v) { baseUrl = v; }
        public String getRealm() { return realm; } public void setRealm(String v) { realm = v; }
        public String getClientId() { return clientId; } public void setClientId(String v) { clientId = v; }
        public String getClientSecretRef() { return clientSecretRef; } public void setClientSecretRef(String v) { clientSecretRef = v; }
        public String getUsername() { return username; } public void setUsername(String v) { username = v; }
        public String getPasswordRef() { return passwordRef; } public void setPasswordRef(String v) { passwordRef = v; }
        public int getPageSize() { return pageSize; } public void setPageSize(int v) { pageSize = v; }
    }

    public static class Okta {
        /** e.g. https://example.okta.com */
        private String baseUrl;
        private String apiTokenRef;              // secret://... SSWS token
        private int pageSize = 200;
        /** Incremental via System Log API since watermark. */
        private boolean deltaEnabled = true;
        public boolean isDeltaEnabled() { return deltaEnabled; } public void setDeltaEnabled(boolean v) { deltaEnabled = v; }
        public String getBaseUrl() { return baseUrl; } public void setBaseUrl(String v) { baseUrl = v; }
        public String getApiTokenRef() { return apiTokenRef; } public void setApiTokenRef(String v) { apiTokenRef = v; }
        public int getPageSize() { return pageSize; } public void setPageSize(int v) { pageSize = v; }
    }

    public static class Cognito {
        private String region;
        private String userPoolId;
        private String accessKeyRef;             // secret://... (blank = AWS default chain)
        private String secretKeyRef;             // secret://...
        private String endpoint;                 // override for tests/localstack
        private int pageSize = 60;
        public String getRegion() { return region; } public void setRegion(String v) { region = v; }
        public String getUserPoolId() { return userPoolId; } public void setUserPoolId(String v) { userPoolId = v; }
        public String getAccessKeyRef() { return accessKeyRef; } public void setAccessKeyRef(String v) { accessKeyRef = v; }
        public String getSecretKeyRef() { return secretKeyRef; } public void setSecretKeyRef(String v) { secretKeyRef = v; }
        public String getEndpoint() { return endpoint; } public void setEndpoint(String v) { endpoint = v; }
        public int getPageSize() { return pageSize; } public void setPageSize(int v) { pageSize = v; }
    }

    public static class Sync {
        private boolean enabled = false;
        /** Pull interval; 15 min default once enabled. */
        private long intervalMs = 900_000L;
        /** Daily full reconciliation cron (Spring cron, server zone). */
        private String reconcileCron = "0 30 2 * * *";
        private int maxAttempts = 3;
        private long retryBackoffMs = 1_000L;
        /** Abort apply when active users would drop by more than this %. */
        private int anomalyDropPercent = 50;
        /** Generic event/webhook trigger token: secret://... */
        private String eventTokenRef;
        private long lockTtlSeconds = 600;
        public boolean isEnabled() { return enabled; } public void setEnabled(boolean v) { enabled = v; }
        public long getIntervalMs() { return intervalMs; } public void setIntervalMs(long v) { intervalMs = v; }
        public String getReconcileCron() { return reconcileCron; } public void setReconcileCron(String v) { reconcileCron = v; }
        public int getMaxAttempts() { return maxAttempts; } public void setMaxAttempts(int v) { maxAttempts = v; }
        public long getRetryBackoffMs() { return retryBackoffMs; } public void setRetryBackoffMs(long v) { retryBackoffMs = v; }
        public int getAnomalyDropPercent() { return anomalyDropPercent; } public void setAnomalyDropPercent(int v) { anomalyDropPercent = v; }
        public String getEventTokenRef() { return eventTokenRef; } public void setEventTokenRef(String v) { eventTokenRef = v; }
        public long getLockTtlSeconds() { return lockTtlSeconds; } public void setLockTtlSeconds(long v) { lockTtlSeconds = v; }
    }

    public static class Scim {
        private boolean enabled = false;
        /** Provisioner bearer token reference: secret://scim-provisioner-token */
        private String provisionerTokenRef;
        /** Tenant this provisioner is bound to; blank = directory.tenantId. */
        private String tenantId;
        private int maxPageSize = 200;
        private int maxBulkOperations = 100;
        /** Additional provisioners, each bound to its own tenant. */
        private List<Provisioner> provisioners = List.of();
        public boolean isEnabled() { return enabled; } public void setEnabled(boolean v) { enabled = v; }
        public String getProvisionerTokenRef() { return provisionerTokenRef; } public void setProvisionerTokenRef(String v) { provisionerTokenRef = v; }
        public String getTenantId() { return tenantId; } public void setTenantId(String v) { tenantId = v; }
        public int getMaxPageSize() { return maxPageSize; } public void setMaxPageSize(int v) { maxPageSize = v; }
        public int getMaxBulkOperations() { return maxBulkOperations; } public void setMaxBulkOperations(int v) { maxBulkOperations = v; }
        public List<Provisioner> getProvisioners() { return provisioners; }
        public void setProvisioners(List<Provisioner> v) { provisioners = v == null ? List.of() : v; }

        public static class Provisioner {
            private String name;
            private String tokenRef;   // secret://...
            private String tenantId;
            public Provisioner() {}
            public Provisioner(String name, String tokenRef, String tenantId) {
                this.name = name; this.tokenRef = tokenRef; this.tenantId = tenantId;
            }
            public String getName() { return name; } public void setName(String v) { name = v; }
            public String getTokenRef() { return tokenRef; } public void setTokenRef(String v) { tokenRef = v; }
            public String getTenantId() { return tenantId; } public void setTenantId(String v) { tenantId = v; }
        }
    }

    public String getType() { return type; }
    public void setType(String v) { type = v; }
    public String normalizedType() { return type == null ? TYPE_LOCAL : type.trim().toLowerCase(); }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public long getCacheTtlSeconds() { return cacheTtlSeconds; }
    public void setCacheTtlSeconds(long v) { cacheTtlSeconds = v; }
    public Entra getEntra() { return entra; } public void setEntra(Entra v) { entra = v == null ? new Entra() : v; }
    public Wso2 getWso2() { return wso2; } public void setWso2(Wso2 v) { wso2 = v == null ? new Wso2() : v; }
    public Ldap getLdap() { return ldap; } public void setLdap(Ldap v) { ldap = v == null ? new Ldap() : v; }
    public Sync getSync() { return sync; } public void setSync(Sync v) { sync = v == null ? new Sync() : v; }
    public Scim getScim() { return scim; } public void setScim(Scim v) { scim = v == null ? new Scim() : v; }
    public Keycloak getKeycloak() { return keycloak; } public void setKeycloak(Keycloak v) { keycloak = v == null ? new Keycloak() : v; }
    public Okta getOkta() { return okta; } public void setOkta(Okta v) { okta = v == null ? new Okta() : v; }
    public Cognito getCognito() { return cognito; } public void setCognito(Cognito v) { cognito = v == null ? new Cognito() : v; }
    public List<String> knownTypes() { return List.of(TYPE_LOCAL, TYPE_ENTRA, TYPE_WSO2, TYPE_LDAP, TYPE_SCIM, TYPE_KEYCLOAK, TYPE_OKTA, TYPE_COGNITO); }
}
