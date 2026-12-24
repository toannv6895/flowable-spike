package com.example.spike.sla.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.sla.infrastructure.persistence.SlaSignalEffectEntity;
import com.example.spike.sla.infrastructure.persistence.SlaSignalEffectRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * Effect-ledger unit regressions: first execution records + runs,
 * replay suppresses, effect failure propagates (ledger rolls back
 * with it in the real transaction), legacy null key runs untracked.
 * Atomicity against PostgreSQL is proven by the race integration
 * test, not here.
 */
class SlaSignalEffectLedgerServiceTest {

    private static final Instant NOW =
            Instant.parse("2026-12-24T03:00:00Z");

    private static PlatformTransactionManager noOpTxManager() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(
                    TransactionDefinition definition) {
                return mock(TransactionStatus.class);
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
    }

    private SlaSignalEffectLedgerService ledger(
            SlaSignalEffectRepository effects) {
        return new SlaSignalEffectLedgerService(effects,
                Clock.fixed(NOW, ZoneOffset.UTC), noOpTxManager());
    }

    @Test
    void firstExecutionRecordsLedgerAndRunsEffect() {
        SlaSignalEffectRepository effects =
                mock(SlaSignalEffectRepository.class);
        when(effects.existsByDedupeKey("dedupe-1")).thenReturn(false);
        AtomicInteger runs = new AtomicInteger();

        boolean applied = ledger(effects).executeOnce("tenant-1",
                "dedupe-1", "NOTIFY", runs::incrementAndGet);

        assertThat(applied).isTrue();
        assertThat(runs).hasValue(1);
        ArgumentCaptor<SlaSignalEffectEntity> saved =
                ArgumentCaptor.forClass(SlaSignalEffectEntity.class);
        verify(effects).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getDedupeKey()).isEqualTo("dedupe-1");
        assertThat(saved.getValue().getAction()).isEqualTo("NOTIFY");
        assertThat(saved.getValue().getAppliedAt()).isEqualTo(NOW);
    }

    @Test
    void replaySuppressesDuplicateEffect() {
        SlaSignalEffectRepository effects =
                mock(SlaSignalEffectRepository.class);
        when(effects.existsByDedupeKey("dedupe-1")).thenReturn(true);
        AtomicInteger runs = new AtomicInteger();

        boolean applied = ledger(effects).executeOnce("tenant-1",
                "dedupe-1", "REASSIGN", runs::incrementAndGet);

        assertThat(applied).isFalse();
        assertThat(runs).hasValue(0);
        verify(effects, never()).saveAndFlush(any());
    }

    @Test
    void effectFailurePropagatesSoReplayRetries() {
        SlaSignalEffectRepository effects =
                mock(SlaSignalEffectRepository.class);
        when(effects.existsByDedupeKey(any())).thenReturn(false);

        assertThatThrownBy(() -> ledger(effects).executeOnce("tenant-1",
                "dedupe-1", "RESOLVE", () -> {
                    throw new IllegalStateException("engine down");
                })).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void legacyNullKeyRunsUntracked() {
        SlaSignalEffectRepository effects =
                mock(SlaSignalEffectRepository.class);
        AtomicInteger runs = new AtomicInteger();

        boolean applied = ledger(effects).executeOnce("tenant-1", null,
                "NOTIFY", runs::incrementAndGet);

        assertThat(applied).isTrue();
        assertThat(runs).hasValue(1);
        verify(effects, never()).existsByDedupeKey(any());
    }
}
