package com.example.spike.identity.saml;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
import org.springframework.stereotype.Component;

/**
 * Loads SAML certificates / the SP private key from configuration values
 * that are only ever {@code secret://name} references or file paths —
 * never plain PEM pasted into properties. A secret reference resolves from
 * {@code spike.identity.saml.secrets.<name>} configuration or the
 * {@code SAML_SECRET_<NAME>} environment variable (Vault/KMS injection in
 * production), same convention as the notification module. Resolved values
 * are never logged. Certificates/keys may be PEM or DER; the private key
 * must be unencrypted PKCS#8 (RSA or EC).
 */
@Component
public class SamlCredentialLoader {

    public static final String SECRET_REF_PREFIX = "secret://";
    static final String CONFIG_PREFIX = "spike.identity.saml.secrets.";
    static final String ENV_PREFIX = "SAML_SECRET_";

    private final Environment environment;
    private final SecretLookup platform;

    @Autowired
    public SamlCredentialLoader(Environment environment,
                                SecretLookup platform) {
        this.environment = environment;
        this.platform = platform;
    }

    public SamlCredentialLoader(Environment environment) {
        this(environment, null);
    }

    /** Test/embedding constructor: secret references resolve from env only. */
    public SamlCredentialLoader() {
        this.environment = null;
        this.platform = null;
    }

    public static boolean isSecretReference(String value) {
        return value != null && value.trim().startsWith(SECRET_REF_PREFIX)
                && value.trim().length() > SECRET_REF_PREFIX.length();
    }

    /** Raw bytes behind a secret:// reference or file path. */
    public byte[] loadBytes(String reference, String configKey) {
        if (reference == null || reference.isBlank()) {
            throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                    "Missing SAML credential configuration: " + configKey);
        }
        String ref = reference.trim();
        if (isSecretReference(ref)) {
            // SAML credentials are operator config. External-store
            // schemes go straight to the platform; only legacy names
            // use the module config/env namespace (no shadowing).
            SecretRefs.BackendRef backend = SecretRefs.parseBackend(ref);
            String value = null;
            if (backend != null && backend.isLegacy()) {
                String name = backend.path();
                value = environment == null ? null
                        : environment.getProperty(CONFIG_PREFIX + name);
                if (value == null) {
                    value = System.getenv(ENV_PREFIX + name.toUpperCase()
                            .replace('-', '_').replace('.', '_'));
                }
            }
            if ((value == null || value.isBlank()) && platform != null
                    && backend != null) {
                value = platform.resolveOrNull(
                        SecretContext.operator(
                                SecretContext.Purpose.OPERATOR), ref);
            }
            if (value == null || value.isBlank()) {
                throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                        "No secret configured (" + configKey + ")");
            }
            return value.getBytes(StandardCharsets.UTF_8);
        }
        String path = ref.startsWith("file:") ? ref.substring(5) : ref;
        try {
            return Files.readAllBytes(Path.of(path));
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                    "Cannot read SAML credential file for " + configKey
                            + ": " + path, e);
        }
    }

    /** One X.509 certificate (PEM or DER) behind the reference. */
    public X509Certificate loadCertificate(String reference, String configKey) {
        // Inline PEM allowed for public certificates only (metadata
        // import); private keys still require secret:// or file.
        byte[] bytes = reference != null
                && reference.trim().startsWith("-----BEGIN CERTIFICATE-----")
                ? reference.trim().getBytes(StandardCharsets.UTF_8)
                : loadBytes(reference, configKey);
        try {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            byte[] der = pemToDer(bytes, "CERTIFICATE");
            return (X509Certificate) factory.generateCertificate(
                    new ByteArrayInputStream(der != null ? der : bytes));
        } catch (SamlException e) {
            throw e;
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                    "Cannot parse X.509 certificate for " + configKey, e);
        }
    }

    /** All configured IdP signing certificates (rotation overlap included). */
    public List<X509Certificate> loadIdpCertificates(SamlProperties properties) {
        List<X509Certificate> certs = new ArrayList<>();
        for (String ref : properties.allIdpCertificates()) {
            certs.add(loadCertificate(ref,
                    "spike.identity.saml.idp-certificate"));
        }
        if (certs.isEmpty()) {
            throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                    "Missing SAML credential configuration: "
                            + "spike.identity.saml.idp-certificate");
        }
        return certs;
    }

    /** SP private key (unencrypted PKCS#8 PEM/DER, RSA or EC), or null. */
    public PrivateKey loadSpPrivateKey(SamlProperties properties) {
        if (properties.getSpPrivateKey() == null
                || properties.getSpPrivateKey().isBlank()) {
            return null;
        }
        byte[] bytes = loadBytes(properties.getSpPrivateKey(),
                "spike.identity.saml.sp-private-key");
        byte[] der = pemToDer(bytes, "PRIVATE KEY");
        byte[] keyBytes = der != null ? der : bytes;
        for (String algorithm : List.of("RSA", "EC")) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(
                        new PKCS8EncodedKeySpec(keyBytes));
            } catch (Exception ignored) {
                // try the next algorithm
            }
        }
        throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                "Cannot parse SP private key "
                        + "(expected unencrypted PKCS#8 RSA or EC)");
    }

    /** SP certificate for metadata, or null when not configured. */
    public X509Certificate loadSpCertificate(SamlProperties properties) {
        if (properties.getSpCertificate() == null
                || properties.getSpCertificate().isBlank()) {
            return null;
        }
        return loadCertificate(properties.getSpCertificate(),
                "spike.identity.saml.sp-certificate");
    }

    /** Decodes the first PEM block of the given type; null when not PEM. */
    static byte[] pemToDer(byte[] bytes, String type) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        String begin = "-----BEGIN " + type + "-----";
        String end = "-----END " + type + "-----";
        int from = text.indexOf(begin);
        int to = text.indexOf(end);
        if (from < 0 || to < 0 || to <= from) {
            return null;
        }
        String base64 = text.substring(from + begin.length(), to)
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }
}
