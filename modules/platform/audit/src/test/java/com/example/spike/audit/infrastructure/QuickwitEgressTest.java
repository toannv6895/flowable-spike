package com.example.spike.audit.infrastructure;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * INTERNAL egress policy for the Quickwit base-url (P0 design
 * §3.3): private/loopback is expected, metadata/link-local and
 * user-info/scheme tricks fail startup validation.
 */
class QuickwitEgressTest {

    @Test
    void privateAndLoopbackPass() {
        JdkQuickwitTransport.validateBaseUrl(
                "http://localhost:7280", false);
        JdkQuickwitTransport.validateBaseUrl(
                "http://10.0.0.5:7280", false);
        JdkQuickwitTransport.validateBaseUrl(
                "http://quickwit.internal:7280", false);
        JdkQuickwitTransport.validateBaseUrl(
                "http://[fd00::5]:7280", false);
    }

    @Test
    void metadataAndTricksRefused() {
        for (String url : new String[] {
                "http://169.254.169.254:7280",
                "http://2852039166:7280",
                "http://[fd00:ec2::254]:7280",
                "http://[fe80::1]:7280",
                "http://metadata.google.internal:7280",
                "http://user:pw@localhost:7280",
                "ftp://localhost:7280",
                "http://0.0.0.0:7280" }) {
            assertThrows(IllegalStateException.class,
                    () -> JdkQuickwitTransport.validateBaseUrl(
                            url, false),
                    url);
        }
    }
}
