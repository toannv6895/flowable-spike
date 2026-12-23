package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

import com.example.spike.identity.access.AppAccessService;
import com.example.spike.identity.access.SamlAdminService;
import com.example.spike.identity.saml.SamlAssertionDecryptor;
import com.example.spike.identity.saml.SamlCredentialLoader;
import com.example.spike.identity.saml.SamlProperties;
import com.example.spike.identity.saml.SamlXml;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.execution.OAuth2TokenProvider;
import com.example.spike.serviceregistry.execution.SsrfGuard;
import com.example.spike.serviceregistry.execution.UrlCodec;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Batch4: app access, policies, step-up, picker, OOO, SAML, OBO. */
@SpringBootTest
class IdentityBatch4Test {
    private static final String TENANT = "batch4-test";
    @Autowired private WebApplicationContext context;
    @Autowired private AppAccessService access;
    @Autowired private SamlAdminService samlAdmin;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder admin(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b) {
        return b.header("X-Tenant", TENANT).header("X-User", "root")
                .header("X-Groups", "admin,access-forms");
    }

    @Test
    void appGroupRolePermissionAndDeptMapping() throws Exception {
        // Org unit + user with department for mapping apply.
        mockMvc.perform(admin(post("/api/org/units"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"FIN\",\"name\":\"Finance\"}"))
                .andExpect(status().is2xxSuccessful());
        mockMvc.perform(admin(post("/api/org/users"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"b4alice\",\"displayName\":\"Alice\"}"))
                .andExpect(status().is2xxSuccessful());

        mockMvc.perform(admin(put("/api/identity/access/groups"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"ROLE","key":"finance-approver",
                                 "displayName":"Finance approver",
                                 "members":["b4alice"],
                                 "permissions":["access-forms","access-slas"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("ROLE"))
                .andExpect(jsonPath("$.permissions[0]").value("access-forms"));
        mockMvc.perform(admin(get("/api/identity/access/groups")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.knownPermissions[?(@=='admin')]").exists());
        assertTrue(access.effectivePermissions(TENANT,
                Set.of("finance-approver")).contains("access-slas"));

        mockMvc.perform(admin(put("/api/identity/access/department-mappings"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"department":"Finance Dept",
                                 "orgUnitCode":"FIN","enabled":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orgUnitCode").value("FIN"));

        mockMvc.perform(admin(delete(
                        "/api/identity/access/groups/ROLE/finance-approver")))
                .andExpect(status().isOk());
        assertFalse(access.effectivePermissions(TENANT,
                Set.of("finance-approver")).contains("access-slas"));
    }

    @Test
    void deprovisionPolicyStepUpDenylistSchedule() throws Exception {
        mockMvc.perform(admin(put("/api/identity/access/deprovision-policies"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"appKey":"loan","strategy":"MANAGER",
                                 "fallbackType":"POSITION",
                                 "fallbackRef":"manager",
                                 "notifyTargets":["ops@example.com"],
                                 "notifyEnabled":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("MANAGER"));
        assertEquals("MANAGER", access.resolvePolicy(TENANT, "loan").strategy());
        assertEquals("POOL", access.resolvePolicy(TENANT, "other").strategy());

        mockMvc.perform(admin(put("/api/identity/access/step-up-policy"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"enabled":true,"requiredAcr":["urn:mfa"],
                                 "requiredAmr":["mfa"],
                                 "maxAuthAgeSeconds":900,
                                 "actions":["deploy","identity-config"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
        var denied = access.evaluateStepUp(TENANT, "deploy", "pwd",
                List.of("pwd"), Instant.now(), null);
        assertTrue(denied.required() && !denied.satisfied());
        var ok = access.evaluateStepUp(TENANT, "deploy", "urn:mfa",
                List.of("mfa"), Instant.now(), null);
        assertTrue(ok.satisfied());
        // Disable again so other tests are unaffected.
        access.upsertStepUpPolicy(TENANT, false, List.of(), List.of("mfa"),
                900L, List.of(), null);

        mockMvc.perform(admin(post("/api/identity/access/denylist"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"JTI\",\"value\":\"jti-123\","
                                + "\"reason\":\"deprovision\"}"))
                .andExpect(status().isOk());
        assertTrue(access.isDenied("jti-123", null, null));
        assertFalse(access.isDenied("other", null, null));

        mockMvc.perform(admin(put("/api/identity/access/sync-schedule"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"intervalMinutes\":30,"
                                + "\"mode\":\"incremental\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalMinutes").value(30));
        access.upsertSyncSchedule(TENANT, false, 15L, null, "incremental");
    }

    @Test
    void availabilityPickerAndLogout() throws Exception {
        Instant from = Instant.now().minusSeconds(3600);
        Instant to = Instant.now().plusSeconds(3600);
        mockMvc.perform(admin(put("/api/identity/access/availability"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":"b4alice","delegateUserId":"bob",
                                 "startsAt":"%s","endsAt":"%s",
                                 "autoDelegate":true,"active":true}
                                """.formatted(from, to)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.oooNow").value(true));
        assertEquals("bob",
                access.availabilityDelegate(TENANT, "b4alice", Instant.now()));

        mockMvc.perform(admin(get("/api/identity/users")
                        .param("q", "alice").param("page", "0")
                        .param("size", "20")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.page").value(0));

        // GET logout must not log out (CSRF).
        mockMvc.perform(get("/api/identity/logout"))
                .andExpect(status().isMethodNotAllowed());
        // Front-channel logout iframe endpoint.
        mockMvc.perform(get("/api/identity/front-channel-logout")
                        .param("iss", "https://idp.example.com")
                        .param("sid", "sid-none"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/identity/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.frontChannelLogoutUrl").exists());
    }

    @Test
    void dryRunAndDiff() throws Exception {
        mockMvc.perform(admin(post("/api/identity/admin/provider/dry-run"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"settings":{"mode":"oidc","preset":"generic",
                                  "defaultTenant":"%s",
                                  "opaqueTokenIntrospection":false},
                                 "sampleClaims":{"sub":"u1",
                                  "preferred_username":"alice",
                                  "groups":["admin"],
                                  "tenant_id":"%s",
                                  "acr":"urn:mfa","amr":["mfa"]}}
                                """.formatted(TENANT, TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.identity.user").value("u1"))
                .andExpect(jsonPath("$.identity.acr").value("urn:mfa"))
                .andExpect(jsonPath("$.diff").isArray());
    }

    @Test
    void samlMetadataImport() {
        String cert = "MIIC1zCCAb+gAwIBAgIIZVXomnRLA3MwDQYJKoZIhvcNAQEMBQAwGjEYMBYGA1UE"
                + "AxMPaWRwLmV4YW1wbGUuY29tMB4XDTI2MTIxNzA4NDUxMloXDTI3MTIxNzA4NDUx"
                + "MlowGjEYMBYGA1UEAxMPaWRwLmV4YW1wbGUuY29tMIIBIjANBgkqhkiG9w0BAQEF"
                + "AAOCAQ8AMIIBCgKCAQEAwWcVr92GrzLYzNKswQ7Ni8KMOOTsM6GjD35Ion5QOxVK"
                + "TVap5nX2XQ+Qywr93lA5DVyWFY0D0mh0z4nUFyFctuJsLKyP1q0tfsGC/hUBgAk+"
                + "E+eKBFtsKtFN4puyLMnXeWKkYN2HMS/ISIGrm5qTNVSx6hefZ6jcKLkITcNyoCqT"
                + "Q7wZvcsnvohq6+dscb8odF/fexPIPlS0wO7P2+sxzScfwTEF9WGmAim06VlmbvfV"
                + "3xDqsB8A//WIQYL88RDqjhrn9QZoFBSnMrNPtIIzpt9lLG11JRNFDaRn9gxRNmIs"
                + "lF0ffX4Z3AzeHZUTeGqFxwaSzXa15S4DtV9rI6ligQIDAQABoyEwHzAdBgNVHQ4E"
                + "FgQUT99GDKbCFJJK2mrxBMVejN8JYmAwDQYJKoZIhvcNAQEMBQADggEBAAyy6HN6"
                + "XPLla3Sn1RhgiqZyU9ka5Zaw1mA2c5/tA7AKL0WZ32mhWKxgGgM9fZd/VYM+X2ax"
                + "GFbcERBUvSmQ1tl+KuUVUS41xF6UCDobHZkIOTVyCI+ODUP5FcNItL0vgfmvtxkB"
                + "u1no6rOB1OWh6qFMIDYx37AeIw/xeqjYM2hbD6z/8GUYo+gl3hmbnh0rpCf7gTLf"
                + "xip75Gs89rPMHL/or12O2nUmovXmzN0B8HiOdNRDD8Oo/YHiCjYwRF9/BiTx3gUa"
                + "v39zWFJ5IzwB/zEye1ZABPgqwhUpSsad4tn393OpXl1e9VpQIu/hHHlV/tA3L3Y1"
                + "22Ta9JE1Bv8vUHA=";
        String xml = """
                <md:EntityDescriptor xmlns:md="urn:oasis:names:tc:SAML:2.0:metadata"
                    xmlns:ds="http://www.w3.org/2000/09/xmldsig#"
                    entityID="https://idp.example.com">
                  <md:IDPSSODescriptor protocolSupportEnumeration="urn:oasis:names:tc:SAML:2.0:protocol">
                    <md:KeyDescriptor use="signing"><ds:KeyInfo><ds:X509Data>
                      <ds:X509Certificate>%s</ds:X509Certificate>
                    </ds:X509Data></ds:KeyInfo></md:KeyDescriptor>
                    <md:SingleLogoutService
                      Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect"
                      Location="https://idp.example.com/slo"/>
                    <md:NameIDFormat>urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress</md:NameIDFormat>
                    <md:SingleSignOnService
                      Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect"
                      Location="https://idp.example.com/sso"/>
                  </md:IDPSSODescriptor>
                </md:EntityDescriptor>
                """.formatted(cert);
        Map<String, Object> parsed = samlAdmin.parseMetadata(xml);
        assertEquals("https://idp.example.com", parsed.get("entityId"));
        assertEquals("https://idp.example.com/sso", parsed.get("ssoUrl"));
        assertEquals(1, parsed.get("certificateCount"));
        Map<String, Object> imported = samlAdmin.importMetadata(
                TENANT, "okta", xml, false);
        assertEquals(false, imported.get("applied"));
        assertTrue(SamlAdminService.PRESETS.containsKey("adfs"));
    }

    @Test
    void samlEncryptedAssertionDecrypt(@TempDir Path dir) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair sp = gen.generateKeyPair();
        Path keyFile = dir.resolve("sp-key.pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(
                        sp.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n");
        SamlProperties props = new SamlProperties();
        props.setSpPrivateKey(keyFile.toString());

        String assertion = "<saml:Assertion "
                + "xmlns:saml=\"urn:oasis:names:tc:SAML:2.0:assertion\" "
                + "ID=\"_a1\"><saml:Issuer>https://idp.example.com"
                + "</saml:Issuer></saml:Assertion>";
        var keyGen = KeyGenerator.getInstance("AES");
        keyGen.init(256);
        var contentKey = keyGen.generateKey();
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher dataCipher = Cipher.getInstance("AES/GCM/NoPadding");
        dataCipher.init(Cipher.ENCRYPT_MODE, contentKey,
                new GCMParameterSpec(128, iv));
        byte[] encrypted = dataCipher.doFinal(
                assertion.getBytes(StandardCharsets.UTF_8));
        byte[] cipherBytes = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, cipherBytes, 0, iv.length);
        System.arraycopy(encrypted, 0, cipherBytes, iv.length,
                encrypted.length);
        Cipher wrap = Cipher.getInstance("RSA/ECB/OAEPPadding");
        wrap.init(Cipher.ENCRYPT_MODE, sp.getPublic(),
                new OAEPParameterSpec("SHA-1", "MGF1",
                        MGF1ParameterSpec.SHA1,
                        PSource.PSpecified.DEFAULT));
        byte[] wrapped = wrap.doFinal(contentKey.getEncoded());

        String xml = """
                <saml:EncryptedAssertion
                    xmlns:saml="urn:oasis:names:tc:SAML:2.0:assertion"
                    xmlns:xenc="http://www.w3.org/2001/04/xmlenc#"
                    xmlns:ds="http://www.w3.org/2000/09/xmldsig#">
                  <xenc:EncryptedData Type="http://www.w3.org/2001/04/xmlenc#Element">
                    <xenc:EncryptionMethod
                      Algorithm="http://www.w3.org/2009/xmlenc11#aes256-gcm"/>
                    <ds:KeyInfo><xenc:EncryptedKey>
                      <xenc:EncryptionMethod
                        Algorithm="http://www.w3.org/2001/04/xmlenc#rsa-oaep-mgf1p">
                        <ds:DigestMethod
                          Algorithm="http://www.w3.org/2000/09/xmldsig#sha1"/>
                      </xenc:EncryptionMethod>
                      <xenc:CipherData><xenc:CipherValue>%s</xenc:CipherValue>
                      </xenc:CipherData>
                    </xenc:EncryptedKey></ds:KeyInfo>
                    <xenc:CipherData><xenc:CipherValue>%s</xenc:CipherValue>
                    </xenc:CipherData>
                  </xenc:EncryptedData>
                </saml:EncryptedAssertion>
                """.formatted(Base64.getEncoder().encodeToString(wrapped),
                        Base64.getEncoder().encodeToString(cipherBytes));
        var doc = SamlXml.parse(xml.getBytes(StandardCharsets.UTF_8));
        var decryptor = new SamlAssertionDecryptor(props,
                new SamlCredentialLoader());
        String plain = new String(decryptor.decrypt(doc.getDocumentElement()),
                StandardCharsets.UTF_8);
        assertTrue(plain.contains("https://idp.example.com"));
    }

    @Test
    void tokenPropagationOboAndExchange() {
        AtomicReference<String> form = new AtomicReference<>();
        HttpTransport transport = (method, url, headers, body) -> {
            form.set(body);
            return new HttpTransport.Response(200,
                    "{\"access_token\":\"downstream-token\"}");
        };
        CurrentUserContext ctx = new CurrentUserContext();
        ctx.setUserAccessToken("user-token-xyz");
        ObjectProvider<CurrentUserContext> provider = new ObjectProvider<>() {
            public CurrentUserContext getObject() { return ctx; }
            public CurrentUserContext getIfAvailable() { return ctx; }
            public CurrentUserContext getIfUnique() { return ctx; }
        };
        SecretResolver secrets = new SecretResolverImpl(
                new org.springframework.mock.env.MockEnvironment());
        var tokens = new OAuth2TokenProvider(transport, secrets,
                new UrlCodec(), provider,
                new SsrfGuard(IdentityStubEgress.guard(
                        "idp.example.com"), ""));
        var definition = new ServiceDefinition("svc", "Svc", "REST", TENANT,
                1, "https://api.example.com", null, List.of(), Map.of());
        var obo = new ServiceDefinition.AuthProfile("OAUTH2", null, null,
                null, "https://idp.example.com/token", "client-1", null,
                "api.read", "ON_BEHALF_OF", "api://downstream", null);
        assertEquals("downstream-token", tokens.token(definition, obo));
        assertTrue(form.get().contains("jwt-bearer"));
        assertTrue(form.get().contains("assertion=user-token-xyz"));
        assertTrue(form.get().contains("audience="));

        var exchange = new ServiceDefinition.AuthProfile("OAUTH2", null,
                null, null, "https://idp.example.com/token", "client-1",
                null, "api.read", "TOKEN_EXCHANGE", "api://downstream",
                null);
        assertEquals("downstream-token", tokens.token(definition, exchange));
        assertTrue(form.get().contains("token-exchange"));
        assertTrue(form.get().contains("subject_token=user-token-xyz"));

        var passthrough = new ServiceDefinition.AuthProfile("OAUTH2", null,
                null, null, null, null, null, null, "PASSTHROUGH", null,
                null);
        assertEquals("user-token-xyz", tokens.token(definition, passthrough));
    }
}
