package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.Inflater;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.saml.SamlAttributeMapper;
import com.example.spike.identity.saml.SamlConstants;
import com.example.spike.identity.saml.SamlController;
import com.example.spike.identity.saml.SamlCredentialLoader;
import com.example.spike.identity.saml.SamlException;
import com.example.spike.identity.saml.SamlIdentity;
import com.example.spike.identity.saml.SamlLogoutParser;
import com.example.spike.identity.saml.SamlMetadataService;
import com.example.spike.identity.saml.SamlProperties;
import com.example.spike.identity.saml.SamlRedirectBinding;
import com.example.spike.identity.saml.SamlReplayCache;
import com.example.spike.identity.saml.SamlRequestFactory;
import com.example.spike.identity.saml.SamlResponseValidator;
import com.example.spike.identity.saml.SamlXml;
import com.example.spike.identity.saml.SamlXmlSignature;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Identity P3 SAML SP with a fake IdP: keytool-generated RSA keypairs /
 * self-signed certs, assertions signed enveloped with JDK XML DSig.
 * Accept path (metadata, AuthnRequest redirect, ACS -> BFF session,
 * SP/IdP-initiated SLO) plus rejects: tampered, unsigned, wrong cert,
 * expired Conditions, wrong audience, wrong recipient, replay.
 */
class SamlIdentityTest {

    private static final String SP_ENTITY_ID = "https://sp.example.com/saml";
    private static final String ACS_URL =
            "https://sp.example.com/api/identity/saml/acs";
    private static final String IDP_ENTITY_ID = "https://idp.example.com";
    private static final String IDP_SSO_URL = "https://idp.example.com/sso";
    private static final String IDP_SLO_URL = "https://idp.example.com/slo";
    private static final char[] STORE_PASSWORD = "changeit-test".toCharArray();

    @TempDir
    static Path tempDir;

    private static FakeIdp idp;
    private static FakeIdp otherIdp;
    private static FakeIdp sp;

    private record FakeIdp(PrivateKey privateKey, X509Certificate certificate,
                           Path certificatePem, Path privateKeyPem) {
    }

    private SamlProperties properties;
    private SamlResponseValidator validator;
    private BffSessionService bffSessions;
    private MockMvc mockMvc;

    @BeforeAll
    static void generateKeys() throws Exception {
        idp = generate("idp");
        otherIdp = generate("other-idp");
        sp = generate("sp");
    }

    @BeforeEach
    void setUp() {
        properties = baseProperties();
        SamlCredentialLoader credentialLoader = new SamlCredentialLoader();
        SamlXmlSignature xmlSignature = new SamlXmlSignature();
        SamlReplayCache replayCache = new SamlReplayCache();
        validator = new SamlResponseValidator(properties, credentialLoader,
                xmlSignature, new SamlAttributeMapper(properties), replayCache);
        bffSessions = new BffSessionService(new IdentityProperties());
        SamlController controller = new SamlController(properties,
                new SamlMetadataService(properties, credentialLoader,
                        xmlSignature),
                new SamlRequestFactory(properties, replayCache),
                new SamlRedirectBinding(properties, credentialLoader),
                validator,
                new SamlLogoutParser(properties, credentialLoader,
                        xmlSignature),
                bffSessions);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private SamlProperties baseProperties() {
        SamlProperties props = new SamlProperties();
        props.setEnabled(true);
        props.setSpEntityId(SP_ENTITY_ID);
        props.setAcsUrl(ACS_URL);
        props.setIdpEntityId(IDP_ENTITY_ID);
        props.setIdpSsoUrl(IDP_SSO_URL);
        props.setIdpSloUrl(IDP_SLO_URL);
        props.setIdpCertificate(idp.certificatePem().toString());
        props.setSpCertificate(sp.certificatePem().toString());
        props.setSpPrivateKey(sp.privateKeyPem().toString());
        props.setSignRequests(true);
        props.setDefaultTenant("default");
        return props;
    }

    // --- Accept paths ---------------------------------------------------

    @Test
    void metadataPublishesSpDescriptorSigned() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/identity/saml/metadata"))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        assertTrue(body.contains("entityID=\"" + SP_ENTITY_ID + "\""), body);
        assertTrue(body.contains("WantAssertionsSigned=\"true\""), body);
        assertTrue(body.contains("AuthnRequestsSigned=\"true\""), body);
        assertTrue(body.contains("Location=\"" + ACS_URL + "\""), body);
        assertTrue(body.contains(
                "Location=\"https://sp.example.com/api/identity/saml/slo\""),
                body);
        assertTrue(body.contains("X509Certificate"), body);
        assertTrue(body.contains("Signature"), body);
    }

    @Test
    void loginRedirectsToIdpWithSignedDeflatedAuthnRequest() throws Exception {
        MvcResult result = mockMvc
                .perform(get("/api/identity/saml/login")
                        .param("relayState", "/work"))
                .andExpect(status().isFound())
                .andReturn();
        String location = result.getResponse().getHeader("Location");
        assertNotNull(location);
        assertTrue(location.startsWith(IDP_SSO_URL + "?SAMLRequest="), location);
        String authnRequest = inflateParam(location, "SAMLRequest");
        assertTrue(authnRequest.contains("AuthnRequest"), authnRequest);
        assertTrue(authnRequest.contains(
                "<saml:Issuer>" + SP_ENTITY_ID + "</saml:Issuer>"),
                authnRequest);
        assertTrue(authnRequest.contains(
                "AssertionConsumerServiceURL=\"" + ACS_URL + "\""),
                authnRequest);
        assertTrue(authnRequest.contains(
                "Destination=\"" + IDP_SSO_URL + "\""), authnRequest);
        assertEquals("/work", queryParam(location, "RelayState"));
        // Redirect-binding query signature verifies with the SP cert.
        String rawQuery = location.substring(location.indexOf('?') + 1);
        String signedContent = rawQuery.substring(
                0, rawQuery.indexOf("&Signature="));
        byte[] signature = Base64.getDecoder().decode(
                queryParam(location, "Signature"));
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(sp.certificate().getPublicKey());
        verifier.update(signedContent.getBytes(StandardCharsets.UTF_8));
        assertTrue(verifier.verify(signature));
        assertEquals(SamlConstants.SIG_RSA_SHA256,
                queryParam(location, "SigAlg"));
    }

    @Test
    void acsAcceptsSignedAssertionAndCreatesBffSession() throws Exception {
        String samlResponse = signedResponse(new AssertionSpec());
        MvcResult result = mockMvc.perform(post("/api/identity/saml/acs")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("SAMLResponse", samlResponse)
                        .param("RelayState", "/work"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/work"))
                .andReturn();
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.startsWith("SPIKE_SESSION="), setCookie);
        assertTrue(setCookie.contains("HttpOnly"), setCookie);
        String sessionId = setCookie.substring("SPIKE_SESSION=".length(),
                setCookie.indexOf(';'));
        var session = bffSessions.find(sessionId);
        assertTrue(session.isPresent());
        assertEquals("alice@example.com", session.get().getUser());
        assertEquals("default", session.get().getTenant());
        assertTrue(session.get().getGroups().containsAll(
                List.of("access-forms", "approvers", "managers")),
                session.get().getGroups().toString());
        assertEquals("Alice Example", session.get().getName());
        assertEquals("alice@example.com", session.get().getEmail());
        assertEquals("sess-123", session.get().getSid());
        assertEquals("saml", session.get().getAuthMethod());
    }

    @Test
    void responseSignedAssertionIsAccepted() {
        AssertionSpec spec = new AssertionSpec();
        spec.signTarget = "response";
        SamlIdentity identity = validator.validate(signedResponse(spec));
        assertEquals("alice@example.com", identity.userId());
        assertEquals(List.of("managers"), identity.roles());
    }

    @Test
    void attributeMappingUserTenantGroupsRoles() {
        properties.setUserAttribute("uid");
        properties.setDefaultTenant(null);
        AssertionSpec spec = new AssertionSpec();
        spec.attributes = List.of(
                attr("uid", "alice"),
                attr("http://schemas.microsoft.com/ws/2008/06/identity/claims/groups",
                        "access-forms", "approvers"),
                attr("http://schemas.microsoft.com/ws/2008/06/identity/claims/role",
                        "managers"),
                attr("http://schemas.microsoft.com/identity/claims/tenantid",
                        "other"),
                attr("http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress",
                        "alice@example.com"),
                attr("displayName", "Alice Example"));
        SamlIdentity identity = validator.validate(signedResponse(spec));
        assertEquals("alice", identity.userId());
        assertEquals("other", identity.tenantId());
        assertTrue(identity.groups().containsAll(
                List.of("access-forms", "approvers", "managers")));
        assertEquals("sess-123", identity.sessionIndex());
    }

    @Test
    void spInitiatedLogoutRedirectsLogoutRequestAndDestroysSession()
            throws Exception {
        var created = bffSessions.create("alice@example.com", "default",
                List.of("access-forms"), "Alice", "alice@example.com",
                "sess-123", "saml");
        MvcResult result = mockMvc.perform(get("/api/identity/saml/logout")
                        .header("Cookie",
                                "SPIKE_SESSION=" + created.sessionId()))
                .andExpect(status().isFound())
                .andReturn();
        String location = result.getResponse().getHeader("Location");
        assertNotNull(location);
        assertTrue(location.startsWith(IDP_SLO_URL + "?SAMLRequest="),
                location);
        String logoutRequest = inflateParam(location, "SAMLRequest");
        assertTrue(logoutRequest.contains("LogoutRequest"), logoutRequest);
        assertTrue(logoutRequest.contains("alice@example.com"), logoutRequest);
        assertTrue(logoutRequest.contains(
                "<samlp:SessionIndex>sess-123</samlp:SessionIndex>"),
                logoutRequest);
        assertTrue(bffSessions.find(created.sessionId()).isEmpty());
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("Max-Age=0"), setCookie);
    }

    @Test
    void idpInitiatedLogoutDestroysSessionAndAnswersLogoutResponse()
            throws Exception {
        var created = bffSessions.create("alice@example.com", "default",
                List.of("access-forms"), "Alice", "alice@example.com",
                "sess-123", "saml");
        String logoutRequest = "<samlp:LogoutRequest"
                + " xmlns:samlp=\"" + SamlConstants.NS_PROTOCOL + "\""
                + " xmlns:saml=\"" + SamlConstants.NS_ASSERTION + "\""
                + " ID=\"_logout-1\" Version=\"2.0\" IssueInstant=\""
                + SamlXml.instant(Instant.now()) + "\">"
                + "<saml:Issuer>" + IDP_ENTITY_ID + "</saml:Issuer>"
                + "<saml:NameID>alice@example.com</saml:NameID>"
                + "<samlp:SessionIndex>sess-123</samlp:SessionIndex>"
                + "</samlp:LogoutRequest>";
        MvcResult result = mockMvc.perform(get("/api/identity/saml/slo")
                        .param("SAMLRequest",
                                SamlXml.deflateBase64(logoutRequest))
                        .param("RelayState", "/bye"))
                .andExpect(status().isFound())
                .andReturn();
        String location = result.getResponse().getHeader("Location");
        assertNotNull(location);
        assertTrue(location.startsWith(IDP_SLO_URL + "?SAMLResponse="),
                location);
        String logoutResponse = inflateParam(location, "SAMLResponse");
        assertTrue(logoutResponse.contains("LogoutResponse"), logoutResponse);
        assertTrue(logoutResponse.contains("InResponseTo=\"_logout-1\""),
                logoutResponse);
        assertTrue(logoutResponse.contains(SamlConstants.STATUS_SUCCESS),
                logoutResponse);
        assertEquals("/bye", queryParam(location, "RelayState"));
        assertTrue(bffSessions.find(created.sessionId()).isEmpty());
    }

    @Test
    void logoutResponseClearsCookieAndRedirectsLocally() throws Exception {
        String logoutResponse = "<samlp:LogoutResponse"
                + " xmlns:samlp=\"" + SamlConstants.NS_PROTOCOL + "\""
                + " xmlns:saml=\"" + SamlConstants.NS_ASSERTION + "\""
                + " ID=\"_logout-resp-1\" Version=\"2.0\" IssueInstant=\""
                + SamlXml.instant(Instant.now()) + "\">"
                + "<saml:Issuer>" + IDP_ENTITY_ID + "</saml:Issuer>"
                + "<samlp:Status><samlp:StatusCode Value=\""
                + SamlConstants.STATUS_SUCCESS
                + "\"/></samlp:Status></samlp:LogoutResponse>";
        MvcResult result = mockMvc.perform(get("/api/identity/saml/slo")
                        .param("SAMLResponse",
                                SamlXml.deflateBase64(logoutResponse))
                        .param("RelayState", "/bye"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/bye"))
                .andReturn();
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("Max-Age=0"), setCookie);
    }

    // --- Reject paths ---------------------------------------------------

    @Test
    void acsRejectsTamperedAssertion() throws Exception {
        String xml = new String(Base64.getDecoder()
                .decode(signedResponse(new AssertionSpec())),
                StandardCharsets.UTF_8);
        String tampered = Base64.getEncoder().encodeToString(xml
                .replace("alice@example.com", "mallory@example.com")
                .getBytes(StandardCharsets.UTF_8));
        MvcResult result = mockMvc.perform(post("/api/identity/saml/acs")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("SAMLResponse", tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode")
                        .value(SamlConstants.ERR_SIGNATURE_INVALID))
                .andReturn();
        assertEquals(null, result.getResponse().getHeader("Set-Cookie"));
    }

    @Test
    void acsRejectsUnsignedAssertion() {
        AssertionSpec spec = new AssertionSpec();
        spec.signTarget = "none";
        SamlException e = assertThrows(SamlException.class,
                () -> validator.validate(signedResponse(spec)));
        assertEquals(SamlConstants.ERR_UNSIGNED, e.getErrorCode());
    }

    @Test
    void acsRejectsWrongCertSignature() {
        AssertionSpec spec = new AssertionSpec();
        spec.signer = otherIdp;
        SamlException e = assertThrows(SamlException.class,
                () -> validator.validate(signedResponse(spec)));
        assertEquals(SamlConstants.ERR_SIGNATURE_INVALID, e.getErrorCode());
    }

    @Test
    void acsRejectsExpiredConditions() {
        AssertionSpec spec = new AssertionSpec();
        spec.notBefore = Instant.now().minusSeconds(7200);
        spec.notOnOrAfter = Instant.now().minusSeconds(3600);
        SamlException e = assertThrows(SamlException.class,
                () -> validator.validate(signedResponse(spec)));
        assertEquals(SamlConstants.ERR_EXPIRED, e.getErrorCode());
    }

    @Test
    void acsRejectsWrongAudience() {
        AssertionSpec spec = new AssertionSpec();
        spec.audience = "https://other-sp.example.com/saml";
        SamlException e = assertThrows(SamlException.class,
                () -> validator.validate(signedResponse(spec)));
        assertEquals(SamlConstants.ERR_AUDIENCE, e.getErrorCode());
    }

    @Test
    void acsRejectsWrongRecipient() {
        AssertionSpec spec = new AssertionSpec();
        spec.recipient = "https://evil.example.com/acs";
        SamlException e = assertThrows(SamlException.class,
                () -> validator.validate(signedResponse(spec)));
        assertEquals(SamlConstants.ERR_RECIPIENT, e.getErrorCode());
    }

    @Test
    void acsRejectsReplayedAssertion() {
        String samlResponse = signedResponse(new AssertionSpec());
        validator.validate(samlResponse);
        SamlException e = assertThrows(SamlException.class,
                () -> validator.validate(samlResponse));
        assertEquals(SamlConstants.ERR_REPLAY, e.getErrorCode());
    }

    @Test
    void acsRejectsWrongIssuerAndOpenRedirectRelayState() throws Exception {
        AssertionSpec spec = new AssertionSpec();
        spec.issuer = "https://evil-idp.example.com";
        SamlException e = assertThrows(SamlException.class,
                () -> validator.validate(signedResponse(spec)));
        assertEquals(SamlConstants.ERR_ISSUER_MISMATCH, e.getErrorCode());

        // RelayState must stay a local path.
        mockMvc.perform(post("/api/identity/saml/acs")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("SAMLResponse",
                                signedResponse(new AssertionSpec()))
                        .param("RelayState", "https://evil.example.com/"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/"));
    }

    @Test
    void disabledSamlReturns503() throws Exception {
        SamlProperties disabled = baseProperties();
        disabled.setEnabled(false);
        SamlCredentialLoader loader = new SamlCredentialLoader();
        SamlXmlSignature signature = new SamlXmlSignature();
        SamlReplayCache cache = new SamlReplayCache();
        SamlController controller = new SamlController(disabled,
                new SamlMetadataService(disabled, loader, signature),
                new SamlRequestFactory(disabled, cache),
                new SamlRedirectBinding(disabled, loader),
                new SamlResponseValidator(disabled, loader, signature,
                        new SamlAttributeMapper(disabled), cache),
                new SamlLogoutParser(disabled, loader, signature),
                bffSessions);
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/api/identity/saml/metadata"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode")
                        .value(SamlConstants.ERR_DISABLED));
    }

    // --- Fake IdP -------------------------------------------------------

    private static final class AssertionSpec {
        String issuer = IDP_ENTITY_ID;
        String nameId = "alice@example.com";
        String audience = SP_ENTITY_ID;
        String recipient = ACS_URL;
        String sessionIndex = "sess-123";
        Instant notBefore = Instant.now().minusSeconds(60);
        Instant notOnOrAfter = Instant.now().plusSeconds(300);
        String signTarget = "assertion";
        FakeIdp signer = idp;
        List<String> attributes = List.of(
                attr("groups", "access-forms", "approvers"),
                attr("roles", "managers"),
                attr("tenant_id", "default"),
                attr("email", "alice@example.com"),
                attr("name", "Alice Example"));
    }

    private static String attr(String name, String... values) {
        StringBuilder xml = new StringBuilder()
                .append("<saml:Attribute Name=\"").append(name).append("\">");
        for (String value : values) {
            xml.append("<saml:AttributeValue>").append(value)
                    .append("</saml:AttributeValue>");
        }
        return xml.append("</saml:Attribute>").toString();
    }

    /** Builds a SAMLResponse and signs assertion/response per the spec. */
    private String signedResponse(AssertionSpec spec) {
        String assertionId = SamlXml.newId();
        String xml = "<samlp:Response"
                + " xmlns:samlp=\"" + SamlConstants.NS_PROTOCOL + "\""
                + " xmlns:saml=\"" + SamlConstants.NS_ASSERTION + "\""
                + " ID=\"" + SamlXml.newId() + "\" Version=\"2.0\""
                + " IssueInstant=\"" + SamlXml.instant(Instant.now()) + "\""
                + " Destination=\"" + ACS_URL + "\">"
                + "<saml:Issuer>" + spec.issuer + "</saml:Issuer>"
                + "<samlp:Status><samlp:StatusCode Value=\""
                + SamlConstants.STATUS_SUCCESS + "\"/></samlp:Status>"
                + "<saml:Assertion ID=\"" + assertionId + "\" Version=\"2.0\""
                + " IssueInstant=\"" + SamlXml.instant(Instant.now()) + "\">"
                + "<saml:Issuer>" + spec.issuer + "</saml:Issuer>"
                + "<saml:Subject><saml:NameID Format=\""
                + SamlConstants.NAMEID_EMAIL + "\">" + spec.nameId
                + "</saml:NameID>"
                + "<saml:SubjectConfirmation Method=\""
                + SamlConstants.CONFIRMATION_BEARER + "\">"
                + "<saml:SubjectConfirmationData NotOnOrAfter=\""
                + SamlXml.instant(spec.notOnOrAfter) + "\" Recipient=\""
                + spec.recipient + "\"/>"
                + "</saml:SubjectConfirmation></saml:Subject>"
                + "<saml:Conditions NotBefore=\""
                + SamlXml.instant(spec.notBefore) + "\" NotOnOrAfter=\""
                + SamlXml.instant(spec.notOnOrAfter) + "\">"
                + "<saml:AudienceRestriction><saml:Audience>"
                + spec.audience + "</saml:Audience>"
                + "</saml:AudienceRestriction></saml:Conditions>"
                + "<saml:AuthnStatement SessionIndex=\""
                + spec.sessionIndex + "\">"
                + "<saml:AuthnContext><saml:AuthnContextClassRef>"
                + "urn:oasis:names:tc:SAML:2.0:ac:classes:Password"
                + "</saml:AuthnContextClassRef></saml:AuthnContext>"
                + "</saml:AuthnStatement>"
                + "<saml:AttributeStatement>"
                + String.join("", spec.attributes)
                + "</saml:AttributeStatement>"
                + "</saml:Assertion></samlp:Response>";
        if ("none".equals(spec.signTarget)) {
            return Base64.getEncoder().encodeToString(
                    xml.getBytes(StandardCharsets.UTF_8));
        }
        Document document = SamlXml.parse(
                xml.getBytes(StandardCharsets.UTF_8));
        Element target = "response".equals(spec.signTarget)
                ? document.getDocumentElement()
                : SamlXml.child(document.getDocumentElement(),
                        SamlConstants.NS_ASSERTION, "Assertion");
        new SamlXmlSignature().signEnveloped(document, target,
                spec.signer.privateKey(), spec.signer.certificate());
        return Base64.getEncoder().encodeToString(
                SamlXml.serialize(document).getBytes(StandardCharsets.UTF_8));
    }

    private static FakeIdp generate(String alias) throws Exception {
        Path keyStore = tempDir.resolve(alias + ".p12");
        Path certPem = tempDir.resolve(alias + "-cert.pem");
        runKeytool("-genkeypair", "-alias", alias, "-keyalg", "RSA",
                "-keysize", "2048", "-validity", "365",
                "-dname", "CN=" + alias + ".example.com",
                "-keystore", keyStore.toString(), "-storetype", "PKCS12",
                "-storepass", new String(STORE_PASSWORD),
                "-keypass", new String(STORE_PASSWORD));
        runKeytool("-exportcert", "-alias", alias, "-rfc",
                "-file", certPem.toString(),
                "-keystore", keyStore.toString(), "-storetype", "PKCS12",
                "-storepass", new String(STORE_PASSWORD));
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(keyStore.toFile())) {
            store.load(in, STORE_PASSWORD);
        }
        PrivateKey privateKey = (PrivateKey) store.getKey(alias, STORE_PASSWORD);
        X509Certificate certificate;
        try (FileInputStream in = new FileInputStream(certPem.toFile())) {
            certificate = (X509Certificate) CertificateFactory
                    .getInstance("X.509").generateCertificate(in);
        }
        Path keyPem = tempDir.resolve(alias + "-key.pem");
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                        .encodeToString(privateKey.getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Files.writeString(keyPem, pem);
        return new FakeIdp(privateKey, certificate, certPem, keyPem);
    }

    private static void runKeytool(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("keytool"));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
        assertFalse(output.contains("error"), output);
    }

    private static String queryParam(String url, String name) {
        String query = url.substring(url.indexOf('?') + 1);
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0 && name.equals(pair.substring(0, equals))) {
                return URLDecoder.decode(pair.substring(equals + 1),
                        StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static String inflateParam(String url, String name)
            throws Exception {
        byte[] compressed = Base64.getDecoder().decode(queryParam(url, name));
        Inflater inflater = new Inflater(true);
        inflater.setInput(compressed);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        while (!inflater.finished()) {
            int count = inflater.inflate(buffer);
            if (count == 0) {
                break;
            }
            out.write(buffer, 0, count);
        }
        inflater.end();
        return out.toString(StandardCharsets.UTF_8);
    }
}
