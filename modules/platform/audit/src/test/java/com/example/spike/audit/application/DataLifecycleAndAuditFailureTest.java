package com.example.spike.audit.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.DataLifecycleAdmin;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.ErasureRequestEntity;
import com.example.spike.audit.infrastructure.ErasureRequestRepository;
import com.example.spike.audit.infrastructure.LegalHoldEntity;
import com.example.spike.audit.infrastructure.LegalHoldRepository;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;

/**
 * Seeded regression: L44 audit failure visibility + fail-open and
 * L42 legal hold / erasure (pairwise: hold x erasure, blocked x
 * release x same-request retry, tenant fence x execute/release,
 * double-release, blank reason, subject tombstone). The real
 * PostgreSQL behaviour (append-only trigger, savepoint guard,
 * chain verify after redaction) is covered by the FIX-QA stack
 * probe on a live PG stack, not by these mocks.
 */
class DataLifecycleAndAuditFailureTest {

    @Test
    void auditFailureMonitorCountsAndRemembers() {
        AuditFailureMonitor monitor = new AuditFailureMonitor();
        assertEquals(0, monitor.failures());
        monitor.recordFailure("record", "category=x",
                new RuntimeException("db down"));
        monitor.recordFailure("recordScoped", "scope=y",
                new RuntimeException("timeout"));
        assertEquals(2, monitor.failures());
        assertNotNull(monitor.lastFailureAt());
        assertTrue(monitor.lastFailure().contains("timeout"));
    }

    /**
     * L44: a broken audit store returns null and counts exactly
     * once per failed write on the REQUIRES_NEW path and on the
     * joined path (unit construction: no caller connection, so
     * the joined write falls back to the repository); it never
     * throws into the business action.
     */
    @Test
    void auditWriteFailureIsFailOpenAndCountedOnce() {
        UnifiedAuditRepository repository =
                mock(UnifiedAuditRepository.class);
        when(repository.save(any())).thenThrow(
                new RuntimeException("relation unified_audit"
                        + " does not exist"));
        QuickwitProperties quickwit = new QuickwitProperties();
        quickwit.setCaptureEnabled(false);
        UnifiedAuditService audit = new UnifiedAuditService(
                repository, mock(AuditOutboxRepository.class),
                quickwit, mock(AuditEventDocument.class));
        AuditFailureMonitor monitor = new AuditFailureMonitor();
        audit.setFailureMonitor(monitor);
        AuditTrail.AuditEvent event = AuditTrail.AuditEvent.user(
                "default", AuditDefaults.CONFIG, "test.action",
                "admin", "thing", "1", AuditDefaults.SUCCESS,
                "detail");
        assertNull(audit.recordNow(event));
        assertEquals(1, monitor.failures());
        assertNull(audit.recordJoined(event));
        assertEquals(2, monitor.failures());
        assertNull(audit.recordScopedNow(AuditTrail.scopedBuilder()
                .tenantId("default").scopeType("bpmn")
                .scopeId("instance-1").type("process")
                .creatorId("admin").build()));
        assertEquals(3, monitor.failures());
    }

    private DataLifecycleService service(LegalHoldRepository holds,
                                         ErasureRequestRepository erasures,
                                         EntityManager em) {
        return new DataLifecycleService(holds, erasures,
                mock(AuditTrail.class), em);
    }

    private EntityManager erasureEntityManager(int touchedRows) {
        EntityManager em = mock(EntityManager.class);
        Query query = mock(Query.class);
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyInt(), any())).thenReturn(query);
        List<Object[]> touched = new java.util.ArrayList<>();
        for (int i = 0; i < touchedRows; i++) {
            touched.add(new Object[] {(long) (i + 1),
                    (long) (i + 1)});
        }
        when(query.getResultList()).thenReturn(touched);
        when(query.executeUpdate()).thenReturn(touchedRows);
        return em;
    }

    /**
     * QA assurance probe as seeded regression: the SAME request
     * blocked by a legal hold executes after release (the old
     * code threw IllegalStateException and wedged it), the
     * subject identifier is replaced by the tombstone, and
     * re-executing is idempotent.
     */
    @Test
    void blockedErasureRetriesSameRequestAfterRelease() {
        LegalHoldRepository holds = mock(LegalHoldRepository.class);
        ErasureRequestRepository erasures =
                mock(ErasureRequestRepository.class);
        DataLifecycleService svc = service(holds, erasures,
                erasureEntityManager(2));
        ErasureRequestEntity request = new ErasureRequestEntity();
        request.setId("r1");
        request.setTenantId("default");
        request.setSubjectId("user-1");
        request.setReason("gdpr request for user-1");
        request.setRequestedBy("admin");
        request.setStatus("REQUESTED");
        when(erasures.findById("r1"))
                .thenReturn(Optional.of(request));

        when(holds.existsByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(true);
        DataLifecycleAdmin.Erasure blocked = svc.executeErasure(
                "default", "r1", "admin");
        assertEquals("BLOCKED_LEGAL_HOLD", blocked.status());
        assertEquals("user-1", blocked.subjectId());

        when(holds.existsByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(false);
        DataLifecycleAdmin.Erasure done = svc.executeErasure(
                "default", "r1", "admin");
        assertEquals("EXECUTED", done.status());
        assertEquals(2L, done.anonymisedRows());
        assertEquals("erased:r1", done.subjectId());
        assertFalse(done.reason().contains("user-1"));

        DataLifecycleAdmin.Erasure again = svc.executeErasure(
                "default", "r1", "admin");
        assertEquals("EXECUTED", again.status());
        assertEquals(2L, again.anonymisedRows());
    }

    @Test
    void tenantFenceHidesOtherTenantsHoldAndErasure() {
        LegalHoldRepository holds = mock(LegalHoldRepository.class);
        ErasureRequestRepository erasures =
                mock(ErasureRequestRepository.class);
        DataLifecycleService svc = service(holds, erasures,
                erasureEntityManager(0));
        LegalHoldEntity hold = new LegalHoldEntity();
        hold.setId("h1");
        hold.setTenantId("tenant-a");
        hold.setReason("litigation");
        hold.setPlacedBy("admin");
        when(holds.findById("h1")).thenReturn(Optional.of(hold));
        assertThrows(DataLifecycleAdmin.NotFoundException.class,
                () -> svc.releaseHold("tenant-b", "h1", "admin"));
        assertTrue(hold.isActive());

        ErasureRequestEntity request = new ErasureRequestEntity();
        request.setId("r1");
        request.setTenantId("tenant-a");
        request.setSubjectId("user-1");
        request.setReason("gdpr");
        request.setRequestedBy("admin");
        when(erasures.findById("r1"))
                .thenReturn(Optional.of(request));
        assertThrows(DataLifecycleAdmin.NotFoundException.class,
                () -> svc.executeErasure("tenant-b", "r1",
                        "admin"));
        assertEquals("REQUESTED", request.getStatus());
    }

    @Test
    void holdLifecycleAndValidation() {
        LegalHoldRepository holds = mock(LegalHoldRepository.class);
        DataLifecycleService svc = service(holds,
                mock(ErasureRequestRepository.class),
                mock(EntityManager.class));
        assertThrows(IllegalArgumentException.class,
                () -> svc.placeHold("default", null, null, " ",
                        "admin"));
        DataLifecycleAdmin.Hold hold = svc.placeHold("default",
                null, null, "litigation", "admin");
        assertTrue(hold.active());
        LegalHoldEntity entity = new LegalHoldEntity();
        entity.setId(hold.id());
        entity.setTenantId("default");
        entity.setReason("litigation");
        entity.setPlacedBy("admin");
        entity.setPlacedAt(java.time.Instant.now());
        when(holds.findById(hold.id()))
                .thenReturn(Optional.of(entity));
        DataLifecycleAdmin.Hold released = svc.releaseHold(
                "default", hold.id(), "admin");
        assertFalse(released.active());
        assertThrows(DataLifecycleAdmin.ConflictException.class,
                () -> svc.releaseHold("default", hold.id(),
                        "admin"));
        when(holds.findByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(List.of());
        assertTrue(svc.activeHolds("default").isEmpty());
    }
}
