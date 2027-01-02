package com.example.spike.serviceregistry.execution;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceRegistryException;

/**
 * Builds a per-execution {@link SSLContext} for mTLS (Q4) from
 * secret material resolved through {@code secret://} references:
 * a base64-encoded PKCS12 client keystore (+ its password) and/or
 * a PEM CA bundle for custom trust. Material exists only in
 * memory for the call; it is never logged, and failures report a
 * generic code without echoing any secret value. An expired or
 * wrong-CA client certificate fails the TLS handshake at the
 * server; a wrong keystore password fails here, before any socket.
 */
public final class MtlsContextFactory {

    private MtlsContextFactory() {
    }

    /**
     * @param clientKeyStoreBase64 base64 PKCS12, or null for no client cert
     * @param clientKeyStorePassword keystore password (may be empty)
     * @param caPem PEM CA bundle, or null for JVM default trust
     */
    public static SSLContext build(String clientKeyStoreBase64,
                                   String clientKeyStorePassword,
                                   String caPem) {
        try {
            KeyManagerFactory keyManagers = null;
            if (clientKeyStoreBase64 != null && !clientKeyStoreBase64.isBlank()) {
                char[] password = (clientKeyStorePassword == null
                        ? "" : clientKeyStorePassword).toCharArray();
                KeyStore keyStore = KeyStore.getInstance("PKCS12");
                keyStore.load(new ByteArrayInputStream(Base64.getDecoder()
                        .decode(clientKeyStoreBase64.trim())), password);
                // Fail closed on an expired / not-yet-valid client
                // certificate instead of presenting it: some TLS
                // servers (TLS 1.3) only surface the rejection
                // after the request has already been processed.
                var aliases = keyStore.aliases();
                while (aliases.hasMoreElements()) {
                    var certificate = keyStore.getCertificate(
                            aliases.nextElement());
                    if (certificate instanceof X509Certificate x509) {
                        x509.checkValidity();
                    }
                }
                keyManagers = KeyManagerFactory.getInstance(
                        KeyManagerFactory.getDefaultAlgorithm());
                keyManagers.init(keyStore, password);
            }
            TrustManagerFactory trustManagers = null;
            if (caPem != null && !caPem.isBlank()) {
                CertificateFactory factory =
                        CertificateFactory.getInstance("X.509");
                KeyStore trustStore = KeyStore.getInstance(
                        KeyStore.getDefaultType());
                trustStore.load(null, null);
                int index = 0;
                for (var certificate : factory.generateCertificates(
                        new ByteArrayInputStream(
                                caPem.getBytes(StandardCharsets.UTF_8)))) {
                    trustStore.setCertificateEntry("ca-" + index++,
                            (X509Certificate) certificate);
                }
                if (index == 0) {
                    throw new IllegalArgumentException("empty CA bundle");
                }
                trustManagers = TrustManagerFactory.getInstance(
                        TrustManagerFactory.getDefaultAlgorithm());
                trustManagers.init(trustStore);
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(
                    keyManagers == null ? null : keyManagers.getKeyManagers(),
                    trustManagers == null ? null
                            : trustManagers.getTrustManagers(),
                    null);
            return context;
        } catch (ServiceRegistryException e) {
            throw e;
        } catch (Exception e) {
            // Never echo material or parser detail that could carry it.
            throw new ServiceRegistryException(ErrorCodes.MTLS_CONFIG_INVALID,
                    400, "mTLS material could not be loaded for this "
                    + "service (check the client certificate, its "
                    + "password and the CA bundle references)");
        }
    }
}
