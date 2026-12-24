package com.example.spike.identity.admin;

import com.example.spike.identity.application.IdentityProperties;

/** Admin-editable Identity provider settings. Secret is a reference only. */
public record IdentityProviderSettings(
        String mode, String preset, String issuerUri, String discoveryUri,
        String jwkSetUri, String authorizationUri, String tokenUri,
        String userInfoUri, String endSessionUri, String introspectionUri,
        String audience, String clientId, String clientSecretRef,
        String redirectUri, String postLogoutRedirectUri, String scopes,
        String userClaim, String groupsClaim, String rolesClaim,
        String tenantClaim, String nameClaim, String emailClaim,
        String defaultTenant, boolean opaqueTokenIntrospection,
        String emailDomains, String orgHandle, String directoryType,
        String directoryBaseUrl, String directoryRealm,
        String directoryTokenUrl, String directoryClientId,
        String directoryClientSecretRef, String directoryUsername,
        String directoryPasswordRef, String directoryApiTokenRef,
        String directoryRegion, String directoryUserPoolId,
        String directoryAccessKeyRef, String directorySecretKeyRef) {

    /** Pre-directory-config arity, kept for stored JSON / callers. */
    public IdentityProviderSettings(
            String mode, String preset, String issuerUri,
            String discoveryUri, String jwkSetUri,
            String authorizationUri, String tokenUri, String userInfoUri,
            String endSessionUri, String introspectionUri, String audience,
            String clientId, String clientSecretRef, String redirectUri,
            String postLogoutRedirectUri, String scopes, String userClaim,
            String groupsClaim, String rolesClaim, String tenantClaim,
            String nameClaim, String emailClaim, String defaultTenant,
            boolean opaqueTokenIntrospection, String emailDomains,
            String orgHandle, String directoryType) {
        this(mode, preset, issuerUri, discoveryUri, jwkSetUri,
                authorizationUri, tokenUri, userInfoUri, endSessionUri,
                introspectionUri, audience, clientId, clientSecretRef,
                redirectUri, postLogoutRedirectUri, scopes, userClaim,
                groupsClaim, rolesClaim, tenantClaim, nameClaim, emailClaim,
                defaultTenant, opaqueTokenIntrospection, emailDomains,
                orgHandle, directoryType, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    public static IdentityProviderSettings from(IdentityProperties properties) {
        IdentityProperties.Oidc o = properties.getOidc();
        return new IdentityProviderSettings(properties.getMode(), o.getPreset(),
                o.getIssuerUri(), o.getDiscoveryUri(), o.getJwkSetUri(),
                o.getAuthorizationUri(), o.getTokenUri(), o.getUserInfoUri(),
                o.getEndSessionUri(), o.getIntrospectionUri(), o.getAudience(),
                o.getClientId(), o.getClientSecretRef(), o.getRedirectUri(),
                o.getPostLogoutRedirectUri(), o.getScopes(), o.getUserClaim(),
                o.getGroupsClaim(), o.getRolesClaim(), o.getTenantClaim(),
                o.getNameClaim(), o.getEmailClaim(), o.getDefaultTenant(),
                o.isOpaqueTokenIntrospection(), null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, null);
    }

    public IdentityProperties.Oidc toOidc(IdentityProperties.Oidc base) {
        IdentityProperties.Oidc o = new IdentityProperties.Oidc();
        // Runtime-only settings stay env-owned.
        o.setSessionCookieName(base.getSessionCookieName());
        o.setSessionCookieSecure(base.isSessionCookieSecure());
        o.setSessionCookieSameSite(base.getSessionCookieSameSite());
        o.setSessionTtlSeconds(base.getSessionTtlSeconds());
        o.setRefreshSkewSeconds(base.getRefreshSkewSeconds());
        o.setPublicPaths(base.getPublicPaths());
        o.setGroupMappings(base.getGroupMappings());
        o.setTenantMappings(base.getTenantMappings());
        o.setSubjectClaim(base.getSubjectClaim());
        o.setAllowedFeaturesClaim(base.getAllowedFeaturesClaim());
        o.setUserDefinitionClaim(base.getUserDefinitionClaim());
        o.setRevocationUri(base.getRevocationUri());
        o.setPreset(blank(preset) ? IdentityProperties.PRESET_GENERIC : preset.trim());
        o.setIssuerUri(trim(issuerUri)); o.setDiscoveryUri(trim(discoveryUri));
        o.setJwkSetUri(trim(jwkSetUri)); o.setAuthorizationUri(trim(authorizationUri));
        o.setTokenUri(trim(tokenUri)); o.setUserInfoUri(trim(userInfoUri));
        o.setEndSessionUri(trim(endSessionUri)); o.setIntrospectionUri(trim(introspectionUri));
        o.setAudience(trim(audience)); o.setClientId(trim(clientId));
        o.setClientSecretRef(trim(clientSecretRef)); o.setRedirectUri(trim(redirectUri));
        o.setPostLogoutRedirectUri(trim(postLogoutRedirectUri)); o.setScopes(trim(scopes));
        o.setUserClaim(trim(userClaim)); o.setGroupsClaim(trim(groupsClaim));
        o.setRolesClaim(trim(rolesClaim)); o.setTenantClaim(trim(tenantClaim));
        o.setNameClaim(trim(nameClaim)); o.setEmailClaim(trim(emailClaim));
        o.setDefaultTenant(trim(defaultTenant));
        o.setOpaqueTokenIntrospection(opaqueTokenIntrospection);
        return o;
    }
    static boolean blank(String v){return v==null||v.isBlank();}
    static String trim(String v){return blank(v)?null:v.trim();}
}
