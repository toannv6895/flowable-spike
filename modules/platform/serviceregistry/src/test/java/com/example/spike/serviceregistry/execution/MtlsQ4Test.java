package com.example.spike.serviceregistry.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.FileInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Q4-7 mTLS against a real local TLS server requiring a client
 * certificate. All key material is generated at test runtime with
 * keytool into a temp directory; nothing is committed. Passwords
 * are random per run and reach the executor only through the
 * secret stub (the {@code secret://} seam).
 */
class MtlsQ4Test {

    private static Path dir;
    private static String password;
    private static HttpsServer server;
    private static String base;
    private static String clientP12Base64;
    private static String expiredClientP12Base64;
    private static String caPem;
    private static String wrongCaPem;

    @BeforeAll
    static void setUp() throws Exception {
        dir = Files.createTempDirectory("q4-mtls");
        password = UUID.randomUUID().toString();
        // CA + wrong CA
        genKeyPair("ca", "CN=Q4 Test CA",
                "-ext", "BC:c=ca:true", "-ext", "KU:c=keyCertSign");
        exportCert("ca", "ca.pem");
        genKeyPair("wrongca", "CN=Q4 Wrong CA",
                "-ext", "BC:c=ca:true", "-ext", "KU:c=keyCertSign");
        exportCert("wrongca", "wrongca.pem");
        // Server cert (SAN IP for 127.0.0.1), signed by CA
        genKeyPair("server", "CN=127.0.0.1");
        sign("server", "ca", "-ext", "SAN=IP:127.0.0.1");
        // Client cert signed by CA; expired client cert signed by CA
        genKeyPair("client", "CN=q4-client");
        sign("client", "ca");
        genKeyPair("expired", "CN=q4-expired");
        sign("expired", "ca", "-startdate", "-10d", "-validity", "1");

        caPem = Files.readString(dir.resolve("ca.pem"));
        wrongCaPem = Files.readString(dir.resolve("wrongca.pem"));
        clientP12Base64 = Base64.getEncoder().encodeToString(
                Files.readAllBytes(dir.resolve("client.p12")));
        expiredClientP12Base64 = Base64.getEncoder().encodeToString(
                Files.readAllBytes(dir.resolve("expired.p12")));

        KeyStore serverStore = KeyStore.getInstance("PKCS12");
        try (var in = new FileInputStream(
                dir.resolve("server.p12").toFile())) {
            serverStore.load(in, password.toCharArray());
        }
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(serverStore, password.toCharArray());
        KeyStore trustStore = KeyStore.getInstance(
                KeyStore.getDefaultType());
        trustStore.load(null, null);
        var factory = java.security.cert.CertificateFactory
                .getInstance("X.509");
        try (var in = new FileInputStream(dir.resolve("ca.pem").toFile())) {
            trustStore.setCertificateEntry("ca",
                    factory.generateCertificate(in));
        }
        TrustManagerFactory trustManagers = TrustManagerFactory
                .getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trustStore);
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keyManagers.getKeyManagers(),
                trustManagers.getTrustManagers(), null);

        server = HttpsServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverContext) {
            @Override
            public void configure(
                    com.sun.net.httpserver.HttpsParameters params) {
                params.setNeedClientAuth(true);
            }
        });
        server.createContext("/", exchange -> {
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        base = "https://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static void keytool(String... args) throws Exception {
        String[] command = new String[args.length + 1];
        command[0] = Path.of(System.getProperty("java.home"), "bin",
                "keytool").toString();
        System.arraycopy(args, 0, command, 1, args.length);
        Process process = new ProcessBuilder(command)
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream()
                .readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IllegalStateException(
                    "keytool failed: " + String.join(" ", args)
                            + "\n" + output);
        }
    }

    private static void genKeyPair(String alias, String dname,
                                   String... extra) throws Exception {
        String[] base = {"-genkeypair", "-alias", alias, "-keyalg",
                "RSA", "-keysize", "2048", "-validity", "30",
                "-dname", dname, "-keystore", alias + ".p12",
                "-storetype", "PKCS12", "-storepass", password,
                "-keypass", password};
        String[] all = new String[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        keytool(all);
    }

    private static void exportCert(String alias, String file)
            throws Exception {
        keytool("-exportcert", "-alias", alias, "-keystore",
                alias + ".p12", "-storetype", "PKCS12", "-storepass",
                password, "-rfc", "-file", file);
    }

    /** CSR from {@code alias}.p12, signed by {@code caAlias}, imported back. */
    private static void sign(String alias, String caAlias,
                             String... extra) throws Exception {
        keytool("-certreq", "-alias", alias, "-keystore",
                alias + ".p12", "-storetype", "PKCS12", "-storepass",
                password, "-file", alias + ".csr");
        String[] base = {"-gencert", "-alias", caAlias, "-keystore",
                caAlias + ".p12", "-storetype", "PKCS12", "-storepass",
                password, "-infile", alias + ".csr", "-outfile",
                alias + ".crt", "-rfc", "-validity", "30"};
        String[] all = new String[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        keytool(all);
        keytool("-importcert", "-alias", caAlias, "-keystore",
                alias + ".p12", "-storetype", "PKCS12", "-storepass",
                password, "-file", "ca.pem", "-noprompt");
        keytool("-importcert", "-alias", alias, "-keystore",
                alias + ".p12", "-storetype", "PKCS12", "-storepass",
                password, "-file", alias + ".crt", "-noprompt");
    }

    private ServiceDefinition mtlsDef() {
        var auth = new ServiceDefinition.AuthProfile("NONE", null, null,
                null, null, null, null, null, null, null, null, null,
                "secret://client-p12", "secret://client-pw",
                "secret://ca-pem");
        return Q4TestSupport.definition("t1", base, auth,
                Q4TestSupport.operation("GET", null, null));
    }

    private RestOperationExecutor executorWith(
            Map<String, String> secrets) {
        return Q4TestSupport.realExecutor(
                Q4TestSupport.secretsFor("t1", secrets));
    }

    @Test
    void correctClientCertAndCaSucceeds() {
        var executor = executorWith(Map.of(
                "secret://client-p12", clientP12Base64,
                "secret://client-pw", password,
                "secret://ca-pem", caPem));
        ServiceDefinition definition = mtlsDef();
        var result = executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of());
        assertThat(result.get("ok").asBoolean()).isTrue();
    }

    @Test
    void wrongCaFailsHandshake() {
        var executor = executorWith(Map.of(
                "secret://client-p12", clientP12Base64,
                "secret://client-pw", password,
                "secret://ca-pem", wrongCaPem));
        ServiceDefinition definition = mtlsDef();
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.SERVICE_CALL_FAILED);
    }

    @Test
    void expiredClientCertRejectedBeforeSend() {
        var executor = executorWith(Map.of(
                "secret://client-p12", expiredClientP12Base64,
                "secret://client-pw", password,
                "secret://ca-pem", caPem));
        ServiceDefinition definition = mtlsDef();
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.MTLS_CONFIG_INVALID);
    }

    @Test
    void wrongKeystorePasswordFailsWithoutLeakingSecret() {
        String wrong = UUID.randomUUID().toString();
        var executor = executorWith(Map.of(
                "secret://client-p12", clientP12Base64,
                "secret://client-pw", wrong,
                "secret://ca-pem", caPem));
        ServiceDefinition definition = mtlsDef();
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.MTLS_CONFIG_INVALID);
        try {
            executor.execute(definition,
                    definition.operations().get("op"), Map.of(),
                    List.of());
        } catch (ServiceRegistryException e) {
            assertThat(e.getMessage())
                    .doesNotContain(wrong)
                    .doesNotContain(password)
                    .doesNotContain(clientP12Base64.substring(0, 40));
        }
    }
}
