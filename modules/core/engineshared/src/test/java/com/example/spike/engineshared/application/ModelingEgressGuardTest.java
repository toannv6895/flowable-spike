package com.example.spike.engineshared.application;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;

import com.example.spike.kernel.net.AddressScope;
import org.junit.jupiter.api.Test;

/**
 * P0 modeling egress guard on the shared AddressScope table
 * (P0-08): ULA/CGNAT/metadata and numeric spellings are refused,
 * allowlist opens private but never metadata, mixed DNS blocks.
 */
class ModelingEgressGuardTest {

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByAddress(
                    AddressScope.parseLiteral(literal).orElseThrow());
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JdkModelingHttpTransport transport(
            String allowlist, Map<String, List<InetAddress>> dns) {
        return new JdkModelingHttpTransport(allowlist, "", 5, 1024,
                host -> {
                    List<InetAddress> answer = dns.get(host);
                    if (answer == null) {
                        throw new UnknownHostException(host);
                    }
                    return answer;
                });
    }

    @Test
    void blocksNonPublicSpellings() {
        JdkModelingHttpTransport open = transport("", Map.of());
        for (String url : List.of(
                "http://127.0.0.1/admin",
                "http://2130706433/admin",
                "http://0x7f.0.0.1/admin",
                "http://0177.0.0.1/admin",
                "http://[::ffff:127.0.0.1]/admin",
                "http://[fd00:ec2::254]/",
                "http://[fd00::1]/",
                "http://100.64.0.5/",
                "http://169.254.169.254/latest/meta-data/",
                "http://metadata.google.internal/",
                "http://localhost:8080/")) {
            IOException e = assertThrows(IOException.class,
                    () -> open.guard(url), url);
            assertTrue(e.getMessage().contains("non-public")
                    || e.getMessage().contains("metadata"), url);
        }
        assertThrows(IOException.class,
                () -> open.guard("file:///etc/passwd"));
        assertThrows(IOException.class,
                () -> open.guard("https://user:pw@example.com/"));
    }

    @Test
    void allowlistOpensPrivateNeverMetadata() throws Exception {
        JdkModelingHttpTransport allowlisted = transport(
                "api.example.test,*.internal.example,169.254.169.254",
                Map.of("api.example.test", List.of(ip("10.0.0.5")),
                        "a.internal.example", List.of(ip("10.0.0.6"))));
        allowlisted.guard("https://api.example.test/echo");
        allowlisted.guard("https://a.internal.example/echo");
        assertThrows(IOException.class,
                () -> allowlisted.guard("https://evil.test/"));
        // Even explicitly allowlisted, metadata stays refused.
        assertThrows(IOException.class, () -> allowlisted.guard(
                "http://169.254.169.254/latest/meta-data/"));
    }

    @Test
    void mixedDnsAnswerBlocks() {
        JdkModelingHttpTransport open = transport("", Map.of(
                "mixed.example.test",
                List.of(ip("93.184.216.34"), ip("10.0.0.5"))));
        assertThrows(IOException.class,
                () -> open.guard("https://mixed.example.test/"));
    }
}
