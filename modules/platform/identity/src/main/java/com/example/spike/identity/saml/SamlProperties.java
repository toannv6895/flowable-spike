package com.example.spike.identity.saml;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code spike.identity.saml.*} — SAML 2.0 Service Provider configuration
 * (Identity P3; see docs/archive/identity-saml-status.md and the SAML sections of
 * identity-entra-research.md: SAML is the customer-driven path for
 * ADFS/Okta/WSO2 SAML-only estates, mapped into the same principal model as
 * OIDC).
 *
 * <p>Certificates and keys are never plain configuration values: each of
 * {@code idp-certificate} / {@code idp-certificates[]} /
 * {@code sp-certificate} / {@code sp-private-key} is either a
 * {@code secret://name} reference (resolved from
 * {@code spike.identity.saml.secrets.<name>} configuration or the
 * {@code SAML_SECRET_<NAME>} environment variable, in production injected
 * by Vault/KMS) or a file path (PEM or DER). See
 * {@link SamlCredentialLoader}.
 *
 * <p>Disabled by default. When {@code enabled=true} the required settings
 * are validated at startup and the application fails fast instead of
 * accepting assertions it cannot verify.
 */
@Component
@ConfigurationProperties(prefix = "spike.identity.saml")
public class SamlProperties {

    private boolean enabled;
    /** IdP preset: generic|adfs|okta|wso2|entra|keycloak (defaults only). */
    private String preset = "generic";
    /** JIT provisioning: create/update UserProfile on ACS login. */
    private boolean jitEnabled = true;
    /** Allowed NameID formats; empty = email/persistent/unspecified. */
    private List<String> allowedNameIdFormats = List.of();
    /** Reject plain assertions when true (encryption required). */
    private boolean requireEncryptedAssertion;

    // --- Service Provider (this application) ---
    /** SP entity ID, registered at the IdP; also the expected audience. */
    private String spEntityId;
    /** Absolute Assertion Consumer Service URL the IdP posts to. */
    private String acsUrl;
    /** Absolute Single Logout Service URL; derived from acs-url when blank. */
    private String sloUrl;
    /** SP signing certificate (secret:// or file path); published in metadata. */
    private String spCertificate;
    /** SP private key PKCS#8 (secret:// or file path); signs requests/metadata. */
    private String spPrivateKey;
    /** Sign AuthnRequest/Logout messages (Redirect binding query signature). */
    private boolean signRequests;
    /** NameID format requested from the IdP. */
    private String nameIdFormat = SamlConstants.NAMEID_EMAIL;
    /** Optional RequestedAuthnContext class ref; blank omits the element. */
    private String authnContextClassRef;

    // --- Identity Provider ---
    /** Expected Issuer of responses/assertions. */
    private String idpEntityId;
    /** IdP Single Sign-On endpoint (Redirect binding). */
    private String idpSsoUrl;
    /** IdP Single Logout endpoint (Redirect binding); blank disables SLO out. */
    private String idpSloUrl;
    /** IdP signing certificate (secret:// or file path). */
    private String idpCertificate;
    /** Additional IdP signing certificates, for cert rotation overlap. */
    private List<String> idpCertificates = List.of();

    // --- Validation policy ---
    /** Expected AudienceRestriction value; blank means the SP entity ID. */
    private String audience;
    private boolean requireAudience = true;
    private boolean requireRecipient = true;
    /** Accept IdP-initiated SSO (no InResponseTo). */
    private boolean allowIdpInitiated = true;
    /**
     * When true, InResponseTo must name an AuthnRequest this node issued
     * (and is consumed once). Off by default because the issued-ID store is
     * in-memory/single-node; turn on for single-node deployments.
     */
    private boolean requireKnownInResponseTo;
    /** Reject unsigned LogoutRequests from the IdP. */
    private boolean requireSignedLogoutRequests;
    private long clockSkewSeconds = 120;
    private int maxResponseBytes = 512 * 1024;

    // --- Attribute mapping (blank/empty = defaults in SamlConstants) ---
    /** Attribute carrying the user id; blank uses the NameID. */
    private String userAttribute;
    private List<String> groupsAttributes = List.of();
    private List<String> rolesAttributes = List.of();
    private List<String> tenantAttributes = List.of();
    private List<String> emailAttributes = List.of();
    private List<String> nameAttributes = List.of();
    /** Tenant when the assertion carries none; blank rejects the login. */
    private String defaultTenant;

    // --- Post-login / cookie ---
    /** Where ACS redirects when RelayState is absent or not a local path. */
    private String postLoginUrl = "/";
    /** Where logout lands when RelayState is absent or not a local path. */
    private String postLogoutUrl = "/";
    // The session cookie itself (name/flags/TTL) is owned by
    // BffSessionService / IdentityProperties, shared with OIDC login.

    @PostConstruct
    void validateWhenEnabled() {
        if (!enabled) {
            return;
        }
        List<String> missing = missingRequired();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "spike.identity.saml.enabled=true but missing required "
                            + "configuration: " + String.join(", ", missing));
        }
    }

    /** Required settings that are blank; empty means usable. */
    public List<String> missingRequired() {
        List<String> missing = new ArrayList<>();
        if (isBlank(spEntityId)) {
            missing.add("spike.identity.saml.sp-entity-id");
        }
        if (isBlank(acsUrl)) {
            missing.add("spike.identity.saml.acs-url");
        }
        if (isBlank(idpEntityId)) {
            missing.add("spike.identity.saml.idp-entity-id");
        }
        if (isBlank(idpSsoUrl)) {
            missing.add("spike.identity.saml.idp-sso-url");
        }
        if (allIdpCertificates().isEmpty()) {
            missing.add("spike.identity.saml.idp-certificate");
        }
        if (signRequests && isBlank(spPrivateKey)) {
            missing.add("spike.identity.saml.sp-private-key "
                    + "(required when sign-requests=true)");
        }
        return missing;
    }

    /** Every configured IdP certificate reference (singular + rotation list). */
    public List<String> allIdpCertificates() {
        List<String> all = new ArrayList<>();
        if (!isBlank(idpCertificate)) {
            all.add(idpCertificate.trim());
        }
        for (String cert : idpCertificates) {
            if (!isBlank(cert)) {
                all.add(cert.trim());
            }
        }
        return all;
    }

    /** SLO URL, derived from the ACS URL when not configured explicitly. */
    public String effectiveSloUrl() {
        if (!isBlank(sloUrl)) {
            return sloUrl.trim();
        }
        if (isBlank(acsUrl)) {
            return null;
        }
        String acs = acsUrl.trim();
        return acs.endsWith("/acs")
                ? acs.substring(0, acs.length() - "/acs".length()) + "/slo"
                : acs + "/slo";
    }

    public String effectiveAudience() {
        return isBlank(audience) ? trim(spEntityId) : audience.trim();
    }

    public List<String> effectiveGroupsAttributes() {
        return groupsAttributes.isEmpty()
                ? SamlConstants.DEFAULT_GROUPS_ATTRIBUTES : groupsAttributes;
    }

    public List<String> effectiveRolesAttributes() {
        return rolesAttributes.isEmpty()
                ? SamlConstants.DEFAULT_ROLES_ATTRIBUTES : rolesAttributes;
    }

    public List<String> effectiveTenantAttributes() {
        return tenantAttributes.isEmpty()
                ? SamlConstants.DEFAULT_TENANT_ATTRIBUTES : tenantAttributes;
    }

    public List<String> effectiveEmailAttributes() {
        return emailAttributes.isEmpty()
                ? SamlConstants.DEFAULT_EMAIL_ATTRIBUTES : emailAttributes;
    }

    public List<String> effectiveNameAttributes() {
        return nameAttributes.isEmpty()
                ? SamlConstants.DEFAULT_NAME_ATTRIBUTES : nameAttributes;
    }

    static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    public String getPreset() { return preset; }
    public void setPreset(String v) { preset = v; }
    public boolean isJitEnabled() { return jitEnabled; }
    public void setJitEnabled(boolean v) { jitEnabled = v; }
    public List<String> getAllowedNameIdFormats() {
        return allowedNameIdFormats;
    }
    public void setAllowedNameIdFormats(List<String> v) {
        allowedNameIdFormats = v == null ? List.of() : v;
    }
    public boolean isRequireEncryptedAssertion() {
        return requireEncryptedAssertion;
    }
    public void setRequireEncryptedAssertion(boolean v) {
        requireEncryptedAssertion = v;
    }
    /** Effective NameID allowlist (preset-aware defaults). */
    public List<String> effectiveAllowedNameIdFormats() {
        if (!allowedNameIdFormats.isEmpty()) return allowedNameIdFormats;
        return List.of(SamlConstants.NAMEID_EMAIL,
                SamlConstants.NAMEID_PERSISTENT,
                SamlConstants.NAMEID_UNSPECIFIED,
                SamlConstants.NAMEID_TRANSIENT);
    }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getSpEntityId() { return spEntityId; }
    public void setSpEntityId(String spEntityId) { this.spEntityId = spEntityId; }
    public String getAcsUrl() { return acsUrl; }
    public void setAcsUrl(String acsUrl) { this.acsUrl = acsUrl; }
    public String getSloUrl() { return sloUrl; }
    public void setSloUrl(String sloUrl) { this.sloUrl = sloUrl; }
    public String getSpCertificate() { return spCertificate; }
    public void setSpCertificate(String spCertificate) { this.spCertificate = spCertificate; }
    public String getSpPrivateKey() { return spPrivateKey; }
    public void setSpPrivateKey(String spPrivateKey) { this.spPrivateKey = spPrivateKey; }
    public boolean isSignRequests() { return signRequests; }
    public void setSignRequests(boolean signRequests) { this.signRequests = signRequests; }
    public String getNameIdFormat() { return nameIdFormat; }
    public void setNameIdFormat(String nameIdFormat) { this.nameIdFormat = nameIdFormat; }
    public String getAuthnContextClassRef() { return authnContextClassRef; }
    public void setAuthnContextClassRef(String authnContextClassRef) {
        this.authnContextClassRef = authnContextClassRef;
    }
    public String getIdpEntityId() { return idpEntityId; }
    public void setIdpEntityId(String idpEntityId) { this.idpEntityId = idpEntityId; }
    public String getIdpSsoUrl() { return idpSsoUrl; }
    public void setIdpSsoUrl(String idpSsoUrl) { this.idpSsoUrl = idpSsoUrl; }
    public String getIdpSloUrl() { return idpSloUrl; }
    public void setIdpSloUrl(String idpSloUrl) { this.idpSloUrl = idpSloUrl; }
    public String getIdpCertificate() { return idpCertificate; }
    public void setIdpCertificate(String idpCertificate) { this.idpCertificate = idpCertificate; }
    public List<String> getIdpCertificates() { return idpCertificates; }
    public void setIdpCertificates(List<String> idpCertificates) {
        this.idpCertificates = idpCertificates == null ? List.of() : idpCertificates;
    }
    public String getAudience() { return audience; }
    public void setAudience(String audience) { this.audience = audience; }
    public boolean isRequireAudience() { return requireAudience; }
    public void setRequireAudience(boolean requireAudience) {
        this.requireAudience = requireAudience;
    }
    public boolean isRequireRecipient() { return requireRecipient; }
    public void setRequireRecipient(boolean requireRecipient) {
        this.requireRecipient = requireRecipient;
    }
    public boolean isAllowIdpInitiated() { return allowIdpInitiated; }
    public void setAllowIdpInitiated(boolean allowIdpInitiated) {
        this.allowIdpInitiated = allowIdpInitiated;
    }
    public boolean isRequireKnownInResponseTo() { return requireKnownInResponseTo; }
    public void setRequireKnownInResponseTo(boolean requireKnownInResponseTo) {
        this.requireKnownInResponseTo = requireKnownInResponseTo;
    }
    public boolean isRequireSignedLogoutRequests() {
        return requireSignedLogoutRequests;
    }
    public void setRequireSignedLogoutRequests(boolean requireSignedLogoutRequests) {
        this.requireSignedLogoutRequests = requireSignedLogoutRequests;
    }
    public long getClockSkewSeconds() { return clockSkewSeconds; }
    public void setClockSkewSeconds(long clockSkewSeconds) {
        this.clockSkewSeconds = clockSkewSeconds;
    }
    public int getMaxResponseBytes() { return maxResponseBytes; }
    public void setMaxResponseBytes(int maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }
    public String getUserAttribute() { return userAttribute; }
    public void setUserAttribute(String userAttribute) {
        this.userAttribute = userAttribute;
    }
    public List<String> getGroupsAttributes() { return groupsAttributes; }
    public void setGroupsAttributes(List<String> groupsAttributes) {
        this.groupsAttributes = groupsAttributes == null ? List.of() : groupsAttributes;
    }
    public List<String> getRolesAttributes() { return rolesAttributes; }
    public void setRolesAttributes(List<String> rolesAttributes) {
        this.rolesAttributes = rolesAttributes == null ? List.of() : rolesAttributes;
    }
    public List<String> getTenantAttributes() { return tenantAttributes; }
    public void setTenantAttributes(List<String> tenantAttributes) {
        this.tenantAttributes = tenantAttributes == null ? List.of() : tenantAttributes;
    }
    public List<String> getEmailAttributes() { return emailAttributes; }
    public void setEmailAttributes(List<String> emailAttributes) {
        this.emailAttributes = emailAttributes == null ? List.of() : emailAttributes;
    }
    public List<String> getNameAttributes() { return nameAttributes; }
    public void setNameAttributes(List<String> nameAttributes) {
        this.nameAttributes = nameAttributes == null ? List.of() : nameAttributes;
    }
    public String getDefaultTenant() { return defaultTenant; }
    public void setDefaultTenant(String defaultTenant) {
        this.defaultTenant = defaultTenant;
    }
    public String getPostLoginUrl() { return postLoginUrl; }
    public void setPostLoginUrl(String postLoginUrl) { this.postLoginUrl = postLoginUrl; }
    public String getPostLogoutUrl() { return postLogoutUrl; }
    public void setPostLogoutUrl(String postLogoutUrl) {
        this.postLogoutUrl = postLogoutUrl;
    }
}
