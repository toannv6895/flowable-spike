package com.example.spike.governance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.design.api.DesignException;
import org.junit.jupiter.api.Test;

/**
 * Hub/Git slice B: git DNS pin anti-rebinding. The host
 * resolves once, every answer is scope-checked, and the
 * validated addresses freeze in a single-use TTL pin handed to
 * libcurl as {@code http.curloptResolve}; a rebound second
 * answer is never consulted.
 */
class GitDnsPinTest {

    private static final Instant T0 =
            Instant.parse("2026-12-24T00:00:00Z");

    /** Governance with only the egress fields wired. */
    private static GovernanceService governance(
            String allowlist, boolean production,
            GovernanceService.GitHostResolver resolver) {
        GovernanceService service = new GovernanceService(
                null, null, null, null, null, null, null, null,
                null, null, "/tmp/git-dns-pin-test", "",
                allowlist, production, false, resolver,
                "group:admin");
        service.gitClock(() -> T0);
        return service;
    }

    private static GovernanceService.ValidatedRemote https(
            GovernanceService service, String url) {
        return service.validateRemoteUrl(url, "tenant-a");
    }

    private static InetAddress ip(String text) {
        try {
            return InetAddress.getByName(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void rebindingSecondAnswerNeverUsed() throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        GovernanceService service = governance(
                "github.com", false, host -> resolves
                        .incrementAndGet() == 1
                        ? new InetAddress[] {
                                ip("93.184.216.34") }
                        : new InetAddress[] {
                                ip("169.254.169.254") });
        GitDnsPin pin = service.pinHttpsEgress(https(service,
                "https://github.com/org/repo.git"));
        assertThat(resolves).hasValue(1);
        assertThat(pin.consume(T0)).isEqualTo(
                "github.com:443:93.184.216.34");
        assertThat(resolves).hasValue(1);
    }

    @Test
    void mixedAnswersBlockedByScope() throws Exception {
        // One metadata answer poisons the whole set, even
        // allowlisted: libcurl could pick any pinned address.
        GovernanceService metadata = governance(
                "github.com", false, host -> new InetAddress[] {
                        ip("93.184.216.34"),
                        ip("169.254.169.254") });
        assertThatThrownBy(() -> metadata.pinHttpsEgress(
                https(metadata,
                        "https://github.com/org/repo.git")))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("not allowed");

        // Private answer without allowlist entry: blocked.
        GovernanceService priv = governance("", false,
                host -> new InetAddress[] {
                        ip("93.184.216.34"), ip("10.0.0.5") });
        assertThatThrownBy(() -> priv.pinHttpsEgress(
                https(priv, "https://git.example/org/repo.git")))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("non-public");

        // Allowlisted private host (on-prem) pins its private
        // address; TLS still verifies the hostname.
        GovernanceService onPrem = governance(
                "git.internal:8443", true,
                host -> new InetAddress[] { ip("10.0.0.5") });
        GitDnsPin pin = onPrem.pinHttpsEgress(https(onPrem,
                "https://git.internal:8443/org/repo.git"));
        assertThat(pin.consume(T0)).isEqualTo(
                "git.internal:8443:10.0.0.5");
    }

    @Test
    void outsideAllowlistAndMetadataNameBlockBeforeResolve()
            throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        GovernanceService prod = governance("github.com", true,
                host -> {
                    resolves.incrementAndGet();
                    return new InetAddress[] {
                            ip("93.184.216.34") };
                });
        assertThatThrownBy(() -> prod.pinHttpsEgress(https(prod,
                "https://evil.example/org/repo.git")))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("allowlist");
        assertThatThrownBy(() -> prod.pinHttpsEgress(https(prod,
                "https://metadata.google.internal/r.git")))
                .isInstanceOf(DesignException.class);
        assertThat(resolves).hasValue(0);
    }

    @Test
    void literalHostPinsNothingAndMetadataLiteralBlocked()
            throws Exception {
        AtomicInteger resolves = new AtomicInteger();
        GovernanceService service = governance("", false,
                host -> {
                    resolves.incrementAndGet();
                    return new InetAddress[] {
                            ip("93.184.216.34") };
                });
        GitDnsPin pin = service.pinHttpsEgress(https(service,
                "https://93.184.216.34/org/repo.git"));
        assertThat(pin.consume(T0)).isNull();
        assertThat(resolves).hasValue(0);
        assertThatThrownBy(() -> service.pinHttpsEgress(
                https(service,
                        "https://169.254.169.254/r.git")))
                .isInstanceOf(DesignException.class);
        // IPv4-mapped spelling of metadata is still metadata.
        assertThatThrownBy(() -> service.pinHttpsEgress(
                https(service,
                        "https://[::ffff:169.254.169.254]/r.git")))
                .isInstanceOf(DesignException.class);
    }

    @Test
    void singleUseAndTtlExpiryFailClosed() throws Exception {
        GitDnsPin pin = GitDnsPin.of("github.com", 443,
                List.of(ip("93.184.216.34")), T0);
        assertThat(pin.fresh(T0.plusSeconds(119))).isTrue();
        assertThat(pin.consume(T0.plusSeconds(119)))
                .contains("93.184.216.34");
        assertThatThrownBy(() -> pin.consume(T0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already used");

        GitDnsPin stale = GitDnsPin.of("github.com", 443,
                List.of(ip("93.184.216.34")), T0);
        assertThat(stale.fresh(T0.plusSeconds(121))).isFalse();
        assertThatThrownBy(
                () -> stale.consume(T0.plusSeconds(121)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void addressFormattingDedupCapAndScopedRejection()
            throws Exception {
        List<InetAddress> many = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            many.add(ip("93.184.216." + i));
        }
        many.add(ip("93.184.216.1"));
        GitDnsPin pin = GitDnsPin.of("github.com", 443, many, T0);
        String value = pin.consume(T0);
        assertThat(value.split(",")).hasSize(
                GitDnsPin.MAX_ADDRESSES);
        assertThat(value).startsWith(
                "github.com:443:93.184.216.1,");

        GitDnsPin v6 = GitDnsPin.of("git.example", 443,
                List.of(ip("2606:4700:4700::1111")), T0);
        // Plain unbracketed IPv6 in the resolve grammar.
        assertThat(v6.consume(T0)).startsWith(
                "git.example:443:2606:4700:4700:")
                .endsWith(":1111").doesNotContain("[");

        Inet6Address scoped = Inet6Address.getByAddress(null,
                ip("fe80::1").getAddress(), 3);
        assertThatThrownBy(() -> GitDnsPin.of("git.example",
                443, List.of(scoped), T0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("scoped");
    }

    @Test
    void canonicalRemoteMatchesPinHost() throws Exception {
        GovernanceService service = governance(
                "github.com", false,
                host -> new InetAddress[] {
                        ip("93.184.216.34") });
        var upper = https(service,
                "https://GITHUB.COM./org/repo.git");
        assertThat(upper.remote()).isEqualTo(
                "https://github.com/org/repo.git");
        assertThat(upper.host()).isEqualTo("github.com");
        var explicit = https(service,
                "https://github.com:443/org/repo.git");
        assertThat(explicit.remote()).isEqualTo(
                "https://github.com:443/org/repo.git");
        assertThat(explicit.port()).isEqualTo(443);
    }
}
