package com.example.spike.audit.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditRequestContext;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Hash chain on real JPA/H2: gapless per-tenant seq, context
 * enrichment (module/screen/session/IP/correlation), masked diff,
 * scoped search, tamper detection and retention purge behind a
 * checkpoint anchor. PostgreSQL trigger/concurrency evidence is
 * in {@link AuditHashChainPgTest}.
 */
class AuditHashChainH2Test {

    private AuditChainTestHarness harness;

    @BeforeEach
    void setUp() {
        harness = AuditChainTestHarness.h2(
                "audit-chain-" + System.nanoTime());
    }

    @AfterEach
    void tearDown() {
        AuditRequestContext.clear();
        harness.close();
    }

    private Long record(String tenant, String category, String action,
                        String outcome) {
        return harness.tx(() -> harness.audit.record(
                AuditTrail.AuditEvent.user(tenant, category, action,
                        "alice", "thing", "1", outcome, "detail")));
    }

    @Test
    void chainIsGaplessPerTenantAndVerifies() {
        record("tenant-a", AuditDefaults.LOGIN, "oidc.login",
                AuditDefaults.SUCCESS);
        record("tenant-a", AuditDefaults.CONFIG, "thing.update",
                AuditDefaults.SUCCESS);
        record("tenant-b", AuditDefaults.LOGIN, "oidc.login",
                AuditDefaults.SUCCESS);
        record("tenant-a", AuditDefaults.DENIED, "oidc.login",
                AuditDefaults.DENY);

        var headA = harness.tx(() -> harness.chain.head("tenant-a"));
        assertThat(headA.lastSeq()).isEqualTo(3);
        assertThat(headA.lastHash()).hasSize(64);
        var headB = harness.tx(() -> harness.chain.head("tenant-b"));
        assertThat(headB.lastSeq()).isEqualTo(1);

        var verifyA = harness.tx(
                () -> harness.chain.verify("tenant-a"));
        assertThat(verifyA.ok()).isTrue();
        assertThat(verifyA.checked()).isEqualTo(3);
        assertThat(verifyA.legacyRows()).isZero();
        var verifyB = harness.tx(
                () -> harness.chain.verify("tenant-b"));
        assertThat(verifyB.ok()).isTrue();
        assertThat(verifyB.checked()).isEqualTo(1);
    }

    @Test
    void contextEnrichmentAndMaskedDiffStored() {
        AuditRequestContext.set(new AuditRequestContext.Current(
                "hub", "hub/secret", "raw-session-123",
                "203.0.113.87", "corr-42"));
        harness.tx(() -> harness.audit.record(
                AuditTrail.AuditEvent.user("tenant-a",
                        AuditDefaults.SECRET, "secret.put", "alice",
                        "secret", "api-key", AuditDefaults.SUCCESS,
                        "rotated")
                        .withDiff(Map.of(
                                "password", List.of("old", "new"),
                                "email", List.of("a@example.com",
                                        "b@example.com")))));
        AuditRequestContext.clear();

        var rows = harness.tx(() -> harness.audit.query("tenant-a",
                new AuditTrailReader.Query(null, null, null, null,
                        null, null, null, null, 10, 0, null, "hub",
                        "hub/secret", null, "corr-42", true, null,
                        null)));
        assertThat(rows).hasSize(1);
        var row = rows.get(0);
        assertThat(row.seq()).isEqualTo(1);
        assertThat(row.entryHash()).hasSize(64);
        assertThat(row.prevHash()).hasSize(64);
        assertThat(row.sessionRef()).hasSize(16)
                .doesNotContain("raw");
        assertThat(row.ipPrefix()).isEqualTo("203.0.113.0/24");
        assertThat(row.sensitive()).isTrue();
        assertThat(row.diffJson()).doesNotContain("\"old\"")
                .doesNotContain("a@example.com")
                .contains("[redacted]");
        assertThat(row.diffHash()).hasSize(64);

        // Scope filters actually narrow: wrong module = empty.
        var none = harness.tx(() -> harness.audit.query("tenant-a",
                new AuditTrailReader.Query(null, null, null, null,
                        null, null, null, null, 10, 0, null,
                        "identity", null, null, null, null, null,
                        null)));
        assertThat(none).isEmpty();
        // Tenant isolation on the same filters.
        var otherTenant = harness.tx(() -> harness.audit.query(
                "tenant-b", new AuditTrailReader.Query(null, null,
                        null, null, null, null, null, null, 10, 0)));
        assertThat(otherTenant).isEmpty();
    }

    @Test
    void tamperedRowFailsVerification() {
        record("tenant-a", AuditDefaults.CONFIG, "thing.create",
                AuditDefaults.SUCCESS);
        record("tenant-a", AuditDefaults.CONFIG, "thing.update",
                AuditDefaults.SUCCESS);
        // H2 has no append-only trigger (dev profile); simulate a
        // DB-level edit and prove verification catches it.
        harness.txRun(() -> harness.em.createNativeQuery(
                "update unified_audit set detail = 'forged'"
                        + " where tenant_id = 'tenant-a' and seq = 1")
                .executeUpdate());
        var result = harness.tx(
                () -> harness.chain.verify("tenant-a"));
        assertThat(result.ok()).isFalse();
        assertThat(result.reason()).isEqualTo("ENTRY_HASH_MISMATCH");
        assertThat(result.firstBadSeq()).isEqualTo(1);
    }

    @Test
    void deletedMiddleRowFailsVerification() {
        record("tenant-a", AuditDefaults.CONFIG, "thing.create",
                AuditDefaults.SUCCESS);
        record("tenant-a", AuditDefaults.CONFIG, "thing.update",
                AuditDefaults.SUCCESS);
        record("tenant-a", AuditDefaults.CONFIG, "thing.delete",
                AuditDefaults.SUCCESS);
        harness.txRun(() -> harness.em.createNativeQuery(
                "delete from unified_audit"
                        + " where tenant_id = 'tenant-a' and seq = 2")
                .executeUpdate());
        var result = harness.tx(
                () -> harness.chain.verify("tenant-a"));
        assertThat(result.ok()).isFalse();
        assertThat(result.reason()).isEqualTo("SEQ_GAP");
        assertThat(result.firstBadSeq()).isEqualTo(2);
    }

    /**
     * Regression (2026-12-25): several audit writes for a brand-new
     * tenant inside ONE caller transaction (process start writes
     * process + task scoped rows) must all chain. The H2
     * insert-if-absent guard does not see the head row inserted
     * earlier in the same transaction, so the second insert hit
     * the primary key; the caught exception marked the caller
     * transaction rollback-only and the business action rolled
     * back with UnexpectedRollbackException.
     */
    @Test
    void multipleWritesInOneTransactionChainGaplessly() {
        Long[] ids = harness.tx(() -> new Long[] {
                harness.audit.recordScoped(AuditTrail.scopedBuilder()
                        .tenantId("tenant-new").scopeType("bpmn")
                        .scopeId("inst-1").type("process")
                        .content("started")),
                harness.audit.recordScoped(AuditTrail.scopedBuilder()
                        .tenantId("tenant-new").scopeType("bpmn")
                        .scopeId("inst-1").subScopeId("task-1")
                        .type("task").content("created")),
                harness.audit.record(AuditTrail.AuditEvent.user(
                        "tenant-new", AuditDefaults.CONFIG,
                        "thing.update", "alice", "thing", "1",
                        AuditDefaults.SUCCESS, "detail"))});
        assertThat(ids).doesNotContainNull();
        var head = harness.tx(() -> harness.chain.head("tenant-new"));
        assertThat(head.lastSeq()).isEqualTo(3);
        var verify = harness.tx(
                () -> harness.chain.verify("tenant-new"));
        assertThat(verify.ok()).isTrue();
        assertThat(verify.checked()).isEqualTo(3);
    }

    @Test
    void retentionPurgeAnchorsCheckpointAndChainStillVerifies() {
        record("tenant-a", AuditDefaults.CONFIG, "thing.create",
                AuditDefaults.SUCCESS);
        record("tenant-a", AuditDefaults.CONFIG, "thing.update",
                AuditDefaults.SUCCESS);
        // Age the rows past a 30-day retention.
        harness.txRun(() -> harness.em.createNativeQuery(
                "update unified_audit set created_at ="
                        + " timestampadd(day, -40, created_at)")
                .executeUpdate());
        // created_at is hash-covered: ageing via SQL breaks the
        // hash, so re-chain is impossible here — instead verify
        // purge mechanics on rows whose hash no longer matters
        // for the anchor (anchor hash is taken from the row).
        var updated = harness.tx(() -> harness.chain.updateRetention(
                "tenant-a", 30, "admin"));
        assertThat(updated.retentionDays()).isEqualTo(30);
        assertThat(updated.source()).isEqualTo("tenant");

        var dry = harness.tx(() -> harness.chain.purge("tenant-a",
                "admin", true));
        assertThat(dry.purgedRows()).isEqualTo(2);
        assertThat(dry.upToSeq()).isEqualTo(2);

        var purged = harness.tx(() -> harness.chain.purge("tenant-a",
                "admin", false));
        assertThat(purged.purgedRows()).isEqualTo(2);
        assertThat(purged.anchorHash()).hasSize(64);

        var head = harness.tx(() -> harness.chain.head("tenant-a"));
        assertThat(head.checkpointSeq()).isEqualTo(2);
        // Remaining chain: retention-change + purge rows (seq 3,4)
        // verify from the checkpoint anchor.
        var verify = harness.tx(
                () -> harness.chain.verify("tenant-a"));
        assertThat(verify.ok()).isTrue();
        assertThat(verify.fromSeq()).isEqualTo(3);
        assertThat(verify.checked()).isEqualTo(2);
    }

    @Test
    void retentionBoundsAndKeepForever() {
        var forever = harness.tx(() -> harness.chain.updateRetention(
                "tenant-a", 0, "admin"));
        assertThat(forever.retentionDays()).isZero();
        var purge = harness.tx(() -> harness.chain.purge("tenant-a",
                "admin", false));
        assertThat(purge.purgedRows()).isZero();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> harness.tx(() -> harness.chain.updateRetention(
                        "tenant-a", 7, "admin")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
