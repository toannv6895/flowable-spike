package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.eventregistry.application.DemoWebhookKeyGuard;
import com.example.spike.identity.session.SessionCrypto;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.application.PlatformSecretResolver;
import com.example.spike.secrets.infrastructure.SecretHttpTransport;
import com.example.spike.secrets.infrastructure.SecretVaultProperties;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.application.DefinitionValidator;
import com.example.spike.work.api.WorkException;
import com.example.spike.work.application.SampleGate;
import com.example.spike.work.application.SampleProcessService;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

/**
 * P0 dev D regression tests: session envelope v2 + AAD, plain-read
 * cutover, prod key requirement, legacy file secret guard, secret://
 * scope guards (P0-09), SR header credential validator, sample gate,
 * demo webhook key guard. Unit-level; no secret values in assertions
 * beyond synthetic test material.
 */
class P0SecretSampleDevDTest {

    private static final SecretContext OPERATOR =
            SecretContext.operator(SecretContext.Purpose.OPERATOR);
    private static final String MATERIAL =
            "test-material-at-least-32-bytes-long!!";
    private static final SecretLookup NO_SECRETS = new SecretLookup() {
        public String resolveOrNull(SecretContext ctx, String ref) { return null; }
        public boolean isReference(String value) {
            return value != null && value.startsWith("secret://");
        }
    };

    // ---------------------------------------------------------- session
    @Test
    void envelopeV2RoundTripAndAadBinding() {
        SessionCrypto crypto = new SessionCrypto(MATERIAL, false);
        String aad = SessionCrypto.aad("tenant-a", "user-1", "access_token");
        String stored = crypto.encrypt("token-value", aad);
        assertThat(stored).startsWith("enc:v2:current:");
        assertThat(stored).doesNotContain("token-value");
        assertThat(crypto.decrypt(stored, aad)).isEqualTo("token-value");
        // Copied to another tenant / column: authentication fails.
        assertThatThrownBy(() -> crypto.decrypt(stored,
                SessionCrypto.aad("tenant-b", "user-1", "access_token")))
                .isInstanceOf(SessionCrypto.SessionInvalidException.class);
        assertThatThrownBy(() -> crypto.decrypt(stored,
                SessionCrypto.aad("tenant-a", "user-1", "refresh_token")))
                .isInstanceOf(SessionCrypto.SessionInvalidException.class);
        assertThat(crypto.isCurrentEnvelope(stored)).isTrue();
    }

    @Test
    void plainReadCutoverAndV1MigrationRead() throws Exception {
        SessionCrypto strict = new SessionCrypto(MATERIAL, false);
        assertThatThrownBy(() -> strict.decrypt("plain-token", "a|b|c"))
                .isInstanceOf(SessionCrypto.SessionInvalidException.class);
        SessionCrypto window = new SessionCrypto(MATERIAL, true);
        assertThat(window.decrypt("plain-token", "a|b|c"))
                .isEqualTo("plain-token");
        // Legacy enc:v1 (SHA-256 material, no AAD) still readable.
        String v1 = legacyV1(MATERIAL, "old-token");
        assertThat(strict.decrypt(v1, "a|b|c")).isEqualTo("old-token");
        // Rotation: previous key reads old v2, current writes new kid.
        SessionCrypto rotated = new SessionCrypto(
                "new-material-at-least-32-bytes-long!!!", MATERIAL, false);
        String oldStored = new SessionCrypto(MATERIAL, false)
                .encrypt("t", "a|b|c");
        // oldStored carries kid "current" of the old key; with rotation
        // config the old material is "previous", so simulate by kid swap.
        String asPrevious = oldStored.replace("enc:v2:current:",
                "enc:v2:previous:");
        assertThat(rotated.decrypt(asPrevious, "a|b|c")).isEqualTo("t");
    }

    @Test
    void prodWithoutKeyFailsAndEnvKeyIsDevOnly() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatThrownBy(() -> new SessionCrypto(prod, NO_SECRETS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("encryption-key-ref");
        MockEnvironment prodEnvKey = new MockEnvironment();
        prodEnvKey.setActiveProfiles("prod");
        prodEnvKey.setProperty("SESSION_ENCRYPTION_KEY", MATERIAL);
        assertThatThrownBy(() -> new SessionCrypto(prodEnvKey, NO_SECRETS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dev-only");
        MockEnvironment prodRef = new MockEnvironment();
        prodRef.setActiveProfiles("prod");
        prodRef.setProperty("spike.identity.session.encryption-key-ref",
                "secret://session-key");
        SecretLookup lookup = new SecretLookup() {
            public String resolveOrNull(SecretContext ctx, String ref) { return MATERIAL; }
            public boolean isReference(String v) { return true; }
        };
        SessionCrypto crypto = new SessionCrypto(prodRef, lookup);
        assertThat(crypto.encryptionEnabled()).isTrue();
        assertThat(crypto.plainReadAllowed()).isFalse();
    }

    private static String legacyV1(String material, String plain)
            throws Exception {
        byte[] key = MessageDigest.getInstance("SHA-256")
                .digest(material.getBytes(StandardCharsets.UTF_8));
        byte[] iv = new byte[12];
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] joined = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, joined, 0, iv.length);
        System.arraycopy(ct, 0, joined, iv.length, ct.length);
        return "enc:v1:" + Base64.getEncoder().encodeToString(joined);
    }

    // ---------------------------------------------------------- secrets
    private PlatformSecretResolver resolver(MockEnvironment env) {
        SecretHttpTransport fake = (m, u, h, b) ->
                new SecretHttpTransport.Response(404, "{}");
        return new PlatformSecretResolver(env, new SecretVaultProperties(),
                fake);
    }

    @Test
    void legacyFileSecretFailsInProdEnvPasses() {
        MockEnvironment prodFile = new MockEnvironment();
        prodFile.setActiveProfiles("prod");
        prodFile.getPropertySources().addFirst(new MapPropertySource(
                "applicationConfig: [classpath:/application.properties]",
                Map.of("sr.secrets.api-key", "plain-in-file")));
        assertThatThrownBy(() -> resolver(prodFile))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sr.secrets.api-key")
                .hasMessageNotContaining("plain-in-file");
        // Same value from env-style source passes; placeholder passes.
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("sr.secrets.api-key", "from-env");
        assertThat(resolver(prodEnv).resolveOrNull(OPERATOR, "secret://api-key"))
                .isEqualTo("from-env");
        MockEnvironment prodPlaceholder = new MockEnvironment();
        prodPlaceholder.setActiveProfiles("prod");
        prodPlaceholder.getPropertySources().addFirst(new MapPropertySource(
                "applicationConfig: [classpath:/application.properties]",
                Map.of("sr.secrets.api-key", "${SR_SECRET_API_KEY:}")));
        resolver(prodPlaceholder); // must not throw
    }

    @Test
    void envScopeGuardAndUnknownScheme() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("SPRING_DATASOURCE_PASSWORD", "db-pass");
        env.setProperty("MY_SERVICE_TOKEN", "svc-token");
        PlatformSecretResolver resolver = resolver(env);
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://env/SPRING_DATASOURCE_PASSWORD")).isNull();
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://env/MY_SERVICE_TOKEN"))
                .isEqualTo("svc-token");
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://file/etc/passwd"))
                .isNull();
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://vault/../etc")).isNull();
        // Operator allowlist: only listed names resolve.
        MockEnvironment allow = new MockEnvironment();
        allow.setProperty("spike.secrets.env-allowlist",
                "SESSION_ENCRYPTION_KEY");
        allow.setProperty("SESSION_ENCRYPTION_KEY", MATERIAL);
        allow.setProperty("MY_SERVICE_TOKEN", "svc-token");
        PlatformSecretResolver allowResolver = resolver(allow);
        assertThat(allowResolver.resolveOrNull(OPERATOR, "secret://env/SESSION_ENCRYPTION_KEY")).isEqualTo(MATERIAL);
        assertThat(allowResolver.resolveOrNull(OPERATOR, "secret://env/MY_SERVICE_TOKEN")).isNull();
    }

    // ------------------------------------------------- SR header guard
    private ServiceDefinition definition(Map<String, String> headers,
                                         String baseUrl) {
        var op = new ServiceDefinition.OperationDefinition("op", "execute",
                "GET", "/x", headers, null, List.of(), List.of(), List.of(),
                null, null, null);
        return new ServiceDefinition("svc", "Svc", "REST", "default", 1,
                baseUrl, ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("op", op));
    }

    @Test
    void plainCredentialHeaderRejected() {
        DefinitionValidator validator = new DefinitionValidator();
        assertThatThrownBy(() -> validator.validate(definition(
                Map.of("Authorization", "Bearer literal-token"),
                "https://api.example.com")))
                .isInstanceOf(ServiceRegistryException.class);
        assertThatThrownBy(() -> validator.validate(definition(
                Map.of("X-Api-Key", "literal-key"),
                "https://api.example.com")))
                .isInstanceOf(ServiceRegistryException.class);
        assertThatThrownBy(() -> validator.validate(definition(
                Map.of(), "https://user:pass@api.example.com")))
                .isInstanceOf(ServiceRegistryException.class);
        // Allowed: secret ref, pure template, scheme + template, plain
        // non-credential header.
        validator.validate(definition(
                Map.of("Authorization", "secret://api-token"),
                "https://api.example.com"));
        validator.validate(definition(
                Map.of("Authorization", "Bearer {{token}}"),
                "https://api.example.com"));
        validator.validate(definition(
                Map.of("X-Tenant", "acme"), "https://api.example.com"));
    }

    // ---------------------------------------------------------- sample
    @Test
    void sampleGateByProfileAndProdFail() {
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        assertThat(new SampleGate(dev).enabled()).isTrue();
        MockEnvironment postgres = new MockEnvironment();
        postgres.setActiveProfiles("postgres");
        assertThat(new SampleGate(postgres).enabled()).isFalse();
        MockEnvironment prodOn = new MockEnvironment();
        prodOn.setActiveProfiles("prod");
        prodOn.setProperty("spike.sample.enabled", "true");
        assertThatThrownBy(() -> new SampleGate(prodOn))
                .isInstanceOf(IllegalStateException.class);
        // Disabled service deploy = 404 NOT_FOUND (endpoint contract).
        SampleProcessService service = new SampleProcessService(null, null,
                null, new SampleGate(false));
        assertThatThrownBy(() -> service.deploySample("default", "u"))
                .isInstanceOf(WorkException.class)
                .satisfies(e -> {
                    WorkException we = (WorkException) e;
                    assertThat(we.getStatus()).isEqualTo(404);
                    assertThat(we.getErrorCode()).isEqualTo("NOT_FOUND");
                });
        service.run(null); // runner no-op when disabled
    }

    // ---------------------------------------------------- demo webhook
    @Test
    void demoWebhookHashRejectedOutsideDev() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        prod.setProperty(
                "spike.eventregistry.secret-hashes.order-webhook-key",
                "87018fe6341628c07406c130438029838d3d7f3272bcd1d8a6e827695f245ead");
        assertThatThrownBy(() -> new DemoWebhookKeyGuard(prod))
                .isInstanceOf(IllegalStateException.class);
        MockEnvironment prodRotated = new MockEnvironment();
        prodRotated.setActiveProfiles("prod");
        prodRotated.setProperty(
                "spike.eventregistry.secret-hashes.order-webhook-key",
                "00".repeat(32));
        new DemoWebhookKeyGuard(prodRotated); // rotated key passes
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        dev.setProperty(
                "spike.eventregistry.secret-hashes.order-webhook-key",
                "87018fe6341628c07406c130438029838d3d7f3272bcd1d8a6e827695f245ead");
        new DemoWebhookKeyGuard(dev); // dev passes
    }
}
