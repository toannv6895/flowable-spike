package com.example.spike.audit.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.infrastructure.ErasureRequestEntity;
import com.example.spike.audit.infrastructure.ErasureRequestRepository;
import com.example.spike.audit.infrastructure.LegalHoldRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;

/** QA assurance independent probe (not product code): pairwise
 *  hold x erasure x release on the SAME request, which the dev
 *  seeded test avoided by switching to a fresh request id. */
class QaAssuranceProbeTest {

    @Test
    void blockedErasureRetryAfterReleaseSameRequest() {
        LegalHoldRepository holds = mock(LegalHoldRepository.class);
        ErasureRequestRepository erasures =
                mock(ErasureRequestRepository.class);
        EntityManager em = mock(EntityManager.class);
        Query query = mock(Query.class);
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyInt(), any())).thenReturn(query);
        when(query.executeUpdate()).thenReturn(2);
        DataLifecycleService svc = new DataLifecycleService(
                holds, erasures, mock(AuditTrail.class), em);
        ErasureRequestEntity req = new ErasureRequestEntity();
        req.setId("r1"); req.setTenantId("default");
        req.setSubjectId("user-1"); req.setStatus("REQUESTED");
        when(erasures.findById("r1")).thenReturn(Optional.of(req));

        when(holds.existsByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(true);
        assertEquals("BLOCKED_LEGAL_HOLD",
                svc.executeErasure("r1", "admin").getStatus());

        // Hold released: operator retries the same request.
        when(holds.existsByTenantIdAndReleasedAtIsNull("default"))
                .thenReturn(false);
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> svc.executeErasure("r1", "admin"));
        System.out.println("QA-PROBE blocked-retry throws: "
                + ex.getMessage());
    }
}
