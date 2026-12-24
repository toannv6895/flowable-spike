package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.recordstore.api.ExternalCallEventSink;
import com.example.spike.recordstore.api.ExternalCallException;
import com.example.spike.recordstore.api.ExternalCallJournal;
import com.example.spike.recordstore.api.ExternalCallKeys;
import com.example.spike.recordstore.api.ExternalCallPrepareCommand;
import com.example.spike.recordstore.api.ExternalCallStatus;
import com.example.spike.recordstore.api.ExternalCallTransport;
import com.example.spike.recordstore.api.ExternalCallView;

/**
 * GĐ4 lát D trên PostgreSQL thật: journal PREPARED/SENT/
 * CONFIRMED/UNKNOWN/RECONCILED, timeout vào UNKNOWN không retry
 * mù, CAS claim một người thắng (F4), replay cấm (F3), phân
 * loại bảo thủ (F5), đối soát trễ (F6), thân đóng băng mã hoá
 * + hash (F7), tenant 404 thống nhất (F12), audit chỉ-ghi-thêm.
 * Đích giả lập ghi nhận phía nhà cung cấp theo idempotency key.
 * Bỏ qua khi PG_TEST_URL chưa đặt.
 */
class ExternalCallJournalPgTest {

    private static PGSimpleDataSource ds;
    private static final AtomicInteger SEQ = new AtomicInteger();

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource admin = new PGSimpleDataSource();
        admin.setUrl(url);
        admin.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        admin.setPassword(System.getenv().getOrDefault(
                "PG_TEST_PASSWORD", ""));
        try (Connection conn = admin.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd4d_test CASCADE");
            st.execute("CREATE SCHEMA gd4d_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd4d_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(admin.getUser());
        ds.setPassword(admin.getPassword());
        ds.setCurrentSchema("gd4d_test,public");
        Path migration = Path.of("../../../app/src/main/resources"
                + "/db/migration/V42__external_call_journal.sql");
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            st.execute(Files.readString(migration));
        }
    }

    // ---------- fake provider / transport ----------

    enum SendMode {
        CONFIRM, TIMEOUT_AFTER_COMMIT, TIMEOUT_NO_COMMIT,
        HTTP500_AFTER_COMMIT, NOT_SENT, REJECTED_FINAL, ACCEPTED,
        DUPLICATE, THROW_AFTER_COMMIT, BLOCK_THEN_CONFIRM
    }

    enum LookupMode {
        FOUND_IF_RECORD, NOT_FOUND_ALWAYS, INCONCLUSIVE,
        FOUND_HASH_MISMATCH
    }

    static final class FakeTransport implements ExternalCallTransport {
        volatile SendMode sendMode = SendMode.CONFIRM;
        volatile LookupMode lookupMode = LookupMode.FOUND_IF_RECORD;
        final Map<String, String> providerRecords =
                new ConcurrentHashMap<>();
        final List<String> sentKeys = new CopyOnWriteArrayList<>();
        final List<byte[]> sentBodies = new CopyOnWriteArrayList<>();
        final AtomicInteger sends = new AtomicInteger();
        final CountDownLatch sendEntered = new CountDownLatch(1);
        final CountDownLatch releaseSend = new CountDownLatch(1);

        @Override
        public SendOutcome send(SendRequest request) {
            sends.incrementAndGet();
            sentKeys.add(request.idempotencyKey());
            sentBodies.add(request.body());
            String hash = ExternalCallKeys.sha256Hex(request.body());
            switch (sendMode) {
                case CONFIRM -> {
                    providerRecords.put(request.idempotencyKey(),
                            hash);
                    return SendOutcome.confirmed("prov-1");
                }
                case TIMEOUT_AFTER_COMMIT -> {
                    providerRecords.put(request.idempotencyKey(),
                            hash);
                    return SendOutcome.unknown("read_timeout");
                }
                case TIMEOUT_NO_COMMIT -> {
                    return SendOutcome.unknown("read_timeout");
                }
                case HTTP500_AFTER_COMMIT -> {
                    providerRecords.put(request.idempotencyKey(),
                            hash);
                    return SendOutcome.unknown("http_500");
                }
                case NOT_SENT -> {
                    return SendOutcome.notSent("connect_refused");
                }
                case REJECTED_FINAL -> {
                    return SendOutcome.rejectedFinal("http_422_final");
                }
                case ACCEPTED -> {
                    providerRecords.put(request.idempotencyKey(),
                            hash);
                    return SendOutcome.accepted("prov-202");
                }
                case DUPLICATE -> {
                    providerRecords.put(request.idempotencyKey(),
                            hash);
                    return SendOutcome.duplicateReceived("prov-1");
                }
                case THROW_AFTER_COMMIT -> {
                    providerRecords.put(request.idempotencyKey(),
                            hash);
                    throw new IllegalStateException("relay died");
                }
                case BLOCK_THEN_CONFIRM -> {
                    sendEntered.countDown();
                    try {
                        if (!releaseSend.await(30,
                                TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "barrier timeout");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                    providerRecords.put(request.idempotencyKey(),
                            hash);
                    return SendOutcome.confirmed("prov-block");
                }
            }
            throw new IllegalStateException("unreachable");
        }

        @Override
        public LookupOutcome lookup(LookupRequest request) {
            return switch (lookupMode) {
                case FOUND_IF_RECORD -> {
                    String hash = providerRecords.get(
                            request.idempotencyKey());
                    yield hash == null ? LookupOutcome.notFound()
                            : LookupOutcome.found("prov-1",
                                    hash.equals(
                                            request.requestHash()));
                }
                case NOT_FOUND_ALWAYS -> LookupOutcome.notFound();
                case INCONCLUSIVE -> LookupOutcome
                        .inconclusive("lookup_http_503");
                case FOUND_HASH_MISMATCH -> LookupOutcome
                        .found("prov-x", false);
            };
        }
    }

    static final class RecordingSink
            implements ExternalCallEventSink {
        final List<ResolutionEvent> events =
                new CopyOnWriteArrayList<>();

        @Override
        public void onResolved(ResolutionEvent event) {
            events.add(event);
        }
    }

    // ---------- helpers ----------

    private static String testKey() {
        byte[] raw = new byte[32];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) (i + 1);
        }
        return Base64.getEncoder().encodeToString(raw);
    }

    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) { return bean; }
            @Override
            public T getIfAvailable() { return bean; }
            @Override
            public T getIfUnique() { return bean; }
            @Override
            public T getObject() { return bean; }
        };
    }

    private JdbcExternalCallJournal journal(FakeTransport transport,
            RecordingSink sink) {
        ExternalCallJournalProperties props =
                new ExternalCallJournalProperties();
        props.setBodyKeyBase64(testKey());
        props.setReconcileInitialDelaySeconds(60);
        return new JdbcExternalCallJournal(ds, provider(transport),
                provider(sink), props);
    }

    private String tenant() {
        return "tenant-" + SEQ.incrementAndGet();
    }

    private ExternalCallPrepareCommand command(String tenant,
            String idempotencyKey) {
        return ExternalCallPrepareCommand.builder()
                .tenantId(tenant)
                .destinationKey("erp-dest")
                .operationKey("postDocument")
                .businessKey("DOC-" + idempotencyKey)
                .idempotencyKey(idempotencyKey)
                .body(("{\"doc\":\"" + idempotencyKey + "\"}")
                        .getBytes(StandardCharsets.UTF_8))
                .reconcilable(true)
                .idempotencyEnforced(true)
                .actorId("staff-1")
                .build();
    }

    private void sql(String statement, Object... params)
            throws Exception {
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     statement)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }

    // ---------- tests ----------

    @Test
    void prepareDispatchConfirmedAuditSinkAndReplayForbidden()
            throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        RecordingSink sink = new RecordingSink();
        JdbcExternalCallJournal journal = journal(transport, sink);
        var prepared = journal.prepare(command(tenant, "k-confirm"));
        assertTrue(prepared.created());
        assertEquals(ExternalCallStatus.PREPARED,
                prepared.view().status());

        // Thân lưu mã hoá, không plaintext trong DB (F7).
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "select ciphertext from"
                             + " external_call_request_body"
                             + " where journal_id = ?")) {
            ps.setObject(1, prepared.view().id());
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertFalse(new String(rs.getBytes(1),
                        StandardCharsets.ISO_8859_1)
                        .contains("k-confirm"));
            }
        }

        assertEquals(ExternalCallJournal.DispatchResult.CONFIRMED,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        ExternalCallView view = journal.get(tenant,
                prepared.view().id());
        assertEquals(ExternalCallStatus.CONFIRMED, view.status());
        assertEquals("prov-1", view.providerRef());
        assertEquals(1, transport.sends.get());
        assertEquals(1, sink.events.size());
        assertEquals(ExternalCallEventSink.Outcome.CONFIRMED,
                sink.events.get(0).outcome());

        // F3: replay CONFIRMED bị cấm, đích không nhận POST hai.
        ExternalCallException replay = assertThrows(
                ExternalCallException.class, () -> journal.replay(
                        tenant, prepared.view().id(), "ops-1"));
        assertEquals(ExternalCallException.REPLAY_FORBIDDEN,
                replay.errorCode());
        assertEquals(1, transport.sends.get());

        var audit = journal.auditTrail(tenant, prepared.view().id());
        assertEquals(List.of("PREPARED", "SENT", "CONFIRMED"),
                audit.stream().map(a -> a.toStatus()).toList());
    }

    @Test
    void prepareIdempotentReplayAndConflict() {
        String tenant = tenant();
        JdbcExternalCallJournal journal = journal(
                new FakeTransport(), new RecordingSink());
        var first = journal.prepare(command(tenant, "k-idem"));
        var replay = journal.prepare(command(tenant, "k-idem"));
        assertTrue(first.created());
        assertFalse(replay.created());
        assertEquals(first.view().id(), replay.view().id());
        assertEquals(1, journal.countByStatus(tenant, Set.of(),
                null));

        var different = ExternalCallPrepareCommand.builder()
                .tenantId(tenant).destinationKey("erp-dest")
                .operationKey("postDocument")
                .businessKey("DOC-k-idem")
                .idempotencyKey("k-idem")
                .body("{\"doc\":\"other\"}"
                        .getBytes(StandardCharsets.UTF_8))
                .actorId("staff-1").build();
        ExternalCallException conflict = assertThrows(
                ExternalCallException.class,
                () -> journal.prepare(different));
        assertEquals(ExternalCallException.IDEMPOTENCY_CONFLICT,
                conflict.errorCode());
    }

    @Test
    void timeoutAfterProviderCommitUnknownNoBlindRetryReconcile()
            throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.TIMEOUT_AFTER_COMMIT;
        RecordingSink sink = new RecordingSink();
        JdbcExternalCallJournal journal = journal(transport, sink);
        var prepared = journal.prepare(command(tenant, "k-timeout"));
        assertEquals(ExternalCallJournal.DispatchResult.UNKNOWN,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        ExternalCallView unknown = journal.get(tenant,
                prepared.view().id());
        assertEquals(ExternalCallStatus.UNKNOWN, unknown.status());
        assertNotNull(unknown.unknownSince());
        assertNotNull(unknown.nextReconcileAt());

        // Không retry mù: dispatch/replay đều không gửi lại.
        assertEquals(
                ExternalCallJournal.DispatchResult.NOT_CLAIMED,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-2"));
        assertThrows(ExternalCallException.class,
                () -> journal.replay(tenant, prepared.view().id(),
                        "ops-1"));
        assertEquals(1, transport.sends.get());

        assertEquals(
                ExternalCallJournal.ReconcileResult
                        .RECONCILED_CONFIRMED,
                journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        assertEquals(ExternalCallStatus.RECONCILED,
                journal.get(tenant, prepared.view().id()).status());
        assertEquals(1, transport.sends.get());
        assertEquals(1, sink.events.size());
    }

    @Test
    void http500AfterCommitAndDuplicate409GoUnknown() {
        for (SendMode mode : List.of(
                SendMode.HTTP500_AFTER_COMMIT, SendMode.DUPLICATE)) {
            String tenant = tenant();
            FakeTransport transport = new FakeTransport();
            transport.sendMode = mode;
            JdbcExternalCallJournal journal = journal(transport,
                    new RecordingSink());
            var prepared = journal.prepare(command(tenant,
                    "k-" + mode.name().toLowerCase()));
            assertEquals(ExternalCallJournal.DispatchResult.UNKNOWN,
                    journal.dispatch(tenant, prepared.view().id(),
                            "worker-1"), mode.name());
            assertEquals(
                    ExternalCallJournal.ReconcileResult
                            .RECONCILED_CONFIRMED,
                    journal.reconcile(tenant, prepared.view().id(),
                            "reconciler-1"), mode.name());
            assertEquals(1, transport.sends.get(), mode.name());
        }
    }

    @Test
    void notSentReschedulesThenConfirmsAndRejectedFinal()
            throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.NOT_SENT;
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var prepared = journal.prepare(command(tenant, "k-notsent"));
        assertEquals(
                ExternalCallJournal.DispatchResult
                        .NOT_SENT_RESCHEDULED,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        ExternalCallView rescheduled = journal.get(tenant,
                prepared.view().id());
        assertEquals(ExternalCallStatus.PREPARED,
                rescheduled.status());
        assertEquals(1, rescheduled.attempts());
        assertTrue(rescheduled.nextAttemptAt()
                .isAfter(rescheduled.preparedAt()));
        // Chưa tới hạn: không claim.
        assertEquals(
                ExternalCallJournal.DispatchResult.NOT_CLAIMED,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        sql("update external_call_journal set next_attempt_at"
                + " = now() where id = ?", prepared.view().id());
        transport.sendMode = SendMode.CONFIRM;
        assertEquals(ExternalCallJournal.DispatchResult.CONFIRMED,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        assertEquals(2, journal.get(tenant, prepared.view().id())
                .attempts());

        String tenant2 = tenant();
        FakeTransport rejecting = new FakeTransport();
        rejecting.sendMode = SendMode.REJECTED_FINAL;
        RecordingSink sink = new RecordingSink();
        JdbcExternalCallJournal journal2 = journal(rejecting, sink);
        var rejected = journal2.prepare(command(tenant2,
                "k-rejected"));
        assertEquals(
                ExternalCallJournal.DispatchResult.FAILED_FINAL,
                journal2.dispatch(tenant2, rejected.view().id(),
                        "worker-1"));
        assertEquals(ExternalCallStatus.FAILED_FINAL,
                journal2.get(tenant2, rejected.view().id()).status());
        assertEquals(ExternalCallEventSink.Outcome.FAILED,
                sink.events.get(0).outcome());
    }

    @Test
    void accepted202StaysSentSweeperUnknownReconcile()
            throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.ACCEPTED;
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var prepared = journal.prepare(command(tenant, "k-202"));
        assertEquals(
                ExternalCallJournal.DispatchResult.ACCEPTED_PENDING,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        assertEquals(ExternalCallStatus.SENT,
                journal.get(tenant, prepared.view().id()).status());
        sql("update external_call_journal set sent_at"
                + " = now() - interval '10 minutes' where id = ?",
                prepared.view().id());
        assertTrue(journal.sweepStaleSent("sweeper-1",
                Duration.ofSeconds(120), 50) >= 1);
        assertEquals(ExternalCallStatus.UNKNOWN,
                journal.get(tenant, prepared.view().id()).status());
        assertEquals(
                ExternalCallJournal.ReconcileResult
                        .RECONCILED_CONFIRMED,
                journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        assertEquals(1, transport.sends.get());
    }

    @Test
    void killAfterPrepareRestartAndKillDuringSend() {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        JdbcExternalCallJournal beforeKill = journal(transport,
                new RecordingSink());
        var prepared = beforeKill.prepare(command(tenant,
                "k-kill-prepare"));
        // "Restart": instance mới dispatch ý định đã commit.
        JdbcExternalCallJournal afterRestart = journal(transport,
                new RecordingSink());
        assertEquals(ExternalCallJournal.DispatchResult.CONFIRMED,
                afterRestart.dispatch(tenant, prepared.view().id(),
                        "worker-new"));
        assertEquals(1, transport.sends.get());

        String tenant2 = tenant();
        FakeTransport dying = new FakeTransport();
        dying.sendMode = SendMode.THROW_AFTER_COMMIT;
        JdbcExternalCallJournal journal2 = journal(dying,
                new RecordingSink());
        var second = journal2.prepare(command(tenant2,
                "k-kill-send"));
        assertEquals(ExternalCallJournal.DispatchResult.UNKNOWN,
                journal2.dispatch(tenant2, second.view().id(),
                        "worker-1"));
        assertEquals(
                ExternalCallJournal.ReconcileResult
                        .RECONCILED_CONFIRMED,
                journal2.reconcile(tenant2, second.view().id(),
                        "reconciler-1"));
        assertEquals(1, dying.sends.get());
    }

    @Test
    void concurrentDispatchOnlyOneWinnerSends() throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.BLOCK_THEN_CONFIRM;
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var prepared = journal.prepare(command(tenant, "k-race"));
        var executor = Executors.newFixedThreadPool(2);
        try {
            Future<ExternalCallJournal.DispatchResult> winner =
                    executor.submit(() -> journal.dispatch(tenant,
                            prepared.view().id(), "worker-1"));
            assertTrue(transport.sendEntered.await(30,
                    TimeUnit.SECONDS));
            // Lease/CAS: relay hai thấy SENT, không gửi (F4).
            assertEquals(
                    ExternalCallJournal.DispatchResult.NOT_CLAIMED,
                    journal.dispatch(tenant, prepared.view().id(),
                            "worker-2"));
            transport.releaseSend.countDown();
            assertEquals(
                    ExternalCallJournal.DispatchResult.CONFIRMED,
                    winner.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, transport.sends.get());
        assertEquals(1, transport.providerRecords.size());
    }

    @Test
    void reconcileNotFoundResendsSameKeyWhenEnforced() {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.TIMEOUT_NO_COMMIT;
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var prepared = journal.prepare(command(tenant,
                "k-resend"));
        assertEquals(ExternalCallJournal.DispatchResult.UNKNOWN,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        transport.sendMode = SendMode.CONFIRM;
        assertEquals(
                ExternalCallJournal.ReconcileResult.RESENT_CONFIRMED,
                journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        ExternalCallView view = journal.get(tenant,
                prepared.view().id());
        assertEquals(ExternalCallStatus.CONFIRMED, view.status());
        assertEquals("not_received_resent", view.resolution());
        assertEquals(2, transport.sends.get());
        assertEquals(transport.sentKeys.get(0),
                transport.sentKeys.get(1));
        assertEquals(1, transport.providerRecords.size());
    }

    @Test
    void reconcileNotFoundWaitsLateWindowWhenNotEnforced()
            throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.TIMEOUT_NO_COMMIT;
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var cmd = ExternalCallPrepareCommand.builder()
                .tenantId(tenant).destinationKey("erp-dest")
                .operationKey("postDocument")
                .businessKey("DOC-k-late")
                .idempotencyKey("k-late")
                .body("{\"doc\":\"k-late\"}"
                        .getBytes(StandardCharsets.UTF_8))
                .reconcilable(true)
                .idempotencyEnforced(false)
                .reconcileLateWindowSeconds(3600)
                .actorId("staff-1").build();
        var prepared = journal.prepare(cmd);
        assertEquals(ExternalCallJournal.DispatchResult.UNKNOWN,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        transport.sendMode = SendMode.CONFIRM;
        // Tra cứu trễ (F6): chưa qua cửa sổ, không gửi lại.
        assertEquals(
                ExternalCallJournal.ReconcileResult
                        .STILL_UNKNOWN_NOT_FOUND_WAITING,
                journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        assertEquals(1, transport.sends.get());
        assertEquals(ExternalCallStatus.UNKNOWN,
                journal.get(tenant, prepared.view().id()).status());
        // Qua cửa sổ trễ + tra cứu lại vẫn không có: gửi lại.
        sql("update external_call_journal set unknown_since"
                + " = now() - interval '2 hours',"
                + " next_reconcile_at = now() where id = ?",
                prepared.view().id());
        assertEquals(
                ExternalCallJournal.ReconcileResult.RESENT_CONFIRMED,
                journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        assertEquals(2, transport.sends.get());
        assertEquals(1, transport.providerRecords.size());
    }

    @Test
    void lookupInconclusiveAndHashMismatchStayUnknown() {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.TIMEOUT_AFTER_COMMIT;
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var prepared = journal.prepare(command(tenant,
                "k-lookup"));
        journal.dispatch(tenant, prepared.view().id(), "worker-1");
        transport.lookupMode = LookupMode.INCONCLUSIVE;
        assertEquals(
                ExternalCallJournal.ReconcileResult
                        .STILL_UNKNOWN_LOOKUP_ERROR,
                journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        transport.lookupMode = LookupMode.FOUND_HASH_MISMATCH;
        assertEquals(
                ExternalCallJournal.ReconcileResult
                        .STILL_UNKNOWN_HASH_MISMATCH,
                journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        ExternalCallView view = journal.get(tenant,
                prepared.view().id());
        assertEquals(ExternalCallStatus.UNKNOWN, view.status());
        assertEquals(2, view.reconcileAttempts());
        assertEquals(1, transport.sends.get());
    }

    @Test
    void manualResolveReasonRaceAndNotReconcilable()
            throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        transport.sendMode = SendMode.TIMEOUT_AFTER_COMMIT;
        RecordingSink sink = new RecordingSink();
        JdbcExternalCallJournal journal = journal(transport, sink);
        var cmd = ExternalCallPrepareCommand.builder()
                .tenantId(tenant).destinationKey("erp-dest")
                .operationKey("postDocument")
                .businessKey("DOC-k-manual")
                .idempotencyKey("k-manual")
                .body("{\"doc\":\"k-manual\"}"
                        .getBytes(StandardCharsets.UTF_8))
                .reconcilable(false)
                .actorId("staff-1").build();
        var prepared = journal.prepare(cmd);
        journal.dispatch(tenant, prepared.view().id(), "worker-1");
        ExternalCallException notReconcilable = assertThrows(
                ExternalCallException.class,
                () -> journal.reconcile(tenant, prepared.view().id(),
                        "reconciler-1"));
        assertEquals(
                ExternalCallException.UNKNOWN_NOT_RECONCILABLE,
                notReconcilable.errorCode());
        assertThrows(ExternalCallException.class,
                () -> journal.resolveManually(tenant,
                        prepared.view().id(), "ops-1",
                        ExternalCallJournal.ManualResolution
                                .MANUAL_CONFIRMED, " "));

        var executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (String ops : List.of("ops-1", "ops-2")) {
            futures.add(executor.submit(() -> {
                start.await(30, TimeUnit.SECONDS);
                try {
                    journal.resolveManually(tenant,
                            prepared.view().id(), ops,
                            ExternalCallJournal.ManualResolution
                                    .MANUAL_CONFIRMED,
                            "Đã kiểm chứng phía đích");
                    return "won";
                } catch (ExternalCallException e) {
                    return e.errorCode();
                }
            }));
        }
        start.countDown();
        List<String> outcomes = new ArrayList<>();
        for (Future<String> future : futures) {
            outcomes.add(future.get(30, TimeUnit.SECONDS));
        }
        executor.shutdownNow();
        assertEquals(1, outcomes.stream()
                .filter("won"::equals).count());
        assertEquals(1, outcomes.stream().filter(
                ExternalCallException.STATE_CONFLICT::equals)
                .count());
        assertEquals(ExternalCallStatus.RECONCILED,
                journal.get(tenant, prepared.view().id()).status());
        assertEquals(1, sink.events.size());
    }

    @Test
    void tenantIsolationUnifiedNotFound() {
        String tenant = tenant();
        String other = tenant();
        JdbcExternalCallJournal journal = journal(
                new FakeTransport(), new RecordingSink());
        var prepared = journal.prepare(command(tenant, "k-tenant"));
        assertTrue(journal.find(other, prepared.view().id())
                .isEmpty());
        assertEquals(0, journal.countByStatus(other, Set.of(),
                null));
        assertTrue(journal.listByStatus(other, Set.of(), null, 10,
                0).isEmpty());
        for (Runnable action : List.<Runnable>of(
                () -> journal.get(other, prepared.view().id()),
                () -> journal.auditTrail(other,
                        prepared.view().id()),
                () -> journal.replay(other, prepared.view().id(),
                        "ops-1"),
                () -> journal.resolveManually(other,
                        prepared.view().id(), "ops-1",
                        ExternalCallJournal.ManualResolution
                                .ABANDONED, "lý do"))) {
            ExternalCallException e = assertThrows(
                    ExternalCallException.class, action::run);
            assertEquals(ExternalCallException.NOT_FOUND,
                    e.errorCode());
        }
    }

    @Test
    void frozenBodyHashMismatchNeverSends() throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var prepared = journal.prepare(command(tenant, "k-hash"));
        // Thay thân bằng thân khác mã hoá đúng khoá/AAD: hash lệch.
        ExternalCallBodyCipher cipher =
                new ExternalCallBodyCipher(testKey());
        byte[] sealedOther = cipher.encrypt(
                "{\"doc\":\"tampered\"}"
                        .getBytes(StandardCharsets.UTF_8),
                prepared.view().id().toString());
        sql("delete from external_call_request_body"
                + " where journal_id = ?", prepared.view().id());
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "insert into external_call_request_body"
                             + " (journal_id, tenant_id, ciphertext,"
                             + " encryption, body_hash, expires_at,"
                             + " created_at) values (?,?,?,"
                             + " 'AES-256-GCM', 'x',"
                             + " now() + interval '90 days', now())")) {
            ps.setObject(1, prepared.view().id());
            ps.setString(2, tenant);
            ps.setBytes(3, sealedOther);
            ps.executeUpdate();
        }
        assertEquals(
                ExternalCallJournal.DispatchResult
                        .HASH_MISMATCH_FAILED,
                journal.dispatch(tenant, prepared.view().id(),
                        "worker-1"));
        assertEquals(0, transport.sends.get());
        assertEquals(ExternalCallStatus.FAILED_FINAL,
                journal.get(tenant, prepared.view().id()).status());
    }

    @Test
    void prepareJoinsCallerTransactionRollback() {
        String tenant = tenant();
        JdbcExternalCallJournal journal = journal(
                new FakeTransport(), new RecordingSink());
        TransactionTemplate outer = new TransactionTemplate(
                new DataSourceTransactionManager(ds));
        UUID[] id = new UUID[1];
        assertThrows(IllegalStateException.class, () ->
                outer.executeWithoutResult(status -> {
                    id[0] = journal.prepare(command(tenant,
                            "k-rollback")).view().id();
                    throw new IllegalStateException("rollback");
                }));
        assertTrue(journal.find(tenant, id[0]).isEmpty());
        assertEquals(0, journal.countByStatus(tenant, Set.of(),
                null));
    }

    @Test
    void purgeOnlyTerminalExpiredBodiesAndDueScans()
            throws Exception {
        String tenant = tenant();
        FakeTransport transport = new FakeTransport();
        JdbcExternalCallJournal journal = journal(transport,
                new RecordingSink());
        var confirmed = journal.prepare(command(tenant,
                "k-purge-done"));
        var pending = journal.prepare(command(tenant,
                "k-purge-pending"));
        assertTrue(journal.dispatchDue("worker-1", 50) >= 1);
        // dispatchDue gửi cả hai; đưa một về UNKNOWN để kiểm purge.
        sql("update external_call_journal set status = 'UNKNOWN',"
                + " unknown_since = now(), resolved_at = null"
                + " where id = ?", pending.view().id());
        sql("update external_call_request_body set expires_at"
                + " = now() - interval '1 day'"
                + " where journal_id in (?, ?)",
                confirmed.view().id(), pending.view().id());
        assertEquals(1, journal.purgeExpiredBodies(50));
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "select count(*) from"
                             + " external_call_request_body"
                             + " where journal_id = ?")) {
            ps.setObject(1, pending.view().id());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @Test
    void auditAppendOnlyAndIntentImmutableTriggers()
            throws Exception {
        String tenant = tenant();
        JdbcExternalCallJournal journal = journal(
                new FakeTransport(), new RecordingSink());
        var prepared = journal.prepare(command(tenant,
                "k-triggers"));
        assertThrows(SQLException.class, () -> sql(
                "update external_call_journal_audit"
                        + " set actor_id = 'x' where journal_id = ?",
                prepared.view().id()));
        assertThrows(SQLException.class, () -> sql(
                "update external_call_journal"
                        + " set business_key = 'other' where id = ?",
                prepared.view().id()));
        assertThrows(SQLException.class, () -> sql(
                "update external_call_request_body"
                        + " set body_hash = 'x' where journal_id = ?",
                prepared.view().id()));
    }
}
