package com.example.spike.identity.saml;

import java.util.List;

/**
 * SAML 2.0 Service Provider constants: endpoint paths (all of these must be
 * permit-all in the security filter chain — see docs/archive/identity-saml-status.md),
 * XML namespaces, bindings and stable error codes. Strings live here, not
 * scattered through the SAML classes.
 */
public final class SamlConstants {

    /** Base path of every SAML SP endpoint. */
    public static final String BASE_PATH = "/api/identity/saml";
    /** GET: SP metadata XML for the IdP administrator. */
    public static final String METADATA_PATH = BASE_PATH + "/metadata";
    /** GET: start SP-initiated SSO (302 to the IdP, Redirect binding). */
    public static final String LOGIN_PATH = BASE_PATH + "/login";
    /** POST: Assertion Consumer Service (IdP posts SAMLResponse here). */
    public static final String ACS_PATH = BASE_PATH + "/acs";
    /** GET: start SP-initiated Single Logout (302 to the IdP SLO endpoint). */
    public static final String LOGOUT_PATH = BASE_PATH + "/logout";
    /** GET/POST: Single Logout Service (IdP LogoutRequest / LogoutResponse). */
    public static final String SLO_PATH = BASE_PATH + "/slo";

    /** Ant-style pattern the security configuration must permit-all. */
    public static final String PUBLIC_PATH_PATTERN = BASE_PATH + "/**";

    // XML namespaces
    public static final String NS_PROTOCOL = "urn:oasis:names:tc:SAML:2.0:protocol";
    public static final String NS_ASSERTION = "urn:oasis:names:tc:SAML:2.0:assertion";
    public static final String NS_METADATA = "urn:oasis:names:tc:SAML:2.0:metadata";
    public static final String NS_DS = "http://www.w3.org/2000/09/xmldsig#";

    // Bindings
    public static final String BINDING_HTTP_REDIRECT =
            "urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect";
    public static final String BINDING_HTTP_POST =
            "urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST";

    // Status / confirmation / NameID formats
    public static final String STATUS_SUCCESS =
            "urn:oasis:names:tc:SAML:2.0:status:Success";
    public static final String CONFIRMATION_BEARER =
            "urn:oasis:names:tc:SAML:2.0:cm:bearer";
    public static final String NAMEID_EMAIL =
            "urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress";
    public static final String NAMEID_PERSISTENT =
            "urn:oasis:names:tc:SAML:2.0:nameid-format:persistent";
    public static final String NAMEID_TRANSIENT =
            "urn:oasis:names:tc:SAML:2.0:nameid-format:transient";
    public static final String NAMEID_UNSPECIFIED =
            "urn:oasis:names:tc:SAML:1.1:nameid-format:unspecified";

    // Redirect-binding signature algorithms
    public static final String SIG_RSA_SHA256 =
            "http://www.w3.org/2001/04/xmldsig-more#rsa-sha256";
    public static final String SIG_RSA_SHA384 =
            "http://www.w3.org/2001/04/xmldsig-more#rsa-sha384";
    public static final String SIG_RSA_SHA512 =
            "http://www.w3.org/2001/04/xmldsig-more#rsa-sha512";
    public static final String SIG_ECDSA_SHA256 =
            "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha256";

    /** Auth source label handed to the BFF session service. */
    public static final String AUTH_SOURCE = "saml";

    /** Query/form parameter names of the Redirect and POST bindings. */
    public static final String PARAM_SAML_REQUEST = "SAMLRequest";
    public static final String PARAM_SAML_RESPONSE = "SAMLResponse";
    public static final String PARAM_RELAY_STATE = "RelayState";
    public static final String PARAM_SIG_ALG = "SigAlg";
    public static final String PARAM_SIGNATURE = "Signature";

    // Stable error codes
    public static final String ERR_DISABLED = "SAML_DISABLED";
    public static final String ERR_NOT_CONFIGURED = "SAML_NOT_CONFIGURED";
    public static final String ERR_MALFORMED = "SAML_MALFORMED_RESPONSE";
    public static final String ERR_UNSIGNED = "SAML_UNSIGNED_ASSERTION";
    public static final String ERR_SIGNATURE_INVALID = "SAML_SIGNATURE_INVALID";
    public static final String ERR_ISSUER_MISMATCH = "SAML_ISSUER_MISMATCH";
    public static final String ERR_STATUS_NOT_SUCCESS = "SAML_STATUS_NOT_SUCCESS";
    public static final String ERR_EXPIRED = "SAML_ASSERTION_EXPIRED";
    public static final String ERR_NOT_YET_VALID = "SAML_ASSERTION_NOT_YET_VALID";
    public static final String ERR_AUDIENCE = "SAML_AUDIENCE_MISMATCH";
    public static final String ERR_RECIPIENT = "SAML_RECIPIENT_MISMATCH";
    public static final String ERR_DESTINATION = "SAML_DESTINATION_MISMATCH";
    public static final String ERR_REPLAY = "SAML_ASSERTION_REPLAY";
    public static final String ERR_IN_RESPONSE_TO = "SAML_IN_RESPONSE_TO_UNKNOWN";
    public static final String ERR_USER_MISSING = "SAML_USER_MISSING";
    public static final String ERR_TENANT_MISSING = "SAML_TENANT_MISSING";
    public static final String ERR_ENCRYPTED_UNSUPPORTED =
            "SAML_ENCRYPTED_ASSERTION_UNSUPPORTED";
    public static final String ERR_BFF_UNAVAILABLE = "SAML_BFF_UNAVAILABLE";
    public static final String ERR_SESSION_FAILED = "SAML_SESSION_CREATE_FAILED";

    /**
     * Default attribute names (FriendlyName and claim URIs of Entra/ADFS,
     * Okta, Keycloak, WSO2) tried in order when the operator does not
     * configure explicit attribute names.
     */
    public static final List<String> DEFAULT_GROUPS_ATTRIBUTES = List.of(
            "groups",
            "http://schemas.microsoft.com/ws/2008/06/identity/claims/groups",
            "http://schemas.xmlsoap.org/claims/Group",
            "Group",
            "memberOf");
    public static final List<String> DEFAULT_ROLES_ATTRIBUTES = List.of(
            "roles",
            "role",
            "http://schemas.microsoft.com/ws/2008/06/identity/claims/role",
            "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/role");
    public static final List<String> DEFAULT_TENANT_ATTRIBUTES = List.of(
            "tenant_id",
            "tenantId",
            "http://schemas.microsoft.com/identity/claims/tenantid",
            "tid");
    public static final List<String> DEFAULT_EMAIL_ATTRIBUTES = List.of(
            "email",
            "mail",
            "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress",
            "emailaddress");
    public static final List<String> DEFAULT_NAME_ATTRIBUTES = List.of(
            "name",
            "displayName",
            "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/name",
            "cn");

    private SamlConstants() {
    }
}
