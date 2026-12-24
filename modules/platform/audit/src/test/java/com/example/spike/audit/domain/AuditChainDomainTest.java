package com.example.spike.audit.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.audit.application.AuditMasking;
import org.junit.jupiter.api.Test;

/**
 * Pure chain/masking rules: canonical hash sensitivity, IP/session
 * truncation, secret/sensitive diff masking (no raw secret, no
 * guessable hash without an HMAC key).
 */
class AuditChainDomainTest {

    private AuditChainHash.Row row(String detail) {
        return new AuditChainHash.Row("tenant-a", 1,
                AuditChainHash.genesis("tenant-a"),
                Instant.parse("2026-12-24T00:00:00.123456789Z"),
                "CONFIG", "thing.update", "USER", "alice", "thing",
                "1", "SUCCESS", detail, null, null, null, null, null,
                null, null, "corr-1", "hub", "hub/thing", "abc123",
                "10.0.0.0/24", null, false);
    }

    @Test
    void entryHashCoversContentAndTruncatesToMicros() {
        String hash = AuditChainHash.entryHash(row("detail"));
        assertThat(hash).hasSize(64);
        assertThat(AuditChainHash.entryHash(row("detail")))
                .isEqualTo(hash);
        assertThat(AuditChainHash.entryHash(row("tampered")))
                .isNotEqualTo(hash);
        // Nanosecond tail beyond timestamp(6) must not change hash.
        var micros = new AuditChainHash.Row("tenant-a", 1,
                AuditChainHash.genesis("tenant-a"),
                Instant.parse("2026-12-24T00:00:00.123456Z"),
                "CONFIG", "thing.update", "USER", "alice", "thing",
                "1", "SUCCESS", "detail", null, null, null, null,
                null, null, null, "corr-1", "hub", "hub/thing",
                "abc123", "10.0.0.0/24", null, false);
        assertThat(AuditChainHash.entryHash(micros)).isEqualTo(hash);
        // Genesis binds tenant.
        assertThat(AuditChainHash.genesis("tenant-a"))
                .isNotEqualTo(AuditChainHash.genesis("tenant-b"));
    }

    @Test
    void ipPrefixTruncatesAndRejectsGarbage() {
        assertThat(AuditChainHash.ipPrefix("203.0.113.87"))
                .isEqualTo("203.0.113.0/24");
        assertThat(AuditChainHash.ipPrefix("2001:db8:85a3::8a2e:370:7334"))
                .isEqualTo("2001:db8:85a3::/48");
        assertThat(AuditChainHash.ipPrefix("::1"))
                .isEqualTo("0:0:0::/48");
        assertThat(AuditChainHash.ipPrefix("999.1.1.1")).isNull();
        assertThat(AuditChainHash.ipPrefix("not-an-ip")).isNull();
        assertThat(AuditChainHash.ipPrefix(null)).isNull();
        assertThat(AuditChainHash.ipPrefix("  ")).isNull();
    }

    @Test
    void sessionRefIsTruncatedHashNeverRaw() {
        String ref = AuditChainHash.sessionRef("raw-session-id");
        assertThat(ref).hasSize(16).doesNotContain("raw");
        assertThat(AuditChainHash.sessionRef("raw-session-id"))
                .isEqualTo(ref);
        assertThat(AuditChainHash.sessionRef(null)).isNull();
    }

    @Test
    void diffMasksSecretAndSensitiveWithoutRawValues() {
        AuditMasking masking = new AuditMasking(null);
        var masked = masking.mask(Map.of(
                "password", List.of("old-pass", "new-pass"),
                "email", List.of("alice@example.com",
                        "bob@example.com"),
                "displayName", List.of("Alice", "Alice"),
                "retentionDays", List.of(365, 90)));
        assertThat(masked).isNotNull();
        assertThat(masked.json())
                .doesNotContain("old-pass").doesNotContain("new-pass")
                .doesNotContain("alice@example.com")
                .doesNotContain("bob@example.com")
                .doesNotContain("displayName")
                .contains("[redacted]").contains("a***@example.com")
                .contains("retentionDays");
        // No HMAC key: secret side carries no hash at all.
        assertThat(masked.json()).contains("\"field\":\"password\"");
        // email(2 sides) + retentionDays(2 sides) hash; password 0.
        assertThat(masked.json().split("\"hash\"", -1)).hasSize(5);
        assertThat(masked.hash()).hasSize(64);
    }

    @Test
    void diffWithHmacKeyHashesSecretDeterministically() {
        AuditMasking masking = new AuditMasking("test-key");
        var first = masking.mask(Map.of("apiToken",
                List.of("t1", "t2")));
        var second = masking.mask(Map.of("apiToken",
                List.of("t1", "t2")));
        assertThat(first.json()).contains("\"hash\"")
                .doesNotContain("t1").doesNotContain("\"t2\"");
        assertThat(first.hash()).isEqualTo(second.hash());
    }

    @Test
    void unchangedOrEmptyDiffIsNull() {
        AuditMasking masking = new AuditMasking(null);
        assertThat(masking.mask(null)).isNull();
        assertThat(masking.mask(Map.of())).isNull();
        assertThat(masking.mask(Map.of("name",
                List.of("same", "same")))).isNull();
    }
}
