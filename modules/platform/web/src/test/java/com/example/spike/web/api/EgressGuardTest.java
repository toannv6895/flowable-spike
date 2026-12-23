package com.example.spike.web.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.kernel.net.AddressScope.Scope;
import com.example.spike.web.api.EgressBlockedException.Reason;
import org.junit.jupiter.api.Test;

/**
 * P0 SSRF egress vectors (design §3.3/§6, adversarial P0-05..08):
 * AddressScope CIDR table, URL tricks, three trust classes,
 * allowlist semantics and mixed DNS answers. DNS is scripted
 * through the resolver seam; no test touches the network.
 */
class EgressGuardTest {

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByAddress(
                    AddressScope.parseLiteral(literal).orElseThrow());
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Resolver scripted per host; unknown hosts do not resolve. */
    private static EgressGuard guard(Map<String, List<InetAddress>> dns,
                                     List<String> userAllowlist,
                                     List<String> operatorAllowlist,
                                     boolean httpsRequired) {
        return new EgressGuard(host -> {
            List<InetAddress> answer = dns.get(host);
            if (answer == null) {
                throw new UnknownHostException(host);
            }
            return answer;
        }, userAllowlist, operatorAllowlist, httpsRequired);
    }

    private static EgressGuard guard() {
        return guard(Map.of(
                "api.example.com", List.of(ip("93.184.216.34")),
                "mixed.example.com",
                List.of(ip("93.184.216.34"), ip("10.0.0.5")),
                "internal.example.com", List.of(ip("10.0.0.5")),
                "rebind.example.com", List.of(ip("169.254.169.254"))),
                List.of(), List.of(), true);
    }

    private static Reason blockedReason(EgressGuard guard, String url) {
        return assertThrows(EgressBlockedException.class,
                () -> guard.checkUserDefined(url)).reason();
    }

    // ---- AddressScope vector ------------------------------------

    @Test
    void addressScopeVector() {
        Map<String, Scope> vectors = Map.ofEntries(
                Map.entry("8.8.8.8", Scope.PUBLIC),
                Map.entry("100.128.0.1", Scope.PUBLIC),
                Map.entry("172.32.0.1", Scope.PUBLIC),
                Map.entry("10.0.0.1", Scope.PRIVATE),
                Map.entry("172.16.0.1", Scope.PRIVATE),
                Map.entry("172.31.255.255", Scope.PRIVATE),
                Map.entry("192.168.1.1", Scope.PRIVATE),
                Map.entry("100.64.0.1", Scope.PRIVATE),
                Map.entry("100.127.255.255", Scope.PRIVATE),
                Map.entry("127.0.0.1", Scope.LOOPBACK),
                Map.entry("127.1", Scope.LOOPBACK),
                Map.entry("2130706433", Scope.LOOPBACK),
                Map.entry("0x7f000001", Scope.LOOPBACK),
                Map.entry("017700000001", Scope.LOOPBACK),
                Map.entry("0x7f.0.0.1", Scope.LOOPBACK),
                Map.entry("0177.0.0.1", Scope.LOOPBACK),
                Map.entry("169.254.169.254", Scope.METADATA),
                Map.entry("169.254.1.1", Scope.LINK_LOCAL),
                Map.entry("224.0.0.1", Scope.MULTICAST),
                Map.entry("0.0.0.0", Scope.UNSPECIFIED),
                Map.entry("0.1.2.3", Scope.RESERVED),
                Map.entry("192.0.0.1", Scope.RESERVED),
                Map.entry("192.0.2.1", Scope.RESERVED),
                Map.entry("198.18.0.1", Scope.RESERVED),
                Map.entry("198.51.100.1", Scope.RESERVED),
                Map.entry("203.0.113.1", Scope.RESERVED),
                Map.entry("240.0.0.1", Scope.RESERVED),
                Map.entry("255.255.255.255", Scope.RESERVED),
                Map.entry("::", Scope.UNSPECIFIED),
                Map.entry("::1", Scope.LOOPBACK),
                Map.entry("::ffff:127.0.0.1", Scope.LOOPBACK),
                Map.entry("::ffff:169.254.169.254", Scope.METADATA),
                Map.entry("::ffff:8.8.8.8", Scope.PUBLIC),
                Map.entry("::127.0.0.1", Scope.LOOPBACK),
                Map.entry("fd00:ec2::254", Scope.METADATA),
                Map.entry("fd00::1", Scope.PRIVATE),
                Map.entry("fc00::1", Scope.PRIVATE),
                Map.entry("fe80::1", Scope.LINK_LOCAL),
                Map.entry("fec0::1", Scope.PRIVATE),
                Map.entry("ff02::1", Scope.MULTICAST),
                Map.entry("100::1", Scope.RESERVED),
                Map.entry("2001:db8::1", Scope.RESERVED),
                Map.entry("64:ff9b::a9fe:a9fe", Scope.METADATA),
                Map.entry("64:ff9b::808:808", Scope.RESERVED),
                Map.entry("64:ff9b:1:7f00:0:1::", Scope.LOOPBACK),
                Map.entry("2002:7f00:1::1", Scope.LOOPBACK),
                Map.entry("2606:4700:4700::1111", Scope.PUBLIC));
        vectors.forEach((literal, scope) -> assertEquals(scope,
                AddressScope.classify(
                        AddressScope.parseLiteral(literal)
                                .orElseThrow()),
                literal));
        assertTrue(AddressScope.parseLiteral("example.com").isEmpty());
        assertTrue(AddressScope.isNumericLiteralCandidate("1.2.3.4.5"));
        assertTrue(AddressScope.isNumericLiteralCandidate("999.1.1.1"));
    }

    // ---- USER_DEFINED -------------------------------------------

    @Test
    void userDefinedBlocksNonPublicWithoutAllowlist() {
        EgressGuard guard = guard();
        // Empty allowlist must not disable the guard (P0-05).
        assertEquals(Reason.METADATA, blockedReason(guard,
                "http://169.254.169.254/latest/meta-data/"));
        assertEquals(Reason.METADATA, blockedReason(guard,
                "http://[fd00:ec2::254]/"));
        assertEquals(Reason.METADATA, blockedReason(guard,
                "http://metadata.google.internal/computeMetadata/v1/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://127.0.0.1:8080/api"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://2130706433/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://0x7f.0.0.1/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://0177.0.0.1/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://127.1/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://[::ffff:127.0.0.1]/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://localhost:18080/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://foo.localhost/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://10.0.0.5/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://100.64.0.5/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://[fd00::1]/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://internal.example.com/"));
        // Mixed public+private DNS answer: any non-public blocks.
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "https://mixed.example.com/"));
        assertEquals(Reason.METADATA, blockedReason(guard,
                "https://rebind.example.com/"));
        // Unresolvable host is refused, not handed to transport.
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "https://nope.example.com/"));
    }

    @Test
    void userDefinedUrlTricks() {
        EgressGuard guard = guard();
        assertEquals(Reason.USERINFO, blockedReason(guard,
                "https://api.example.com@127.0.0.1/"));
        assertEquals(Reason.USERINFO, blockedReason(guard,
                "https://user:pw@api.example.com/"));
        assertEquals(Reason.SCHEME, blockedReason(guard,
                "file:///etc/passwd"));
        assertEquals(Reason.SCHEME, blockedReason(guard,
                "gopher://api.example.com/"));
        assertEquals(Reason.HOST_MISSING, blockedReason(guard,
                "https:///path"));
        assertEquals(Reason.HOST_MISSING, blockedReason(guard,
                "https://1.2.3.4.5/"));
        assertEquals(Reason.HOST_MISSING, blockedReason(guard,
                "https://999.1.1.1/"));
        assertEquals(Reason.HOST_MISSING, blockedReason(guard,
                "https://api.example.com:99999/"));
        assertEquals(Reason.HOST_MISSING, blockedReason(guard,
                "https://api.example.com:abc/"));
        assertEquals(Reason.NON_PUBLIC, blockedReason(guard,
                "http://127.0.0.1./"));
        assertEquals(Reason.METADATA, blockedReason(guard,
                "http://metadata.google.internal./"));
    }

    @Test
    void userDefinedPublicPassesWithoutHardAllowlist() throws Exception {
        EgressGuard guard = guard();
        // DL-P0-06: prod is not forced into a hard allowlist.
        guard.checkUserDefined("https://api.example.com/v1");
        guard.checkUserDefined("http://api.example.com/v1");
        guard.checkUserDefined("https://api.example.com./v1");
        guard.checkUserDefined("https://8.8.8.8/v1");
    }

    @Test
    void allowlistOpensPrivateButNeverMetadata() throws Exception {
        EgressGuard guard = guard(Map.of(
                "erp.corp.example", List.of(ip("10.0.0.5")),
                "api.example.com", List.of(ip("93.184.216.34"))),
                List.of("erp.corp.example:8443", "127.0.0.1"),
                List.of(), true);
        guard.checkUserDefined("https://erp.corp.example:8443/api");
        guard.checkUserDefined("http://127.0.0.1:18080/api");
        // Allowlist configured => exclusive, and port must match.
        assertEquals(Reason.NOT_ALLOWLISTED, blockedReason(guard,
                "https://erp.corp.example:443/api"));
        assertEquals(Reason.NOT_ALLOWLISTED, blockedReason(guard,
                "https://api.example.com/api"));

        EgressGuard metadataAllowlisted = guard(Map.of(),
                List.of("169.254.169.254", "metadata.google.internal",
                        "[fd00:ec2::254]"),
                List.of(), true);
        assertEquals(Reason.METADATA,
                blockedReason(metadataAllowlisted,
                        "http://169.254.169.254/"));
        assertEquals(Reason.METADATA,
                blockedReason(metadataAllowlisted,
                        "http://metadata.google.internal/"));
        assertEquals(Reason.METADATA,
                blockedReason(metadataAllowlisted,
                        "http://[fd00:ec2::254]/"));

        // Allowlisted hostname resolving to metadata still blocks.
        EgressGuard rebind = guard(Map.of("erp.corp.example",
                List.of(ip("169.254.169.254"))),
                List.of("erp.corp.example"), List.of(), true);
        assertEquals(Reason.METADATA, blockedReason(rebind,
                "https://erp.corp.example/"));
    }

    @Test
    void allowlistWildcardAndLiteralSpelling() throws Exception {
        EgressGuard guard = guard(Map.of(
                "a.internal.example", List.of(ip("10.0.0.5")),
                "internal.example", List.of(ip("10.0.0.6"))),
                List.of("*.internal.example", "127.1"),
                List.of(), true);
        guard.checkUserDefined("https://a.internal.example/");
        // Wildcard does not match the bare domain.
        assertEquals(Reason.NOT_ALLOWLISTED, blockedReason(guard,
                "https://internal.example/"));
        // Literal entry matches by address, not spelling.
        guard.checkUserDefined("http://127.0.0.1:9000/");
        guard.checkUserDefined("http://2130706433:9000/");
    }

    // ---- OPERATOR ------------------------------------------------

    @Test
    void operatorRequiresHttpsAndBlocksPrivate() throws Exception {
        EgressGuard guard = guard();
        guard.checkOperator("https://api.example.com/token");
        EgressBlockedException http = assertThrows(
                EgressBlockedException.class,
                () -> guard.checkOperator("http://api.example.com/token"));
        assertEquals(Reason.SCHEME, http.reason());
        assertEquals(Reason.NON_PUBLIC, assertThrows(
                EgressBlockedException.class,
                () -> guard.checkOperator(
                        "https://internal.example.com/token")).reason());
        assertEquals(Reason.METADATA, assertThrows(
                EgressBlockedException.class,
                () -> guard.checkOperator(
                        "https://169.254.169.254/token")).reason());

        // Allowlist exempts on-prem http/private, but is not
        // exclusive for public https hosts.
        EgressGuard onPrem = guard(Map.of(
                "idp.corp.example", List.of(ip("10.0.0.9")),
                "api.example.com", List.of(ip("93.184.216.34"))),
                List.of(), List.of("idp.corp.example"), true);
        onPrem.checkOperator("http://idp.corp.example/token");
        onPrem.checkOperator("https://api.example.com/token");

        // Dev profile: https not required, private still guarded.
        EgressGuard dev = guard(Map.of(
                "api.example.com", List.of(ip("93.184.216.34"))),
                List.of(), List.of(), false);
        dev.checkOperator("http://api.example.com/token");
    }

    // ---- INTERNAL -------------------------------------------------

    @Test
    void internalAllowsPrivateBlocksMetadata() throws Exception {
        EgressGuard guard = guard();
        guard.checkInternal("http://localhost:7280");
        guard.checkInternal("http://10.0.0.5:7280");
        guard.checkInternal("http://[fd00::5]:7280");
        assertEquals(Reason.METADATA, assertThrows(
                EgressBlockedException.class,
                () -> guard.checkInternal(
                        "http://169.254.169.254:7280")).reason());
        assertEquals(Reason.NON_PUBLIC, assertThrows(
                EgressBlockedException.class,
                () -> guard.checkInternal(
                        "http://[fe80::1]:7280")).reason());
        assertEquals(Reason.USERINFO, assertThrows(
                EgressBlockedException.class,
                () -> guard.checkInternal(
                        "http://user:pw@localhost:7280")).reason());
        assertEquals(Reason.SCHEME, assertThrows(
                EgressBlockedException.class,
                () -> guard.checkInternal("ftp://localhost:7280"))
                .reason());
    }

    @Test
    void targetPinsCheckedAddressesAndCanonicalAuthority()
            throws Exception {
        EgressGuard guard = guard(Map.of(
                "api.example.com",
                List.of(ip("93.184.216.34"), ip("2606:4700:4700::1111"),
                        ip("93.184.216.34"))),
                List.of(), List.of(), true);
        EgressTarget target = guard.checkUserDefined(
                "https://API.example.com./v1?x=1#frag");
        assertEquals("api.example.com", target.host());
        assertEquals(443, target.port());
        assertEquals("https://api.example.com/v1?x=1",
                target.uri().toString());
        // Deduped, resolver order preserved (fallback order).
        assertEquals(2, target.pinnedAddresses().size());
        assertEquals("93.184.216.34",
                target.pinnedAddresses().get(0).getHostAddress());
        target.claim();
        // Single-use: a replayed target is refused.
        assertThrows(java.io.IOException.class, target::claim);
    }

    @Test
    void internalUnresolvableIsRefusedForPinning() {
        EgressGuard guard = guard();
        assertEquals(Reason.NON_PUBLIC, assertThrows(
                EgressBlockedException.class,
                () -> guard.checkInternal(
                        "http://quickwit.internal:7280")).reason());
    }

    @Test
    void blockedMessageCarriesNoUserinfoOrQuery() {
        EgressGuard guard = guard();
        EgressBlockedException e = assertThrows(
                EgressBlockedException.class,
                () -> guard.checkUserDefined(
                        "https://user:s3cr3t@127.0.0.1/?token=abc"));
        assertTrue(!e.getMessage().contains("s3cr3t"));
        assertTrue(!e.getMessage().contains("token=abc"));
    }
}
