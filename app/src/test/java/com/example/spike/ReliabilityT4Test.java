package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.spike.audit.application.AuditOutboxRelay;
import com.example.spike.audit.application.QuickwitClient;
import com.example.spike.audit.infrastructure.AuditOutboxEntity;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.kernel.concurrent.BackoffPolicy;
import com.example.spike.kernel.concurrent.TokenBucket;
import com.example.spike.notification.application.EmailRecoveryWorker;
import com.example.spike.notification.application.EmailSender;
import com.example.spike.notification.application.NotificationProperties;
import com.example.spike.notification.domain.EmailSendResult;
import com.example.spike.notification.infrastructure.persistence.EmailQueueEntity;
import com.example.spike.notification.infrastructure.persistence.EmailQueueRepository;
import jakarta.servlet.FilterChain;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Seeded regression for fix-all T4 (L69/L70/L71-config/L75/L76/L78/L79).
 * Pairwise: retry x load-shed (shed returns Retry-After, backoff
 * spreads), fairness (tenant A exhausted, B unaffected), poison
 * isolation (email + audit), scheduler head-of-line.
 */
class ReliabilityT4Test {

    @Test
    void backoffCeilingDoublesCapsAndJitterStaysInside() {
        BackoffPolicy policy = new BackoffPolicy(
                Duration.ofSeconds(5), Duration.ofMinutes(5),
                new Random(42));
        assertThat(policy.ceiling(1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(policy.ceiling(2)).isEqualTo(Duration.ofSeconds(10));
        assertThat(policy.ceiling(3)).isEqualTo(Duration.ofSeconds(20));
        assertThat(policy.ceiling(20)).isEqualTo(Duration.ofMinutes(5));
        for (int i = 0; i < 200; i++) {
            Duration d = policy.delay(3);
            assertThat(d).isBetween(Duration.ZERO, Duration.ofSeconds(20));
        }
    }

    @Test
    void tokenBucketFairnessTenantAExhaustedTenantBUnaffected() {
        AtomicLong clock = new AtomicLong();
        TokenBucket bucket = new TokenBucket(3, 1.0, 100, clock::get);
        assertThat(bucket.tryAcquire("a").allowed()).isTrue();
        assertThat(bucket.tryAcquire("a").allowed()).isTrue();
        assertThat(bucket.tryAcquire("a").allowed()).isTrue();
        TokenBucket.Decision denied = bucket.tryAcquire("a");
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfter()).isPositive();
        // Fairness: tenant B still has a full bucket.
        assertThat(bucket.tryAcquire("b").allowed()).isTrue();
        // Refill after 1s admits A again.
        clock.addAndGet(Duration.ofSeconds(1).toNanos());
        assertThat(bucket.tryAcquire("a").allowed()).isTrue();
    }

    @Test
    void loadShedFilterReturns429WithRetryAfterAndSparesHealth()
            throws Exception {
        LoadShedFilter filter = new LoadShedFilter(true, 10, 60, 2);
        FilterChain chain = (req, res) -> { };
        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse ok = new MockHttpServletResponse();
            filter.doFilter(request("/api/records", "tenant-a"), ok, chain);
            assertThat(ok.getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse shed = new MockHttpServletResponse();
        filter.doFilter(request("/api/records", "tenant-a"), shed, chain);
        assertThat(shed.getStatus()).isEqualTo(429);
        assertThat(shed.getHeader("Retry-After")).isNotBlank();
        // Other tenant unaffected (fairness), health never shed.
        MockHttpServletResponse other = new MockHttpServletResponse();
        filter.doFilter(request("/api/records", "tenant-b"), other, chain);
        assertThat(other.getStatus()).isEqualTo(200);
        MockHttpServletResponse health = new MockHttpServletResponse();
        filter.doFilter(request("/actuator/health/readiness", "tenant-a"),
                health, chain);
        assertThat(health.getStatus()).isEqualTo(200);
    }

    private MockHttpServletRequest request(String uri, String tenant) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(uri);
        request.addHeader("X-Tenant", tenant);
        return request;
    }

    @Test
    void schedulerPoolEightDoesNotHeadOfLineBlock() throws Exception {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(8);
        scheduler.initialize();
        try {
            CountDownLatch blockersStarted = new CountDownLatch(4);
            CountDownLatch release = new CountDownLatch(1);
            for (int i = 0; i < 4; i++) {
                scheduler.execute(() -> {
                    blockersStarted.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertThat(blockersStarted.await(5, TimeUnit.SECONDS)).isTrue();
            CountDownLatch probe = new CountDownLatch(1);
            scheduler.execute(probe::countDown);
            // With the old single-thread default this probe would wait
            // for a blocker; pool=8 runs it immediately.
            assertThat(probe.await(5, TimeUnit.SECONDS)).isTrue();
            release.countDown();
        } finally {
            scheduler.shutdown();
        }
    }

    @Test
    void reliabilityPropertiesCarryDeadlinesAndShutdownEnvelope()
            throws Exception {
        Properties app = load("/application.properties");
        assertThat(app.getProperty("spring.task.scheduling.pool.size"))
                .contains(":8}");
        assertThat(app.getProperty("server.shutdown"))
                .isEqualTo("graceful");
        assertThat(app.getProperty(
                "management.endpoint.health.group.readiness.include"))
                .contains("db");
        assertThat(app.getProperty(
                "spike.reliability.max-concurrent-requests"))
                .contains(":160}");
        Properties pg = load("/application-postgres.properties");
        String initSql = pg.getProperty(
                "spring.datasource.hikari.connection-init-sql");
        assertThat(initSql).contains("statement_timeout")
                .contains("lock_timeout")
                .contains("idle_in_transaction_session_timeout");
    }

    private Properties load(String resource) throws Exception {
        Properties properties = new Properties();
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            properties.load(in);
        }
        return properties;
    }

    @Test
    void emailRecoveryPoisonRowDoesNotBlockGoodRow() {
        EmailQueueRepository repo = mock(EmailQueueRepository.class);
        EmailSender sender = mock(EmailSender.class);
        NotificationProperties props = new NotificationProperties();
        props.getMail().setEnabled(true);
        EmailQueueEntity poison = email(1L, "poison@example.com");
        EmailQueueEntity good = email(2L, "good@example.com");
        when(repo.findDueForRecovery(any(), any(), anyInt(), any()))
                .thenReturn(List.of(poison, good));
        when(repo.claimForRecovery(anyLong(), anyString(), anyString(),
                any())).thenReturn(1);
        when(sender.send(any())).thenAnswer(invocation -> {
            var message = (com.example.spike.notification.domain
                    .EmailMessage) invocation.getArgument(0);
            return message.to().get(0).startsWith("poison")
                    ? EmailSendResult.failed("smtp 550")
                    : EmailSendResult.sent();
        });
        EmailRecoveryWorker worker =
                new EmailRecoveryWorker(repo, sender, props, 50, 5);
        int sent = worker.runOnce();
        assertThat(sent).isEqualTo(1);
        assertThat(good.getStatus()).isEqualTo("SENT");
        assertThat(poison.getStatus()).isEqualTo("FAILED");
        assertThat(poison.getAttempts()).isEqualTo(1);
        assertThat(poison.getNextAttemptAt()).isAfter(Instant.now());
    }

    @Test
    void emailRecoveryExhaustedPoisonStaysFailedTerminal() {
        EmailQueueRepository repo = mock(EmailQueueRepository.class);
        EmailSender sender = mock(EmailSender.class);
        NotificationProperties props = new NotificationProperties();
        props.getMail().setEnabled(true);
        EmailQueueEntity poison = email(1L, "poison@example.com");
        poison.markFailed("smtp 550", 4, Instant.now().minusSeconds(1));
        when(repo.findDueForRecovery(any(), any(), anyInt(), any()))
                .thenReturn(List.of(poison));
        when(repo.claimForRecovery(anyLong(), anyString(), anyString(),
                any())).thenReturn(1);
        when(sender.send(any()))
                .thenReturn(EmailSendResult.failed("smtp 550"));
        EmailRecoveryWorker worker =
                new EmailRecoveryWorker(repo, sender, props, 50, 5);
        assertThat(worker.runOnce()).isZero();
        assertThat(poison.getAttempts()).isEqualTo(5);
        assertThat(poison.getNextAttemptAt()).isNull();
    }

    private EmailQueueEntity email(Long id, String to) {
        EmailQueueEntity entity = new EmailQueueEntity("default", to, "",
                "subject", "body", null, "api-test", null, null,
                Instant.now());
        try {
            var field = EmailQueueEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return entity;
    }

    @Test
    void auditPoisonRowIsolatedGoodRowsSent() {
        QuickwitProperties props = new QuickwitProperties();
        props.setEnabled(true);
        props.setRelayEnabled(true);
        AuditOutboxRepository repo = mock(AuditOutboxRepository.class);
        QuickwitClient client = mock(QuickwitClient.class);
        AuditOutboxEntity good = auditRow(1L, "{\"ok\":1}");
        AuditOutboxEntity poison = auditRow(2L, "{\"poison\":1}");
        when(repo.findByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(
                anyString(), any(), any()))
                .thenReturn(List.of(good, poison));
        when(repo.claim(anyLong(), anyString(), anyString(), any()))
                .thenReturn(1);
        when(client.ingest(anyString())).thenAnswer(invocation -> {
            String payload = invocation.getArgument(0);
            if (payload.contains("poison")) {
                throw new IllegalStateException("bad payload");
            }
            return 1L;
        });
        AuditOutboxRelay relay = new AuditOutboxRelay(props, repo, client);
        int sent = relay.runOnce();
        assertThat(sent).isEqualTo(1);
        verify(repo).markSent(eq(List.of(1L)), anyString(), any());
        verify(repo).reschedule(eq(2L), anyString(), anyInt(), any(),
                anyString(), any());
    }

    private AuditOutboxEntity auditRow(Long id, String payload) {
        AuditOutboxEntity entity = mock(AuditOutboxEntity.class);
        when(entity.getId()).thenReturn(id);
        when(entity.getPayloadJson()).thenReturn(payload);
        when(entity.getAttempts()).thenReturn(0);
        return entity;
    }
}
