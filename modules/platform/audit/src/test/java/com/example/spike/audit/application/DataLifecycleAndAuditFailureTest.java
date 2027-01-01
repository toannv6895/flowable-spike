package com.example.spike.audit.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.infrastructure.ErasureRequestEntity;
import com.example.spike.audit.infrastructure.ErasureRequestRepository;
import com.example.spike.audit.infrastructure.LegalHoldEntity;
import com.example.spike.audit.infrastructure.LegalHoldRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;

/**
 * T5 seeded regression: L44 audit failure visibility and L42 legal
 * hold / erasure fail-closed behaviour (pairwise: hold x purge-gate,
 * hold x erasure, release x erasure, double-release, blank reason).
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

    private DataLifecycleService service(LegalHoldRepository holds,
                                         ErasureRequestRepository erasures,
                                         EntityManager em) {
        return new DataLifecycleService(holds, erasures,
                mock(AuditTrail.class), em);
    }

    @Test
    void holdBlocksErasureUntilReleased() {
        LegalHoldRepository holds = mock(LegalHoldRepository.class);
        ErasureRequestRepository erasures =
                mock(ErasureRequestRepository.class);
        EntityManager em = mock(EntityManager.class);
        Query query = mock(Query.class);
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(any(Integer.class), any()))
                .thenReturn(query);
        when(query.executeUpdate()).thenReturn(3);
        DataLifecycleService svc = service(holds, erasures, em);

        when(holds.existsByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(true);
        ErasureRequestEntity blocked = new ErasureRequestEntity();
        blocked.setId("r1"); blocked.setTenantId("default");
        blocked.setSubjectId("user-1"); blocked.setStatus("REQUESTED");
        when(erasures.findById("r1")).thenReturn(Optional.of(blocked));
        ErasureRequestEntity result = svc.executeErasure("r1", "admin");
        assertEquals("BLOCKED_LEGAL_HOLD", result.getStatus());

        when(holds.existsByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(false);
        ErasureRequestEntity open = new ErasureRequestEntity();
        open.setId("r2"); open.setTenantId("default");
        open.setSubjectId("user-1"); open.setStatus("REQUESTED");
        when(erasures.findById("r2")).thenReturn(Optional.of(open));
        ErasureRequestEntity done = svc.executeErasure("r2", "admin");
        assertEquals("EXECUTED", done.getStatus());
        assertEquals(3L, done.getAnonymisedRows());
    }

    @Test
    void holdLifecycleAndValidation() {
        LegalHoldRepository holds = mock(LegalHoldRepository.class);
        DataLifecycleService svc = service(holds,
                mock(ErasureRequestRepository.class),
                mock(EntityManager.class));
        assertThrows(IllegalArgumentException.class,
                () -> svc.placeHold("default", null, null, " ", "admin"));
        LegalHoldEntity hold = svc.placeHold("default", null, null,
                "litigation", "admin");
        assertTrue(hold.isActive());
        when(holds.findById(hold.getId())).thenReturn(Optional.of(hold));
        svc.releaseHold(hold.getId(), "admin");
        assertFalse(hold.isActive());
        assertThrows(IllegalStateException.class,
                () -> svc.releaseHold(hold.getId(), "admin"));
        when(holds.findByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(List.of());
        assertTrue(svc.activeHolds("default").isEmpty());
    }
}
